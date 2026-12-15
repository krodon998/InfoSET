package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.layer.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.unit.*
import me.rerere.rikkahub.ui.pages.software.visual.Infoset

internal class OrbitBounds {
    var coordinates: LayoutCoordinates? = null

    fun rect(): Rect? {
        val layout = coordinates?.takeIf { it.isAttached } ?: return null
        val at = layout.localToScreen(Offset.Zero).takeIf { it.isSpecified } ?: return null
        return Rect(at, layout.size.toSize())
    }
}

internal fun Modifier.orbitBounds(bounds: OrbitBounds) = onGloballyPositioned {
    bounds.coordinates = it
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
    delete: OrbitAction,
    dismiss: () -> Unit,
    contact: OrbitContact?,
) {
    val host = LocalOrbitHost.current ?: return
    val bounds = LocalOrbitBubble.current
    val current by
        rememberUpdatedState(listOf(core) + satellites.sortedBy { it.effect.ordinal } + delete)
    val close by rememberUpdatedState(dismiss)
    val overlay: @Composable (GraphicsLayer, Boolean) -> Unit =
        remember(host, contact, bounds) {
            { page, still -> OrbitInteraction(current, { close() }, contact, bounds, page, still) }
        }
    DisposableEffect(host, overlay) {
        host.content = overlay
        onDispose { if (host.content === overlay) host.content = null }
    }
}
