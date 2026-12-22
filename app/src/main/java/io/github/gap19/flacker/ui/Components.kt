package io.github.gap19.flacker.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.gap19.flacker.AppModel
import io.github.gap19.flacker.CoverOrigin
import io.github.gap19.flacker.Screen
import io.github.gap19.flacker.data.Filter
import io.github.gap19.flacker.library.Album
import io.github.gap19.flacker.library.Covers
import io.github.gap19.flacker.library.Track
import io.github.gap19.flacker.library.count
import io.github.gap19.flacker.library.khz
import io.github.gap19.flacker.library.time
import kotlinx.coroutines.delay

/** Delegates to [Sleeve] so every cover keeps frame-0 seeding, hairline border and real proportions. */
@Composable
fun Cover(
    model: AppModel,
    track: Track?,
    modifier: Modifier = Modifier,
    size: Int = Covers.THUMB,
    corner: Dp = 3.dp,
    elevation: Dp = 6.dp,
    restDegrees: Float = 0f,
    squareSlot: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
) = Sleeve(
    model = model,
    track = track,
    modifier = modifier,
    size = size,
    corner = corner,
    elevation = elevation,
    restDegrees = restDegrees,
    squareSlot = squareSlot,
    interactionSource = interactionSource,
)

@Composable
fun AlbumTile(
    model: AppModel,
    album: Album,
    modifier: Modifier = Modifier,
    coverModifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    Box(modifier) {
        Column(
            Modifier
                .clip(RoundedCornerShape(14.dp))
                .combinedClickable(
                    interactionSource = interaction,
                    indication = androidx.compose.material3.ripple(),
                    onClick = onClick,
                    onLongClickLabel = "More album actions",
                    onLongClick = { menu = true },
                )
                .padding(8.dp)
                .semantics {
                    contentDescription = listOf(album.title, album.artist)
                        .filter { it.isNotBlank() }
                        .joinToString(", ")
                },
        ) {
            Sleeve(
                model = model,
                track = album.coverOrNull,
                modifier = Modifier.fillMaxWidth().then(coverModifier),
                size = Covers.THUMB,
                corner = 3.dp,
                elevation = 8.dp,
                squareSlot = true,
                interactionSource = interaction,
            )
            Text(
                album.title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp),
            )
            Text(
                album.artist,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOf(album.year, count(album.tracks.size, "track", "tracks"))
                    .filter { it.isNotEmpty() }
                    .joinToString("  ·  "),
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("Play album") }, onClick = { menu = false; model.play(album.tracks) })
            DropdownMenuItem(text = { Text("Shuffle album") }, onClick = { menu = false; model.shuffleAlbum(album.tracks) })
            DropdownMenuItem(text = { Text("Play next") }, onClick = { menu = false; model.playNext(album.tracks) })
            DropdownMenuItem(text = { Text("Add to queue") }, onClick = { menu = false; model.append(album.tracks) })
        }
    }
}

@Composable
fun ArtistCard(model: AppModel, name: String, albums: Int, cover: Track?, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(interactionSource = interaction, indication = androidx.compose.material3.ripple(), onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Sleeve(model, cover, Modifier.size(60.dp), corner = 3.dp, elevation = 5.dp, squareSlot = true, interactionSource = interaction)
        Column(Modifier.padding(start = 14.dp).weight(1f)) {
            Text(name.ifEmpty { "Unknown artist" }, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(count(albums, "album", "albums"), style = MaterialTheme.typography.bodySmall.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** One track: tap plays the list from here; ⋮ or long press offers queue and favorite actions. */
@Composable
fun TrackRow(
    model: AppModel,
    track: Track,
    favorite: Boolean,
    current: Boolean,
    showAlbum: Boolean,
    onPlay: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (current) scheme.primary.copy(alpha = 0.11f) else Color.Transparent)
            .combinedClickable(onClickLabel = "Play", onLongClickLabel = "More actions", onClick = onPlay, onLongClick = { menu = true })
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (track.discTotal > 1) "%02d–%02d".format(track.disc, track.number) else "%02d".format(track.number),
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = if (current) scheme.primary else scheme.onSurfaceVariant,
            modifier = Modifier.widthIn(min = 34.dp),
        )
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(
                track.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (current) scheme.primary else scheme.onSurface,
            )
            val meta = buildList {
                if (showAlbum || track.artist != track.albumArtist) add(track.artist)
                if (showAlbum) add(track.album)
                add("${track.bits} bit / ${khz(track.sampleRate)} kHz")
            }.filter { it.isNotEmpty() }.joinToString("  ·  ")
            Text(meta, style = MaterialTheme.typography.bodySmall.tabular(), color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (favorite) Icon(Icons.Filled.Star, "Favorite", tint = scheme.primary, modifier = Modifier.size(16.dp))
        Text(time(track.duration), style = MaterialTheme.typography.bodySmall.tabular(), color = scheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp))
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More track actions", tint = scheme.onSurfaceVariant) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Play next") }, onClick = { menu = false; model.playNext(track) })
                DropdownMenuItem(text = { Text("Add to queue") }, onClick = { menu = false; model.append(listOf(track)) })
                DropdownMenuItem(text = { Text(if (favorite) "Remove from favorites" else "Favorite") }, onClick = { menu = false; model.toggleFavorite(track) })
                if (showAlbum) DropdownMenuItem(text = { Text("View album") }, onClick = { menu = false; model.open(Screen.AlbumPage(track.albumKey)) })
            }
        }
    }
}

