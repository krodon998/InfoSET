package me.rerere.rikkahub.ui.pages.software

import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import me.rerere.rikkahub.ui.pages.software.universe.FolioRule
import me.rerere.rikkahub.ui.pages.software.visual.DayPalette
import me.rerere.rikkahub.ui.pages.software.visual.NightPalette

/** Only plain material prompts opt into this treatment. Keep each caller's scrolling and window policy. */
@Composable
internal fun SoftwareAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    containerColor: Color = AlertDialogDefaults.containerColor,
    properties: DialogProperties = DialogProperties(),
) {
    if (!LocalSoftwareSurface.current) {
        AlertDialog(
            onDismissRequest = onDismissRequest,
            confirmButton = confirmButton,
            modifier = modifier,
            dismissButton = dismissButton,
            icon = icon,
            title = title,
            text = text,
            containerColor = containerColor,
            properties = properties,
        )
        return
    }
    val env = Infoset.env
    val still = env.lowGpu || env.reducedMotion || env.thermalSevere || systemReducedMotion()
    val p = if (MaterialTheme.colorScheme.surface.luminance() < .4f) NightPalette else DayPalette
    val edge = CutCornerShape(topEnd = 12.dp, bottomStart = 4.dp)
    val polished = Brush.linearGradient(
        0f to p.ice.copy(.83f), .21f to p.line, .62f to p.lineFaint, 1f to p.steel.copy(.66f)
    )
    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier.promptArrival(still).border(.86.dp, polished, edge),
        confirmButton = confirmButton,
        dismissButton = dismissButton,
        icon = icon,
        shape = edge,
        containerColor = p.sheet,
        tonalElevation = 0.dp,
        titleContentColor = p.ink,
        textContentColor = p.ink2,
        title = {
            Column(Modifier.fillMaxWidth().semantics { heading() }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                title()
                FolioRule(palette = p)
            }
        },
        text = text,
        properties = properties,
    )
}
