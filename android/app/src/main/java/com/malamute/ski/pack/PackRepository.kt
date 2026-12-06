package com.malamute.ski.pack

import android.content.Context
import com.malamute.ski.settings.MalamuteSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest

@Serializable
data class RemotePackCatalog(
    val packs: List<RemotePackEntry> = emptyList()
)

@Serializable
data class RemotePackEntry(
    val resort_id: String,
    val name: String,
    val pack_hash: String,
    val bbox: List<Double> = emptyList(),
    val grading_system: GradingSystem = GradingSystem.NA,
    val dem_tile_size: Int = 256,
    val stats: PackStats = PackStats(),
    val file: String = "",
    val size_bytes: Long = 0L,
    val url: String? = null,
    val sha256: String? = null
)

/**
 * Fetches static GitHub Releases `manifest.json` catalogs and downloads/verifies
 * `.skipack` archives atomically via [PackExtractor].
 */
object PackRepository {
    private val json = Json { ignoreUnknownKeys = true }
    private val SHA256_HEX_REGEX = Regex("^[0-9a-fA-F]{64}$")
    private const val MAX_REDIRECTS = 5
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 20_000
    private const val MAX_MANIFEST_BYTES = 2 * 1024 * 1024
    private const val MAX_SKIPACK_DOWNLOAD_BYTES = 32L * 1024L * 1024L
    const val PRERELEASE_MANIFEST_URL =
        "https://github.com/chen-ye/malamute/releases/download/prerelease/manifest.json"

    suspend fun fetchCatalog(manifestUrl: String): List<RemotePackEntry> =
        fetchCatalog(
            manifestUrl = manifestUrl,
            defaultManifestUrl = MalamuteSettings.DEFAULT_MANIFEST_URL,
            prereleaseFallbackUrl = PRERELEASE_MANIFEST_URL
        )

    internal suspend fun fetchCatalog(
        manifestUrl: String,
        defaultManifestUrl: String,
        prereleaseFallbackUrl: String
    ): List<RemotePackEntry> = withContext(Dispatchers.IO) {
        val cleanUrl = manifestUrl.trim()
        require(cleanUrl.startsWith("https://") || cleanUrl.startsWith("http://")) {
            "Manifest URL must start with https:// or http://"
        }

        val primaryEntries = fetchCatalogIfFound(cleanUrl)
        if (primaryEntries != null) {
            return@withContext primaryEntries
        }
        if (cleanUrl == defaultManifestUrl) {
            val fallbackEntries = fetchCatalogIfFound(prereleaseFallbackUrl)
                ?: throw IOException("Failed to fetch manifest.json (HTTP 404)")
            return@withContext fallbackEntries.map { entry ->
                if (entry.url.isNullOrBlank()) {
                    entry.copy(url = resolveDownloadUrl(prereleaseFallbackUrl, entry))
                } else {
                    entry
                }
            }
        }
        throw IOException("Failed to fetch manifest.json (HTTP 404)")
    }

