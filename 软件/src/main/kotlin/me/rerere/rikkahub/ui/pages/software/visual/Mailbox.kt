package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Search01
import me.rerere.hugeicons.stroke.Download01
import me.rerere.hugeicons.stroke.QuillWrite01
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * 信箱 · post + sealing protocol. The main noun is the envelope, the App's own verb is 拆封.
 *  - 可拆: gold seal, written title; tapping takes the envelope to the letter page.
 *  - 待抵达: deep-sea-blue seal, printed halftone paper, only the arrival date and a countdown.
 *    Nothing about the content (title, length, preview) is shown before the date.
 *  - 归档: opened envelopes, flap up, paper peeking, title and opened date.
 * The letter page is where the user unseals by hand (long-press the seal, or the 拆封 button).
 */

data class EnvelopeUi(val id: String, val title: String?, val summary: String?, val at: Long, val days: Long? = null)

enum class MailboxTab { Ready, Upcoming, Archive }

class MailboxStrings(
    val title: String,
    val subtitle: String,
    val tabReady: String,
    val tabUpcoming: String,
    val tabArchive: String,
    val emptyReady: String,
    val emptyUpcoming: String,
    val emptyArchive: String,
    val readyToOpen: String,
    val locked: String,
    val daysUntil: (Long) -> String,
    val import: String,
)

private val dateFmt = SimpleDateFormat("yyyy.MM.dd", Locale.getDefault())

@Composable
fun MailboxScreen(
    tab: MailboxTab,
    onTab: (MailboxTab) -> Unit,
    ready: List<EnvelopeUi>,
    upcoming: List<EnvelopeUi>,
    archive: List<EnvelopeUi>,
    now: Long,
    strings: MailboxStrings,
    onOpen: (String) -> Unit,
    onBack: () -> Unit,
    onImport: () -> Unit,
    importing: Boolean,
    statusInset: Dp,
    bottomInset: Dp,
    sentPane: (@Composable () -> Unit)? = null,
    onSearch: (() -> Unit)? = null,
    internalNotice: String? = null,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val paper = archivePaper(p)
    Box(Modifier.fillMaxSize().background(paper.ground).paperGrain(.06f, p.night).printVignette(p.abyss.copy(alpha = if (p.night) .4f else .06f))) {
        Column(Modifier.fillMaxSize()) {
            Spacer(Modifier.height(statusInset))
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RoundBack(onBack)
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IText(strings.title, t.section, Modifier.semantics { heading() })
                        IText("Letters", t.script.copy(fontSize = t.script.fontSize * .72f))
                    }
                    Mono("POST · 封存协议 · ${ready.size + upcoming.size + archive.size} 封", micro = true)
                }
                onSearch?.let { search -> IconButton(onClick = search) {
                    Icon(HugeIcons.Search01, contentDescription = "搜索", tint = p.ink2)
                } }
                IconButton(onClick = onImport, enabled = !importing) {
                    Icon(HugeIcons.Download01, contentDescription = if (importing) "导入中…" else strings.import, tint = p.ink2)
                }

            }
            IText(strings.subtitle, t.bodySmall.copy(color = p.ink2), Modifier.padding(horizontal = 22.dp, vertical = 8.dp))
            internalNotice?.let {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Ornament(Modifier.size(7.dp)) { drawCircle(p.gold) }
                    IText(it, t.bodySmall.copy(color = p.gold))
                }
            }
            var sending by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (sending && sentPane != null) sentPane() else Column(Modifier.fillMaxSize()) {
                    DrawerTabs(tab, onTab, strings, ready.size, upcoming.size, archive.size)
                    val list = rememberLazyListState()
                    val entries = when (tab) { MailboxTab.Ready -> ready; MailboxTab.Upcoming -> upcoming; MailboxTab.Archive -> archive }
                    if (entries.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                Ornament(Modifier.width(120.dp).height(78.dp)) {
                                    envelope(Rect(0f, 8.dp.toPx(), size.width, size.height), EnvelopeLook(tone = SealTone.Sealed, printed = true), p, paper)
                                }
                                IText(
                                    when (tab) { MailboxTab.Ready -> strings.emptyReady; MailboxTab.Upcoming -> strings.emptyUpcoming; MailboxTab.Archive -> strings.emptyArchive },
                                    t.body.copy(color = p.ink2, textAlign = TextAlign.Center),
                                    Modifier.padding(horizontal = 40.dp),
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            Modifier.fillMaxSize(),
                            state = list,
                            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(18.dp),
                        ) {
                            itemsIndexed(entries, key = { _, e -> tab.name + e.id }) { i, e ->
                                when (tab) {
                                    MailboxTab.Ready -> EnvelopeCard(e, i, SealTone.Ready, strings.readyToOpen, onClick = { onOpen(e.id) })
                                    MailboxTab.Archive -> EnvelopeCard(e, i, SealTone.Broken, "拆于 " + dateFmt.format(Date(e.at)), onClick = { onOpen(e.id) })
                                    MailboxTab.Upcoming -> SealedOnAxis(e, now, strings, first = i == 0, last = i == entries.lastIndex)
                                }
                            }
                        }
                    }
                }
            }
            if (sentPane != null) {
                Box(Modifier.fillMaxWidth().height(.75.dp).background(p.line))
                Row(Modifier.fillMaxWidth().selectableGroup()) {
                    for (isSent in listOf(false, true)) {
                        val selected = sending == isSent
                        val color = if (selected) p.accent else p.ink2
                        Column(Modifier.weight(1f).selectable(selected, role = Role.Tab, onClick = { sending = isSent })
                            .heightIn(min = 54.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center) {
                            if (isSent) Icon(HugeIcons.QuillWrite01, null, Modifier.size(20.dp), tint = color)
                            else GlyphIcon(Glyph.Envelope, color, size = 20.dp)
                            IText(if (isSent) "寄信" else "收信", t.label, color = color)
                        }
                    }
                }
            }
            Spacer(Modifier.height(bottomInset))
        }
    }
}

