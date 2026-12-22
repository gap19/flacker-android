package io.github.gap19.flacker.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.DefaultMediaCodecAdapterFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.flac.FlacExtractor
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import io.github.gap19.flacker.MainActivity
import io.github.gap19.flacker.R
import io.github.gap19.flacker.data.Durable
import io.github.gap19.flacker.data.SettingsStore
import io.github.gap19.flacker.library.ShelfStore
import io.github.gap19.flacker.library.Track
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.pow

@Immutable
enum class SleepMode { OFF, END_OF_TRACK, END_OF_ALBUM, MINUTES }

@Immutable
data class SleepTimerState(
    val mode: SleepMode = SleepMode.OFF,
    val endsAtElapsedMs: Long = 0L,
    val totalMinutes: Int = 0,
) {
    val active: Boolean get() = mode != SleepMode.OFF
    fun remainingMs(nowElapsedMs: Long = SystemClock.elapsedRealtime()): Long =
        if (mode == SleepMode.MINUTES) (endsAtElapsedMs - nowElapsedMs).coerceAtLeast(0L) else 0L
}

/** Audio lives here, so playback continues with the screen off or the app closed. */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class, ExperimentalApi::class])
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private var exoPlayer: ExoPlayer? = null
    private lateinit var handler: Handler
    private lateinit var store: QueueStore
    /** ReplayGain mode in memory; the app sends the new value when it changes. */
    private var gainMode = "off"
    private var muted = false
    private var fadeMultiplier = 1f
    private var lastAlbumKey: String? = null
    private var sleepJobActive = false
    /** Consecutive unplayable items skipped, so a queue of missing files cannot loop forever. */
    private var failures = 0
    /** While a saved queue is applied, its stored shuffle order must not be replaced. */
    private var restoring = false
    private var checkpointScheduled = false

    private val saveSoon = Runnable { exoPlayer?.let(store::save) }

    /** Saves position every 15 s ONLY while actively playing (zero idle wakeups when paused). */
    private val checkpoint = object : Runnable {
        override fun run() {
            val p = exoPlayer
            if (p != null && p.isPlaying) {
                store.save(p)
                handler.postDelayed(this, 15_000L)
            } else {
                checkpointScheduled = false
            }
        }
    }

    private val sleepTick = object : Runnable {
        override fun run() {
            val p = exoPlayer ?: run { sleepJobActive = false; return }
            val state = sleepTimer.value
            if (state.mode != SleepMode.MINUTES) {
                sleepJobActive = false
                if (fadeMultiplier != 1f) {
                    fadeMultiplier = 1f
                    applyGain(p)
                }
                return
            }
            val remaining = state.remainingMs()
            when {
                remaining <= 0L -> {
                    p.pause()
                    fadeMultiplier = 1f
                    applyGain(p)
                    sleepTimer.value = SleepTimerState()
                    sleepJobActive = false
                    session?.broadcastCustomCommand(
                        SessionCommand(SLEEP_FIRED, Bundle.EMPTY),
                        Bundle.EMPTY,
                    )
                }
                remaining <= FADE_MS -> {
                    fadeMultiplier = (remaining.toFloat() / FADE_MS).coerceIn(0f, 1f)
                    applyGain(p)
                    handler.postDelayed(this, 200L)
                }
                else -> {
                    if (fadeMultiplier != 1f) {
                        fadeMultiplier = 1f
                        applyGain(p)
                    }
                    val nextDelay = minOf(1_000L, (remaining - FADE_MS).coerceAtLeast(200L))
                    handler.postDelayed(this, nextDelay)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        handler = Handler(mainLooper)
        store = QueueStore(this)
        gainMode = SettingsStore.load(this).replayGain
        setMediaNotificationProvider(
            androidx.media3.session.DefaultMediaNotificationProvider.Builder(this).build()
                .apply { setSmallIcon(R.drawable.ic_notification) },
        )
        setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_NEVER)
        @Suppress("DEPRECATION")
        val audioOnly = RenderersFactory { eventHandler, _, audioListener, _, _ ->
            arrayOf(
                MediaCodecAudioRenderer(
                    this,
                    DefaultMediaCodecAdapterFactory(this).forceDisableAsynchronous(),
                    MediaCodecSelector.DEFAULT,
                    false,
                    eventHandler,
                    audioListener,
                    DefaultAudioSink.Builder(this)
                        .setAudioTrackBufferSizeProvider(
                            DefaultAudioTrackBufferSizeProvider.Builder()
                                .setMinPcmBufferDurationUs(750_000)
                                .setTargetPcmBufferDurationUs(1_500_000)
                                .setMaxPcmBufferDurationUs(1_500_000)
                                .setPcmBufferMultiplicationFactor(6)
                                .build(),
                        )
                        .setAudioProcessors(arrayOf(AudioMeter.Processor()))
                        .build(),
                ),
            )
        }
        val localFlac = ProgressiveMediaSource.Factory(
            DefaultDataSource.Factory(this),
            ExtractorsFactory { arrayOf(FlacExtractor()) },
        )
        val player = ExoPlayer.Builder(this, audioOnly, localFlac)
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(30_000, 180_000, 500, 1_000)
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .build(),
            )
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .experimentalSetDynamicSchedulingEnabled(true)
            .build()
        exoPlayer = player
        player.setShuffleOrder(QueueShuffleOrder(IntArray(0), needsAnchor = true))
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                android.util.Log.e("FLACker", "Playback error", error)
                session?.broadcastCustomCommand(
                    SessionCommand(PLAY_ERROR, Bundle.EMPTY),
                    Bundle().apply { putString("title", player.currentMediaItem?.mediaMetadata?.title?.toString()) },
                )
                if (failures < player.mediaItemCount && player.hasNextMediaItem()) {
                    failures++
                    val resume = player.playWhenReady
                    player.seekToNextMediaItem()
                    player.prepare()
                    player.playWhenReady = resume
                }
            }

            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                val prevAlbum = lastAlbumKey
                val nextAlbum = item?.mediaMetadata?.extras?.getString("albumKey")
                    ?: item?.mediaId?.let { TrackRegistry[it]?.albumKey }
                lastAlbumKey = nextAlbum
                val timer = sleepTimer.value
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && !restoring) {
                    val stopForTrack = timer.mode == SleepMode.END_OF_TRACK
                    val stopForAlbum = timer.mode == SleepMode.END_OF_ALBUM && prevAlbum != null && nextAlbum != prevAlbum
                    if (stopForTrack || stopForAlbum) {
                        player.pause()
                        sleepTimer.value = SleepTimerState()
                        cancelSleepTick(player)
                        session?.broadcastCustomCommand(SessionCommand(SLEEP_FIRED, Bundle.EMPTY), Bundle.EMPTY)
                    }
                }
                applyGain(player)
                updateFavoriteButton(item?.mediaId)
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED && player.shuffleModeEnabled && !restoring) {
                    reshuffle(player)
                }
                save()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && !restoring) {
                    val mode = sleepTimer.value.mode
                    if (mode == SleepMode.END_OF_TRACK || mode == SleepMode.END_OF_ALBUM) {
                        sleepTimer.value = SleepTimerState()
                        cancelSleepTick(player)
                    }
                }
            }

            override fun onShuffleModeEnabledChanged(enabled: Boolean) {
                if (enabled && !restoring) reshuffle(player)
                save()
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                save()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    failures = 0
                    startCheckpoint()
                    if (sleepTimer.value.mode == SleepMode.MINUTES && !sleepJobActive) startSleepTick()
                } else {
                    stopCheckpoint()
                    AudioMeter.reset()
                    save(now = true)
                }
            }

            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) {
                    if (player.shuffleModeEnabled && !restoring && (player.shuffleOrder as? QueueShuffleOrder)?.needsAnchor == true) {
                        reshuffle(player)
                    }
                    save()
                }
            }
        })
        store.restore(player, start = { restoring = true }) {
            lastAlbumKey = player.currentMediaItem?.mediaMetadata?.extras?.getString("albumKey")
            applyGain(player)
            updateFavoriteButton(player.currentMediaItem?.mediaId)
            handler.post { restoring = false }
        }
        // Manual Next from any controller (UI, notification, lock screen, headset) advances even under Repeat One.
        val sessionPlayer = object : ForwardingPlayer(player) {
            private fun advancePastRepeatOne(): Boolean {
                if (repeatMode != REPEAT_MODE_ONE || mediaItemCount <= 0) return false
                val nextIdx = currentTimeline.getNextWindowIndex(
                    currentMediaItemIndex,
                    REPEAT_MODE_OFF,
                    shuffleModeEnabled,
                )
                if (nextIdx != C.INDEX_UNSET) {
                    seekTo(nextIdx, 0L)
                    return true
                }
                return false
            }

            override fun seekToNext() {
                if (!advancePastRepeatOne()) super.seekToNext()
            }

            override fun seekToNextMediaItem() {
                if (!advancePastRepeatOne()) super.seekToNextMediaItem()
            }
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).putExtra(MainActivity.OPEN_NOW, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, sessionPlayer)
            .setSessionActivity(open)
            .setCallback(object : MediaSession.Callback {
                override fun onCustomCommand(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    customCommand: SessionCommand,
                    args: Bundle,
                ) = when (customCommand.customAction) {
                    REFRESH_GAIN -> {
                        gainMode = args.getString(MODE) ?: SettingsStore.load(this@PlaybackService).replayGain
                        applyGain(player)
                        Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    SET_MUTE -> {
                        muted = args.getBoolean(VALUE, false)
                        applyGain(player)
                        Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    SET_SLEEP_TIMER -> {
                        val modeName = args.getString(MODE) ?: SleepMode.OFF.name
                        val mode = runCatching { SleepMode.valueOf(modeName) }.getOrDefault(SleepMode.OFF)
                        val minutes = args.getInt(VALUE, 0)
                        if (mode == SleepMode.MINUTES && minutes > 0) {
                            sleepTimer.value = SleepTimerState(
                                mode = SleepMode.MINUTES,
                                endsAtElapsedMs = SystemClock.elapsedRealtime() + minutes * 60_000L,
                                totalMinutes = minutes,
                            )
                            startSleepTick()
                        } else if (mode == SleepMode.END_OF_TRACK || mode == SleepMode.END_OF_ALBUM) {
                            cancelSleepTick(player)
                            sleepTimer.value = SleepTimerState(mode = mode)
                        } else {
                            cancelSleepTick(player)
                            sleepTimer.value = SleepTimerState()
                        }
                        Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    TOGGLE_FAVORITE -> {
                        val uri = player.currentMediaItem?.mediaId
                        if (uri != null) {
                            val favNow = uri !in SettingsStore.load(this@PlaybackService).favorites
                            updateFavoriteButton(uri, isFav = favNow)
                            session.broadcastCustomCommand(
                                SessionCommand(FAVORITE_CHANGED, Bundle.EMPTY),
                                Bundle().apply {
                                    putString("uri", uri)
                                    putBoolean("favorite", favNow)
                                },
                            )
                            store.runAsync {
                                runCatching {
                                    SettingsStore.update(this@PlaybackService) { s ->
                                        s.copy(favorites = if (favNow) s.favorites + uri else s.favorites - uri)
                                    }
                                }
                            }
                        }
                        Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    REFRESH_FAVORITE -> {
                        updateFavoriteButton(player.currentMediaItem?.mediaId)
                        Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    else -> super.onCustomCommand(session, controller, customCommand, args)
                }

                // Controllers never send arbitrary URIs; the media id is the document URI.
                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: MutableList<MediaItem>,
                ) = Futures.immediateFuture(
                    mediaItems.map { it.buildUpon().setUri(it.mediaId).build() }.toMutableList(),
                )

                override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
                    val isSelf = controller.packageName == packageName
                    val cmds = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                        .add(SessionCommand(TOGGLE_FAVORITE, Bundle.EMPTY))
                    if (isSelf) {
                        cmds.add(SessionCommand(REFRESH_GAIN, Bundle.EMPTY))
                        cmds.add(SessionCommand(SET_MUTE, Bundle.EMPTY))
                        cmds.add(SessionCommand(SET_SLEEP_TIMER, Bundle.EMPTY))
                        cmds.add(SessionCommand(REFRESH_FAVORITE, Bundle.EMPTY))
                    }
                    val playerCmds = if (isSelf) {
                        MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS
                    } else {
                        MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                            .removeAll(Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS)
                            .build()
                    }
                    return MediaSession.ConnectionResult.accept(cmds.build(), playerCmds)
                }
            })
            .build()
        updateFavoriteButton(null)
    }

    private fun updateFavoriteButton(mediaId: String?, isFav: Boolean? = null) {
        val s = session ?: return
        val fav = isFav ?: (mediaId != null && mediaId in SettingsStore.load(this).favorites)
        val icon = if (fav) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED
        val label = if (fav) "Remove from favorites" else "Favorite"
        val button = CommandButton.Builder(icon)
            .setDisplayName(label)
            .setSessionCommand(SessionCommand(TOGGLE_FAVORITE, Bundle.EMPTY))
            .setEnabled(mediaId != null)
            .build()
        s.setCustomLayout(listOf(button))
    }

    private fun startCheckpoint() {
        if (checkpointScheduled) return
        checkpointScheduled = true
        handler.postDelayed(checkpoint, 15_000L)
    }

    private fun stopCheckpoint() {
        checkpointScheduled = false
        handler.removeCallbacks(checkpoint)
    }

    private fun startSleepTick() {
        handler.removeCallbacks(sleepTick)
        sleepJobActive = true
        handler.post(sleepTick)
    }

    private fun cancelSleepTick(player: Player) {
        handler.removeCallbacks(sleepTick)
        sleepJobActive = false
        if (fadeMultiplier != 1f) {
            fadeMultiplier = 1f
            applyGain(player)
        }
    }

    /** Coalesce bursts (a new queue fires a transition and a timeline change) into one write. */
    private fun save(now: Boolean = false) {
        handler.removeCallbacks(saveSoon)
        if (now) saveSoon.run() else handler.postDelayed(saveSoon, 500)
    }

    private fun reshuffle(player: ExoPlayer) {
        if (player.mediaItemCount == 0) return
        player.setShuffleOrder(QueueShuffleOrder.startingAt(player.currentMediaItemIndex, player.mediaItemCount))
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    /**
     * Background playback continues while minimized or with the screen off (neither calls onTaskRemoved),
     * but swiping FLACker away from the app switcher stops playback immediately and terminates the service.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        stopCheckpoint()
        sleepTimer.value = SleepTimerState()
        exoPlayer?.let { p ->
            cancelSleepTick(p)
            p.playWhenReady = false
            p.pause()
            store.save(p, sync = true)
            p.stop()
        }
        AudioMeter.reset()
        stopForeground(STOP_FOREGROUND_REMOVE)
        pauseAllPlayersAndStopSelf()
    }

    override fun onDestroy() {
        stopCheckpoint()
        handler.removeCallbacksAndMessages(null)
        sleepJobActive = false
        fadeMultiplier = 1f
        exoPlayer?.let { store.save(it, sync = true) }
        session?.release()
        session = null
        exoPlayer?.release()
        exoPlayer = null
        store.close()
        AudioMeter.reset()
        running = false
        super.onDestroy()
    }

    /** ReplayGain from the tags, limited by the stored peak, scaled by mute/sleep fade. */
    private fun applyGain(player: Player) {
        val extras = player.currentMediaItem?.mediaMetadata?.extras
        val base = if (muted) 0f else gainFor(extras, gainMode).toFloat()
        player.volume = (base * fadeMultiplier).coerceIn(0f, 1f)
    }

    companion object {
        const val REFRESH_GAIN = "io.github.gap19.flacker.REFRESH_GAIN"
        const val SET_MUTE = "io.github.gap19.flacker.SET_MUTE"
        const val SET_SLEEP_TIMER = "io.github.gap19.flacker.SET_SLEEP_TIMER"
        const val TOGGLE_FAVORITE = "io.github.gap19.flacker.TOGGLE_FAVORITE"
        const val REFRESH_FAVORITE = "io.github.gap19.flacker.REFRESH_FAVORITE"
        const val FAVORITE_CHANGED = "io.github.gap19.flacker.FAVORITE_CHANGED"
        const val SLEEP_FIRED = "io.github.gap19.flacker.SLEEP_FIRED"
        const val MODE = "mode"
        const val VALUE = "value"
        const val PLAY_ERROR = "io.github.gap19.flacker.PLAY_ERROR"
        private const val FADE_MS = 6_000L

        /** True while the service exists in this process: music is playing or was paused from the notification. */
        @Volatile var running = false

        /** In-process sleep timer state observed by NowScreen and FocusScreen. */
        val sleepTimer = MutableStateFlow(SleepTimerState())

        /** Lightweight in-process registry so MediaItem Bundles never carry full JSON Track payloads. */
        val TrackRegistry = ConcurrentHashMap<String, Track>()

        fun gainFor(extras: Bundle?, mode: String): Double {
            if (extras == null) return 1.0
            fun value(key: String) = if (extras.containsKey(key)) extras.getDouble(key) else null
            val (db, peak) = when (mode) {
                "track" -> value("gainTrack") to value("peakTrack")
                "album" -> (value("gainAlbum") ?: value("gainTrack")) to (value("peakAlbum") ?: value("peakTrack"))
                else -> null to null
            }
            return gain(db, peak)
        }

        fun gain(db: Double?, peak: Double?): Double {
            if (db == null) return 1.0
            var g = 10.0.pow(db.coerceIn(-60.0, 30.0) / 20.0)
            if (peak != null && peak > 0) g = minOf(g, 1.0 / peak)
            return g.coerceIn(0.0, 1.0)
        }

        fun item(t: Track, artwork: File?): MediaItem = item(t, artwork?.path)

        internal fun item(t: Track, artworkPath: String?): MediaItem {
            TrackRegistry[t.uri] = t
            val extras = Bundle().apply {
                putString("albumKey", t.albumKey)
                artworkPath?.let { putString("artwork", it) }
                t.gainTrack?.let { putDouble("gainTrack", it) }
                t.gainAlbum?.let { putDouble("gainAlbum", it) }
                t.peakTrack?.let { putDouble("peakTrack", it) }
                t.peakAlbum?.let { putDouble("peakAlbum", it) }
            }
            val meta = MediaMetadata.Builder()
                .setTitle(t.title)
                .setArtist(t.artist)
                .setAlbumTitle(t.album)
                .setAlbumArtist(t.albumArtist)
                .setTrackNumber(t.number)
                .setDiscNumber(t.disc)
                .setTotalDiscCount(t.discTotal)
                .setDurationMs((t.duration * 1000).toLong())
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setExtras(extras)
            if (artworkPath != null) meta.setArtworkUri(Uri.fromFile(File(artworkPath)))
            return MediaItem.Builder().setMediaId(t.uri).setUri(t.uri).setMediaMetadata(meta.build()).build()
        }

        fun track(item: MediaItem?): Track? = item?.mediaId?.let { TrackRegistry[it] }

        /** A queue entry without stored track data still gets a row, named from its metadata. */
        fun fallback(item: MediaItem): Track = Track(
            uri = item.mediaId, root = "", path = item.mediaId.substringAfterLast("%2F").substringAfterLast('/'),
            title = item.mediaMetadata.title?.toString() ?: Uri.decode(item.mediaId.substringAfterLast("%2F")),
            artist = item.mediaMetadata.artist?.toString().orEmpty(),
            albumArtist = item.mediaMetadata.albumArtist?.toString().orEmpty(),
            album = item.mediaMetadata.albumTitle?.toString().orEmpty(),
        )
    }
}

/**
 * Queue, index, position, modes and shuffle order survive restarts; restoring never starts
 * sound. Stored as compact binary `queue.bin`, with transparent read fallback from `queue.json`.
 */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
class QueueStore(private val context: Context) {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(context.mainLooper)
    private val binFile get() = File(context.filesDir, "queue.bin")
    private val jsonFile get() = File(context.filesDir, "queue.json")

    internal data class SavedQueue(
        val tracks: List<Track>,
        val artwork: List<String?>,
        val index: Int,
        val position: Long,
        val shuffle: Boolean,
        val repeat: Int,
        val order: IntArray?,
    )

    companion object {
        private const val MAGIC = 0x464C4B51 // "FLKQ"
        private const val VERSION = 1

        internal fun encodeQueue(q: SavedQueue): ByteArray {
            val bytes = ByteArrayOutputStream()
            DataOutputStream(bytes).use { out ->
                with(ShelfStore) {
                    out.writeInt(MAGIC)
                    out.writeInt(VERSION)
                    out.writeInt(q.index)
                    out.writeLong(q.position)
                    out.writeBoolean(q.shuffle)
                    out.writeInt(q.repeat)
                    val ord = q.order?.takeIf { it.size == q.tracks.size }
                    out.writeInt(ord?.size ?: 0)
                    ord?.forEach { out.writeInt(it) }
                    out.writeInt(q.tracks.size)
                    for (i in q.tracks.indices) {
                        writeTrack(out, q.tracks[i])
                        val art = q.artwork.getOrNull(i)
                        out.writeBoolean(art != null)
                        if (art != null) out.text(art)
                    }
                }
            }
            return bytes.toByteArray()
        }

        internal fun decodeQueue(bytes: ByteArray): SavedQueue =
            DataInputStream(ByteArrayInputStream(bytes)).use { input ->
                if (input.readInt() != MAGIC || input.readInt() != VERSION) {
                    throw IOException("Unknown queue format")
                }
                val index = input.readInt()
                val position = input.readLong()
                val shuffle = input.readBoolean()
                val repeat = input.readInt()
                val orderLen = input.readInt()
                val order = if (orderLen > 0) IntArray(orderLen) { input.readInt() } else null
                val count = input.readInt()
                val tracks = ArrayList<Track>(count)
                val artwork = ArrayList<String?>(count)
                repeat(count) {
                    tracks += ShelfStore.readTrack(input)
                    artwork += if (input.readBoolean()) input.readUTF() else null
                }
                SavedQueue(tracks, artwork, index, position, shuffle, repeat, order)
            }
    }

    private fun snapshot(player: Player): SavedQueue {
        val n = player.mediaItemCount
        val tracks = ArrayList<Track>(n)
        val artwork = ArrayList<String?>(n)
        for (i in 0 until n) {
            val item = player.getMediaItemAt(i)
            val t = PlaybackService.TrackRegistry[item.mediaId] ?: PlaybackService.fallback(item)
            tracks += t
            artwork += item.mediaMetadata.extras?.getString("artwork")
        }
        val order = (player as? ExoPlayer)?.shuffleOrder?.let { it as? QueueShuffleOrder }?.indices()
        return SavedQueue(
            tracks, artwork, player.currentMediaItemIndex, player.currentPosition.coerceAtLeast(0),
            player.shuffleModeEnabled, player.repeatMode, order?.takeIf { it.size == tracks.size },
        )
    }

    private fun write(s: SavedQueue) {
        runCatching {
            Durable.writeBytes(binFile, encodeQueue(s))
            if (jsonFile.isFile) runCatching { jsonFile.delete() }
        }.onFailure { android.util.Log.e("FLACker", "Queue not saved", it) }
    }

    fun save(player: Player, sync: Boolean = false) {
        val s = runCatching { snapshot(player) }.getOrNull() ?: return
        if (sync) write(s) else io.execute { write(s) }
    }

    fun runAsync(task: () -> Unit) {
        io.execute(task)
    }

    private fun readSaved(): SavedQueue? {
        Durable.readBytes(binFile)?.let { bytes ->
            runCatching { return decodeQueue(bytes) }
        }
        return runCatching {
            val o = JSONObject(Durable.read(jsonFile) ?: return null)
            val a = o.getJSONArray("items")
            val tracks = ArrayList<Track>(a.length())
            val artwork = ArrayList<String?>(a.length())
            for (i in 0 until a.length()) {
                val e = a.getJSONObject(i)
                val obj = e.optJSONObject("track") ?: JSONObject(e.getString("track"))
                tracks += Track.fromJson(obj)
                artwork += e.optString("artwork").takeIf { p -> p.isNotEmpty() && p != "null" }
            }
            val order = o.optJSONArray("order")?.let { arr -> IntArray(arr.length()) { arr.getInt(it) } }
            SavedQueue(tracks, artwork, o.optInt("index"), o.optLong("position"), o.optBoolean("shuffle"), o.optInt("repeat"), order)
        }.getOrNull()
    }

    fun restore(player: ExoPlayer, start: () -> Unit, done: () -> Unit) {
        io.execute {
            val saved = readSaved() ?: return@execute
            if (saved.tracks.isEmpty()) return@execute
            val items = List(saved.tracks.size) { i ->
                PlaybackService.item(saved.tracks[i], saved.artwork.getOrNull(i))
            }
            main.post {
                if (items.isEmpty() || player.mediaItemCount > 0) return@post
                start()
                player.setMediaItems(items, saved.index.coerceIn(0, items.size - 1), saved.position)
                player.shuffleModeEnabled = saved.shuffle
                saved.order?.let { QueueShuffleOrder.restore(it, items.size) }?.let(player::setShuffleOrder)
                player.repeatMode = saved.repeat
                player.playWhenReady = false
                player.prepare()
                done()
            }
        }
    }

    fun close() = io.shutdown()
}
