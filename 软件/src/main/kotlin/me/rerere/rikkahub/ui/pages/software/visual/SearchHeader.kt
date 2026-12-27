package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion

/** Unfold from the trailing search button without measuring the editor at a tiny width. */
@Composable
internal fun SearchHeader(
    active: Boolean,
    still: Boolean = systemReducedMotion(),
    iconFromEnd: Dp = 38.dp,
    content: @Composable (Boolean) -> Unit,
) {
    if (still) {
        content(active)
        return
    }
    val aperture = animateFloatAsState(
        if (active) 1f else 0f,
        tween(if (active) 310 else 240, easing = InfosetMotion.Std),
        label = "Search aperture",
    )
    // Keep both toolbars at their final width. Only the glass aperture changes.
    AnimatedContent(
        targetState = active,
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.CenterEnd,
        transitionSpec = {
            if (targetState) {
                fadeIn(tween(85)) togetherWith fadeOut(tween(130))
            } else {
                fadeIn(tween(115, delayMillis = 120)) togetherWith fadeOut(tween(75, delayMillis = 165))
            }
        },
        label = "Header search",
    ) { open ->
        if (!open) {
            content(false)
        } else {
            Box(Modifier.fillMaxWidth().drawWithContent {
                val t = aperture.value.coerceIn(0f, 1f)
                // A settings or filter button may sit between the lens and the trailing edge.
                val radius = minOf(size.minDimension / 2f, 22.dp.toPx())
                val end = iconFromEnd.toPx().coerceIn(radius, size.width - radius)
                val x = if (layoutDirection == LayoutDirection.Rtl) end else size.width - end
                val left = (x - radius) * (1f - t)
                val right = size.width - (size.width - x - radius) * (1f - t)
                val insetY = (size.height / 2f - radius) * (1f - t)
                val edge = Path().apply {
                    addRoundRect(RoundRect(left, insetY, right, size.height - insetY, CornerRadius(radius)))
                }
                clipPath(edge) { this@drawWithContent.drawContent() }
            }) { content(true) }
        }
    }
}

@Composable
internal fun SearchCapsule(
    value: String,
    edit: (String) -> Unit,
    hint: String,
    close: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    field: Modifier = Modifier,
    back: Modifier = Modifier,
    clearLabel: String? = null,
    closeLabel: String = "收起搜索",
    showClose: Boolean = true,
    collapseOnEmpty: Boolean = false,
    submit: (() -> Unit)? = null,
    extra: (@Composable () -> Unit)? = null,
) {
    val p = Infoset.palette
    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu
    val contact = remember { mutableFloatStateOf(Float.NaN) }
    val touched = contact.floatValue.isFinite()
    val spot = animateFloatAsState(
        if (touched) contact.floatValue else .5f,
        if (still) {
            snap()
        } else if (touched) {
            spring(.9f, 1500f)
        } else {
            spring(.7f, 430f)
        },
        label = "Search contact",
    )
    val focus = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    val focused = remember { mutableStateOf(false) }
    LaunchedEffect(active) { if (active) focus.requestFocus() }
    Row(
        modifier.fillMaxWidth().pointerInput(Unit) {
            // Observe only. Native text selection, the magnifier and IME own the gesture.
            awaitEachGesture {
                val down = awaitFirstDown(false, PointerEventPass.Initial)
                try {
                    contact.floatValue = down.position.x / size.width.coerceAtLeast(1)
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val point = event.changes.singleOrNull() ?: break
                        if (!point.pressed || point.id != down.id) break
                        contact.floatValue = (point.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    }
                } finally {
                    contact.floatValue = Float.NaN
                }
            }
        }.hairlineGlass(CircleShape, p, elevation = 3.dp)
            .drawWithContent {
                val x = size.width * spot.value
                if (touched) halo(Offset(x, center.y), size.height * .94f, p.accent, .13f)
                drawContent()
                lensHighlights(x, if (touched) {
                    1f
                } else if (focused.value) {
                    .84f
                } else {
                    .32f
                })
            }
            .padding(start = 18.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GlyphIcon(Glyph.Search, p.accent, size = 19.dp)
        BasicTextField(
            value = value,
            onValueChange = edit,
            textStyle = Infoset.type.title.copy(color = p.ink),
            cursorBrush = SolidColor(p.accent),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                submit?.invoke()
                manager.clearFocus()
            }),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).focusRequester(focus)
                .onFocusChanged { focused.value = it.isFocused }.then(field).semantics { contentDescription = hint },
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) IText(hint, Infoset.type.bodySmall, color = p.ink2, maxLines = 1)
                    field()
                }
            },
        )
        extra?.invoke()
        val canClear = clearLabel != null && value.isNotEmpty()
        val canClose = showClose || collapseOnEmpty
        // A single right-hand cross; clearing real text retains focus, an empty cross
        // collapses the full-width bar. No embedded back arrow or duplicate control.
        if (canClear || canClose) {
            val closeInteraction = remember { MutableInteractionSource() }
            Box(
                Modifier.size(48.dp).clickable(closeInteraction, null, role = Role.Button) {
                    if (canClear) {
                        edit("")
                        focus.requestFocus()
                    } else {
                        manager.clearFocus()
                        close()
                    }
                }.then(back).semantics { contentDescription = if (canClear) checkNotNull(clearLabel) else closeLabel },
                contentAlignment = Alignment.Center,
            ) {
                ToolFace(closeInteraction, 40.dp) {
                    Canvas(Modifier.size(16.dp)) {
                        val d = size.width * .28f
                        for (sign in listOf(-1f, 1f)) {
                            val delta = Offset(d, sign * d)
                            drawLine(p.ink, center - delta, center + delta, 1.25.dp.toPx(), StrokeCap.Round)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SearchTopBar(content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxWidth().windowInsetsPadding(TopAppBarDefaults.windowInsets)
            .padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost { content() }
    }
}
