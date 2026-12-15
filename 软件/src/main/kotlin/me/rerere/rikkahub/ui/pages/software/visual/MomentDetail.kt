package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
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
    val targetId: String? = null,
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
    historicalTimes: Map<String, String> = emptyMap(),
    onShareToChat: (() -> Unit)? = null,
    discussionSource: Modifier = Modifier,
    commentGlass: (@Composable (RoundedCornerShape) -> Modifier)? = null,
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
        } else {
            Modifier
        }
    }
    Box(Modifier.fillMaxSize().then(panel).drawBehind {
        val value = progress.value
        drawRect(p.base.copy(alpha = .9f * window(value, 0f, .4f) + .1f * window(value, .86f, 1f)))
    }.paperGrain(.04f, p.night)) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(statusInset))
            Row(
                Modifier.widthIn(max = 680.dp).fillMaxWidth().then(ink).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BackPill(backLabel, onBack)
                IText("动态", t.title, Modifier.weight(1f).semantics { heading() })
                if (moment != null && !moment.demo && onShareToChat != null) {
                    androidx.compose.material3.IconButton(
                        onClick = onShareToChat,
                        modifier = Modifier.testTag("software.moment.shareToChat")
                            .semantics { contentDescription = "分享到叙说" },
                    ) {
                        Canvas(Modifier.size(22.dp)) {
                            val s = size.minDimension
                            val stroke = Stroke(1.5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round,
                                join = StrokeJoin.Round)
                            drawPath(Path().apply {
                                moveTo(s * .30f, s * .38f)
                                lineTo(s * .14f, s * .38f)
                                lineTo(s * .14f, s * .89f)
                                lineTo(s * .86f, s * .89f)
                                lineTo(s * .86f, s * .38f)
                                lineTo(s * .70f, s * .38f)
                                moveTo(s * .50f, s * .61f)
                                lineTo(s * .50f, s * .06f)
                                moveTo(s * .32f, s * .24f)
                                lineTo(s * .50f, s * .06f)
                                lineTo(s * .68f, s * .24f)
                            }, p.ink, style = stroke)
                        }
                    }
                }
            }
            if (moment == null) {
                IText(if (loading) "正在读取动态…" else unavailableMessage ?: "这条动态已无法查看。", t.body, Modifier.padding(22.dp))
                return@Column
            }
            Discussion(
                modifier = Modifier.weight(1f).widthIn(max = 680.dp).fillMaxWidth(),
                list = list,
                source = discussionSource,
                controls = { height -> DetailComposer(composer, height, bottomInset, editorModifier, ink, commentGlass) },
            ) {
                item(key = "post") {
                    with(continuity) {
                        Column(
                            Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Row(
                                ink,
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                IdentityDot(moment.aire)
                                Column(Modifier.weight(1f)) {
                                    IText(moment.author, t.title, maxLines = 2)
                                    moment.publishedAt?.let { Mono(stampFmt.format(Date(it)), color = p.ink2) }
                                }
                                if (moment.demo) DemoTag()
                                ownerActions()
                            }
                            moment.photos.forEachIndexed { index, photo ->
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(4f / 3f)
                                        .continuous(
                                            photoKey(moment.id, photo.id, source),
                                            bounds = false,
                                            cornerDp = 14f
                                        )
                                        .clip(RoundedCornerShape(14.dp))
                                        .border(.75.dp, p.lineFaint, RoundedCornerShape(14.dp))
                                ) {
                                    painter.Paint(photo, Modifier.fillMaxSize())
                                    if (!Infoset.env.reducedMotion && !Infoset.env.lowGpu) {
                                        Ornament(Modifier.matchParentSize()) { eclipseRim(progress.value, p) }
                                    }
                                    if (moment.photos.size > 1) {
                                        Mono(
                                            "${index + 1} / ${moment.photos.size}",
                                            Modifier.align(Alignment.BottomEnd).then(ink).padding(10.dp)
                                                .background(p.abyss.copy(alpha = .72f), RoundedCornerShape(50))
                                                .padding(horizontal = 10.dp, vertical = 4.dp),
                                            color = androidx.compose.ui.graphics.Color.White,
                                        )
                                    }
                                }
                            }
                            Column(
                                Modifier.fillMaxWidth().then(ink),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                videoAttachments()
                                moment.body?.takeIf { it.isNotBlank() }?.let { IText(it, t.bodyDetail) }
                                ActionRow(moment, comments.count { !it.deleted }, onLike, onFavorite, onReaction)
                                if (interactionFailed) IText("互动未保存，请重试。", t.bodySmall)
                                Ornament(Modifier.fillMaxWidth().height(1.dp)) {
                                    metalRule(Offset(0f, 0f), Offset(size.width, 0f), p)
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
                        replying = c.id == composer.targetId && !c.deleted,
                        historicalTime = historicalTimes[c.id],
                        onReply = {
                            if (c.id == composer.targetId) composer.onCancelTarget() else onReply(c)
                        },
                        onDelete = if (!c.aire && !c.deleted &&
                            onDeleteComment != null) {
                            ({ onDeleteComment(c) })
                        } else {
                            null
                        },
                        modifier = Modifier.animateItem().then(ink),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActionRow(
    moment: MomentUi,
    comments: Int,
    onLike: (() -> Unit)?,
    onFavorite: (() -> Unit)?,
    onReaction: ((String) -> Unit)?
) {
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
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box {
            QuietAction(
                label = buildString {
                    if (current != null) {
                        append(current.second).append(" ").append(current.third)
                    } else {
                        append("喜欢")
                    }
                    append(" ").append(moment.likes)
                },
                onClick = { onLike?.invoke() },
                enabled = onLike != null,
                onLongClick = onReaction?.let { { choosing = true } },
                color = if (moment.liked) p.accent else p.ink2,
                leading = { if (current == null) GlyphIcon(Glyph.Heart, p.ink2, size = 16.dp) },
            )
            if (onReaction != null) {
                // The menu opens at the held button and remains scrollable on short screens.
                DropdownMenu(
                    expanded = choosing,
                    onDismissRequest = { choosing = false },
                    shape = RoundedCornerShape(22.dp),
                    containerColor = p.sheet,
                    modifier = Modifier.width(244.dp),
                ) {
                    FlowRow(
                        Modifier.padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        maxItemsInEachRow = 2,
                    ) {
                        for ((value, emoji, label) in choices) {
                            val selected = moment.reaction == value
                            QuietAction(
                                "$emoji $label",
                                {
                                    choosing = false
                                    onReaction(value)
                                },
                                modifier = Modifier.widthIn(min = 104.dp)
                                    .then(
                                        if (selected) {
                                            Modifier.background(
                                                p.lineFaint,
                                                RoundedCornerShape(14.dp)
                                            )
                                        } else {
                                            Modifier
                                        }
                                    ),
                                color = if (selected) p.accent else p.ink,
                            )
                        }
                    }
                    if (moment.reaction != null) {
                        QuietAction(
                            "取消当前回应",
                            {
                                choosing = false
                                onReaction(moment.reaction)
                            },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                            color = p.ink2,
                        )
                    }
                }
            }
        }
        Row(
            Modifier.heightIn(min = 48.dp).padding(horizontal = 8.dp).semantics { heading() },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            GlyphIcon(Glyph.Reply, p.ink2, size = 14.dp)
            IText("评论 $comments", Infoset.type.action.copy(color = p.ink2))
        }
        QuietAction(
            label = if (moment.favorite) "已收藏" else "收藏",
            onClick = { onFavorite?.invoke() },
            enabled = onFavorite != null,
            color = p.ink2,
            leading = {
                GlyphIcon(
                    Glyph.Star,
                    if (moment.favorite) p.gold else p.ink2,
                    size = 14.dp,
                    filled = moment.favorite
                )
            },
        )
    }
}

@Composable
private fun CommentRow(
    c: CommentUi,
    historicalTime: String?,
    arrived: Boolean,
    replying: Boolean,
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
                val light = if (replying) .85f else glow.value
                if (light > 0f) {
                    drawRoundRect(
                        p.accent.copy(alpha = .09f * light),
                        Offset(nx + 8.dp.toPx(), 2.dp.toPx()),
                        androidx.compose.ui.geometry.Size(size.width - nx - 8.dp.toPx(), size.height - 4.dp.toPx()),
                        androidx.compose.ui.geometry.CornerRadius(10.dp.toPx())
                    )
                    halo(Offset(nx, ny), 16.dp.toPx(), color, light)
                }
                drawCircle(p.base, 3.4.dp.toPx(), Offset(nx, ny))
                drawCircle(color, 3.4.dp.toPx(), Offset(nx, ny), style = Stroke(1.dp.toPx()))
                drawCircle(color, 1.5.dp.toPx(), Offset(nx, ny))
            }
            .padding(start = 7.dp + indent + 14.dp, top = 8.dp, bottom = 6.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            IText(
                c.parentAuthor?.let { c.author + " 回复 " + it } ?: c.author,
                t.title.copy(color = if (c.aire) p.ink else p.accent)
            )
            Mono(historicalTime ?: stampFmt.format(Date(c.createdAt)), color = p.ink2)
            IText(
                if (c.deleted) "这条评论已删除" else c.text.orEmpty(),
                if (c.deleted) t.bodySmall.copy(color = p.ink3) else t.body
            )
        }
        if (!c.deleted) {
            Column(horizontalAlignment = Alignment.End) {
                QuietAction("回复", onReply, Modifier.semantics { selected = replying })
                if (onDelete != null) QuietAction("删除", onDelete, color = p.ink2)
            }
        }
    }
}

private enum class DiscussionSlot { Controls, Feed }

/** Measure the floating controls before the list. Only the scrollable tail reserves
 * their height, including extra lines, errors and the current keyboard inset. */
@Composable
private fun Discussion(
    modifier: Modifier,
    list: LazyListState,
    source: Modifier,
    controls: @Composable (Dp) -> Unit,
    content: LazyListScope.() -> Unit,
) {
    // Stay at the end during keyboard and field growth. Never move an earlier reading position.
    LaunchedEffect(list) {
        var previous = 0
        var following = false
        snapshotFlow { list.layoutInfo.afterContentPadding to list.canScrollForward }.collect { (tail, more) ->
            val pin = following && more && tail > previous && !list.isScrollInProgress
            if (pin) {
                // Request the next placement instead of forcing a nested list measure.
                list.requestScrollToItem(
                    list.firstVisibleItemIndex,
                    list.firstVisibleItemScrollOffset + tail - previous,
                )
            }
            previous = tail
            following = tail > 0 && (!more || pin)
        }
    }
    SubcomposeLayout(modifier) { bounds ->
        val height = bounds.maxHeight.toDp()
        val bar = subcompose(DiscussionSlot.Controls) { controls(height) }.single()
            .measure(bounds.copy(minHeight = 0))
        val tail = bar.height.toDp() + 12.dp
        val feed = subcompose(DiscussionSlot.Feed) {
            FadingColumn(
                modifier = Modifier.fillMaxSize().then(source).testTag("software.discussion"),
                state = list,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = tail),
                content = content,
            )
        }.single().measure(bounds)
        layout(feed.width, feed.height) {
            feed.placeRelative(0, 0)
            bar.placeRelative(0, feed.height - bar.height, zIndex = 1f)
        }
    }
}

@Composable
private fun Modifier.commentLens(
    shape: RoundedCornerShape,
    glass: (@Composable (RoundedCornerShape) -> Modifier)?,
): Modifier {
    val p = Infoset.palette
    if (glass == null) return hairlineGlass(shape, p, .85f, 8.dp)
    return shadow(8.dp, shape, clip = false)
        .then(glass(shape))
        .hairlineGlass(shape, p, if (p.night) .26f else .38f, 0.dp)
}

@Composable
private fun DetailComposer(
    s: DetailComposerState,
    viewport: Dp,
    bottomInset: Dp,
    editorModifier: Modifier,
    modifier: Modifier,
    glass: (@Composable (RoundedCornerShape) -> Modifier)?,
) {
    val p = Infoset.palette
    val t = Infoset.type
    // Leave room for the end of the thread even when replying above a tall keyboard.
    // BasicTextField scrolls the remaining draft internally without truncating the text.
    val maxLines = with(LocalDensity.current) {
        val error = when {
            !s.targetAvailable -> 48.dp + 8.dp
            s.error -> t.label.lineHeight.toDp() + 12.dp + 8.dp
            else -> 0.dp
        }
        val room = viewport - bottomInset - error - 20.dp - 22.dp - 100.dp
        (room / t.body.lineHeight.toDp()).toInt().coerceIn(1, 5)
    }
    Column(
        modifier
            .fillMaxWidth()
            .padding(bottom = bottomInset)
            .testTag("software.comment.controls")
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier
                    .weight(1f)
                    .commentLens(RoundedCornerShape(30.dp), glass),
                contentAlignment = Alignment.CenterStart,
            ) {
                BasicTextField(
                    value = s.text,
                    onValueChange = s.onText,
                    readOnly = s.busy || !s.enabled,
                    textStyle = t.body,
                    cursorBrush = SolidColor(p.accent),
                    maxLines = maxLines,
                    decorationBox = { field ->
                        Box(
                            Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 19.dp, vertical = 11.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (s.text.isEmpty()) {
                                IText(
                                    s.disabledNote ?: if (s.targetLabel == null) "写评论" else "写回复",
                                    t.body.copy(color = p.ink2),
                                    Modifier.clearAndSetSemantics { },
                                )
                            }
                            field()
                        }
                    },
                    modifier = editorModifier.fillMaxWidth().testTag("software.comment.editor").semantics {
                        contentDescription = if (s.targetLabel == null) "写评论" else "写回复"
                        if (s.targetAvailable && !s.targetLabel.isNullOrBlank()) {
                            stateDescription = "回复对象为${s.targetLabel}"
                        }
                    },
                )
            }
            val ready = s.enabled && s.targetAvailable && !s.busy && s.text.isNotBlank()
            val source = remember { MutableInteractionSource() }
            val still = Infoset.env.reducedMotion || Infoset.env.lowGpu
            val tint = if (ready) p.accent else p.ink3
            Box(
                Modifier.size(50.dp).commentLens(CircleShape, glass)
                    .background(tint.copy(if (ready) .17f else .045f), CircleShape)
                    .clip(CircleShape)
                    .testTag("software.comment.send")
                    .semantics { contentDescription = if (s.busy) "发送中…" else "发送" }
                    .clickable(
                        source,
                        GlassPress(still, p.accent),
                        enabled = ready,
                        role = Role.Button,
                        onClick = s.onSend
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.size(23.dp)) {
                    val d = size.minDimension
                    val plane = Path().apply {
                        moveTo(.06f * d, .41f * d)
                        lineTo(.94f * d, .06f * d)
                        lineTo(.64f * d, .94f * d)
                        lineTo(.45f * d, .57f * d)
                        close()
                        moveTo(.45f * d, .57f * d)
                        lineTo(.94f * d, .06f * d)
                    }
                    drawPath(plane, tint, alpha = .16f)
                    drawPath(plane, tint, style = Stroke(1.65.dp.toPx(), join = StrokeJoin.Round))
                }
            }
        }
        if (!s.targetAvailable) {
            // Keep the draft bound until its author explicitly chooses a public comment.
            QuietAction(
                "原评论已失效，点此改为普通评论",
                s.onCancelTarget,
                Modifier.commentLens(RoundedCornerShape(18.dp), glass),
                enabled = !s.busy,
                color = p.signal,
            )
        } else if (s.error) {
            IText(
                "发送失败，文字已保留。",
                t.label.copy(color = p.signal),
                Modifier.commentLens(RoundedCornerShape(18.dp), glass)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
}

/** Text-only alias so tests and TalkBack can find "返回此间" as one node. */
fun Modifier.spokenAs(text: String): Modifier = semantics { this.text = AnnotatedString(text) }

@Suppress("unused")
private fun Modifier.fadeIn(p: Float) = graphicsLayer { alpha = p }
