package com.abhranil.stashd.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.abhranil.stashd.data.drive.DriveItem
import com.abhranil.stashd.download.worker.DownloadNotifier.Companion.formatBytes
import com.abhranil.stashd.ui.components.IconTile
import com.abhranil.stashd.ui.components.Overline
import com.abhranil.stashd.ui.components.PlaceholderNote
import com.abhranil.stashd.ui.components.rememberConsentLauncher
import com.abhranil.stashd.ui.theme.StashdRadii
import com.abhranil.stashd.ui.theme.StashdThemeExt

/**
 * Screen 3 · Folder browser, with screen 4 (destination and options) as a bottom sheet.
 * Tap a folder row to enter it; the checkbox selects. Back / breadcrumb climbs. Selection is kept across folders.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(onBack: () -> Unit, onOpenDownload: (Long) -> Unit, vm: BrowserViewModel = hiltViewModel()) {
    val state by vm.state.collectAsState()
    val starting by vm.starting.collectAsState()
    var showSheet by rememberSaveable { mutableStateOf(false) }
    val launchConsent = rememberConsentLauncher(vm::onConsentResult)

    BackHandler(enabled = state.stack.size > 1) { vm.back() }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.notice) { state.notice?.let { snackbar.showSnackbar(it); vm.clearNotice() } }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { StashdTopBar(state.current.name, onBack = { if (!vm.back()) onBack() }) },
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            AnimatedVisibility(state.selected.isNotEmpty()) { SelectionBar(state, onClear = vm::clearSelection, onDownload = { showSheet = true }) }
        },
    ) { padding ->
        val preferences by vm.settings.collectAsState()
        // A fixed guide can consume the entire list viewport in landscape or with large text.
        // Keep every browsing and recovery control in the same scroll container.
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = { if (state.content is FolderContent.Loaded) vm.refresh() },
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            androidx.compose.runtime.key(state.stack) {
                val listModifier = if (state.content is FolderContent.Loaded) Modifier.testTag("folder-items") else Modifier
                LazyColumn(listModifier.fillMaxSize()) {
                    item { Breadcrumbs(state.stack, onCrumb = vm::goTo) }
                    item { WholeFolderRow(state, onToggle = vm::toggleCurrentFolder) }
                    if (preferences.guideStep < 6) item {
                        GuideCard(step = if (state.selected.isEmpty()) 1 else 2, onSkip = vm::dismissGuide)
                    }
                    when (val c = state.content) {
                        is FolderContent.Loading -> item {
                            CenterState {
                                CircularProgressIndicator()
                                Spacer(Modifier.height(16.dp))
                                Text(if (c.itemsSoFar > 0) "Loading… ${c.itemsSoFar} items so far" else "Loading folder…", style = MaterialTheme.typography.bodyMedium)
                                if (c.retryingIn > 0) {
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        "Drive is busy. Trying again in ${(c.retryingIn + 999) / 1000} s…",
                                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        is FolderContent.Error -> item {
                            CenterState {
                                Icon(if (c.needsConsent) Icons.Rounded.Lock else Icons.Rounded.CloudOff, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(40.dp))
                                Spacer(Modifier.height(12.dp))
                                Text(c.message, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                                Spacer(Modifier.height(16.dp))
                                if (c.needsConsent) Button(onClick = { c.consentIntent?.let(launchConsent) ?: vm.requestAccess(launchConsent) }) { Text("Grant Drive access") }
                                else Button(onClick = vm::retry) { Text("Retry") }
                            }
                        }
                        is FolderContent.Loaded -> folderItems(c, state, vm)
                    }
                }
            }
        }
    }

    if (showSheet) {
        ModalBottomSheet(
            onDismissRequest = { if (!starting) { vm.clearStartError(); showSheet = false } },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = StashdRadii.sheetTop,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            DestinationSheet(
                vm = vm,
                summary = selectionSummary(state),
                count = state.selected.size,
                onCancel = { showSheet = false },
                starting = starting,
                onOpenDownload = { id -> vm.clearStartError(); showSheet = false; onOpenDownload(id) },
            )
        }
    }
}

/** "Download this folder": selects the folder on screen (the linked root at top level) as one item. */
@Composable
private fun WholeFolderRow(state: BrowserUiState, onToggle: () -> Unit) {
    val via = state.currentFolderIncludedViaAncestor
    val on = state.currentFolderSelected || via != null
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            .background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.medium)
            .clickable(enabled = via == null, onClick = onToggle)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = on, enabled = via == null, onCheckedChange = { onToggle() }, modifier = Modifier.semantics { contentDescription = "Select folder ${state.current.name}" })
        Icon(Icons.Rounded.Download, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                if (state.stack.size == 1) "Download this whole folder" else "Download this folder",
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                when {
                    via != null -> "Included via \u201c${via.name}\u201d"
                    state.currentFolderSelected -> "Everything in \u201c${state.current.name}\u201d, incl. subfolders"
                    else -> "Or tick individual items below"
                },
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun selectionSummary(s: BrowserUiState): String = buildList {
    if (s.selectedFolders > 0) add("${s.selectedFolders} folder${if (s.selectedFolders == 1) "" else "s"}")
    if (s.selectedFiles > 0) add("${s.selectedFiles} file${if (s.selectedFiles == 1) "" else "s"} \u00b7 ${formatBytes(s.selectedFileBytes)}")
}.joinToString(" + ")

@Composable
private fun Breadcrumbs(stack: List<Crumb>, onCrumb: (Int) -> Unit) {
    if (stack.size < 2) return
    val listState = rememberLazyListState()
    LaunchedEffect(stack.size) { listState.animateScrollToItem(stack.lastIndex) }
    LazyRow(state = listState, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        itemsIndexed(stack, key = { i, c -> "$i-${c.id}" }) { i, crumb ->
            if (i > 0) Icon(Icons.Rounded.ChevronRight, null, tint = StashdThemeExt.colors.muted, modifier = Modifier.size(18.dp))
            val last = i == stack.lastIndex
            TextButton(onClick = { onCrumb(i) }, enabled = !last) {
                Text(
                    crumb.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (last) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.width(IntrinsicCrumbWidth),
                )
            }
        }
    }
}

private val IntrinsicCrumbWidth = 140.dp

@Composable
internal fun CenterState(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) { content() }
    }
}

