package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * 此刻 detail. The panel and the photo arrive from wherever the moment was picked up (timeline
 * sheet, home orbit, chat quote) and return there. Reading stays still: no ambient motion on this
 * page. The App's own verb is 「回复接线」: a reply is wired onto the comment it answers.
 */

private val stampFmt = SimpleDateFormat("MM.dd HH:mm", Locale.getDefault())

class DetailComposerState(
    val text: String,
    val onText: (String) -> Unit,
    val targetLabel: String?,
    val targetAvailable: Boolean,
    val onCancelTarget: () -> Unit,
    val busy: Boolean,
    val error: Boolean,
    val onSend: () -> Unit,
    val enabled: Boolean = true,
    val disabledNote: String? = null,
)

@Composable
fun MomentDetailScreen(
    moment: MomentUi?,
    loading: Boolean,
    unavailableMessage: String? = null,
    source: String,
    backLabel: String,
    onBack: () -> Unit,
    comments: List<CommentUi>,
    onReply: (CommentUi) -> Unit,
    onDeleteComment: ((CommentUi) -> Unit)? = null,
    list: LazyListState,
    composer: DetailComposerState,
    arrivedId: String?,
    statusInset: Dp,
    bottomInset: Dp,
    onLike: (() -> Unit)? = null,
    onFavorite: (() -> Unit)? = null,
    onReaction: ((String) -> Unit)? = null,
    interactionFailed: Boolean = false,
    videoAttachments: @Composable () -> Unit = {},
    ownerActions: @Composable () -> Unit = {},
    editorModifier: Modifier = Modifier,
    postId: String? = moment?.id,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val continuity = LocalObjectContinuity.current
    val painter = LocalPhotoPainter.current
    val progress = continuity.arrivalProgress()
    val ink = Modifier.graphicsLayer {
        val opacity = window(progress.value, .5f, .96f)
        alpha = opacity
        translationY = (1f - opacity) * 14.dp.toPx()
    }
    val panel = with(continuity) {
        if (postId != null && (loading || moment != null)) {
            Modifier.continuous(panelKey(postId, source), bounds = true, cornerDp = 0f)
        } else Modifier
    }
    Box(Modifier.fillMaxSize().then(panel).drawBehind {
        val value = progress.value
        drawRect(p.base.copy(alpha = .9f * window(value, 0f, .4f) + .1f * window(value, .86f, 1f)))
    }.paperGrain(.04f, p.night)) {
        Column(Modifier.fillMaxSize()) {
            Spacer(Modifier.height(statusInset))
            Row(
                Modifier.fillMaxWidth().widthIn(max = 680.dp).then(ink).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BackPill(backLabel, onBack)
                IText("Moment", t.script.copy(fontSize = t.script.fontSize * .8f))
                IText("此刻 · 动态", t.title, Modifier.semantics { heading() })
            }
            if (moment == null) {
                IText(if (loading) "正在读取动态…" else unavailableMessage ?: "这条动态已无法查看。", t.body, Modifier.padding(22.dp))
                return@Column
            }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().testTag("software.discussion"),
                state = list,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
            ) {
                item(key = "post") {
                    with(continuity) {
                        Column(
                            Modifier.fillMaxWidth().widthIn(max = 680.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Row(ink, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                IdentityDot(moment.aire)
                                IText(moment.author, t.title)
                                Mono(moment.publishedAt?.let { stampFmt.format(Date(it)) } ?: "", micro = true)
                                if (moment.demo) { Spacer(Modifier.weight(1f)); DemoTag() }
                            }
                            moment.photos.forEach { photo ->
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(4f / 3f)
                                        .continuous(photoKey(moment.id, photo.id, source), bounds = false, cornerDp = 6f)
                                        .clip(RoundedCornerShape(6.dp))
                                        .border(.75.dp, p.line2.copy(alpha = .5f), RoundedCornerShape(6.dp))
                                ) {
                                    painter.Paint(photo, Modifier.fillMaxSize())
                                    PhotoCaption(photo, Modifier.align(Alignment.BottomStart).then(ink))
                                }
                            }
                            Column(Modifier.fillMaxWidth().then(ink), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                videoAttachments()
                                IText(moment.body?.takeIf { it.isNotBlank() } ?: "附件动态", t.bodyDetail)
                                Box { ActionRow(moment, comments.count { !it.deleted }, onLike, onFavorite, onReaction) }
                                ownerActions()
                                if (interactionFailed) IText("互动未保存，请重试。", t.bodySmall)
                                Ornament(Modifier.fillMaxWidth().height(1.dp)) {
                                    metalRule(Offset(0f, 0f), Offset(size.width, 0f), p)
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IText("评论", t.section.copy(fontSize = t.section.fontSize * .8f), Modifier.semantics { heading() })
                                    Spacer(Modifier.width(10.dp))
                                    Mono("THREAD · ${comments.size}", micro = true)
                                }
                                if (comments.isEmpty()) IText("还没有评论。", t.bodySmall)
                            }
                        }
                    }
                }
                itemsIndexed(comments, key = { _, it -> "comment:" + it.id }) { _, c ->
                    CommentRow(
                        c,
                        arrived = c.id == arrivedId,
                        onReply = { onReply(c) },
                        onDelete = if (!c.aire && !c.deleted && onDeleteComment != null) ({ onDeleteComment(c) }) else null,
                        modifier = Modifier.animateItem().then(ink),
                    )
                }
            }
            DetailComposer(composer, bottomInset, editorModifier, ink)
        }
    }
}

