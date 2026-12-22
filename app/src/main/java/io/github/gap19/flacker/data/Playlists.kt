package io.github.gap19.flacker.data

import android.content.Context
import androidx.compose.runtime.Immutable
import io.github.gap19.flacker.library.Track
import io.github.gap19.flacker.library.percentDecode
import java.io.File
import java.util.Locale

@Immutable
data class SavedPlaylist(
    val name: String,
    val fileName: String,
    val trackCount: Int,
    val modified: Long,
)

/**
 * Local M3U8 playlists kept inside FLACker's private data folder. Music directories are
 * never touched or written to.
 */
object PlaylistsStore {
    private const val MAX_BYTES = 8L * 1024 * 1024
    private const val REL_PREFIX = "#FLACKER-REL:"

    private fun dir(context: Context) = File(context.filesDir, "playlists").apply { mkdirs() }

    fun sanitizeName(raw: String): String =
        raw.filter { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_' }
            .trim()
            .take(100)

    fun formatM3u8(tracks: List<Track>): String = buildString {
        append("#EXTM3U\n")
        for (t in tracks) {
            append(REL_PREFIX).append(t.path.replace('\r', ' ').replace('\n', ' ')).append('\n')
            val artist = t.artist.replace('\r', ' ').replace('\n', ' ')
            val title = t.title.replace('\r', ' ').replace('\n', ' ')
            append("#EXTINF:").append(t.duration.coerceAtLeast(0.0).toLong()).append(',')
                .append(artist).append(" - ").append(title).append('\n')
            append(t.uri).append('\n')
        }
    }

    /** Parse an M3U/M3U8 file into matching library tracks. Remote URLs are ignored. */
    fun resolveM3u(text: String, allTracks: List<Track>, byUri: Map<String, Track>): List<Track> {
        val byPath = HashMap<String, Track>(allTracks.size * 2)
        val byName = HashMap<String, Track>(allTracks.size * 2)
        for (t in allTracks) {
            val normalized = t.path.replace('\\', '/')
            byPath.putIfAbsent(normalized, t)
            byName.putIfAbsent(t.fileName.lowercase(Locale.ROOT), t)
        }
        val out = ArrayList<Track>()
        var pendingRel: String? = null
        for (raw in text.removePrefix("\uFEFF").lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith(REL_PREFIX)) {
                pendingRel = line.removePrefix(REL_PREFIX).trim().replace('\\', '/')
                continue
            }
            if (line.startsWith("#")) continue
            val relHint = pendingRel
            pendingRel = null
            if (line.contains("://") && !line.startsWith("content:") && !line.startsWith("file:")) continue
            val exact = byUri[line]
            if (exact != null) {
                out += exact
                continue
            }
            val relMatch = relHint?.let { hint ->
                byPath[hint] ?: allTracks.firstOrNull {
                    val p = it.path.replace('\\', '/')
                    p == hint || p.endsWith("/$hint")
                }
            }
            if (relMatch != null) {
                out += relMatch
                continue
            }
            var candidate = when {
                line.startsWith("file:") -> percentDecode(line.removePrefix("file://").removePrefix("file:"))
                line.startsWith("content:") -> continue
                else -> line
            }.replace('\\', '/')
            if (!candidate.lowercase(Locale.ROOT).endsWith(".flac")) continue
            candidate = candidate.trimStart('/')
            val matched = byPath[candidate]
                ?: run {
                    val tail = candidate.split('/').takeLast(2).joinToString("/")
                    allTracks.firstOrNull {
                        val p = it.path.replace('\\', '/')
                        p == tail || p.endsWith("/$tail")
                    }
                }
                ?: byName[candidate.substringAfterLast('/').lowercase(Locale.ROOT)]
            if (matched != null) out += matched
        }
        return out
    }

    fun countEntries(text: String): Int =
        text.removePrefix("\uFEFF").lineSequence()
            .map { it.trim() }
            .count { it.isNotEmpty() && !it.startsWith("#") && (!it.contains("://") || it.startsWith("content:") || it.startsWith("file:")) }

    fun list(context: Context): List<SavedPlaylist> {
        val folder = dir(context)
        val files = folder.listFiles()?.filter { f ->
            f.isFile && (f.extension.equals("m3u8", true) || f.extension.equals("m3u", true))
        } ?: return emptyList()
        return files.map { f ->
            val count = runCatching {
                if (f.length() <= MAX_BYTES) countEntries(f.readText(Charsets.UTF_8)) else 0
            }.getOrDefault(0)
            SavedPlaylist(
                name = f.nameWithoutExtension,
                fileName = f.name,
                trackCount = count,
                modified = f.lastModified(),
            )
        }.sortedBy { it.name.lowercase(Locale.ROOT) }
    }

    fun save(context: Context, rawName: String, tracks: List<Track>): SavedPlaylist {
        val clean = sanitizeName(rawName).ifEmpty { throw IllegalArgumentException("Choose a name for the playlist.") }
        val folder = dir(context)
        var target = File(folder, "$clean.m3u8")
        var n = 2
        while (target.exists()) {
            target = File(folder, "$clean ($n).m3u8")
            n++
        }
        val body = formatM3u8(tracks)
        Durable.write(target, body)
        return SavedPlaylist(target.nameWithoutExtension, target.name, tracks.size, target.lastModified())
    }

    fun load(context: Context, fileName: String, allTracks: List<Track>, byUri: Map<String, Track>): List<Track> {
        val f = safeFile(context, fileName) ?: return emptyList()
        if (!f.isFile || f.length() > MAX_BYTES) return emptyList()
        val text = Durable.read(f) ?: return emptyList()
        return resolveM3u(text, allTracks, byUri)
    }

    fun readRaw(context: Context, fileName: String): ByteArray? {
        val f = safeFile(context, fileName) ?: return null
        if (!f.isFile || f.length() > MAX_BYTES) return null
        return Durable.readBytes(f)
    }

    fun restoreRaw(context: Context, fileName: String, bytes: ByteArray): Boolean {
        val f = safeFile(context, fileName) ?: return false
        return runCatching { Durable.writeBytes(f, bytes) }.isSuccess
    }

    fun delete(context: Context, fileName: String): Boolean {
        val f = safeFile(context, fileName) ?: return false
        return f.isFile && f.delete()
    }

    private fun safeFile(context: Context, fileName: String): File? {
        if (fileName.isEmpty() || '/' in fileName || '\\' in fileName || fileName == "." || fileName == "..") return null
        val folder = dir(context)
        val candidate = File(folder, fileName)
        return candidate.takeIf { it.parentFile?.canonicalPath == folder.canonicalPath }
    }
}
