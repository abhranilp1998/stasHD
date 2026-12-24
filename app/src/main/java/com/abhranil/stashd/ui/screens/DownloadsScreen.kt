package com.abhranil.stashd.ui.screens

import android.app.PendingIntent
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.abhranil.stashd.data.auth.AuthorizationOutcome
import com.abhranil.stashd.data.auth.ConsentResult
import com.abhranil.stashd.data.auth.DriveAuthorizer
import com.abhranil.stashd.data.auth.SelectedAccount
import com.abhranil.stashd.data.drive.DriveMode
import com.abhranil.stashd.data.drive.isPickerSource
import com.abhranil.stashd.data.drive.isDeviceSync
import com.abhranil.stashd.data.drive.SHARE_ROOT_ID
import com.abhranil.stashd.data.drive.isAndroidSource
import com.abhranil.stashd.data.drive.isInsideSource
import com.abhranil.stashd.data.drive.OVERLAPPING_DESTINATION
import com.abhranil.stashd.ui.components.rememberConsentLauncher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import androidx.lifecycle.SavedStateHandle

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abhranil.stashd.data.db.ActiveBatchExists
import com.abhranil.stashd.data.db.BatchState
import com.abhranil.stashd.data.db.BatchTotals
import com.abhranil.stashd.data.db.DownloadBatchEntity
import com.abhranil.stashd.data.db.DownloadDao
import com.abhranil.stashd.data.db.FileTaskEntity
import com.abhranil.stashd.data.db.PauseReason
import com.abhranil.stashd.download.core.DownloadController
import com.abhranil.stashd.download.progress.ProgressBus
import com.abhranil.stashd.download.progress.ProgressSnapshot
import com.abhranil.stashd.download.worker.DownloadNotifier.Companion.formatBytes
import com.abhranil.stashd.download.worker.DownloadNotifier.Companion.formatEta
import com.abhranil.stashd.download.worker.SchedulerSelector
import com.abhranil.stashd.ui.components.GradientProgressBar
import com.abhranil.stashd.ui.components.Overline
import com.abhranil.stashd.ui.theme.StashdRadii
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Screen 5 · the current (or most recent) batch, from Room, with live bytes/speed from [ProgressBus]. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val dao: DownloadDao,
    bus: ProgressBus,
    private val controller: DownloadController,
    private val authorizer: DriveAuthorizer,
    private val account: SelectedAccount,
    private val handle: SavedStateHandle = SavedStateHandle(),
    private val settings: com.abhranil.stashd.data.settings.SettingsStore? = null,
) : ViewModel() {
    val preferences = (settings?.settings ?: flowOf(com.abhranil.stashd.data.settings.Settings()))
        .stateIn(viewModelScope, SharingStarted.Eagerly, com.abhranil.stashd.data.settings.Settings())
    fun hideGuide() = viewModelScope.launch { settings?.setGuideStep(6) }
    private val requestedBatchId = handle.get<Long>("batchId")
    val batch: StateFlow<DownloadBatchEntity?> = (requestedBatchId?.let { dao.batch(it) }
        ?: combine(dao.activeBatch(), dao.history()) { active, history -> active ?: history.firstOrNull() })
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val totals: StateFlow<BatchTotals?> = batch.flatMapLatest { b -> b?.let { dao.totals(it.id) } ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val failed: StateFlow<List<FileTaskEntity>> = batch.flatMapLatest { b -> b?.let { dao.failed(it.id) } ?: flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val cleanupCount = dao.pendingCleanupCount().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)
    val live: StateFlow<ProgressSnapshot?> = bus.snapshot
    val completed = batch.flatMapLatest { b -> b?.let { dao.completed(it.id) } ?: flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    private val _consentIntent = MutableStateFlow<PendingIntent?>(null)
    val consentIntent = _consentIntent.asStateFlow()
    private val _signInRequired = MutableStateFlow(false)
    val signInRequired = _signInRequired.asStateFlow()
    // Android can recreate this screen while Google's consent activity is in front.
    private var consentBatchId: Long?
        get() = handle["pendingConsentBatchId"]
        set(value) { handle["pendingConsentBatchId"] = value }

    fun pause() = act { controller.pause(it) }
    fun resume() { batch.value?.id?.let(::resumeBatch) }
    fun resumeBatch(id: Long): kotlinx.coroutines.Job {
        if (_busy.value) return kotlinx.coroutines.Job().apply { complete() }
        _busy.value = true
        return viewModelScope.launch {
        try {
            val b = dao.batchOnce(id) ?: return@launch
            if (b.state != BatchState.PAUSED) return@launch
            _signInRequired.value = false
            val requiresGoogle = !b.rootFolderId.isAndroidSource()
            if (requiresGoogle && !DriveMode.useFake && account.email() == null) {
                _signInRequired.value = true
                _error.value = "Sign in to Google before resuming this download."
                return@launch
            }
            if (requiresGoogle && (b.pauseReason == PauseReason.AUTH || b.pauseReason == PauseReason.NEEDS_CONSENT)) {
                when (val result = authorizer.authorize()) {
                    AuthorizationOutcome.Granted -> controller.resume(id)
                    is AuthorizationOutcome.NeedsConsent -> { consentBatchId = id; _consentIntent.value = result.pendingIntent }
                    is AuthorizationOutcome.Failed -> { _error.value = result.message; return@launch }
                }
            } else if (b.pauseReason != PauseReason.DESTINATION_REVOKED) controller.resume(id)
            _error.value = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { _error.value = e.message ?: "Couldn't resume this download." }
        finally { _busy.value = false }
        }
    }
    fun consentLaunched() { _consentIntent.value = null }
    fun onConsentResult(code: Int, data: Intent?) {
        when (val result = authorizer.completeConsent(code, data)) {
            ConsentResult.Granted -> consentBatchId?.let { id -> actOn(id) { controller.resume(it) } }
            ConsentResult.Cancelled -> { _error.value = "Drive access is still needed. Tap Resume to try again." }
            is ConsentResult.Denied -> { _error.value = result.message }
        }
        consentBatchId = null
    }
    fun restoreDestination(id: Long, uri: String, persistAccess: () -> Unit = {}) = actOn(id) {
        val current = dao.batchOnce(id)
        check(current?.state == BatchState.PAUSED && current.pauseReason == PauseReason.DESTINATION_REVOKED) {
            "This download no longer needs folder access."
        }
        if (current.rootFolderId.isPickerSource()) {
            val destination = uri.toUri()
            require(dao.items(id).none { isInsideSource(it.nodeId.toUri(), destination) }) {
                OVERLAPPING_DESTINATION
            }
        }
        // Do not retain access for a stale picker result or a rejected source/destination pair.
        try { persistAccess() } catch (_: SecurityException) {
            throw IllegalStateException("Couldn't keep access to that folder. Choose it again.")
        }
        controller.restoreDestination(id, uri)
        controller.resume(id)
    }
    fun cancel() = act { controller.cancel(it) }
    fun retryFailed() = act { controller.retryFailed(it) }
    fun restart(onStarted: (Long) -> Unit) = act { controller.restart(it)?.let(onStarted) }

    private fun act(block: suspend (Long) -> Unit) {
        val id = batch.value?.id ?: return
        actOn(id, block)
    }

    private fun actOn(id: Long, block: suspend (Long) -> Unit) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            try { block(id); _error.value = null } catch (e: CancellationException) { throw e }
            catch (e: Exception) { _error.value = e.message ?: "Couldn't update this download." }
            finally { _busy.value = false }
        }
    }
}

@Composable
fun DownloadsScreen(
    onBack: () -> Unit,
    onNotificationPreview: () -> Unit,
    onHistory: () -> Unit,
    onHelp: () -> Unit = {},
    onSignIn: (Long) -> Unit,
    onRestarted: (Long) -> Unit,
    resumeBatchId: Long? = null,
    onResumeHandled: () -> Unit = {},
    vm: DownloadsViewModel = hiltViewModel(),
) {
    val batch by vm.batch.collectAsState()
    val totals by vm.totals.collectAsState()
    val failed by vm.failed.collectAsState()
    val liveAll by vm.live.collectAsState()
    val error by vm.error.collectAsState()
    val consent by vm.consentIntent.collectAsState()
    val signInRequired by vm.signInRequired.collectAsState()
    val launchConsent = rememberConsentLauncher(vm::onConsentResult)
    val context = LocalContext.current
    var folderBatchId by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<Long?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val id = folderBatchId
        folderBatchId = null
        if (uri != null && id != null) {
            vm.restoreDestination(id, uri.toString()) {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
        }
    }
    LaunchedEffect(consent) { consent?.let { vm.consentLaunched(); launchConsent(it) } }
    LifecycleResumeEffect(resumeBatchId) {
        resumeBatchId?.let { vm.resumeBatch(it); onResumeHandled() }
        onPauseOrDispose { }
    }
    val network by rememberNetworkState()
    val busy by vm.busy.collectAsState()
    val completed by vm.completed.collectAsState()
    val cleanupCount by vm.cleanupCount.collectAsState()
    val preferences by vm.preferences.collectAsState()
    val live = liveAll?.takeIf { it.batchId == batch?.id }

    Scaffold(
        topBar = {
            StashdTopBar("Downloads", onBack = onBack, actions = {
                if (com.abhranil.stashd.BuildConfig.DEBUG) IconButton(onClick = onNotificationPreview) { Icon(Icons.Rounded.Notifications, "Notification preview") }
                IconButton(onClick = onHistory) { Icon(Icons.Rounded.History, "History") }
            })
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        val b = batch
        if (b == null) {
            val instructions = if (com.abhranil.stashd.BuildConfig.BUILD_TYPE == "preview" && DriveMode.useFake)
                "Choose files or a folder with the Android file picker."
            else "Browse Drive or choose files with the Android file picker."
            CenterState { Text("No downloads yet. $instructions", style = MaterialTheme.typography.bodyMedium) }
            return@Scaffold
        }
        val done = live?.bytesDone ?: totals?.doneBytes ?: 0L
        val total = live?.totalBytes?.takeIf { it > 0 } ?: totals?.totalBytes ?: b.totalBytes
        val fraction = when {
            b.state == BatchState.COMPLETED -> 1f
            total > 0 -> (done.toFloat() / total).coerceIn(0f, 1f)
            else -> 0f
        }
        val speed = live?.bytesPerSecond ?: 0.0

        LazyColumn(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (cleanupCount > 0) item {
                Text("$cleanupCount unfinished files still need cleanup. Completed files are safe.")
                androidx.compose.material3.TextButton(onClick = onHelp) { Text("Restore access and retry cleanup") }
            }
            if (preferences.guideStep < 6 && !b.rootFolderId.isAndroidSource()) item {
                GuideCard(if (b.state.isActive) 4 else 5, onSkip = vm::hideGuide)
            }
            item {
                Column(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, StashdRadii.heroCard).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Overline(
                        (if (b.rootFolderId.isDeviceSync()) "Sync · " else "") +
                            (networkWaitLabel(b, network.first, network.second) ?: stateLabel(b, live)),
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(b.rootName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Save location: ${android.net.Uri.decode(b.destTreeUri).substringAfterLast(':')}", style = MaterialTheme.typography.labelMedium)
                    if (b.state == BatchState.EXPANDING) {
                        Text("Scanning folders\u2026 ${live?.foldersScanned ?: 0} scanned, ${live?.totalFiles ?: 0} files found", style = MaterialTheme.typography.bodyMedium)
                        if (live?.expanding == true) androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        else Text("Waiting for Android to start scanning.", style = MaterialTheme.typography.labelMedium)
                    } else {
                        Text("${(fraction * 100).toInt()}%", style = MaterialTheme.typography.displayLarge)
                        Text("${formatBytes(done)} of ${formatBytes(total)}", style = MaterialTheme.typography.bodyMedium)
                        GradientProgressBar(fraction, height = 12.dp)
                        val t = totals
                        if (t != null) {
                            val counted = t.totalFiles - t.skippedFiles
                            Text(
                                buildString {
                                    if (b.rootFolderId.isDeviceSync() && !b.state.isActive) append("${t.doneFiles} saved")
                                    else append("${t.doneFiles}/$counted files")
                                    if (t.failedFiles > 0) { append(" \u00b7 ${t.failedFiles} failed") }
                                    if (t.skippedFiles > 0) { append(" \u00b7 ${t.skippedFiles} skipped") }
                                    if (b.duplicatesRemoved > 0) { append(" \u00b7 ${b.duplicatesRemoved} duplicates merged") }
                                },
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        if (live != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${formatBytes(speed.toLong())}/s", style = MaterialTheme.typography.titleMedium)
                            Text(live.etaSeconds?.let { formatEta(it) + " left" } ?: "\u2013", style = MaterialTheme.typography.titleMedium)
                        }
                        live?.currentFile?.let {
                            Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    b.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
                }
            }
            item {
                if (busy) Text("Updating download…", style = MaterialTheme.typography.labelMedium)
                OutlinedButton(onClick = { openDownloaded(context, b.destTreeUri, folder = true) }) { Text("Open destination folder") }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (b.state) {
                        BatchState.EXPANDING, BatchState.QUEUED, BatchState.RUNNING -> {
                            Button(enabled = !busy, onClick = vm::pause, modifier = Modifier.weight(1f)) { Text("Pause") }
                            OutlinedButton(enabled = !busy, onClick = vm::cancel) { Text("Cancel") }
                        }
                        BatchState.PAUSED -> {
                            if (signInRequired) Button(onClick = { onSignIn(b.id) }, modifier = Modifier.weight(1f)) { Text("Sign in") }
                            else if (b.pauseReason == PauseReason.DESTINATION_REVOKED) Button(
                                enabled = !busy,
                                onClick = { folderBatchId = b.id; picker.launch(b.destTreeUri.toUri()) },
                                modifier = Modifier.weight(1f),
                            ) { Text("Choose folder") }
                            else Button(enabled = !busy, onClick = vm::resume, modifier = Modifier.weight(1f)) { Text("Resume") }
                            OutlinedButton(enabled = !busy, onClick = vm::cancel) { Text("Cancel") }
                        }
                        BatchState.COMPLETED_WITH_ERRORS -> if (b.rootFolderId != SHARE_ROOT_ID) Button(enabled = !busy, onClick = vm::retryFailed, modifier = Modifier.weight(1f)) { Text("Retry failed files") }
                        BatchState.FAILED, BatchState.CANCELLED -> if (b.rootFolderId != SHARE_ROOT_ID) Button(onClick = { vm.restart(onRestarted) }, modifier = Modifier.weight(1f)) { Text("Download again") }
                        else -> Unit
                    }
                }
            }
            if (b.state == BatchState.COMPLETED || b.state == BatchState.COMPLETED_WITH_ERRORS) item {
                Text(when {
                    totals == null -> "Checking saved files…"
                    (totals?.doneFiles ?: 0) > 0 -> "Saved to your chosen folder. Originals are unchanged."
                    else -> "No new files were saved. Check History for skipped items and failures."
                }, style = MaterialTheme.typography.bodyMedium)
            }
            error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
            if (b.rootFolderId == SHARE_ROOT_ID) item {
                Text(if (b.state.isActive) "Keep Stashd open. Shared access can expire. If it does, cancel and share the files again."
                    else "To copy these files again, share them from the original app.",
                    style = MaterialTheme.typography.bodyMedium)
            } else if (b.state.isActive) item {
                val pauseHelp = if (b.rootFolderId.isAndroidSource())
                    "Pause keeps partial files. Resume may restart a file if its provider cannot continue from the saved position."
                else "Pause keeps partial files and resumes where it stopped."
                Text(
                    "$pauseHelp Cancel removes unfinished files when possible. You can retry cleanup in Help. Completed files stay.",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (b.state == BatchState.PAUSED && b.pauseReason == PauseReason.DESTINATION_REVOKED) item {
                Text("Choose the original folder to keep partial downloads. A different folder restarts unfinished files; completed files stay where they are.", style = MaterialTheme.typography.bodyMedium)
            }
            if (failed.isNotEmpty()) {
                item { Overline("Failed files") }
                items(failed, key = { it.id }) { t ->
                    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, StashdRadii.listCard).padding(12.dp)) {
                        Text((t.dirSegments + (t.finalName ?: t.plannedName)).joinToString("/"), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val reason = if (b.rootFolderId.isAndroidSource()) reasonText(t)
                        else "${t.errorReason?.name?.lowercase()?.replace('_', ' ') ?: "error"}: ${t.errorMessage.orEmpty()}"
                        Text(reason, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            items(completed, key = { "saved-${it.id}" }) { file ->
                val path = (file.dirSegments + (file.finalName ?: file.plannedName)).joinToString("/")
                if (file.finalUri == null) Text("Saved $path", style = MaterialTheme.typography.bodyMedium)
                else androidx.compose.material3.TextButton(onClick = { openDownloaded(context, file.finalUri) }) {
                    Text("Open $path")
                }
            }
        }
    }
}

internal fun networkWaitLabel(b: DownloadBatchEntity, connected: Boolean, metered: Boolean): String? {
    if (!b.state.isActive || b.state == BatchState.PAUSED) return null
    val required = SchedulerSelector.requiredNetwork(b)
    return when {
        required == androidx.work.NetworkType.NOT_REQUIRED -> null
        !connected -> "Waiting for a connection"
        required == androidx.work.NetworkType.UNMETERED && metered -> "Waiting for an unmetered connection"
        else -> null
    }
}

private fun stateLabel(b: DownloadBatchEntity, live: ProgressSnapshot?): String = when (b.state) {
    BatchState.EXPANDING -> "preparing"
    BatchState.QUEUED -> b.message?.let { "waiting" } ?: "starting"
    BatchState.RUNNING -> if (live == null) "running" else "downloading"
    BatchState.PAUSED -> when (b.pauseReason) {
        PauseReason.STORAGE_FULL -> "paused \u00b7 storage full"
        PauseReason.DESTINATION_REVOKED -> "paused \u00b7 folder access lost"
        PauseReason.NEEDS_CONSENT, PauseReason.AUTH ->
            if (b.rootFolderId.isAndroidSource()) "paused" else "paused \u00b7 sign in again"
        PauseReason.SYSTEM -> "paused by system"
        PauseReason.USER, null -> "paused"
    }
    BatchState.COMPLETED -> "done"
    BatchState.COMPLETED_WITH_ERRORS -> "done with errors"
    BatchState.CANCELLED -> "cancelled"
    BatchState.FAILED -> "failed"
}

private fun openDownloaded(context: android.content.Context, value: String, folder: Boolean = false) {
    try {
        val raw = value.toUri()
        val uri = if (folder) android.provider.DocumentsContract.buildDocumentUriUsingTree(raw,
            android.provider.DocumentsContract.getTreeDocumentId(raw)) else raw
        val extension = value.substringAfterLast('.', "").lowercase()
        val type = if (folder) "vnd.android.document/directory" else android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "*/*"
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    } catch (_: Exception) {
        android.widget.Toast.makeText(context, "No file manager or viewer could open this. Use your Files app and the destination shown in Stashd.", android.widget.Toast.LENGTH_LONG).show()
    }
}

/** Listen to Android rather than polling while the OS holds a constrained job. */
@Composable
private fun rememberNetworkState(): State<Pair<Boolean, Boolean>> {
    val context = LocalContext.current
    return produceState(true to false, context) {
        val manager = context.getSystemService(android.net.ConnectivityManager::class.java)
        fun update() { value = (manager.activeNetwork != null) to manager.isActiveNetworkMetered }
        val callback = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) = update()
            override fun onLost(network: android.net.Network) = update()
            override fun onCapabilitiesChanged(network: android.net.Network, capabilities: android.net.NetworkCapabilities) = update()
        }
        update()
        manager.registerDefaultNetworkCallback(callback)
        awaitDispose { manager.unregisterNetworkCallback(callback) }
    }
}