private fun LazyListScope.folderItems(c: FolderContent.Loaded, state: BrowserUiState, vm: BrowserViewModel) {
    val covered = state.coveringFolder != null
    if (c.items.isEmpty() && c.incomplete == null) item {
        CenterState {
            Icon(Icons.Rounded.FolderOff, null, tint = StashdThemeExt.colors.muted, modifier = Modifier.size(40.dp))
            Spacer(Modifier.height(12.dp))
            Text("This folder is empty.", style = MaterialTheme.typography.bodyMedium)
            Text("Pull down to refresh.", style = MaterialTheme.typography.labelMedium, color = StashdThemeExt.colors.muted)
        }
    }
    if (c.fromCache) item { PlaceholderNote("Offline: showing the last saved list for this folder.", Modifier.padding(8.dp)) }
    c.incomplete?.let { inc ->
        item(key = "notice:incomplete") {
            Row(
                Modifier.fillMaxWidth().padding(8.dp)
                    .background(StashdThemeExt.colors.warningContainer, MaterialTheme.shapes.medium)
                    .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    when (inc.reason) {
                        Incomplete.Reason.PAGE_LIMIT -> "Listing incomplete: showing the first ${c.items.size} items. More remain."
                        Incomplete.Reason.DRIVE_INCOMPLETE_SEARCH -> "Listing incomplete: Drive says some items may be missing."
                    },
                    style = MaterialTheme.typography.labelMedium, color = StashdThemeExt.colors.warning, modifier = Modifier.weight(1f),
                )
                if (inc.nextPageToken != null) TextButton(onClick = vm::continueListing) { Text("Continue") }
                else TextButton(onClick = vm::retry) { Text("Retry") }
            }
        }
    }
    items(c.items, key = DriveItem::id) { item ->
        val on = covered || state.isChecked(item)
        val rowColor by animateColorAsState(if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f) else MaterialTheme.colorScheme.background, label = "Selection highlight")
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)
                .background(rowColor, MaterialTheme.shapes.medium)
                .clickable { if (item.isFolder) vm.open(item) else vm.toggle(item) }
                .padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = on, enabled = !covered, onCheckedChange = { vm.toggle(item) }, modifier = Modifier.semantics { contentDescription = "Select ${item.name}" })
            when {
                item.isFolder -> IconTile(Icons.Rounded.Folder, MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.secondaryContainer, size = 40.dp)
                item.mimeType.startsWith("audio/") -> IconTile(Icons.Rounded.AudioFile, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer, size = 40.dp)
                item.name.endsWith(".rar") || item.name.endsWith(".zip") || item.name.endsWith(".7z") ->
                    IconTile(Icons.Rounded.FolderZip, StashdThemeExt.colors.warning, StashdThemeExt.colors.warningContainer, size = 40.dp)
                else -> IconTile(Icons.AutoMirrored.Rounded.InsertDriveFile, MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.surfaceContainerHigh, size = 40.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(item.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    when {
                        item.isShortcut && item.isFolder -> "Shortcut to folder"
                        item.isShortcut -> "Shortcut"
                        item.isFolder -> "Folder"
                        item.isGoogleDoc -> "Google Docs file (export in a later version)"
                        !item.canDownload -> "Owner disabled downloads"
                        else -> formatBytes(item.size ?: 0L)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (on) MaterialTheme.colorScheme.onSurface else StashdThemeExt.colors.muted,
                )
            }
            if (item.isFolder) Icon(Icons.Rounded.ChevronRight, "Open", tint = StashdThemeExt.colors.muted)
        }
    }
    item { Spacer(Modifier.height(16.dp)) }
}

