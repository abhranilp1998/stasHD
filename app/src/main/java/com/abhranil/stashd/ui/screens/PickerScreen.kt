package com.abhranil.stashd.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abhranil.stashd.BuildConfig
import com.abhranil.stashd.data.db.ActiveBatchExists
import com.abhranil.stashd.data.db.DownloadDao
import com.abhranil.stashd.data.drive.*
import com.abhranil.stashd.data.settings.Settings
import com.abhranil.stashd.data.settings.SettingsStore
import com.abhranil.stashd.download.core.NewBatch
import com.abhranil.stashd.download.core.PickedItem
import com.abhranil.stashd.download.worker.DownloadNotifier.Companion.formatBytes
import com.abhranil.stashd.ui.components.Overline
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import com.abhranil.stashd.R
import com.abhranil.stashd.ui.theme.StashdThemeExt
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class PickerViewModel @Inject constructor(
    private val documents: PickerRepository,
    private val grants: PickerGrants,
    private val settingsStore: SettingsStore,
    private val dao: DownloadDao,
) : ViewModel() {
    val settings = settingsStore.settings.stateIn(viewModelScope, SharingStarted.Eagerly, Settings())
    var selection by mutableStateOf<List<DriveItem>>(emptyList())
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    var blockedBy by mutableStateOf<Long?>(null)
        private set

    var shared by mutableStateOf(false)
        private set
    var showLink by mutableStateOf(false)
    var link by mutableStateOf("")

    fun receive(share: IncomingShare) {
        if (busy) {
            error = "Still processing your selection. Share again when it finishes."
            return
        }
        selection = emptyList()
        blockedBy = null
        shared = false
        error = null
        link = ""
        showLink = false
        when (share) {
            is IncomingShare.Files -> select(share.uris, fromShare = true)
            is IncomingShare.Link -> { link = share.url; showLink = true }
            is IncomingShare.Invalid -> error = share.message
        }
    }

    fun select(uris: List<Uri>) = select(uris, fromShare = false)
    private fun select(uris: List<Uri>, fromShare: Boolean) {
        if (busy || uris.isEmpty()) return
        shared = fromShare
        showLink = false
        link = ""
        busy = true
        error = null
        blockedBy = null
        selection = emptyList()
        viewModelScope.launch {
            try {
                selection = uris.distinct().map {
                    if (fromShare) documents.sharedFile(it) else documents.fileMetadata(it.toString(), null)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: DriveError.Forbidden) { error = e.message; shared = false }
            catch (_: Exception) { shared = false; error = "Couldn’t read this selection. Check the file provider and choose again." }
            finally { busy = false }
        }
    }

    fun destination(uri: Uri) = viewModelScope.launch {
        try { settingsStore.setDestination(uri.toString()); error = null }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = "Couldn’t save the folder choice. Please try again." }
    }

    fun notificationRequested() = viewModelScope.launch { settingsStore.markNotificationsAsked() }

    fun start(unmetered: Boolean, skipExisting: Boolean, onStarted: (Long) -> Unit) {
        val dest = settings.value.lastDestTreeUri ?: return
        if (busy || selection.isEmpty()) return
        if (selection.any { it.isFolder && isInsideSource(it.id.toUri(), dest.toUri()) }) {
            error = "Choose a destination outside the source folder."
            return
        }
        busy = true
        error = null
        blockedBy = null
        viewModelScope.launch {
            try {
                dao.activeBatchId()?.let { throw ActiveBatchExists(it) }
                val batch = NewBatch(
                    if (shared) SHARE_ROOT_ID else PICKER_ROOT_ID, selection.singleOrNull()?.name ?: "${selection.size} selected files",
                    selection.map { PickedItem(it, emptyList()) }, dest, keepStructure = true,
                    wifiOnly = !shared && unmetered, skipExisting = skipExisting,
                )
                val id = if (shared) grants.startShared(batch) else grants.start(batch)
                shared = false
                selection = emptyList()
                onStarted(id)
            } catch (e: CancellationException) { throw e }
            catch (e: ActiveBatchExists) {
                blockedBy = e.batchId
                error = "Finish or cancel the active download first."
            } catch (e: DriveError.Forbidden) {
                error = e.message
            } catch (_: SecurityException) {
                error = if (shared) "Access expired. Share the files again." else "Android couldn’t keep read access. Choose the source again or use another file provider."
            } catch (_: Exception) {
                blockedBy = dao.activeBatchId()
                error = "Couldn’t start this download. Check Downloads before trying again."
            } finally { busy = false }
        }
    }
}