@Composable
fun RoundBack(onBack: () -> Unit, label: String = "返回", modifier: Modifier = Modifier) {
    val p = Infoset.palette
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Box(
        modifier
            .size(48.dp)
            .pressSink(source)
            .focusRing(focused, RoundedCornerShape(50))
            .hairlineGlass(RoundedCornerShape(50), p, elevation = 3.dp)
            .clip(RoundedCornerShape(50))
            .clickable(source, indication = null, role = Role.Button, onClickLabel = label, onClick = onBack)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { GlyphIcon(Glyph.Back, p.ink, size = 16.dp) }
}

/** Filing-drawer labels: the chosen drawer is pulled out (lifted, paper colour, gold count). */
@Composable
private fun DrawerTabs(tab: MailboxTab, onTab: (MailboxTab) -> Unit, s: MailboxStrings, ready: Int, upcoming: Int, archive: Int) {
    val p = Infoset.palette
    val t = Infoset.type
    val paper = archivePaper(p)
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(48.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
        listOf(
            Triple(MailboxTab.Ready, s.tabReady, ready),
            Triple(MailboxTab.Upcoming, s.tabUpcoming, upcoming),
            Triple(MailboxTab.Archive, s.tabArchive, archive),
        ).forEach { (k, label, n) ->
            val on = k == tab
            val shape = RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp)
            Box(
                Modifier
                    .weight(1f)
                    .height(if (on) 46.dp else 40.dp)
                    .clip(shape)
                    .drawBehind {
                        drawRect(if (on) paper.sheet else p.ice.copy(alpha = if (p.night) .5f else .55f))
                        drawLine(p.line2.copy(alpha = if (on) .6f else .3f), Offset(0f, 0f), Offset(size.width, 0f), .75.dp.toPx())
                        // label window, like a brass card holder
                        val hw = size.width * .5f
                        drawRect(p.line.copy(alpha = .35f), Offset((size.width - hw) / 2, 6.dp.toPx()), androidx.compose.ui.geometry.Size(hw, 1f))
                    }
                    .clickable(role = Role.Tab) { onTab(k) }
                    .semantics { stateDescription = if (on) "已选中" else "" },
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    IText(label, t.label.copy(color = if (on) p.ink else p.ink2, fontFamily = Infoset.fonts.serif))
                    if (k == MailboxTab.Ready && n > 0) Ornament(Modifier.size(6.dp)) { drawCircle(p.gold) }
                }
            }
        }
    }
    Ornament(Modifier.fillMaxWidth().height(1.dp).padding(horizontal = 18.dp)) { metalRule(Offset(0f, 0f), Offset(size.width, 0f), p) }
}

