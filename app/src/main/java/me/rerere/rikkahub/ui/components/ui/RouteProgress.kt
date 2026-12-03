package me.rerere.rikkahub.ui.components.ui

import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface

@Composable
internal fun RouteProgressRing(modifier: Modifier = Modifier) {
    if (LocalSoftwareSurface.current) CircularProgressIndicator(modifier, strokeWidth = 2.dp)
    else CircularWavyProgressIndicator(modifier)
}

@Composable
internal fun RouteProgressLine(
    modifier: Modifier = Modifier,
    progress: (() -> Float)? = null,
    color: Color = ProgressIndicatorDefaults.linearColor,
) {
    if (LocalSoftwareSurface.current) {
        if (progress == null) LinearProgressIndicator(modifier, color = color)
        else LinearProgressIndicator(progress = progress, modifier = modifier, color = color)
    } else {
        if (progress == null) LinearWavyProgressIndicator(modifier, color = color)
        else LinearWavyProgressIndicator(progress = progress, modifier = modifier, color = color)
    }
}
