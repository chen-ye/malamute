package com.malamute.ski.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.malamute.ski.pack.ExtractedPack
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.pack.PackStats
import com.malamute.ski.pack.RemotePackEntry
import com.malamute.ski.settings.MalamuteSettings
import com.malamute.ski.ui.theme.MalamuteColors
import com.malamute.ski.ui.theme.MalamuteTheme
import java.io.File

data class PackDownloadState(
    val resortId: String? = null,
    val bytesRead: Long = 0L,
    val totalBytes: Long = 0L
)

/**
 * OS-themed Material 3 bottom sheet for managing installed offline `.skipack` resort bundles,
 * syncing GitHub Releases catalogs, and importing local archives via Android SAF.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PackManagerSheet(
    installedPacks: List<ExtractedPack>,
    activePack: ExtractedPack?,
    remoteCatalog: List<RemotePackEntry> = emptyList(),
    manifestUrl: String = MalamuteSettings.DEFAULT_MANIFEST_URL,
    isSyncingCatalog: Boolean = false,
    downloadState: PackDownloadState = PackDownloadState(),
    onSelectPack: (ExtractedPack) -> Unit,
    onDownloadRemotePack: (RemotePackEntry) -> Unit = {},
    onSyncCatalogClick: () -> Unit = {},
    onManifestUrlChange: (String) -> Unit = {},
    onImportClick: () -> Unit,
    onOpenSettingsClick: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    importError: String? = null,
    isLightStatusBar: Boolean = !isSystemInDarkTheme()
) {
    MalamuteTheme(followSystemTheme = true) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val systemDark = isSystemInDarkTheme()

        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            properties = ModalBottomSheetProperties(
                isAppearanceLightStatusBars = isLightStatusBar,
                isAppearanceLightNavigationBars = !systemDark
            ),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            dragHandle = { BottomSheetDefaults.DragHandle() }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Offline Resort Packs",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (onOpenSettingsClick != null) {
                            IconButton(
                                onClick = {
                                    onDismiss()
                                    onOpenSettingsClick()
                                },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Settings,
                                    contentDescription = "Watch and navigation settings",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        ) {
                            Text(
                                text = "Done",
                                style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                PackManagerSection(
                    installedPacks = installedPacks,
                    activePack = activePack,
                    remoteCatalog = remoteCatalog,
                    manifestUrl = manifestUrl,
                    isSyncingCatalog = isSyncingCatalog,
                    downloadState = downloadState,
                    importError = importError,
                    onSelectPack = onSelectPack,
                    onDownloadRemotePack = onDownloadRemotePack,
                    onSyncCatalogClick = onSyncCatalogClick,
                    onManifestUrlChange = onManifestUrlChange,
                    onImportClick = onImportClick
                )

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
fun PackManagerSection(
    installedPacks: List<ExtractedPack>,
    activePack: ExtractedPack?,
    remoteCatalog: List<RemotePackEntry>,
    manifestUrl: String,
    isSyncingCatalog: Boolean,
    downloadState: PackDownloadState,
    importError: String?,
    onSelectPack: (ExtractedPack) -> Unit,
    onDownloadRemotePack: (RemotePackEntry) -> Unit,
    onSyncCatalogClick: () -> Unit,
    onManifestUrlChange: (String) -> Unit,
    onImportClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var editingFeedUrl by remember { mutableStateOf(false) }
    var draftUrl by remember(manifestUrl) { mutableStateOf(manifestUrl) }

    val remoteByResort = remember(remoteCatalog) {
        remoteCatalog.associateBy { it.resort_id }
    }
    val installedByResort = remember(installedPacks) {
        installedPacks.groupBy { it.resortId }
    }
    val remoteOnlyEntries = remember(remoteCatalog, installedPacks) {
        val installedIds = installedPacks.map { it.resortId }.toSet()
        remoteCatalog.filter { it.resort_id !in installedIds }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Resort Packs",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = { editingFeedUrl = !editingFeedUrl },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = if (editingFeedUrl) "Hide URL" else "Manifest URL",
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }

        if (editingFeedUrl) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.background,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = draftUrl,
                        onValueChange = { draftUrl = it },
                        label = { Text("GitHub Releases manifest.json URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace
                        )
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = {
                                draftUrl = MalamuteSettings.DEFAULT_MANIFEST_URL
                                onManifestUrlChange(draftUrl)
                                editingFeedUrl = false
                            },
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        ) {
                            Text("Reset")
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Button(
                            onClick = {
                                onManifestUrlChange(draftUrl.trim())
                                editingFeedUrl = false
                            },
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = Color.White
                            )
                        ) {
                            Text("Save", color = Color.White)
                        }
                    }
                }
            }
        }

        if (!importError.isNullOrBlank()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error)
            ) {
                Text(
                    text = importError,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        if (installedPacks.isEmpty() && remoteOnlyEntries.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.background,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "No resort packs installed",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Import a .skipack archive or sync GitHub Releases to download offline maps and routing.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            for (pack in installedPacks) {
                val isActive = activePack != null &&
                    activePack.resortId == pack.resortId &&
                    activePack.packHash == pack.packHash
                val remoteMatch = remoteByResort[pack.resortId]
                val latestSameInstalled = installedByResort[pack.resortId]?.any {
                    remoteMatch != null && it.packHash.equals(remoteMatch.pack_hash, ignoreCase = true)
                } == true
                val updateAvailable = remoteMatch != null && !latestSameInstalled
                val isDownloading = downloadState.resortId == pack.resortId

                PackRowCard(
                    pack = pack,
                    isActive = isActive,
                    updateEntry = if (updateAvailable) remoteMatch else null,
                    isDownloading = isDownloading,
                    downloadState = downloadState,
                    onClick = { onSelectPack(pack) },
                    onUpdateClick = {
                        if (remoteMatch != null) onDownloadRemotePack(remoteMatch)
                    }
                )
            }

            for (remote in remoteOnlyEntries) {
                RemotePackRowCard(
                    entry = remote,
                    isDownloading = downloadState.resortId == remote.resort_id,
                    downloadState = downloadState,
                    onDownloadClick = { onDownloadRemotePack(remote) }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onImportClick,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 52.dp),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.FileOpen,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Import .skipack",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Button(
                onClick = onSyncCatalogClick,
                enabled = !isSyncingCatalog && downloadState.resortId == null,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = Color.White
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)
            ) {
                if (isSyncingCatalog) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = Color.White,
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (isSyncingCatalog) "Syncing..." else "GitHub Releases",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun PackRowCard(
    pack: ExtractedPack,
    isActive: Boolean,
    updateEntry: RemotePackEntry?,
    isDownloading: Boolean,
    downloadState: PackDownloadState,
    onClick: () -> Unit,
    onUpdateClick: () -> Unit
) {
    val manifest = pack.manifest
    val grading = manifest?.grading_system ?: GradingSystem.NA
    val sizeBytes = remember(pack.rootDir) { directorySizeBytes(pack.rootDir) }
    val stats = manifest?.stats

    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 74.dp),
        shape = RoundedCornerShape(16.dp),
        color = if (isActive) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surface
        },
        border = BorderStroke(
            width = if (isActive) 2.dp else 1.dp,
            color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = manifest?.name ?: pack.resortId,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp),
                    color = if (isActive) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = grading.name,
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }

                if (updateEntry != null) {
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clickable(onClick = onUpdateClick),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MalamuteColors.TrailBlue
                        ) {
                            Text(
                                text = "UPDATE",
                                style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                } else {
                    Surface(
                        shape = CircleShape,
                        color = if (isActive) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        }
                    ) {
                        Text(
                            text = if (isActive) "ACTIVE" else "OFFLINE",
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                            color = if (isActive) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val graphSummary = formatPackStatsSummary(
                    stats = stats,
                    fallback = pack.packHash.take(10)
                )
                Text(
                    text = graphSummary,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = if (isActive) {
                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Text(
                    text = UnitFormatter.formatFileSize(sizeBytes),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontFeatureSettings = "tnum"
                    ),
                    color = if (isActive) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }

            if (isDownloading) {
                DownloadProgressRow(downloadState)
            }
        }
    }
}

@Composable
private fun RemotePackRowCard(
    entry: RemotePackEntry,
    isDownloading: Boolean,
    downloadState: PackDownloadState,
    onDownloadClick: () -> Unit
) {
    Surface(
        onClick = { if (!isDownloading) onDownloadClick() },
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 74.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = entry.grading_system.name,
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CloudDownload,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = if (isDownloading) "GETTING" else "DOWNLOAD",
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = formatPackStatsSummary(
                        stats = entry.stats,
                        fallback = if (entry.size_bytes > 0L) entry.pack_hash.take(10) else "Offline resort pack"
                    ),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Text(
                    text = if (entry.size_bytes > 0L) {
                        UnitFormatter.formatFileSize(entry.size_bytes)
                    } else {
                        entry.pack_hash.take(8)
                    },
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (isDownloading) {
                DownloadProgressRow(downloadState)
            }
        }
    }
}

@Composable
private fun DownloadProgressRow(downloadState: PackDownloadState) {
    if (downloadState.totalBytes > 0L) {
        val frac = (downloadState.bytesRead.toFloat() / downloadState.totalBytes.toFloat()).coerceIn(0f, 1f)
        LinearProgressIndicator(
            progress = { frac },
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant
        )
    } else {
        LinearProgressIndicator(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant
        )
    }
}

private fun formatPackStatsSummary(stats: PackStats?, fallback: String): String {
    if (stats == null) return fallback
    return when {
        stats.runs > 0 || stats.lifts > 0 -> "${stats.runs} runs · ${stats.lifts} lifts"
        stats.bowls > 0 && stats.pois > 0 -> "${stats.bowls} bowls · ${stats.pois} POIs"
        stats.bowls > 0 -> "${stats.bowls} bowls"
        stats.pois > 0 -> "${stats.pois} landmarks"
        else -> fallback
    }
}

private fun directorySizeBytes(dir: File): Long {
    if (!dir.exists()) return 0L
    var total = 0L
    val stack = ArrayDeque<File>()
    stack.add(dir)
    while (stack.isNotEmpty()) {
        val current = stack.removeLast()
        if (current.isFile) {
            total += current.length()
        } else if (current.isDirectory) {
            current.listFiles()?.forEach { stack.add(it) }
        }
    }
    return total
}
