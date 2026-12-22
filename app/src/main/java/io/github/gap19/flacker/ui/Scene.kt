package io.github.gap19.flacker.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.gap19.flacker.AppModel
import io.github.gap19.flacker.library.ArtEntry
import io.github.gap19.flacker.library.Covers
import io.github.gap19.flacker.library.Track
import io.github.gap19.flacker.playback.AudioMeter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.roundToInt

/** Smooth monotonic flight curve tuned for 120–144 Hz, matching Linux `smooth_flight`. */
val SmoothFlightEasing = CubicBezierEasing(0.18f, 0.90f, 0.28f, 1.0f)

private val HairlineBorder = Color(0x38808F94)
private val GlassBackground = Color(0xB8091418)
private val GlassBorder = Color(0x16FFFFFF)

/**
 * Editorial record sleeve matching FLACker for Linux `Sleeve`:
 * - Frame-0 thumbnail seeding (no placeholder flash when opening hero views)
 * - Intrinsic aspect ratio preservation (digipaks / box sets keep real proportions)
 * - Hairline edge border so pure-black and pure-white covers stay legible on both themes
 * - Content-hash deduplicated crossfade (no redundant flicker within the same album)
 * - Subtle press lift and resting tilt angle (e.g., `-3f` on the Featured album strip)
 */
