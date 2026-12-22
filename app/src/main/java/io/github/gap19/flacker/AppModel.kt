package io.github.gap19.flacker

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.Futures
import io.github.gap19.flacker.data.Filter
import io.github.gap19.flacker.data.FilterCatalog
import io.github.gap19.flacker.data.HistoryEntry
import io.github.gap19.flacker.data.HistoryStore
import io.github.gap19.flacker.data.PlaylistsStore
import io.github.gap19.flacker.data.SavedPlaylist
import io.github.gap19.flacker.data.Settings
import io.github.gap19.flacker.data.SettingsStore
import io.github.gap19.flacker.library.Album
import io.github.gap19.flacker.library.Covers
import io.github.gap19.flacker.library.EditionFormatter
import io.github.gap19.flacker.library.EditionReport
import io.github.gap19.flacker.library.FlacReader
import io.github.gap19.flacker.library.LibraryIndex
import io.github.gap19.flacker.library.LibraryStore
import io.github.gap19.flacker.library.Lyrics
import io.github.gap19.flacker.library.LyricsText
import io.github.gap19.flacker.library.Scanner
import io.github.gap19.flacker.library.ShelfStore
import io.github.gap19.flacker.library.Track
import io.github.gap19.flacker.library.albums
import io.github.gap19.flacker.library.count
import io.github.gap19.flacker.library.year
import io.github.gap19.flacker.playback.PlaybackService
import io.github.gap19.flacker.playback.SleepMode
import io.github.gap19.flacker.playback.SleepTimerState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale

sealed interface Screen {
    data object Albums : Screen
    data object Artists : Screen
    data object Tracks : Screen
    data object Favorites : Screen
    data object Recent : Screen
    data class Artist(val name: String) : Screen
    data class AlbumPage(val key: String) : Screen
    data object Now : Screen
    data object Focus : Screen
    data class Gallery(val key: String) : Screen
    data object Preferences : Screen
}

enum class CoverOrigin { GRID, FEATURE, MINI_PLAYER, NOW }

@Immutable
data class PlayerState(
    val current: Track? = null,
    val index: Int = -1,
    val queue: List<Track> = emptyList(),
    val playing: Boolean = false,
    val shuffle: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF,
    val durationMs: Long = 0,
    val positionRevision: Int = 0,
)

/** [read] of [queued] new or changed files have been opened; zero queued means only checking folders. */
@Immutable
data class ScanState(val running: Boolean = false, val read: Int = 0, val queued: Int = 0, val full: Boolean = false)