@Composable
private fun EnvelopeCard(e: EnvelopeUi, index: Int, tone: SealTone, foot: String, onClick: () -> Unit) {
    val p = Infoset.palette
    val t = Infoset.type
    val paper = archivePaper(p)
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val tilt = if (index % 2 == 0) -.8f else .7f
    Box(
        Modifier
            .fillMaxWidth()
            .widthIn(max = 560.dp)
            .padding(top = if (tone == SealTone.Broken) 18.dp else 0.dp)
            .aspectRatio(1.72f)
            .pressSink(source)
            .focusRing(focused, RoundedCornerShape(8.dp))
            .graphicsLayer { rotationZ = tilt }
            .clickable(source, indication = null, role = Role.Button, onClickLabel = "打开这封信", onClick = onClick),
    ) {
        Ornament(Modifier.fillMaxSize()) {
            envelope(
                Rect(0f, 0f, size.width, size.height),
                EnvelopeLook(flap = if (tone == SealTone.Broken) 1f else 0f, paperOut = if (tone == SealTone.Broken) .14f else 0f, tone = tone),
                p, paper, openFlapDepth = .22f,
            )
        }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 22.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            IText(e.title.orEmpty(), t.title.copy(fontFamily = Infoset.fonts.serif, fontSize = t.title.fontSize * 1.12f, color = paper.ink), maxLines = 2)
            e.summary?.takeIf { it.isNotBlank() }?.let { IText(it, t.bodySmall.copy(color = paper.ink.copy(alpha = .62f)), maxLines = 1) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Mono("TO · 隐", Modifier.weight(1f), micro = true)
                IText(foot, t.mono.copy(color = if (tone == SealTone.Ready) p.gold else p.ink3))
            }
        }
    }
}