@Composable
fun Sleeve(
    model: AppModel,
    track: Track?,
    modifier: Modifier = Modifier,
    size: Int = Covers.THUMB,
    corner: Dp = 3.dp,
    elevation: Dp = 8.dp,
    restDegrees: Float = 0f,
    squareSlot: Boolean = false,
    interactionSource: InteractionSource? = null,
) {
    val coverTrack = remember(track?.uri, model) { model.coverTrack(track) }
    val prefer = model.covers.preferEmbedded
    var entry by remember(coverTrack?.uri, size, prefer) {
        mutableStateOf(coverTrack?.let { model.covers.seed(it, size) })
    }
    LaunchedEffect(coverTrack?.uri, size, prefer) {
        if (coverTrack == null) {
            entry = null
            return@LaunchedEffect
        }
        val current = entry
        if (current == null || current.size < size) {
            val loaded = model.covers.loadEntry(coverTrack, size)
            if (loaded != null) entry = loaded
        }
    }

    val pressed = if (interactionSource != null) {
        val isPressed by interactionSource.collectIsPressedAsState()
        isPressed
    } else false
    val lift by animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.72f),
        label = "sleeveLift",
    )

    val shape = RoundedCornerShape(corner)
    val aspect = entry?.bitmap?.let { bmp ->
        if (bmp.width > 0 && bmp.height > 0) (bmp.width.toFloat() / bmp.height.toFloat()).coerceIn(0.65f, 1.55f) else 1f
    } ?: 1f

    // Group crossfade by content hash so intra-album track switches never flash or crossfade.
    val displayHash = entry?.hash ?: ""
    Layout(
        modifier = modifier,
        content = {
            Box(
                Modifier
                    .graphicsLayer {
                        rotationZ = restDegrees
                        val s = 1f + lift * 0.025f
                        scaleX = s
                        scaleY = s
                        translationY = (-lift * 4f).dp.toPx()
                    }
                    .let { m ->
                        if (entry != null && elevation > 0.dp) m.shadow(elevation + (lift * 4f).dp, shape, clip = false)
                        else m
                    }
                    .clip(shape)
                    .background(
                        if (entry != null) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerHighest,
                    )
                    .then(if (entry != null) Modifier.border(1.dp, HairlineBorder, shape) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                val currentEntry = entry
                if (currentEntry != null) {
                    Crossfade(
                        targetState = displayHash to currentEntry,
                        animationSpec = tween(durationMillis = 180),
                        label = "sleeveCrossfade",
                    ) { (_, art: ArtEntry) ->
                        Image(
                            bitmap = art.image,
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            filterQuality = FilterQuality.Medium,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                } else {
                    Icon(
                        Icons.Filled.Album,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }
        },
    ) { measurables, constraints ->
        if (squareSlot) {
            val side = when {
                constraints.hasBoundedWidth && constraints.hasBoundedHeight -> minOf(constraints.maxWidth, constraints.maxHeight)
                constraints.hasBoundedWidth -> constraints.maxWidth
                constraints.hasBoundedHeight -> constraints.maxHeight
                else -> 320
            }.coerceAtLeast(1)
            val iw = minOf(side, (side * aspect).roundToInt()).coerceAtLeast(1)
            val ih = (iw / aspect).roundToInt().coerceIn(1, side)
            val placeable = measurables.first().measure(Constraints.fixed(iw, ih))
            layout(side, side) {
                placeable.placeRelative((side - iw) / 2, (side - ih) / 2)
            }
        } else {
            val maxW = when {
                constraints.hasBoundedWidth -> constraints.maxWidth
                constraints.hasBoundedHeight -> (constraints.maxHeight * aspect).roundToInt()
                else -> 320
            }.coerceAtLeast(1)
            val maxH = if (constraints.hasBoundedHeight) {
                constraints.maxHeight.coerceAtLeast(1)
            } else {
                (maxW / aspect).roundToInt().coerceAtLeast(1)
            }
            val iw = minOf(maxW, (maxH * aspect).roundToInt()).coerceAtLeast(1)
            val ih = (iw / aspect).roundToInt().coerceIn(1, maxH)
            val placeable = measurables.first().measure(Constraints.fixed(iw, ih))
            val outW = iw.coerceIn(constraints.minWidth.coerceAtMost(maxW), maxW)
            val outH = ih.coerceIn(constraints.minHeight.coerceAtMost(maxH), maxH)
            layout(outW, outH) {
                placeable.placeRelative((outW - iw) / 2, (outH - ih) / 2)
            }
        }
    }
}

/**
 * Zero-GPU-blur atmospheric stage matching FLACker for Linux `Stage`.
 * Blits the off-thread 128 px pre-blurred backdrop with dual directional darkening gradients,
 * keeping 120–144 Hz scrolling/animations fast and giving identical visuals from API 27 to API 36+.
 */
@Composable
fun ArtworkStage(
    model: AppModel,
    track: Track?,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(0.dp),
    content: @Composable BoxScope.() -> Unit,
) {
    val coverTrack = remember(track?.uri, model) { model.coverTrack(track) }
    val prefer = model.covers.preferEmbedded
    var entry by remember(coverTrack?.uri, prefer) {
        mutableStateOf(coverTrack?.let { model.covers.seed(it, Covers.THUMB) })
    }
    LaunchedEffect(coverTrack?.uri, prefer) {
        if (coverTrack == null) {
            entry = null
            return@LaunchedEffect
        }
        if (entry == null) entry = model.covers.loadEntry(coverTrack, Covers.THUMB)
    }

    Box(modifier.clip(shape).background(Color(0xFF0E1112))) {
        val backdrop = entry?.backdrop
        if (backdrop != null) {
            Image(
                bitmap = backdrop,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.Low,
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        scaleX = 1.14f
                        scaleY = 1.14f
                    },
            )
        }
        Box(
            Modifier.matchParentSize().drawWithCache {
                val diag = Brush.linearGradient(
                    0.0f to Color(0xE8050809),
                    0.55f to Color(0xA3050809),
                    1.0f to Color(0x3B050809),
                    start = Offset.Zero,
                    end = Offset(size.width, size.height * 0.35f),
                )
                val bottom = Brush.verticalGradient(
                    0.30f to Color.Transparent,
                    1.0f to Color(0x94050708),
                )
                onDrawBehind {
                    drawRect(diag)
                    drawRect(bottom)
                }
            },
        )
        MaterialTheme(colorScheme = StageColorScheme) {
            Box(Modifier.matchParentSize(), content = content)
        }
    }
}

/** Dark translucent glass container used inside `ArtworkStage` on both Light and Dark themes. */
@Composable
fun DarkGlassPanel(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(18.dp),
    content: @Composable BoxScope.() -> Unit,
) {
    MaterialTheme(colorScheme = StageColorScheme) {
        Surface(
            color = GlassBackground,
            shape = shape,
            border = BorderStroke(1.dp, GlassBorder),
            contentColor = StageColorScheme.onSurface,
            modifier = modifier,
        ) {
            Box(content = content)
        }
    }
}

/**
 * 32-segment stereo Peak & RMS meter (`-60..0 dBFS`) with 600 ms peak-hold and ballistic decay.
 * Runs `withFrameNanos` only while playing or decaying back to zero (zero idle wakeups).
 */
@Composable
fun StereoMeter(playing: Boolean, modifier: Modifier = Modifier) {
    var display by remember { mutableStateOf(FloatArray(4)) }
    var holds by remember { mutableStateOf(FloatArray(2)) }
    var holdAtNs by remember { mutableStateOf(LongArray(2)) }

    LaunchedEffect(playing) {
        var prevNs = 0L
        while (true) {
            val active = withFrameNanos { now ->
                val dt = if (prevNs == 0L) 0.016f else ((now - prevNs) * 1e-9f).coerceIn(0.0005f, 0.05f)
                prevNs = now
                val target = if (playing) AudioMeter.read() else FloatArray(4)
                val decay = exp(-dt * 8.0f)
                val cur = display.copyOf()
                var any = false
                for (i in 0 until 4) {
                    cur[i] = if (target[i] >= cur[i]) target[i] else cur[i] * decay
                    if (cur[i] < 0.0005f) cur[i] = 0f else any = true
                }
                val h = holds.copyOf()
                val ha = holdAtNs.copyOf()
                for (c in 0 until 2) {
                    if (cur[c] >= h[c]) {
                        h[c] = cur[c]
                        ha[c] = now
                        if (h[c] > 0f) any = true
                    } else if (now - ha[c] > 600_000_000L) {
                        h[c] *= exp(-dt * 6.0f)
                        if (h[c] < 0.0005f) h[c] = 0f else any = true
                    } else if (h[c] > 0f) {
                        any = true
                    }
                }
                display = cur
                holds = h
                holdAtNs = ha
                playing || any
            }
            if (!active) break
        }
    }

    val teal = Color(0xFF73C4C7)
    val amber = Color(0xFFE69E5C)
    val idle = Color(0x28AEBCBF)
    val labelColor = Color(0xEBC2D4D9)

    ColumnMeter(display, holds, teal, amber, idle, labelColor, modifier)
}

@Composable
private fun ColumnMeter(
    values: FloatArray,
    holds: FloatArray,
    teal: Color,
    amber: Color,
    idle: Color,
    labelColor: Color,
    modifier: Modifier,
) {
    androidx.compose.foundation.layout.Column(modifier.fillMaxWidth()) {
        for (c in 0 until 2) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (c == 0) "L" else "R",
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = labelColor,
                    modifier = Modifier.width(18.dp),
                )
                Canvas(Modifier.weight(1f).height(12.dp)) {
                    val segments = 32
                    val gap = 2.dp.toPx()
                    val segW = ((size.width - gap * (segments - 1)) / segments).coerceAtLeast(1f)
                    val rmsDb = 20.0 * log10(values[c + 2].toDouble().coerceAtLeast(0.000001))
                    val peakDb = 20.0 * log10(values[c].toDouble().coerceAtLeast(0.000001))
                    val holdDb = 20.0 * log10(holds[c].toDouble().coerceAtLeast(0.000001))
                    val step = 60.0 / segments
                    for (seg in 0 until segments) {
                        val threshold = -60.0 + seg * step
                        val on = rmsDb >= threshold
                        val peakHit = peakDb >= threshold && peakDb < threshold + step
                        val holdHit = holds[c] > 0.001f && holdDb >= threshold && holdDb < threshold + step
                        val color = when {
                            on || peakHit || holdHit -> if (seg > 28) amber else teal
                            else -> idle
                        }
                        drawRoundRect(
                            color = color,
                            topLeft = Offset(seg * (segW + gap), 0f),
                            size = Size(segW, size.height),
                            cornerRadius = CornerRadius(1.5.dp.toPx()),
                        )
                    }
                }
            }
        }
    }
}

