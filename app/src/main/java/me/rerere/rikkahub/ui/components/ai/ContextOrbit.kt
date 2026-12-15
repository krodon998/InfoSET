package me.rerere.rikkahub.ui.components.ai

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.rememberAmbientSeconds

@Composable
internal fun CompressionShortcut(fraction: Float?, expanded: Boolean, onToggle: () -> Unit) {
    IconButton(
        onClick = onToggle,
        modifier =
            Modifier.testTag("chat.compression.toggle").semantics {
                contentDescription = if (expanded) "收起压缩历史" else "压缩历史"
            },
    ) {
        ContextOrbit(fraction, false, Modifier.size(36.dp))
    }
}

@Composable
internal fun ContextOrbit(fraction: Float?, compressing: Boolean, modifier: Modifier) {
    val env = Infoset.env
    val still = !compressing || env.lowGpu || env.reducedMotion || env.thermalSevere || !env.active
    val time = rememberAmbientSeconds(paused = still)
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    val image = rememberPearl(still, !compressing)
    Canvas(modifier) {
        pearl(pearlPhase(time.value, 0f, 0f, 0f, still), 0f, image, tint, tiny = !compressing)
        if (!compressing && fraction != null && fraction.isFinite()) {
            val r = size.minDimension * .464f
            drawArc(
                tint,
                -90f,
                360f * fraction.coerceIn(0f, 1f),
                false,
                center - Offset(r, r),
                Size(2 * r, 2 * r),
                alpha = .66f,
                style = Stroke(.93.dp.toPx(), cap = StrokeCap.Round),
            )
        }
    }
}