@Composable
fun PickerScreen(
    onBack: (() -> Unit)?,
    onDownloads: (Long?) -> Unit,
    onHistory: () -> Unit,
    onHelp: () -> Unit,
    incomingShare: IncomingShare?,
    onShareHandled: (IncomingShare) -> Unit,
    onDrive: ((String?) -> Unit)? = null,
    vm: PickerViewModel = hiltViewModel(),
) {
    LaunchedEffect(incomingShare) {
        incomingShare?.let { vm.receive(it); onShareHandled(it) }
    }
    val settings by vm.settings.collectAsState()
    val context = LocalContext.current
    val preview = BuildConfig.BUILD_TYPE == "preview"
    val selected = vm.selection
    val dest = settings.lastDestTreeUri
    var unmetered by rememberSaveable { mutableStateOf(false) }
    var skip by rememberSaveable { mutableStateOf(false) }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), vm::select)
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let { uri -> vm.select(listOf(uri)) } }
    val destination = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && selected.any { it.isFolder && isInsideSource(it.id.toUri(), uri) }) {
            vm.error = "Choose a destination outside the source folder."
        } else if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                vm.destination(uri)
            } catch (_: SecurityException) { vm.error = "Choose a writable folder that allows lasting access." }
        }
    }
    var awaitingPermission by remember { mutableStateOf<List<DriveItem>?>(null, referentialEqualityPolicy()) }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Only start the selection the user actually reviewed.
        if (awaitingPermission === vm.selection) vm.start(unmetered, skip, onDownloads)
        awaitingPermission = null
    }
    fun launchPicker(action: () -> Unit) {
        try { action() }
        catch (_: android.content.ActivityNotFoundException) { vm.error = "Enable the Android Files app to choose files." }
        catch (_: SecurityException) { vm.error = "Your device blocked the Android file picker." }
    }
    Scaffold(topBar = {
        if (onBack == null) Row(
            Modifier.fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 640.dp).fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(Brush.linearGradient(StashdThemeExt.colors.progressGradient)),
                contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_stashd_mark), null, Modifier.size(23.dp), tint = MaterialTheme.colorScheme.onPrimary)
            }
            Spacer(Modifier.width(10.dp))
            Text("Stashd", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
            IconButton(onClick = { onDownloads(null) }) { Icon(Icons.Rounded.Downloading, "Downloads") }
            IconButton(onClick = onHistory) { Icon(Icons.Rounded.History, "History") }
            IconButton(onClick = onHelp) { Icon(Icons.Rounded.Info, "Help and permissions") }
        } else StashdTopBar("Stashd", onBack, actions = {
            IconButton(onClick = { onDownloads(null) }) { Icon(Icons.Rounded.Downloading, "Downloads") }
            IconButton(onClick = onHistory) { Icon(Icons.Rounded.History, "History") }
            IconButton(onClick = onHelp) { Icon(Icons.Rounded.Info, "Help and permissions") }
        })
    }, containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).wrapContentWidth(Alignment.CenterHorizontally)
                .widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (preview) Overline("Android preview", color = MaterialTheme.colorScheme.primary)
            Text(if (vm.shared && selected.isNotEmpty()) "Review shared files" else "Save a copy", style = MaterialTheme.typography.displayMedium)
            Text(if (vm.shared && selected.isNotEmpty()) "Keep Stashd open until the copy finishes. Shared access is temporary. To copy again, share the files again."
                else if (onDrive != null) "Choose files on this device or browse Google Drive. You can sync your selection later from History."
                else "Select files on this device or open the Files menu for connected apps like Google Drive.",
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            vm.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            vm.blockedBy?.let { id -> OutlinedButton(onClick = { onDownloads(id) }) { Text("Open active download") } }
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.large).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Overline("01    Source", color = MaterialTheme.colorScheme.primary)
                if (selected.isEmpty()) {
                    Text("Choose files or a folder with its subfolders.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    var showAll by remember(selected) { mutableStateOf(false) }
                    (if (showAll) selected else selected.take(3)).forEach { item ->
                        Text(item.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (selected.size > 3) TextButton(onClick = { showAll = !showAll }) {
                        Text(if (showAll) "Show fewer" else "Show all ${selected.size} files")
                    }
                    Text(when {
                        selected.any { it.isFolder } -> "Includes subfolders. Empty folders are skipped."
                        selected.any { it.size == null } -> "${selected.size} selected · size unavailable"
                        else -> "${selected.size} selected · ${formatBytes(selected.sumOf { it.size ?: 0L })}"
                    }, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SourceButton("Files", Icons.Rounded.Description, !vm.busy, Modifier.weight(1f)) { launchPicker { files.launch(arrayOf("*/*")) } }
                    SourceButton("Folder", Icons.Rounded.Folder, !vm.busy, Modifier.weight(1f)) { launchPicker { folder.launch(null) } }
                }
                if (preview && selected.isEmpty()) DriveHandoff(vm, onDrive)
            }
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.large).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Overline("02    Save to", color = MaterialTheme.colorScheme.primary)
                if (dest == null) Text("Choose a separate folder for your copies.", style = MaterialTheme.typography.bodyMedium)
                else Text(Uri.decode(dest).substringAfter("/tree/").replaceFirst("primary:", "Internal storage / "), style = MaterialTheme.typography.titleSmall)
                OutlinedButton(onClick = { launchPicker { destination.launch(null) } }, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.FolderOpen, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (dest == null) "Choose destination" else "Change destination")
                }
            }
            if (!vm.shared) PickerOption("Unmetered networks only", unmetered) { unmetered = it }
            PickerOption("Skip matching names and sizes", skip) { skip = it }
            if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Button(
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                enabled = !vm.busy && selected.isNotEmpty() && dest != null,
                onClick = {
                    if (Build.VERSION.SDK_INT >= 33 && !settings.notificationsAsked &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        awaitingPermission = selected
                        vm.notificationRequested()
                        notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else vm.start(unmetered, skip, onDownloads)
                },
            ) { Text("Start download") }
            Text(if (vm.shared) "Your destination may sync copies to the cloud. The sending app controls access. Notifications are optional."
                else "Stashd keeps read access for retries while your selection is in History. Your destination may sync files to the cloud. Notifications are optional.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        }
    }
}

