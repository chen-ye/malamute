package com.malamute.ski.pack

import android.content.Context
import com.malamute.ski.graph.SkiGraphStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

data class ExtractedPack(
    val resortId: String,
    val packHash: String,
    val rootDir: File,
    val vectorMbtiles: File,
    val demMbtiles: File,
    val daylightStyleFile: File,
    val flatlightStyleFile: File,
    val graphSqliteFile: File = File(rootDir, "graph.sqlite"),
    val manifestFile: File = File(rootDir, "manifest.json"),
    val manifest: PackManifest? = null
)

object PackExtractor {
    private const val PACK_DIR_PLACEHOLDER = "__PACK_DIR__"
    private const val VECTOR_PLACEHOLDER = "__VECTOR_MBTILES__"
    private const val DEM_PLACEHOLDER = "__DEM_MBTILES__"
    private const val MAX_ZIP_ENTRIES = 32
    private const val MAX_UNZIPPED_BYTES = 64L * 1024L * 1024L
    private const val TRASH_DIR_NAME = "packs-trash"
    private const val SUPPRESSED_AUTO_IMPORT_FILE = ".auto-import-suppressed"
    private val REQUIRED_PACK_FILES = listOf(
        "manifest.json",
        "graph.sqlite",
        "vector.mbtiles",
        "terrain_dem.mbtiles",
        "style_daylight.json",
        "style_flatlight.json"
    )
    private val SAFE_SEGMENT_REGEX = Regex("^[a-zA-Z0-9._-]+$")
    private val json = Json { ignoreUnknownKeys = true }
    private val suppressionLock = Any()

    private fun validateSegment(value: String, label: String) {
        require(SAFE_SEGMENT_REGEX.matches(value) && value != "." && value != "..") {
            "Invalid $label: $value"
        }
    }

    fun packDirectory(filesDir: File, resortId: String, packHash: String): File {
        validateSegment(resortId, "resortId")
        validateSegment(packHash, "packHash")
        return File(File(File(filesDir, "packs"), resortId), packHash)
    }

    fun readManifest(manifestFile: File): PackManifest? {
        if (!manifestFile.exists()) return null
        return runCatching {
            json.decodeFromString(PackManifest.serializer(), manifestFile.readText())
        }.getOrNull()
    }

    fun readManifestText(text: String): PackManifest =
        json.decodeFromString(PackManifest.serializer(), text)

