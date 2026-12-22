package io.github.gap19.flacker.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import android.util.LruCache
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.scale
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

@Immutable
enum class GalleryKind { IMAGE, PDF, TEXT }

@Immutable
sealed interface GallerySource {
    data class Embedded(val track: Track) : GallerySource
    data class Document(val entry: Entry) : GallerySource
}

@Immutable
data class GalleryItem(
    val id: String,
    val source: GallerySource,
    val title: String,
    val detail: String,
    val kind: GalleryKind,
)

/**
 * Decoded cover entry with a cached Compose [ImageBitmap], a compact pre-blurred 128 px
 * backdrop for `ArtworkStage`, and a content hash to skip crossfades on identical covers.
 */
@Immutable
class ArtEntry(
    val bitmap: Bitmap,
    val image: ImageBitmap,
    val backdrop: ImageBitmap,
    val hash: String,
    val size: Int,
)

/**
 * Two-lane prioritized artwork cache with canonical source deduplication, content-hash
 * identity, off-thread 128 px backdrop pre-blurring and O(1) thumbnail seeding for hero views.
 */
class Covers(private val context: Context, private val index: () -> LibraryIndex) {
    companion object {
        const val THUMB = 320
        const val LARGE = 1080
        const val BLUR_EDGE = 128
        private val EXTERNAL_NAMES = listOf("cover", "folder", "front")
        private val EXTERNAL_EXT = listOf("jpg", "jpeg", "png", "webp")
        val EXTRA_DIRS = setOf("artwork", "booklet", "covers", "scans", "images")
        val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
        val DOC_EXT = setOf("pdf", "txt", "json")

        /**
         * Three-pass separable clamp-to-edge box blur over ARGB pixels (identical to
         * FLACker for Linux `blur_backdrop`). Runs off the main thread on <= 128 px bitmaps
         * so `ArtworkStage` draws a pre-blurred texture with zero GPU blur cost per frame.
         */
        internal fun blurArgb(
            pixels: IntArray,
            width: Int,
            height: Int,
            passes: Int = 3,
            radius: Int = 3,
        ): IntArray {
            if (width <= 0 || height <= 0 || pixels.size < width * height) return pixels.copyOf()
            val len = width * height
            var src = pixels.copyOf(len)
            var tmp = IntArray(len)
            val window = radius * 2 + 1
            repeat(passes.coerceAtLeast(1)) {
                // Horizontal pass: src -> tmp
                for (y in 0 until height) {
                    val row = y * width
                    for (x in 0 until width) {
                        var sumA = 0
                        var sumR = 0
                        var sumG = 0
                        var sumB = 0
                        for (k in -radius..radius) {
                            val sx = (x + k).coerceIn(0, width - 1)
                            val c = src[row + sx]
                            sumA += (c ushr 24) and 0xFF
                            sumR += (c ushr 16) and 0xFF
                            sumG += (c ushr 8) and 0xFF
                            sumB += c and 0xFF
                        }
                        tmp[row + x] = ((sumA / window) shl 24) or
                            ((sumR / window) shl 16) or
                            ((sumG / window) shl 8) or
                            (sumB / window)
                    }
                }
                // Vertical pass: tmp -> src
                for (y in 0 until height) {
                    for (x in 0 until width) {
                        var sumA = 0
                        var sumR = 0
                        var sumG = 0
                        var sumB = 0
                        for (k in -radius..radius) {
                            val sy = (y + k).coerceIn(0, height - 1)
                            val c = tmp[sy * width + x]
                            sumA += (c ushr 24) and 0xFF
                            sumR += (c ushr 16) and 0xFF
                            sumG += (c ushr 8) and 0xFF
                            sumB += c and 0xFF
                        }
                        src[y * width + x] = ((sumA / window) shl 24) or
                            ((sumR / window) shl 16) or
                            ((sumG / window) shl 8) or
                            (sumB / window)
                    }
                }
            }
            return src
        }

        /** Semantic category and sort rank matching FLACker for Linux `gallery.rs`. */
        internal fun galleryCategory(fileName: String): Pair<Int, String> {
            val lower = fileName.lowercase(Locale.ROOT)
            val ext = lower.substringAfterLast('.', "")
            val stem = lower.substringBeforeLast('.')
            return when {
                ext in DOC_EXT -> 5 to "Document"
                stem.startsWith("front") || stem.startsWith("cover") || stem.startsWith("folder") -> 0 to "Cover"
                stem.startsWith("back") -> 1 to "Back cover"
                stem.startsWith("booklet") -> 2 to "Booklet"
                stem.startsWith("medium") || stem.startsWith("disc") || stem.startsWith("cd") -> 3 to "Disc"
                else -> 4 to "Image"
            }
        }

        /** Power-of-two `inSampleSize` keeping post-sample dimensions bounded even for huge high-DPI scans. */
        internal fun computeSampleSize(width: Int, height: Int, maxEdge: Int): Int {
            if (width <= 0 || height <= 0 || maxEdge <= 0) return 1
            var sample = 1
            val longest = maxOf(width, height)
            while (longest / (sample * 2) >= maxEdge) sample *= 2
            while ((width / sample).toLong() * (height / sample).toLong() > 32_000_000L) sample *= 2
            return sample
        }
    }

