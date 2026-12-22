package io.github.gap19.flacker.data

import android.content.Context
import androidx.compose.runtime.Immutable
import io.github.gap19.flacker.library.Album
import io.github.gap19.flacker.library.Track
import io.github.gap19.flacker.library.year
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

@Immutable
data class FilterCatalog(
    val genres: List<String> = emptyList(),
    val years: List<String> = emptyList(),
)

/** Collection filter and order. Filters never rewrite metadata or reorder an album. */
@Immutable
data class Filter(
    val genre: String = "",
    val year: String = "",
    val originalYear: Boolean = false,
    /** 0 all, 1 high resolution, 2 up to 16 bit / 48 kHz. */
    val quality: Int = 0,
    val favorites: Boolean = false,
    /** 0 artist and edition, 1 title, 2 edition year, 3 original year. */
    val sort: Int = 0,
) {
    val active get() = genre.isNotEmpty() || year.isNotEmpty() || quality != 0 || favorites

    /** Short human-readable summary of active filters, matching the desktop player. */
    fun summary(): String = buildList {
        if (genre.isNotEmpty()) add(genre)
        if (year.isNotEmpty()) add(if (originalYear) "Original $year" else year)
        when (quality) {
            1 -> add("Hi-Res")
            2 -> add("Up to 16/48")
        }
        if (favorites) add("Favorites")
    }.joinToString(" · ")

    fun accepts(t: Track, favoriteUris: Set<String>): Boolean {
        val date = if (originalYear) t.originalDate else t.date
        return (genre.isEmpty() || t.genres.any { it.equals(genre, ignoreCase = true) }) &&
            (year.isEmpty() || year(date) == year) &&
            (quality == 0 || (quality == 1) == t.highRes) &&
            (!favorites || t.uri in favoriteUris)
    }

    fun albums(all: List<Album>, favoriteUris: Set<String>, query: String): List<Album> {
        val terms = query.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotEmpty() }
        val isActive = active
        val selected = all.filter { a ->
            terms.all { it in a.searchKey } && (!isActive || a.tracks.any { accepts(it, favoriteUris) })
        }
        fun sortYear(a: Album) = if (sort == 3) a.originalYear else a.year
        return when (sort) {
            1 -> selected.sortedWith(compareBy({ it.titleLower }, { it.artistLower }, { sortYear(it) }, { it.key }))
            2, 3 -> selected.sortedWith(compareBy({ if (sortYear(it).isEmpty()) "1" else "0" + sortYear(it) }, { it.artistLower }, { it.titleLower }, { it.key }))
            else -> selected
        }
    }

    fun toJson() = JSONObject().put("genre", genre).put("year", year).put("originalYear", originalYear)
        .put("quality", quality).put("favorites", favorites).put("sort", sort)

    companion object {
        fun fromJson(o: JSONObject?) = if (o == null) Filter() else Filter(
            o.optString("genre"), o.optString("year"), o.optBoolean("originalYear"),
            o.optInt("quality"), o.optBoolean("favorites"), o.optInt("sort"),
        )
    }
}

