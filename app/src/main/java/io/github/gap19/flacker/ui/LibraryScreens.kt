package io.github.gap19.flacker.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.gap19.flacker.AppModel
import io.github.gap19.flacker.CoverOrigin
import io.github.gap19.flacker.PlayerState
import io.github.gap19.flacker.Screen
import io.github.gap19.flacker.data.Filter
import io.github.gap19.flacker.data.Settings
import io.github.gap19.flacker.library.Album
import io.github.gap19.flacker.library.Track
import io.github.gap19.flacker.library.count
import io.github.gap19.flacker.library.time
import java.util.Locale

private fun coverCellSize(coverSize: Int) = when (coverSize) {
    0 -> 122.dp
    2 -> 196.dp
    else -> 154.dp
}

private fun sectionBadge(album: Album, sort: Int): String = when (sort) {
    1 -> album.title.trimStart { !it.isLetterOrDigit() }.firstOrNull()?.uppercaseChar()?.toString().orEmpty()
    2 -> album.year.ifEmpty { "—" }
    3 -> album.originalYear.ifEmpty { "—" }
    else -> album.artist.trimStart { !it.isLetterOrDigit() }.firstOrNull()?.uppercaseChar()?.toString().orEmpty()
}

@Composable
fun AlbumsScreen(
    model: AppModel,
    settings: Settings,
    player: PlayerState,
    albums: List<Album>,
    artist: String? = null,
    bottom: PaddingValues,
    sharedCoverModifier: @Composable (albumKey: String, origin: CoverOrigin) -> Modifier = { _, _ -> Modifier },
) {
    val state = rememberLazyGridState()
    var filters by remember { mutableStateOf(false) }
    val all by model.albums.collectAsState()
    val scan by model.scan.collectAsState()
    val loading by model.loading.collectAsState()
    val query by model.query.collectAsState()
    val hours = remember(all) { all.sumOf { it.duration } / 3600.0 }
    val current = player.current?.let { t -> all.firstOrNull { it.key == t.albumKey } }
    val headerCount = (if (artist == null && current != null) 1 else 0) + 1 + (if (settings.filter.active) 1 else 0)

    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(coverCellSize(settings.coverSize)),
            state = state,
            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = bottom.calculateBottomPadding() + 14.dp),
        ) {
            if (artist == null && current != null) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "feature") {
                    Feature(
                        model = model,
                        album = current,
                        coverModifier = sharedCoverModifier(current.key, CoverOrigin.FEATURE),
                    )
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }, key = "heading") {
                val subtitle = if (loading) "" else if (artist == null) {
                    val h = if (hours < 1) "${(hours * 60).toInt()} min of music" else "%.1f hours of music".format(Locale.ROOT, hours)
                    "${albums.size} of ${count(all.size, "album", "albums")}  ·  $h"
                } else "${count(albums.size, "album", "albums")}  ·  ${time(albums.sumOf { it.duration })}"
                SectionHeading(artist?.ifEmpty { "Unknown artist" } ?: "Collection", subtitle, Modifier.padding(start = 4.dp)) {
                    FilledTonalIconButton(onClick = model::randomAlbum) {
                        Icon(Icons.Filled.Shuffle, "Play a random album from this selection, in order")
                    }
                    FilterIconButton(active = settings.filter.active) { filters = true }
                }
            }
            if (settings.filter.active) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "active-filters") {
                    ActiveFilterBar(
                        filter = settings.filter,
                        onOpenFilters = { filters = true },
                        onClear = { model.setFilter(Filter()) },
                    )
                }
            }
            if (albums.isEmpty() && !loading) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    EmptyState(
                        if (scan.running) "Setting up the shelf" else "No albums found",
                        if (settings.filter.active || query.isNotEmpty()) "Change the search or clear the filters." else "Choose your music folder in Preferences.",
                    )
                }
            }
            items(albums, key = { it.key }) { a ->
                AlbumTile(
                    model = model,
                    album = a,
                    coverModifier = sharedCoverModifier(a.key, CoverOrigin.GRID),
                ) {
                    model.open(Screen.AlbumPage(a.key), CoverOrigin.GRID)
                }
            }
        }
        GridFastScroller(state, albums.size, headerCount) { i -> sectionBadge(albums[i], settings.filter.sort) }
    }
    if (filters) FilterSheet(model, settings.filter) { filters = false }
}