data class UiMessage(
    val text: String,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null,
)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class AppModel(app: Application, saved: androidx.lifecycle.SavedStateHandle) : AndroidViewModel(app) {
    private val context get() = getApplication<Application>()
    val settings = MutableStateFlow(SettingsStore.load(app))
    /** Loaded off the main thread at start; large libraries take a moment to parse. */
    val index = MutableStateFlow(LibraryIndex.EMPTY)
    val albums = MutableStateFlow<List<Album>>(emptyList())
    val catalog = MutableStateFlow(FilterCatalog())
    val allTracks = MutableStateFlow<List<Track>>(emptyList())
    val history = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val playlists = MutableStateFlow<List<SavedPlaylist>>(emptyList())
    val scan = MutableStateFlow(ScanState())
    /** True until the saved index has been loaded and the shelf built from it. */
    val loading = MutableStateFlow(true)
    val player = MutableStateFlow(PlayerState())
    val muted = MutableStateFlow(false)
    val lyrics = MutableStateFlow(Lyrics())
    val sleepTimer: StateFlow<SleepTimerState> get() = PlaybackService.sleepTimer

    /** Immediate text bound to the Search field cursor. */
    val searchInput = MutableStateFlow("")
    /** Debounced query used by library lists (0 ms when cleared, 80 ms while typing). */
    val query = MutableStateFlow("")

    /** Snackbar messages with optional Undo actions. */
    val messages = Channel<UiMessage>(Channel.BUFFERED)
    val covers = Covers(app) { index.value }.apply { preferEmbedded = settings.value.preferEmbedded }
    val stack = mutableStateListOf<Screen>(Screen.Albums)
    val screen get() = stack.last()

    /** Which surface originated the active cover transition (prevents duplicate sharedElement keys). */
    var coverOrigin by mutableStateOf(CoverOrigin.GRID)

    private var controller: MediaController? = null
    private val future: com.google.common.util.concurrent.ListenableFuture<MediaController>
    private var byUri: Map<String, Track> = emptyMap()
    private var coverOf: Map<String, Track> = emptyMap()
    private var generation = 0
    private var scanJob: Job? = null
    private var scanAgain = false
    private var scanAgainFull = false
    private var lyricsJob: Job? = null
    private var historyJob: Job? = null
    private var removed: Pair<Int, MediaItem>? = null
    private var trackSerial = 0L
    private var lastTrackKey: String? = null
    private var listenedMs = 0L
    private var recordedSerial = -1L
    private var lastTickElapsed = 0L
    private var positionRev = 0

    /** Queue edits apply in the order they were asked, even though items are built off the main thread. */
    private val queueLock = Mutex()
    private var playJob: Job? = null
    /** One writer for state.json and history.json, so an older snapshot can never overwrite a newer one. */
    private val writer = Dispatchers.IO.limitedParallelism(1)

    /** Completed once the full index is loaded; scans and folder lookups wait for it. */
    private val indexReady = CompletableDeferred<Unit>()
    private var warmJob: Job? = null

    init {
        val newStart = !FlackerApp.startHandled && !PlaybackService.running && !saved.contains(STARTED)
        FlackerApp.startHandled = true
        saved[STARTED] = true

        // Debounce search typing (80 ms); clearing resets immediately with zero lag.
        viewModelScope.launch {
            searchInput.drop(1).collect { text ->
                if (text.isEmpty()) query.value = ""
            }
        }
        viewModelScope.launch {
            searchInput.drop(1).debounce(80).collect { text ->
                if (text.isNotEmpty() && query.value != text) query.value = text
            }
        }

        // Load optional listening history and saved playlists off the main thread.
        viewModelScope.launch(Dispatchers.IO) {
            history.value = HistoryStore.load(context)
            playlists.value = PlaylistsStore.list(context)
        }

        val kept = FlackerApp.lastShelf as? Shelf
        val keptIndex = FlackerApp.lastIndex
        if (kept != null && keptIndex != null) {
            publish(kept)
            index.value = keptIndex
            indexReady.complete(Unit)
            loading.value = false
        }
        if (kept == null || keptIndex == null) viewModelScope.launch {
            val t0 = SystemClock.elapsedRealtime()
            val shelf = withContext(Dispatchers.IO) { FlackerApp.takePreloadedShelf() ?: ShelfStore.load(context) }
            if (shelf != null && albums.value.isEmpty()) {
                publish(withContext(Dispatchers.Default) { Shelf(shelf) })
                loading.value = false
            }
            val t1 = SystemClock.elapsedRealtime()
            val loaded = withContext(Dispatchers.IO) { LibraryStore.load(context) }
            if (index.value === LibraryIndex.EMPTY) index.value = loaded
            FlackerApp.lastIndex = index.value
            indexReady.complete(Unit)
            val t2 = SystemClock.elapsedRealtime()
            if (shelf == null || stamp(shelf.flatMap { it.tracks }) != stamp(index.value.tracks)) {
                rebuild(index.value, warm = true)
            } else {
                warmCovers(shelf)
            }
            loading.value = false
            android.util.Log.i(
                "FLACker",
                "Start: shelf ${if (shelf == null) "missing" else "shown"} in ${t1 - t0} ms, index loaded in ${t2 - t1} ms " +
                    "(${loaded.tracks.size} tracks, ${loaded.dirs.size} folders), ready in ${SystemClock.elapsedRealtime() - t0} ms",
            )
            checkPermissions()
            val s = settings.value
            val neverRead = index.value.tracks.isEmpty() && index.value.dirs.isEmpty()
            if (s.roots.isNotEmpty() && (neverRead || (s.refreshOnLaunch && newStart))) rescan()
        }

        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        future = MediaController.Builder(app, token)
            .setListener(object : MediaController.Listener {
                override fun onCustomCommand(controller: MediaController, command: SessionCommand, args: Bundle) =
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS)).also {
                        when (command.customAction) {
                            PlaybackService.PLAY_ERROR -> {
                                val title = args.getString("title") ?: "track"
                                notify("Could not play “$title”. The file may have been moved or damaged.")
                            }
                            PlaybackService.FAVORITE_CHANGED -> {
                                val uri = args.getString("uri")
                                val fav = args.getBoolean("favorite", false)
                                if (uri != null) {
                                    settings.value = settings.value.let { st ->
                                        st.copy(favorites = if (fav) st.favorites + uri else st.favorites - uri)
                                    }
                                }
                            }
                            PlaybackService.SLEEP_FIRED -> notify("Sleep timer paused playback.")
                        }
                    }
            })
            .buildAsync()
        future.addListener({
            val c = runCatching { future.get() }.onFailure {
                android.util.Log.e("FLACker", "No connection to the playback service", it)
            }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    val timelineChanged = events.contains(Player.EVENT_TIMELINE_CHANGED)
                    if (events.contains(Player.EVENT_POSITION_DISCONTINUITY)) positionRev++
                    refresh(timelineChanged)
                }
            })
            refresh(true)
        }, ContextCompat.getMainExecutor(app))
    }

    fun notify(text: String) {
        messages.trySend(UiMessage(text))
    }

    fun notifyUndo(text: String, action: () -> Unit) {
        messages.trySend(UiMessage(text, actionLabel = "Undo", onAction = action))
    }

    fun setSearch(text: String) {
        searchInput.value = text
        if (text.isEmpty()) query.value = ""
    }

    // Navigation -----------------------------------------------------------------------------

    fun open(s: Screen, origin: CoverOrigin? = null) {
        if (origin != null) coverOrigin = origin
        if (s == screen) return
        if (s in listOf(Screen.Albums, Screen.Artists, Screen.Tracks, Screen.Favorites, Screen.Recent)) {
            stack.clear()
            stack.add(s)
            return
        }
        val at = stack.indexOf(s)
        if (at >= 0) {
            while (stack.size > at + 1) stack.removeAt(stack.size - 1)
        } else stack.add(s)
    }

    fun back(): Boolean {
        if (stack.size <= 1) return false
        stack.removeAt(stack.size - 1)
        return true
    }

    // Library --------------------------------------------------------------------------------

    fun addRoot(uri: Uri) {
        val granted = runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.isSuccess
        if (!granted) {
            notify("Android did not grant lasting access to that folder. Try choosing it again.")
            return
        }
        val s = uri.toString()
        val roots = settings.value.roots
        if (s in roots) return rescan()
        if (roots.any { contains(it, s) }) {
            notify("That folder is already part of the library.")
            return
        }
        val inside = roots.filter { contains(s, it) }
        inside.forEach(::releaseRoot)
        update { it.copy(roots = it.roots - inside.toSet() + s) }
        rescan()
    }

    private fun contains(parent: String, child: String): Boolean = runCatching {
        val p = parent.toUri(); val c = child.toUri()
        if (p.authority != c.authority) return false
        val a = android.provider.DocumentsContract.getTreeDocumentId(p)
        val b = android.provider.DocumentsContract.getTreeDocumentId(c)
        b == a || b.startsWith(if (a.endsWith(":") || a.endsWith("/")) a else "$a/")
    }.getOrDefault(false)

    private fun releaseRoot(uri: String) {
        runCatching {
            context.contentResolver.releasePersistableUriPermission(uri.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun checkPermissions() {
        val held = context.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri.toString() }.toSet()
        val lost = settings.value.roots.filter { it !in held }
        if (lost.isNotEmpty()) {
            notify("No access to ${count(lost.size, "folder", "folders")} of the library. Choose them again in Preferences.")
        }
    }

    fun removeRoot(uri: String) {
        releaseRoot(uri)
        update { it.copy(roots = it.roots - uri) }
        rescan()
    }

    fun rescan(full: Boolean = false) {
        if (scanJob?.isActive == true) {
            scanAgain = true
            if (full) scanAgainFull = true
            return
        }
        scanAgain = false
        scanAgainFull = false
        scanJob = viewModelScope.launch {
            try {
                scan.value = ScanState(true, full = full)
                indexReady.await()
                val roots = settings.value.roots.map { it.toUri() }
                val before = index.value
                val previousErrors = before.errors
                val job = coroutineContext[Job]
                val result = withContext(Dispatchers.IO) {
                    Scanner(context).scan(roots, before, { job?.isCancelled == true }, full) { read, queued ->
                        scan.value = ScanState(true, read, queued, full)
                    }
                }
                index.value = result
                FlackerApp.lastIndex = result
                if (result.tracks != before.tracks || roots.isEmpty()) rebuild(result, warm = roots.isNotEmpty())
                val known = before.tracks.mapTo(HashSet()) { it.uri }
                val added = result.tracks.count { it.uri !in known }
                if (added > 0 && known.isNotEmpty()) notify(if (added == 1) "1 new track added." else "$added new tracks added.")
                runCatching { withContext(Dispatchers.IO) { LibraryStore.save(context, result) } }
                    .onFailure { notify("Could not save the library index (${it.message}).") }
                update { it.copy(lastScan = System.currentTimeMillis()) }
                val fresh = (result.errors - previousErrors.toSet()).size
                if (fresh > 0 && !scanAgain) notify(
                    if (fresh == 1) "1 file could not be read or is still incomplete."
                    else "$fresh files could not be read or are still incomplete.",
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                notify("Reading the library failed: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                scan.value = ScanState(false)
            }
            if (scanAgain) {
                val nextFull = scanAgainFull
                scanAgainFull = false
                viewModelScope.launch { scanJob?.join(); rescan(nextFull) }
            }
        }
    }

    fun cancelScan() = scanJob?.cancel()

    /** Precomputed shelf and filter catalog built off the main thread. */
    internal class Shelf(val albums: List<Album>) {
        val allTracks: List<Track> = albums.flatMap { it.tracks }
        val byUri: Map<String, Track> = allTracks.associateBy { it.uri }
        val coverOf: Map<String, Track> = buildMap(allTracks.size) {
            for (a in albums) {
                val c = a.coverOrNull ?: continue
                for (t in a.tracks) put(t.uri, c)
            }
        }
        val catalog: FilterCatalog = FilterCatalog(
            genres = allTracks.asSequence()
                .flatMap { it.genres }
                .filter { it.isNotBlank() }
                .distinctBy { it.lowercase(Locale.ROOT) }
                .sortedBy { it.lowercase(Locale.ROOT) }
                .toList(),
            years = allTracks.asSequence()
                .flatMap { listOf(year(it.date), year(it.originalDate)) }
                .filter { it.isNotEmpty() }
                .distinct()
                .sorted()
                .toList(),
        )
    }

    private fun publish(shelf: Shelf) {
        FlackerApp.lastShelf = shelf
        albums.value = shelf.albums
        allTracks.value = shelf.allTracks
        catalog.value = shelf.catalog
        byUri = shelf.byUri
        coverOf = shelf.coverOf
        for (t in shelf.allTracks) PlaybackService.TrackRegistry[t.uri] = t
        dropStaleFilter(shelf.catalog)
    }

    private suspend fun rebuild(idx: LibraryIndex, warm: Boolean) {
        val g = ++generation
        val built = withContext(Dispatchers.IO) { Shelf(albums(idx) { uri -> readText(uri) }) }
        if (g != generation) return
        publish(built)
        viewModelScope.launch(writer) { runCatching { ShelfStore.save(context, built.albums) } }
        if (warm) warmCovers(built.albums)
    }

    private fun warmCovers(list: List<Album>) {
        warmJob?.cancel()
        warmJob = viewModelScope.launch(Dispatchers.IO) { covers.warm(list); covers.prune() }
    }

    private fun dropStaleFilter(cat: FilterCatalog) {
        val f = settings.value.filter
        if (albums.value.isEmpty() || (f.genre.isEmpty() && f.year.isEmpty())) return
        val genreOk = f.genre.isEmpty() || cat.genres.any { it.equals(f.genre, ignoreCase = true) }
        val yearOk = f.year.isEmpty() || f.year in cat.years
        if (!genreOk || !yearOk) {
            setFilter(f.copy(genre = if (genreOk) f.genre else "", year = if (yearOk) f.year else ""))
        }
    }

    private fun readText(uri: String): String? =
        covers.read(uri, LyricsText.MAX_TEXT)?.let(LyricsText::decode)

    fun coverTrack(t: Track?): Track? = t?.let { coverOf[it.uri] ?: it }

    fun album(key: String) = albums.value.firstOrNull { it.key == key }

    fun filteredAlbums(): List<Album> {
        val s = settings.value
        var list = s.filter.albums(albums.value, s.favorites, query.value)
        (screen as? Screen.Artist)?.let { a -> list = list.filter { it.artist == a.name } }
        return list
    }

    fun recentAlbums(): List<Album> {
        val map = albums.value.associateBy { it.key }
        val seen = HashSet<String>()
        return history.value.asSequence()
            .filter { seen.add(it.albumKey) }
            .mapNotNull { map[it.albumKey] }
            .toList()
    }

    fun tracks(favoritesOnly: Boolean): List<Track> {
        val s = settings.value
        val terms = query.value.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotEmpty() }
        val active = s.filter.active
        return allTracks.value.filter { t ->
            (!favoritesOnly || t.uri in s.favorites) &&
                (!active || s.filter.accepts(t, s.favorites)) &&
                terms.all { it in t.searchKey }
        }
    }

    // Playback -------------------------------------------------------------------------------

    private fun item(t: Track): MediaItem {
        val cover = coverOf[t.uri] ?: t
        val art = covers.file(cover).takeIf { it.isFile || cover.hasCover || covers.hasExternal(cover) }
        return PlaybackService.item(t, art)
    }

    private fun queueEdit(
        tracks: List<Track>,
        materializeIndex: Int? = null,
        edit: (MediaController, List<MediaItem>) -> Unit,
    ): Job =
        viewModelScope.launch {
            queueLock.withLock {
                if (materializeIndex != null && materializeIndex in tracks.indices) {
                    val c = coverTrack(tracks[materializeIndex])
                    if (c != null && !covers.file(c).isFile) {
                        runCatching { covers.loadEntry(c, Covers.THUMB) }
                    }
                }
                val items = withContext(Dispatchers.Default) { tracks.map(::item) }
                val c = controller ?: return@withLock
                edit(c, items)
            }
        }

    fun play(tracks: List<Track>, start: Int = 0) {
        if (controller == null || tracks.isEmpty()) return
        val startIdx = start.coerceIn(0, tracks.lastIndex)
        playJob?.cancel()
        playJob = queueEdit(tracks, materializeIndex = startIdx) { c, items ->
            c.setMediaItems(items, startIdx, 0)
            c.prepare()
            c.play()
        }
    }

    fun shuffleAlbum(tracks: List<Track>) {
        if (controller == null || tracks.isEmpty()) return
        val start = tracks.indices.random()
        playJob?.cancel()
        playJob = queueEdit(tracks, materializeIndex = start) { c, items ->
            c.shuffleModeEnabled = true
            c.setMediaItems(items, start, 0)
            c.prepare()
            c.play()
        }
    }

    fun playNext(t: Track) = playNext(listOf(t))

    fun playNext(ts: List<Track>) {
        val c = controller ?: return
        if (ts.isEmpty()) return
        if (c.mediaItemCount == 0) return play(ts)
        queueEdit(ts) { ctl, items ->
            ctl.addMediaItems((ctl.currentMediaItemIndex + 1).coerceAtMost(ctl.mediaItemCount), items)
            notify(if (ts.size == 1) "Added to play next." else "${ts.size} tracks added to play next.")
        }
    }

    fun append(ts: List<Track>) {
        if (controller == null || ts.isEmpty()) return
        queueEdit(ts) { c, items ->
            if (c.mediaItemCount == 0) {
                c.setMediaItems(items); c.prepare()
            } else c.addMediaItems(items)
            notify(if (ts.size == 1) "1 track added to the queue" else "${ts.size} tracks added to the queue")
        }
    }

    fun toggle() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else {
            if (c.playbackState == Player.STATE_ENDED) c.seekTo(c.currentMediaItemIndex, 0)
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            c.play()
        }
    }

    fun stopForExit() {
        controller?.run {
            pause()
            stop()
        }
    }

    /** Manual Next advances even under Repeat One (handled uniformly in PlaybackService). */
    fun next() {
        controller?.seekToNext()
    }

    fun previous() = controller?.seekToPrevious()
    fun seek(ms: Long) {
        controller?.seekTo(ms.coerceAtLeast(0))
        positionRev++
    }
    fun jump(i: Int) = controller?.run { seekTo(i, 0); play() }
    fun position(): Long = controller?.currentPosition ?: 0
    fun bufferedTo(): Long = controller?.bufferedPosition ?: 0

    fun shuffle() = controller?.run { shuffleModeEnabled = !shuffleModeEnabled }
    fun repeat() = controller?.run {
        repeatMode = when (repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    fun toggleMute() {
        val next = !muted.value
        muted.value = next
        controller?.sendCustomCommand(
            SessionCommand(PlaybackService.SET_MUTE, Bundle.EMPTY),
            Bundle().apply { putBoolean(PlaybackService.VALUE, next) },
        )
    }

    fun setSleepTimer(mode: SleepMode, minutes: Int = 0) {
        controller?.sendCustomCommand(
            SessionCommand(PlaybackService.SET_SLEEP_TIMER, Bundle.EMPTY),
            Bundle().apply {
                putString(PlaybackService.MODE, mode.name)
                putInt(PlaybackService.VALUE, minutes)
            },
        )
        when (mode) {
            SleepMode.OFF -> notify("Sleep timer turned off.")
            SleepMode.END_OF_TRACK -> notify("Will pause at the end of this track.")
            SleepMode.END_OF_ALBUM -> notify("Will pause at the end of this album.")
            SleepMode.MINUTES -> notify("Sleep timer set for $minutes min.")
        }
    }

    fun cancelSleepTimer() = setSleepTimer(SleepMode.OFF)

    fun move(from: Int, to: Int) {
        val c = controller ?: return
        if (to in 0 until c.mediaItemCount) c.moveMediaItem(from, to)
    }

    fun remove(i: Int) {
        val c = controller ?: return
        if (i !in 0 until c.mediaItemCount) return
        removed = i to c.getMediaItemAt(i)
        c.removeMediaItem(i)
        notifyUndo("Track removed from the queue.") { undoRemove() }
    }

    fun undoRemove() {
        val (i, item) = removed ?: return
        val c = controller ?: return
        c.addMediaItem(i.coerceAtMost(c.mediaItemCount), item)
        if (c.playbackState == Player.STATE_IDLE) c.prepare()
        removed = null
    }

    fun randomAlbum() {
        val a = filteredAlbums().randomOrNull() ?: return notify("No album matches the filters.")
        controller?.run { shuffleModeEnabled = false; repeatMode = Player.REPEAT_MODE_OFF }
        play(a.tracks)
        open(Screen.AlbumPage(a.key))
    }

    private fun refresh(timeline: Boolean) {
        val c = controller ?: return
        val queue = if (timeline || player.value.queue.size != c.mediaItemCount) {
            List(c.mediaItemCount) { i ->
                val it = c.getMediaItemAt(i)
                byUri[it.mediaId] ?: PlaybackService.track(it) ?: PlaybackService.fallback(it)
            }
        } else player.value.queue
        val current = c.currentMediaItem?.let { byUri[it.mediaId] ?: PlaybackService.track(it) }
        val old = player.value.current
        val trackKey = current?.let { "${c.currentMediaItemIndex}:${it.uri}" }
        if (trackKey != lastTrackKey) {
            lastTrackKey = trackKey
            trackSerial++
            listenedMs = 0L
            recordedSerial = -1L
            lastTickElapsed = SystemClock.elapsedRealtime()
        }
        val state = PlayerState(
            current = current,
            index = c.currentMediaItemIndex,
            queue = queue,
            playing = c.isPlaying,
            shuffle = c.shuffleModeEnabled,
            repeat = c.repeatMode,
            durationMs = c.duration.takeIf { it > 0 } ?: ((current?.duration ?: 0.0) * 1000).toLong(),
            positionRevision = positionRev,
        )
        player.value = state
        if (current?.uri != old?.uri) loadLyrics(current)
        syncHistoryTracker(state)
    }

    // Listening History ----------------------------------------------------------------------

    private fun syncHistoryTracker(state: PlayerState) {
        val shouldTrack = settings.value.history && state.playing && state.current != null && recordedSerial != trackSerial
        if (!shouldTrack) {
            historyJob?.cancel()
            historyJob = null
            return
        }
        if (historyJob?.isActive == true) return
        lastTickElapsed = SystemClock.elapsedRealtime()
        historyJob = viewModelScope.launch {
            while (isActive) {
                delay(1_000L)
                val now = SystemClock.elapsedRealtime()
                val dt = (now - lastTickElapsed).coerceIn(0L, 2_000L)
                lastTickElapsed = now
                val p = player.value
                val track = p.current ?: break
                if (!settings.value.history || !p.playing || recordedSerial == trackSerial) break
                listenedMs += dt
                if (HistoryStore.shouldRecordListen(listenedMs, p.durationMs)) {
                    recordedSerial = trackSerial
                    val updated = HistoryStore.recordEntry(history.value, track, System.currentTimeMillis() / 1000L)
                    history.value = updated
                    viewModelScope.launch(writer) {
                        runCatching { HistoryStore.save(context, updated) }
                    }
                    break
                }
            }
        }
    }

    fun clearHistory() {
        history.value = emptyList()
        recordedSerial = trackSerial
        viewModelScope.launch(writer) {
            runCatching { HistoryStore.save(context, emptyList()) }
        }
        notify("Local history cleared.")
    }

    // Playlists ------------------------------------------------------------------------------

    fun refreshPlaylists() {
        viewModelScope.launch(Dispatchers.IO) {
            playlists.value = PlaylistsStore.list(context)
        }
    }

    fun saveQueueAsPlaylist(name: String) {
        val tracks = player.value.queue
        if (tracks.isEmpty()) return notify("The queue is empty.")
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                PlaylistsStore.save(context, name, tracks)
                playlists.value = PlaylistsStore.list(context)
            }.onSuccess {
                notify("Playlist saved in FLACker's data.")
            }.onFailure {
                notify(it.message ?: "Could not save the playlist.")
            }
        }
    }

    fun playSavedPlaylist(p: SavedPlaylist) {
        viewModelScope.launch(Dispatchers.IO) {
            val tracks = PlaylistsStore.load(context, p.fileName, allTracks.value, byUri)
            if (tracks.isEmpty()) {
                notify("No tracks from “${p.name}” are available in the library.")
            } else {
                withContext(Dispatchers.Main) {
                    play(tracks)
                    open(Screen.Now)
                }
            }
        }
    }

    fun appendSavedPlaylist(p: SavedPlaylist) {
        viewModelScope.launch(Dispatchers.IO) {
            val tracks = PlaylistsStore.load(context, p.fileName, allTracks.value, byUri)
            if (tracks.isEmpty()) notify("No tracks from “${p.name}” are available in the library.")
            else withContext(Dispatchers.Main) { append(tracks) }
        }
    }

    fun deleteSavedPlaylist(p: SavedPlaylist) {
        viewModelScope.launch(Dispatchers.IO) {
            val backup = PlaylistsStore.readRaw(context, p.fileName)
            if (PlaylistsStore.delete(context, p.fileName)) {
                playlists.value = PlaylistsStore.list(context)
                if (backup != null) {
                    notifyUndo("Playlist deleted.") {
                        viewModelScope.launch(Dispatchers.IO) {
                            if (PlaylistsStore.restoreRaw(context, p.fileName, backup)) {
                                playlists.value = PlaylistsStore.list(context)
                            }
                        }
                    }
                } else {
                    notify("Playlist deleted.")
                }
            }
        }
    }

    fun importPlaylist(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val raw = covers.read(uri.toString(), 8 * 1024 * 1024)?.let(LyricsText::decode)
                ?: return@launch notify("Could not read that playlist file.")
            indexReady.await()
            val tracks = PlaylistsStore.resolveM3u(raw, allTracks.value, byUri)
            if (tracks.isEmpty()) return@launch notify("No matching library FLAC tracks found in that playlist.")
            val displayName = queryDisplayName(uri)?.substringBeforeLast('.') ?: "Imported playlist"
            runCatching {
                PlaylistsStore.save(context, displayName, tracks)
                playlists.value = PlaylistsStore.list(context)
            }.onSuccess {
                notify("Imported “$displayName” (${count(tracks.size, "track", "tracks")}).")
            }.onFailure {
                notify("Could not save imported playlist.")
            }
        }
    }

    fun exportPlaylist(p: SavedPlaylist, targetUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val bytes = PlaylistsStore.readRaw(context, p.fileName)
                ?: return@launch notify("Could not read that playlist.")
            runCatching {
                context.contentResolver.openOutputStream(targetUri)!!.use { it.write(bytes) }
            }.onSuccess {
                notify("Playlist exported.")
            }.onFailure {
                notify("Could not export the playlist.")
            }
        }
    }

    /** Open an external FLAC or M3U/M3U8 URI picked from a file manager or Android's "Open with". */
    fun openExternalUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            indexReady.await()
            val s = uri.toString()
            val existing = byUri[s]
            if (existing != null) {
                withContext(Dispatchers.Main) {
                    play(listOf(existing))
                    open(Screen.Now)
                }
                return@launch
            }
            val displayName = queryDisplayName(uri) ?: uri.lastPathSegment.orEmpty()
            val lower = displayName.lowercase(Locale.ROOT)
            val mime = context.contentResolver.getType(uri).orEmpty().lowercase(Locale.ROOT)
            val isPlaylist = lower.endsWith(".m3u") || lower.endsWith(".m3u8") || "mpegurl" in mime
            if (isPlaylist) {
                val raw = covers.read(s, 8 * 1024 * 1024)?.let(LyricsText::decode)
                    ?: return@launch notify("Could not read that playlist.")
                val tracks = PlaylistsStore.resolveM3u(raw, allTracks.value, byUri)
                if (tracks.isEmpty()) return@launch notify("No matching library FLAC tracks found in that playlist.")
                withContext(Dispatchers.Main) {
                    play(tracks)
                    open(Screen.Now)
                }
                return@launch
            }
            val track = runCatching {
                val size = querySize(uri)
                context.contentResolver.openInputStream(uri)!!.buffered(16 * 1024).use {
                    val m = FlacReader.read(it, size)
                    FlacReader.track(m, s, "", displayName.ifEmpty { "Track.flac" }, size, 0L)
                }
            }.getOrNull()
            if (track == null) {
                notify("Could not open that FLAC file.")
                return@launch
            }
            withContext(Dispatchers.Main) {
                play(listOf(track))
                open(Screen.Now)
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
        }
    }.getOrNull()

    private fun querySize(uri: Uri): Long = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L
        } ?: 0L
    }.getOrDefault(0L)

    // Lyrics ---------------------------------------------------------------------------------

    private fun loadLyrics(t: Track?) {
        lyricsJob?.cancel()
        if (t == null) { lyrics.value = Lyrics(); return }
        lyrics.value = Lyrics("", "Reading local lyrics…")
        lyricsJob = viewModelScope.launch(Dispatchers.IO) {
            indexReady.await()
            val found = findLyrics(t)
            if (isActive && player.value.current?.uri == t.uri) lyrics.value = found
        }
    }

    private fun findLyrics(t: Track): Lyrics {
        var marker: String? = null
        // Skip SAF IPC open when the library scan already confirmed no embedded lyrics tag exists.
        if (t.hasLyrics) {
            runCatching {
                context.contentResolver.openInputStream(t.uri.toUri())!!.buffered(64 * 1024).use {
                    FlacReader.read(it, t.size, details = true).lyrics
                }
            }.getOrNull()?.takeIf { it.length <= LyricsText.MAX_TEXT }?.let { raw ->
                val text = LyricsText.plain(raw)
                if (LyricsText.instrumental(raw)) marker = "Marked instrumental in the local file"
                else if (text.isNotBlank()) return Lyrics(text, "Lyrics embedded in the FLAC")
            }
        }
        val idx = index.value
        val folder = idx.children(t.root, t.directory)
        val lyricDirs = folder.filter { it.isDir && it.name.lowercase(Locale.ROOT) in setOf("lyrics") }
            .sortedBy { it.name }
            .map { idx.children(t.root, if (t.directory.isEmpty()) it.name else "${t.directory}/${it.name}") }
        for (e in LyricsText.candidates(t, folder, lyricDirs)) {
            val raw = readText(e.uri) ?: continue
            if (LyricsText.instrumental(raw)) { marker = "Marked instrumental in the local file"; continue }
            val text = LyricsText.plain(raw)
            if (text.isNotBlank()) return Lyrics(text, e.name)
        }
        return Lyrics("", marker ?: "No local lyrics for this track")
    }

    /** Structured editorial report for the Edition details sheet, read on demand. */
    suspend fun editionReport(t: Track): EditionReport = withContext(Dispatchers.IO) {
        val tags = runCatching {
            context.contentResolver.openInputStream(t.uri.toUri())!!.buffered(64 * 1024).use {
                FlacReader.read(it, t.size, details = true).tags
            }
        }.getOrElse { mapOf("ERROR" to listOf(it.message ?: "Could not read the tags")) }
        EditionFormatter.format(t, tags)
    }

    // Preferences ----------------------------------------------------------------------------

    fun update(change: (Settings) -> Settings) {
        val before = settings.value
        val after = change(before)
        settings.value = after
        if (after.history != before.history) syncHistoryTracker(player.value)
        viewModelScope.launch(writer) {
            runCatching { SettingsStore.save(context, settings.value) }
                .onFailure { notify("Could not save preferences (${it.message}).") }
        }
    }

    fun rememberGalleryPage(albumKey: String, itemId: String) {
        update { s ->
            val next = LinkedHashMap(s.galleryPages)
            next.remove(albumKey)
            next[albumKey] = itemId
            while (next.size > Settings.MAX_GALLERY_PAGES) {
                val first = next.keys.firstOrNull() ?: break
                next.remove(first)
            }
            s.copy(galleryPages = next)
        }
    }

    fun toggleFavorite(t: Track) {
        update {
            it.copy(favorites = if (t.uri in it.favorites) it.favorites - t.uri else it.favorites + t.uri)
        }
        if (player.value.current?.uri == t.uri) {
            controller?.sendCustomCommand(SessionCommand(PlaybackService.REFRESH_FAVORITE, Bundle.EMPTY), Bundle.EMPTY)
        }
    }

    fun setFilter(f: Filter) = update { it.copy(filter = f) }

    fun setReplayGain(mode: String) {
        update { it.copy(replayGain = mode) }
        controller?.sendCustomCommand(
            SessionCommand(PlaybackService.REFRESH_GAIN, Bundle.EMPTY),
            Bundle().apply { putString(PlaybackService.MODE, mode) },
        )
    }

    fun setPreferEmbedded(on: Boolean) {
        update { it.copy(preferEmbedded = on) }
        covers.clearMemory()
        covers.preferEmbedded = on
        warmCovers(albums.value)
    }

    fun cycleClock() = update { it.copy(clock = (it.clock + 1) % 3) }

    fun albumRemainingMs(): Long? {
        val p = player.value
        val c = controller ?: return null
        if (p.shuffle || p.current == null || p.index < 0) return null
        val key = p.current.albumKey
        val rest = p.queue.drop(p.index).takeWhile { it.albumKey == key }.sumOf { it.duration }
        return (rest * 1000).toLong() - c.currentPosition
    }

    override fun onCleared() {
        historyJob?.cancel()
        MediaController.releaseFuture(future)
    }

    private companion object {
        const val STARTED = "started"

        fun stamp(tracks: List<Track>): Long =
            tracks.fold(tracks.size.toLong()) { acc, t -> acc + (t.uri.hashCode().toLong() * 1_000_003L xor t.modified xor t.size) }
    }
}