/** Discreet touch fast-scroller with a floating section badge for large album/artist grids. */
@Composable
fun BoxScope.GridFastScroller(
    state: LazyGridState,
    itemCount: Int,
    headerCount: Int = 0,
    labelFor: (Int) -> String,
) {
    if (itemCount < 24) return
    val scope = rememberCoroutineScope()
    var dragging by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    var trackHeight by remember { mutableFloatStateOf(1f) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val scrolling by remember { derivedStateOf { state.isScrollInProgress } }
    LaunchedEffect(scrolling, dragging) {
        if (scrolling || dragging) visible = true
        else {
            delay(900)
            visible = false
        }
    }
    val alpha by animateFloatAsState(if (visible) 1f else 0f, tween(180), label = "fastGridAlpha")
    val fraction by remember(itemCount, headerCount) {
        derivedStateOf {
            if (dragging) dragFraction
            else {
                val first = (state.firstVisibleItemIndex - headerCount).coerceAtLeast(0)
                val total = (itemCount - 1).coerceAtLeast(1)
                (first.toFloat() / total).coerceIn(0f, 1f)
            }
        }
    }
    val sectionLabel by remember(itemCount, headerCount, labelFor) {
        derivedStateOf {
            val idx = if (dragging) (dragFraction * (itemCount - 1)).roundToInt()
            else (state.firstVisibleItemIndex - headerCount).coerceIn(0, itemCount - 1)
            labelFor(idx.coerceIn(0, itemCount - 1))
        }
    }
    FastScrollerChrome(
        alpha = alpha,
        dragging = dragging,
        fraction = fraction,
        sectionLabel = sectionLabel,
        onTrackHeight = { trackHeight = it.coerceAtLeast(1f) },
        onDragStart = { y ->
            dragging = true
            dragFraction = (y / trackHeight).coerceIn(0f, 1f)
            val target = (dragFraction * (itemCount - 1)).roundToInt() + headerCount
            scope.launch { state.scrollToItem(target.coerceAtLeast(0)) }
        },
        onDragDelta = { dy ->
            dragFraction = (dragFraction + dy / trackHeight).coerceIn(0f, 1f)
            val target = (dragFraction * (itemCount - 1)).roundToInt() + headerCount
            scope.launch { state.scrollToItem(target.coerceAtLeast(0)) }
        },
        onDragEnd = { dragging = false },
    )
}

/** Discreet touch fast-scroller for long track lists. */
@Composable
fun BoxScope.ListFastScroller(
    state: LazyListState,
    itemCount: Int,
    headerCount: Int = 0,
    labelFor: (Int) -> String,
) {
    if (itemCount < 30) return
    val scope = rememberCoroutineScope()
    var dragging by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    var trackHeight by remember { mutableFloatStateOf(1f) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val scrolling by remember { derivedStateOf { state.isScrollInProgress } }
    LaunchedEffect(scrolling, dragging) {
        if (scrolling || dragging) visible = true
        else {
            delay(900)
            visible = false
        }
    }
    val alpha by animateFloatAsState(if (visible) 1f else 0f, tween(180), label = "fastListAlpha")
    val fraction by remember(itemCount, headerCount) {
        derivedStateOf {
            if (dragging) dragFraction
            else {
                val first = (state.firstVisibleItemIndex - headerCount).coerceAtLeast(0)
                val total = (itemCount - 1).coerceAtLeast(1)
                (first.toFloat() / total).coerceIn(0f, 1f)
            }
        }
    }
    val sectionLabel by remember(itemCount, headerCount, labelFor) {
        derivedStateOf {
            val idx = if (dragging) (dragFraction * (itemCount - 1)).roundToInt()
            else (state.firstVisibleItemIndex - headerCount).coerceIn(0, itemCount - 1)
            labelFor(idx.coerceIn(0, itemCount - 1))
        }
    }
    FastScrollerChrome(
        alpha = alpha,
        dragging = dragging,
        fraction = fraction,
        sectionLabel = sectionLabel,
        onTrackHeight = { trackHeight = it.coerceAtLeast(1f) },
        onDragStart = { y ->
            dragging = true
            dragFraction = (y / trackHeight).coerceIn(0f, 1f)
            val target = (dragFraction * (itemCount - 1)).roundToInt() + headerCount
            scope.launch { state.scrollToItem(target.coerceAtLeast(0)) }
        },
        onDragDelta = { dy ->
            dragFraction = (dragFraction + dy / trackHeight).coerceIn(0f, 1f)
            val target = (dragFraction * (itemCount - 1)).roundToInt() + headerCount
            scope.launch { state.scrollToItem(target.coerceAtLeast(0)) }
        },
        onDragEnd = { dragging = false },
    )
}

@Composable
private fun BoxScope.FastScrollerChrome(
    alpha: Float,
    dragging: Boolean,
    fraction: Float,
    sectionLabel: String,
    onTrackHeight: (Float) -> Unit,
    onDragStart: (Float) -> Unit,
    onDragDelta: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val thumbPx = with(LocalDensity.current) { 40.dp.toPx() }
    var measuredHeight by remember { mutableLongStateOf(1L) }
    val maxOffset = (measuredHeight.toFloat() - thumbPx).coerceAtLeast(0f)
    val yOffset = (fraction * maxOffset).roundToInt()

    Box(
        Modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .padding(vertical = 12.dp, horizontal = 2.dp)
            .width(24.dp)
            .alpha(alpha)
            .onSizeChanged {
                measuredHeight = it.height.toLong()
                onTrackHeight(it.height.toFloat())
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { offset -> onDragStart(offset.y) },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        onDragDelta(dragAmount)
                    },
                    onDragEnd = onDragEnd,
                    onDragCancel = onDragEnd,
                )
            },
    ) {
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .graphicsLayer { translationY = yOffset.toFloat() }
                .padding(end = 2.dp)
                .width(if (dragging) 6.dp else 4.dp)
                .height(40.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(
                    if (dragging) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                ),
        )
    }
    if (dragging && sectionLabel.isNotBlank()) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            shape = RoundedCornerShape(14.dp),
            shadowElevation = 6.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 36.dp, top = 12.dp)
                .graphicsLayer { translationY = yOffset.toFloat().coerceAtMost(maxOffset) },
        ) {
            Text(
                sectionLabel,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
}
