package me.rerere.rikkahub.ui.components.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion
import me.rerere.rikkahub.ui.pages.software.visual.GlassPress

@Composable
internal fun SetGlassAction(
    icon: ImageVector, label: String, modifier: Modifier = Modifier, checked: Boolean? = null,
    enabled: Boolean = true, holdLabel: String? = null, hold: (() -> Unit)? = null,
    click: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val still = systemReducedMotion()
    val shape = RoundedCornerShape(21.dp)
    val color by animateColorAsState(
        when {
            !enabled -> c.onSurface.copy(alpha = .38f)
            checked == false -> c.onSurfaceVariant
            else -> c.primary
        }, animationSpec = if (still) snap() else tween(180), label = "action ink"
    )
    val wash by animateColorAsState(
        if (checked == true && enabled) c.primaryContainer else c.surfaceContainer,
        animationSpec = if (still) snap() else tween(180), label = "action wash",
    )
    Column(
        modifier.heightIn(min = 60.dp).clip(shape)
            .background(Brush.linearGradient(listOf(wash, c.surfaceContainerHigh.copy(alpha = .65f))))
            .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = .35f),
                color.copy(alpha = if (checked == true) .54f else .14f))), shape)
            .semantics { if (checked != null) toggleableState = ToggleableState(checked) }
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = GlassPress(still, color),
                enabled = enabled, role = if (checked == null) Role.Button else Role.Switch,
                onLongClickLabel = holdLabel, onLongClick = hold, onClick = click,
            ).padding(horizontal = 6.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, contentDescription = null, Modifier.size(20.dp), tint = color)
        Text(label, style = MaterialTheme.typography.labelMedium, color = color, textAlign = TextAlign.Center)
    }
}
