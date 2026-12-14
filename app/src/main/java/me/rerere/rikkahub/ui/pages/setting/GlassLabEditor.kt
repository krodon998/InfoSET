package me.rerere.rikkahub.ui.pages.setting

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import me.rerere.ai.core.MessageRole
import me.rerere.rikkahub.data.datastore.BackgroundEffectType
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.data.datastore.GlassLab
import me.rerere.rikkahub.data.datastore.GlassRecipe
import me.rerere.rikkahub.data.datastore.GlassSurface
import me.rerere.rikkahub.ui.components.ai.chatSurfaceGlass
import me.rerere.rikkahub.ui.components.message.LocalBubbleBackdrop
import me.rerere.rikkahub.ui.components.message.branchBubbleFill
import me.rerere.rikkahub.ui.components.message.chatBubbleShape
import me.rerere.rikkahub.ui.components.message.liquidBubble
import me.rerere.rikkahub.ui.components.message.restingBubbleCorner
import me.rerere.rikkahub.ui.components.ui.SetGlassSlider
import me.rerere.rikkahub.ui.pages.software.GlassTabTrack
import me.rerere.rikkahub.ui.pages.software.dockPowerLimited
import me.rerere.rikkahub.ui.pages.software.rememberLensTravel
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion
import me.rerere.rikkahub.ui.pages.software.visual.DayPalette
import me.rerere.rikkahub.ui.pages.software.visual.NightPalette
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import kotlin.math.roundToInt

private val GlassSurface.label: String
    get() = when (this) {
        GlassSurface.Message -> "叙说气泡"
        GlassSurface.Rail -> "底栏与分段"
        GlassSurface.Composer -> "输入框"
        GlassSurface.Lens -> "滑动透镜"
        GlassSurface.Menu -> "窗口菜单"
    }