/** Featured playing album strip rendered as an atmospheric `ArtworkStage` with a tilted `-3°` sleeve. */
@Composable
private fun Feature(
    model: AppModel,
    album: Album,
    modifier: Modifier = Modifier,
    coverModifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(20.dp)
    ArtworkStage(
        model = model,
        track = album.coverOrNull,
        shape = shape,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 6.dp)
            .clip(shape)
            .clickable(interactionSource = interaction, indication = androidx.compose.material3.ripple()) {
                model.open(Screen.AlbumPage(album.key), CoverOrigin.FEATURE)
            },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Sleeve(
                model = model,
                track = album.coverOrNull,
                modifier = Modifier.size(72.dp).then(coverModifier),
                corner = 3.dp,
                elevation = 10.dp,
                restDegrees = -3f,
                squareSlot = true,
                interactionSource = interaction,
            )
            Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                Text(
                    album.artist,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFFD1DDDF),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    album.title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color(0xFFF5F8F8),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Surface(
                color = Color(0x26FFFFFF),
                contentColor = Color(0xFFF5F8F8),
                shape = CircleShape,
                border = BorderStroke(1.dp, Color(0x24FFFFFF)),
                modifier = Modifier.clip(CircleShape).clickable {
                    model.open(Screen.AlbumPage(album.key), CoverOrigin.FEATURE)
                },
            ) {
                Text(
                    "Explore",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
fun ArtistsScreen(model: AppModel, settings: Settings, albums: List<Album>, query: String, bottom: PaddingValues) {
    val loading by model.loading.collectAsState()
    var filters by remember { mutableStateOf(false) }
    val terms = remember(query) { query.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotEmpty() } }
    val artists = remember(albums, settings.filter, settings.favorites, terms) {
        val active = settings.filter.active
        albums
            .filter { a -> !active || a.tracks.any { settings.filter.accepts(it, settings.favorites) } }
            .groupBy { it.artist }
            .filterKeys { name ->
                val lower = name.lowercase(Locale.ROOT)
                terms.all { it in lower }
            }
            .map { (name, list) -> Triple(name, list.size, list.first().coverOrNull) }
            .sortedBy { it.first.trimStart { c -> !c.isLetterOrDigit() }.lowercase(Locale.ROOT) }
    }
    val state = rememberLazyGridState()
    val headerCount = 1 + (if (settings.filter.active) 1 else 0)
    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(180.dp),
            state = state,
            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = bottom.calculateBottomPadding() + 14.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "heading") {
                SectionHeading("Artists", if (loading) "" else "${count(artists.size, "artist", "artists")} in your collection") {
                    FilterIconButton(active = settings.filter.active) { filters = true }
                }
            }
            if (settings.filter.active) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "active-filters") {
                    ActiveFilterBar(
                        filter = settings.filter,
                        onOpenFilters = { filters = true },
                        onClear = { model.setFilter(Filter()) },
                    )
                }
            }
            if (artists.isEmpty() && !loading) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    EmptyState("No artists found", "Change the search or clear the filters.")
                }
            }
            items(artists, key = { it.first }) { (name, n, cover) ->
                ArtistCard(model, name, n, cover) { model.open(Screen.Artist(name)) }
            }
        }
        GridFastScroller(state, artists.size, headerCount) { i ->
            artists[i].first.trimStart { !it.isLetterOrDigit() }.firstOrNull()?.uppercaseChar()?.toString().orEmpty()
        }
    }
    if (filters) FilterSheet(model, settings.filter) { filters = false }
}

@Composable
fun TracksScreen(model: AppModel, settings: Settings, player: PlayerState, tracks: List<Track>, favorites: Boolean, bottom: PaddingValues) {
    var filters by remember { mutableStateOf(false) }
    val query by model.query.collectAsState()
    val loading by model.loading.collectAsState()
    val state = rememberLazyListState()
    val keyed = remember(tracks) {
        val seen = HashMap<String, Int>()
        tracks.map { t ->
            val occ = (seen[t.uri] ?: 0) + 1
            seen[t.uri] = occ
            "${t.uri}#$occ" to t
        }
    }
    val headerCount = 1 + (if (settings.filter.active) 1 else 0)
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = state, contentPadding = PaddingValues(bottom = bottom.calculateBottomPadding() + 14.dp)) {
            item(key = "heading") {
                SectionHeading(
                    if (favorites) "Favorites" else "All tracks",
                    if (loading) "" else count(tracks.size, "track", "tracks"),
                ) {
                    if (tracks.isNotEmpty()) FilledTonalButton(onClick = { model.play(tracks) }) {
                        Icon(Icons.Filled.PlayArrow, null); Text("Play", Modifier.padding(start = 6.dp))
                    }
                    FilterIconButton(active = settings.filter.active) { filters = true }
                }
            }
            if (settings.filter.active) {
                item(key = "active-filters") {
                    ActiveFilterBar(
                        filter = settings.filter,
                        onOpenFilters = { filters = true },
                        onClear = { model.setFilter(Filter()) },
                    )
                }
            }
            if (tracks.isEmpty() && !loading) item {
                if (favorites && query.isEmpty() && !settings.filter.active) {
                    EmptyState("No favorites yet", "Use the star in the player or a track's ⋮ menu to keep it here.", Icons.Filled.Star)
                } else {
                    EmptyState("No tracks found", "Change the search or the filters.")
                }
            }
            itemsIndexed(keyed, key = { _, pair -> pair.first }) { i, (_, t) ->
                TrackRow(model, t, t.uri in settings.favorites, player.current?.uri == t.uri, true) { model.play(tracks, i) }
            }
        }
        ListFastScroller(state, tracks.size, headerCount) { i ->
            (tracks[i].albumArtist.ifEmpty { tracks[i].artist })
                .trimStart { !it.isLetterOrDigit() }
                .firstOrNull()?.uppercaseChar()?.toString().orEmpty()
        }
    }
    if (filters) FilterSheet(model, settings.filter) { filters = false }
}

