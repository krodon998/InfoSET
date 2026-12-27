package me.rerere.rikkahub.ui.components.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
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
        GlassSurface.Lens, remember { GlassLab().resolve(GlassSurface.Lens) }) else Modifier
    return lens.background(base.copy(alpha = if (optics) .54f else .96f), shape)
        .border(.8.dp, Brush.linearGradient(listOf(Color.White.copy(.84f), base.copy(.2f),
            MaterialTheme.colorScheme.primary.copy(.32f))), shape)
}

@Composable
internal fun GlassNotice(state: SnackbarHostState, source: HazeState?, modifier: Modifier = Modifier,
                        card: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    SnackbarHost(state, modifier) { data ->
        Snackbar(snackbarData = data, modifier = card.padding(horizontal = 12.dp, vertical = 5.dp)
            .then(noticeLens(source)), shape = RoundedCornerShape(24.dp),
            containerColor = Color.Transparent, contentColor = colors.onSurface,
            actionColor = colors.primary, actionContentColor = colors.primary,
            dismissActionContentColor = colors.onSurfaceVariant)
    }
}
