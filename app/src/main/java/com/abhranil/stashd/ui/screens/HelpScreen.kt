package com.abhranil.stashd.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abhranil.stashd.data.settings.SettingsStore
import com.abhranil.stashd.download.core.DownloadController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import javax.inject.Inject

private val guideTitles = listOf("Start with a folder link", "Open or select", "Review your selection", "Choose a home for your files", "You're in control", "Find your saved files")
private val guideDetails = listOf(
    "Open My Drive, or paste a folder link from Google Drive. Only files your Google account can access can be downloaded.",
    "Tap a folder name to look inside. Tick its checkbox to select it. Selecting a folder includes its subfolders; nothing downloads yet.",
    "Your selection is ready. Tap Review download to choose a destination and check options. Clear removes the selection, not your Drive files.",
    "Choose a writable folder on this phone. Stashd saves independent copies there; later Drive changes do not update them automatically.",
    "Pause keeps unfinished files for Resume. Cancel removes unfinished files; completed files stay. System stops and permission problems explain the next action.",
    "Downloads shows the result; History keeps the record and retry actions. Open folder takes you to your local copies. Signing out keeps local files and history."
)

/** Contextual help uses the real screen and controls, never simulated transfers. */
@Composable
fun GuideCard(step: Int, onContinue: (() -> Unit)? = null, onSkip: (() -> Unit)? = null) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth().animateContentSize()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("FIRST DOWNLOAD · ${step + 1} / 6", style = MaterialTheme.typography.labelSmall)
            AnimatedContent(targetState = step.coerceIn(0, 5), label = "Guide step") { current ->
                Column {
                    Text(guideTitles[current], style = MaterialTheme.typography.titleMedium)
                    Text(guideDetails[current], style = MaterialTheme.typography.bodyMedium)
                }
            }
            Row {
                onContinue?.let { TextButton(onClick = it) { Text("Walk me through it") } }
                onSkip?.let { TextButton(onClick = it) { Text("Hide guide") } }
            }
        }
    }
}

