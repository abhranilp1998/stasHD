package com.abhranil.stashd.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.abhranil.stashd.ui.screens.BrowserScreen
import com.abhranil.stashd.ui.screens.DownloadsScreen
import com.abhranil.stashd.ui.screens.HistoryScreen
import com.abhranil.stashd.ui.screens.HomeScreen
import com.abhranil.stashd.ui.screens.NotificationPreviewScreen
import com.abhranil.stashd.ui.screens.WelcomeScreen
import kotlinx.serialization.Serializable

/** [autoStart]: opened by "Switch account", so go straight to the account picker. */
@Serializable data class WelcomeRoute(val autoStart: Boolean = false)
@Serializable object HomeRoute
/** A Drive folder to browse. [resourceKey] comes from the link (or the parent listing) and is sent on every call. */
@Serializable data class BrowserRoute(val folderId: String, val resourceKey: String? = null, val name: String = "Drive folder")
@Serializable data class DownloadsRoute(val batchId: Long? = null)
@Serializable object NotificationPreviewRoute
@Serializable object HelpRoute
@Serializable object HistoryRoute

/**
 * Screens 1–7. Screen 4 (destination and options) is a ModalBottomSheet inside BrowserScreen, as planned.
 */
@Composable
fun StashdNavHost(requestedDownload: Long? = null, onDownloadRequestHandled: () -> Unit = {}) {
    val nav = rememberNavController()
    LaunchedEffect(requestedDownload) {
        if (requestedDownload != null) {
            nav.navigate(DownloadsRoute(requestedDownload.takeIf { it != 0L }?.let { kotlin.math.abs(it) })) { launchSingleTop = true }
            if (requestedDownload <= 0L) onDownloadRequestHandled()
        }
    }
    NavHost(navController = nav, startDestination = WelcomeRoute(),
        enterTransition = { androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)) + androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(220)) { it / 12 } },
        exitTransition = { androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160)) },
        popEnterTransition = { androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)) },
        popExitTransition = { androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160)) }) {
        composable<WelcomeRoute> {
            WelcomeScreen(onHelp = { nav.navigate(HelpRoute) }, onSignedIn = { nav.navigate(HomeRoute) { popUpTo<WelcomeRoute> { inclusive = true } } })
        }
        composable<HomeRoute> {
            HomeScreen(
                onOpenFolder = { id, key, name -> nav.navigate(BrowserRoute(id, key, name)) },
                onHistory = { nav.navigate(HistoryRoute) },
                onHelp = { nav.navigate(HelpRoute) },
                onDownloads = { nav.navigate(DownloadsRoute()) },
                onSignedOut = { switch -> nav.navigate(WelcomeRoute(autoStart = switch)) { popUpTo(nav.graph.id) { inclusive = true } } },
            )
        }
        // BrowserViewModel reads folderId / resourceKey / name from SavedStateHandle (the route's args).
        composable<BrowserRoute> {
            BrowserScreen(
                onBack = { nav.popBackStack() },
                onStarted = { nav.navigate(DownloadsRoute()) },
            )
        }
        composable<DownloadsRoute> {
            DownloadsScreen(
                onBack = { nav.popBackStack() },
                onNotificationPreview = { nav.navigate(NotificationPreviewRoute) },
                onHelp = { nav.navigate(HelpRoute) },
                onHistory = { nav.navigate(HistoryRoute) },
                onSignIn = { nav.navigate(WelcomeRoute()) },
                onRestarted = { id -> nav.navigate(DownloadsRoute(id)) { popUpTo<DownloadsRoute> { inclusive = true } } },
                resumeBatchId = requestedDownload?.takeIf { it > 0 },
                onResumeHandled = onDownloadRequestHandled,
            )
        }
        composable<NotificationPreviewRoute> { NotificationPreviewScreen(onBack = { nav.popBackStack() }) }
        composable<HelpRoute> { com.abhranil.stashd.ui.screens.HelpScreen(onBack = { nav.popBackStack() }) }
        composable<HistoryRoute> { HistoryScreen(onBack = { nav.popBackStack() }, onOpenDownloads = { id -> nav.navigate(DownloadsRoute(id)) }) }
    }
}