    /** Compose state, so covers on screen reload when the preference changes. */
    var preferEmbedded by androidx.compose.runtime.mutableStateOf(true)

    /** Set while a cover/screen transition runs so background warming never stalls frames. */
    @Volatile var transitionActive: Boolean = false

    private val maxBudget = (Runtime.getRuntime().maxMemory() / 6)
        .coerceIn(24L * 1024 * 1024, 128L * 1024 * 1024)
        .toInt()
    private val warmBudget = (maxBudget * 0.65f).toInt()

    private val memory = object : LruCache<String, ArtEntry>(maxBudget) {
        override fun sizeOf(key: String, value: ArtEntry): Int = value.bitmap.allocationByteCount + 65_536
        override fun entryRemoved(evicted: Boolean, key: String, oldValue: ArtEntry, newValue: ArtEntry?) {
            if (newValue == null) releaseTracking(key, oldValue)
        }
    }
    /** Separate cache for background-warmed entries so they never evict visible hero covers. */
    private val warmMemory = object : LruCache<String, ArtEntry>(warmBudget) {
        override fun sizeOf(key: String, value: ArtEntry): Int = value.bitmap.allocationByteCount + 65_536
        override fun entryRemoved(evicted: Boolean, key: String, oldValue: ArtEntry, newValue: ArtEntry?) {
            if (newValue == null) releaseTracking(key, oldValue)
        }
    }
    /** Bounded thumbnail cache for booklet strips so scrolling thumbnails never re-decodes. */
    private val galleryThumbs = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    /** Canonical sourceId -> thumbnail entry for O(1) hero seeding on frame 0 (never holds LARGE bitmaps). */
    private val bySource = ConcurrentHashMap<String, ArtEntry>()
    /** Content hash -> entry, deduplicating identical embedded covers across tracks in an album. */
    private val byHash = ConcurrentHashMap<String, ArtEntry>()

    private fun releaseTracking(key: String, oldValue: ArtEntry) {
        if (memory.get(key) === oldValue || warmMemory.get(key) === oldValue) return
        bySource.remove(key.substringBeforeLast(':'), oldValue)
        byHash.remove(oldValue.hash, oldValue)
    }

    fun clearMemory() {
        memory.evictAll()
        warmMemory.evictAll()
        galleryThumbs.evictAll()
        bySource.clear()
        byHash.clear()
    }

    private val dir = File(context.cacheDir, "covers").apply { mkdirs() }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val visibleIo = Dispatchers.IO.limitedParallelism(2)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val warmIo = Dispatchers.IO.limitedParallelism(1)

