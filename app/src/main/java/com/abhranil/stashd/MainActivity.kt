package com.abhranil.stashd

import android.content.Intent
import android.os.Bundle
import com.abhranil.stashd.data.drive.IncomingShare
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.abhranil.stashd.download.worker.DownloadActionReceiver
import com.abhranil.stashd.download.worker.DownloadNotifier
import com.abhranil.stashd.ui.nav.StashdNavHost
import com.abhranil.stashd.ui.theme.StashdTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val incomingShare = MutableStateFlow<IncomingShare?>(null)
    private val requestedDownload = MutableStateFlow<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        // Restore only a notification request that was still waiting for a resumed Downloads screen.
        if (savedInstanceState == null) handleIncoming(intent)
        else if (savedInstanceState.containsKey(PENDING_DOWNLOAD)) {
            requestedDownload.value = savedInstanceState.getLong(PENDING_DOWNLOAD)
        }
        setContent {
            // Dark is the primary look; a light/system option comes with settings (DataStore) later.
            StashdTheme(darkTheme = true) {
                Surface(Modifier.fillMaxSize()) {
                    val requested by requestedDownload.collectAsState()
                    val share by incomingShare.collectAsState()
                    StashdNavHost(
                        requestedDownload = requested, onDownloadRequestHandled = { requestedDownload.value = null },
                        incomingShare = share, onShareHandled = { incomingShare.compareAndSet(it, null) },
                    )
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        requestedDownload.value?.let { outState.putLong(PENDING_DOWNLOAD, it) }
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncoming(intent)
    }

    /** Route notification actions to Downloads; its resumed UI handles consent and scheduling. */
    private fun handleIncoming(intent: Intent?) {
        if (intent != null && BuildConfig.BUILD_TYPE == "preview") {
            IncomingShare.read(intent)?.let { share ->
                requestedDownload.value = null
                incomingShare.value = share
                // Never give the sender's flags, nested intents or extras to the navigation graph.
                setIntent(Intent(this, MainActivity::class.java))
                return
            }
        }
        if (intent?.action != DownloadNotifier.ACTION_RESUME_IN_APP && intent?.action != DownloadNotifier.ACTION_OPEN_DOWNLOADS) return
        val resume = intent.action == DownloadNotifier.ACTION_RESUME_IN_APP
        val id = intent.getLongExtra(DownloadActionReceiver.EXTRA_BATCH_ID, 0L)
        intent.action = null
        if (id < 0 || (resume && id == 0L)) return
        requestedDownload.value = if (resume) id else -id
    }

    private companion object {
        const val PENDING_DOWNLOAD = "stashd.pendingDownload"
    }
}
