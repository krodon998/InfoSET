package me.rerere.rikkahub.ui.pages.reading

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlin.math.*
import me.rerere.rikkahub.data.db.entity.ReadingAnnotationEntity
import me.rerere.rikkahub.data.repository.*

internal val markInks =
    listOf(Color(0xff9db9cb), Color(0xff9ebaaa), Color(0xffcb9fa9), Color(0xffcfb88c))

internal data class ReaderMark(val mode: Int = 0, val tint: Int = 0) {
    val code
        get() = (mode * markInks.size + tint).toString()

    companion object {
        fun decode(value: String?): ReaderMark {
            val i =
                value?.toIntOrNull()?.takeIf { it in 0 until 3 * markInks.size }
                    ?: return ReaderMark(2, 3)
            return ReaderMark(i / markInks.size, i % markInks.size)
        }
    }
}

internal data class ReaderChoice(val range: ReaderRange, val top: Float, val bottom: Float)

internal fun leafText(source: String, size: Float, line: Float, paragraph: Float): AnnotatedString =
    buildAnnotatedString {
        // Replace surplus separators with zero-width characters at the minimum only.
        // This keeps UTF-16 offsets identical for pagination, gestures, highlights and source quotes.
        val display = if (paragraph > 0f) source else buildString(source.length) {
            var blank = true
            for (ch in source) {
                append(if (blank && ch == '\n') '\u200b' else ch)
                if (ch == '\n') blank = true else if (!ch.isWhitespace()) blank = false
            }
        }
        append(display)
        // Vary the leading of each paragraph's final line without inserting characters.
        var from = 0
        for (i in display.indices) if (display[i] == '\n') {
            // Compact blank paragraphs only in layout. Quotes, anchors and source indices stay intact.
            if (paragraph < 1f && (from until i).all { display[it].isWhitespace() }) {
                val height = maxOf(1f, size * line * paragraph)
                addStyle(SpanStyle(fontSize = maxOf(1f, size * paragraph).sp), from, i + 1)
                addStyle(ParagraphStyle(lineHeight = height.sp), from, i + 1)
            } else if (from < i)
                addStyle(
                    ParagraphStyle(lineHeight = (size * line + paragraph * 5f).sp),
                    from,
                    i + 1,
                )
            from = i + 1
        }
    }

private fun DrawScope.strokeMark(
    layout: TextLayoutResult,
    start: Int,
    end: Int,
    mark: ReaderMark,
    ink: Color,
    partnerMark: Boolean = false,
) {
    if (end <= start) return
    // The partner's annotation is rendered distinctively; its source and tool schema do not change.
    val partnerInks = listOf(Color(0xffd4b679), Color(0xff92b8d6))
    if (mark.mode == 2) {
        if (partnerMark) drawPath(layout.getPathForRange(start, end), Brush.horizontalGradient(partnerInks), alpha = .32f)
        else drawPath(layout.getPathForRange(start, end), ink, alpha = .32f)
        return
    }
    for (i in layout.getLineForOffset(start)..layout.getLineForOffset(end - 1)) {
        val a = start.coerceAtLeast(layout.getLineStart(i))
        val b = end.coerceAtMost(layout.getLineEnd(i, visibleEnd = true))
        if (b <= a) continue
        val x = layout.getBoundingBox(a).left
        val right = layout.getBoundingBox(b - 1).right
        val y = layout.getLineBottom(i) - 2.dp.toPx()
        val width = 1.25.dp.toPx()
        val strokeBrush = if (partnerMark && right > x) Brush.horizontalGradient(partnerInks, x, right) else SolidColor(ink)
        if (mark.mode == 0) drawLine(strokeBrush, Offset(x, y), Offset(right, y), width, StrokeCap.Round)
        else {
            val step = 3.dp.toPx()
            val inkPath =
                Path().apply {
                    moveTo(x, y)
                    var cursor = x
                    var sign = 1
                    while (cursor < right) {
                        val dest = min(cursor + step, right)
                        quadraticTo((cursor + dest) * .5f, y + step * .71f * sign, dest, y)
                        sign = -sign
                        cursor = dest
                    }
                }
            drawPath(inkPath, strokeBrush, style = androidx.compose.ui.graphics.drawscope.Stroke(width))
        }
    }
}

