package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import org.koin.compose.koinInject
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset

internal enum class SetAxis(val label: String) {
    HOME("此间"), CHAT("叙说"), MEMORY("记忆之宇"), CORE("星核"), ARMILLARY("万象")
}

@Composable
internal fun SetAxisFrame(selected: SetAxis, primary: Boolean, select: (SetAxis) -> Unit, content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 980.dp
        val show = primary && !(selected == SetAxis.CHAT && WindowInsets.ime.getBottom(LocalDensity.current) > 0)
        Row(Modifier.fillMaxSize()) {
            if (wide && show) SoftwareVisualHost {
                Column(Modifier.testTag("software.axis.rail").width(128.dp).fillMaxHeight().background(Infoset.palette.sheet)
                    .systemBarsPadding().selectableGroup(), verticalArrangement = Arrangement.Center) {
                    SetAxis.entries.forEach { AxisItem(it, selected, select, Modifier.fillMaxWidth()) }
                }
            }
            Column(Modifier.weight(1f)) {
                Box(Modifier.fillMaxWidth().weight(1f)) { content() }
                if (!wide && show) SoftwareVisualHost {
                    Row(Modifier.fillMaxWidth().background(Infoset.palette.sheet).navigationBarsPadding().selectableGroup()) {
                        SetAxis.entries.forEach { AxisItem(it, selected, select, Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun AxisItem(tab: SetAxis, selected: SetAxis, select: (SetAxis) -> Unit, modifier: Modifier) {
    val current = tab == selected
    Column(modifier.heightIn(min = 52.dp).testTag("software.axis." + tab.name.lowercase())
        .selectable(current, role = Role.Tab) { select(tab) },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Spacer(Modifier.width(18.dp).height(2.dp).background(if (current) Infoset.palette.accent else Infoset.palette.lineFaint))
        IText(tab.label, Infoset.type.label, color = if (current) Infoset.palette.accent else Infoset.palette.ink2)
    }
}

@Composable
internal fun SetDirectoryPage(tab: SetAxis, open: (Screen) -> Unit, switch: (SetAxis) -> Unit) {
    SoftwareVisualHost {
        Column(Modifier.fillMaxSize().background(Infoset.palette.base).statusBarsPadding()
            .padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            IText(tab.label, Infoset.type.heading)
            if (tab == SetAxis.CORE) {
                val home = koinInject<DaddyHomeRepository>()
                val records by remember(home) { home.observeGrants() }.collectAsStateWithLifecycle(initialValue = null)
                IText("权限与运行记录", Infoset.type.section)
                IText(records?.let { if (it.isEmpty()) "暂无授权记录" else "授权记录 · ${it.size}" } ?: "读取中…", Infoset.type.bodySmall)
                DirectoryAction("查看能力与授权") { open(Screen.DaddyHome) }
                DirectoryAction("查看活动账本") { open(Screen.ActivityJournal) }
            } else {
                var expanded by rememberSaveable { mutableStateOf(false) }
                ArmillaryInstrument(expanded) { expanded = it }
                if (expanded) Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    IText("星核", Infoset.type.section)
                    DirectoryAction("栖所") { open(Screen.Habitat) }
                    DirectoryAction("Daddy Home") { open(Screen.DaddyHome) }
                    IText("叙说", Infoset.type.section)
                    DirectoryAction("聊天") { switch(SetAxis.CHAT) }
                    IText("同轨", Infoset.type.section)
                    DirectoryAction("信箱") { open(Screen.Mailbox) }
                    IText("衡准", Infoset.type.section)
                    IText("暂无已接入应用", Infoset.type.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun ArmillaryInstrument(expanded: Boolean, setExpanded: (Boolean) -> Unit) {
    val ink = Infoset.palette.line2
    val reduced = Infoset.env.reducedMotion
    val progress by animateFloatAsState(if (expanded) 1f else 0f, tween(if (reduced) 0 else 320), label = "万象四环")
    Canvas(Modifier.fillMaxWidth().height(200.dp).testTag("software.armillary.instrument")
        .semantics {
            contentDescription = "万象四环"
            stateDescription = if (expanded) "分离圆环" else "同心圆"
            customActions = listOf(CustomAccessibilityAction(if (expanded) "合拢四环" else "展开四环") {
                setExpanded(!expanded)
                true
            })
        }.pointerInput(Unit) {
            val threshold = 42.dp.toPx()
            val edge = 24.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true)
                if (down.position.x < edge || down.position.x > size.width - edge) return@awaitEachGesture
                do {
                    val event = awaitPointerEvent()
                    val point = event.changes.singleOrNull() ?: break
                    if (point.id != down.id || point.isConsumed) break
                    val delta = point.position - down.position
                    val dx = kotlin.math.abs(delta.x)
                    val dy = kotlin.math.abs(delta.y)
                    if (dx >= threshold && dx >= dy) break
                    if (dy >= threshold && dy > dx * 1.5f) {
                        point.consume()
                        setExpanded(delta.y < 0)
                        break
                    }
                } while (point.pressed)
            }
        }) {
        for (index in 0..3) {
            val radius = size.minDimension * (.17f + index * .085f)
            val height = radius * (1f - .7f * progress)
            val targetY = size.height * (.14f + index * .23f)
            val y = center.y + (targetY - center.y) * progress
            drawOval(ink, Offset(center.x - radius, y - height), Size(radius * 2, height * 2), style = Stroke(1.dp.toPx()))
        }
    }
}

@Composable
private fun DirectoryAction(label: String, action: () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = action),
        contentAlignment = Alignment.CenterStart) { IText(label, Infoset.type.action) }
}