/** Active filter summary pill with one-tap clear button, matching FLACker for Linux. */
@Composable
fun ActiveFilterBar(filter: Filter, onOpenFilters: () -> Unit, onClear: () -> Unit, modifier: Modifier = Modifier) {
    if (!filter.active) return
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            shape = CircleShape,
            modifier = Modifier.clip(CircleShape).clickable(onClick = onOpenFilters),
        ) {
            Row(Modifier.padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(filter.summary(), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "Clear filters",
                    modifier = Modifier
                        .padding(start = 6.dp)
                        .size(18.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onClear)
                        .padding(2.dp),
                )
            }
        }
    }
}

/**
 * Floating editorial deck bar matching FLACker for Linux `.deck`:
 * - Zero polling when paused (updates strictly on playback events)
 * - Swipe horizontally to skip Next / Previous
 * - Optional favorite toggle on wide layouts
 */
@Composable
fun MiniPlayer(
    model: AppModel,
    track: Track,
    playing: Boolean,
    durationMs: Long,
    positionRevision: Int,
    favorite: Boolean,
    wide: Boolean,
    modifier: Modifier = Modifier,
    coverModifier: Modifier = Modifier,
) {
    var position by remember(track.uri, positionRevision) { mutableLongStateOf(model.position()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Zero idle polling: only schedule periodic updates while actively playing.
    LaunchedEffect(playing, track.uri, positionRevision) {
        position = model.position()
        if (!playing) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                position = model.position()
                delay(350)
            }
        }
    }

    var dragAccum by remember { mutableFloatStateOf(0f) }
    val deckColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f)
    Surface(
        color = deckColor,
        shape = RoundedCornerShape(18.dp),
        tonalElevation = 3.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        modifier = modifier
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .fillMaxWidth()
            .pointerInput(track.uri) {
                detectHorizontalDragGestures(
                    onDragStart = { dragAccum = 0f },
                    onHorizontalDrag = { _, dragAmount -> dragAccum += dragAmount },
                    onDragEnd = {
                        when {
                            dragAccum < -90f -> model.next()
                            dragAccum > 90f -> model.previous()
                        }
                        dragAccum = 0f
                    },
                    onDragCancel = { dragAccum = 0f },
                )
            },
    ) {
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = "Open the player") { model.open(Screen.Now, CoverOrigin.MINI_PLAYER) }
                    .padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Sleeve(
                    model = model,
                    track = track,
                    modifier = Modifier.size(44.dp).then(coverModifier),
                    corner = 3.dp,
                    elevation = 4.dp,
                    squareSlot = true,
                )
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(track.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.byline, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (wide) {
                        Text(track.quality, style = MaterialTheme.typography.labelSmall.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (wide) {
                    IconButton(onClick = { model.toggleFavorite(track) }) {
                        Icon(
                            if (favorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                            if (favorite) "Remove from favorites" else "Favorite",
                            tint = if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = model::toggle) {
                    Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "Pause" else "Play")
                }
                IconButton(onClick = { model.next() }) { Icon(Icons.Filled.SkipNext, "Next track") }
            }
            LinearProgressIndicator(
                progress = { if (durationMs > 0) (position.toFloat() / durationMs).coerceIn(0f, 1f) else 0f },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 6.dp).height(2.dp).clip(RoundedCornerShape(2.dp)),
                color = MaterialTheme.colorScheme.onSurface,
                trackColor = MaterialTheme.colorScheme.outlineVariant,
                drawStopIndicator = {},
                gapSize = 0.dp,
            )
        }
    }
}

@Composable
fun SectionHeading(title: String, subtitle: String, modifier: Modifier = Modifier, actions: @Composable () -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineLarge)
            if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) { actions() }
    }
}

@Composable
fun EmptyState(title: String, body: String, icon: androidx.compose.ui.graphics.vector.ImageVector = Icons.Filled.Album, action: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(72.dp))
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null) { Spacer(Modifier.height(20.dp)); action() }
    }
}

@Composable
fun Spacer8() = Spacer(Modifier.width(8.dp))
