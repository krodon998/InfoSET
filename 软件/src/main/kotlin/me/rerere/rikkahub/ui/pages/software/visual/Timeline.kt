package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
    val focused by sourceI.collectIsFocusedAsState()
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp).drawBehind {
            val x = RailInset.toPx() / 2
            val ny = 22.dp.toPx()
            drawLine(p.line, Offset(x, if (first) ny else 0f), Offset(x, if (last) ny else size.height), .75.dp.toPx())
            drawLine(p.line, Offset(x, ny), Offset(RailInset.toPx(), ny), .75.dp.toPx())
            val c = if (moment.aire) p.gold else p.accent
            halo(Offset(x, ny), 9.dp.toPx(), c.copy(alpha = .35f))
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
                    .border(.75.dp, p.lineFaint, shape)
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
    val bodyInput = remember { MutableInteractionSource() }
    val bodyFocused by bodyInput.collectIsFocusedAsState()
    val attachmentsOpen = remember { androidx.compose.runtime.mutableStateOf(false) }
    val previousHasAttachment = remember { androidx.compose.runtime.mutableStateOf(hasAttachment) }

    androidx.compose.runtime.LaunchedEffect(hasAttachment) {
        if (attachmentsOpen.value && previousHasAttachment.value != hasAttachment) {
            attachmentsOpen.value = false
        }
        previousHasAttachment.value = hasAttachment
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(p.base)
            .paperGrain(.045f, p.night)
            .testTag("moment.composer.fullscreen")
            .padding(top = statusInset),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundBack(onBack, label = "返回此刻")
            Spacer(Modifier.weight(1f))
            PrimaryCapsule(
                if (publishing) "记下中…" else "记下此刻",
                onPublish,
                enabled = !publishing && (draft.isNotBlank() || hasAttachment),
            )
        }
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            BasicTextField(
                value = draft,
                onValueChange = onDraft,
                readOnly = publishing,
                textStyle = t.bodyLong,
                cursorBrush = SolidColor(p.accent),
                interactionSource = bodyInput,
                modifier = fieldModifier.fillMaxWidth().heightIn(min = 180.dp).testTag("moment.composer.body"),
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
                    .background(p.lineFaint, RoundedCornerShape(16.dp)).padding(horizontal = 6.dp),
                enabled = !publishing,
                leading = { GlyphIcon(if (hasAttachment) Glyph.Book else Glyph.Import, p.accent) },
            )
            editorTools()
            if (failed) IText("没有记下，内容还在这里。", t.label.copy(color = p.signal))
        }
        Spacer(Modifier.height(bottomInset))
    }

    if (attachmentsOpen.value) {
        androidx.compose.material3.AlertDialog(
            containerColor = p.paper,
            onDismissRequest = { attachmentsOpen.value = false },
            title = { IText("添加附件", t.title) },
            text = {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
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

/** Bottom of 此间: the horizon and the chat capsule standing on it. */
@Composable
fun HorizonDock(onOpenChat: () -> Unit, modifier: Modifier = Modifier, shimmer: Float = 0f, clearance: Dp = 0.dp) {
    val p = Infoset.palette
    val t = Infoset.type
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val shape = RoundedCornerShape(30.dp)
    val height = HorizonHeight + clearance
    Box(modifier.fillMaxWidth().height(height), contentAlignment = Alignment.BottomCenter) {
        Ornament(Modifier.fillMaxWidth().height(height)) {
            horizon(
                androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height + 40.dp.toPx()),
                p,
                shimmer = shimmer
            )
        }
        Row(
            Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = clearance + 9.dp)
                .heightIn(min = 52.dp)
                .pressSink(source)
                .focusRing(focused, shape)
                .hairlineGlass(shape, p, tint = if (p.night) .55f else .86f, elevation = 12.dp)
                .clip(shape)
                .clickable(source, indication = null, role = Role.Button, onClickLabel = "打开叙说", onClick = onOpenChat)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            Ornament(Modifier.width(18.dp).height(18.dp)) {
                aireCore(
                    Offset(size.width / 2, size.height / 2),
                    size.minDimension * .36f,
                    p,
                    spin = .5f,
                    starAlpha = .9f,
                    detail = .5f
                )
            }
            IText("对 Aire 说…", t.body.copy(color = p.ink2), Modifier.weight(1f))
            GlyphIcon(Glyph.Arrow, p.accent, size = 16.dp)
        }
    }
}

val HorizonHeight = 84.dp