@Composable
internal fun AnnotatableLeaf(
    section: ReadingSection,
    leaf: ReaderLeaf,
    styled: AnnotatedString,
    bodyStyle: TextStyle,
    notes: List<ReadingAnnotationEntity>,
    markOf: (String) -> ReaderMark,
    selection: ReaderChoice?,
    preview: ReaderMark?,
    c: LeafInk,
    select: (ReaderChoice) -> Unit,
    show: (ReadingAnnotationEntity, ReaderChoice) -> Unit,
    tap: (Float) -> Unit,
    modifier: Modifier = Modifier,
    existingSelection: Boolean = false,
) {
    var layout by remember(leaf, styled) { mutableStateOf<TextLayoutResult?>(null) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val annotations = notes
        .filter { it.sectionId == section.id && it.endOffset > leaf.start && it.startOffset < leaf.end }
        .map { note -> note to if (note.actorId == INFOSET_USER_ACTOR_ID) markOf(note.annotationId) else ReaderMark() }
    val selected =
        selection?.range?.takeUnless { existingSelection }?.takeIf {
            it.section == leaf.section && it.start >= leaf.start && it.end <= leaf.end
        }
    val activeRange by rememberUpdatedState(selected)
    val latestSelect by rememberUpdatedState(select)
    val latestTap by rememberUpdatedState(tap)
    val latestShow by rememberUpdatedState(show)
    val latestNotes by rememberUpdatedState(annotations)
    fun choose(r: ReaderRange?) {
        val result = layout ?: return
        if (r == null || section.text.substring(r.start, r.end).isBlank()) return
        val first = result.getBoundingBox(r.start - leaf.start)
        val last = result.getBoundingBox(r.end - leaf.start - 1)
        latestSelect(ReaderChoice(r, origin.y + first.top, origin.y + last.bottom))
    }
    Text(
        styled,
        style = bodyStyle,
        onTextLayout = { layout = it },
        modifier =
            modifier
                .onGloballyPositioned { origin = it.positionInRoot() }
                .drawWithContent {
                    val measured = layout
                    if (measured != null) {
                        for ((note, mark) in annotations) {
                            val a = max(note.startOffset, leaf.start) - leaf.start
                            val b = min(note.endOffset, leaf.end) - leaf.start
                            strokeMark(measured, a, b, mark, markInks[mark.tint], note.actorId != INFOSET_USER_ACTOR_ID)
                        }
                        if (selected != null) {
                            val a = selected.start - leaf.start
                            val b = selected.end - leaf.start
                            if (preview != null)
                                strokeMark(measured, a, b, preview, markInks[preview.tint])
                            else {
                                drawPath(measured.getPathForRange(a, b), c.accent, alpha = .3f)
                                drawCircle(
                                    c.accent,
                                    5.2.dp.toPx(),
                                    measured.getBoundingBox(a).topLeft,
                                )
                                drawCircle(
                                    c.accent,
                                    5.2.dp.toPx(),
                                    measured.getBoundingBox(b - 1).bottomRight,
                                )
                            }
                        }
                    }
                    drawContent()
                }
                .pointerInput(leaf,section.id) {
                    awaitEachGesture {
                        val down=awaitFirstDown(requireUnconsumed=false,pass=PointerEventPass.Initial)
                        val current=activeRange ?: return@awaitEachGesture
                        val result=layout ?: return@awaitEachGesture
                        val left=result.getBoundingBox(current.start-leaf.start)
                        val right=result.getBoundingBox(current.end-leaf.start-1)
                        val a=(left.topLeft-down.position).getDistance()
                        val b=(right.bottomRight-down.position).getDistance()
                        if(minOf(a,b)>24.dp.toPx()) return@awaitEachGesture
                        val leading=a<=b
                        val handle=if(leading) left.topLeft else right.bottomRight
                        val y=if(leading) left.center.y else right.center.y
                        down.consume()
                        while(true) {
                            val point=awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id==down.id } ?: break
                            point.consume()
                            if(!point.pressed) break
                            val delta=point.position-down.position
                            val raw=result.getOffsetForPosition(Offset(handle.x,y)+delta)+leaf.start
                            choose(if(leading) leaf.boundary(section.text,minOf(raw,current.end-1),current.end-1)
                                else leaf.boundary(section.text,current.start,maxOf(current.start,raw-1)))
                        }
                    }
                }
                .pointerInput(leaf, section.id) {
                    var first = leaf.start
                    detectDragGesturesAfterLongPress(
                        onDragStart = { at ->
                            first = (layout?.getOffsetForPosition(at) ?: 0) + leaf.start
                            choose(leaf.boundary(section.text,first,first))
                        }
                    ) { change, _ ->
                        val index =
                            layout?.getOffsetForPosition(change.position)
                                ?: return@detectDragGesturesAfterLongPress
                        choose(leaf.boundary(section.text, first, index + leaf.start))
                        change.consume()
                    }
                }
                .pointerInput(leaf, selection != null) {
                    detectTapGestures { at ->
                        val result = layout
                        // TextLayout returns the nearest insertion position, not necessarily the glyph
                        // that was touched. Check both sides, especially the final glyph of a leaf.
                        val hitIndex = result?.let { measured ->
                            val nearest = measured.getOffsetForPosition(at)
                            listOf(nearest, nearest - 1, nearest + 1)
                                .firstOrNull { it in 0 until styled.length && measured.getBoundingBox(it).contains(at) }
                                ?.plus(leaf.start)
                        }
                        val hit = if (hitIndex != null && selection == null) latestNotes
                            .lastOrNull { (note, _) -> hitIndex in note.startOffset until note.endOffset }?.first else null
                        if (hit != null && result != null) {
                            val first = result.getBoundingBox(maxOf(hit.startOffset, leaf.start) - leaf.start)
                            val last = result.getBoundingBox(minOf(hit.endOffset, leaf.end) - leaf.start - 1)
                            val range = ReaderRange(leaf.section, hit.startOffset.coerceIn(0, section.text.length), hit.endOffset.coerceIn(0, section.text.length))
                            latestShow(hit, ReaderChoice(range, origin.y + first.top, origin.y + last.bottom))
                        } else latestTap(at.x / size.width.coerceAtLeast(1))
                    }
                }
                .semantics {
                    customActions =
                        listOf(
                            CustomAccessibilityAction("选择这段文字") {
                                choose(leaf.boundary(section.text, leaf.start, leaf.end - 1))
                                true
                            }
                        )
                },
    )
}