@Immutable
data class Settings(
    val roots: List<String> = emptyList(),
    val favorites: Set<String> = emptySet(),
    /** "dark", "light" or "system". */
    val theme: String = "dark",
    /** "off", "track" or "album". */
    val replayGain: String = "off",
    val preferEmbedded: Boolean = true,
    /** Right-hand time: 0 duration, 1 track remaining, 2 album remaining in the queue. */
    val clock: Int = 0,
    val lyricsSize: Int = 19,
    /** 0 narrow, 1 comfortable, 2 wide. */
    val lyricsWidth: Int = 1,
    /** 0 compact, 1 medium, 2 large. */
    val coverSize: Int = 1,
    val meter: Boolean = false,
    val history: Boolean = false,
    val galleryPages: Map<String, String> = emptyMap(),
    val focusKeepsScreenOn: Boolean = true,
    /** Look for new files every time the app is started; off by default (refresh from the menu). */
    val refreshOnLaunch: Boolean = false,
    val filter: Filter = Filter(),
    val lastScan: Long = 0,
) {
    fun toJson() = JSONObject().apply {
        put("roots", JSONArray(roots)); put("favorites", JSONArray(favorites.toList()))
        put("theme", theme); put("replayGain", replayGain); put("preferEmbedded", preferEmbedded)
        put("clock", clock); put("lyricsSize", lyricsSize); put("lyricsWidth", lyricsWidth)
        put("coverSize", coverSize); put("meter", meter); put("history", history)
        put("galleryPages", JSONObject().apply { galleryPages.entries.take(MAX_GALLERY_PAGES).forEach { (k, v) -> put(k, v) } })
        put("focusKeepsScreenOn", focusKeepsScreenOn)
        put("refreshOnLaunch", refreshOnLaunch)
        put("filter", filter.toJson()); put("lastScan", lastScan)
    }

    companion object {
        const val MAX_GALLERY_PAGES = 256
        private fun strings(a: JSONArray?) = if (a == null) emptyList() else List(a.length()) { a.getString(it) }

        private fun stringMap(o: JSONObject?): Map<String, String> {
            if (o == null) return emptyMap()
            val out = LinkedHashMap<String, String>()
            val keys = o.keys()
            while (keys.hasNext() && out.size < MAX_GALLERY_PAGES) {
                val k = keys.next()
                val v = o.optString(k)
                if (v.isNotEmpty()) out[k] = v
            }
            return out
        }

        fun fromJson(o: JSONObject) = Settings(
            roots = strings(o.optJSONArray("roots")),
            favorites = strings(o.optJSONArray("favorites")).toSet(),
            theme = o.optString("theme", "dark"),
            replayGain = o.optString("replayGain", "off"),
            preferEmbedded = o.optBoolean("preferEmbedded", true),
            clock = o.optInt("clock").coerceIn(0, 2),
            lyricsSize = o.optInt("lyricsSize", 19).coerceIn(14, 30),
            lyricsWidth = o.optInt("lyricsWidth", 1).coerceIn(0, 2),
            coverSize = o.optInt("coverSize", 1).coerceIn(0, 2),
            meter = o.optBoolean("meter", false),
            history = o.optBoolean("history", false),
            galleryPages = stringMap(o.optJSONObject("galleryPages")),
            focusKeepsScreenOn = o.optBoolean("focusKeepsScreenOn", true),
            refreshOnLaunch = o.optBoolean("refreshOnLaunch", false),
            filter = Filter.fromJson(o.optJSONObject("filter")),
            lastScan = o.optLong("lastScan"),
        )
    }
}

object SettingsStore {
    private val lock = Any()
    @Volatile private var cachedPath: String? = null
    @Volatile private var cached: Settings? = null

    private fun file(c: Context) = File(c.filesDir, "state.json")

    fun load(c: Context): Settings {
        val f = file(c)
        val p = f.path
        if (cachedPath == p) cached?.let { return it }
        synchronized(lock) {
            if (cachedPath == p) cached?.let { return it }
            val text = Durable.read(f)
            val loaded = if (text == null) Settings() else try {
                Settings.fromJson(JSONObject(text))
            } catch (_: Exception) {
                Durable.quarantine(f)
                Settings()
            }
            cached = loaded
            cachedPath = p
            return loaded
        }
    }

    /** Durable replace synchronized process-wide so concurrent writers never collide on AtomicFile. */
    fun save(c: Context, s: Settings) {
        val f = file(c)
        synchronized(lock) {
            cached = s
            cachedPath = f.path
            Durable.write(f, s.toJson().toString())
        }
    }

    /** Atomic read-modify-write for background updates such as lock-screen favorite toggles. */
    fun update(c: Context, change: (Settings) -> Settings): Settings {
        val f = file(c)
        synchronized(lock) {
            val current = if (cachedPath == f.path && cached != null) cached!! else load(c)
            val next = change(current)
            cached = next
            cachedPath = f.path
            Durable.write(f, next.toJson().toString())
            return next
        }
    }
}
