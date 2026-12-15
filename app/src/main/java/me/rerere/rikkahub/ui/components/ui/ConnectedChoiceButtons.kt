package me.rerere.rikkahub.ui.components.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastForEachIndexed
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion
import me.rerere.rikkahub.ui.pages.software.visual.DayPalette
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.NightPalette
import me.rerere.rikkahub.ui.pages.software.visual.glassSelection
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt

// 单选用同一枚滑动透镜。点击目标保持等宽，文字和图标不随动效挤压。
@Composable
fun <T> ConnectedChoiceButtons(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    // 未选中按钮的底色，要和所在容器的底色拉开
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    minHeight: Dp = 48.dp,
    content: @Composable (option: T, selected: Boolean) -> Unit,
) {
    if (options.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val palette = if (colors.surface.luminance() < .4f) NightPalette else DayPalette
    val track = RoundedCornerShape(24.dp)
    val lens = RoundedCornerShape(20.dp)
    val still = systemReducedMotion() || Infoset.env.reducedMotion || Infoset.env.lowGpu
    BoxWithConstraints(
        modifier.fillMaxWidth().selectableGroup().clip(track)
            .background(containerColor)
            .background(colors.onSurface.copy(alpha = .045f))
    ) {
        val stack = maxWidth < 60.dp * LocalDensity.current.fontScale.coerceAtLeast(1f) * options.size
        val target = options.indexOf(selected)
        val preview = remember(options, stack) { mutableFloatStateOf(Float.NaN) }
        val held = preview.floatValue
        val position = animateFloatAsState(
            if (held.isFinite()) held else target.coerceAtLeast(0).toFloat(),
            animationSpec = if (still) {
                snap()
            } else {
                androidx.compose.animation.core.spring(
                    dampingRatio = if (held.isFinite()) .90f else .80f,
                    stiffness = if (held.isFinite()) 1450f else 400f,
                    visibilityThreshold = .001f,
                )
            },
            label = "selection",
        )
        val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
        if (!stack && target >= 0) {
            // The moving layer is deliberately independent of the options' layout and hit targets.
            Box(Modifier.matchParentSize()) {
                Box(
                    Modifier.fillMaxHeight().fillMaxWidth(1f / options.size)
                        .graphicsLayer {
                            val at = position.value
                            translationX = size.width * at * direction
                            val travel = abs(at - round(at))
                            scaleX = 1f + .16f * travel
                            scaleY = 1f - .06f * travel
                        }
                        .padding(3.dp)
                        .hairlineGlass(lens, palette, tint = if (palette.night) .30f else .80f, elevation = 3.dp)
                        .background(colors.primary.copy(alpha = if (palette.night) .20f else .08f), lens)
                )
            }
        }
        val cell: @Composable (T, Modifier) -> Unit = { option, bounds ->
            val active = option == selected
            val lit = if (held.isFinite()) option == options[held.roundToInt()] else active
            val press = remember { MutableInteractionSource() }
            Row(
                modifier = bounds
                    .heightIn(min = minHeight.coerceAtLeast(48.dp))
                    .setPressFeedback(press)
                    .clip(lens)
                    .then(if (stack && active) Modifier.background(colors.primaryContainer) else Modifier)
                    .selectable(
                        selected = active,
                        role = Role.RadioButton,
                        interactionSource = press,
                        indication = null,
                        onClick = { if (!active) onSelect(option) },
                    )
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                val ink = when {
                    stack && active -> colors.onPrimaryContainer
                    lit -> colors.primary
                    else -> colors.onSurface
                }
                CompositionLocalProvider(LocalContentColor provides ink) {
                    ProvideTextStyle(MaterialTheme.typography.labelLarge) { content(option, lit) }
                }
            }
        }
        if (stack) {
            Column { options.forEach { cell(it, Modifier.fillMaxWidth()) } }
        } else {
            Row(
                Modifier.fillMaxWidth().glassSelection(preview, options.size) { index ->
                    if (index != target) onSelect(options[index])
                },
                verticalAlignment = Alignment.CenterVertically
            ) {
                options.forEach { cell(it, Modifier.weight(1f)) }
            }
        }
    }
}

// 连接式多选按钮组，每个按钮各自开关
@Composable
fun <T> ConnectedMultiChoiceButtons(
    options: List<T>,
    selected: Collection<T>,
    onToggle: (option: T, checked: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    minHeight: Dp = 48.dp,
    content: @Composable (option: T, selected: Boolean) -> Unit,
) {
    ConnectedButtons(
        options = options,
        isSelected = { it in selected },
        onClick = { option, isSelected -> onToggle(option, !isSelected) },
        role = Role.Checkbox,
        // 多选时可能同时选中好几个，都变宽没有意义
        modifier = modifier,
        containerColor = containerColor,
        minHeight = minHeight,
        content = content,
    )
}

@Composable
private fun <T> ConnectedButtons(
    options: List<T>,
    isSelected: (T) -> Boolean,
    onClick: (option: T, isSelected: Boolean) -> Unit,
    role: Role,
    modifier: Modifier,
    containerColor: Color,
    minHeight: Dp,
    content: @Composable (option: T, selected: Boolean) -> Unit,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        options.fastForEachIndexed { index, option ->
            val selected = isSelected(option)
            ToggleButton(
                checked = selected,
                onCheckedChange = { onClick(option, selected) },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = minHeight)
                    .semantics { this.role = role },
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                colors = ToggleButtonDefaults.colors(containerColor = containerColor),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                content(option, selected)
            }
        }
    }
}

// 按钮组里的一行文字，选中时前面带图标
@Composable
fun ConnectedChoiceLabel(
    text: String,
    selected: Boolean,
    icon: ImageVector? = null,
) {
    if (icon != null) {
        AnimatedVisibility(
            visible = selected,
            enter = expandHorizontally(MaterialTheme.motionScheme.fastSpatialSpec()) + fadeIn(),
            exit = shrinkHorizontally(MaterialTheme.motionScheme.fastSpatialSpec()) + fadeOut(),
        ) {
            Row {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(ToggleButtonDefaults.IconSize),
                )
                Spacer(Modifier.width(ToggleButtonDefaults.IconSpacing))
            }
        }
    }
    Text(
        text = text,
        // 几个按钮并排时较长的译文放不下，自动缩小字号
        autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 14.sp),
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
    )
}
