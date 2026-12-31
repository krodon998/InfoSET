package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Calendar
import java.util.Date
import java.util.Locale

/*
 * 此刻 on the home page: one time river (a vertical rail), days grouped under large display
 * numerals, each moment a light paper sheet hung from the rail by a node. Photos are 16:10.
 * The sheet and the photo carry continuity keys; the detail page owns the other end.
 */

private val dayFmt = SimpleDateFormat("d", Locale.getDefault())
private val monthFmt = SimpleDateFormat("MMM", Locale.ENGLISH)
private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

fun timeLabel(at: Long?) = at?.let { timeFmt.format(Date(it)) } ?: "--:--"

fun dayKey(at: Long?): String {
    if (at == null) return "undated"
    val c = Calendar.getInstance().apply { timeInMillis = at }
    return "${c.get(Calendar.YEAR)}-${c.get(Calendar.DAY_OF_YEAR)}"
}

fun relativeDay(at: Long?, now: Long = System.currentTimeMillis()): String {
    if (at == null) return "未注明"
    val zone = ZoneId.systemDefault()
    val a = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val b = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val days = ChronoUnit.DAYS.between(a, b).toInt()
    return when (days) {
        0 -> "今天"
        1 -> "昨天"
        2 -> "前天"
        in 3..6 -> arrayOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")[a.dayOfWeek.value % 7]
        else -> if (a.year ==
            b.year) {
            "${a.monthValue} 月 ${a.dayOfMonth} 日"
        } else {
            "${a.year} 年 ${a.monthValue} 月 ${a.dayOfMonth} 日"
        }
    }
}

