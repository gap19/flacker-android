package io.github.gap19.flacker

import androidx.media3.common.C
import io.github.gap19.flacker.data.Filter
import io.github.gap19.flacker.data.HistoryStore
import io.github.gap19.flacker.data.PlaylistsStore
import io.github.gap19.flacker.data.Settings
import io.github.gap19.flacker.library.Album
import io.github.gap19.flacker.library.Covers
import io.github.gap19.flacker.library.EditionFormatter
import io.github.gap19.flacker.library.Entry
import io.github.gap19.flacker.library.LibraryIndex
import io.github.gap19.flacker.library.LibraryStore
import io.github.gap19.flacker.library.Track
import io.github.gap19.flacker.playback.AudioMeter
import io.github.gap19.flacker.playback.QueueStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
class ParityTest {
    private fun sampleTrack(
        uri: String = "content://root/Artist/Album/01.flac",
        path: String = "Artist/Album/01.flac",
        title: String = "First Light",
        artist: String = "Ana",
        album: String = "Horizon",
        date: String = "2020",
        originalDate: String = "1994-06",
    ) = Track(
        uri = uri,
        root = "content://root",
        path = path,
        title = title,
        artist = artist,
        albumArtist = artist,
        album = album,
        date = date,
        originalDate = originalDate,
        releaseId = "rel-1",
        genres = listOf("Jazz"),
        disc = 1,
        number = 1,
        discTotal = 1,
        duration = 120.0,
        sampleRate = 96000,
        bits = 24,
        channels = 2,
        size = 10L * 1024 * 1024,
        modified = 123456L,
        gainTrack = -5.2,
        gainAlbum = -4.1,
        peakTrack = 0.92,
        peakAlbum = 0.98,
        hasCover = true,
        hasLyrics = true,
    )

    @Test fun binaryLibraryStoreRoundTrip() {
        val t = sampleTrack()
        val dirKey = LibraryIndex.dirKey(t.root, "Artist/Album")
        val idx = LibraryIndex(
            tracks = listOf(t),
            dirs = mapOf(dirKey to listOf(Entry("01.flac", t.uri, false, t.size, t.modified, "doc:1"))),
            errors = listOf("bad.flac: truncated"),
            version = 2,
        )
        val back = LibraryStore.decode(LibraryStore.encode(idx))
        assertEquals(2, back.version)
        assertEquals(idx.tracks, back.tracks)
        assertEquals(idx.dirs, back.dirs)
        assertEquals(idx.errors, back.errors)
    }

    @Test fun binaryQueueStoreRoundTrip() {
        val t1 = sampleTrack(uri = "u1", path = "a/01.flac")
        val t2 = sampleTrack(uri = "u2", path = "a/02.flac", title = "Second")
        val q = QueueStore.SavedQueue(
            tracks = listOf(t1, t2),
            artwork = listOf("/cache/art1.jpg", null),
            index = 1,
            position = 42_500L,
            shuffle = true,
            repeat = 2,
            order = intArrayOf(1, 0),
        )
        val back = QueueStore.decodeQueue(QueueStore.encodeQueue(q))
        assertEquals(q.tracks, back.tracks)
        assertEquals(q.artwork, back.artwork)
        assertEquals(1, back.index)
        assertEquals(42_500L, back.position)
        assertTrue(back.shuffle)
        assertEquals(2, back.repeat)
        assertEquals(listOf(1, 0), back.order?.toList())
    }

    @Test fun blurArgbPreservesAlphaAndSmoothsImpulse() {
        val w = 16
        val h = 16
        val px = IntArray(w * h) { (0xFF shl 24) }
        px[(h / 2) * w + (w / 2)] = (0xFF shl 24) or (0xFF shl 16) or (0xFF shl 8) or 0xFF
        val out = Covers.blurArgb(px, w, h, passes = 3, radius = 3)
        assertEquals(px.size, out.size)
        val center = out[(h / 2) * w + (w / 2)]
        val neighbor = out[(h / 2) * w + (w / 2) + 1]
        assertEquals(0xFF, (center ushr 24) and 0xFF)
        assertEquals(0xFF, (neighbor ushr 24) and 0xFF)
        val centerRed = (center ushr 16) and 0xFF
        val neighborRed = (neighbor ushr 16) and 0xFF
        assertTrue("Impulse should be softened", centerRed < 200 && neighborRed > 0)
    }