@Composable
fun RecentScreen(
    model: AppModel,
    settings: Settings,
    bottom: PaddingValues,
    sharedCoverModifier: @Composable (albumKey: String, origin: CoverOrigin) -> Modifier = { _, _ -> Modifier },
) {
    val history by model.history.collectAsState()
    val all by model.albums.collectAsState()
    val recent = remember(history, all) { model.recentAlbums() }
    val state = rememberLazyGridState()
    LazyVerticalGrid(
        columns = GridCells.Adaptive(coverCellSize(settings.coverSize)),
        state = state,
        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = bottom.calculateBottomPadding() + 14.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "heading") {
            SectionHeading("Recently played", "History stays on this device", Modifier.padding(start = 4.dp)) {
                if (history.isNotEmpty()) {
                    FilledTonalIconButton(onClick = model::clearHistory) {
                        Icon(Icons.Filled.DeleteSweep, "Clear local history")
                    }
                }
            }
        }
        if (!settings.history) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                EmptyState(
                    "History is off",
                    "Turn on local history to remember albums you listen to. Nothing ever leaves this device.",
                    Icons.Filled.History,
                ) {
                    FilledTonalButton(onClick = { model.update { it.copy(history = true) } }) {
                        Text("Turn on local history")
                    }
                }
            }
        } else if (recent.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                EmptyState(
                    "Nothing played yet",
                    "Albums you listen to for 30 seconds (or half the track) appear here.",
                    Icons.Filled.History,
                )
            }
        } else {
            items(recent, key = { it.key }) { a ->
                AlbumTile(
                    model = model,
                    album = a,
                    coverModifier = sharedCoverModifier(a.key, CoverOrigin.GRID),
                ) {
                    model.open(Screen.AlbumPage(a.key), CoverOrigin.GRID)
                }
            }
        }
    }
}

@Composable
private fun FilterIconButton(active: Boolean, onClick: () -> Unit) {
    FilledTonalIconButton(
        onClick = onClick,
        colors = if (active) IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ) else IconButtonDefaults.filledTonalIconButtonColors(),
    ) { Icon(Icons.Filled.FilterList, "Filter and sort") }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilterSheet(model: AppModel, filter: Filter, close: () -> Unit) {
    val catalog by model.catalog.collectAsState()
    val genres = catalog.genres
    val years = catalog.years
    var f by remember {
        mutableStateOf(filter.copy(
            genre = filter.genre.takeIf { g -> genres.any { it.equals(g, true) } }.orEmpty(),
            year = filter.year.takeIf { it in years }.orEmpty(),
        ))
    }
    ModalBottomSheet(onDismissRequest = close) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Filter and sort", style = MaterialTheme.typography.headlineMedium)
            Choice("Genre in tags", listOf("All genres") + genres, genres.indexOfFirst { it.equals(f.genre, true) } + 1) {
                f = f.copy(genre = if (it == 0) "" else genres[it - 1])
            }
            Choice("Year", listOf("All years") + years, years.indexOf(f.year) + 1) { f = f.copy(year = if (it == 0) "" else years[it - 1]) }
            Check("Filter by original year", f.originalYear) { f = f.copy(originalYear = it) }
            Choice("Resolution", listOf("All", "High resolution (>16 bit or >48 kHz)", "Up to 16 bit / 48 kHz"), f.quality) { f = f.copy(quality = it) }
            Check("With favorite tracks", f.favorites) { f = f.copy(favorites = it) }
            Choice("Sort albums", listOf("Artist and edition", "Album title", "Edition year", "Original year"), f.sort) { f = f.copy(sort = it) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                OutlinedButton(onClick = { model.setFilter(Filter()); close() }) { Text("Clear filters") }
                FilledTonalButton(onClick = { model.setFilter(f); close() }) { Text("Apply") }
            }
        }
    }
}

@Composable
private fun Choice(label: String, options: List<String>, selected: Int, pick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
                Text(options.getOrElse(selected) { options.first() }, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEachIndexed { i, o -> DropdownMenuItem(text = { Text(o) }, onClick = { open = false; pick(i) }) }
            }
        }
    }
}

@Composable
private fun Check(label: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = value, role = Role.Checkbox, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = value, onCheckedChange = null, modifier = Modifier.padding(12.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}