@Composable
fun DayHeader(at: Long?, count: Int, modifier: Modifier = Modifier) {
    val p = Infoset.palette
    val t = Infoset.type
    Row(modifier.fillMaxWidth().padding(top = 18.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
        Box(Modifier.width(RailInset), contentAlignment = Alignment.BottomCenter) {
            Ornament(Modifier.width(RailInset).height(44.dp)) {
                val x = size.width / 2
                drawLine(p.line, Offset(x, 0f), Offset(x, size.height), .75.dp.toPx())
                drawCircle(p.base, 4.5.dp.toPx(), Offset(x, size.height - 12.dp.toPx()))
                drawCircle(
                    p.line2,
                    4.5.dp.toPx(),
                    Offset(x, size.height - 12.dp.toPx()),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(.9.dp.toPx())
                )
            }
        }
        IText(at?.let { dayFmt.format(Date(it)) } ?: "·", t.display, Modifier.semantics { heading() })
        Spacer(Modifier.width(8.dp))
        Column(Modifier.padding(bottom = 6.dp)) {
            Mono(at?.let { monthFmt.format(Date(it)) } ?: "", micro = true)
            IText(relativeDay(at) + " · " + count + " 条", t.label)
        }
    }
}

val RailInset = 26.dp

/**
 * One moment hung on the rail. [onOpen] is fired with the photo id that was touched (or null
 * for the sheet) so the detail page knows which pixels to receive.
 */
@Composable
fun MomentSheet(
    moment: MomentUi,
    source: String,
    onOpen: (photoId: String?) -> Unit,
    modifier: Modifier = Modifier,
    first: Boolean = false,
    last: Boolean = false,
    revealProgress: Float = 1f,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val continuity = LocalObjectContinuity.current
    val painter = LocalPhotoPainter.current
    val sourceI = remember { MutableInteractionSource() }
    val pressed by sourceI.collectIsPressedAsState()
    val quiet = Infoset.env.reducedMotion || Infoset.env.lowGpu || Infoset.env.thermalSevere
    val contact by androidx.compose.animation.core.animateFloatAsState(
        if (pressed && !quiet) 1f else 0f, androidx.compose.animation.core.spring(.81f, 500f),
        label = "动态与时间轴",
    )
    val focused by sourceI.collectIsFocusedAsState()
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp).drawBehind {
            val x = RailInset.toPx() / 2
            val ny = 22.dp.toPx()
            drawLine(p.line, Offset(x, if (first) ny else 0f), Offset(x, if (last) ny else size.height), .75.dp.toPx())
            drawLine(p.line, Offset(x, ny), Offset(RailInset.toPx(), ny), .75.dp.toPx())
            val c = if (moment.aire) p.gold else p.accent
            val event = Offset(x, ny)
            val opening = (if (quiet) 0f else 1f - revealProgress.coerceIn(0f, 1f))
            val energy = maxOf(contact, opening)
            halo(event, (9f + 7f * energy).dp.toPx(), c.copy(alpha = .35f + .24f * energy))
            if (energy > .005f) {
                drawLine(c, event, Offset(x + (RailInset.toPx() - x) * energy, ny), 1.3.dp.toPx())
                drawCircle(c.copy(.56f * energy), (4f + 4f * energy).dp.toPx(), event,
                    style = Stroke(.7f.dp.toPx()))
            }
            drawCircle(p.base, 3.6.dp.toPx(), Offset(x, ny))
            drawCircle(
                c,
                3.6.dp.toPx(),
                Offset(x, ny),
                style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx())
            )
            drawCircle(c, 1.6.dp.toPx(), Offset(x, ny))
        },
    ) {
        Spacer(Modifier.width(RailInset))
        with(continuity) {
            Column(
                Modifier
                    .weight(1f)
                    .padding(bottom = 12.dp)
                    .continuous(panelKey(moment.id, source), bounds = true, cornerDp = 14f)
                    .pressSink(sourceI)
                    .focusRing(focused, shape)
                    .clip(shape)
                    .drawBehind {
                        drawRect(p.paper)
                        drawRect(Brush.verticalGradient(
                            listOf(Color.White.copy(alpha = if (p.night) .045f else .7f), Color.Transparent),
                            0f,
                            size.height * .4f
                        ))
                    }
                    .border(.75.dp, Brush.linearGradient(
                        listOf(if (moment.aire) p.gold.copy(.42f) else p.accent.copy(.29f),
                            p.lineFaint, p.lineFaint, p.line)
                    ), shape)
                    .clickable(
                        sourceI,
                        indication = null,
                        role = Role.Button,
                        onClickLabel = "查看动态"
                    ) { onOpen(moment.photos.firstOrNull()?.id) }
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    IdentityDot(moment.aire)
                    IText(moment.author, t.title, Modifier.weight(1f), maxLines = 1)
                    Mono(timeLabel(moment.publishedAt), color = p.ink2)
                    if (moment.demo) DemoTag()
                }
                val body = moment.body?.takeIf { it.isNotBlank() }
                if (body != null) {
                    IText(body, t.body, maxLines = 4)
                } else if (moment.photos.isEmpty()) {
                    IText("附件动态", t.bodySmall)
                }
                moment.photos.firstOrNull()?.let { photo ->
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .widthIn(max = 480.dp)
                            .aspectRatio(16f / 10f)
                            .continuous(photoKey(moment.id, photo.id, source), bounds = false, cornerDp = 8f)
                            .clip(RoundedCornerShape(8.dp))
                    ) {
                        painter.Paint(photo, Modifier.fillMaxWidth().aspectRatio(16f / 10f))
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (moment.likes > 0) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            GlyphIcon(Glyph.Heart, p.accent, size = 12.dp, filled = moment.liked)
                            IText(moment.likes.toString(), t.mono, color = p.ink2)
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        GlyphIcon(Glyph.Reply, p.accent, size = 12.dp)
                        IText("${moment.comments} 条评论", t.label.copy(color = p.accent))
                    }
                }
            }
        }
    }
}

@Composable
fun DemoTag(modifier: Modifier = Modifier) {
    val p = Infoset.palette
    Box(modifier.border(.75.dp, p.ink3, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp)) {
        Mono("视觉样片 · DEMO", micro = true, color = p.ink2)
    }
}