    /**
     * Quickly reads only the `manifest.json` entry from a `.skipack` zip stream without
     * decompressing any subsequent tiles or graph payloads.
     */
    fun peekManifest(zipStream: InputStream): PackManifest? {
        return runCatching {
            val zis = ZipInputStream(zipStream)
            var entry = zis.nextEntry
            while (entry != null) {
                val normalized = entry.name.removePrefix("./")
                if (!entry.isDirectory && normalized == "manifest.json") {
                    val bytes = readBoundedBytes(zis, maxBytes = 256 * 1024) ?: return null
                    return readManifestText(bytes.toString(Charsets.UTF_8))
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
            null
        }.getOrNull()
    }

    /**
     * O(1) central-directory manifest lookup for local `.skipack` files (<1 ms regardless of
     * entry ordering), falling back to streaming [peekManifest].
     */
    fun peekManifest(zipFile: File): PackManifest? {
        if (!zipFile.exists() || !zipFile.isFile) return null
        val fromZipFile = runCatching {
            ZipFile(zipFile).use { zf ->
                val entry = zf.getEntry("manifest.json") ?: zf.getEntry("./manifest.json") ?: return@use null
                if (entry.isDirectory) return@use null
                zf.getInputStream(entry).use { stream ->
                    val bytes = readBoundedBytes(stream, maxBytes = 256 * 1024) ?: return@use null
                    readManifestText(bytes.toString(Charsets.UTF_8))
                }
            }
        }.getOrNull()
        if (fromZipFile != null) return fromZipFile
        return runCatching { zipFile.inputStream().use(::peekManifest) }.getOrNull()
    }

    /**
     * Checks whether the exact `(resortId, packHash)` pack is already extracted and ready to use.
     */
    fun isPackInstalled(filesDir: File, resortId: String, packHash: String): Boolean {
        val dir = runCatching { packDirectory(filesDir, resortId, packHash) }.getOrNull() ?: return false
        return dir.exists() && REQUIRED_PACK_FILES.all { File(dir, it).isFile }
    }

    /**
     * Removes superseded older `pack_hash` directories under `filesDir/packs/<resortId>/` while
     * preserving [keepPackHash].
     */
    fun pruneSupersededPacks(filesDir: File, resortId: String, keepPackHash: String): Int {
        val keepDir = packDirectory(filesDir, resortId, keepPackHash)
        val resortDir = keepDir.parentFile ?: return 0
        if (!resortDir.exists() || !resortDir.isDirectory) return 0
        var removed = 0
        val children = resortDir.listFiles() ?: return 0
        for (child in children) {
            if (!child.isDirectory || child.name == keepPackHash || child.name.startsWith(".tmp-")) continue
            if (child.deleteRecursively()) {
                removed++
            }
        }
        return removed
    }

    /**
     * Atomically moves `filesDir/packs/<resortId>` into `filesDir/packs-trash/<resortId>-<ts>`
     * so MapLibre can switch away from open `.mbtiles` handles before recursive deletion.
     * Also records the deleted `(resortId, packHash)` entries so passive auto-import does not
     * resurrect an explicitly uninstalled pack on restart or rotation.
     */
    fun movePackToTrash(filesDir: File, resortId: String): File? {
        validateSegment(resortId, "resortId")
        val resortDir = File(File(filesDir, "packs"), resortId)
        if (!resortDir.exists()) return null

        val hashes = resortDir.listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith(".") }
            ?.map { it.name }
            .orEmpty()
        for (hash in hashes) {
            suppressAutoImport(filesDir, resortId, hash)
        }

        val trashRoot = File(filesDir, TRASH_DIR_NAME).apply { mkdirs() }
        val trashedDir = File(trashRoot, "$resortId-${System.nanoTime()}")
        if (resortDir.renameTo(trashedDir)) {
            return trashedDir
        }
        resortDir.deleteRecursively()
        return null
    }

    /**
     * Deletes all installed versions of [resortId] under `filesDir/packs/<resortId>` via
     * atomic move to `filesDir/packs-trash/` followed by recursive cleanup.
     */
    fun deletePack(filesDir: File, resortId: String): Boolean {
        validateSegment(resortId, "resortId")
        val resortDir = File(File(filesDir, "packs"), resortId)
        if (!resortDir.exists()) return false
        val trashed = movePackToTrash(filesDir, resortId)
        trashed?.deleteRecursively()
        return !resortDir.exists()
    }

    /**
     * Cleans up any pending directories in `filesDir/packs-trash/`.
     */
    fun cleanupTrash(filesDir: File): Int {
        val trashRoot = File(filesDir, TRASH_DIR_NAME)
        if (!trashRoot.exists() || !trashRoot.isDirectory) return 0
        var removed = 0
        val children = trashRoot.listFiles() ?: return 0
        for (child in children) {
            if (child.deleteRecursively()) {
                removed++
            }
        }
        if (trashRoot.listFiles().isNullOrEmpty()) {
            trashRoot.delete()
        }
        return removed
    }

    fun isAutoImportSuppressed(filesDir: File, resortId: String, packHash: String): Boolean {
        val key = "$resortId:$packHash"
        synchronized(suppressionLock) {
            val file = File(File(filesDir, "packs"), SUPPRESSED_AUTO_IMPORT_FILE)
            if (!file.isFile) return false
            return runCatching {
                file.readLines().any { it.trim() == key }
            }.getOrDefault(false)
        }
    }

    fun clearAutoImportSuppression(filesDir: File, resortId: String, packHash: String? = null) {
        synchronized(suppressionLock) {
            val file = File(File(filesDir, "packs"), SUPPRESSED_AUTO_IMPORT_FILE)
            if (!file.isFile) return
            val filtered = runCatching {
                file.readLines()
                    .map { it.trim() }
                    .filter { line ->
                        line.isNotEmpty() && if (packHash != null) {
                            line != "$resortId:$packHash"
                        } else {
                            !line.startsWith("$resortId:")
                        }
                    }
            }.getOrDefault(emptyList())
            if (filtered.isEmpty()) {
                file.delete()
            } else {
                file.writeText(filtered.joinToString("\n") + "\n")
            }
        }
    }

    private fun suppressAutoImport(filesDir: File, resortId: String, packHash: String) {
        val key = "$resortId:$packHash"
        synchronized(suppressionLock) {
            val packsDir = File(filesDir, "packs").apply { mkdirs() }
            val file = File(packsDir, SUPPRESSED_AUTO_IMPORT_FILE)
            val existing = if (file.isFile) {
                runCatching { file.readLines().map { it.trim() }.filter { it.isNotEmpty() } }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            if (key !in existing) {
                file.writeText((existing + key).joinToString("\n") + "\n")
            }
        }
    }

    private fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    /**
     * Atomically extracts a `.skipack` zip stream whose identity comes from `manifest.json`
     * into `filesDir/packs/<resort_id>/<pack_hash>/` and templates style JSONs before rename.
     */
    fun extractSkipack(
        context: Context,
        zipStream: InputStream,
        expectedResortId: String? = null,
        expectedPackHash: String? = null,
        verifyContentHash: Boolean = false
    ): ExtractedPack {
        val tmpDir = File(context.filesDir, "packs/.tmp-import-${System.nanoTime()}")
        tmpDir.mkdirs()
        try {
            unzipWithSlipCheck(zipStream, tmpDir)
            val manifestFile = File(tmpDir, "manifest.json")
            require(manifestFile.exists()) { "Archive is missing manifest.json" }
            val graphFile = File(tmpDir, "graph.sqlite")
            require(graphFile.exists()) { "Archive is missing graph.sqlite" }

            val manifest = json.decodeFromString(PackManifest.serializer(), manifestFile.readText())
            if (expectedResortId != null && manifest.resort_id != expectedResortId) {
                throw SecurityException(
                    "Resort ID mismatch: expected $expectedResortId, got ${manifest.resort_id}"
                )
            }
            if (expectedPackHash != null && !manifest.pack_hash.equals(expectedPackHash, ignoreCase = true)) {
                throw SecurityException(
                    "Pack hash mismatch: expected $expectedPackHash, got ${manifest.pack_hash}"
                )
            }
            if (verifyContentHash) {
                val computed = computePackHash(tmpDir)
                if (!computed.equals(manifest.pack_hash, ignoreCase = true)) {
                    throw SecurityException(
                        "Pack content hash verification failed: expected ${manifest.pack_hash}, computed $computed"
                    )
                }
            }

            val targetDir = packDirectory(context.filesDir, manifest.resort_id, manifest.pack_hash)
            if (targetDir.exists()) {
                val existingManifest = File(targetDir, "manifest.json")
                if (REQUIRED_PACK_FILES.all { File(targetDir, it).isFile }) {
                    existingManifest.setLastModified(System.currentTimeMillis())
                    tmpDir.deleteRecursively()
                    clearAutoImportSuppression(context.filesDir, manifest.resort_id, manifest.pack_hash)
                    return existingPack(manifest.resort_id, manifest.pack_hash, targetDir)
                }
                targetDir.deleteRecursively()
            }
            finalizeStyles(context, manifest.resort_id, manifest.pack_hash, stagingDir = tmpDir, finalDir = targetDir)
            moveStagingToTarget(tmpDir, targetDir)
            clearAutoImportSuppression(context.filesDir, manifest.resort_id, manifest.pack_hash)
            return existingPack(manifest.resort_id, manifest.pack_hash, targetDir)
        } catch (t: Throwable) {
            tmpDir.deleteRecursively()
            throw t
        }
    }

    /**
     * Computes the canonical 12-hex-char SHA-256 content digest across the 5 pack payloads
     * (`graph.sqlite`, `vector.mbtiles`, `terrain_dem.mbtiles`, `style_daylight.json`,
     * `style_flatlight.json`) matching `compiler/malamute_pack/cli.py`.
     */
    fun computePackHash(packDir: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val orderedFiles = listOf(
            "graph.sqlite",
            "vector.mbtiles",
            "terrain_dem.mbtiles",
            "style_daylight.json",
            "style_flatlight.json"
        )
        val buffer = ByteArray(16 * 1024)
        for (name in orderedFiles) {
            val f = File(packDir, name)
            require(f.exists() && f.isFile) { "Missing required .skipack payload: $name" }
            f.inputStream().use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
        }
        return digest.digest()
            .joinToString("") { "%02x".format(it) }
            .take(12)
    }

    /**
     * Pure-JVM helper for extracting a `.skipack` archive into a given destination directory
     * without requiring Android [Context] (e.g., for JVM unit tests or offline inspection).
     */
    fun extractZipToDirectory(zipStream: InputStream, destDir: File): File {
        destDir.mkdirs()
        unzipWithSlipCheck(zipStream, destDir)
        return destDir
    }

    fun listInstalledPacks(filesDir: File): List<ExtractedPack> {
        val packsRoot = File(filesDir, "packs")
        if (!packsRoot.exists() || !packsRoot.isDirectory) return emptyList()
        val results = mutableListOf<ExtractedPack>()
        val resortDirs = packsRoot.listFiles() ?: return emptyList()
        for (resortDir in resortDirs) {
            if (!resortDir.isDirectory || resortDir.name.startsWith(".")) continue
            val hashDirs = resortDir.listFiles() ?: continue
            for (hashDir in hashDirs) {
                if (!hashDir.isDirectory || hashDir.name.startsWith(".")) continue
                if (REQUIRED_PACK_FILES.all { File(hashDir, it).isFile }) {
                    results += existingPack(resortDir.name, hashDir.name, hashDir)
                }
            }
        }
        return results.sortedWith(
            compareBy<ExtractedPack> { it.manifest?.name ?: it.resortId }
                .thenByDescending { it.manifestFile.lastModified() }
        )
    }

    /**
     * Templates `style_daylight.json` and `style_flatlight.json` from [stagingDir] (or app assets)
     * into [stagingDir], binding `mbtiles:///` paths to [finalDir].
     */
    fun finalizeStyles(
        context: Context,
        resortId: String,
        packHash: String,
        stagingDir: File = packDirectory(context.filesDir, resortId, packHash),
        finalDir: File = stagingDir
    ): ExtractedPack {
        stagingDir.mkdirs()
        val finalVector = File(finalDir, "vector.mbtiles")
        val finalDem = File(finalDir, "terrain_dem.mbtiles")

        val daylightFile = File(stagingDir, "style_daylight.json")
        if (daylightFile.exists()) {
            validateOfflineStyleNoHttpUrls(daylightFile.readText(), "style_daylight.json")
        }
        val flatlightFile = File(stagingDir, "style_flatlight.json")
        if (flatlightFile.exists()) {
            validateOfflineStyleNoHttpUrls(flatlightFile.readText(), "style_flatlight.json")
        }

        val daylightTemplate = readTemplate(context, stagingDir, "style_daylight.json")
        val flatlightTemplate = readTemplate(context, stagingDir, "style_flatlight.json")

        val renderedDaylight = renderStyleTemplate(daylightTemplate, finalDir, finalVector, finalDem)
        val renderedFlatlight = renderStyleTemplate(flatlightTemplate, finalDir, finalVector, finalDem)
        validateOfflineStyleNoHttpUrls(renderedDaylight, "style_daylight.json")
        validateOfflineStyleNoHttpUrls(renderedFlatlight, "style_flatlight.json")

        daylightFile.writeText(renderedDaylight)
        flatlightFile.writeText(renderedFlatlight)

        return existingPack(resortId, packHash, finalDir)
    }

    internal fun validateOfflineStyleNoHttpUrls(styleJson: String, fileName: String) {
        val root = runCatching { json.parseToJsonElement(styleJson) as? JsonObject }.getOrNull()
            ?: throw SecurityException("Malformed offline style JSON in $fileName")

        fun checkElementForHttpUrl(element: JsonElement?, fieldPath: String) {
            when (element) {
                is JsonPrimitive -> {
                    if (element.isString) {
                        val v = element.content.trim().lowercase()
                        if (v.contains("http://") || v.contains("https://")) {
                            throw SecurityException("Offline $fileName contains forbidden network URL in $fieldPath")
                        }
                    }
                }
                is JsonArray -> element.forEachIndexed { idx, child -> checkElementForHttpUrl(child, "$fieldPath[$idx]") }
                is JsonObject -> element.forEach { (k, child) -> checkElementForHttpUrl(child, "$fieldPath.$k") }
                null -> Unit
            }
        }

        checkElementForHttpUrl(root["glyphs"], "glyphs")
        checkElementForHttpUrl(root["sprite"], "sprite")
        checkElementForHttpUrl(root["sources"], "sources")
    }

    fun renderStyleTemplate(
        templateJson: String,
        packDir: File,
        vectorMbtiles: File = File(packDir, "vector.mbtiles"),
        demMbtiles: File = File(packDir, "terrain_dem.mbtiles")
    ): String {
        val packPath = packDir.absolutePath.trimStart('/')
        val vectorPath = vectorMbtiles.absolutePath.trimStart('/')
        val demPath = demMbtiles.absolutePath.trimStart('/')
        return templateJson
            .replace(PACK_DIR_PLACEHOLDER, packPath)
            .replace("mbtiles:///$VECTOR_PLACEHOLDER", "mbtiles:///$vectorPath")
            .replace("mbtiles:///$DEM_PLACEHOLDER", "mbtiles:///$demPath")
            .replace(VECTOR_PLACEHOLDER, "mbtiles:///$vectorPath")
            .replace(DEM_PLACEHOLDER, "mbtiles:///$demPath")
    }

    fun resolveAerialStyleFile(context: Context, activePack: ExtractedPack?): File? {
        val (resortId, packHash, packDir, vectorFile, demFile) = if (activePack != null) {
            if (!activePack.vectorMbtiles.exists() || !activePack.demMbtiles.exists()) return null
            AerialTarget(
                resortId = activePack.resortId,
                packHash = activePack.packHash,
                packDir = activePack.rootDir,
                vectorFile = activePack.vectorMbtiles,
                demFile = activePack.demMbtiles
            )
        } else {
            val fixtureDir = packDirectory(context.filesDir, "fixture-resort", "m1-test")
            val vec = File(fixtureDir, "vector.mbtiles")
            val dem = File(fixtureDir, "terrain_dem.mbtiles")
            if (!vec.exists() || !dem.exists()) return null
            AerialTarget(
                resortId = "fixture-resort",
                packHash = "m1-test",
                packDir = fixtureDir,
                vectorFile = vec,
                demFile = dem
            )
        }

        if (!SAFE_SEGMENT_REGEX.matches(resortId) || resortId == "." || resortId == "..") return null
        if (!SAFE_SEGMENT_REGEX.matches(packHash) || packHash == "." || packHash == "..") return null

        val grading = activePack?.manifest?.grading_system ?: GradingSystem.NA
        val assetPath = if (grading == GradingSystem.EU) {
            "styles/style_aerial_eu.json"
        } else {
            "styles/style_aerial.json"
        }
        val template = runCatching {
            context.assets.open(assetPath).bufferedReader().use { it.readText() }
        }.getOrNull() ?: return null

        val rendered = renderStyleTemplate(
            templateJson = template,
            packDir = packDir,
            vectorMbtiles = vectorFile,
            demMbtiles = demFile
        )
        val outDir = File(context.cacheDir, "malamute-aerial-styles")
        outDir.mkdirs()
        val outFile = File(outDir, "${resortId}_${packHash}_${grading.name}_aerial.json")
        outFile.writeText(rendered)
        return outFile
    }

    private data class AerialTarget(
        val resortId: String,
        val packHash: String,
        val packDir: File,
        val vectorFile: File,
        val demFile: File
    )

    private fun unzipWithSlipCheck(stream: InputStream, tmpDir: File) {
        ZipInputStream(stream).use { zis ->
            val canonicalTmp = tmpDir.canonicalPath + File.separator
            var entryCount = 0
            var totalBytes = 0L
            val buffer = ByteArray(16 * 1024)
            var entry = zis.nextEntry
            while (entry != null) {
                entryCount++
                if (entryCount > MAX_ZIP_ENTRIES) {
                    throw SecurityException("Zip archive exceeds maximum entry limit ($MAX_ZIP_ENTRIES)")
                }
                val outFile = File(tmpDir, entry.name)
                if (!outFile.canonicalPath.startsWith(canonicalTmp)) {
                    throw SecurityException("Zip slip detected: ${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    outFile.outputStream().use { out ->
                        while (true) {
                            val read = zis.read(buffer)
                            if (read <= 0) break
                            totalBytes += read
                            if (totalBytes > MAX_UNZIPPED_BYTES) {
                                throw SecurityException(
                                    "Zip archive exceeds maximum decompressed size ($MAX_UNZIPPED_BYTES bytes)"
                                )
                            }
                            out.write(buffer, 0, read)
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

    private fun moveStagingToTarget(tmpDir: File, targetDir: File) {
        targetDir.parentFile?.mkdirs()
        if (!tmpDir.renameTo(targetDir)) {
            if (targetDir.exists()) {
                tmpDir.deleteRecursively()
                return
            }
            tmpDir.copyRecursively(targetDir, overwrite = true)
            tmpDir.deleteRecursively()
        }
    }

    private fun existingPack(resortId: String, packHash: String, dir: File): ExtractedPack {
        val manifestFile = File(dir, "manifest.json")
        val graphSqliteFile = File(dir, "graph.sqlite")
        val rawManifest = readManifest(manifestFile)
        val manifest = if (rawManifest != null && rawManifest.stats.runs == 0 && rawManifest.stats.lifts == 0) {
            val counts = SkiGraphStore.readRunLiftCounts(graphSqliteFile)
            if (counts != null) {
                rawManifest.copy(
                    stats = rawManifest.stats.copy(
                        runs = counts.first,
                        lifts = counts.second
                    )
                )
            } else {
                rawManifest
            }
        } else {
            rawManifest
        }
        return ExtractedPack(
            resortId = resortId,
            packHash = packHash,
            rootDir = dir,
            vectorMbtiles = File(dir, "vector.mbtiles"),
            demMbtiles = File(dir, "terrain_dem.mbtiles"),
            daylightStyleFile = File(dir, "style_daylight.json"),
            flatlightStyleFile = File(dir, "style_flatlight.json"),
            graphSqliteFile = graphSqliteFile,
            manifestFile = manifestFile,
            manifest = manifest
        )
    }

    private fun readTemplate(context: Context, dir: File, fileName: String): String {
        val inPack = File(dir, fileName)
        if (inPack.exists()) {
            val text = inPack.readText()
            if (text.contains(PACK_DIR_PLACEHOLDER) ||
                text.contains(VECTOR_PLACEHOLDER) ||
                text.contains(DEM_PLACEHOLDER)
            ) {
                return text
            }
        }
        return context.assets.open("styles/$fileName").bufferedReader().use { it.readText() }
    }
}