@Composable
private fun PickerOption(label: String, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = enabled, onCheckedChange = null)
    }
}

@Composable
private fun SourceButton(
    label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean,
    modifier: Modifier, onClick: () -> Unit,
) {
    FilledTonalButton(
        onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 56.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 12.dp), shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer),
    ) {
        Icon(icon, null, Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        Text(label)
    }
}

@Composable
private fun DriveHandoff(vm: PickerViewModel, onDrive: ((String?) -> Unit)?) {
    val context = LocalContext.current
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        if (onDrive != null && !vm.showLink) {
            TextButton(onClick = { onDrive(null) }, enabled = !vm.busy) {
                Icon(Icons.Rounded.Cloud, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Google Drive")
            }
        }
        TextButton(onClick = { vm.showLink = !vm.showLink; vm.link = ""; vm.error = null }, enabled = !vm.busy) {
            Icon(Icons.Rounded.Link, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (vm.showLink) "Close link" else "Open a Drive link")
        }
    }
    if (!vm.showLink) return
    val target = remember(vm.link) { driveHandoffUrl(vm.link) }
    Text(if (onDrive != null) "Browse a folder here with Google access, or open the link in another app. A link alone doesn’t grant access."
        else "Opens outside Stashd. To save a copy, share the actual files back to Stashd Preview or select them with Files. A link alone doesn’t grant access.",
        style = MaterialTheme.typography.bodyMedium)
    OutlinedTextField(
        value = vm.link, onValueChange = { vm.link = it; vm.error = null },
        label = { Text("Drive file or folder link") },
        singleLine = true, modifier = Modifier.fillMaxWidth(),
        isError = vm.link.isNotBlank() && target == null,
    )
    if (vm.link.isNotBlank() && target == null) Text("Use a drive.google.com file or folder link.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    if (onDrive != null && target != null && LinkParser.parse(target)?.isFolder == true) {
        OutlinedButton(onClick = {
            vm.link = ""
            vm.showLink = false
            onDrive(target)
        }, modifier = Modifier.fillMaxWidth()) { Text("Browse in Stashd") }
    }
    Button(onClick = {
        if (target != null) {
            val intent = Intent(Intent.ACTION_VIEW, target.toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
            try {
                context.startActivity(intent)
                vm.link = ""
                vm.showLink = false
            } catch (_: android.content.ActivityNotFoundException) {
                vm.error = "Enable Google Drive or a browser to open this link."
            } catch (_: SecurityException) {
                vm.error = "Android blocked this link. Open it from Drive instead."
            }
        }
    }, enabled = target != null, modifier = Modifier.fillMaxWidth()) {
        Text("Open in Drive or browser")
        Spacer(Modifier.width(8.dp))
        Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(18.dp))
    }
}