    @Test fun galleryCategoryRanksArtworkSemantically() {
        assertEquals(0 to "Cover", Covers.galleryCategory("front.jpg"))
        assertEquals(0 to "Cover", Covers.galleryCategory("Cover.PNG"))
        assertEquals(1 to "Back cover", Covers.galleryCategory("back-01.jpg"))
        assertEquals(2 to "Booklet", Covers.galleryCategory("booklet10.jpg"))
        assertEquals(3 to "Disc", Covers.galleryCategory("CD1.jpg"))
        assertEquals(4 to "Image", Covers.galleryCategory("band-photo.webp"))
        assertEquals(5 to "Document", Covers.galleryCategory("liner.pdf"))
        assertEquals(5 to "Document", Covers.galleryCategory("album.txt"))
    }

    @Test fun computeSampleSizeBoundsMemoryForHugeBookletScans() {
        val sampleLarge = Covers.computeSampleSize(12_000, 12_000, 2048)
        assertEquals(4, sampleLarge)
        assertTrue((12_000 / sampleLarge).toLong() * (12_000 / sampleLarge) <= 32_000_000L)

        val sampleThumb = Covers.computeSampleSize(16_000, 12_000, 160)
        assertEquals(64, sampleThumb)
        assertEquals(1, Covers.computeSampleSize(800, 800, 2048))
    }

    @Test fun filterSummaryAndPrecomputedAlbumSorting() {
        val f = Filter(genre = "Jazz", year = "1994", originalYear = true, quality = 1, favorites = true)
        assertEquals("Jazz · Original 1994 · Hi-Res · Favorites", f.summary())
        assertEquals("", Filter().summary())

        val a = Album("k1", "Zebra", "Beatrice", "2020", listOf(sampleTrack(date = "2020", originalDate = "1994")))
        val b = Album("k2", "Alpha", "Carlos", "2018", listOf(sampleTrack(uri = "u2", date = "2018", originalDate = "2001")))
        assertEquals(listOf("k2", "k1"), Filter(sort = 1).albums(listOf(a, b), emptySet(), "").map { it.key })
        assertEquals(listOf("k2", "k1"), Filter(sort = 2).albums(listOf(a, b), emptySet(), "").map { it.key })
        assertEquals(listOf("k1", "k2"), Filter(sort = 3).albums(listOf(a, b), emptySet(), "").map { it.key })
        assertEquals(listOf("k1"), Filter().albums(listOf(a, b), emptySet(), "1994").map { it.key })
    }

    @Test fun settingsJsonPreservesNewPreferences() {
        val s = Settings(
            coverSize = 2,
            lyricsWidth = 0,
            meter = true,
            history = true,
            galleryPages = mapOf("alb1" to "embedded", "alb2" to "doc://p2"),
        )
        val back = Settings.fromJson(JSONObject(s.toJson().toString()))
        assertEquals(2, back.coverSize)
        assertEquals(0, back.lyricsWidth)
        assertTrue(back.meter)
        assertTrue(back.history)
        assertEquals(s.galleryPages, back.galleryPages)
    }

    @Test fun historyThresholdMatchesDesktopRuleAndCapsAt500() {
        assertFalse(HistoryStore.shouldRecordListen(29_999L, 200_000L))
        assertTrue(HistoryStore.shouldRecordListen(30_000L, 200_000L))
        assertFalse(HistoryStore.shouldRecordListen(4_999L, 10_000L))
        assertTrue(HistoryStore.shouldRecordListen(5_000L, 10_000L))

        val t = sampleTrack()
        var list = emptyList<io.github.gap19.flacker.data.HistoryEntry>()
        repeat(510) { i ->
            list = HistoryStore.recordEntry(list, t.copy(uri = "u$i"), i.toLong())
        }
        assertEquals(HistoryStore.MAX_ENTRIES, list.size)
        assertEquals("u509", list.first().uri)
    }

    @Test fun playlistsFormatSanitizeAndResolveM3u() {
        assertEquals("MyJazzMix_1", PlaylistsStore.sanitizeName("My/Jazz*Mix_1!"))
        val t1 = sampleTrack(uri = "content://r/01", path = "Ana/Horizon/01 - One.flac", title = "One")
        val t2 = sampleTrack(uri = "content://r/02", path = "Ana/Horizon/02 - Two.flac", title = "Two")
        val all = listOf(t1, t2)
        val byUri = all.associateBy { it.uri }

        val m3u = PlaylistsStore.formatM3u8(all)
        assertEquals(all, PlaylistsStore.resolveM3u(m3u, all, byUri))

        val relative = "#EXTM3U\nhttp://example.com/stream.flac\nAna/Horizon/02 - Two.flac\n01 - One.flac\n"
        assertEquals(listOf(t2, t1), PlaylistsStore.resolveM3u(relative, all, byUri))
    }

