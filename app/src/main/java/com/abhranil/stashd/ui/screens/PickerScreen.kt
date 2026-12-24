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

    // Until Start, only the temporary read permission from the system picker is needed.
    fun select(uris: List<Uri>) {
        if (busy || uris.isEmpty()) return
        busy = true
        error = null
        blockedBy = null
        selection = emptyList()
        viewModelScope.launch {
            try {
                selection = uris.distinct().map { documents.fileMetadata(it.toString(), null) }
            } catch (e: CancellationException) { throw e }
            catch (e: DriveError.Forbidden) { error = e.message }
            catch (_: Exception) { error = "Couldn’t read this selection. Check the file provider and choose again." }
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
                    PICKER_ROOT_ID, selection.singleOrNull()?.name ?: "${selection.size} selected files",
                    selection.map { PickedItem(it, emptyList()) }, dest, keepStructure = true,
                    wifiOnly = unmetered, skipExisting = skipExisting,
                )
                val id = grants.start(batch)
                selection = emptyList()
                onStarted(id)
            } catch (e: CancellationException) { throw e }
            catch (e: ActiveBatchExists) {
                blockedBy = e.batchId
                error = "Finish or cancel the active download first."
            } catch (_: SecurityException) {
                error = "Android couldn’t keep read access. Choose the source again or use another file provider."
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
    onDrive: (() -> Unit)?,
    vm: PickerViewModel = hiltViewModel(),
) {
    val settings by vm.settings.collectAsState()
    val context = LocalContext.current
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
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        vm.start(unmetered, skip, onDownloads)
    }
    fun launchPicker(action: () -> Unit) {
        try { action() }
        catch (_: android.content.ActivityNotFoundException) { vm.error = "Enable the Android Files app to choose files." }
        catch (_: SecurityException) { vm.error = "Your device blocked the Android file picker." }
    }
    Scaffold(topBar = {
        StashdTopBar("Stashd", onBack, actions = {
            IconButton(onClick = { onDownloads(null) }) { Icon(Icons.Rounded.Downloading, "Downloads") }
            IconButton(onClick = onHistory) { Icon(Icons.Rounded.History, "History") }
            IconButton(onClick = onHelp) { Icon(Icons.Rounded.Info, "Help and permissions") }
        })
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (BuildConfig.BUILD_TYPE == "preview") Overline("Android preview", color = MaterialTheme.colorScheme.primary)
            Text("Save a copy", style = MaterialTheme.typography.headlineMedium)
            Text("Choose files from your phone or a connected app like Google Drive. Open the picker’s menu to switch locations.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.large).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Overline("1   Source")
                if (selected.isEmpty()) {
                    Text("Select one or more files, or a folder with its subfolders. Some providers only offer files.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    selected.take(3).forEach { item ->
                        Text(item.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (selected.size > 3) Text("+ ${selected.size - 3} more")
                    Text(when {
                        selected.any { it.isFolder } -> "Includes subfolders. Empty folders are skipped."
                        selected.any { it.size == null } -> "${selected.size} selected · size unavailable"
                        else -> "${selected.size} selected · ${formatBytes(selected.sumOf { it.size ?: 0L })}"
                    }, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { launchPicker { files.launch(arrayOf("*/*")) } }, enabled = !vm.busy, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.Description, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Files")
                    }
                    OutlinedButton(onClick = { launchPicker { folder.launch(null) } }, enabled = !vm.busy, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.Folder, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Folder")
                    }
                }
            }
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.large).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Overline("2   Save to")
                if (dest != null) Text(Uri.decode(dest).substringAfter("/tree/").replaceFirst("primary:", "Internal storage / "), style = MaterialTheme.typography.titleSmall)
                OutlinedButton(onClick = { launchPicker { destination.launch(null) } }, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) {
                    Text(if (dest == null) "Choose destination" else "Change destination")
                }
            }
            PickerOption("Unmetered networks only", unmetered) { unmetered = it }
            PickerOption("Skip matching names and sizes", skip) { skip = it }
            vm.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            vm.blockedBy?.let { id -> OutlinedButton(onClick = { onDownloads(id) }) { Text("Open active download") } }
            if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Button(
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                enabled = !vm.busy && selected.isNotEmpty() && dest != null,
                onClick = {
                    if (Build.VERSION.SDK_INT >= 33 && !settings.notificationsAsked &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        vm.notificationRequested()
                        notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else vm.start(unmetered, skip, onDownloads)
                },
            ) { Text("Start download") }
            Text("Stashd keeps read access for retries while the download is in History. It writes copies and temporary files to your chosen destination. Notifications are optional.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            onDrive?.let { OutlinedButton(onClick = it, modifier = Modifier.fillMaxWidth()) { Text("Open a Google Drive link") } }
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
