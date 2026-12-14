package me.rerere.rikkahub.ui.pages.software.visual

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Stable keys of the home list, in order. Used to restore the anchor after returning. */
fun homeItemKeys(
    moments: List<MomentUi>?,
    demo: List<MomentUi>,
    momentsOnly: Boolean = false
): List<String> = buildList {
    add("home")
    if (!momentsOnly) add("life")
    add("composer")
    if (moments.isNullOrEmpty()) {
        add("empty")
    } else {
        var day: String? = null
        moments.forEach { m ->
            val d = dayKey(m.publishedAt)
            if (d != day) {
                add("day:$d")
                day = d
            }
            add("post:" + m.id)
        }
    }
    if (demo.isNotEmpty()) {
        add("demo-head")
        demo.forEach { add("demo:" + it.id) }
    }
}

class HomeComposerState(
    val composing: Boolean,
    val onToggle: () -> Unit,
    val draft: String,
    val onDraft: (String) -> Unit,
    val publishing: Boolean,
    val failed: Boolean,
    val onPublish: () -> Unit,
    val hasPhoto: Boolean = false,
    val archive: @Composable () -> Unit = {},
    val sharedState: @Composable () -> Unit = {},
    val attachmentPicker: @Composable () -> Unit = {},
    val editorTools: @Composable () -> Unit = {},
    val onClose: () -> Unit = onToggle,
)

