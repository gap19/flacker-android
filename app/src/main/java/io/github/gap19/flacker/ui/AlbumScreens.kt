package io.github.gap19.flacker.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import io.github.gap19.flacker.AppModel
import io.github.gap19.flacker.PlayerState
import io.github.gap19.flacker.Screen
import io.github.gap19.flacker.data.Settings
import io.github.gap19.flacker.library.Album
import io.github.gap19.flacker.library.Covers
import io.github.gap19.flacker.library.EditionReport
import io.github.gap19.flacker.library.GalleryItem
import io.github.gap19.flacker.library.GalleryKind
import io.github.gap19.flacker.library.GallerySource
import io.github.gap19.flacker.library.LyricsText
import io.github.gap19.flacker.library.Track
import io.github.gap19.flacker.library.count
import io.github.gap19.flacker.library.time
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AlbumScreen(
    model: AppModel,
    album: Album,
    settings: Settings,
    player: PlayerState,
    bottom: PaddingValues,
    modifier: Modifier = Modifier,
    coverModifier: Modifier = Modifier,
) {
    var edition by remember { mutableStateOf<Track?>(null) }
    val idx by model.index.collectAsState()
    val galleryItems = remember(album.key, idx) { model.covers.galleryItems(album) }
    var revealed by remember(album.key) { mutableStateOf(false) }
    LaunchedEffect(album.key) { revealed = true }
    val repertoireAlpha by animateFloatAsState(
        targetValue = if (revealed) 1f else 0.22f,
        animationSpec = tween(durationMillis = 180),
        label = "repertoireReveal",
    )

    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= 640.dp
        val outerMaxHeight = maxHeight
        val stageShape = RoundedCornerShape(22.dp)
        val openGallery = {
            if (galleryItems.isNotEmpty()) model.open(Screen.Gallery(album.key))
        }

        ArtworkStage(
            model = model,
            track = album.coverOrNull,
            shape = stageShape,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .padding(bottom = bottom.calculateBottomPadding()),
        ) {
            if (wide) {
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                ) {
                    Column(
                        Modifier
                            .widthIn(min = 240.dp, max = 360.dp)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Sleeve(
                            model = model,
                            track = album.coverOrNull,
                            modifier = Modifier
                                .widthIn(max = minOf(300.dp, outerMaxHeight * 0.56f))
                                .fillMaxWidth(0.92f)
                                .then(coverModifier)
                                .let { m -> if (galleryItems.isNotEmpty()) m.clickable(onClick = openGallery) else m },
                            size = Covers.LARGE,
                            corner = 3.dp,
                            elevation = 14.dp,
                        )
                        Text(
                            album.artist,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color(0xFFC5D4D7),
                            modifier = Modifier.padding(top = 18.dp),
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            album.title,
                            style = MaterialTheme.typography.displaySmall,
                            color = Color(0xFFF5F8F8),
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            listOf(album.year, count(album.tracks.size, "track", "tracks"), time(album.duration))
                                .filter { it.isNotEmpty() }
                                .joinToString("  /  "),
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = Color(0xFFB9C9CF),
                        )
                        AlbumActions(
                            model = model,
                            album = album,
                            hasGallery = galleryItems.isNotEmpty(),
                            onGallery = openGallery,
                            onEdition = { edition = album.coverOrNull },
                        )
                    }
                    DarkGlassPanel(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .graphicsLayer { alpha = repertoireAlpha },
                    ) {
                        LazyColumn(
                            state = rememberLazyListState(),
                            contentPadding = PaddingValues(vertical = 14.dp),
                        ) {
                            item(key = "sec-title") {
                                Text(
                                    "On this record",
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = Color(0xFFF5F8F8),
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
                                )
                            }
                            albumTracks(model, album, settings, player)
                        }
                    }
                }
            } else {
                val coverMax = minOf(280.dp, outerMaxHeight * 0.42f)
                LazyColumn(
                    state = rememberLazyListState(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 18.dp),
                ) {
                    item(key = "hero") {
                        Column(
                            Modifier.fillMaxWidth().padding(bottom = 18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Sleeve(
                                model = model,
                                track = album.coverOrNull,
                                modifier = Modifier
                                    .widthIn(max = coverMax)
                                    .fillMaxWidth(0.76f)
                                    .then(coverModifier)
                                    .let { m -> if (galleryItems.isNotEmpty()) m.clickable(onClick = openGallery) else m },
                                size = Covers.LARGE,
                                corner = 3.dp,
                                elevation = 14.dp,
                            )
                            Text(
                                album.artist,
                                style = MaterialTheme.typography.titleMedium,
                                color = Color(0xFFC5D4D7),
                                modifier = Modifier.padding(top = 18.dp),
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                album.title,
                                style = MaterialTheme.typography.displaySmall,
                                color = Color(0xFFF5F8F8),
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                listOf(album.year, count(album.tracks.size, "track", "tracks"), time(album.duration))
                                    .filter { it.isNotEmpty() }
                                    .joinToString("  /  "),
                                style = MaterialTheme.typography.bodySmall.tabular(),
                                color = Color(0xFFB9C9CF),
                            )
                            AlbumActions(
                                model = model,
                                album = album,
                                hasGallery = galleryItems.isNotEmpty(),
                                onGallery = openGallery,
                                onEdition = { edition = album.coverOrNull },
                            )
                        }
                    }
                    item(key = "repertoire-panel") {
                        DarkGlassPanel(Modifier.fillMaxWidth().graphicsLayer { alpha = repertoireAlpha }) {
                            Column(Modifier.padding(vertical = 12.dp)) {
                                Text(
                                    "On this record",
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = Color(0xFFF5F8F8),
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                )
                                val discs = album.tracks.map { it.disc }.distinct().size > 1
                                album.tracks.forEachIndexed { i, t ->
                                    if (discs && (i == 0 || album.tracks[i - 1].disc != t.disc)) {
                                        Text(
                                            "Disc ${t.disc}",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = StageColorScheme.primary,
                                            modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
                                        )
                                    }
                                    TrackRow(model, t, t.uri in settings.favorites, player.current?.uri == t.uri, false) {
                                        model.play(album.tracks, i)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    edition?.let { EditionSheet(model, it) { edition = null } }
}

@Composable
private fun AlbumActions(
    model: AppModel,
    album: Album,
    hasGallery: Boolean,
    onGallery: () -> Unit,
    onEdition: () -> Unit,
) {
    Row(
        Modifier.padding(top = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(onClick = { model.play(album.tracks) }) {
            Icon(Icons.Filled.PlayArrow, null)
            Text("Play album", Modifier.padding(start = 6.dp))
        }
        FilledTonalIconButton(onClick = { model.shuffleAlbum(album.tracks) }) {
            Icon(Icons.Filled.Shuffle, "Shuffle album")
        }
        FilledTonalIconButton(onClick = { model.append(album.tracks) }) {
            Icon(Icons.AutoMirrored.Filled.QueueMusic, "Add to queue")
        }
        if (hasGallery) {
            FilledTonalIconButton(onClick = onGallery) {
                Icon(Icons.Filled.PhotoLibrary, "Booklet and cover")
            }
        }
        FilledTonalIconButton(onClick = onEdition) {
            Icon(Icons.Filled.Info, "Edition details")
        }
    }
}

private fun LazyListScope.albumTracks(model: AppModel, album: Album, settings: Settings, player: PlayerState) {
    val discs = album.tracks.map { it.disc }.distinct().size > 1
    itemsIndexed(album.tracks, key = { i, t -> "$i:${t.uri}" }) { i, t ->
        if (discs && (i == 0 || album.tracks[i - 1].disc != t.disc)) {
            Text(
                "Disc ${t.disc}",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 18.dp, top = 14.dp, bottom = 4.dp),
            )
        }
        TrackRow(model, t, t.uri in settings.favorites, player.current?.uri == t.uri, false) {
            model.play(album.tracks, i)
        }
    }
}

/** Structured editorial metadata sheet matching FLACker for Linux Edition details. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditionSheet(model: AppModel, track: Track, close: () -> Unit) {
    val report by produceState<EditionReport?>(null, track.uri) { value = model.editionReport(track) }
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1400)
            copied = false
        }
    }

    ModalBottomSheet(onDismissRequest = close) {
        SelectionContainer {
            LazyColumn(Modifier.padding(horizontal = 20.dp), contentPadding = PaddingValues(bottom = 32.dp)) {
                item(key = "header") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) {
                            Text("Edition details", style = MaterialTheme.typography.headlineMedium)
                            Text(
                                "${track.album}${if (track.albumArtist.isNotBlank()) " — ${track.albumArtist}" else ""}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                "${track.quality}  ·  ${count(track.channels, "channel", "channels")}",
                                style = MaterialTheme.typography.labelSmall.tabular(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                        val currentReport = report
                        IconButton(
                            enabled = currentReport != null,
                            onClick = {
                                if (currentReport != null) {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("Edition details", currentReport.clipboardText))
                                    copied = true
                                }
                            },
                        ) {
                            Icon(
                                if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy,
                                if (copied) "Copied" else "Copy edition details",
                            )
                        }
                    }
                }
                val r = report
                if (r == null) {
                    item(key = "loading") {
                        Row(Modifier.padding(vertical = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                            Text("Reading local metadata…", Modifier.padding(start = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else {
                    r.sections.forEach { section ->
                        item(key = "sec:${section.title}") {
                            HorizontalDivider(Modifier.padding(top = 14.dp, bottom = 8.dp))
                            Text(section.title, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        itemsIndexed(section.rows, key = { i, (k, _) -> "${section.title}:$i:$k" }) { _, (k, v) ->
                            Fact(k, v)
                        }
                    }
                    if (r.allTags.isNotEmpty()) {
                        item(key = "all-tags-head") {
                            HorizontalDivider(Modifier.padding(top = 14.dp, bottom = 8.dp))
                            Text("All File Tags", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        itemsIndexed(r.allTags, key = { i, (k, _) -> "tag:$i:$k" }) { _, (k, v) ->
                            Fact(k, v)
                        }
                        if (r.truncated) {
                            item(key = "truncated") {
                                Text(
                                    "Display limited to 128 KiB.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun Fact(name: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(
            name,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(min = 108.dp, max = 136.dp).padding(end = 12.dp),
        )
        Text(value, style = MaterialTheme.typography.bodyMedium.tabular(), modifier = Modifier.weight(1f))
    }
}

/**
 * Booklet & artwork viewer matching FLACker for Linux:
 * - Includes embedded cover, categorized images, PDFs and album.txt/album.json notes
 * - Bottom thumbnail strip and remembered page per album
 * - Focal-point animated double-tap zoom with exact aspect-ratio pan clamping
 */
@Composable
fun GalleryScreen(model: AppModel, album: Album) {
    val items = remember(album.key) { model.covers.galleryItems(album) }
    val settings by model.settings.collectAsState()
    val initialPage = remember(album.key) {
        val saved = settings.galleryPages[album.key]
        items.indexOfFirst { it.id == saved }.coerceAtLeast(0)
    }
    val pager = rememberPagerState(initialPage = initialPage) { items.size }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    LaunchedEffect(pager.currentPage, items) {
        val item = items.getOrNull(pager.currentPage) ?: return@LaunchedEffect
        model.rememberGalleryPage(album.key, item.id)
    }

    LightSystemIcons()
    Box(Modifier.fillMaxSize().background(Color(0xFF080C0E))) {
        if (items.isEmpty()) {
            EmptyState("No artwork found", "This album has no embedded cover or booklet files.")
        } else {
            HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
                val item = items[page]
                when (item.kind) {
                    GalleryKind.PDF -> {
                        val entry = (item.source as GallerySource.Document).entry
                        Column(
                            Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(Icons.Filled.PictureAsPdf, null, tint = Color.White, modifier = Modifier.size(72.dp))
                            Text(entry.name, color = Color.White, modifier = Modifier.padding(16.dp))
                            FilledTonalButton(onClick = { openExternal(context, model, entry.uri, "application/pdf") }) {
                                Text("Open in PDF reader")
                            }
                        }
                    }
                    GalleryKind.TEXT -> {
                        val entry = (item.source as GallerySource.Document).entry
                        val text by produceState<String?>(null, entry.uri) {
                            value = withContext(Dispatchers.IO) {
                                model.covers.read(entry.uri, LyricsText.MAX_TEXT)?.let(LyricsText::decode)
                            }
                        }
                        Box(Modifier.fillMaxSize().padding(top = 64.dp, bottom = 92.dp, start = 20.dp, end = 20.dp)) {
                            if (text == null) CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center))
                            else SelectionContainer(Modifier.verticalScroll(rememberScrollState())) {
                                Text(text.orEmpty(), color = Color(0xFFEAF0F2), style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                    GalleryKind.IMAGE -> ZoomableImage(model, item, active = page == pager.settledPage)
                }
            }
        }

        // Header bar
        Row(
            Modifier.statusBarsPadding().fillMaxWidth().background(Color(0x99080C0E)).padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { model.back() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
            }
            if (items.isNotEmpty()) {
                val active = items[pager.currentPage.coerceIn(items.indices)]
                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(active.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                    Text(
                        "${pager.currentPage + 1} / ${items.size}  ·  ${active.detail}",
                        color = Color.White.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall.tabular(),
                    )
                }
                val doc = active.source as? GallerySource.Document
                if (doc != null) {
                    IconButton(onClick = {
                        val mime = if (active.kind == GalleryKind.PDF) "application/pdf"
                        else if (active.kind == GalleryKind.TEXT) "text/plain"
                        else "image/*"
                        openExternal(context, model, doc.entry.uri, mime)
                    }) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, "Open in external app", tint = Color.White)
                    }
                }
            }
        }

        // Bottom thumbnail strip for booklets with multiple items
        if (items.size > 1) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color(0xB3080C0E))
                    .navigationBarsPadding(),
            ) {
                itemsIndexed(items, key = { _, it -> it.id }) { index, item ->
                    val selected = index == pager.currentPage
                    val shape = RoundedCornerShape(6.dp)
                    Surface(
                        color = Color(0xFF141B1E),
                        shape = shape,
                        border = if (selected) BorderStroke(2.dp, StageColorScheme.primary) else BorderStroke(1.dp, Color(0x28FFFFFF)),
                        modifier = Modifier
                            .size(width = 68.dp, height = 52.dp)
                            .clip(shape)
                            .clickable { scope.launch { pager.animateScrollToPage(index) } },
                    ) {
                        GalleryThumb(model, item)
                    }
                }
            }
        }
    }
}

@Composable
private fun GalleryThumb(model: AppModel, item: GalleryItem) {
    when (item.kind) {
        GalleryKind.PDF -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.PictureAsPdf, item.title, tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(24.dp))
        }
        GalleryKind.TEXT -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Description, item.title, tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(24.dp))
        }
        GalleryKind.IMAGE -> {
            val bmp by produceState<Bitmap?>(null, item.id) {
                value = model.covers.loadGalleryBitmap(item.source, 160)
            }
            val b = bmp
            if (b != null) Image(b.asImageBitmap(), item.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Box(Modifier.fillMaxSize())
        }
    }
}

private fun openExternal(context: Context, model: AppModel, uri: String, mime: String) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri.toUri(), mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    }.onFailure {
        model.notify(
            if (it is android.content.ActivityNotFoundException) "No app installed to open this file."
            else "Could not open this file.",
        )
    }
}

