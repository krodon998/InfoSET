package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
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
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.rerere.rikkahub.ui.pages.software.GlassTabTrack
import me.rerere.rikkahub.ui.pages.software.rememberLensTravel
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

data class EnvelopeUi(val id: String, val title: String?, val summary: String?, val at: Long, val days: Long? = null,
    val writtenAt: Long = at, val favorite: Boolean = false, val sent: Boolean = false)

enum class MailboxTab { Ready, Upcoming, Archive, Favorites }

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
)

private val dateFmt = SimpleDateFormat("yyyy.MM.dd", Locale.getDefault())

@Composable
fun MailboxScreen(
    tab: MailboxTab,
    ready: List<EnvelopeUi>,
    upcoming: List<EnvelopeUi>,
    archive: List<EnvelopeUi>,
    now: Long,
    strings: MailboxStrings,
    onOpen: (String) -> Unit,
    onBack: () -> Unit,
    statusInset: Dp,
    bottomInset: Dp,
    sentPane: (@Composable () -> Unit)? = null,
    onSearch: (() -> Unit)? = null,
    internalNotice: String? = null,
    sending: Boolean = false,
    onSelectSent: (Boolean) -> Unit = {},
    onMenu: (() -> Unit)? = null,
    onWrite: (() -> Unit)? = null,
    favorites: List<EnvelopeUi> = emptyList(),
) {
    val p = Infoset.palette
    val t = Infoset.type
    val paper = archivePaper(p)
    val inboxList = rememberLazyListState()
    var limit by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(10) }
    val upcomingList = rememberLazyListState()
    val archiveList = rememberLazyListState()
    val favoriteList = rememberLazyListState()
    Box(
        Modifier.fillMaxSize().background(
            paper.ground
        ).paperGrain(.06f, p.night).printVignette(p.abyss.copy(alpha = if (p.night) .4f else .06f))
    ) {
        Column(Modifier.fillMaxSize()) {
            Spacer(Modifier.height(statusInset))
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (onMenu != null) MailIconButton(Glyph.Menu, "信箱菜单", onMenu) else RoundBack(onBack)
                Column(Modifier.weight(1f)) {
                    val pageTitle = when {
                        sending -> "发件箱"
                        tab == MailboxTab.Upcoming -> "未到的信件"
                        tab == MailboxTab.Archive -> "已拆信件"
                        tab == MailboxTab.Favorites -> "收藏的信件"
                        else -> strings.title
                    }
                    val notice = internalNotice?.takeIf { !sending && tab == MailboxTab.Ready }
                    PlateTitle(pageTitle, if (sending) "Outbox" else "Letters",
                        Modifier.fillMaxWidth().semantics { if (notice != null) stateDescription = notice }, compact = true)
                }
                onSearch?.let { MailIconButton(Glyph.Search, "搜索", it) }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (sending && sentPane != null) {
                    sentPane()
                } else {
                    Column(Modifier.fillMaxSize()) {
                        val list = when (tab) {
                            MailboxTab.Ready -> inboxList
                            MailboxTab.Upcoming -> upcomingList
                            MailboxTab.Archive -> archiveList
                            MailboxTab.Favorites -> favoriteList
                        }
                        val entries = remember(tab, ready, upcoming, archive, favorites, limit) {
                            when (tab) {
                                MailboxTab.Ready -> ready + archive
                                MailboxTab.Upcoming -> upcoming.take(limit)
                                MailboxTab.Archive -> archive
                                MailboxTab.Favorites -> favorites
                            }
                        }
                        val readyIds = remember(ready) { ready.mapTo(hashSetOf()) { it.id } }
                        if (entries.isEmpty()) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    Ornament(Modifier.width(120.dp).height(78.dp)) {
                                        envelope(
                                            Rect(0f, 8.dp.toPx(), size.width, size.height),
                                            EnvelopeLook(tone = SealTone.Sealed, printed = true),
                                            p,
                                            paper
                                        )
                                    }
                                    IText(
                                        when (tab) {
                                            MailboxTab.Ready -> strings.emptyReady
                                            MailboxTab.Upcoming -> strings.emptyUpcoming
                                            MailboxTab.Archive -> strings.emptyArchive
                                            MailboxTab.Favorites -> "还没有收藏的信件。\n打开信件，点右上角菜单里的「收藏」。"
                                        },
                                        t.body.copy(color = p.ink2, textAlign = TextAlign.Center),
                                        Modifier.padding(horizontal = 40.dp),
                                    )
                                }
                            }
                        } else {
                            FadingColumn(
                                Modifier.fillMaxSize(),
                                state = list,
                                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = if (onWrite ==
                                    null) {
                                    16.dp
                                } else {
                                    72.dp
                                }),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                itemsIndexed(entries, key = { _, e -> tab.name + e.id }) { i, e ->
                                    when {
                                        tab == MailboxTab.Upcoming -> SealedOnAxis(e, now, strings, illustrated = i < 3, first = i == 0, last =
                                            i == entries.lastIndex)
                                        e.sent -> EnvelopeCard(
                                            e, i, SealTone.Sealed, "寄于 " + dateFmt.format(Date(e.writtenAt)),
                                            onClick = { onOpen(e.id) }
                                        )
                                        tab == MailboxTab.Ready && e.id in readyIds -> EnvelopeCard(
                                            e,
                                            i,
                                            SealTone.Ready,
                                            strings.readyToOpen,
                                            onClick = { onOpen(e.id) }
                                        )
                                        else -> EnvelopeCard(
                                            e,
                                            i,
                                            SealTone.Broken,
                                            if (tab == MailboxTab.Archive || tab == MailboxTab.Favorites)
                                                "拆于 " + dateFmt.format(Date(e.at)) else "",
                                            onClick = { onOpen(e.id) }
                                        )
                                    }
                                }
                                if(tab==MailboxTab.Upcoming && upcoming.size>limit) item("future-more") {
                                    QuietAction("继续展开 · ${minOf(10,upcoming.size-limit)} 封",onClick={limit+=10})
                                }
                                if(tab==MailboxTab.Upcoming && limit>10) item("future-fold") {
                                    QuietAction("收起到最近十封",onClick={limit=10})
                                }
                            }
                        }
                    }
                }
                if (onWrite != null) {
                    val shape = RoundedCornerShape(24.dp)
                    Row(
                        Modifier.align(Alignment.BottomEnd).padding(12.dp)
                            .background(p.sheet.copy(alpha = .95f), shape)
                            .hairlineGlass(shape, p, elevation = 5.dp)
                            .clip(shape).clickable(role = Role.Button, onClick = onWrite)
                            .heightIn(min = 48.dp).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        GlyphIcon(Glyph.Pen, p.accent, size = 18.dp)
                        IText("写信", t.action)
                    }
                }
            }
            if (sentPane != null) {
                MailChoices(
                    first = "收信",
                    second = "寄信",
                    secondSelected = sending,
                    onSelect = onSelectSent,
                    modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = 420.dp)
                        .fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp),
                    glyphs = Glyph.Envelope to Glyph.Pen,
                )
            }
            Spacer(Modifier.height(bottomInset))
        }
    }
}