@Composable
private fun SelectionBar(state: BrowserUiState, onClear: () -> Unit, onDownload: () -> Unit) {
    Column(
        Modifier.navigationBarsPadding().padding(12.dp).fillMaxWidth().animateContentSize()
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.large)
            .padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column {
            Text("${state.selected.size} selected", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Text(selectionSummary(state), style = MaterialTheme.typography.titleSmall, maxLines = 2)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onClear) { Text("Clear") }
            Button(onClick = onDownload, modifier = Modifier.weight(1f)) {
                Icon(Icons.Rounded.Download, null); Spacer(Modifier.width(8.dp)); Text("Review download")
            }
        }
    }
}

/** Screen 4 · Destination and options. */
@Composable
private fun DestinationSheet(
    vm: BrowserViewModel, summary: String, count: Int, starting: Boolean,
    onCancel: () -> Unit, onOpenDownload: (Long) -> Unit,
) {
    val settings by vm.settings.collectAsState()
    val startError by vm.startError.collectAsState()
    val context = LocalContext.current
    // UIDT/foreground downloads show a progress notification; ask once (Android 13+), start either way.
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.startDownload(onOpenDownload) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                vm.setDestination(uri.toString())
            } catch (_: SecurityException) { vm.reportStartError("Folder access could not be saved. Choose a writable folder again.") }
        }
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Download $count ${if (count == 1) "item" else "items"}", style = MaterialTheme.typography.titleLarge)
        Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Stashd creates local copies. Google Docs/Sheets/Slides and empty folders are omitted. Folder sizes are known after scanning.", style = MaterialTheme.typography.bodyMedium)
        Text("Folder access lets Stashd write, resume, rename and remove its unfinished files inside the location you choose.", style = MaterialTheme.typography.bodyMedium)
        Overline("Save to")
        Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background, StashdRadii.listCard).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(if (settings.lastDestTreeUri == null) "No folder chosen" else "Chosen folder", style = MaterialTheme.typography.titleSmall)
                Text(settings.lastDestTreeUri?.let { Uri.decode(it).substringAfterLast(':') } ?: "Pick e.g. Music/Drive", style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(onClick = { picker.launch(null) }) { Text("Change") }
        }
        Overline("Options")
        OptionRow("Keep folder structure", "Keep the selected folders and subfolders", settings.keepStructure, vm::setKeepStructure)
        OptionRow("Unmetered networks only", "Wait when the connection is marked as metered", settings.wifiOnly, vm::setWifiOnly)
        OptionRow("Skip files already on phone", "Matched by name and size", settings.skipExisting, vm::setSkipExisting)
        Text("Notifications show progress and Pause/Cancel controls. Downloads still work if you decline; reopen Stashd for controls.", style = MaterialTheme.typography.bodyMedium)
        startError?.let { error ->
            Text(error.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            error.activeBatchId?.let { id ->
                OutlinedButton(onClick = { onOpenDownload(id) }) { Text("Open active download") }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(enabled = !starting, onClick = { vm.clearStartError(); onCancel() }) { Text("Cancel") }
            Button(
                onClick = {
                    val needsAsk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        !settings.notificationsAsked && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    if (needsAsk) { vm.markNotificationsAsked(); notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS) } else vm.startDownload(onOpenDownload)
                },
                enabled = count > 0 && !starting && settings.lastDestTreeUri != null,
                modifier = Modifier.weight(1f),
            ) { Text(if (starting) "Starting…" else "Start download") }
        }
    }
}

@Composable
private fun OptionRow(title: String, detail: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(value = value, role = Role.Switch, onValueChange = onChange), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = value, onCheckedChange = null)
    }
}