@Composable
internal fun GlassLabEntry(display: DisplaySetting, update: (DisplaySetting) -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }, modifier = Modifier.testTag("settings.glass.lab")) {
        Text("玻璃实验室")
    }
    if (!open) return
    // Draft is local. No DataStore writes on drag, switching materials or dismiss.
    var lab by remember { mutableStateOf(display.glassLab) }
    var previous by remember { mutableStateOf<GlassLab?>(null) }
    var surface by remember { mutableStateOf(GlassSurface.Message) }
    var menu by remember { mutableStateOf(false) }
    var outgoing by remember { mutableStateOf(false) }
    val recipe = lab.resolve(surface)
    val optical = Build.VERSION.SDK_INT >= 33 && !systemReducedMotion() && !dockPowerLimited()
    Dialog(onDismissRequest = { open = false }) {
        Surface(shape = RoundedCornerShape(26.dp), tonalElevation = 3.dp) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("玻璃实验室", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Box {
                        TextButton(onClick = { menu = true }) { Text(surface.label + " ﹀") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            for (target in GlassSurface.entries) {
                                DropdownMenuItem(text = { Text(target.label) }, onClick = {
                                    surface = target
                                    menu = false
                                })
                            }
                        }
                    }
                }
                val short = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 440
                key(surface) { LabSample(surface, lab, optical, display.bubbleOpacity, short, outgoing) }
                key(surface) {
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                        if (surface == GlassSurface.Message) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (optical) "拖动气泡看折射" else "拖动气泡看光边",
                                    Modifier.weight(1f),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                TextButton(
                                    modifier = Modifier.testTag("settings.glass.speaker"),
                                    onClick = { outgoing = !outgoing },
                                ) { Text(if (outgoing) "预览对方" else "预览自己") }
                            }
                        }
                        if (!optical) {
                            Text("当前预览显示静态光边", style = MaterialTheme.typography.labelMedium)
                        }
                        if (surface == GlassSurface.Lens || surface == GlassSurface.Rail) {
                            Text("滑过上面的字，观察透镜边缘", style = MaterialTheme.typography.labelMedium)
                        }
                        if (surface == GlassSurface.Composer || surface == GlassSurface.Menu) {
                            val linked = if (surface == GlassSurface.Composer) lab.matchComposer else lab.menu == null
                            TextButton(onClick = {
                                lab = if (linked) lab.withRecipe(surface, recipe) else lab.reset(surface)
                            }) {
                                Text(if (linked) "跟随底栏 · 点此单独调节" else "独立调节 · 点此跟随底栏")
                            }
                        }
                        fun adjust(value: GlassRecipe) {
                            lab = lab.withRecipe(surface, value)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            TextButton(onClick = { adjust(GlassRecipe(.035f, 1.5f, 13f, 19f, .84f)) }) { Text("清透") }
                            TextButton(onClick = { adjust(GlassRecipe(.24f, 14f, 18f, 7f, .35f)) }) { Text("柔雾") }
                            TextButton(onClick = { lab = lab.reset(surface) }) { Text("还原此项") }
                        }
                        LabDial("染色", recipe.tint, .7f) { adjust(recipe.copy(tint = it)) }
                        LabDial("模糊", recipe.blur, 24f, dp = true) { adjust(recipe.copy(blur = it)) }
                        LabDial("折射宽度", recipe.rim, 28f, 1f, true) { adjust(recipe.copy(rim = it)) }
                        LabDial("折射位移", recipe.displacement, 48f, dp = true) { adjust(recipe.copy(displacement = it)) }
                        LabDial("折射强度", recipe.refraction) { adjust(recipe.copy(refraction = it)) }
                        LabDial("边缘回折", recipe.fold) { adjust(recipe.copy(fold = it)) }
                        LabDial("高光", recipe.light) { adjust(recipe.copy(light = it)) }
                        LabDial("色散", recipe.dispersion, .22f) { adjust(recipe.copy(dispersion = it)) }
                        LabDial("饱和度", recipe.saturation, 2f) { adjust(recipe.copy(saturation = it)) }
                        if (LocalDarkMode.current) {
                            Text("深色下隐藏边缘阴影，保留浅色设置", style = MaterialTheme.typography.labelMedium)
                        } else {
                            LabDial("边缘阴影", recipe.edgeShadow, .5f) { adjust(recipe.copy(edgeShadow = it)) }
                        }
                        TextButton(
                            modifier = Modifier.testTag("settings.glass.copyAll"),
                            onClick = {
                                val old = previous
                                if (old == null) {
                                    previous = lab
                                    lab = lab.applyToAll(surface)
                                } else {
                                    lab = old
                                    previous = null
                                }
                            },
                        ) {
                            Text(if (previous == null) "把这套参数复制到全部五处" else "撤回全局复制")
                        }
                        Text("输入框、窗口菜单会重新跟随底栏。点应用后保存。", style = MaterialTheme.typography.labelSmall)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { open = false }) { Text("取消") }
                    Button(
                        enabled = previous != null || lab != display.glassLab,
                        onClick = {
                            val all = previous != null
                            val custom = all || !lab.matchComposer && (display.glassLab.matchComposer ||
                                lab.composer != display.glassLab.composer)
                            update(display.copy(
                                glassLab = lab,
                                liquidGlassBubbles =
                                all || display.liquidGlassBubbles || lab.message != display.glassLab.message,
                                enableBlurEffect = custom || display.enableBlurEffect,
                                backgroundEffectType = if (custom) BackgroundEffectType.GLASS else display.backgroundEffectType,
                            ))
                            open = false
                        }
                    ) { Text("应用") }
                }
            }
        }
    }
}

@Composable
private fun LabDial(
    name: String,
    value: Float,
    max: Float = 1f,
    min: Float = 0f,
    dp: Boolean = false,
    update: (Float) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(name, style = MaterialTheme.typography.labelLarge)
        val reading = if (dp) "${(value * 10).roundToInt() / 10f} dp" else "${(value * 100).roundToInt()}%"
        Text(reading, style = MaterialTheme.typography.labelLarge)
    }
    SetGlassSlider(value, update, Modifier.fillMaxWidth(), valueRange = min..max)
}

