package me.rerere.rikkahub.ui.components.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.IconButton
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import me.rerere.rikkahub.data.datastore.GlassLab
import me.rerere.rikkahub.ui.components.ai.GlassSurface
import me.rerere.rikkahub.ui.components.ai.chatSurfaceGlass
import me.rerere.rikkahub.ui.pages.software.visual.Infoset

@Composable
internal fun noticeLens(source: HazeState?): Modifier {
    val shape = RoundedCornerShape(24.dp)
    val base = MaterialTheme.colorScheme.surface
    val env = Infoset.env
    val optics = source != null && Build.VERSION.SDK_INT >= 33 && !env.lowGpu && !env.thermalSevere
    val lens = if (optics) Modifier.chatSurfaceGlass(checkNotNull(source), base, shape,
        GlassSurface.Lens, remember { GlassLab().resolve(GlassSurface.Lens).copy(blur = 14f, tint = .19f, displacement = 4f, dispersion = .025f).bounded() }) else Modifier
    return lens.background(Brush.verticalGradient(listOf(
        base.copy(alpha = if (optics) .68f else .99f),
        base.copy(alpha = if (optics) .56f else .97f))), shape)
        .border(.8.dp, Brush.linearGradient(listOf(Color.White.copy(.84f), base.copy(.2f),
            MaterialTheme.colorScheme.primary.copy(.32f))), shape)
}

@Composable
internal fun GlassNotice(state: SnackbarHostState, source: HazeState?, modifier: Modifier = Modifier,
                        card: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    SnackbarHost(state, modifier.navigationBarsPadding().padding(bottom = 12.dp)) { data ->
        Row(card.padding(horizontal = 16.dp).widthIn(max = 340.dp).then(noticeLens(source))
            .heightIn(min = 40.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(data.visuals.message, Modifier.weight(1f, fill = false).padding(vertical = 9.dp),
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
            data.visuals.actionLabel?.let { label ->
                TextButton(onClick = { data.performAction() }) { Text(label, color = colors.primary) }
            }
            if (data.visuals.withDismissAction) IconButton(onClick = { data.dismiss() },
                modifier = Modifier.semantics { contentDescription = "关闭提示" }) { Text("×", color = colors.onSurface) }
        }
    }
}