/** A single moving lens ties the active route to its label. The hit areas never move. */
@Composable
internal fun MailChoices(
    first: String,
    second: String,
    secondSelected: Boolean,
    onSelect: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    glyphs: Pair<Glyph, Glyph>? = null,
) {
    val p = Infoset.palette
    val reduced = Infoset.env.reducedMotion || Infoset.env.lowGpu
    val travel = rememberLensTravel(if (secondSelected) 1 else 0, reduced)
    val shape = RoundedCornerShape(50)
    GlassTabTrack(
        count = 2,
        travel = travel,
        palette = p,
        backdrop = null,
        modifier = modifier,
        tag = "mail.route.lens",
        onRelease = { onSelect(it == 1) },
    ) {
        for (right in listOf(false, true)) {
            val selected = secondSelected == right
            val lit = travel.finger.floatValue.let { if (it.isFinite()) (it >= .5f) == right else selected }
            val color = if (lit) p.accent else p.ink2
            Row(
                Modifier.weight(1f).clip(shape)
                    .selectable(selected, role = Role.Tab, onClick = { onSelect(right) })
                    .heightIn(min = 48.dp).padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            ) {
                glyphs?.let { GlyphIcon(if (right) it.second else it.first, color, size = 18.dp) }
                IText(if (right) second else first, Infoset.type.action, color = color)
            }
        }
    }
}

@Composable
private fun MailIconButton(glyph: Glyph, label: String, onClick: () -> Unit) {
    val p = Infoset.palette
    Box(
        Modifier.size(48.dp).clip(RoundedCornerShape(50)).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        GlyphIcon(glyph, p.ink2, size = 21.dp)
    }
}