@Composable
internal fun ChoiceBar(
    c: LeafInk,
    preview: ReaderMark?,
    setMode: (ReaderMark?) -> Unit,
    copy: () -> Unit,
    mark: (ReaderMark) -> Unit,
    note: () -> Unit,
    share: () -> Unit,
    modifier: Modifier,
    canStyle: Boolean = true,
) {
    Column(modifier.padding(horizontal = 6.dp).testTag("reading.selection")) {
        Row(Modifier.fillMaxWidth()) {
            val choices =
                listOf(
                    "复制" to copy,
                    "划线评" to { setMode(if (preview == null) ReaderMark() else null) },
                    "段评" to note,
                    "分享" to share,
                )
            for ((label, action) in choices.filter { canStyle || it.first != "划线评" }) {
                Box(
                    Modifier.weight(1f).heightIn(min = 46.dp).clickable(onClick = action),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (label == "划线评" && preview != null) c.accent else c.ink,
                    )
                }
            }
        }
        if (canStyle && preview != null) {
            HorizontalDivider(color = c.ink.copy(.10f))
            Row(Modifier.fillMaxWidth()) {
                listOf("直线", "波浪线", "高亮").forEachIndexed { i, name ->
                    Box(
                        Modifier.weight(1f).heightIn(min = 43.dp).clickable {
                            setMode(preview.copy(mode = i))
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            name,
                            fontSize = 14.sp,
                            color = if (i == preview.mode) c.accent else c.ink,
                        )
                    }
                }
            }
            HorizontalDivider(color = c.ink.copy(.10f))
            Row(Modifier.fillMaxWidth()) {
                markInks.forEachIndexed { i, color ->
                    Box(
                        Modifier.weight(1f)
                            .height(44.dp)
                            .clickable { mark(preview.copy(tint = i)) }
                            .semantics {
                                contentDescription = "保存" + listOf("蓝色", "绿色", "粉色", "金色")[i] + "标记"
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(20.dp)
                                .background(color, CircleShape)
                                .border(
                                    1.dp,
                                    if (preview.tint == i) c.ink else Color.Transparent,
                                    CircleShape,
                                )
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun MarginNote(
    c: LeafInk,
    thread: ReadingAnnotationEntity?,
    repository: ReadingRepository,
    busy: Boolean,
    partner: String,
    submit: (String) -> Unit,
) {
    var note by androidx.compose.runtime.saveable.rememberSaveable(thread?.annotationId, partner) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    Column(
        Modifier.fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (thread != null) {
            val comments by
                remember(thread.annotationId) { repository.observeComments(thread.annotationId) }
                    .collectAsState(initial = emptyList())
            Text("“" + thread.quote + "”", color = c.quiet)
            thread.note?.let {
                Text(
                    (if (thread.actorId == INFOSET_USER_ACTOR_ID) "我  " else "Aire  ") + it,
                    color = c.ink,
                )
            }
            comments
                .filter { it.actorId == INFOSET_USER_ACTOR_ID || it.actorId == partner }
                .forEach {
                    Text(
                        (if (it.actorId == INFOSET_USER_ACTOR_ID) "我  " else "Aire  ") + it.body,
                        color = c.ink,
                    )
                }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (thread == null) "段评" else "回复",
                Modifier.weight(1f),
                color = c.ink,
                fontWeight = FontWeight.Bold,
            )
            LeafAction(LeafGlyph.Save, "保存", c.accent, note.isNotBlank() && !busy) {
                submit(note.trim())
            }
        }
        BasicTextField(
            note,
            { note = it },
            modifier =
                Modifier.fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .focusRequester(focus)
                    .background(c.paper.copy(alpha = .65f), RoundedCornerShape(15.dp))
                    .padding(12.dp)
                    .testTag("reading.note")
                    .semantics { contentDescription = "段评正文" },
            textStyle = TextStyle(fontSize = 17.sp, color = c.ink),
            cursorBrush = SolidColor(c.accent),
            maxLines = 6,
        )
        if (thread == null) LaunchedEffect(focus) { focus.requestFocus() }
    }
}