private sealed interface Page {
    data object Loading : Page
    data object Failed : Page
    class Ready(val bitmap: Bitmap) : Page
}

@Composable
private fun ZoomableImage(model: AppModel, item: GalleryItem, active: Boolean) {
    val page by produceState<Page>(Page.Loading, item.id) {
        value = model.covers.loadGalleryBitmap(item.source, 2048)?.let { Page.Ready(it) } ?: Page.Failed
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var area by remember { mutableStateOf(IntSize.Zero) }
    val animScale = remember { Animatable(1f) }
    val animX = remember { Animatable(0f) }
    val animY = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(item.id, active) {
        if (!active) {
            scale = 1f
            offset = Offset.Zero
        }
    }

    fun clamp(o: Offset, s: Float, bmp: Bitmap?): Offset {
        if (bmp == null || area.width == 0 || area.height == 0 || s <= 1f) return Offset.Zero
        val areaAspect = area.width.toFloat() / area.height.toFloat()
        val imgAspect = bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat()
        val fittedW: Float
        val fittedH: Float
        if (imgAspect > areaAspect) {
            fittedW = area.width.toFloat()
            fittedH = fittedW / imgAspect
        } else {
            fittedH = area.height.toFloat()
            fittedW = fittedH * imgAspect
        }
        val maxX = ((fittedW * s - area.width) / 2f).coerceAtLeast(0f)
        val maxY = ((fittedH * s - area.height) / 2f).coerceAtLeast(0f)
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }

    val readyBitmap = (page as? Page.Ready)?.bitmap
    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { area = it }
            .pointerInput(item.id, readyBitmap) {
                detectTapGestures(onDoubleTap = { tap ->
                    val targetScale = if (scale > 1.05f) 1f else 2.5f
                    val targetOffset = if (targetScale == 1f) Offset.Zero else {
                        val cx = area.width / 2f
                        val cy = area.height / 2f
                        val focal = Offset((cx - tap.x) * (targetScale - 1f), (cy - tap.y) * (targetScale - 1f))
                        clamp(focal, targetScale, readyBitmap)
                    }
                    scope.launch {
                        animScale.snapTo(scale)
                        animX.snapTo(offset.x)
                        animY.snapTo(offset.y)
                        val j1 = launch { animScale.animateTo(targetScale, tween(200, easing = SmoothFlightEasing)) { scale = value } }
                        val j2 = launch { animX.animateTo(targetOffset.x, tween(200, easing = SmoothFlightEasing)) { offset = Offset(value, offset.y) } }
                        val j3 = launch { animY.animateTo(targetOffset.y, tween(200, easing = SmoothFlightEasing)) { offset = Offset(offset.x, value) } }
                        j1.join(); j2.join(); j3.join()
                    }
                })
            }
            .pointerInput(item.id, readyBitmap) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.size > 1 || scale > 1f) {
                            val nextScale = (scale * event.calculateZoom()).coerceIn(1f, 6f)
                            scale = nextScale
                            offset = if (nextScale <= 1f) Offset.Zero else clamp(offset + event.calculatePan(), nextScale, readyBitmap)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        when (val p = page) {
            Page.Loading -> CircularProgressIndicator(color = Color.White)
            Page.Failed -> Text(
                "Could not show this image.\nIt may be damaged or too large.",
                color = Color.White.copy(alpha = 0.8f),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(32.dp),
            )
            is Page.Ready -> Image(
                p.bitmap.asImageBitmap(),
                item.title,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
            )
        }
    }
}

/** Light status and navigation icons while a page draws on dark stage, in either theme. */
@Composable
fun LightSystemIcons() {
    val view = LocalView.current
    val dark = LocalDark.current
    DisposableEffect(dark) {
        val window = (view.context as? android.app.Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.isAppearanceLightStatusBars = false
        controller?.isAppearanceLightNavigationBars = false
        onDispose {
            controller?.isAppearanceLightStatusBars = !dark
            controller?.isAppearanceLightNavigationBars = !dark
        }
    }
}