@HiltViewModel
class HelpViewModel @Inject constructor(private val settings: SettingsStore, private val controller: DownloadController, private val dao: com.abhranil.stashd.data.db.DownloadDao) : ViewModel() {
    var cleanupMessage by mutableStateOf<String?>(null); private set
    suspend fun diagnosticSummary(): String {
        val rows = dao.history().first()
        return org.json.JSONObject().put("appVersion", com.abhranil.stashd.BuildConfig.VERSION_NAME)
            .put("androidSdk", android.os.Build.VERSION.SDK_INT)
            .put("batches", org.json.JSONArray(rows.map { row -> org.json.JSONObject()
                .put("state", row.state.name).put("pauseReason", row.pauseReason?.name ?: "")
                .put("plannedFiles", row.totalFiles).put("skippedFiles", row.skippedFiles) }))
            .put("pendingCleanupCount", dao.pendingCleanup().size).toString(2)
    }
    fun restartGuide() = viewModelScope.launch { settings.setGuideStep(0) }
    fun cleanup() = viewModelScope.launch {
        cleanupMessage = "Checking unfinished files…"
        try {
            val remaining = controller.cleanupPending()
            cleanupMessage = if (remaining == 0) "No pending cleanup remains." else "$remaining unfinished files still need access to their original folders. Regrant access in the folder picker or remove those files with your file manager, then retry."
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { cleanupMessage = "Cleanup could not finish. Restore access to the original destination and retry." }
    }
}

@Composable
fun HelpScreen(onBack: () -> Unit, vm: HelpViewModel = hiltViewModel()) {
    var page by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exportMessage by remember { mutableStateOf<String?>(null) }
    fun openLink(url: String) {
        try { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
        catch (_: android.content.ActivityNotFoundException) { exportMessage = "No browser is available. Enable or install a browser and try again." }
        catch (_: SecurityException) { exportMessage = "Android blocked this link. Open it in your browser instead." }
    }
    val restoreFolder = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                vm.cleanup()
            } catch (_: SecurityException) { exportMessage = "Access could not be saved. Choose the original writable folder again." }
        }
    }
    val export = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            try {
                val body = vm.diagnosticSummary()
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val stream = context.contentResolver.openOutputStream(uri) ?: error("Cannot open file")
                    stream.bufferedWriter().use { it.write(body) }
                }
                exportMessage = "Diagnostic summary saved. It contains no account email, filenames or folder links."
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { exportMessage = "Could not save the diagnostic summary. Choose another location." }
        }
    }
    Scaffold(topBar = { StashdTopBar("Your Stashd guide", onBack = onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Keep what matters, within reach.", style = MaterialTheme.typography.headlineMedium)
            Text("Choose Files or Folder, then pick a separate destination and tap Start download. Open the Android picker’s menu to find connected storage apps. A provider may offer files only.")
            val pickerOnly = com.abhranil.stashd.BuildConfig.BUILD_TYPE == "preview" && com.abhranil.stashd.data.drive.DriveMode.useFake
            Text("To check for changes, open History, choose Sync to device and confirm Sync now. Stashd checks the selection once, skips matching content and keeps changed files as numbered copies. Files shared temporarily from other apps cannot sync.")
            if (com.abhranil.stashd.BuildConfig.BUILD_TYPE == "preview") {
                Text("In another app, share a file or send a copy to Stashd Preview. Check the selection and destination, then start. Keep Stashd open. Shared access can expire and the sender may need to share again.")
                Text("Use Open a Drive link to review a link before opening it in Drive or your browser. Shared file addresses stay in memory.")
                if (!pickerOnly) Text("Choose Google Drive and Continue with Google to browse My Drive or open a folder link here. Preview requires an eligible account and a registered Android client.")
            }
            if (!pickerOnly) {
                GuideCard(page)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { page-- }, enabled = page > 0) { Text("Back") }
                    Button(onClick = { if (page < 5) page++ else { vm.restartGuide(); onBack() } }) { Text(if (page < 5) "Next" else "Use the guide") }
                    TextButton(onClick = onBack) { Text("Skip") }
                }
            }
            HorizontalDivider()
            Text("Privacy & permissions", style = MaterialTheme.typography.titleLarge)
            Text("Android picker downloads use read access to the selected files or folder, including subfolders. Remove the last corresponding History record to release source-only access. A provider may restart a paused file from the beginning.")
            if (!pickerOnly) Text("Google account: identifies which account to use. Drive authorization is separate and read-only. Google grants access across Drive, while Stashd downloads only what you select.")
            Text("Destination folder: Android's folder picker grants read/write access inside your chosen folder. Stashd creates files, resumes temporary .stashdpart files, renames completed downloads and deletes its unfinished files when cancelled.")
            Text("Notifications: optional progress and Pause/Cancel controls. If declined, return to Downloads for controls. You can change this in Android Settings → Apps → Stashd → Notifications.")
            Text("Background work: Android manages transfers and network constraints. An unmetered-only download waits for a suitable connection. Reopen Stashd after a system stop and use Resume when offered.")
            if (pickerOnly) {
                Text("History and picker locations are stored on this phone. Shared file addresses are held in memory. Notifications can show file names. A cloud destination may sync your files. Stashd has no upload or analytics server. Clearing app data removes the queue and history. Your saved copies stay in the destination.")
            } else {
                Text("On this phone: account email, recent folder metadata, saved selections and download history are stored locally. Drive tokens remain in memory; Google Play services manages its authorization grant. Stashd has no developer-run upload or analytics server.")
                Text("Signing out clears account access and cached folder listings; downloads and history remain. Uninstalling or clearing app data removes history and queue. Android app backup is disabled; files in your chosen destination remain separate.")
                TextButton(onClick = { openLink("https://myaccount.google.com/connections") }) { Text("Manage Google account access") }
            }
            Text("Current limits", style = MaterialTheme.typography.titleLarge)
            Text("Google Docs/Sheets/Slides export and empty-directory copying are not supported. One batch and one file run at a time. Skip existing uses name and size, not content verification. Files may be skipped if their owner blocks downloads.")
            Text("Storage recovery", style = MaterialTheme.typography.titleLarge)
            Text("Cleanup failures are retained so they can be retried. Check the original destination for .stashdpart files if access has been lost.")
            OutlinedButton(onClick = { restoreFolder.launch(null) }) { Text("Restore original folder access") }
            OutlinedButton(onClick = vm::cleanup) { Text("Retry unfinished-file cleanup") }
            vm.cleanupMessage?.let { Text(it) }
            Text("Updates & support", style = MaterialTheme.typography.titleLarge)
            if (com.abhranil.stashd.BuildConfig.BUILD_TYPE == "preview") Text("The preview installs separately and uses a debug certificate. Its history and permissions are separate from Stashd.")
            Text("Install updates over the existing app using the same release signing key. Do not uninstall to update if you need to keep history. Include the app version and Android version when reporting a problem; do not post private folder links or account tokens.")
            if (com.abhranil.stashd.BuildConfig.BUILD_TYPE == "preview") TextButton(onClick = { openLink("https://abhranilp1998.github.io/stasHD/") }) { Text("Preview guide and privacy") }
            TextButton(onClick = { openLink("https://github.com/abhranilp1998/stasHD/releases") }) { Text("GitHub releases") }
            TextButton(onClick = { openLink("https://github.com/abhranilp1998/stasHD/issues") }) { Text("Report a problem") }
            OutlinedButton(onClick = { export.launch("stashd-diagnostics.json") }) { Text("Export diagnostic summary") }
            exportMessage?.let { Text(it) }
            Text("Stashd ${com.abhranil.stashd.BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelMedium)
        }
    }
}