    private fun fetchCatalogIfFound(url: String): List<RemotePackEntry>? {
        val conn = openConnectionWithRedirects(url)
        try {
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                return null
            }
            if (code !in 200..299) {
                throw IOException("Failed to fetch manifest.json (HTTP $code)")
            }
            val bodyBytes = conn.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_MANIFEST_BYTES) {
                        throw IOException("manifest.json exceeds maximum size ($MAX_MANIFEST_BYTES B)")
                    }
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
            return json.decodeFromString(RemotePackCatalog.serializer(), bodyBytes.toString(Charsets.UTF_8)).packs
        } finally {
            conn.disconnect()
        }
    }

    fun resolveDownloadUrl(manifestUrl: String, entry: RemotePackEntry): String {
        val rawRef = entry.url?.trim()?.takeIf { it.isNotEmpty() }
            ?: entry.file.trim().takeIf { it.isNotEmpty() }
            ?: "${entry.resort_id}.skipack"
        return URI(manifestUrl.trim()).resolve(rawRef).toString()
    }

    suspend fun downloadAndInstall(
        context: Context,
        manifestUrl: String,
        entry: RemotePackEntry,
        onInstalling: () -> Unit = {},
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): ExtractedPack = withContext(Dispatchers.IO) {
        val expectedSha256 = entry.sha256?.trim().orEmpty()
        if (!SHA256_HEX_REGEX.matches(expectedSha256)) {
            throw SecurityException(
                "Missing or malformed SHA-256 checksum for ${entry.resort_id}"
            )
        }
        // Validate resort_id and pack_hash path safety BEFORE touching filesystem or network
        PackExtractor.packDirectory(context.filesDir, entry.resort_id, entry.pack_hash)
        val downloadUrl = resolveDownloadUrl(manifestUrl, entry)
        val manifestScheme = URI(manifestUrl.trim()).scheme?.lowercase()
        val downloadScheme = URI(downloadUrl).scheme?.lowercase()
        if (manifestScheme == "https" && downloadScheme != "https") {
            throw SecurityException(
                "Blocked HTTPS manifest pointing to non-HTTPS archive URL: $downloadUrl"
            )
        }
        val packsRoot = File(context.filesDir, "packs")
        packsRoot.mkdirs()
        val tempArchive = File(packsRoot, ".tmp-dl-${entry.resort_id}-${System.nanoTime()}.skipack")

        try {
            currentCoroutineContext().ensureActive()
            val conn = openConnectionWithRedirects(downloadUrl)
            val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                if (cause != null) {
                    runCatching { conn.disconnect() }
                }
            }
            val actualSha256: String
            var bytesReadTotal = 0L
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IOException("Failed to download ${entry.name} (HTTP $code)")
                }
                val contentLength = conn.contentLengthLong.takeIf { it > 0L } ?: entry.size_bytes
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(16 * 1024)

                val maxAllowedBytes = if (entry.size_bytes > 0L) {
                    minOf(entry.size_bytes, MAX_SKIPACK_DOWNLOAD_BYTES)
                } else {
                    MAX_SKIPACK_DOWNLOAD_BYTES
                }
                conn.inputStream.use { input ->
                    tempArchive.outputStream().use { out ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            bytesReadTotal += read
                            if (bytesReadTotal > maxAllowedBytes) {
                                throw IOException(
                                    "Downloaded archive exceeds allowed limit ($maxAllowedBytes B) for ${entry.resort_id}"
                                )
                            }
                            out.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            onProgress(bytesReadTotal, contentLength)
                        }
                    }
                }
                actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
            } finally {
                cancelHandle?.dispose()
                conn.disconnect()
            }

            currentCoroutineContext().ensureActive()
            if (entry.size_bytes > 0L && bytesReadTotal != entry.size_bytes) {
                throw IOException(
                    "Downloaded archive size mismatch for ${entry.resort_id}: expected ${entry.size_bytes} B, got $bytesReadTotal B"
                )
            }
            if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
                throw SecurityException(
                    "Downloaded archive SHA-256 mismatch for ${entry.resort_id}"
                )
            }

            currentCoroutineContext().ensureActive()
            onInstalling()
            tempArchive.inputStream().use { stream ->
                PackExtractor.extractSkipack(
                    context = context,
                    zipStream = stream,
                    expectedResortId = entry.resort_id,
                    expectedPackHash = entry.pack_hash,
                    verifyContentHash = true
                )
            }
        } finally {
            tempArchive.delete()
        }
    }

    private fun openConnectionWithRedirects(startUrl: String): HttpURLConnection {
        var currentUrl = startUrl
        val startScheme = URI(startUrl).scheme?.lowercase()
        for (hop in 0..MAX_REDIRECTS) {
            val scheme = URI(currentUrl).scheme?.lowercase()
            require(scheme == "https" || scheme == "http") {
                "Unsupported URL scheme: $scheme"
            }
            if (startScheme == "https" && scheme != "https") {
                throw SecurityException("Blocked HTTPS-to-$scheme redirect downgrade from $startUrl")
            }
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json, application/octet-stream")
                setRequestProperty("User-Agent", "Malamute-Android/1.0")
            }
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                code == HttpURLConnection.HTTP_MOVED_TEMP ||
                code == HttpURLConnection.HTTP_SEE_OTHER ||
                code == 307 ||
                code == 308
            ) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IOException("Redirect without Location header from $currentUrl")
                }
                currentUrl = URI(currentUrl).resolve(location).toString()
                continue
            }
            return conn
        }
        throw IOException("Too many redirects fetching $startUrl")
    }
}
