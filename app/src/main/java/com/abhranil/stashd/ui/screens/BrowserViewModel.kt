package com.abhranil.stashd.ui.screens

import android.app.PendingIntent
import android.content.Intent
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abhranil.stashd.data.auth.AuthorizationOutcome
import com.abhranil.stashd.data.auth.ConsentResult
import com.abhranil.stashd.data.auth.DriveAuthorizer
import com.abhranil.stashd.data.auth.NeedsConsentException
import com.abhranil.stashd.data.drive.DriveError
import com.abhranil.stashd.data.drive.DriveItem
import com.abhranil.stashd.data.drive.DriveRepository
import com.abhranil.stashd.data.drive.FolderCache
import com.abhranil.stashd.data.drive.FolderListing
import com.abhranil.stashd.data.settings.Settings
import com.abhranil.stashd.data.settings.SettingsStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.abhranil.stashd.download.core.RetryPolicy
import com.abhranil.stashd.data.db.ActiveBatchExists
import com.abhranil.stashd.download.core.DownloadController
import com.abhranil.stashd.download.core.NewBatch
import com.abhranil.stashd.download.core.PickedItem
import java.io.IOException
import javax.inject.Inject

/**
 * A level of the folder path. [id]/[resourceKey] are what gets listed (a shortcut's TARGET);
 * [selectionKey] is the item's own id (the shortcut's id), used for selection.
 */
data class Crumb(
    val id: String,
    val name: String,
    val resourceKey: String?,
    val selectionKey: String = id,
    /** The list item this level was opened from (null for the pasted root). */
    val source: DriveItem? = null,
) {
    /** This folder as a selectable item: the item it was opened from, or the linked root itself. */
    fun asItem(): DriveItem = source ?: DriveItem(
        id = id, name = name, mimeType = DriveItem.MIME_FOLDER, size = null, md5 = null,
        resourceKey = resourceKey, modifiedTime = 0L, canDownload = true,
    )
}

sealed interface FolderContent {
    /** [retryingIn] > 0 while waiting out a 429/5xx before the next attempt. */
    data class Loading(val itemsSoFar: Int = 0, val retryingIn: Long = 0) : FolderContent
    data class Loaded(val items: List<DriveItem>, val fromCache: Boolean = false, val incomplete: Incomplete? = null) : FolderContent
    data class Error(val message: String, val needsConsent: Boolean = false, val consentIntent: PendingIntent? = null) : FolderContent
}

/** Why a listing is not complete. Shown to the user; never cached as complete. */
data class Incomplete(val reason: Reason, val nextPageToken: String?) {
    enum class Reason {
        /** Stopped after [DriveRepository.MAX_PAGES] pages with a page token left; "Continue" resumes from it. */
        PAGE_LIMIT,
        /** Drive set incompleteSearch=true; "Retry" lists again. */
        DRIVE_INCOMPLETE_SEARCH,
    }
}

/** A picked file or folder, remembered with where it was picked so it survives navigating elsewhere. */
data class Selection(val item: DriveItem, val path: List<Crumb>)

data class DownloadStartError(val message: String, val activeBatchId: Long? = null)

data class BrowserUiState(
    val stack: List<Crumb>,
    val content: FolderContent = FolderContent.Loading(),
    val selected: Map<String, Selection> = emptyMap(),
    /** Pull-to-refresh in flight: the current listing stays on screen meanwhile. */
    val refreshing: Boolean = false,
    /** One-off message (e.g. "already selected via a shortcut"); the screen shows it and calls [BrowserViewModel.clearNotice]. */
    val notice: String? = null,
) {
    /** The selection that already points at the same Drive file/folder as [item] (a shortcut and its target, or two shortcuts). */
    fun sameTargetAs(item: DriveItem): Selection? =
        selected.values.firstOrNull { it.item.id != item.id && it.item.targetId == item.targetId }

    /** Checked in the list: picked itself, or the same target is picked under another name. */
    fun isChecked(item: DriveItem): Boolean = item.id in selected || sameTargetAs(item) != null

    val current: Crumb get() = stack.last()
    val items: List<DriveItem> get() = (content as? FolderContent.Loaded)?.items.orEmpty()

    /** The selected ancestor (or current folder) that already includes everything shown here, if any. */
    val coveringFolder: Crumb? get() = stack.firstOrNull { it.selectionKey in selected }

    /** "Download this folder" is on for the folder being shown (root = the whole linked folder). */
    val currentFolderSelected: Boolean get() = current.selectionKey in selected
    /** An ancestor is selected, so the current folder is already included and can't be toggled on its own. */
    val currentFolderIncludedViaAncestor: Crumb? get() = stack.dropLast(1).firstOrNull { it.selectionKey in selected }

    val selectedFolders: Int get() = selected.values.count { it.item.isFolder }
    val selectedFiles: Int get() = selected.values.count { !it.item.isFolder }
    /** Known bytes: files only. Folder totals are computed when the batch is expanded (M2). */
    val selectedFileBytes: Long get() = selected.values.filter { !it.item.isFolder }.sumOf { it.item.size ?: 0L }
}