    @Test fun editionFormatterGroupsWithoutInventingFields() {
        val t = sampleTrack()
        val report = EditionFormatter.format(
            t,
            mapOf(
                "DATE" to listOf("2020"),
                "LABEL" to listOf("Blue Note"),
                "COMPOSER" to listOf("Ana Silva"),
                "REPLAYGAIN_TRACK_GAIN" to listOf("-5.2 dB"),
            ),
        )
        val edition = report.sections.first { it.title == "Edition" }
        assertTrue(edition.rows.contains("Label" to "Blue Note"))
        assertFalse(edition.rows.any { it.first == "Catalog number" })
        val credits = report.sections.first { it.title == "Credits" }
        assertEquals(listOf("Composer" to "Ana Silva"), credits.rows)
        val file = report.sections.first { it.title == "Audio & File" }
        assertTrue(file.rows.any { it.first == "Size" && it.second == "10.00 MiB" })
        assertTrue(report.clipboardText.contains("Blue Note"))
        assertFalse(report.truncated)
    }

    @Test fun audioMeterAnalyzes16Bit24Bit32BitAndFloatPcm() {
        // 16-bit LE stereo: L=16384 (0.5), R=-16384 (-0.5)
        val b16 = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
        b16.putShort(16384).putShort(-16384)
        val r16 = AudioMeter.analyzePcm(b16, 0, 4, C.ENCODING_PCM_16BIT, 2)
        assertNotNull(r16)
        assertEquals(0.5f, r16!![0], 1e-4f)
        assertEquals(0.5f, r16[1], 1e-4f)
        assertEquals(0.5f, r16[2], 1e-4f)

        // 24-bit LE stereo: L=0x400000 (0.5), R=0x800000 (-1.0)
        val b24 = ByteBuffer.wrap(byteArrayOf(0x00, 0x00, 0x40, 0x00, 0x00, 0x80.toByte()))
        val r24 = AudioMeter.analyzePcm(b24, 0, 6, C.ENCODING_PCM_24BIT, 2)!!
        assertEquals(0.5f, r24[0], 1e-4f)
        assertEquals(1.0f, r24[1], 1e-4f)

        // 32-bit LE mono: 0x40000000 (0.5)
        val b32 = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0x40000000)
        val r32 = AudioMeter.analyzePcm(b32, 0, 4, C.ENCODING_PCM_32BIT, 1)!!
        assertEquals(0.5f, r32[0], 1e-4f)
        assertEquals(0.5f, r32[1], 1e-4f)

        // Float LE mono: 0.25f
        val bf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(0.25f)
        val rf = AudioMeter.analyzePcm(bf, 0, 4, C.ENCODING_PCM_FLOAT, 1)!!
        assertEquals(0.25f, rf[0], 1e-5f)
        assertEquals(0.25f, rf[3], 1e-5f)
    }

    @Test fun audioMeterProcessorPreservesPcmAndIsolatesBufferOwnership() {
        val processor = AudioMeter.Processor()
        val fmt = androidx.media3.common.audio.AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)
        assertEquals(fmt, processor.configure(fmt))
        processor.flush(androidx.media3.common.audio.AudioProcessor.StreamMetadata.DEFAULT)
        assertTrue(processor.isActive)

        val srcBytes = byteArrayOf(0x00, 0x40, 0x00, 0xC0.toByte(), 0x12, 0x34, 0x56, 0x78)
        val backing = srcBytes.copyOf()
        val input = ByteBuffer.wrap(backing).order(ByteOrder.LITTLE_ENDIAN)
        AudioMeter.reset()
        AudioMeter.enabled.set(true)
        try {
            processor.queueInput(input)
            assertFalse("Input buffer should be fully consumed", input.hasRemaining())
            // Simulate MediaCodec reusing its released output buffer immediately after queueInput.
            backing.fill(0x7F)
            processor.queueEndOfStream()
            assertFalse("Processor must not report ended before output is retrieved", processor.isEnded)

            val out = processor.getOutput()
            assertEquals(srcBytes.size, out.remaining())
            val copied = ByteArray(out.remaining())
            out.get(copied)
            assertEquals(srcBytes.toList(), copied.toList())
            assertTrue("Processor should report ended once output is retrieved", processor.isEnded)

            val levels = AudioMeter.read()
            assertTrue("Peak L should be sampled when meter is enabled", levels[0] > 0.4f)
            assertTrue("Peak R should be sampled when meter is enabled", levels[1] > 0.4f)
        } finally {
            AudioMeter.enabled.set(false)
            processor.reset()
        }
    }
}