/** The inline composer: glass tool around a paper field. Publishing is the only primary action. */
@Composable
fun MomentComposer(
    draft: String,
    onDraft: (String) -> Unit,
    publishing: Boolean,
    failed: Boolean,
    onPublish: () -> Unit,
    modifier: Modifier = Modifier,
    fieldModifier: Modifier = Modifier,
    hasPhoto: Boolean = false,
    attachmentPicker: @Composable () -> Unit = {},
) {
    val p = Infoset.palette
    val t = Infoset.type
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier.fillMaxWidth().hairlineGlass(shape, p, elevation = 6.dp).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IdentityDot(aire = false)
            IText("新的此刻", t.title)
        }
        Box(Modifier.fillMaxWidth().heightIn(min = 72.dp)) {
            if (draft.isEmpty()) IText("写一条动态", t.body.copy(color = p.ink3))
            BasicTextField(
                value = draft,
                onValueChange = onDraft,
                readOnly = publishing,
                textStyle = t.body,
                cursorBrush = SolidColor(p.accent),
                maxLines = 6,
                modifier = fieldModifier.fillMaxWidth(),
            )
        }
        attachmentPicker()
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (failed) {
                IText("发布失败，内容已保留，可以再试一次。", t.label.copy(color = p.signal), Modifier.weight(1f))
            } else {
                Mono("${draft.length} 字", Modifier.weight(1f), micro = true)
            }
            PrimaryCapsule(if (publishing) "发布中…" else "发布", onPublish, enabled =
                (hasPhoto || draft.isNotBlank()) && !publishing)
        }
    }
}

@Composable
fun MomentComposerFullScreen(
    draft: String,
    onDraft: (String) -> Unit,
    publishing: Boolean,
    failed: Boolean,
    onPublish: () -> Unit,
    hasAttachment: Boolean,
    attachmentPicker: @Composable () -> Unit,
    editorTools: @Composable () -> Unit,
    onBack: () -> Unit,
    statusInset: Dp,
    bottomInset: Dp,
    fieldModifier: Modifier = Modifier,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val keyboard = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val tail = (bottomInset - keyboard).coerceAtLeast(0.dp)
    val bodyInput = remember { MutableInteractionSource() }
    val bodyFocused by bodyInput.collectIsFocusedAsState()
    val attachmentsOpen = remember { androidx.compose.runtime.mutableStateOf(false) }
    val previousHasAttachment = remember { androidx.compose.runtime.mutableStateOf(hasAttachment) }
    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu || Infoset.env.thermalSevere
    val opening = remember { androidx.compose.animation.core.Animatable(if (still) 1f else 0f) }
    androidx.compose.runtime.LaunchedEffect(still) {
        if (still) opening.snapTo(1f)
        else opening.animateTo(1f, androidx.compose.animation.core.tween(360))
    }

    androidx.compose.runtime.LaunchedEffect(hasAttachment) {
        if (attachmentsOpen.value && previousHasAttachment.value != hasAttachment) {
            attachmentsOpen.value = false
        }
        previousHasAttachment.value = hasAttachment
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(p.base.copy(alpha=1f))
            .semantics { paneTitle = "写一条动态" }
            .background(Brush.verticalGradient(listOf(p.accent.copy(.085f), Color.Transparent, p.gold.copy(.045f))))
            .drawBehind {
                val sweep=opening.value
                val pole = Offset(size.width * (.86f-.08f*sweep), 54.dp.toPx())
                halo(pole, size.width * .62f, p.accent, .12f)
                for (n in 0..2) {
                    drawCircle(
                        p.lineFaint,
                        size.width * (.45f + n * .024f),
                        pole,
                        style = Stroke(.6.dp.toPx())
                    )
                }
                if (sweep<1f) {
                    val point=Offset((.94f-.86f*sweep)*size.width,statusInset.toPx()+68.dp.toPx())
                    val alpha=kotlin.math.sin(sweep*TAU*.5f).coerceIn(0f,1f)
                    halo(point,22.dp.toPx(),p.glow,.55f*alpha)
                    drawLine(p.accent,point,Offset(size.width*.94f,point.y),.8.dp.toPx(),alpha=alpha)
                    fourStar(point,9.dp.toPx(),p.accent,alpha)
                }
                for (n in 1..38) {
                    val point = Offset(size.width * (n * 23 % 41) / 41f, (n * 43 % 204).dp.toPx())
                    fourStar(point, (if (n % 9 == 0) 3f else 1f).dp.toPx(), p.accent, .4f)
                }
            }
            .paperGrain(.045f, p.night)
            .testTag("moment.composer.fullscreen")
            .imePadding()
            .padding(top = statusInset),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundBack(onBack, label = "返回此刻")
            IText("此刻", t.section)
            Spacer(Modifier.weight(1f))
            MomentInkButton(
                if (publishing) "记下中…" else "记下此刻",
                onPublish,
                enabled = !publishing && (draft.isNotBlank() || hasAttachment),
            )
        }
        Column(
            Modifier
                .weight(1f)
                .align(Alignment.CenterHorizontally)
                .widthIn(max=720.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    alpha=.68f+.32f*opening.value
                    translationY=14.dp.toPx()*(1f-opening.value)
                }
                .fadingScroll(rememberScrollState())
                .padding(start = 22.dp, end = 22.dp, top = 12.dp, bottom = 12.dp + tail),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            BasicTextField(
                value = draft,
                onValueChange = onDraft,
                readOnly = publishing,
                textStyle = t.bodyLong,
                cursorBrush = SolidColor(p.accent),
                interactionSource = bodyInput,
                modifier = fieldModifier.fillMaxWidth()
                    .hairlineGlass(RoundedCornerShape(28.dp), p, if (p.night) .45f else .68f, 5.dp)
                    .background(p.paper.copy(alpha=1f),RoundedCornerShape(28.dp))
                    .padding(20.dp).heightIn(min = 196.dp).testTag("moment.composer.body"),
                decorationBox = { field ->
                    Box(Modifier.fillMaxWidth()) {
                        if (draft.isEmpty() && !bodyFocused) {
                            IText("这一刻的想法…", t.section.copy(color = p.ink3))
                        }
                        field()
                    }
                },
            )
            QuietAction(
                if (hasAttachment) "已添加附件" else "选择附件",
                { attachmentsOpen.value = true },
                modifier = Modifier.testTag("moment.composer.addAttachment")
                    .hairlineGlass(RoundedCornerShape(24.dp), p, elevation = 2.dp).padding(horizontal = 8.dp),
                enabled = !publishing,
                leading = { GlyphIcon(if (hasAttachment) Glyph.Book else Glyph.Import, p.accent) },
            )
            editorTools()
            if (failed) IText("没有记下，内容还在这里。", t.label.copy(color = p.signal))
        }
    }

    if (attachmentsOpen.value) {
        SoftwareAlertDialog(
            containerColor = p.paper,
            onDismissRequest = { attachmentsOpen.value = false },
            title = { IText("添加附件", t.title) },
            text = {
                Column(
                    Modifier.fillMaxWidth().fadingScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    attachmentPicker()
                }
            },
            confirmButton = {
                QuietAction("关闭", { attachmentsOpen.value = false })
            },
        )
    }
}

