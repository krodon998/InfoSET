package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.layer.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.*
import me.rerere.rikkahub.ui.pages.software.visual.Infoset

/** The selection and the message use the same animated shape, density and writing direction. */
internal fun Shape.bubblePath(size: Size, direction: LayoutDirection, density: Density) =
    Path().apply { addOutline(createOutline(size, direction, density)) }

internal data class OrbitBubbleFrame(val full: Rect, val visible: Rect)

internal class OrbitBounds(
    val shape: State<Shape>,
    val direction: LayoutDirection,
    val density: Density,
) {
    var source: LayoutCoordinates? = null
    private var overlay: LayoutCoordinates? = null
    var frame by mutableStateOf<OrbitBubbleFrame?>(null)
        private set

    fun track(layer: LayoutCoordinates?) {
        overlay = layer
        if (layer == null) frame = null else refresh()
    }

    fun refresh() {
        // Only the bubble being inspected needs coordinate conversion on scroll or relayout.
        val layer = overlay ?: return
        val bubble = source
        frame = if (!layer.isAttached || bubble == null || !bubble.isAttached) null else {
            val visible = layer.localBoundingBoxOf(bubble, clipBounds = true)
            if (visible.isEmpty) null else OrbitBubbleFrame(
                full = layer.localBoundingBoxOf(bubble, clipBounds = false),
                visible = visible,
            )
        }
    }
}

@Composable
internal fun rememberOrbitBounds(shape: Shape): OrbitBounds {
    val current = rememberUpdatedState(shape)
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    return remember(density, direction) { OrbitBounds(current, direction, density) }
}

// onPlaced at the paint boundary excludes avatar padding. The global callback tracks ancestor moves.
internal fun Modifier.orbitBounds(bounds: OrbitBounds) =
    onPlaced { bounds.source = it }.onGloballyPositioned { bounds.refresh() }

internal class OrbitPreview(val path: Path, val visible: Rect, val framed: Boolean)

@Composable
internal fun rememberOrbitPreview(bounds: OrbitBounds?): OrbitPreview? {
    val frame = bounds?.frame ?: return null
    val shape = bounds.shape.value
    // Cache independently of the lens animation and slot placement. Round the whole message first.
    return remember(bounds, frame, shape) {
        val path = shape.bubblePath(frame.full.size, bounds.direction, bounds.density)
        path.translate(frame.full.topLeft)
        OrbitPreview(path, frame.visible, shape != RectangleShape)
    }
}

internal fun DrawScope.drawOrbitPreview(
    mask: OrbitPreview,
    tint: Color,
    alpha: Float,
    restore: DrawScope.() -> Unit,
) {
    val visible = mask.visible
    clipRect(visible.left, visible.top, visible.right, visible.bottom) {
        clipPath(mask.path) {
            restore()
            // The inside half of the stroke is 0.8 dp. Never outline frameless code or tables.
            if (mask.framed) drawPath(mask.path, tint, alpha = .26f * alpha, style = Stroke(1.6.dp.toPx()))
        }
    }
}

internal val LocalOrbitBubble = staticCompositionLocalOf<OrbitBounds?> { null }

internal class OrbitRegistration {
    var content by mutableStateOf<(@Composable (GraphicsLayer, Boolean) -> Unit)?>(null)
}

internal val LocalOrbitHost = staticCompositionLocalOf<OrbitRegistration?> { null }

/**
 * Keep the press and the overlay in the same Android window. Only record the page while it is being
 * inspected. The overlay is a sibling, never a part of its own refraction source.
 */
@Composable
internal fun OrbitHost(reduced: Boolean, content: @Composable () -> Unit) {
    val host = remember { OrbitRegistration() }
    val env = Infoset.env
    val active = host.content
    val still = reduced || env.reducedMotion || env.thermalSevere || env.lowGpu || !env.active
    val page = rememberGraphicsLayer()
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalOrbitHost provides host) {
            val sampling =
                if (active == null) Modifier
                else
                    Modifier.graphicsLayer {
                            if (!still)
                                renderEffect =
                                    BlurEffect(2.7.dp.toPx(), 2.7.dp.toPx(), TileMode.Clamp)
                        }
                        .drawWithContent {
                            page.record { this@drawWithContent.drawContent() }
                            drawLayer(page)
                        }
            Box(Modifier.fillMaxSize().then(sampling)) { content() }
        }
        active?.invoke(page, still)
    }
}

@Composable
internal fun OrbitMenu(
    core: OrbitAction,
    satellites: List<OrbitAction>,
    delete: OrbitAction? = null,
    dismiss: () -> Unit,
    contact: OrbitContact?,
) {
    val host = LocalOrbitHost.current ?: return
    val bounds = LocalOrbitBubble.current
    val current by
        rememberUpdatedState(listOf(core) + satellites.sortedBy { it.effect.ordinal } + listOfNotNull(delete))
    val close by rememberUpdatedState(dismiss)
    val overlay: @Composable (GraphicsLayer, Boolean) -> Unit =
        remember(host, contact, bounds) {
            { page, still -> OrbitInteraction(current, { close() }, contact, bounds, page, still) }
        }
    DisposableEffect(host, overlay) {
        host.content = overlay
        onDispose {
            bounds?.track(null)
            if (host.content === overlay) host.content = null
        }
    }
}