    private fun externalEntry(t: Track): Entry? {
        val idx = index()
        val dirs = buildList {
            add(idx.children(t.root, t.directory))
            if (t.albumDir != t.directory) add(idx.children(t.root, t.albumDir))
        }
        for (entries in dirs) {
            var best: Pair<Int, Entry>? = null
            for (e in entries) {
                if (e.isDir) continue
                val dot = e.name.lastIndexOf('.')
                if (dot <= 0) continue
                val stem = e.name.substring(0, dot).lowercase(Locale.ROOT)
                val ext = e.name.substring(dot + 1).lowercase(Locale.ROOT)
                val nameRank = EXTERNAL_NAMES.indexOf(stem)
                val extRank = EXTERNAL_EXT.indexOf(ext)
                if (nameRank >= 0 && extRank >= 0) {
                    val rank = nameRank * 10 + extRank
                    if (best == null || rank < best.first) best = rank to e
                }
            }
            if (best != null) return best.second
        }
        return null
    }

    /** Canonical cover identity: shared across the whole album folder when external art wins. */
    fun sourceId(t: Track, embeddedFirst: Boolean = preferEmbedded): String? {
        val ext = externalEntry(t)
        return if (embeddedFirst) {
            when {
                t.hasCover -> "emb:${t.uri}:${t.modified}"
                ext != null -> "ext:${ext.uri}:${ext.modified}"
                else -> null
            }
        } else {
            when {
                ext != null -> "ext:${ext.uri}:${ext.modified}"
                t.hasCover -> "emb:${t.uri}:${t.modified}"
                else -> null
            }
        }
    }

    private fun key(source: String, size: Int) = "$source:$size"

    fun cachedEntry(t: Track, size: Int = THUMB): ArtEntry? {
        val src = sourceId(t) ?: return null
        val k = key(src, size)
        return memory.get(k) ?: warmMemory.get(k)
    }

    /**
     * Frame-0 lookup: returns the exact requested size when ready, or falls back to an
     * already-cached smaller thumbnail of the same cover so hero views never flash empty.
     */
    fun seed(t: Track, size: Int = THUMB): ArtEntry? {
        val src = sourceId(t) ?: return null
        val k = key(src, size)
        memory.get(k)?.let { return it }
        warmMemory.get(k)?.let { return it }
        if (size > THUMB) {
            val thumbKey = key(src, THUMB)
            memory.get(thumbKey)?.let { return it }
            warmMemory.get(thumbKey)?.let { return it }
            bySource[src]?.let { return it }
        }
        return null
    }

    fun cached(t: Track, size: Int = THUMB): Bitmap? = cachedEntry(t, size)?.bitmap

    suspend fun loadEntry(t: Track, size: Int = THUMB, warm: Boolean = false): ArtEntry? {
        val embeddedFirst = preferEmbedded
        val src = sourceId(t, embeddedFirst) ?: return null
        val k = key(src, size)
        memory.get(k)?.let { return it }
        warmMemory.get(k)?.let {
            if (!warm) memory.put(k, it)
            return it
        }
        val dispatcher = if (warm) warmIo else visibleIo
        return withContext(dispatcher) {
            memory.get(k)?.let { return@withContext it }
            warmMemory.get(k)?.let {
                if (!warm) memory.put(k, it)
                return@withContext it
            }
            decodeEntry(t, src, size, embeddedFirst)?.also { entry ->
                if (warm) warmMemory.put(k, entry) else memory.put(k, entry)
                if (entry.size <= THUMB) {
                    bySource[src] = entry
                }
            }
        }
    }

    suspend fun load(t: Track, size: Int = THUMB): Bitmap? = loadEntry(t, size)?.bitmap

    /** File of the shared thumbnail, for the media notification and lock screen. */
    fun file(t: Track, size: Int = THUMB): File {
        val src = sourceId(t) ?: "none:${t.uri}"
        return File(dir, digest(key(src, size)) + ".jpg")
    }

    /** Background warming: yields to active transitions and stops at the warm budget ceiling. */
    suspend fun warm(albums: List<Album>) {
        val seen = HashSet<String>(albums.size * 2)
        for (a in albums) {
            if (warmMemory.size() >= warmBudget) break
            while (transitionActive) delay(40)
            val cover = a.coverOrNull ?: continue
            val src = sourceId(cover) ?: continue
            if (!seen.add(src)) continue
            loadEntry(cover, THUMB, warm = true)
        }
    }