/** Keep the meridians behind the floating rail and leave the live cards clear. */
@Composable
internal fun HomeHorizon(modifier: Modifier = Modifier, clearance: Dp = 0.dp) {
    val palette = Infoset.palette
    Ornament(modifier.fillMaxWidth().height(HorizonHeight + clearance)) {
        horizon(
            androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height + 40.dp.toPx()),
            palette,
        )
    }
}

internal val HorizonHeight = 18.dp

@Composable
internal fun MomentInkButton(label: String, onClick: () -> Unit, enabled: Boolean = true) {
    val p = Infoset.palette
    val src = remember { MutableInteractionSource() }
    val held by src.collectIsPressedAsState()
    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu
    val phase = rememberAmbientSeconds(paused = still || !enabled)
    val depth by animateFloatAsState(if (held) 1f else 0f, label = "Moment nib")
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.heightIn(min = 48.dp).hairlineGlass(shape, p, if (p.night) .65f else .74f, 3.dp)
            .clip(shape).clickable(src, GlassPress(still, p.accent), enabled, role = Role.Button, onClick = onClick)
            .drawBehind {
                val x = 22.dp.toPx()
                val at = Offset(x, center.y)
                halo(at, x * (1.4f + depth), p.accent, if (enabled) .26f else .08f)
                val r = (10f + 3f * depth).dp.toPx()
                drawCircle(p.line2, r, at, style = Stroke(.75.dp.toPx()))
                val a = phase.value * .85f
                fourStar(
                    at + Offset(kotlin.math.cos(a), kotlin.math.sin(a)) * r,
                    3.dp.toPx(),
                    p.gold,
                    if (enabled) 1f else .4f
                )
                fourStar(at, 7.dp.toPx(), if (enabled) p.accent else p.ink3, .95f, p.glow)
            }.padding(start = 39.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { IText(label, Infoset.type.label, color = if (enabled) p.accent else p.ink3) }
}
