package com.abhranil.stashd

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.abhranil.stashd.data.drive.DriveMode
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** At large text sizes the guide alone can exceed the viewport. Individual rows must remain reachable. */
class BrowserNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun scrollPastGuideIntoNestedFolderAndReviewOneFile() {
        assumeTrue(DriveMode.useFake)
        compose.onNodeWithText("Continue (demo)").performScrollTo().performClick()
        compose.onNodeWithText("Open demo folder").performScrollTo().performClick()
        openRow("Coldplay - Moon Music (2024)")
        openRow("Track 1.flac")
        compose.onNodeWithText("Review download").assertIsDisplayed().performClick()
        compose.onNodeWithText("Download 1 item").performScrollTo().assertIsDisplayed()
    }

    private fun openRow(name: String) {
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithTag("folder-items").fetchSemanticsNodes().isNotEmpty()
        }
        val match = hasText(name, substring = true)
        compose.onNodeWithTag("folder-items").performScrollToNode(match)
        compose.onNode(match).performScrollTo().assertIsDisplayed().performClick()
    }
}
