package com.abhranil.stashd

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test

/** Real app navigation at the font scale configured by the device/CI; never authorizes a Google account. */
class FirstDownloadTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun permissionGuideIsReachableAndReplayable() {
        compose.onNodeWithText("How it works · Privacy & permissions").performScrollTo().performClick()
        compose.onNodeWithText("Privacy & permissions").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Next").performScrollTo().performClick()
        compose.onNodeWithText("Open or select").performScrollTo().assertIsDisplayed()
    }

    @Test fun androidPickerDoesNotRequireGoogleAndWaitsForSelection() {
        compose.onNodeWithText("Choose files without signing in").performScrollTo().performClick()
        compose.onNodeWithText("Files").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Folder").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Choose destination").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Start download").performScrollTo().assertIsNotEnabled()
    }

    @Test fun largeTextSelectionAndDestinationActionsStayReachable() {
        compose.onNodeWithText("Continue (demo)").performScrollTo().performClick()
        compose.onNodeWithText("Open demo folder").performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText("Download this whole folder", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Download this whole folder", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Review download").assertIsDisplayed().performClick()
        compose.onNodeWithText("Start download").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Cancel").performScrollTo().assertIsDisplayed()
    }
}