@Composable
fun InfosetHomeScreen(
    list: LazyListState,
    dateLabel: String,
    statusInset: Dp,
    bottomInset: Dp,
    nodes: List<HomeNode>,
    annotations: List<Triple<HomeNode, String, String?>>,
    caption: String,
    moments: List<MomentUi>?,
    timelineFailed: Boolean = false,
    demo: List<MomentUi>,
    composer: HomeComposerState,
    onOpenMoment: (moment: MomentUi, photoId: String?) -> Unit,
    onOpenChat: () -> Unit,
    showHorizon: Boolean,
    reveal: Float,
    modifier: Modifier = Modifier,
    composerField: Modifier = Modifier,
    momentsOnly: Boolean = false,
    activityTitle: String? = null,
    life: @Composable () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu
    val cardSource = if (momentsOnly) ObjectSource.MOMENT else ObjectSource.TIMELINE
    BackHandler(enabled = composer.composing) { composer.onClose() }
    val p = Infoset.palette
    val t = Infoset.type
    Box(modifier.fillMaxSize().background(p.base).paperGrain(.045f, p.night), contentAlignment = Alignment.TopCenter) {
        FadingColumn(
            modifier = Modifier.testTag("software.timeline").fillMaxSize(),
            fadeInset = statusInset,
            state = list,
            contentPadding = PaddingValues(
                bottom = when {
                    showHorizon -> HorizonHeight + bottomInset + 24.dp
                    momentsOnly -> bottomInset +
                        24.dp
                    else -> 24.dp
                }
            ),
        ) {
            item(key = "home") {
                if (momentsOnly) {
                    Spacer(Modifier.height(statusInset))
                } else {
                    Column(Modifier.fillMaxWidth()) {
                        HomeHero(
                            dateLabel,
                            nodes,
                            onOpenChat,
                            caption,
                            statusInset,
                            furniture = window(reveal, 0f, 1f),
                            activityTitle = activityTitle
                        )
                        Spacer(Modifier.height(12.dp))
                        HomeAnnotations(annotations, Modifier.widthIn(
                            max = 680.dp
                        ).align(Alignment.CenterHorizontally).graphicsLayer {
                            alpha = window(reveal, .1f, .8f)
                            translationY = (1f - window(reveal, .1f, .8f)) * 10.dp.toPx()
                        })
                    }
                }
            }
            if (!momentsOnly) {
                item(key = "life") {
                    Column(
                        Modifier.widthIn(max = 680.dp).fillMaxWidth().graphicsLayer {
                            alpha = window(reveal, .16f, .9f)
                            translationY = (1f - window(reveal, .16f, .9f)) * 10.dp.toPx()
                        }
                    ) {
                        life()
                    }
                }
            }
            item(key = "composer") {
                Column(
                    Modifier.widthIn(max = 680.dp).fillMaxWidth()
                        .padding(start = 22.dp, end = 22.dp, top = if (momentsOnly) 12.dp else 26.dp)
                        .graphicsLayer { alpha = window(reveal, .2f, 1f) },
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val action = if (composer.composing) {
                        "收起"
                    } else if (composer.draft.isEmpty()) {
                        "写一条"
                    } else {
                        "继续写"
                    }
                    if (momentsOnly) {
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            if (maxWidth < 286.dp || Infoset.env.fontScale > 1.2f) {
                                Column {
                                    IText("此刻", t.section, Modifier.semantics { heading() })
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        composer.archive()
                                        PrimaryCapsule(action, composer.onToggle)
                                    }
                                }
                            } else {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    PlateTitle("此刻", "Moments", Modifier.weight(1f), compact = true)
                                    composer.archive()
                                    PrimaryCapsule(action, composer.onToggle)
                                }
                            }
                        }
                    } else {
                        SectionHead("此刻", "", script = "Moments") {
                            QuietAction(
                                label = action,
                                onClick = composer.onToggle,
                                leading = { GlyphIcon(Glyph.Pen, p.accent, size = 15.dp) },
                            )
                        }
                    }
                    composer.sharedState()
                }
            }
            if (moments.isNullOrEmpty()) {
                item(key = "empty") {
                    Column(
                        Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 22.dp, vertical = 20.dp)
                    ) {
                        IText(
                            when {
                                moments == null -> "正在读取动态…"
                                timelineFailed -> "动态暂时没有读到。"
                                else -> "还没有已发布的动态。"
                            },
                            t.bodySmall
                        )
                    }
                }
            } else {
                val groups = moments.groupBy { dayKey(it.publishedAt) }
                var index = 0
                groups.forEach { (day, rows) ->
                    item(key = "day:$day") {
                        Column(Modifier.widthIn(max = 680.dp).padding(horizontal = 22.dp)) {
                            DayHeader(rows.first().publishedAt, rows.size)
                            DayOrbit(rows) { chosen ->
                                val target = homeItemKeys(moments, demo, momentsOnly).indexOf("post:" + chosen.id)
                                if (target >= 0) {
                                    scope.launch {
                                        if (still) list.scrollToItem(target) else list.animateScrollToItem(target)
                                    }
                                }
                            }
                        }
                    }
                    rows.forEachIndexed { i, m ->
                        val order = index++
                        item(key = "post:" + m.id) {
                            MomentSheet(
                                moment = m,
                                source = cardSource,
                                onOpen = { photo -> onOpenMoment(m, photo) },
                                modifier = Modifier
                                    .widthIn(max = 680.dp)
                                    .padding(horizontal = 22.dp)
                                    .graphicsLayer {
                                        val delay = minOf(order, 3) * .09f
                                        val pr = ((reveal - delay) / (1f - delay)).coerceIn(0f, 1f)
                                        alpha = pr
                                        translationY = (1f - pr) * 13.dp.toPx()
                                    }
                                    .testTag("moment:" + m.id),
                                first = false,
                                last = i == rows.lastIndex,
                            )
                        }
                    }
                }
            }
            if (demo.isNotEmpty()) {
                item(key = "demo-head") {
                    Column(
                        Modifier.widthIn(
                            max = 680.dp
                        ).fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 34.dp, bottom = 4.dp)
                    ) {
                        SectionHead("视觉样片", "DEMO VISUAL SOURCE · 非真实动态 · 不保存") { DemoTag() }
                        Spacer(Modifier.height(8.dp))
                        IText("真实动态还没有照片附件时，这里用程序生成的样片演示照片从原位展开、再缩回原位。", t.bodySmall)
                    }
                }
                demo.forEachIndexed { i, m ->
                    item(key = "demo:" + m.id) {
                        MomentSheet(
                            moment = m,
                            source = cardSource,
                            onOpen = { photo -> onOpenMoment(m, photo) },
                            modifier = Modifier.widthIn(max = 680.dp).padding(horizontal = 22.dp).padding(top = if (i ==
                                0) {
                                10.dp
                            } else {
                                0.dp
                            }).testTag("moment:" + m.id),
                            first = i == 0,
                            last = i == demo.lastIndex,
                        )
                    }
                }
            }
        }
        if (showHorizon) {
            HomeHorizon(Modifier.align(Alignment.BottomCenter), clearance = bottomInset)
        }
        if (composer.composing) {
            MomentComposerFullScreen(
                draft = composer.draft,
                onDraft = composer.onDraft,
                publishing = composer.publishing,
                failed = composer.failed,
                onPublish = composer.onPublish,
                hasAttachment = composer.hasPhoto,
                attachmentPicker = composer.attachmentPicker,
                editorTools = composer.editorTools,
                onBack = composer.onClose,
                statusInset = statusInset,
                bottomInset = bottomInset,
                fieldModifier = composerField,
            )
        }
    }
}