@Composable
internal fun EnvelopeCard(
    e: EnvelopeUi,
    index: Int,
    tone: SealTone,
    foot: String,
    onClick: () -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val paper = archivePaper(p)
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val pressed by source.collectIsPressedAsState()
    val reduced = Infoset.env.reducedMotion || Infoset.env.lowGpu
    val tilt = if (index % 2 == 0) -1.3f else 1.1f
    val lift by animateFloatAsState(
        if (pressed && !reduced) 1f else 0f,
        animationSpec = if (reduced) snap() else spring(dampingRatio = .78f, stiffness = 730f),
        label = "Lift envelope",
    )
    val shape = RoundedCornerShape(20.dp)
    val ready = tone == SealTone.Ready
    Row(
        Modifier.widthIn(max = 560.dp).fillMaxWidth()
            .focusRing(focused, shape).clip(shape)
            .clickable(source, indication = null, role = Role.Button, onClickLabel = "打开这封信", onClick = onClick)
            .background(if (pressed) p.lineFaint else paper.sheet)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Keep text off the flap. Its open tip and shadow stay inside this reserved drawing area.
        Ornament(
            Modifier.fillMaxWidth(if (ready) .36f else .29f).aspectRatio(1.32f)
                .graphicsLayer {
                    rotationZ = tilt * (1f - lift)
                    rotationX = -6f * lift
                    translationY = -3.dp.toPx() * lift
                    scaleX = 1f + .06f * lift
                    scaleY = scaleX
                }
        ) {
            val offset = if (tone == SealTone.Broken) .18f else .1f
            envelope(
                Rect(0f, size.height * offset, size.width, size.height * (offset + .76f)),
                EnvelopeLook(
                    flap = if (tone == SealTone.Broken) 1f else 0f,
                    paperOut = if (tone == SealTone.Broken) .14f + .22f * lift else 0f,
                    tone = tone,
                ),
                p,
                paper,
                openFlapDepth = .22f,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            e.title?.takeIf { it.isNotBlank() }?.let {
                IText(
                    it,
                    t.title.copy(
                        fontFamily = Infoset.fonts.serif,
                        fontSize = t.title.fontSize * 1.12f,
                        color = paper.ink
                    ),
                    maxLines = 2
                )
            }
            e.summary?.takeIf { it.isNotBlank() }?.let { IText(it, t.bodySmall, maxLines = 2) }
            if (foot.isNotBlank() || e.favorite) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.semantics(mergeDescendants = true) {
                    if (e.favorite) stateDescription = "已收藏"
                }) {
                if (e.favorite) GlyphIcon(Glyph.Star, p.accent, size = 15.dp, filled = true)
                if (foot.isNotBlank()) IText(foot, t.label, color = if (ready) p.accent else p.ink2)
            }
        }
    }
}

