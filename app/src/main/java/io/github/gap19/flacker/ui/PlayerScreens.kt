package io.github.gap19.flacker.ui

import android.app.Activity
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.TextDecrease
import androidx.compose.material.icons.filled.TextIncrease
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import io.github.gap19.flacker.AppModel
import io.github.gap19.flacker.CoverOrigin
import io.github.gap19.flacker.PlayerState
import io.github.gap19.flacker.Screen
import io.github.gap19.flacker.data.SavedPlaylist
import io.github.gap19.flacker.data.Settings
import io.github.gap19.flacker.library.Covers
import io.github.gap19.flacker.library.Track
import io.github.gap19.flacker.library.count
import io.github.gap19.flacker.library.khz
import io.github.gap19.flacker.library.time
import io.github.gap19.flacker.playback.AudioMeter
import io.github.gap19.flacker.playback.SleepMode
import kotlinx.coroutines.delay

/**
 * Elapsed time, a slider that seeks once the finger lifts, and a right-hand time that
 * cycles between duration, track remaining and album remaining. Zero polling when paused.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Timeline(model: AppModel, player: PlayerState, settings: Settings, light: Boolean = false) {
    var position by remember(player.current?.uri, player.positionRevision) { mutableLongStateOf(model.position()) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Zero idle polling: stop the loop completely when paused.
    LaunchedEffect(player.playing, player.current?.uri, player.positionRevision) {
        position = model.position()
        if (!player.playing) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                position = model.position()
                delay(200)
            }
        }
    }
    val duration = player.durationMs.coerceAtLeast(1)
    val shown = dragging?.let { (it * duration).toLong() } ?: position
    val tint = if (light) Color.White else MaterialTheme.colorScheme.onSurface
    val muted = if (light) Color.White.copy(alpha = 0.72f) else MaterialTheme.colorScheme.onSurfaceVariant
    Column {
        Slider(
            value = dragging ?: (position.toFloat() / duration).coerceIn(0f, 1f),
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let {
                    val target = (it * duration).toLong()
                    model.seek(target)
                    position = target
                }
                dragging = null
            },
            thumb = {
                Box(Modifier.size(14.dp).background(tint, CircleShape))
            },
            track = { state ->
                val fraction = (state.value - state.valueRange.start) /
                    (state.valueRange.endInclusive - state.valueRange.start).coerceAtLeast(1e-6f)
                Box(Modifier.fillMaxWidth().height(3.dp).background(muted.copy(alpha = 0.3f), RoundedCornerShape(2.dp))) {
                    Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(3.dp).background(tint, RoundedCornerShape(2.dp)))
                }
            },
        )
        Row(Modifier.fillMaxWidth()) {
            Text(time(shown / 1000.0), style = MaterialTheme.typography.bodySmall.tabular(), color = muted)
            Spacer(Modifier.weight(1f))
            val right = when (settings.clock) {
                1 -> "−" + time((duration - shown) / 1000.0)
                2 -> model.albumRemainingMs()?.let { "−" + time(it / 1000.0) } ?: "—:—"
                else -> time(duration / 1000.0)
            }
            Text(
                right,
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = muted,
                modifier = Modifier.clickable(onClickLabel = "Switch between duration and time remaining") { model.cycleClock() },
            )
        }
    }
}

@Composable
fun Transport(model: AppModel, player: PlayerState, light: Boolean = false) {
    val tint = if (light) Color.White else MaterialTheme.colorScheme.onSurface
    val active = if (light) StageColorScheme.primary else MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { model.shuffle() }) {
            Icon(Icons.Filled.Shuffle, if (player.shuffle) "Shuffle: on" else "Shuffle: off", tint = if (player.shuffle) active else tint.copy(alpha = 0.7f))
        }
        IconButton(onClick = { model.previous() }, Modifier.size(56.dp)) {
            Icon(Icons.Filled.SkipPrevious, "Previous track", tint = tint, modifier = Modifier.size(34.dp))
        }
        FilledIconButton(
            onClick = model::toggle,
            modifier = Modifier.size(72.dp),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = tint,
                contentColor = if (light) Color(0xFF0E1112) else MaterialTheme.colorScheme.background,
            ),
        ) { Icon(if (player.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (player.playing) "Pause" else "Play", Modifier.size(38.dp)) }
        IconButton(onClick = { model.next() }, Modifier.size(56.dp)) {
            Icon(Icons.Filled.SkipNext, "Next track", tint = tint, modifier = Modifier.size(34.dp))
        }
        IconButton(onClick = { model.repeat() }) {
            val (icon, label) = when (player.repeat) {
                Player.REPEAT_MODE_ONE -> Icons.Filled.RepeatOne to "Repeat: this track"
                Player.REPEAT_MODE_ALL -> Icons.Filled.Repeat to "Repeat: whole queue"
                else -> Icons.Filled.Repeat to "Repeat: off"
            }
            Icon(icon, label, tint = if (player.repeat != Player.REPEAT_MODE_OFF) active else tint.copy(alpha = 0.7f))
        }
    }
}

@Composable
fun NowScreen(
    model: AppModel,
    player: PlayerState,
    settings: Settings,
    modifier: Modifier = Modifier,
    coverModifier: Modifier = Modifier,
) {
    val t = player.current ?: return EmptyState("The next record is yours", "Choose an album to start.") {
        FilledTonalButton(onClick = { model.back() }) { Text("Back") }
    }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var showPlaylists by remember { mutableStateOf(false) }
    var showSavePlaylist by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    var showEdition by remember { mutableStateOf(false) }
    val sleep by model.sleepTimer.collectAsState()
    val albums by model.albums.collectAsState()
    val favorite = t.uri in settings.favorites
    val inLibrary = remember(t.albumKey, albums) { model.album(t.albumKey) != null }
    val hasGallery = remember(t.albumKey, albums) { model.album(t.albumKey)?.let { model.covers.galleryItems(it).isNotEmpty() } ?: false }
    val openGallery = { if (hasGallery) model.open(Screen.Gallery(t.albumKey)) }

    LightSystemIcons()
    ArtworkStage(model, t, modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val wide = maxWidth > 720.dp
            val short = wide && maxHeight < 560.dp
            val sideCover = minOf(160.dp, maxHeight * 0.38f)
            val panelHeight = (maxHeight - 56.dp).coerceIn(320.dp, 680.dp)

            val head: @Composable () -> Unit = {
                Column(Modifier.padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (!short) {
                        Sleeve(
                            model = model,
                            track = t,
                            modifier = Modifier
                                .widthIn(max = 360.dp)
                                .fillMaxWidth(if (wide) 0.96f else 0.80f)
                                .then(coverModifier)
                                .let { m -> if (hasGallery) m.clickable(onClick = openGallery) else m },
                            size = Covers.LARGE,
                            corner = 3.dp,
                            elevation = 16.dp,
                        )
                    }
                    Row(Modifier.fillMaxWidth().padding(top = if (short) 4.dp else 18.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (short) {
                            Sleeve(
                                model = model,
                                track = t,
                                modifier = Modifier
                                    .size(sideCover)
                                    .padding(end = 16.dp)
                                    .then(coverModifier)
                                    .let { m -> if (hasGallery) m.clickable(onClick = openGallery) else m },
                                size = Covers.LARGE,
                                corner = 3.dp,
                                elevation = 12.dp,
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text(t.title, style = MaterialTheme.typography.headlineLarge, color = Color(0xFFF5F8F8), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                t.byline,
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color(0xFFB9C9CF),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = if (inLibrary) Modifier.clickable { model.open(Screen.AlbumPage(t.albumKey), CoverOrigin.NOW) } else Modifier,
                            )
                            Text(t.quality, style = MaterialTheme.typography.labelSmall.tabular(), color = Color(0xFF9EB2B9))
                        }
                        IconButton(onClick = { model.toggleFavorite(t) }) {
                            Icon(
                                if (favorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                                if (favorite) "Remove from favorites" else "Favorite",
                                tint = if (favorite) StageColorScheme.primary else Color.White,
                            )
                        }
                    }
                    Timeline(model, player, settings, light = true)
                    Transport(model, player, light = true)
                }
            }

            val panel: @Composable (Modifier) -> Unit = { m ->
                DarkGlassPanel(m.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Column(Modifier.fillMaxSize()) {
                        PrimaryTabRow(selectedTabIndex = tab, containerColor = Color.Transparent) {
                            listOf("Lyrics", "Queue", "Audio").forEachIndexed { i, s ->
                                Tab(
                                    selected = tab == i,
                                    onClick = { tab = i },
                                    text = { Text(s) },
                                    selectedContentColor = StageColorScheme.primary,
                                    unselectedContentColor = Color(0xFFBFD0D5),
                                )
                            }
                        }
                        when (tab) {
                            0 -> LyricsPanel(model, settings, light = true)
                            1 -> QueuePanel(
                                model = model,
                                player = player,
                                onOpenPlaylists = { model.refreshPlaylists(); showPlaylists = true },
                                onSavePlaylist = { showSavePlaylist = true },
                            )
                            else -> AudioPanel(model, t, player.playing, settings) { showEdition = true }
                        }
                    }
                }
            }

            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { model.back() }) {
                        Icon(Icons.Filled.KeyboardArrowDown, "Close", tint = Color.White)
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { showSleep = true }) {
                        Icon(
                            Icons.Filled.Bedtime,
                            if (sleep.active) "Sleep timer active" else "Sleep timer",
                            tint = if (sleep.active) StageColorScheme.primary else Color.White,
                        )
                    }
                    FilledTonalButton(onClick = { model.open(Screen.Focus) }) {
                        Icon(Icons.Filled.Visibility, null)
                        Text("Focus Mode", Modifier.padding(start = 6.dp))
                    }
                    if (inLibrary) {
                        IconButton(onClick = { model.open(Screen.AlbumPage(t.albumKey), CoverOrigin.NOW) }) {
                            Icon(Icons.Filled.Album, "View album", tint = Color.White)
                        }
                    }
                }
                if (wide) {
                    Row(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f).verticalScroll(rememberScrollState())) { head() }
                        panel(Modifier.weight(1f).fillMaxHeight())
                    }
                } else {
                    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                        item(key = "head") { head() }
                        item(key = "panel") { Spacer(Modifier.height(8.dp)); panel(Modifier.fillMaxWidth().height(panelHeight)) }
                    }
                }
            }
        }
    }

    if (showPlaylists) PlaylistsSheet(model) { showPlaylists = false }
    if (showSavePlaylist) SavePlaylistDialog(model) { showSavePlaylist = false }
    if (showSleep) SleepTimerSheet(model) { showSleep = false }
    if (showEdition) EditionSheet(model, t) { showEdition = false }
}

private fun lyricsMaxWidth(setting: Int) = when (setting) {
    0 -> 420.dp
    2 -> 760.dp
    else -> 560.dp
}

@Composable
fun LyricsPanel(model: AppModel, settings: Settings, light: Boolean = false) {
    val lyrics by model.lyrics.collectAsState()
    val muted = if (light) Color.White.copy(alpha = 0.72f) else MaterialTheme.colorScheme.onSurfaceVariant
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var needle by rememberSaveable { mutableStateOf("") }
    var matchCursor by remember { mutableIntStateOf(0) }
    val hasLyrics = lyrics.text.isNotEmpty()
    val rawText = if (hasLyrics) lyrics.text else "No local lyrics for this track."

    val matchIndices = remember(rawText, hasLyrics, needle) {
        if (!hasLyrics || needle.isBlank()) emptyList()
        else {
            val out = ArrayList<Int>()
            var from = 0
            while (true) {
                val at = rawText.indexOf(needle, from, ignoreCase = true)
                if (at < 0) break
                out += at
                from = at + needle.length
            }
            out
        }
    }
    LaunchedEffect(matchIndices) { matchCursor = 0 }
    val safeCursor = if (matchIndices.isEmpty()) 0 else matchCursor.coerceIn(0, matchIndices.lastIndex)

    val annotated = remember(rawText, needle, matchIndices, safeCursor) {
        if (matchIndices.isEmpty() || needle.isBlank()) null
        else buildAnnotatedString {
            append(rawText)
            matchIndices.forEachIndexed { idx, start ->
                addStyle(
                    SpanStyle(
                        background = if (idx == safeCursor) Color(0xFFE5AF87) else Color(0x55E5AF87),
                        color = if (idx == safeCursor) Color(0xFF1A120C) else Color.Unspecified,
                    ),
                    start,
                    (start + needle.length).coerceAtMost(rawText.length),
                )
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(lyrics.source, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
            if (hasLyrics) {
                IconButton(onClick = { searchOpen = !searchOpen; if (!searchOpen) needle = "" }) {
                    Icon(Icons.Filled.Search, if (searchOpen) "Close lyrics search" else "Search lyrics", tint = muted)
                }
            }
            IconButton(onClick = { model.update { it.copy(lyricsSize = (it.lyricsSize - 1).coerceAtLeast(14)) } }) {
                Icon(Icons.Filled.TextDecrease, "Smaller lyrics text", tint = muted)
            }
            IconButton(onClick = { model.update { it.copy(lyricsSize = (it.lyricsSize + 1).coerceAtMost(30)) } }) {
                Icon(Icons.Filled.TextIncrease, "Larger lyrics text", tint = muted)
            }
        }
        if (searchOpen && hasLyrics) {
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    value = needle,
                    onValueChange = { needle = it },
                    placeholder = { Text("Search these lyrics") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        if (matchIndices.isNotEmpty()) matchCursor = (safeCursor + 1) % matchIndices.size
                    }),
                    modifier = Modifier.weight(1f),
                )
                if (needle.isNotBlank()) {
                    Text(
                        "${if (matchIndices.isEmpty()) 0 else safeCursor + 1}/${matchIndices.size}",
                        style = MaterialTheme.typography.labelSmall.tabular(),
                        color = muted,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                if (matchIndices.isNotEmpty()) {
                    IconButton(onClick = { matchCursor = (safeCursor - 1 + matchIndices.size) % matchIndices.size }) {
                        Icon(Icons.Filled.KeyboardArrowUp, "Previous match", tint = muted)
                    }
                    IconButton(onClick = { matchCursor = (safeCursor + 1) % matchIndices.size }) {
                        Icon(Icons.Filled.KeyboardArrowDown, "Next match", tint = muted)
                    }
                }
            }
        }
        val scroll = rememberScrollState()
        LaunchedEffect(lyrics.text) { scroll.scrollTo(0) }
        LaunchedEffect(safeCursor, matchIndices) {
            if (matchIndices.isNotEmpty() && rawText.isNotEmpty() && scroll.maxValue > 0) {
                val ratio = matchIndices[safeCursor].toFloat() / rawText.length
                scroll.animateScrollTo((ratio * scroll.maxValue).toInt())
            }
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            SelectionContainer(
                Modifier
                    .widthIn(max = lyricsMaxWidth(settings.lyricsWidth))
                    .fillMaxWidth()
                    .verticalScroll(scroll),
            ) {
                val bodyStyle = MaterialTheme.typography.bodyLarge.copy(
                    fontSize = settings.lyricsSize.sp,
                    lineHeight = (settings.lyricsSize * 1.6).sp,
                    color = if (light) Color(0xFFF5F8F8) else MaterialTheme.colorScheme.onSurface,
                )
                if (annotated != null) Text(annotated, style = bodyStyle, modifier = Modifier.padding(bottom = 32.dp))
                else Text(rawText, style = bodyStyle, modifier = Modifier.padding(bottom = 32.dp))
            }
        }
    }
}

@Composable
fun QueuePanel(
    model: AppModel,
    player: PlayerState,
    onOpenPlaylists: (() -> Unit)? = null,
    onSavePlaylist: (() -> Unit)? = null,
) {
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (player.index - 1).coerceAtLeast(0))
    val keyed = remember(player.queue) {
        val seen = HashMap<String, Int>()
        player.queue.map { t ->
            val occ = (seen[t.uri] ?: 0) + 1
            seen[t.uri] = occ
            "${t.uri}#$occ" to t
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${count(player.queue.size, "track", "tracks")} in the queue",
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (onOpenPlaylists != null) {
                TextButton(onClick = onOpenPlaylists) {
                    Icon(Icons.AutoMirrored.Filled.QueueMusic, null, Modifier.size(16.dp))
                    Text("Playlists", Modifier.padding(start = 4.dp))
                }
            }
            if (onSavePlaylist != null && player.queue.isNotEmpty()) {
                IconButton(onClick = onSavePlaylist) {
                    Icon(Icons.Filled.Save, "Save queue as playlist")
                }
            }
        }
        LazyColumn(state = state, contentPadding = PaddingValues(bottom = 24.dp)) {
            itemsIndexed(keyed, key = { _, pair -> pair.first }) { i, (_, t) ->
                val current = i == player.index
                Row(
                    Modifier
                        .animateItem()
                        .fillMaxWidth()
                        .background(if (current) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent)
                        .clickable { model.jump(i) }
                        .padding(start = 16.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "%02d".format(i + 1),
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.widthIn(min = 28.dp),
                    )
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        Text(t.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        Text(t.byline, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(time(t.duration), style = MaterialTheme.typography.bodySmall.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    IconButton(onClick = { model.move(i, i - 1) }, enabled = i > 0) { Icon(Icons.Filled.KeyboardArrowUp, "Move up") }
                    IconButton(onClick = { model.move(i, i + 1) }, enabled = i + 1 < player.queue.size) { Icon(Icons.Filled.KeyboardArrowDown, "Move down") }
                    IconButton(onClick = { model.remove(i) }) { Icon(Icons.Filled.Remove, "Remove from queue") }
                }
            }
        }
    }
}

@Composable
fun AudioPanel(model: AppModel, t: Track, playing: Boolean, settings: Settings, onOpenEdition: () -> Unit) {
    val context = LocalContext.current
    val route = remember(playing) { activeOutputRoute(context) }

    // Enable the zero-copy AudioMeter processor ONLY while this tab is visible, enabled and playing.
    DisposableEffect(settings.meter, playing) {
        AudioMeter.enabled.set(settings.meter && playing)
        onDispose { AudioMeter.enabled.set(false) }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
        Fact("File", t.fileName)
        Fact("Folder", t.directory.ifEmpty { "/" })
        Fact("Original", "${t.quality}  ·  ${count(t.channels, "channel", "channels")}")
        Fact("Output", route)
        Fact("ReplayGain", when (settings.replayGain) { "track" -> "By track"; "album" -> "By album"; else -> "Off" })
        Fact("Edition", t.releaseId.ifEmpty { "No edition ID" })
        FilledTonalButton(onClick = onOpenEdition, modifier = Modifier.padding(top = 12.dp)) {
            Icon(Icons.Filled.Info, null, Modifier.size(18.dp))
            Text("Edition details", Modifier.padding(start = 6.dp))
        }
        if (settings.meter) {
            Spacer(Modifier.height(16.dp))
            Text("Output level", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            StereoMeter(playing = playing, modifier = Modifier.padding(top = 4.dp))
        }
        Text(
            "Android may resample the signal to the output device rate; the app does not claim bit-perfect playback.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 14.dp),
        )
    }
}

private fun activeOutputRoute(context: Context): String {
    val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return "System default"
    val outputs = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull().orEmpty()
    val preferred = outputs.firstOrNull {
        it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET
    } ?: outputs.firstOrNull {
        it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET
    } ?: outputs.firstOrNull {
        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            (Build.VERSION.SDK_INT >= 31 && (it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
    } ?: outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        ?: return "System default"
    val label = when {
        preferred.type == AudioDeviceInfo.TYPE_USB_DEVICE || preferred.type == AudioDeviceInfo.TYPE_USB_HEADSET -> "USB audio"
        preferred.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || preferred.type == AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired headphones"
        preferred.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            (Build.VERSION.SDK_INT >= 31 && (preferred.type == AudioDeviceInfo.TYPE_BLE_HEADSET || preferred.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)) -> "Bluetooth"
        preferred.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Speaker"
        else -> preferred.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Audio output"
    }
    val rate = preferred.sampleRates.maxOrNull()?.let { " · ${khz(it)} kHz" }.orEmpty()
    return "$label$rate"
}

/** Full-screen listening: atmospheric stage, art, timeline, transport, favorite, sleep timer, lyrics and queue. */
@Composable
fun FocusScreen(model: AppModel, player: PlayerState, settings: Settings) {
    val t = player.current ?: return LaunchedEffect(Unit) { model.back() }
    val context = LocalContext.current
    var showPanel by rememberSaveable { mutableStateOf(false) }
    var panelTab by rememberSaveable { mutableIntStateOf(0) }
    var showSleep by remember { mutableStateOf(false) }
    val sleep by model.sleepTimer.collectAsState()
    val favorite = t.uri in settings.favorites

    DisposableEffect(settings.focusKeepsScreenOn) {
        val window = (context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        if (settings.focusKeepsScreenOn) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    ArtworkStage(model, t, Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).padding(20.dp)) {
            val wide = maxWidth > maxHeight
            val info: @Composable (Modifier) -> Unit = { m ->
                Column(m, verticalArrangement = Arrangement.Center) {
                    Text(t.title, style = MaterialTheme.typography.displayMedium, color = Color.White, maxLines = if (wide) 2 else 3, overflow = TextOverflow.Ellipsis)
                    Text(t.byline, style = MaterialTheme.typography.titleMedium, color = Color.White.copy(alpha = 0.78f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(12.dp))
                    Timeline(model, player, settings, light = true)
                    Transport(model, player, light = true)
                }
            }
            if (showPanel) {
                Column(Modifier.fillMaxSize().padding(top = 48.dp)) {
                    DarkGlassPanel(Modifier.weight(1f).fillMaxWidth()) {
                        Column(Modifier.fillMaxSize()) {
                            PrimaryTabRow(selectedTabIndex = panelTab, containerColor = Color.Transparent) {
                                listOf("Lyrics", "Queue").forEachIndexed { i, label ->
                                    Tab(
                                        selected = panelTab == i,
                                        onClick = { panelTab = i },
                                        text = { Text(label) },
                                        selectedContentColor = StageColorScheme.primary,
                                        unselectedContentColor = Color(0xFFBFD0D5),
                                    )
                                }
                            }
                            if (panelTab == 0) LyricsPanel(model, settings, light = true)
                            else QueuePanel(model, player)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Timeline(model, player, settings, light = true)
                    Transport(model, player, light = true)
                }
            } else if (wide) {
                Row(Modifier.fillMaxSize().padding(top = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                    Sleeve(model, t, Modifier.fillMaxHeight(0.84f), size = Covers.LARGE, corner = 3.dp, elevation = 18.dp)
                    info(Modifier.weight(1f).padding(start = 32.dp).verticalScroll(rememberScrollState()))
                }
            } else {
                Column(Modifier.fillMaxSize().padding(top = 44.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Sleeve(model, t, Modifier.weight(1f, fill = false).fillMaxWidth(0.92f), size = Covers.LARGE, corner = 3.dp, elevation = 18.dp)
                    Spacer(Modifier.height(28.dp))
                    info(Modifier.fillMaxWidth())
                }
            }
            Row(Modifier.align(Alignment.TopStart).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { model.back() }) {
                    Icon(Icons.Filled.Close, "Leave Focus Mode", tint = Color.White)
                }
                Text("Focus Mode", style = MaterialTheme.typography.headlineSmall, color = Color.White, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                IconButton(onClick = { model.toggleFavorite(t) }) {
                    Icon(
                        if (favorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                        if (favorite) "Remove from favorites" else "Favorite",
                        tint = if (favorite) StageColorScheme.primary else Color.White,
                    )
                }
                IconButton(onClick = { showSleep = true }) {
                    Icon(
                        Icons.Filled.Bedtime,
                        if (sleep.active) "Sleep timer active" else "Sleep timer",
                        tint = if (sleep.active) StageColorScheme.primary else Color.White,
                    )
                }
                IconButton(onClick = { showPanel = !showPanel }) {
                    Icon(
                        Icons.Filled.Lyrics,
                        if (showPanel) "Hide lyrics and queue" else "Show lyrics and queue",
                        tint = if (showPanel) StageColorScheme.primary else Color.White,
                    )
                }
            }
        }
    }
    if (showSleep) SleepTimerSheet(model) { showSleep = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistsSheet(model: AppModel, close: () -> Unit) {
    val playlists by model.playlists.collectAsState()
    var exportTarget by remember { mutableStateOf<SavedPlaylist?>(null) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.importPlaylist(uri)
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/x-mpegurl")) { uri ->
        val target = exportTarget
        exportTarget = null
        if (uri != null && target != null) model.exportPlaylist(target, uri)
    }
    LaunchedEffect(Unit) { model.refreshPlaylists() }

    ModalBottomSheet(onDismissRequest = close) {
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Saved playlists", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "Stored in FLACker's data folder, apart from your music.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = {
                    runCatching { importLauncher.launch(arrayOf("audio/x-mpegurl", "application/vnd.apple.mpegurl", "text/plain", "*/*")) }
                }) {
                    Icon(Icons.Filled.FileUpload, "Import M3U/M3U8 playlist")
                }
            }
            if (playlists.isEmpty()) {
                Text(
                    "No saved playlists yet. Save the current queue from Now playing → Queue.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
                )
            } else {
                LazyColumn(Modifier.fillMaxWidth()) {
                    itemsIndexed(playlists, key = { _, p -> p.fileName }) { _, p ->
                        ListItem(
                            headlineContent = { Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text(count(p.trackCount, "track", "tracks"), style = MaterialTheme.typography.bodySmall.tabular()) },
                            trailingContent = {
                                Row {
                                    IconButton(onClick = { model.playSavedPlaylist(p); close() }) {
                                        Icon(Icons.Filled.PlayArrow, "Play playlist")
                                    }
                                    IconButton(onClick = { model.appendSavedPlaylist(p) }) {
                                        Icon(Icons.AutoMirrored.Filled.QueueMusic, "Add playlist to queue")
                                    }
                                    IconButton(onClick = {
                                        exportTarget = p
                                        runCatching { exportLauncher.launch("${p.name}.m3u8") }
                                    }) {
                                        Icon(Icons.Filled.FileDownload, "Export playlist")
                                    }
                                    IconButton(onClick = { model.deleteSavedPlaylist(p) }) {
                                        Icon(Icons.Filled.Delete, "Delete playlist")
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SavePlaylistDialog(model: AppModel, close: () -> Unit) {
    var name by remember { mutableStateOf("My selection") }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Save queue as playlist") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Kept in FLACker's data folder, separate from your music.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Playlist name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            FilledTonalButton(onClick = { model.saveQueueAsPlaylist(name); close() }) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SleepTimerSheet(model: AppModel, close: () -> Unit) {
    val sleep by model.sleepTimer.collectAsState()
    var remainingMs by remember(sleep) { mutableLongStateOf(sleep.remainingMs()) }
    LaunchedEffect(sleep) {
        if (sleep.mode != SleepMode.MINUTES) return@LaunchedEffect
        while (true) {
            remainingMs = sleep.remainingMs()
            if (remainingMs <= 0L) break
            delay(1_000L)
        }
    }
    ModalBottomSheet(onDismissRequest = close) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Sleep timer", style = MaterialTheme.typography.headlineMedium)
            if (sleep.active) {
                val status = when (sleep.mode) {
                    SleepMode.END_OF_TRACK -> "Pausing at the end of this track."
                    SleepMode.END_OF_ALBUM -> "Pausing at the end of this album."
                    SleepMode.MINUTES -> "Pausing in ${time(remainingMs / 1000.0)} (with gentle fade-out)."
                    SleepMode.OFF -> ""
                }
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(status, style = MaterialTheme.typography.bodyMedium.tabular(), modifier = Modifier.weight(1f))
                        TextButton(onClick = { model.cancelSleepTimer(); close() }) { Text("Cancel") }
                    }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            ListItem(
                headlineContent = { Text("End of current album") },
                supportingContent = { Text("Finish listening to this record, then pause") },
                modifier = Modifier.clickable { model.setSleepTimer(SleepMode.END_OF_ALBUM); close() },
            )
            ListItem(
                headlineContent = { Text("End of current track") },
                modifier = Modifier.clickable { model.setSleepTimer(SleepMode.END_OF_TRACK); close() },
            )
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15, 30, 45, 60, 90).forEach { mins ->
                    OutlinedButton(
                        onClick = { model.setSleepTimer(SleepMode.MINUTES, mins); close() },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("${mins}m", style = MaterialTheme.typography.labelMedium.tabular())
                    }
                }
            }
        }
    }
}
