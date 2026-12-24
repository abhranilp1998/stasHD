package com.abhranil.stashd.ui

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.abhranil.stashd.data.auth.ConsentResult
import com.abhranil.stashd.data.auth.NeedsConsentException
import com.abhranil.stashd.data.auth.SelectedAccount
import com.abhranil.stashd.data.db.DriveRootDao
import com.abhranil.stashd.data.db.DriveRootEntity
import com.abhranil.stashd.data.drive.DriveLink
import com.abhranil.stashd.testing.FakeAuthorizer
import com.abhranil.stashd.testing.ScriptedDrive
import com.abhranil.stashd.testing.folder
import com.abhranil.stashd.ui.screens.HomeViewModel
import com.abhranil.stashd.ui.screens.OpenFolder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MyDriveHomeTest {
    private val roots = object : DriveRootDao {
        val rows = mutableListOf<DriveRootEntity>()
        override fun recent(limit: Int): Flow<List<DriveRootEntity>> = emptyFlow()
        override suspend fun byFolderId(folderId: String) = rows.firstOrNull { it.folderId == folderId }
        override suspend fun upsert(root: DriveRootEntity) { rows += root }
    }
    private val account = object : SelectedAccount {
        var selected: String? = "first@example.com"
        override suspend fun email() = selected
    }
    private val auth = FakeAuthorizer()
    private val drive = ScriptedDrive()
    private val calls = mutableListOf<DriveLink>()
    private val link = "https://drive.google.com/drive/folders/1SharedFolderBBBBB"
    private var consentNeeded = false
    private val consent by lazy {
        PendingIntent.getActivity(ApplicationProvider.getApplicationContext<Context>(), 1, Intent("test.consent"),
            PendingIntent.FLAG_IMMUTABLE)
    }

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        drive.resolved = {
            calls += it
            if (consentNeeded) throw NeedsConsentException(consent)
            folder(if (it.id == "root") "canonicalDriveId" else it.id)
        }
    }

    @After fun tearDown() = Dispatchers.resetMain()

    private fun home(demoMode: Boolean = false) = HomeViewModel(roots, drive, auth, account, demoMode)

    @Test fun myDriveUsesCanonicalIdWithoutSavingTheRootOrOpeningThePrefilledLink() {
        val vm = home()
        vm.onLinkChange(link)
        assertTrue(calls.isEmpty())
        assertNull(vm.state.value.navigateTo)
        vm.openMyDrive()
        assertEquals(listOf(DriveLink("root", null, true)), calls)
        assertEquals(OpenFolder("canonicalDriveId", null, "My Drive"), vm.state.value.navigateTo)
        assertEquals(link, vm.state.value.link)
        assertTrue(roots.rows.isEmpty())
    }

    @Test fun demoOrSignedOutCannotOpenMyDrive() {
        home(demoMode = true).openMyDrive()
        account.selected = null
        val vm = home()
        vm.openMyDrive()
        assertTrue(calls.isEmpty())
        assertNotNull(vm.state.value.myDriveError)
        assertNull(vm.state.value.navigateTo)
    }

    @Test fun grantRetriesTheOriginalRootInsteadOfThePrefilledLink() {
        val vm = home()
        vm.onLinkChange(link)
        consentNeeded = true
        vm.openMyDrive()
        assertEquals(consent, vm.state.value.consentIntent)
        vm.consentLaunched()
        consentNeeded = false
        vm.onConsentResult(-1, null)
        assertEquals(listOf("root", "root"), calls.map { it.id })
        assertEquals("canonicalDriveId", vm.state.value.navigateTo?.id)
        assertTrue(roots.rows.isEmpty())
    }

    @Test fun cancellationAndDenialLeaveTheLinkIntactAndAllowManualRetry() {
        val vm = home()
        vm.onLinkChange(link)
        consentNeeded = true
        for (result in listOf(ConsentResult.Cancelled, ConsentResult.Denied("Access declined"))) {
            auth.consent = result
            vm.openMyDrive()
            vm.consentLaunched()
            vm.onConsentResult(0, null)
            assertFalse(vm.state.value.checking)
            assertNull(vm.state.value.navigateTo)
            assertNull(vm.state.value.error)
            assertNotNull(vm.state.value.myDriveError)
            assertEquals(link, vm.state.value.link)
        }
        consentNeeded = false
        vm.openLink()
        assertEquals("1SharedFolderBBBBB", vm.state.value.navigateTo?.id)
        assertEquals("1SharedFolderBBBBB", roots.rows.single().folderId)
    }

    @Test fun newInputCancelsAPendingConsentRequestWithoutOpeningEitherTarget() {
        val vm = home()
        consentNeeded = true
        vm.openMyDrive()
        vm.consentLaunched()
        vm.onLinkChange(link)
        consentNeeded = false
        vm.onConsentResult(-1, null)
        assertEquals(1, calls.size)
        assertNull(vm.state.value.navigateTo)
        assertTrue(roots.rows.isEmpty())
    }

    @Test fun accountSwitchWhileResolvingOrWhileConsentingCannotReopenTheFirstRoot() {
        val vm = home()
        consentNeeded = true
        vm.openMyDrive()
        vm.consentLaunched()
        account.selected = "second@example.com"
        vm.onConsentResult(-1, null)
        assertEquals(1, calls.size)
        assertNull(vm.state.value.navigateTo)
        val response = CompletableDeferred<Unit>()
        drive.resolved = { response.await(); folder("secondAccountFolder") }
        vm.openMyDrive()
        assertTrue(vm.state.value.checkingMyDrive)
        account.selected = "third@example.com"
        response.complete(Unit)
        assertFalse(vm.state.value.checkingMyDrive)
        assertNull(vm.state.value.navigateTo)
        assertTrue(roots.rows.isEmpty())
    }
}
