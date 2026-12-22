package io.github.gap19.flacker.library

import androidx.compose.runtime.Immutable

@Immutable
data class EditionSection(
    val title: String,
    val rows: List<Pair<String, String>>,
)

@Immutable
data class EditionReport(
    val album: String,
    val albumArtist: String,
    val qualityLine: String,
    val sections: List<EditionSection>,
    val allTags: List<Pair<String, String>>,
    val truncated: Boolean,
    val clipboardText: String,
)

/**
 * Structures a track's local metadata into editorial sections without inventing missing fields.
 * Mirrors the Edition details window in FLACker for Linux.
 */
object EditionFormatter {
    const val MAX_TAG_VALUE_CHARS = 4096
    const val MAX_ALL_TAGS_BYTES = 128 * 1024

    fun format(track: Track, rawTags: Map<String, List<String>>): EditionReport {
        val normalized = rawTags.entries.associate { (k, v) -> k.uppercase() to v }
        fun get(vararg keys: String): String? =
            keys.firstNotNullOfOrNull { k ->
                normalized[k]?.joinToString("; ")?.trim()?.takeIf { it.isNotEmpty() }
            }

        val sections = ArrayList<EditionSection>()
        val qualityLine = "${track.quality}  ·  ${count(track.channels, "channel", "channels")}"

        val editionRows = buildList {
            get("ORIGINALDATE", "ORIGINALYEAR")?.let { add("Original date" to it) }
            get("DATE")?.let { add("Edition date" to it) }
            get("LABEL", "ORGANIZATION", "PUBLISHER")?.let { add("Label" to it) }
            get("CATALOGNUMBER")?.let { add("Catalog number" to it) }
            get("GENRE")?.let { add("Genre" to it) }
            get("RELEASE_ID", "MUSICBRAINZ_ALBUMID")?.let { add("Edition ID" to it) }
        }
        if (editionRows.isNotEmpty()) sections += EditionSection("Edition", editionRows)

        val creditRows = buildList {
            get("COMPOSER")?.let { add("Composer" to it) }
            get("CONDUCTOR")?.let { add("Conductor" to it) }
            get("PERFORMER", "ARTIST")?.let { add("Performers" to it) }
            get("LYRICIST")?.let { add("Lyricist" to it) }
            get("PRODUCER")?.let { add("Producer" to it) }
            get("ENGINEER")?.let { add("Engineer" to it) }
            get("MIXER")?.let { add("Mixer" to it) }
            get("MASTERING")?.let { add("Mastering" to it) }
        }
        if (creditRows.isNotEmpty()) sections += EditionSection("Credits", creditRows)

        val fileRows = buildList {
            add("File" to track.fileName)
            add("Folder" to track.directory.ifEmpty { "/" })
            add("Audio" to qualityLine)
            add("Size" to track.sizeMiB)
            get("REPLAYGAIN_TRACK_GAIN")?.let { add("Track gain" to it) }
            get("REPLAYGAIN_ALBUM_GAIN")?.let { add("Album gain" to it) }
        }
        sections += EditionSection("Audio & File", fileRows)

        val allTags = ArrayList<Pair<String, String>>()
        var totalBytes = 0
        var truncated = false
        for ((k, values) in rawTags.toSortedMap()) {
            val joined = values.joinToString("; ").take(MAX_TAG_VALUE_CHARS)
            val cost = k.length + joined.length + 4
            if (totalBytes + cost > MAX_ALL_TAGS_BYTES) {
                truncated = true
                break
            }
            totalBytes += cost
            allTags += k to joined
        }

        val clipboard = buildString {
            append(track.album).append('\n')
            if (track.albumArtist.isNotBlank()) append(track.albumArtist).append('\n')
            append(qualityLine).append("\n\n")
            for (section in sections) {
                append(section.title).append('\n')
                for ((k, v) in section.rows) append(k).append(": ").append(v).append('\n')
                append('\n')
            }
            if (allTags.isNotEmpty()) {
                append("All File Tags\n")
                for ((k, v) in allTags) append(k).append(": ").append(v).append('\n')
                if (truncated) append("Display limited to 128 KiB.\n")
            }
        }.trimEnd()

        return EditionReport(
            album = track.album,
            albumArtist = track.albumArtist,
            qualityLine = qualityLine,
            sections = sections,
            allTags = allTags,
            truncated = truncated,
            clipboardText = clipboard,
        )
    }
}