/** A sealed letter on the arrival axis. Only date and countdown are visible. */
@Composable
private fun SealedOnAxis(e: EnvelopeUi, now: Long, s: MailboxStrings, illustrated: Boolean, first: Boolean, last: Boolean) {
    val p = Infoset.palette
    val t = Infoset.type
    val days = e.days ?: ((e.at - now) / 86_400_000L).coerceAtLeast(1)
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (illustrated) 120.dp else 72.dp).drawBehind {
            val x = 14.dp.toPx()
            drawLine(
                p.line,
                Offset(x, if (first) 30.dp.toPx() else 0f),
                Offset(x, if (last) 30.dp.toPx() else size.height),
                .75.dp.toPx()
            )
            val remaining = (e.at - now).coerceAtLeast(0L) / 86400000f
            val approach = 1f / (1f + remaining)
            drawCircle(p.base, 10.dp.toPx(), Offset(x, 30.dp.toPx()))
            if (illustrated) transitDisc(Offset(x, 30.dp.toPx()), 7.5.dp.toPx(), approach, p.accent)
            else drawCircle(p.accent.copy(.66f), 3.dp.toPx(), Offset(x, 30.dp.toPx()))
        }.semantics(mergeDescendants = true) { },
    ) {
        Spacer(Modifier.width(30.dp))
        Column(Modifier.weight(1f).padding(top = 14.dp, end = 10.dp)) {
            IText(s.daysUntil(days), t.countdown)
            IText(dateFmt.format(Date(e.at)), t.mono, color = p.ink2)
            if (illustrated) IText(s.locked, t.bodySmall)
        }
        if (illustrated) Box(Modifier.weight(1f).aspectRatio(1.72f).padding(top = 4.dp)) {
            val paper = archivePaper(p)
            Ornament(Modifier.fillMaxSize()) {
                envelope(
                    Rect(0f, 0f, size.width, size.height),
                    EnvelopeLook(tone = SealTone.Sealed, printed = true),
                    p,
                    paper
                )
            }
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
    val showWrittenAt: Boolean = true,
    val detailLines: List<String> = emptyList(),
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
    actions: @Composable () -> Unit = {},
    onBack: () -> Unit,
    list: LazyListState,
    statusInset: Dp,
    bottomInset: Dp,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val env = Infoset.env
    val paper = archivePaper(p)
    var phase by remember(letter?.id) {
        mutableStateOf(if (letter?.openedAt !=
            null) {
            LetterPhase.Open
        } else {
            LetterPhase.Sealed
        })
    }
    val charge = remember(letter?.id) { Animatable(0f) }
    val seq = remember(letter?.id) { Animatable(if (phase == LetterPhase.Open) 1f else 0f) }
    val haptic = LocalHapticFeedback.current
    val still = env.reducedMotion || env.lowGpu || env.thermalSevere
    LaunchedEffect(letter?.id, letter?.openedAt) {
        if (letter?.openedAt == null) return@LaunchedEffect
        if (phase == LetterPhase.Sealed && !still) {
            phase = LetterPhase.Unsealing
            seq.animateTo(1f, tween(2300, easing = LinearEasing))
        } else {
            seq.snapTo(1f)
        }
        phase = LetterPhase.Open
    }
    fun unseal() {
        if (phase != LetterPhase.Sealed) return
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        onUnseal()
    }
    val reading = loaded && letter != null && phase == LetterPhase.Open && seq.value >= 1f
    Box(modifier.fillMaxSize().background(paper.ground).paperGrain(.06f, p.night)) {
        Column(Modifier.fillMaxSize()) {
            // Once open, the paper scrolls behind the floating controls instead of reserving a fixed bar.
            if (!reading) {
            Spacer(Modifier.height(statusInset))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                RoundBack(onBack, "返回信箱")
                IText(
                    when {
                        !loaded || letter == null -> "信件"
                        phase == LetterPhase.Open -> "已拆信件"
                        phase == LetterPhase.Unsealing -> "正在拆封"
                        else -> "待拆的信"
                    },
                    t.title,
                    Modifier.semantics { heading() },
                )
                Spacer(Modifier.weight(1f))
                if (phase == LetterPhase.Open) actions()
            }
            }
            when {
                !loaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Mono("正在取信…") }
                letter == null -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    if (onRetry != null) QuietAction(unavailable, onRetry)
                    else IText(unavailable, t.body.copy(color = p.ink2))
                }
                phase == LetterPhase.Open && seq.value >= 1f -> LetterPaper(letter, list, bottomInset, develop = 1f, topInset = statusInset + 62.dp)
                else -> BoxWithConstraints(Modifier.fillMaxSize()) {
                    val boxH = maxHeight
                    val s = seq.value * 2300f
                    val crack = window(s, 260f, 780f)
                    val flap = window(s, 420f, 940f)
                    val out = window(s, 700f, 1600f)
                    val unfold = window(s, 1500f, 2300f)
                    val envW = minOf(maxWidth * .82f, 420.dp)
                    Column(
                        Modifier.fillMaxSize().fadingScroll(rememberScrollState()).padding(bottom =
                            bottomInset + 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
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
                                .pointerInput(letter.id, phase, still) {
                                    if (phase != LetterPhase.Sealed) return@pointerInput
                                    detectTapGestures(onPress = {
                                        // Accessibility animation scale must never shorten a deliberate hold.
                                        coroutineScope {
                                            val hold = launch {
                                                delay(900)
                                                unseal()
                                            }
                                            val ring = launch {
                                                charge.snapTo(0f)
                                                if (!still) {
                                                    charge.animateTo(
                                                        1f,
                                                        tween(900, easing = LinearEasing)
                                                    )
                                                }
                                            }
                                            try {
                                                tryAwaitRelease()
                                            } finally {
                                                hold.cancel()
                                                ring.cancel()
                                                charge.snapTo(0f)
                                            }
                                        }
                                    })
                                }
                                .semantics {
                                    role = Role.Button
                                    contentDescription = "封蜡。长按拆开这封信"
                                    onClick(label = "拆封") {
                                        unseal()
                                        true
                                    }
                                },
                        ) {
                            Ornament(Modifier.fillMaxSize()) {
                                envelope(
                                    Rect(0f, 0f, size.width, size.height),
                                    EnvelopeLook(
                                        flap = flap,
                                        paperOut = out,
                                        crack = crack,
                                        charge = if (phase == LetterPhase.Unsealing) 1f - crack else charge.value,
                                        tone = SealTone.Ready
                                    ),
                                    p,
                                    paper
                                )
                            }
                        }
                        Spacer(Modifier.height(36.dp))
                        if (phase == LetterPhase.Sealed) {
                            IText("长按封蜡拆开", t.label)
                            Spacer(Modifier.height(10.dp))
                            PrimaryCapsule("拆封", { unseal() })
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
        if (reading) {
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .padding(top = statusInset + 6.dp, start = 12.dp, end = 12.dp)
                    .testTag("letter.reader.controls"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RoundBack(onBack, "返回信箱", alwaysGlass = true)
                Spacer(Modifier.weight(1f))
                actions()
            }
        }
    }
}

@Composable
private fun LetterPaper(letter: LetterUi, list: LazyListState, bottomInset: Dp, develop: Float, topInset: Dp = 0.dp) {
    val p = Infoset.palette
    val t = Infoset.type
    val paper = archivePaper(p)
    val paragraphs =
        remember(letter.body) { letter.body.split(Regex("\n\\s*\n")).map { it.trim() }.filter { it.isNotEmpty() } }
    FadingColumn(
        Modifier.fillMaxSize().testTag("letter.reader.body"),
        state = list,
        horizontalAlignment = Alignment.CenterHorizontally,
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp + topInset, bottom = 32.dp + bottomInset),
        fadeBottom = bottomInset + 20.dp,
    ) {
        item(key = "sheet") {
            Column(
                Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxWidth()
                    .thickSheet(RoundedCornerShape(4.dp), p.copy(sheet = paper.sheet), elevation = 10.dp)
                    .paperGrain(.07f, p.night)
                    .drawBehind {
                        // faint fold creases: the paper was folded in three
                        for (k in 1..2) {
                            drawLine(paper.fibre, Offset(0f, size.height * k / 3f), Offset(
                                size.width,
                                size.height * k / 3f
                            ), 1.dp.toPx())
                        }
                        drawLine(
                            p.gold.copy(alpha = .5f),
                            Offset(24.dp.toPx(), 0f),
                            Offset(24.dp.toPx(), size.height),
                            .75.dp.toPx()
                        )
                    }
                    .padding(start = 40.dp, end = 26.dp, top = 30.dp, bottom = 34.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                if (letter.showWrittenAt) Mono(dateFmt.format(Date(letter.writtenAt)), color = p.ink2)
                IText(
                    letter.title,
                    t.section.copy(fontSize = t.section.fontSize * 1.1f, color = paper.ink),
                    Modifier.semantics { heading() }
                )
                letter.detailLines.forEach { line ->
                    IText(line, t.label.copy(color = paper.ink.copy(alpha = .72f)))
                }
                letter.salutation?.takeIf { it.isNotBlank() }?.let {
                    IText(
                        it,
                        t.body.copy(color = paper.ink.copy(alpha = .72f)),
                        Modifier.developed(develop, 0)
                    )
                }
                paragraphs.forEachIndexed { i, para ->
                    IText(para, t.bodyLong.copy(color = paper.ink), Modifier.developed(develop, i + 1))
                }
                letter.signature?.takeIf { it.isNotBlank() }?.let {
                    IText(it, t.body.copy(
                        color = paper.ink.copy(alpha = .72f),
                        textAlign = TextAlign.End
                    ), Modifier.fillMaxWidth().developed(
                        develop,
                        paragraphs.size + 1
                    ))
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Ornament(Modifier.size(26.dp)) {
                        waxSeal(
                            Offset(size.width / 2, size.height / 2),
                            size.minDimension * .4f,
                            EnvelopeLook(tone = SealTone.Broken),
                            p
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    letter.openedAt?.let { Mono("拆于 " + dateFmt.format(Date(it)), color = p.ink2) }
                }
            }
        }
    }
}

/** Paragraph i develops 260 ms after the previous one while the sheet unfolds. */
private fun Modifier.developed(develop: Float, i: Int): Modifier =
    if (develop >= 1f) {
        this
    } else {
        graphicsLayer {
            val k = window(develop, (.15f + i * .12f).coerceAtMost(.8f), (.55f + i * .12f).coerceAtMost(1f))
            alpha = k
            translationY = (1f - k) * 6.dp.toPx()
        }.clearAndSetSemantics { }
    }
