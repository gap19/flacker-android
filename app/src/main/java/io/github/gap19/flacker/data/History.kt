package io.github.gap19.flacker.data

import android.content.Context
import androidx.compose.runtime.Immutable
import io.github.gap19.flacker.library.Track
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Optional, bounded local listening history, kept apart from the music collection. */
@Immutable
data class HistoryEntry(
    val uri: String,
    val album: String,
    val artist: String,
    val albumKey: String,
    val at: Long,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("uri", uri)
        .put("album", album)
        .put("artist", artist)
        .put("albumKey", albumKey)
        .put("at", at)

    companion object {
        fun fromJson(o: JSONObject) = HistoryEntry(
            uri = o.optString("uri"),
            album = o.optString("album"),
            artist = o.optString("artist"),
            albumKey = o.optString("albumKey"),
            at = o.optLong("at"),
        )
    }
}

object HistoryStore {
    const val MAX_ENTRIES = 500
    private const val MAX_BYTES = 4L * 1024 * 1024

    private fun file(context: Context) = File(context.filesDir, "history.json")

    /** Same rule as FLACker for Linux: 30 seconds or half the track, whichever comes first. */
    fun shouldRecordListen(listenedMs: Long, durationMs: Long): Boolean {
        if (durationMs <= 0L) return false
        val threshold = minOf(30_000L, (durationMs / 2L).coerceAtLeast(1_000L))
        return listenedMs >= threshold
    }

    fun recordEntry(existing: List<HistoryEntry>, track: Track, nowEpochSec: Long): List<HistoryEntry> =
        buildList(minOf(existing.size + 1, MAX_ENTRIES)) {
            add(HistoryEntry(track.uri, track.album, track.artist, track.albumKey, nowEpochSec))
            for (entry in existing) {
                if (size >= MAX_ENTRIES) break
                add(entry)
            }
        }

    internal fun encode(entries: List<HistoryEntry>): String =
        JSONArray().apply { entries.take(MAX_ENTRIES).forEach { put(it.toJson()) } }.toString()

    internal fun decode(text: String): List<HistoryEntry> {
        val arr = JSONArray(text)
        return List(minOf(arr.length(), MAX_ENTRIES)) { HistoryEntry.fromJson(arr.getJSONObject(it)) }
    }

    fun load(context: Context): List<HistoryEntry> {
        val f = file(context)
        if (!f.isFile || f.length() > MAX_BYTES) return emptyList()
        return runCatching { Durable.read(f)?.let(::decode) }.getOrNull().orEmpty()
    }

    fun save(context: Context, entries: List<HistoryEntry>) {
        Durable.write(file(context), encode(entries))
    }
}
