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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.malamute.ski.pack.ExtractedPack
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.pack.PackStats
import com.malamute.ski.pack.RemotePackEntry
import com.malamute.ski.settings.MalamuteSettings
import com.malamute.ski.ui.theme.MalamuteColors
import com.malamute.ski.ui.theme.MalamuteTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class PackDownloadState(
    val resortId: String? = null,
    val bytesRead: Long = 0L,
    val totalBytes: Long = 0L
)

private enum class PackActionKind {
    UPDATE,
    DOWNLOAD
}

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
                                    contentDescription = "Settings",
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
                                color = MaterialTheme.colorScheme.onPrimaryContainer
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
                    onImportClick = onImportClick,
                    embeddedInCard = false,
                    maxVisiblePacks = null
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
    modifier: Modifier = Modifier,
    embeddedInCard: Boolean = false,
    maxVisiblePacks: Int? = null
) {
    val isDark = isSystemInDarkTheme()
    var editingFeedUrl by remember { mutableStateOf(false) }
    var draftUrl by remember(manifestUrl) { mutableStateOf(manifestUrl) }
    var showAllPacks by remember { mutableStateOf(false) }

    val remoteByResort = remember(remoteCatalog) {
        remoteCatalog.associateBy { it.resort_id }
    }
    val installedByResort = remember(installedPacks) {
        installedPacks.groupBy { it.resortId }
    }
    val orderedInstalledPacks = remember(installedPacks, activePack) {
        if (activePack == null) {
            installedPacks
        } else {
            installedPacks.sortedByDescending {
                it.resortId == activePack.resortId && it.packHash == activePack.packHash
            }
        }
    }
    val remoteOnlyEntries = remember(remoteCatalog, installedPacks) {
        val installedIds = installedPacks.map { it.resortId }.toSet()
        remoteCatalog.filter { it.resort_id !in installedIds }
    }

    val totalPackCount = orderedInstalledPacks.size + remoteOnlyEntries.size
    val canCollapse = maxVisiblePacks != null && totalPackCount > maxVisiblePacks
    val visibleLimit = if (maxVisiblePacks != null && !showAllPacks && totalPackCount > maxVisiblePacks) {
        maxVisiblePacks
    } else {
        totalPackCount
    }
    val visibleInstalled = remember(orderedInstalledPacks, visibleLimit) {
        orderedInstalledPacks.take(visibleLimit)
    }
    val visibleRemote = remember(remoteOnlyEntries, visibleLimit, visibleInstalled.size) {
        remoteOnlyEntries.take((visibleLimit - visibleInstalled.size).coerceAtLeast(0))
    }

    val dividerStartPad = if (embeddedInCard) 36.dp else 50.dp
    val showGroupEyebrows = !embeddedInCard && visibleInstalled.isNotEmpty() && visibleRemote.isNotEmpty()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (embeddedInCard) 8.dp else 10.dp)
    ) {
        if (!importError.isNullOrBlank()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error)
            ) {
                Text(
                    text = importError,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        if (totalPackCount == 0) {
            if (embeddedInCard) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "No resort packs installed",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Import a .skipack file or sync the catalog to download offline maps and routing.",
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.background,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "No resort packs installed",
                            style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Import a .skipack file or sync the catalog to download offline maps and routing.",
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else if (embeddedInCard) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup()
            ) {
                visibleInstalled.forEachIndexed { index, pack ->
                    if (index > 0) {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = dividerStartPad),
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                    InstalledPackRow(
                        pack = pack,
                        activePack = activePack,
                        remoteByResort = remoteByResort,
                        installedByResort = installedByResort,
                        downloadState = downloadState,
                        embeddedInCard = true,
                        isDark = isDark,
                        onSelectPack = onSelectPack,
                        onDownloadRemotePack = onDownloadRemotePack
                    )
                }

                visibleRemote.forEachIndexed { index, remote ->
                    if (visibleInstalled.isNotEmpty() || index > 0) {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = dividerStartPad),
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                    RemotePackRow(
                        entry = remote,
                        isDownloading = downloadState.resortId == remote.resort_id,
                        downloadState = downloadState,
                        embeddedInCard = true,
                        isDark = isDark,
                        onDownloadClick = { onDownloadRemotePack(remote) }
                    )
                }
            }
        } else {
            if (visibleInstalled.isNotEmpty()) {
                if (showGroupEyebrows) {
                    Text(
                        text = "Installed",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.background,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectableGroup()
                    ) {
                        visibleInstalled.forEachIndexed { index, pack ->
                            if (index > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = dividerStartPad),
                                    color = MaterialTheme.colorScheme.outline
                                )
                            }
                            InstalledPackRow(
                                pack = pack,
                                activePack = activePack,
                                remoteByResort = remoteByResort,
                                installedByResort = installedByResort,
                                downloadState = downloadState,
                                embeddedInCard = false,
                                isDark = isDark,
                                onSelectPack = onSelectPack,
                                onDownloadRemotePack = onDownloadRemotePack
                            )
                        }
                    }
                }
            }

            if (visibleRemote.isNotEmpty()) {
                if (showGroupEyebrows) {
                    Text(
                        text = "Available to download",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.background,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        visibleRemote.forEachIndexed { index, remote ->
                            if (index > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = dividerStartPad),
                                    color = MaterialTheme.colorScheme.outline
                                )
                            }
                            RemotePackRow(
                                entry = remote,
                                isDownloading = downloadState.resortId == remote.resort_id,
                                downloadState = downloadState,
                                embeddedInCard = false,
                                isDark = isDark,
                                onDownloadClick = { onDownloadRemotePack(remote) }
                            )
                        }
                    }
                }
            }
        }

        if (canCollapse) {
            if (embeddedInCard) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            }
            TextButton(
                onClick = { showAllPacks = !showAllPacks },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
            ) {
                Text(
                    text = if (showAllPacks) "Show fewer" else "Show all $totalPackCount packs",
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = if (embeddedInCard) 4.dp else 2.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onImportClick,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.FileOpen,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Import file",
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (installedPacks.isEmpty()) {
                Button(
                    onClick = onSyncCatalogClick,
                    enabled = !isSyncingCatalog && downloadState.resortId == null,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    SyncCatalogButtonContent(
                        isSyncingCatalog = isSyncingCatalog,
                        indicatorColor = MaterialTheme.colorScheme.onPrimary
                    )
                }
            } else {
                FilledTonalButton(
                    onClick = onSyncCatalogClick,
                    enabled = !isSyncingCatalog && downloadState.resortId == null,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (isDark) MalamuteColors.PillBgNight else MalamuteColors.PorcelainSubbar,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    SyncCatalogButtonContent(
                        isSyncingCatalog = isSyncingCatalog,
                        indicatorColor = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        if (!embeddedInCard) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextButton(
                    onClick = { editingFeedUrl = !editingFeedUrl },
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (editingFeedUrl) "Hide custom feed URL" else "Custom pack feed URL",
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (editingFeedUrl) {
                    ManifestUrlEditorCard(
                        draftUrl = draftUrl,
                        onDraftUrlChange = { draftUrl = it },
                        onReset = {
                            draftUrl = MalamuteSettings.DEFAULT_MANIFEST_URL
                            onManifestUrlChange(draftUrl)
                            editingFeedUrl = false
                        },
                        onSave = {
                            val cleaned = draftUrl.trim().ifEmpty { MalamuteSettings.DEFAULT_MANIFEST_URL }
                            draftUrl = cleaned
                            onManifestUrlChange(cleaned)
                            editingFeedUrl = false
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun InstalledPackRow(
    pack: ExtractedPack,
    activePack: ExtractedPack?,
    remoteByResort: Map<String, RemotePackEntry>,
    installedByResort: Map<String, List<ExtractedPack>>,
    downloadState: PackDownloadState,
    embeddedInCard: Boolean,
    isDark: Boolean,
    onSelectPack: (ExtractedPack) -> Unit,
    onDownloadRemotePack: (RemotePackEntry) -> Unit
) {
    val isActive = activePack != null &&
        activePack.resortId == pack.resortId &&
        activePack.packHash == pack.packHash
    val remoteMatch = remoteByResort[pack.resortId]
    val latestSameInstalled = installedByResort[pack.resortId]?.any {
        remoteMatch != null && it.packHash.equals(remoteMatch.pack_hash, ignoreCase = true)
    } == true
    val updateEntry = if (remoteMatch != null && !latestSameInstalled) remoteMatch else null
    val isDownloading = downloadState.resortId == pack.resortId

    val manifest = pack.manifest
    val grading = manifest?.grading_system ?: GradingSystem.NA
    val stats = manifest?.stats
    val fallbackSize = remoteMatch?.size_bytes?.takeIf { it > 0L }
    val sizeBytes by produceState<Long?>(initialValue = fallbackSize, key1 = pack.rootDir) {
        value = withContext(Dispatchers.IO) { directorySizeBytes(pack.rootDir) }
    }

    val metadataText = buildPackMetadataString(
        isActive = isActive,
        stats = stats,
        grading = grading,
        sizeBytes = sizeBytes,
        fallback = pack.packHash.take(10),
        isDownloading = isDownloading,
        isInstalledUpdate = true,
        downloadState = downloadState,
        activeColor = MaterialTheme.colorScheme.onPrimaryContainer
    )

    PackRowShell(
        title = manifest?.name ?: pack.resortId,
        metadata = metadataText,
        leadingIcon = {
            Icon(
                imageVector = if (isActive) Icons.Filled.RadioButtonChecked else Icons.Filled.RadioButtonUnchecked,
                contentDescription = if (isActive) "Active pack" else null,
                tint = if (isActive) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                },
                modifier = Modifier.size(20.dp)
            )
        },
        actionKind = if (updateEntry != null && !isDownloading) PackActionKind.UPDATE else null,
        onActionClick = { if (updateEntry != null) onDownloadRemotePack(updateEntry) },
        isDownloading = isDownloading,
        downloadState = downloadState,
        embeddedInCard = embeddedInCard,
        isDark = isDark,
        rowModifier = Modifier.selectable(
            selected = isActive,
            onClick = { onSelectPack(pack) },
            role = Role.RadioButton
        )
    )
}

@Composable
private fun RemotePackRow(
    entry: RemotePackEntry,
    isDownloading: Boolean,
    downloadState: PackDownloadState,
    embeddedInCard: Boolean,
    isDark: Boolean,
    onDownloadClick: () -> Unit
) {
    val metadataText = buildPackMetadataString(
        isActive = false,
        stats = entry.stats,
        grading = entry.grading_system,
        sizeBytes = entry.size_bytes.takeIf { it > 0L },
        fallback = if (entry.size_bytes > 0L) entry.pack_hash.take(10) else "Offline resort pack",
        isDownloading = isDownloading,
        isInstalledUpdate = false,
        downloadState = downloadState,
        activeColor = MaterialTheme.colorScheme.onPrimaryContainer
    )

    PackRowShell(
        title = entry.name,
        metadata = metadataText,
        leadingIcon = {
            Icon(
                imageVector = Icons.Outlined.CloudDownload,
                contentDescription = null,
                tint = if (isDownloading) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.70f)
                },
                modifier = Modifier.size(20.dp)
            )
        },
        actionKind = if (!isDownloading) PackActionKind.DOWNLOAD else null,
        onActionClick = onDownloadClick,
        isDownloading = isDownloading,
        downloadState = downloadState,
        embeddedInCard = embeddedInCard,
        isDark = isDark,
        rowModifier = Modifier.clickable(
            enabled = !isDownloading,
            onClickLabel = "Download ${entry.name}",
            role = Role.Button,
            onClick = onDownloadClick
        )
    )
}

@Composable
private fun PackRowShell(
    title: String,
    metadata: AnnotatedString,
    leadingIcon: @Composable () -> Unit,
    actionKind: PackActionKind?,
    onActionClick: () -> Unit,
    isDownloading: Boolean,
    downloadState: PackDownloadState,
    embeddedInCard: Boolean,
    isDark: Boolean,
    rowModifier: Modifier
) {
    val fontScale = LocalDensity.current.fontScale
    val stackedAction = if (fontScale >= 1.2f && !isDownloading) actionKind else null
    val rowHorizontalPad = if (embeddedInCard) 0.dp else 14.dp
    val actionIndentStart = if (embeddedInCard) 36.dp else 50.dp
    val progressTrackColor = if (isDark) MalamuteColors.PillBgNight else MalamuteColors.PorcelainSubbar

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(rowModifier)
            .padding(horizontal = rowHorizontalPad, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier.size(24.dp),
                contentAlignment = Alignment.Center
            ) {
                leadingIcon()
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = metadata,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Medium,
                        fontFeatureSettings = "tnum"
                    ),
                    color = if (isDownloading) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                if (isDownloading) {
                    Spacer(modifier = Modifier.height(2.dp))
                    DownloadProgressRow(
                        downloadState = downloadState,
                        trackColor = progressTrackColor
                    )
                }
            }

            if (isDownloading) {
                Box(
                    modifier = Modifier.defaultMinSize(minWidth = 40.dp),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    if (downloadState.totalBytes > 0L) {
                        val pct = ((downloadState.bytesRead * 100L) / downloadState.totalBytes).coerceIn(0L, 100L)
                        Text(
                            text = "$pct%",
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = "tnum"
                            ),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            textAlign = TextAlign.End,
                            maxLines = 1,
                            softWrap = false
                        )
                    } else {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = MaterialTheme.colorScheme.primary,
                            strokeWidth = 2.dp
                        )
                    }
                }
            } else if (actionKind != null && stackedAction == null) {
                PackRowActionButton(
                    kind = actionKind,
                    isDark = isDark,
                    onClick = if (actionKind == PackActionKind.UPDATE) onActionClick else null
                )
            }
        }

        if (stackedAction != null) {
            Box(modifier = Modifier.padding(start = actionIndentStart)) {
                PackRowActionButton(
                    kind = stackedAction,
                    isDark = isDark,
                    alignStart = true,
                    onClick = if (stackedAction == PackActionKind.UPDATE) onActionClick else null
                )
            }
        }
    }
}

@Composable
private fun PackRowActionButton(
    kind: PackActionKind,
    isDark: Boolean,
    alignStart: Boolean = false,
    onClick: (() -> Unit)?
) {
    val label = when (kind) {
        PackActionKind.UPDATE -> "Update"
        PackActionKind.DOWNLOAD -> "Download"
    }
    val containerColor = when (kind) {
        PackActionKind.UPDATE -> MaterialTheme.colorScheme.primaryContainer
        PackActionKind.DOWNLOAD -> if (isDark) MalamuteColors.PillBgNight else MalamuteColors.PillBgDay
    }
    val borderColor = when (kind) {
        PackActionKind.UPDATE -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
        PackActionKind.DOWNLOAD -> MaterialTheme.colorScheme.outline
    }
    val textColor = when (kind) {
        PackActionKind.UPDATE -> MaterialTheme.colorScheme.onPrimaryContainer
        PackActionKind.DOWNLOAD -> MaterialTheme.colorScheme.onSurface
    }
    val interactionModifier = if (kind == PackActionKind.UPDATE && onClick != null) {
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
    } else {
        Modifier
    }

    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .then(interactionModifier),
        contentAlignment = if (alignStart) Alignment.CenterStart else Alignment.CenterEnd
    ) {
        Surface(
            modifier = Modifier.defaultMinSize(minHeight = 34.dp),
            shape = RoundedCornerShape(10.dp),
            color = containerColor,
            border = BorderStroke(1.dp, borderColor)
        ) {
            Box(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = textColor,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun SyncCatalogButtonContent(
    isSyncingCatalog: Boolean,
    indicatorColor: Color
) {
    if (isSyncingCatalog) {
        CircularProgressIndicator(
            modifier = Modifier.size(16.dp),
            color = indicatorColor,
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
        text = if (isSyncingCatalog) "Syncing..." else "Sync catalog",
        style = MaterialTheme.typography.labelLarge.copy(
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold
        ),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
internal fun ManifestUrlEditorCard(
    draftUrl: String,
    onDraftUrlChange: (String) -> Unit,
    onReset: () -> Unit,
    onSave: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.background,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = draftUrl,
                onValueChange = onDraftUrlChange,
                label = { Text("Pack catalog manifest.json URL") },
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
                    onClick = onReset,
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                ) {
                    Text("Reset")
                }
                Spacer(modifier = Modifier.width(6.dp))
                Button(
                    onClick = onSave,
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Text("Save")
                }
            }
        }
    }
}

@Composable
private fun DownloadProgressRow(
    downloadState: PackDownloadState,
    trackColor: Color
) {
    if (downloadState.totalBytes > 0L) {
        val frac = (downloadState.bytesRead.toFloat() / downloadState.totalBytes.toFloat()).coerceIn(0f, 1f)
        LinearProgressIndicator(
            progress = { frac },
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp),
            color = MaterialTheme.colorScheme.primary,
            trackColor = trackColor,
            strokeCap = StrokeCap.Round,
            gapSize = 0.dp,
            drawStopIndicator = {}
        )
    } else {
        LinearProgressIndicator(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp),
            color = MaterialTheme.colorScheme.primary,
            trackColor = trackColor,
            strokeCap = StrokeCap.Round,
            gapSize = 0.dp
        )
    }
}

private fun buildPackMetadataString(
    isActive: Boolean,
    stats: PackStats?,
    grading: GradingSystem,
    sizeBytes: Long?,
    fallback: String,
    isDownloading: Boolean,
    isInstalledUpdate: Boolean,
    downloadState: PackDownloadState,
    activeColor: Color
): AnnotatedString = buildAnnotatedString {
    if (isDownloading) {
        when {
            downloadState.totalBytes > 0L -> {
                append("Downloading · ")
                append(UnitFormatter.formatFileSize(downloadState.bytesRead))
                append(" / ")
                append(UnitFormatter.formatFileSize(downloadState.totalBytes))
            }
            isInstalledUpdate -> append("Updating…")
            else -> append("Downloading…")
        }
        return@buildAnnotatedString
    }

    val parts = mutableListOf<String>()
    val statsPart = formatPackStatsSummary(stats = stats, fallback = fallback)
    if (statsPart.isNotBlank()) parts += statsPart
    parts += grading.name
    if (sizeBytes != null && sizeBytes > 0L) {
        parts += UnitFormatter.formatFileSize(sizeBytes)
    }

    if (isActive) {
        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = activeColor)) {
            append("Active")
        }
        if (parts.isNotEmpty()) {
            append(" · ")
            append(parts.joinToString(" · "))
        }
    } else {
        append(parts.joinToString(" · "))
    }
}

internal fun formatPackStatsSummary(stats: PackStats?, fallback: String): String {
    if (stats == null) return fallback
    val bowlsLabel = if (stats.bowls == 1) "1 bowl" else "${stats.bowls} bowls"
    val poisLabel = if (stats.pois == 1) "1 POI" else "${stats.pois} POIs"
    val landmarksLabel = if (stats.pois == 1) "1 landmark" else "${stats.pois} landmarks"
    return when {
        stats.runs > 0 || stats.lifts > 0 -> "${stats.runs} runs · ${stats.lifts} lifts"
        stats.bowls > 0 && stats.pois > 0 -> "$bowlsLabel · $poisLabel"
        stats.bowls > 0 -> bowlsLabel
        stats.pois > 0 -> landmarksLabel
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