    private fun decodeEntry(t: Track, src: String, size: Int, embeddedFirst: Boolean): ArtEntry? {
        val k = key(src, size)
        val target = File(dir, digest(k) + ".jpg")
        val diskBytes = if (target.isFile) runCatching { target.readBytes() }.getOrNull() else null
        val bitmap: Bitmap
        val hash: String
        if (diskBytes != null) {
            val decoded = BitmapFactory.decodeByteArray(diskBytes, 0, diskBytes.size)
            if (decoded != null) {
                bitmap = decoded
                hash = digest("$size:${digest(diskBytes)}")
            } else {
                val fresh = decodeFresh(t, size, embeddedFirst, target) ?: return null
                bitmap = fresh.first
                hash = fresh.second
            }
        } else {
            val fresh = decodeFresh(t, size, embeddedFirst, target) ?: return null
            bitmap = fresh.first
            hash = fresh.second
        }
        byHash[hash]?.let { if (it.size == size && !it.bitmap.isRecycled) return it }
        val backdropBmp = blurBackdrop(bitmap)
        val entry = ArtEntry(
            bitmap = bitmap,
            image = bitmap.asImageBitmap(),
            backdrop = backdropBmp.asImageBitmap(),
            hash = hash,
            size = size,
        )
        if (byHash.size > 512) byHash.clear()
        byHash[hash] = entry
        return entry
    }

    private fun decodeFresh(t: Track, size: Int, embeddedFirst: Boolean, target: File): Pair<Bitmap, String>? {
        val bytes = (if (embeddedFirst) embedded(t) ?: external(t) else external(t) ?: embedded(t)) ?: return null
        val hash = digest("$size:${digest(bytes)}")
        val bitmap = scaled(bytes, size) ?: return null
        runCatching {
            val tmp = File(dir, target.name + ".tmp")
            tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            tmp.renameTo(target)
        }
        return bitmap to hash
    }

    private fun blurBackdrop(src: Bitmap): Bitmap {
        val w = src.width.coerceAtLeast(1)
        val h = src.height.coerceAtLeast(1)
        val scale = (BLUR_EDGE.toFloat() / maxOf(w, h)).coerceAtMost(1f)
        val bw = (w * scale).toInt().coerceAtLeast(1)
        val bh = (h * scale).toInt().coerceAtLeast(1)
        val small = if (bw == w && bh == h) src else src.scale(bw, bh)
        val pixels = IntArray(bw * bh)
        small.getPixels(pixels, 0, bw, 0, 0, bw, bh)
        if (small !== src) small.recycle()
        val blurred = blurArgb(pixels, bw, bh, passes = 3, radius = 3)
        return Bitmap.createBitmap(blurred, bw, bh, Bitmap.Config.ARGB_8888)
    }

    private fun embedded(t: Track): ByteArray? {
        if (!t.hasCover) return null
        return runCatching {
            context.contentResolver.openInputStream(t.uri.toUri())!!.buffered(64 * 1024).use {
                FlacReader.read(it, t.size, cover = true).picture
            }
        }.getOrNull()
    }

    /** cover.jpg, folder.jpg, front.jpg or similar next to the album. */
    fun hasExternal(t: Track) = externalEntry(t) != null

    private fun external(t: Track): ByteArray? = externalEntry(t)?.let { read(it.uri, 20 * 1024 * 1024) }

    fun read(uri: String, limit: Int): ByteArray? = runCatching {
        context.contentResolver.openInputStream(uri.toUri())!!.use { s ->
            val b = s.readNBytesCompat(limit + 1)
            b.takeIf { it.size <= limit }
        }
    }.getOrNull()