@HiltViewModel
class BrowserViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val drive: DriveRepository,
    private val cache: FolderCache,
    private val authorizer: DriveAuthorizer,
    private val settingsStore: SettingsStore?,
    private val controller: DownloadController? = null,
    private val drafts: com.abhranil.stashd.data.db.DownloadDao? = null,
) : ViewModel() {

    private val root = Crumb(
        id = requireNotNull(savedStateHandle.get<String>("folderId")) { "BrowserRoute.folderId missing" },
        name = savedStateHandle.get<String>("name") ?: "Drive folder",
        resourceKey = savedStateHandle.get<String>("resourceKey"),
    )

    private val handle = savedStateHandle
    private val _state = MutableStateFlow(
        BrowserSavedState.decode(savedStateHandle.get<String>(BrowserSavedState.KEY), root.id)
            ?.let { (stack, sel) -> BrowserUiState(stack = stack, selected = sel) }
            ?: BrowserUiState(stack = listOf(root)),
    )
    val state: StateFlow<BrowserUiState> = _state.asStateFlow()

    /** Drive listing retries for 429/5xx. [sleep] is swappable so tests don't wait. */
    private val retryPolicy = RetryPolicy()
    internal var sleep: suspend (Long) -> Unit = { delay(it) }

    val settings: StateFlow<Settings> = (settingsStore?.settings ?: emptyFlow())
        .stateIn(viewModelScope, SharingStarted.Eagerly, Settings())

    /** Listings fetched this session, so going back is instant and doesn't re-hit Drive. */
    private val listed = HashMap<String, List<DriveItem>>()
    private var loadJob: Job? = null
    private var loadGeneration = 0

    init {
        viewModelScope.launch {
            val draftId = handle.get<String>("browser.draft.id") ?: java.util.UUID.randomUUID().toString().also {
                handle["browser.draft.id"] = it
            }
            drafts?.draft(draftId)?.let { draft ->
                BrowserSavedState.decode(draft.payload, root.id)?.let { (stack, selected) ->
                    _state.value = BrowserUiState(stack = stack, selected = selected)
                }
            }
            if (drafts != null) handle.remove<String>(BrowserSavedState.KEY)
            load(_state.value.current)
            _state.map { it.stack to it.selected }.distinctUntilChanged().collect { (stack, sel) ->
                if (drafts == null) handle[BrowserSavedState.KEY] = BrowserSavedState.encode(stack, sel)
                else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    drafts.saveDraft(com.abhranil.stashd.data.db.BrowserDraftEntity(draftId,
                        BrowserSavedState.encode(stack, sel), System.currentTimeMillis()))
                    drafts.pruneDrafts(System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000)
                }
            }
        }
    }

    fun open(item: DriveItem) {
        if (!item.isFolder) { toggle(item); return }
        val crumb = Crumb(item.targetId, item.name, item.targetResourceKey, selectionKey = item.id, source = item)
        _state.update { it.copy(stack = it.stack + crumb) }
        load(crumb)
    }

    /** Returns false when already at the pasted root (the screen should then pop itself). */
    fun back(): Boolean {
        val s = _state.value
        if (s.stack.size <= 1) return false
        goTo(s.stack.lastIndex - 1)
        return true
    }

    fun goTo(index: Int) {
        val s = _state.value
        if (index !in s.stack.indices || index == s.stack.lastIndex) return
        val stack = s.stack.subList(0, index + 1).toList()
        _state.update { it.copy(stack = stack) }
        load(stack.last())
    }

    fun toggle(item: DriveItem) {
        val s = _state.value
        if (s.coveringFolder != null) return // already included via a selected parent folder
        if (item.id !in s.selected) s.sameTargetAs(item)?.let { other ->
            _state.update { it.copy(notice = "Already selected as \u201c${other.item.name}\u201d (same Drive ${if (item.isFolder) "folder" else "file"}).") }
            return
        }
        _state.update {
            val sel = if (item.id in it.selected) it.selected - item.id else it.selected + (item.id to Selection(item, it.stack))
            it.copy(selected = sel)
        }
    }

    /**
     * "Download this folder" for the folder on screen (the linked root at the top level). Uses the same
     * selection model: a selected folder includes everything under it, so items picked inside it are folded in.
     */
    fun toggleCurrentFolder() {
        val s = _state.value
        if (s.currentFolderIncludedViaAncestor != null) return
        val cur = s.current
        _state.update {
            if (cur.selectionKey in it.selected) it.copy(selected = it.selected - cur.selectionKey)
            else {
                val outside = it.selected.filterValues { sel -> sel.path.none { c -> c.selectionKey == cur.selectionKey } }
                it.copy(selected = outside + (cur.selectionKey to Selection(cur.asItem(), it.stack.dropLast(1))))
            }
        }
    }

    fun clearSelection() = _state.update { it.copy(selected = emptyMap()) }
    fun clearNotice() = _state.update { it.copy(notice = null) }

    /** Pull-to-refresh: list the current folder again from Drive, keeping what's shown until the new listing arrives. */
    fun refresh() {
        val s = _state.value
        if (s.content !is FolderContent.Loaded) return retry()
        listed.remove(s.current.id)
        load(s.current, refresh = true)
    }

    fun retry() { listed.remove(_state.value.current.id); load(_state.value.current) }

    fun onConsentResult(resultCode: Int, data: Intent?) {
        when (val r = authorizer.completeConsent(resultCode, data)) {
            ConsentResult.Granted -> retry()
            ConsentResult.Cancelled -> setError("Drive access is needed to list this folder.", needsConsent = true)
            is ConsentResult.Denied -> setError(r.message, needsConsent = true)
        }
    }

    /** "Grant access" with no PendingIntent in hand (e.g. after a restart): ask again. */
    fun requestAccess(launch: (PendingIntent) -> Unit) = viewModelScope.launch {
        when (val o = authorizer.authorize()) {
            AuthorizationOutcome.Granted -> retry()
            is AuthorizationOutcome.NeedsConsent -> launch(o.pendingIntent)
            is AuthorizationOutcome.Failed -> setError(o.message, needsConsent = true)
        }
    }

    /** Resume an incomplete listing from its page token (keeps what was already fetched). */
    fun continueListing() {
        val s = _state.value
        val c = s.content as? FolderContent.Loaded ?: return
        if (c.incomplete?.nextPageToken == null) return retry()
        load(s.current, resume = c)
    }

    private fun load(crumb: Crumb, resume: FolderContent.Loaded? = null, refresh: Boolean = false) {
        loadJob?.cancel()
        _state.update { it.copy(refreshing = refresh) }
        if (resume == null && !refresh) listed[crumb.id]?.let { setContent(crumb, FolderContent.Loaded(it)); return }
        if (!refresh) setContent(crumb, FolderContent.Loading(resume?.items?.size ?: 0))
        val gen = ++loadGeneration
        loadJob = viewModelScope.launch {
            try { listInto(crumb, resume, refresh) } finally {
                // Only the newest load may clear the flag (a cancelled one finishes after its replacement started).
                if (gen == loadGeneration) _state.update { it.copy(refreshing = false) }
            }
        }
    }

    /** One files.list page, retried on 429/5xx with the downloader's backoff (Retry-After honoured). */
    private suspend fun pageWithBackoff(crumb: Crumb, token: String?, itemsSoFar: Int, quiet: Boolean): com.abhranil.stashd.data.drive.DrivePage {
        var attempt = 0
        while (true) {
            try {
                return drive.listPage(crumb.id, crumb.resourceKey, token)
            } catch (e: DriveError) {
                val retryAfter = when (e) { is DriveError.RateLimited -> e.retryAfterMs; is DriveError.Server -> null; else -> throw e }
                if (++attempt > MAX_LIST_RETRIES) throw e
                val wait = retryPolicy.delayMs(attempt, retryAfter)
                if (!quiet) setContent(crumb, FolderContent.Loading(itemsSoFar, retryingIn = wait))
                sleep(wait)
                if (!quiet) setContent(crumb, FolderContent.Loading(itemsSoFar))
            }
        }
    }

    private suspend fun listInto(crumb: Crumb, resume: FolderContent.Loaded?, refresh: Boolean) {
            try {
                // Pages can overlap while the folder changes. Use one Compose row per Drive id,
                // keeping distinct shortcuts and refreshing the metadata of repeated items.
                val byId = resume?.items.orEmpty().associateByTo(linkedMapOf(), DriveItem::id)
                var token = resume?.incomplete?.nextPageToken
                var incompleteSearch = resume?.incomplete?.reason == Incomplete.Reason.DRIVE_INCOMPLETE_SEARCH
                var pages = 0
                do {
                    val page = pageWithBackoff(crumb, token, byId.size, quiet = refresh)
                    page.items.associateByTo(byId, DriveItem::id)
                    incompleteSearch = incompleteSearch || page.incompleteSearch
                    token = page.nextPageToken
                    if (token != null && !refresh) setContent(crumb, FolderContent.Loading(byId.size))
                } while (token != null && ++pages < DriveRepository.MAX_PAGES)
                val items = byId.values.toList()
                val listing = FolderListing(items, token, incompleteSearch)
                if (listing.isComplete) {
                    listed[crumb.id] = items
                    setContent(crumb, FolderContent.Loaded(items))
                    runCatching { cache.storeListing(null, crumb.id, crumb.resourceKey, items) }
                } else {
                    // Visible, not cached, not remembered as complete.
                    val reason = if (incompleteSearch) Incomplete.Reason.DRIVE_INCOMPLETE_SEARCH else Incomplete.Reason.PAGE_LIMIT
                    setContent(crumb, FolderContent.Loaded(items, incomplete = Incomplete(reason, token)))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: NeedsConsentException) {
                setContent(crumb, FolderContent.Error("Google needs your permission to read this folder again. Your Drive originals stay unchanged.", true, e.pendingIntent))
            } catch (e: Exception) {
                if (refresh && _state.value.content is FolderContent.Loaded) {
                    // Keep the listing on screen; just say the refresh didn't work.
                    _state.update { it.copy(notice = "Couldn't refresh: ${messageFor(e)}") }
                    return
                }
                val cached = runCatching { cache.cachedChildren(crumb.id) }.getOrNull()
                if (cached != null && e is IOException) setContent(crumb, FolderContent.Loaded(cached, fromCache = true))
                else setContent(crumb, FolderContent.Error(messageFor(e)))
            }
    }

    private fun setContent(crumb: Crumb, content: FolderContent) =
        _state.update { if (it.current.id == crumb.id) it.copy(content = content) else it }

    private fun setError(message: String, needsConsent: Boolean) =
        _state.update { it.copy(content = FolderContent.Error(message, needsConsent)) }

    private fun messageFor(e: Exception): String = when (e) {
        is DriveError.NotFound -> "This folder wasn't found, or this Google account can't open it. Check the link's sharing (and that the full link, incl. resourcekey, was pasted)."
        is DriveError.Forbidden -> "Access denied: ${e.message}"
        is DriveError -> e.message ?: "Drive error"
        is IOException -> "No connection. Check the network and retry."
        else -> e.message ?: "Something went wrong"
    }

    fun setDestination(uri: String) = viewModelScope.launch { settingsStore?.setDestination(uri) }
    fun setWifiOnly(v: Boolean) = viewModelScope.launch { settingsStore?.setWifiOnly(v) }
    fun setKeepStructure(v: Boolean) = viewModelScope.launch { settingsStore?.setKeepStructure(v) }
    fun setSkipExisting(v: Boolean) = viewModelScope.launch { settingsStore?.setSkipExisting(v) }

    private val _startError = MutableStateFlow<DownloadStartError?>(null)
    val startError = _startError.asStateFlow()
    private val _starting = MutableStateFlow(false)
    val starting = _starting.asStateFlow()

    /** Selections as batch picks: parent names from the linked root (excluded) down to where each was picked. */
    fun picks(): List<PickedItem> = _state.value.selected.values.map { sel ->
        PickedItem(sel.item, sel.path.drop(1).map { it.name }, sel.path.drop(1).map { it.id })
    }

    /** "Start download" (covers "Download this folder" too: it's just a selection). One active batch at a time. */
    fun startDownload(onStarted: (Long) -> Unit) {
        val c = controller ?: return
        val s = settings.value
        val dest = s.lastDestTreeUri ?: return reportStartError("Choose a folder to save to first.")
        val picks = picks().ifEmpty { return }
        if (!_starting.compareAndSet(false, true)) return
        clearStartError()
        viewModelScope.launch {
            try {
                val id = c.create(NewBatch(root.id, root.name, picks, dest, s.keepStructure, s.wifiOnly, s.skipExisting))
                clearSelection()
                onStarted(id)
            } catch (e: CancellationException) { throw e
            } catch (e: ActiveBatchExists) {
                _startError.value = DownloadStartError(
                    "Finish or cancel the active download first. Return here with Back to keep this selection.",
                    e.batchId,
                )
            } catch (_: Exception) {
                reportStartError("Could not start the download. Check Downloads for interrupted work before trying again.")
            } finally {
                _starting.value = false
            }
        }
    }

    fun markNotificationsAsked() = viewModelScope.launch { settingsStore?.markNotificationsAsked() }
    fun dismissGuide() = viewModelScope.launch { settingsStore?.setGuideStep(6) }
    fun reportStartError(message: String) { _startError.value = DownloadStartError(message) }
    fun clearStartError() { _startError.value = null }

    companion object {
        /** Retries per page for 429/5xx before showing the error (then "Retry" is manual). */
        const val MAX_LIST_RETRIES = 3
    }
}
