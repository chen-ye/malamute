package com.malamute.ski.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.derivedStateOf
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
import com.malamute.ski.pack.ActivePackTransfer
import com.malamute.ski.pack.ExtractedPack
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.pack.PackCompletionBanner
import com.malamute.ski.pack.PackCompletionKind
import com.malamute.ski.pack.PackDownloadQueueState
import com.malamute.ski.pack.PackStats
import com.malamute.ski.pack.PackTransferPhase
import com.malamute.ski.pack.RemotePackEntry
import com.malamute.ski.settings.MalamuteSettings
import com.malamute.ski.ui.theme.MalamuteColors
import com.malamute.ski.ui.theme.MalamuteMotion
import com.malamute.ski.ui.theme.MalamuteTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private enum class PackActionKind {
    OPEN,
    UPDATE,
    DOWNLOAD
}

private sealed interface PackRowTransferState {
    data object None : PackRowTransferState
    data object Queued : PackRowTransferState
    data class Downloading(val bytesRead: Long, val totalBytes: Long) : PackRowTransferState
    data object Installing : PackRowTransferState
}

/**
 * OS-themed Material 3 bottom sheet for managing installed offline `.skipack` resort bundles,
 * syncing GitHub Releases catalogs, queuing multi-pack downloads, removing packs, and importing
 * local archives via Android SAF.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PackManagerSheet(
    installedPacks: List<ExtractedPack>,
    activePack: ExtractedPack?,
    remoteCatalog: List<RemotePackEntry> = emptyList(),
    manifestUrl: String = MalamuteSettings.DEFAULT_MANIFEST_URL,
    isSyncingCatalog: Boolean = false,
    downloadQueueState: PackDownloadQueueState = PackDownloadQueueState(),
    onSelectPack: (ExtractedPack) -> Unit,
    onRemovePack: ((ExtractedPack) -> Unit)? = null,
    onDownloadRemotePack: (RemotePackEntry) -> Unit = {},
    onCancelDownload: (String) -> Unit = {},
    onDismissCompletionBanner: () -> Unit = {},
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
        val scrollState = rememberScrollState()
        val reduceMotion = MalamuteMotion.rememberReduceMotion()
        val isScrolled by remember { derivedStateOf { scrollState.value > 0 } }
        val headerDividerAlpha by animateFloatAsState(
            targetValue = if (isScrolled) 1f else 0f,
            animationSpec = tween(MalamuteMotion.durationMs(160, reduceMotion)),
            label = "packManagerHeaderHairline"
        )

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
                    .navigationBarsPadding()
            ) {
                // Pinned header outside verticalScroll with scroll-revealed 1dp hairline
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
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

                    HorizontalDivider(
                        thickness = 1.dp,
                        color = MaterialTheme.colorScheme.outline.copy(alpha = headerDividerAlpha)
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(scrollState)
                        .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    PackManagerSection(
                        installedPacks = installedPacks,
                        activePack = activePack,
                        remoteCatalog = remoteCatalog,
                        manifestUrl = manifestUrl,
                        isSyncingCatalog = isSyncingCatalog,
                        downloadQueueState = downloadQueueState,
                        importError = importError,
                        onSelectPack = onSelectPack,
                        onRemovePack = onRemovePack,
                        onDownloadRemotePack = onDownloadRemotePack,
                        onCancelDownload = onCancelDownload,
                        onSyncCatalogClick = onSyncCatalogClick,
                        onManifestUrlChange = onManifestUrlChange,
                        onImportClick = onImportClick,
                        embeddedInCard = false,
                        maxVisiblePacks = null
                    )

                    Spacer(modifier = Modifier.height(4.dp))
                }

                val banner = downloadQueueState.latestCompletionBanner
                AnimatedVisibility(
                    visible = banner != null,
                    enter = if (reduceMotion) fadeIn() else expandVertically() + fadeIn(),
                    exit = if (reduceMotion) fadeOut() else shrinkVertically() + fadeOut()
                ) {
                    if (banner != null) {
                        PackCompletionDockedBar(
                            banner = banner,
                            isDark = systemDark,
                            onOpenPack = { onSelectPack(banner.pack) },
                            onDismiss = onDismissCompletionBanner
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PackCompletionDockedBar(
    banner: PackCompletionBanner,
    isDark: Boolean,
    onOpenPack: () -> Unit,
    onDismiss: () -> Unit
) {
    val packName = banner.pack.manifest?.name ?: banner.pack.resortId
    val containerColor = if (isDark) MalamuteColors.PillBgNight else MalamuteColors.PorcelainSubbar

    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = containerColor
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "$packName ready",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                FilledTonalButton(
                    onClick = onOpenPack,
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = "Open",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        maxLines = 1,
                        softWrap = false
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Dismiss ready notice",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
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
    downloadQueueState: PackDownloadQueueState = PackDownloadQueueState(),
    importError: String?,
    onSelectPack: (ExtractedPack) -> Unit,
    onRemovePack: ((ExtractedPack) -> Unit)? = null,
    onDownloadRemotePack: (RemotePackEntry) -> Unit,
    onCancelDownload: (String) -> Unit = {},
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
    var pendingDeletePack by remember { mutableStateOf<ExtractedPack?>(null) }

    val dedupedInstalledPacks = remember(installedPacks, activePack) {
        installedPacks
            .groupBy { it.resortId }
            .values
            .map { group ->
                if (activePack != null && activePack.resortId == group.first().resortId) {
                    group.firstOrNull { it.packHash == activePack.packHash } ?: group.first()
                } else {
                    group.first()
                }
            }
    }

    val remoteByResort = remember(remoteCatalog) {
        remoteCatalog.associateBy { it.resort_id }
    }
    val installedByResort = remember(installedPacks) {
        installedPacks.groupBy { it.resortId }
    }
    val orderedInstalledPacks = remember(dedupedInstalledPacks, activePack) {
        if (activePack == null) {
            dedupedInstalledPacks
        } else {
            dedupedInstalledPacks.sortedByDescending {
                it.resortId == activePack.resortId && it.packHash == activePack.packHash
            }
        }
    }
    val remoteOnlyEntries = remember(remoteCatalog, dedupedInstalledPacks) {
        val installedIds = dedupedInstalledPacks.map { it.resortId }.toSet()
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

    pendingDeletePack?.let { targetPack ->
        RemovePackConfirmationDialog(
            pack = targetPack,
            activePack = activePack,
            installedPacks = dedupedInstalledPacks,
            onConfirm = {
                pendingDeletePack = null
                onRemovePack?.invoke(targetPack)
            },
            onDismiss = { pendingDeletePack = null }
        )
    }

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
                        downloadQueueState = downloadQueueState,
                        embeddedInCard = true,
                        isDark = isDark,
                        onSelectPack = onSelectPack,
                        onRemoveClick = if (onRemovePack != null) {
                            { pendingDeletePack = pack }
                        } else {
                            null
                        },
                        onDownloadRemotePack = onDownloadRemotePack,
                        onCancelDownload = { onCancelDownload(pack.resortId) }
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
                        transferState = resolveTransferState(remote.resort_id, downloadQueueState),
                        embeddedInCard = true,
                        isDark = isDark,
                        onDownloadClick = { onDownloadRemotePack(remote) },
                        onCancelClick = { onCancelDownload(remote.resort_id) }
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
                                downloadQueueState = downloadQueueState,
                                embeddedInCard = false,
                                isDark = isDark,
                                onSelectPack = onSelectPack,
                                onRemoveClick = if (onRemovePack != null) {
                                    { pendingDeletePack = pack }
                                } else {
                                    null
                                },
                                onDownloadRemotePack = onDownloadRemotePack,
                                onCancelDownload = { onCancelDownload(pack.resortId) }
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
                                transferState = resolveTransferState(remote.resort_id, downloadQueueState),
                                embeddedInCard = false,
                                isDark = isDark,
                                onDownloadClick = { onDownloadRemotePack(remote) },
                                onCancelClick = { onCancelDownload(remote.resort_id) }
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

            if (dedupedInstalledPacks.isEmpty()) {
                Button(
                    onClick = onSyncCatalogClick,
                    enabled = !isSyncingCatalog,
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
                    enabled = !isSyncingCatalog,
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
private fun RemovePackConfirmationDialog(
    pack: ExtractedPack,
    activePack: ExtractedPack?,
    installedPacks: List<ExtractedPack>,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    MalamuteTheme(followSystemTheme = true) {
        val isDark = isSystemInDarkTheme()
        val packName = pack.manifest?.name ?: pack.resortId
        val isActive = activePack != null &&
            activePack.resortId == pack.resortId &&
            activePack.packHash == pack.packHash
        val remaining = installedPacks.filterNot { it.resortId == pack.resortId }
        val fallback = remaining.firstOrNull { it.resortId == "mammoth" } ?: remaining.firstOrNull()
        val bodyText = when {
            remaining.isEmpty() ->
                "This is your only installed resort pack. Removing it deletes offline maps and routing data for $packName until you download or import another pack."
            isActive && fallback != null -> {
                val fallbackName = fallback.manifest?.name ?: fallback.resortId
                "Deletes offline maps and routing data for $packName and switches to $fallbackName."
            }
            else ->
                "Deletes offline maps and routing data for $packName. You can download or import it again anytime."
        }

        AlertDialog(
            onDismissRequest = onDismiss,
            shape = RoundedCornerShape(28.dp),
            containerColor = if (isDark) MalamuteColors.PillBgNight else MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = {
                Text(
                    text = "Remove $packName?",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Text(
                    text = bodyText,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 14.sp,
                        lineHeight = 20.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            dismissButton = {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                ) {
                    Text(
                        text = "Cancel",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = onConfirm,
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text(
                        text = "Remove",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                    )
                }
            }
        )
    }
}

private fun resolveTransferState(
    resortId: String,
    queueState: PackDownloadQueueState
): PackRowTransferState {
    val active = queueState.active
    return when {
        active != null && active.resortId == resortId -> when (active.phase) {
            PackTransferPhase.DOWNLOADING -> PackRowTransferState.Downloading(active.bytesRead, active.totalBytes)
            PackTransferPhase.INSTALLING -> PackRowTransferState.Installing
        }
        resortId in queueState.queuedResortIds -> PackRowTransferState.Queued
        else -> PackRowTransferState.None
    }
}

@Composable
private fun InstalledPackRow(
    pack: ExtractedPack,
    activePack: ExtractedPack?,
    remoteByResort: Map<String, RemotePackEntry>,
    installedByResort: Map<String, List<ExtractedPack>>,
    downloadQueueState: PackDownloadQueueState,
    embeddedInCard: Boolean,
    isDark: Boolean,
    onSelectPack: (ExtractedPack) -> Unit,
    onRemoveClick: (() -> Unit)?,
    onDownloadRemotePack: (RemotePackEntry) -> Unit,
    onCancelDownload: () -> Unit
) {
    val isActive = activePack != null &&
        activePack.resortId == pack.resortId &&
        activePack.packHash == pack.packHash
    val remoteMatch = remoteByResort[pack.resortId]
    val latestSameInstalled = installedByResort[pack.resortId]?.any {
        remoteMatch != null && it.packHash.equals(remoteMatch.pack_hash, ignoreCase = true)
    } == true
    val updateEntry = if (remoteMatch != null && !latestSameInstalled) remoteMatch else null
    val transferState = resolveTransferState(pack.resortId, downloadQueueState)
    val isTransferring = transferState != PackRowTransferState.None
    val completionKind = downloadQueueState.recentlyCompleted[pack.resortId]
    val showOpenPill = activePack == null && !isTransferring
    val showUpdatePill = updateEntry != null && !isTransferring

    val manifest = pack.manifest
    val packDisplayName = manifest?.name ?: pack.resortId
    val grading = manifest?.grading_system ?: GradingSystem.NA
    val stats = manifest?.stats
    val fallbackSize = remoteMatch?.size_bytes?.takeIf { it > 0L }
    val sizeBytes by produceState<Long?>(initialValue = fallbackSize, key1 = pack.rootDir) {
        value = withContext(Dispatchers.IO) { directorySizeBytes(pack.rootDir) }
    }

    val metadataText = buildPackMetadataString(
        isActive = isActive,
        completionKind = completionKind,
        stats = stats,
        grading = grading,
        sizeBytes = sizeBytes,
        fallback = pack.packHash.take(10),
        transferState = transferState,
        isInstalledUpdate = true,
        activeColor = MaterialTheme.colorScheme.onPrimaryContainer
    )

    val pills = buildList {
        if (updateEntry != null && !isTransferring) {
            add(PackActionKind.UPDATE to { onDownloadRemotePack(updateEntry) })
        }
        if (showOpenPill) {
            add(PackActionKind.OPEN to { onSelectPack(pack) })
        }
    }

    PackRowShell(
        title = packDisplayName,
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
        actionButtons = pills,
        showDeleteButton = onRemoveClick != null && !isTransferring,
        deleteContentDescription = "Remove $packDisplayName",
        onDeleteClick = onRemoveClick,
        transferState = transferState,
        onCancelClick = onCancelDownload,
        embeddedInCard = embeddedInCard,
        isDark = isDark,
        bodyModifier = Modifier.selectable(
            selected = isActive,
            onClick = { onSelectPack(pack) },
            role = Role.RadioButton
        )
    )
}

@Composable
private fun RemotePackRow(
    entry: RemotePackEntry,
    transferState: PackRowTransferState,
    embeddedInCard: Boolean,
    isDark: Boolean,
    onDownloadClick: () -> Unit,
    onCancelClick: () -> Unit
) {
    val isTransferring = transferState != PackRowTransferState.None
    val metadataText = buildPackMetadataString(
        isActive = false,
        completionKind = null,
        stats = entry.stats,
        grading = entry.grading_system,
        sizeBytes = entry.size_bytes.takeIf { it > 0L },
        fallback = if (entry.size_bytes > 0L) entry.pack_hash.take(10) else "Offline resort pack",
        transferState = transferState,
        isInstalledUpdate = false,
        activeColor = MaterialTheme.colorScheme.onPrimaryContainer
    )

    PackRowShell(
        title = entry.name,
        metadata = metadataText,
        leadingIcon = {
            Icon(
                imageVector = Icons.Outlined.CloudDownload,
                contentDescription = null,
                tint = if (isTransferring) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.70f)
                },
                modifier = Modifier.size(20.dp)
            )
        },
        actionButtons = if (!isTransferring) {
            listOf(PackActionKind.DOWNLOAD to onDownloadClick)
        } else {
            emptyList()
        },
        showDeleteButton = false,
        deleteContentDescription = null,
        onDeleteClick = null,
        transferState = transferState,
        onCancelClick = onCancelClick,
        embeddedInCard = embeddedInCard,
        isDark = isDark,
        bodyModifier = Modifier.clickable(
            enabled = !isTransferring,
            onClickLabel = "Download ${entry.name}",
            role = Role.Button,
            onClick = onDownloadClick
        )
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PackRowShell(
    title: String,
    metadata: AnnotatedString,
    leadingIcon: @Composable () -> Unit,
    actionButtons: List<Pair<PackActionKind, () -> Unit>>,
    showDeleteButton: Boolean,
    deleteContentDescription: String?,
    onDeleteClick: (() -> Unit)?,
    transferState: PackRowTransferState,
    onCancelClick: () -> Unit,
    embeddedInCard: Boolean,
    isDark: Boolean,
    bodyModifier: Modifier
) {
    val fontScale = LocalDensity.current.fontScale
    val isTransferring = transferState != PackRowTransferState.None
    val bodyStartPad = if (embeddedInCard) 0.dp else 14.dp
    val actionIndentStart = if (embeddedInCard) 36.dp else 50.dp
    val progressTrackColor = if (isDark) MalamuteColors.PillBgNight else MalamuteColors.PorcelainSubbar

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val compactStack = maxWidth < 340.dp || fontScale >= 1.2f
        val stackActionPills = !isTransferring && actionButtons.isNotEmpty() && (compactStack || actionButtons.size > 1)
        val inlineActionPills = if (!isTransferring && !stackActionPills) actionButtons else emptyList()

        val hasCancelButton = transferState is PackRowTransferState.Queued ||
            transferState is PackRowTransferState.Downloading
        val hasTrailingIconButton = (showDeleteButton && onDeleteClick != null) || hasCancelButton
        val hasTrailingProgress = transferState is PackRowTransferState.Installing ||
            transferState is PackRowTransferState.Downloading
        val hasTrailingRail = hasTrailingIconButton || hasTrailingProgress || inlineActionPills.isNotEmpty()

        val trailingEndPad = when {
            embeddedInCard -> 0.dp
            hasTrailingIconButton -> 2.dp
            else -> 12.dp
        }
        val bodyEndPad = if (hasTrailingRail) 0.dp else if (embeddedInCard) 0.dp else 14.dp

        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .then(bodyModifier)
                        .padding(
                            start = bodyStartPad,
                            top = 10.dp,
                            bottom = if (stackActionPills) 4.dp else 10.dp,
                            end = bodyEndPad
                        ),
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
                            color = if (isTransferring) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )

                        if (transferState is PackRowTransferState.Downloading ||
                            transferState is PackRowTransferState.Installing
                        ) {
                            Spacer(modifier = Modifier.height(2.dp))
                            DownloadProgressRow(
                                transferState = transferState,
                                trackColor = progressTrackColor
                            )
                        }
                    }
                }

                if (hasTrailingRail) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Row(
                        modifier = Modifier.padding(end = trailingEndPad),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        when (transferState) {
                            is PackRowTransferState.Downloading -> {
                                if (transferState.totalBytes > 0L) {
                                    val pct = ((transferState.bytesRead * 100L) / transferState.totalBytes)
                                        .coerceIn(0L, 100L)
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
                                IconButton(
                                    onClick = onCancelClick,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Cancel $title download",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            PackRowTransferState.Queued -> {
                                IconButton(
                                    onClick = onCancelClick,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Cancel queued $title download",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            PackRowTransferState.Installing -> {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        color = MaterialTheme.colorScheme.primary,
                                        strokeWidth = 2.dp
                                    )
                                }
                            }
                            PackRowTransferState.None -> {
                                for ((kind, clickAction) in inlineActionPills) {
                                    PackRowActionButton(
                                        kind = kind,
                                        isDark = isDark,
                                        onClick = clickAction
                                    )
                                }
                                if (showDeleteButton && onDeleteClick != null) {
                                    IconButton(
                                        onClick = onDeleteClick,
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Delete,
                                            contentDescription = deleteContentDescription ?: "Remove $title",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (stackActionPills) {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = actionIndentStart,
                            end = if (embeddedInCard) 0.dp else 14.dp,
                            bottom = 8.dp
                        ),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    for ((kind, clickAction) in actionButtons) {
                        PackRowActionButton(
                            kind = kind,
                            isDark = isDark,
                            alignStart = true,
                            onClick = clickAction
                        )
                    }
                }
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
        PackActionKind.OPEN -> "Open"
        PackActionKind.UPDATE -> "Update"
        PackActionKind.DOWNLOAD -> "Download"
    }
    val containerColor = when (kind) {
        PackActionKind.OPEN, PackActionKind.UPDATE -> MaterialTheme.colorScheme.primaryContainer
        PackActionKind.DOWNLOAD -> if (isDark) MalamuteColors.PillBgNight else MalamuteColors.PillBgDay
    }
    val borderColor = when (kind) {
        PackActionKind.OPEN, PackActionKind.UPDATE -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
        PackActionKind.DOWNLOAD -> MaterialTheme.colorScheme.outline
    }
    val textColor = when (kind) {
        PackActionKind.OPEN, PackActionKind.UPDATE -> MaterialTheme.colorScheme.onPrimaryContainer
        PackActionKind.DOWNLOAD -> MaterialTheme.colorScheme.onSurface
    }
    val interactionModifier = if (onClick != null) {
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
    transferState: PackRowTransferState,
    trackColor: Color
) {
    if (transferState is PackRowTransferState.Downloading && transferState.totalBytes > 0L) {
        val frac = (transferState.bytesRead.toFloat() / transferState.totalBytes.toFloat()).coerceIn(0f, 1f)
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
    completionKind: PackCompletionKind?,
    stats: PackStats?,
    grading: GradingSystem,
    sizeBytes: Long?,
    fallback: String,
    transferState: PackRowTransferState,
    isInstalledUpdate: Boolean,
    activeColor: Color
): AnnotatedString = buildAnnotatedString {
    when (transferState) {
        is PackRowTransferState.Queued -> {
            append("Queued")
            if (sizeBytes != null && sizeBytes > 0L) {
                append(" · ")
                append(UnitFormatter.formatFileSize(sizeBytes))
            }
            return@buildAnnotatedString
        }
        is PackRowTransferState.Downloading -> {
            when {
                transferState.totalBytes > 0L -> {
                    append("Downloading · ")
                    append(UnitFormatter.formatFileSize(transferState.bytesRead))
                    append(" / ")
                    append(UnitFormatter.formatFileSize(transferState.totalBytes))
                }
                isInstalledUpdate -> append("Updating…")
                else -> append("Downloading…")
            }
            return@buildAnnotatedString
        }
        is PackRowTransferState.Installing -> {
            append("Installing…")
            return@buildAnnotatedString
        }
        PackRowTransferState.None -> Unit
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
    } else if (completionKind != null) {
        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = activeColor)) {
            append(if (completionKind == PackCompletionKind.UPDATED) "Updated" else "Ready")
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