@Composable
private fun LabSample(
    surface: GlassSurface,
    lab: GlassLab,
    optical: Boolean,
    opacity: Float,
    short: Boolean,
    outgoing: Boolean,
) {
    val background = rememberHazeState()
    val colors = MaterialTheme.colorScheme
    val recipe = lab.resolve(surface)
    val tabs = surface == GlassSurface.Lens || surface == GlassSurface.Rail
    val message = surface == GlassSurface.Message
    val role = if (outgoing) MessageRole.USER else MessageRole.ASSISTANT
    val shape = if (message) chatBubbleShape(role, restingBubbleCorner()) else RoundedCornerShape(50)
    var frame by remember { mutableStateOf(IntSize.Zero) }
    var piece by remember { mutableStateOf(IntSize.Zero) }
    var drag by remember { mutableStateOf(Offset.Zero) }
    var held by remember { mutableStateOf(false) }

    // Clamp again during placement when font, preview role or window size changes.
    fun clamp(at: Offset): Offset {
        val dx = (frame.width - piece.width).coerceAtLeast(0) * .5f
        val dy = (frame.height - piece.height).coerceAtLeast(0) * .5f
        return Offset(at.x.coerceIn(-dx, dx), at.y.coerceIn(-dy, dy))
    }
    Box(
        Modifier.fillMaxWidth().height(if (short) 64.dp else 128.dp).clip(RoundedCornerShape(18.dp))
            .testTag("settings.glass.preview")
            .onSizeChanged { frame = it }
            .pointerInput(Unit) {
                if (tabs) return@pointerInput
                awaitEachGesture {
                    val finger = awaitFirstDown()
                    held = true
                    try {
                        while (true) {
                            val touches = awaitPointerEvent().changes
                            val change = touches.singleOrNull() ?: break
                            if (change.id != finger.id || !change.pressed || change.isConsumed) break
                            drag = clamp(clamp(drag) + change.positionChange())
                            change.consume()
                        }
                    } finally {
                        held = false
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize().then(if (optical) Modifier.hazeSource(background) else Modifier)) {
            drawRect(Brush.linearGradient(listOf(colors.primaryContainer, colors.surface, colors.tertiaryContainer)))
            val step = 12.dp.toPx()
            var x = -size.height
            while (x < size.width) {
                drawLine(colors.primary, Offset(x, size.height), Offset(x + size.height, 0f), 1.dp.toPx(), alpha = .34f)
                x += step
            }
            drawCircle(Color(0xFF4C82FF), size.height * .44f, Offset(size.width * .22f, size.height * .85f), .52f)
            drawCircle(Color(0xFFEC9F68), size.height * .32f, Offset(size.width * .77f, size.height * .20f), .5f)
        }
        if (tabs) {
            var selected by remember { mutableIntStateOf(0) }
            val palette = if (LocalDarkMode.current) NightPalette else DayPalette
            val travel = rememberLensTravel(selected, !optical)
            GlassTabTrack(
                count = 3,
                travel = travel,
                palette = palette,
                backdrop = if (optical) background else null,
                modifier = Modifier.fillMaxWidth(.93f),
                tag = "settings.glass.lens",
                onRelease = { selected = it },
                draft = lab,
            ) {
                listOf("此间", "叙说", "星图").forEachIndexed { i, title ->
                    Box(
                        Modifier.weight(1f).height(48.dp).selectable(
                            selected == i,
                            remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab
                        ) { selected = i },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(title, maxLines = 1, color = if (selected == i) palette.accent else palette.ink)
                    }
                }
            }
            return@Box
        }
        CompositionLocalProvider(LocalBubbleBackdrop provides if (optical) background else null) {
            val body = when {
                message -> Modifier.liquidBubble(shape, branchBubbleFill(role, opacity), outgoing, recipe)
                optical -> Modifier.chatSurfaceGlass(
                    background,
                    colors.surface,
                    shape,
                    surface,
                    recipe,
                    lensPressed = held
                )
                else -> Modifier.background(colors.surface.copy(alpha = .35f + recipe.tint * .7f), shape)
            }
            val sample = when {
                !message -> "按住拖动"
                outgoing -> "一起看星星吧。"
                else -> "今晚的星星很亮。"
            }
            Text(
                sample,
                Modifier.onSizeChanged { piece = it }.absoluteOffset {
                    val point = clamp(drag)
                    IntOffset(point.x.roundToInt(), point.y.roundToInt())
                }.testTag("settings.glass.piece")
                    .clip(shape).then(body).padding(horizontal = 16.dp, vertical = 10.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = colors.onSurface,
            )
        }
    }
}