    /** Decode an image no larger than [size] on its longest side. */
    fun scaled(bytes: ByteArray, size: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            val sample = computeSampleSize(bounds.outWidth, bounds.outHeight, size)
            val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            if (raw != null) {
                val longest = maxOf(raw.width, raw.height)
                if (longest <= size) return raw
                val scale = size.toFloat() / longest
                return raw.scale((raw.width * scale).toInt().coerceAtLeast(1), (raw.height * scale).toInt().coerceAtLeast(1))
                    .also { if (it != raw) raw.recycle() }
            }
        }
        if (Build.VERSION.SDK_INT >= 28) {
            return runCatching {
                val src = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
                ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width
                    val h = info.size.height
                    val longest = maxOf(w, h)
                    if (longest > size) {
                        val s = size.toFloat() / longest
                        decoder.setTargetSize((w * s).toInt().coerceAtLeast(1), (h * s).toInt().coerceAtLeast(1))
                    }
                }
            }.getOrNull()
        }
        return null
    }

    /**
     * Stream-decode a SAF document image directly at [size] without allocating a full-file ByteArray.
     * Uses ImageDecoder on API 28+ (EXIF orientation, CMYK JPEG, 16-bit PNG, single-pass downscaling),
     * falling back to FileDescriptor BitmapFactory and finally byte-array decode.
     */
    private fun decodeDocumentScaled(uri: String, size: Int): Bitmap? {
        val parsed = uri.toUri()
        if (Build.VERSION.SDK_INT >= 28) {
            val decoded = runCatching {
                val src = ImageDecoder.createSource(context.contentResolver, parsed)
                ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width
                    val h = info.size.height
                    val longest = maxOf(w, h)
                    if (longest > size) {
                        val s = size.toFloat() / longest
                        decoder.setTargetSize((w * s).toInt().coerceAtLeast(1), (h * s).toInt().coerceAtLeast(1))
                    }
                }
            }.getOrNull()
            if (decoded != null) return decoded
        }
        val fdDecoded = runCatching {
            context.contentResolver.openFileDescriptor(parsed, "r")?.use { pfd ->
                val fd = pfd.fileDescriptor
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFileDescriptor(fd, null, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@use null
                val sample = computeSampleSize(bounds.outWidth, bounds.outHeight, size)
                val raw = BitmapFactory.decodeFileDescriptor(
                    fd,
                    null,
                    BitmapFactory.Options().apply { inSampleSize = sample },
                ) ?: return@use null
                val longest = maxOf(raw.width, raw.height)
                if (longest <= size) raw else {
                    val s = size.toFloat() / longest
                    raw.scale((raw.width * s).toInt().coerceAtLeast(1), (raw.height * s).toInt().coerceAtLeast(1))
                        .also { if (it != raw) raw.recycle() }
                }
            }
        }.getOrNull()
        if (fdDecoded != null) return fdDecoded
        return read(uri, 64 * 1024 * 1024)?.let { scaled(it, size) }
    }

    /** Bounded concurrent decode (<= 2 workers) for booklet pages and cached thumbnails. */
    suspend fun loadGalleryBitmap(source: GallerySource, maxEdge: Int): Bitmap? {
        val cacheKey = if (maxEdge <= 200) {
            val id = when (source) {
                is GallerySource.Embedded -> "emb:${source.track.uri}:${source.track.modified}"
                is GallerySource.Document -> "doc:${source.entry.uri}:${source.entry.modified}"
            }
            "$maxEdge:$id"
        } else null
        if (cacheKey != null) galleryThumbs.get(cacheKey)?.let { if (!it.isRecycled) return it }
        return withContext(visibleIo) {
            if (cacheKey != null) galleryThumbs.get(cacheKey)?.let { if (!it.isRecycled) return@withContext it }
            val decoded = when (source) {
                is GallerySource.Embedded -> loadEmbeddedOriginal(source.track, maxEdge)
                is GallerySource.Document -> decodeDocumentScaled(source.entry.uri, maxEdge)
            }
            if (decoded != null && cacheKey != null) galleryThumbs.put(cacheKey, decoded)
            decoded
        }
    }

    /** Decode original embedded cover at gallery resolution (up to 2048 px). */
    fun loadEmbeddedOriginal(t: Track, maxEdge: Int = 2048): Bitmap? {
        if (!t.hasCover) return null
        val bytes = embedded(t) ?: return null
        return scaled(bytes, maxEdge)
    }

    /** Booklet, back covers, scans and documents of an album, in natural name order. */
    fun extras(album: Album): List<Entry> {
        val t = album.coverOrNull ?: return emptyList()
        val idx = index()
        val out = ArrayList<Entry>()
        fun walk(dir: String, depth: Int) {
            for (e in idx.children(t.root, dir)) {
                if (e.name.startsWith(".")) continue
                val lower = e.name.lowercase(Locale.ROOT)
                if (e.isDir) {
                    if (depth < 5 && (depth > 0 || lower in EXTRA_DIRS)) {
                        walk(if (dir.isEmpty()) e.name else "$dir/${e.name}", depth + 1)
                    }
                } else {
                    val ext = lower.substringAfterLast('.', "")
                    if (ext in IMAGE_EXT || ext == "pdf" || (depth == 0 && (lower == "album.txt" || lower == "album.json"))) {
                        out += e
                    }
                }
            }
        }
        walk(t.albumDir, 0)
        return out.sortedWith { a, b -> naturalCompare(a.name, b.name) }
    }

    /** Categorized gallery items including embedded cover, booklet images, PDFs and album notes. */
    fun galleryItems(album: Album): List<GalleryItem> {
        val out = ArrayList<GalleryItem>()
        val cover = album.coverOrNull
        if (cover != null && cover.hasCover) {
            out += GalleryItem(
                id = "embedded",
                source = GallerySource.Embedded(cover),
                title = "Embedded cover",
                detail = "Original image from the FLAC",
                kind = GalleryKind.IMAGE,
            )
        }
        val files = extras(album).sortedWith { a, b ->
            val ca = galleryCategory(a.name).first
            val cb = galleryCategory(b.name).first
            if (ca != cb) ca.compareTo(cb) else naturalCompare(a.name, b.name)
        }
        val counts = IntArray(6)
        for (e in files) {
            val (rank, label) = galleryCategory(e.name)
            counts[rank]++
            val ext = e.name.lowercase(Locale.ROOT).substringAfterLast('.', "")
            val kind = when (ext) {
                "pdf" -> GalleryKind.PDF
                "txt", "json" -> GalleryKind.TEXT
                else -> GalleryKind.IMAGE
            }
            val title = if (rank == 5) e.name else "$label ${counts[rank]}"
            out += GalleryItem(
                id = e.uri,
                source = GallerySource.Document(e),
                title = title,
                detail = e.name,
                kind = kind,
            )
        }
        return out
    }

    private fun digest(s: String): String = digest(s.toByteArray(Charsets.UTF_8))

    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }.take(40)

    /** Keep the disk cache under 256 MiB, oldest first. */
    fun prune() {
        val files = dir.listFiles()?.filter { it.isFile }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= 256L * 1024 * 1024) break
            total -= f.length(); f.delete()
        }
    }
}

internal fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(64 * 1024)
    while (out.size() < limit) {
        val r = read(buf, 0, minOf(buf.size, limit - out.size()))
        if (r < 0) break
        out.write(buf, 0, r)
    }
    return out.toByteArray()
}

/** "page 2" sorts before "page 10". */
fun naturalCompare(a: String, b: String): Int {
    val re = Regex("\\d+|\\D+")
    val x = re.findAll(a.lowercase(Locale.ROOT)).map { it.value }.toList()
    val y = re.findAll(b.lowercase(Locale.ROOT)).map { it.value }.toList()
    for (i in 0 until minOf(x.size, y.size)) {
        val p = x[i]; val q = y[i]
        val c = if (p[0].isDigit() && q[0].isDigit()) {
            p.trimStart('0').length.compareTo(q.trimStart('0').length).takeIf { it != 0 }
                ?: p.trimStart('0').compareTo(q.trimStart('0'))
        } else p.compareTo(q)
        if (c != 0) return c
    }
    return x.size.compareTo(y.size)
}
