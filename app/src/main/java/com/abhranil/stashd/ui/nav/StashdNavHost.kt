package com.abhranil.stashd.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.abhranil.stashd.data.drive.DriveMode
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.abhranil.stashd.ui.screens.BrowserScreen
import com.abhranil.stashd.ui.screens.DownloadsScreen
import com.abhranil.stashd.ui.screens.HistoryScreen
import com.abhranil.stashd.ui.screens.HomeScreen
import com.abhranil.stashd.ui.screens.PickerScreen
import com.abhranil.stashd.BuildConfig
import com.abhranil.stashd.data.drive.IncomingShare
import com.abhranil.stashd.ui.screens.NotificationPreviewScreen
import com.abhranil.stashd.ui.screens.WelcomeScreen
import kotlinx.serialization.Serializable

/** After signing back in from Downloads, show that batch and let the user choose Resume. */
@Serializable data class WelcomeRoute(val autoStart: Boolean = false, val returnToBatchId: Long? = null)
@Serializable object HomeRoute
@Serializable object PickerRoute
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
fun StashdNavHost(
    requestedDownload: Long? = null, onDownloadRequestHandled: () -> Unit = {},
    incomingShare: IncomingShare? = null, onShareHandled: (IncomingShare) -> Unit = {},
) {
    val nav = rememberNavController()
    LaunchedEffect(requestedDownload) {
        if (requestedDownload != null) {
            val target = DownloadsRoute(requestedDownload.takeIf { it != 0L }?.let { kotlin.math.abs(it) })
            val current = nav.currentBackStackEntry?.takeIf { it.destination.hasRoute<DownloadsRoute>() }
            // Reusing a single-top entry can leave its view model observing the previous batch.
            if (current?.toRoute<DownloadsRoute>() != target) {
                nav.navigate(target) {
                    if (current != null) popUpTo<DownloadsRoute> { inclusive = true }
                }
            }
            if (requestedDownload <= 0L) onDownloadRequestHandled()
        }
    }
    // Keep incoming links (including resource keys) out of navigation arguments and saved state.
    var pendingLink by remember { mutableStateOf<String?>(null) }
    val preview = BuildConfig.BUILD_TYPE == "preview"
    LaunchedEffect(incomingShare) {
        if (incomingShare != null && nav.currentDestination?.hasRoute<PickerRoute>() != true) {
            nav.navigate(PickerRoute) { popUpTo<PickerRoute>() }
        }
    }
    NavHost(navController = nav, startDestination = if (preview) PickerRoute else WelcomeRoute(),
        enterTransition = { androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)) + androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(220)) { it / 12 } },
        exitTransition = { androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160)) },
        popEnterTransition = { androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)) },
        popExitTransition = { androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160)) }) {
        composable<PickerRoute> {
            LaunchedEffect(Unit) { pendingLink = null }
            PickerScreen(
                onDrive = if (preview && !DriveMode.useFake) ({ link ->
                    pendingLink = link
                    if (nav.previousBackStackEntry?.destination?.hasRoute<HomeRoute>() == true) {
                        nav.popBackStack()
                    } else {
                        nav.navigate(WelcomeRoute()) { launchSingleTop = true }
                    }
                }) else null,
                onBack = if (preview && nav.previousBackStackEntry == null) null else ({ nav.popBackStack() }),
                onDownloads = { id -> nav.navigate(DownloadsRoute(id)) },
                onHistory = { nav.navigate(HistoryRoute) },
                onHelp = { nav.navigate(HelpRoute) },
                incomingShare = incomingShare, onShareHandled = onShareHandled,
            )
        }
        composable<WelcomeRoute> { entry ->
            val returnToBatchId = entry.toRoute<WelcomeRoute>().returnToBatchId
            WelcomeScreen(
                onPickDocuments = {
                    if (!preview || !nav.popBackStack<PickerRoute>(inclusive = false)) {
                        nav.navigate(PickerRoute) {
                            if (preview) popUpTo(nav.graph.id) { inclusive = true }
                        }
                    }
                },
                onHelp = { nav.navigate(HelpRoute) },
                onSignedIn = {
                    // A newly chosen account must not navigate back into a previous account's browser.
                    nav.navigate(HomeRoute) { popUpTo(nav.graph.id) { inclusive = true } }
                    returnToBatchId?.let { nav.navigate(DownloadsRoute(it)) }
                },
            )
        }
        composable<HomeRoute> {
            HomeScreen(
                initialLink = pendingLink,
                onLinkConsumed = { pendingLink = null },
                onPickDocuments = { nav.navigate(PickerRoute) },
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
                onOpenDownload = { id -> nav.navigate(DownloadsRoute(id)) },
            )
        }
        composable<DownloadsRoute> { entry ->
            val batchId = entry.toRoute<DownloadsRoute>().batchId
            DownloadsScreen(
                onBack = { nav.popBackStack() },
                onNotificationPreview = { nav.navigate(NotificationPreviewRoute) },
                onHelp = { nav.navigate(HelpRoute) },
                onHistory = { nav.navigate(HistoryRoute) },
                onSignIn = { id -> nav.navigate(WelcomeRoute(autoStart = true, returnToBatchId = id)) },
                onRestarted = { id -> nav.navigate(DownloadsRoute(id)) { popUpTo<DownloadsRoute> { inclusive = true } } },
                resumeBatchId = requestedDownload?.takeIf { it > 0 && it == batchId },
                onResumeHandled = onDownloadRequestHandled,
            )
        }
        composable<NotificationPreviewRoute> { NotificationPreviewScreen(onBack = { nav.popBackStack() }) }
        composable<HelpRoute> { com.abhranil.stashd.ui.screens.HelpScreen(onBack = { nav.popBackStack() }) }
        composable<HistoryRoute> { HistoryScreen(onBack = { nav.popBackStack() }, onOpenDownloads = { id -> nav.navigate(DownloadsRoute(id)) }) }
    }
}