/** A sealed letter on the arrival axis. Only date and countdown are visible. */
@Composable
private fun SealedOnAxis(e: EnvelopeUi, now: Long, s: MailboxStrings, first: Boolean, last: Boolean) {
    val p = Infoset.palette
    val t = Infoset.type
    val paper = archivePaper(p)
    val days = e.days ?: ((e.at - now) / 86_400_000L).coerceAtLeast(1)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 120.dp).drawBehind {
            val x = 14.dp.toPx()
            drawLine(p.line, Offset(x, if (first) 30.dp.toPx() else 0f), Offset(x, if (last) 30.dp.toPx() else size.height), .75.dp.toPx())
            drawCircle(p.base, 4.dp.toPx(), Offset(x, 30.dp.toPx()))
            drawCircle(p.abyss, 4.dp.toPx(), Offset(x, 30.dp.toPx()), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
        }.semantics(mergeDescendants = true) { },
    ) {
        Spacer(Modifier.width(30.dp))
        Column(Modifier.width(92.dp).padding(top = 14.dp)) {
            IText(days.toString(), t.display.copy(fontSize = t.display.fontSize * .9f))
            IText(s.daysUntil(days), t.label)
            Mono(dateFmt.format(Date(e.at)), micro = true)
        }
        Box(Modifier.weight(1f).aspectRatio(1.72f).padding(top = 4.dp)) {
            Ornament(Modifier.fillMaxSize()) {
                envelope(Rect(0f, 0f, size.width, size.height), EnvelopeLook(tone = SealTone.Sealed, printed = true), p, paper)
            }
            IText(s.locked, t.bodySmall.copy(color = paper.ink.copy(alpha = .4f)), Modifier.align(Alignment.BottomStart).padding(14.dp))
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Letter page

data class LetterUi(
    val id: String,
    val title: String,
    val salutation: String?,
    val body: String,
    val signature: String?,
    val writtenAt: Long,
    val openedAt: Long?,
)

enum class LetterPhase { Sealed, Unsealing, Open }

/**
 * Letter detail with the unsealing Spectacle (C).
 * Sealed → long-press seal 0.9 s (or the 拆封 button) → [onUnseal] → crack 520 ms (delay 260) →
 * flap 520 ms (delay 420) → paper drawn out 900 ms (delay 700) → paper unfolds into the reading
 * column and paragraphs develop 260 ms apart. Reduced motion jumps to Open. Leaving mid-sequence
 * is safe: the letter is already marked opened, re-entry shows the paper directly.
 */
@Composable
fun LetterScreen(
    letter: LetterUi?,
    loaded: Boolean,
    unavailable: String,
    onUnseal: () -> Unit,
    onBack: () -> Unit,
    list: LazyListState,
    statusInset: Dp,
    bottomInset: Dp,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val env = Infoset.env
    val paper = archivePaper(p)
    var phase by remember(letter?.id) { mutableStateOf(if (letter?.openedAt != null) LetterPhase.Open else LetterPhase.Sealed) }
    val charge = remember(letter?.id) { Animatable(0f) }
    val seq = remember(letter?.id) { Animatable(if (phase == LetterPhase.Open) 1f else 0f) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(letter?.id, letter?.openedAt) {
        if (letter?.openedAt == null) return@LaunchedEffect
        if (phase == LetterPhase.Sealed && !env.reducedMotion) {
            phase = LetterPhase.Unsealing
            seq.animateTo(1f, tween(2300, easing = LinearEasing))
        } else seq.snapTo(1f)
        phase = LetterPhase.Open
    }
    fun unseal() {
        if (phase != LetterPhase.Sealed) return
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        onUnseal()
    }
    Box(Modifier.fillMaxSize().background(paper.ground).paperGrain(.06f, p.night)) {
        Column(Modifier.fillMaxSize()) {
            Spacer(Modifier.height(statusInset))
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RoundBack(onBack, "返回信箱")
                IText("信", t.title, Modifier.semantics { heading() })
                Mono(if (phase == LetterPhase.Open) "◈ 已拆封" else "◈ 封存中", micro = true, color = p.gold)
            }
            when {
                !loaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Mono("正在取信…") }
                letter == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { IText(unavailable, t.body.copy(color = p.ink2)) }
                phase == LetterPhase.Open && seq.value >= 1f -> LetterPaper(letter, list, bottomInset, develop = 1f)
                else -> BoxWithConstraints(Modifier.fillMaxSize()) {
                    val boxH = maxHeight
                    val s = seq.value * 2300f
                    val crack = window(s, 260f, 780f)
                    val flap = window(s, 420f, 940f)
                    val out = window(s, 700f, 1600f)
                    val unfold = window(s, 1500f, 2300f)
                    val envW = minOf(maxWidth * .82f, 420.dp)
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Spacer(Modifier.height(boxH * .22f))
                        Box(
                            Modifier
                                .width(envW)
                                .aspectRatio(1.6f)
                                .graphicsLayer {
                                    translationY = unfold * 120.dp.toPx()
                                    alpha = 1f - unfold
                                    rotationX = -8f * flap * (1f - unfold)
                                    cameraDistance = 14f * density
                                }
                                .pointerInput(phase) {
                                    if (phase != LetterPhase.Sealed) return@pointerInput
                                    detectTapGestures(onPress = {
                                        var job: Job? = null
                                        job = scope.launch {
                                            charge.animateTo(1f, tween(((1f - charge.value) * 900).toInt().coerceAtLeast(1), easing = LinearEasing))
                                            unseal()
                                        }
                                        tryAwaitRelease()
                                        if (phase == LetterPhase.Sealed) {
                                            job.cancel()
                                            scope.launch { charge.animateTo(0f, tween((charge.value * 380).toInt().coerceAtLeast(1))) }
                                        }
                                    })
                                }
                                .semantics {
                                    role = Role.Button
                                    contentDescription = "封蜡。长按拆开这封信"
                                    onClick(label = "拆封") { unseal(); true }
                                },
                        ) {
                            Ornament(Modifier.fillMaxSize()) {
                                envelope(Rect(0f, 0f, size.width, size.height), EnvelopeLook(flap = flap, paperOut = out, crack = crack, charge = charge.value, tone = SealTone.Ready), p, paper)
                            }
                            if (phase == LetterPhase.Sealed) {
                                IText(letter.title, t.title.copy(fontFamily = Infoset.fonts.serif, color = paper.ink), Modifier.align(Alignment.BottomStart).padding(18.dp), maxLines = 2)
                            }
                        }
                        Spacer(Modifier.height(36.dp))
                        if (phase == LetterPhase.Sealed) {
                            Mono("长按封蜡 · 亲手拆开", micro = true)
                            Spacer(Modifier.height(10.dp))
                            QuietAction("拆封", { unseal() }, color = p.gold)
                        }
                    }
                    if (unfold > 0f) {
                        Box(Modifier.fillMaxSize().graphicsLayer {
                            alpha = unfold
                            translationY = (1f - unfold) * 60.dp.toPx()
                            scaleX = mix(.86f, 1f, unfold)
                            scaleY = mix(.6f, 1f, unfold)
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(.5f, .2f)
                        }) { LetterPaper(letter, list, bottomInset, develop = unfold) }
                    }
                }
            }
        }
    }
}

