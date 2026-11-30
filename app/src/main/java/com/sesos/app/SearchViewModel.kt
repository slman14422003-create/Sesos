package com.sesos.app

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

enum class HomeMode { IDLE, LINK, SEARCH, PLAYLIST }
enum class SearchTab { SONGS, PLAYLISTS }

class SearchViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("sesos_prefs", Context.MODE_PRIVATE)

    var text by mutableStateOf("")
    var mode by mutableStateOf(HomeMode.IDLE)
    var tab by mutableStateOf(SearchTab.SONGS)
    var searched by mutableStateOf("")

    var songs by mutableStateOf<List<Yt.Track>>(emptyList())
    var songsLoading by mutableStateOf(false)
    var songsError by mutableStateOf<String?>(null)

    var lists by mutableStateOf<List<Yt.Playlist>>(emptyList())
    var listsLoading by mutableStateOf(false)
    var listsError by mutableStateOf<String?>(null)

    var playlist by mutableStateOf<Yt.Playlist?>(null)
    var tracks by mutableStateOf<List<Yt.Track>>(emptyList())
    var tracksLoading by mutableStateOf(false)
    var tracksError by mutableStateOf<String?>(null)

    var preview by mutableStateOf<Yt.Track?>(null)

    // a playlist opened from a pasted link, with the user's checkbox selection (entry urls, in list order)
    var listData by mutableStateOf<Yt.PlaylistData?>(null)
    var listDataLoading by mutableStateOf(false)
    var listDataError by mutableStateOf<String?>(null)
    var selected by mutableStateOf<Set<String>>(emptySet())
    private var listDataSeq = 0

    var recents by mutableStateOf(loadRecents())

    private var songsSeq = 0
    private var listsSeq = 0
    private var tracksSeq = 0
    private var listsFor = ""

    private fun loadRecents(): List<String> =
        (prefs.getString("recents", "") ?: "").split('\n').filter { it.isNotBlank() }

    private fun addRecent(q: String) {
        recents = (listOf(q) + recents.filterNot { it.equals(q, ignoreCase = true) }).take(8)
        prefs.edit().putString("recents", recents.joinToString("\n")).apply()
    }

    fun clearRecents() {
        recents = emptyList()
        prefs.edit().remove("recents").apply()
    }

    private fun err(t: Throwable): String =
        (t.message ?: t.javaClass.simpleName).let { if (it.length > 220) it.takeLast(220) else it }

    /** The single bar accepts either a link (analysed) or free text (YouTube search). */
    fun submit(vm: MainViewModel) {
        val t = text.trim()
        if (t.isEmpty()) return
        val link = UrlUtils.extract(t)
        if (link != null && UrlUtils.isPlaylistUrl(link)) {
            openLinkPlaylist(link)
        } else if (link != null) {
            searched = ""
            playlist = null
            listData = null
            mode = HomeMode.LINK
            vm.url = t
            vm.analyze()
        } else {
            search(t)
        }
    }

    fun search(query: String) {
        val q = query.replace('\n', ' ').trim()
        if (q.isEmpty()) return
        text = q
        searched = q
        mode = HomeMode.SEARCH
        playlist = null
        tab = SearchTab.SONGS
        lists = emptyList()
        listsError = null
        listsFor = ""
        addRecent(q)
        val my = ++songsSeq
        songsLoading = true
        songsError = null
        songs = emptyList()
        viewModelScope.launch {
            try {
                val r = Yt.searchSongs(q)
                if (my == songsSeq) songs = r
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (my == songsSeq) songsError = err(t)
            } finally {
                if (my == songsSeq) songsLoading = false
            }
        }
    }

    fun selectTab(t: SearchTab) {
        tab = t
        if (t == SearchTab.PLAYLISTS && listsFor != searched && searched.isNotBlank()) loadLists(searched)
    }

    private fun loadLists(q: String) {
        val my = ++listsSeq
        listsFor = q
        listsLoading = true
        listsError = null
        lists = emptyList()
        viewModelScope.launch {
            try {
                val r = Yt.searchPlaylists(q)
                if (my == listsSeq) lists = r
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (my == listsSeq) listsError = err(t)
            } finally {
                if (my == listsSeq) listsLoading = false
            }
        }
    }

    fun openLinkPlaylist(link: String) {
        searched = ""
        playlist = null
        mode = HomeMode.PLAYLIST
        listData = null
        listDataError = null
        listDataLoading = true
        selected = emptySet()
        val my = ++listDataSeq
        viewModelScope.launch {
            try {
                val r = Yt.playlistFromUrl(link)
                if (my == listDataSeq) {
                    listData = r
                    selected = r.entries.map { it.url }.toSet()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (my == listDataSeq) listDataError = err(t)
            } finally {
                if (my == listDataSeq) listDataLoading = false
            }
        }
    }

    fun toggle(url: String) { selected = if (url in selected) selected - url else selected + url }
    fun selectAll() { selected = listData?.entries?.map { it.url }?.toSet() ?: emptySet() }
    fun deselectAll() { selected = emptySet() }

    /** Queues every ticked entry as its own item; the scheduler then runs them within the concurrency limit and duplicates are skipped. */
    fun downloadSelected(ctx: Context, vm: MainViewModel, kind: Kind, height: Int?, done: (added: Int, skipped: Int) -> Unit) {
        val data = listData ?: return
        val picked = data.entries.filter { it.url in selected }
        if (picked.isEmpty()) return
        vm.guardMobile(picked.size, 0L, false) { policy ->
            var added = 0
            var skipped = 0
            for (e in picked) {
                if (DownloadCenter.isDuplicate(e.url, kind, height, false)) { skipped++; continue }
                val info = MediaInfo(
                    pageUrl = e.url, title = e.title, thumbnail = e.thumb, uploader = e.channel, duration = e.duration,
                    heights = emptyList(), hasVideo = kind == Kind.VIDEO, hasAudio = true, imageUrl = null
                )
                DownloadService.start(ctx, info, kind, height, false, 0L, false, policy)
                added++
            }
            done(added, skipped)
        }
    }

    fun openPlaylist(p: Yt.Playlist) {
        playlist = p
        tracks = emptyList()
        tracksError = null
        tracksLoading = true
        val my = ++tracksSeq
        viewModelScope.launch {
            try {
                val r = Yt.playlistTracks(p)
                if (my == tracksSeq) tracks = r
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (my == tracksSeq) tracksError = err(t)
            } finally {
                if (my == tracksSeq) tracksLoading = false
            }
        }
    }

    /** Opens the full options (video qualities, MP3, image) of one search result. */
    fun openOptions(t: Yt.Track, vm: MainViewModel) {
        mode = HomeMode.LINK
        vm.url = t.url
        vm.analyze()
    }

    fun clear() {
        text = ""
        mode = HomeMode.IDLE
        playlist = null
        listData = null
        listDataSeq++
        listDataLoading = false
        selected = emptySet()
    }

    /** Returns true when the back press was consumed. */
    fun back(): Boolean = when {
        playlist != null -> { playlist = null; true }
        mode == HomeMode.LINK && searched.isNotBlank() -> { mode = HomeMode.SEARCH; text = searched; true }
        mode != HomeMode.IDLE -> { clear(); true }
        else -> false
    }
}