@Composable
private fun PhotoCaption(photo: PhotoUi, modifier: Modifier) {
    val p = Infoset.palette
    Row(
        modifier.padding(10.dp).background(p.abyss.copy(alpha = .55f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Mono("PH · ${photo.id}" + if (photo.specimen != null) " · SPECIMEN" else "", micro = true, color = androidx.compose.ui.graphics.Color.White.copy(alpha = .85f))
    }
}

@Composable
private fun ActionRow(moment: MomentUi, comments: Int, onLike: (() -> Unit)?, onFavorite: (() -> Unit)?, onReaction: ((String) -> Unit)?) {
    val p = Infoset.palette
    var choosing by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val choices = listOf(
        Triple("LIKE", "👍", "喜欢"),
        Triple("HEART", "❤️", "爱心"),
        Triple("LAUGH", "😂", "笑"),
        Triple("WOW", "😮", "哇"),
        Triple("HUG", "🥺", "抱抱"),
        Triple("CELEBRATE", "🎉", "庆祝"),
    )
    val current = choices.firstOrNull { it.first == moment.reaction }
    if (choosing && onReaction != null) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { choosing = false }) {
            Column(Modifier.background(p.base, RoundedCornerShape(12.dp)).padding(16.dp)) {
                IText("选择回应", Infoset.type.title)
                IText("每个人对一条动态只保留一个当前回应。", Infoset.type.bodySmall)
                for ((value, emoji, label) in choices) {
                    QuietAction(
                        emoji + " " + label + if (moment.reaction == value) " · 当前" else "",
                        { choosing = false; onReaction(value) },
                        color = if (moment.reaction == value) p.accent else p.ink2,
                    )
                }
                if (moment.reaction != null) {
                    QuietAction("取消当前回应", {
                        choosing = false
                        onReaction(moment.reaction)
                    }, color = p.ink3)
                }
                QuietAction("关闭", { choosing = false })
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        QuietAction(
            label = buildString {
                if (current != null) append(current.second).append(" ").append(current.third)
                else append("喜欢")
                append(" ").append(moment.likes)
            },
            onClick = { onLike?.invoke() },
            enabled = onLike != null,
            onLongClick = onReaction?.let { { choosing = true } },
            color = if (moment.liked) p.accent else p.ink2,
            leading = { GlyphIcon(Glyph.Heart, if (moment.liked) p.accent else p.ink2, size = 14.dp, filled = moment.liked) },
        )
        Row(Modifier.heightIn(min = 44.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlyphIcon(Glyph.Reply, p.ink2, size = 14.dp)
            IText("评论 $comments", Infoset.type.action.copy(color = p.ink2))
        }
        QuietAction(
            label = if (moment.favorite) "已收藏" else "收藏",
            onClick = { onFavorite?.invoke() },
            enabled = onFavorite != null,
            color = p.ink2,
            leading = { GlyphIcon(Glyph.Star, if (moment.favorite) p.gold else p.ink2, size = 14.dp, filled = moment.favorite) },
        )
    }
}

@Composable
private fun CommentRow(
    c: CommentUi,
    arrived: Boolean,
    onReply: () -> Unit,
    onDelete: (() -> Unit)?,
    modifier: Modifier,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val env = Infoset.env
    val glow = remember(c.id) { Animatable(if (arrived && !env.reducedMotion) 1f else 0f) }
    LaunchedEffect(arrived) {
        if (arrived && !env.reducedMotion) {
            glow.snapTo(1f)
            glow.animateTo(0f, tween(1200, delayMillis = 400, easing = InfosetMotion.Std))
        }
    }
    val indent = (minOf(c.depth, 3) * 18).dp
    val color = if (c.aire) p.gold else p.accent
    Row(
        modifier
            .fillMaxWidth()
            .widthIn(max = 680.dp)
            .drawBehind {
                val rail = 7.dp.toPx()
                drawLine(p.line, Offset(rail, 0f), Offset(rail, size.height), .75.dp.toPx())
                val nx = rail + indent.toPx()
                val ny = 20.dp.toPx()
                if (c.depth > 0) {
                    // 回复接线: an elbow from the parent's rail to this node
                    val path = Path().apply {
                        moveTo(nx - 18.dp.toPx(), 0f)
                        quadraticTo(nx - 18.dp.toPx(), ny, nx, ny)
                    }
                    drawPath(path, p.line2.copy(alpha = .6f), style = Stroke(.75.dp.toPx()))
                } else {
                    drawLine(p.line, Offset(rail, ny), Offset(nx, ny), .75.dp.toPx())
                }
                if (glow.value > 0f) {
                    drawRoundRect(p.accent.copy(alpha = .09f * glow.value), Offset(nx + 8.dp.toPx(), 2.dp.toPx()),
                        androidx.compose.ui.geometry.Size(size.width - nx - 8.dp.toPx(), size.height - 4.dp.toPx()),
                        androidx.compose.ui.geometry.CornerRadius(10.dp.toPx()))
                    halo(Offset(nx, ny), 16.dp.toPx(), color, glow.value)
                }
                drawCircle(p.base, 3.4.dp.toPx(), Offset(nx, ny))
                drawCircle(color, 3.4.dp.toPx(), Offset(nx, ny), style = Stroke(1.dp.toPx()))
                drawCircle(color, 1.5.dp.toPx(), Offset(nx, ny))
            }
            .padding(start = 7.dp + indent + 14.dp, top = 8.dp, bottom = 6.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IText(c.parentAuthor?.let { c.author + " 回复 " + it } ?: c.author, t.title.copy(color = if (c.aire) p.ink else p.accent))
                Mono(stampFmt.format(Date(c.createdAt)), micro = true)
            }
            IText(if (c.deleted) "这条评论已删除" else c.text.orEmpty(), if (c.deleted) t.bodySmall.copy(color = p.ink3) else t.body)
        }
        if (!c.deleted) {
            Column(horizontalAlignment = Alignment.End) {
                QuietAction("回复", onReply)
                if (onDelete != null) QuietAction("删除", onDelete, color = p.ink3)
            }
        }
    }
}

@Composable
private fun DetailComposer(s: DetailComposerState, bottomInset: Dp, editorModifier: Modifier, modifier: Modifier = Modifier) {
    val p = Infoset.palette
    val t = Infoset.type
    val shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    Column(
        modifier
            .fillMaxWidth()
            .thickSheet(shape, p, elevation = 16.dp)
            .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp + bottomInset),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (s.targetLabel != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlyphIcon(Glyph.Reply, p.accent, size = 13.dp)
                IText(if (s.targetAvailable) "回复 " + s.targetLabel else "原评论已无法回复", t.label.copy(color = p.accent), Modifier.weight(1f))
                QuietAction("取消回复", s.onCancelTarget, enabled = !s.busy, color = p.ink2)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .hairlineGlass(RoundedCornerShape(22.dp), p, elevation = 0.dp)
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (s.text.isEmpty()) {
                    IText(
                        s.disabledNote ?: if (s.targetLabel == null) "写评论" else "写回复",
                        t.body.copy(color = p.ink3),
                        Modifier.clearAndSetSemantics { },
                    )
                }
                BasicTextField(
                    value = s.text,
                    onValueChange = s.onText,
                    readOnly = s.busy || !s.enabled,
                    textStyle = t.body,
                    cursorBrush = SolidColor(p.accent),
                    maxLines = 5,
                    modifier = editorModifier.fillMaxWidth().testTag("software.comment.editor").semantics {
                        contentDescription = if (s.targetLabel == null) "写评论" else "写回复"
                    },
                )
            }
            PrimaryCapsule(if (s.busy) "发送中…" else "发送", s.onSend, enabled = s.enabled && s.targetAvailable && !s.busy && s.text.isNotBlank())
        }
        if (s.error) IText("发送失败，文字已保留。", t.label.copy(color = p.signal))
    }
}

/** Text-only alias so tests and TalkBack can find "返回此间" as one node. */
fun Modifier.spokenAs(text: String): Modifier = semantics { this.text = AnnotatedString(text) }

@Suppress("unused")
private fun Modifier.fadeIn(p: Float) = graphicsLayer { alpha = p }