@Composable
private fun LetterPaper(letter: LetterUi, list: LazyListState, bottomInset: Dp, develop: Float) {
    val p = Infoset.palette
    val t = Infoset.type
    val paper = archivePaper(p)
    val paragraphs = remember(letter.body) { letter.body.split(Regex("\n\\s*\n")).map { it.trim() }.filter { it.isNotEmpty() } }
    LazyColumn(
        Modifier.fillMaxSize(),
        state = list,
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 32.dp + bottomInset),
    ) {
        item(key = "sheet") {
            Column(
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
                    .thickSheet(RoundedCornerShape(4.dp), p.copy(sheet = paper.sheet), elevation = 10.dp)
                    .paperGrain(.07f, p.night)
                    .drawBehind {
                        // faint fold creases: the paper was folded in three
                        for (k in 1..2) drawLine(paper.fibre, Offset(0f, size.height * k / 3f), Offset(size.width, size.height * k / 3f), 1.dp.toPx())
                        drawLine(p.gold.copy(alpha = .5f), Offset(24.dp.toPx(), 0f), Offset(24.dp.toPx(), size.height), .75.dp.toPx())
                    }
                    .padding(start = 40.dp, end = 26.dp, top = 30.dp, bottom = 34.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Mono("LETTER · " + dateFmt.format(Date(letter.writtenAt)), micro = true)
                IText(letter.title, t.section.copy(fontSize = t.section.fontSize * 1.1f, color = paper.ink), Modifier.semantics { heading() })
                letter.salutation?.takeIf { it.isNotBlank() }?.let { IText(it, t.body.copy(color = paper.ink.copy(alpha = .72f)), Modifier.developed(develop, 0)) }
                paragraphs.forEachIndexed { i, para ->
                    IText(para, t.bodyLong.copy(color = paper.ink), Modifier.developed(develop, i + 1))
                }
                letter.signature?.takeIf { it.isNotBlank() }?.let {
                    IText(it, t.body.copy(color = paper.ink.copy(alpha = .72f), textAlign = TextAlign.End), Modifier.fillMaxWidth().developed(develop, paragraphs.size + 1))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    Ornament(Modifier.size(26.dp)) {
                        waxSeal(Offset(size.width / 2, size.height / 2), size.minDimension * .4f, EnvelopeLook(tone = SealTone.Broken), p)
                    }
                    Spacer(Modifier.width(8.dp))
                    Mono(dateFmt.format(Date(letter.writtenAt)) + (letter.openedAt?.let { " · 拆于 " + dateFmt.format(Date(it)) } ?: ""), micro = true)
                }
            }
        }
    }
}

/** Paragraph i develops 260 ms after the previous one while the sheet unfolds. */
private fun Modifier.developed(develop: Float, i: Int): Modifier =
    if (develop >= 1f) this else graphicsLayer {
        val k = window(develop, (.15f + i * .12f).coerceAtMost(.8f), (.55f + i * .12f).coerceAtMost(1f))
        alpha = k
        translationY = (1f - k) * 6.dp.toPx()
    }.clearAndSetSemantics { }.then(if (develop >= 1f) Modifier else Modifier)

@Suppress("unused")
private val unusedColor = Color.Transparent
