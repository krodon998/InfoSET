package me.rerere.rikkahub.ui.pages.reading

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlin.math.*
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.db.entity.ReadingItemEntity
import me.rerere.rikkahub.data.db.entity.ReadingProgressEntity
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.ReadingRepository
import me.rerere.rikkahub.ui.pages.software.visual.*

@Composable
internal fun ShelfGallery(
    books: List<ReadingItemEntity>,
    marks: Map<String, List<ReadingProgressEntity>>,
    actor: String,
    repository: ReadingRepository,
    focus: String?,
    select: (String) -> Unit,
    seriesTitle: (ReadingItemEntity) -> String?,
    read: (String) -> Unit,
    favorite: (ReadingItemEntity) -> Unit,
    group: (ReadingItemEntity) -> Unit,
) {
    if (books.isEmpty()) return
    val p = Infoset.palette
    val env = Infoset.env
    val quiet = env.reducedMotion || env.lowGpu || env.thermalSevere
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val pager =
        rememberPagerState(
            initialPage = books.indexOfFirst { it.readingItemId == focus }.coerceAtLeast(0)
        ) {
            books.size
        }
    val index = pager.currentPage.coerceIn(books.indices)
    val featured = books[index]
    val fontScale = LocalDensity.current.fontScale
    val band = (72f * fontScale.coerceIn(1f, 1.45f)).dp
    val clock = rememberAmbientSeconds(paused = quiet)
    LaunchedEffect(pager.settledPage, books) {
        val settled = books.getOrNull(pager.settledPage) ?: return@LaunchedEffect
        if (focus != null && focus != settled.readingItemId && !quiet)
            haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
        select(settled.readingItemId)
    }
    val shelf: @Composable () -> Unit = {
        BoxWithConstraints(
            Modifier.fillMaxWidth().drawBehind {
                val end = size.height - 15.dp.toPx()
                val c = Offset(center.x, end)
                halo(c, size.width * .65f, p.accent, .13f)
                for (i in 0..4) {
                    val a = size.width * (.25f + i * .072f)
                    drawCircle(p.accent, a, c, alpha = .115f, style = Stroke(.58.dp.toPx()))
                }
                for (i in 0..72) {
                    val d = Offset(cos(i * TAU / 144), -sin(i * TAU / 144))
                    drawLine(
                        p.accent,
                        c + d * size.width * .46f,
                        c + d * size.width * (if (i % 6 == 0) .488f else .47f),
                        .6.dp.toPx(),
                        alpha = .36f,
                    )
                }
                drawRect(
                    Brush.verticalGradient(
                        listOf(p.line2, p.line, Color.Transparent),
                        end,
                        size.height,
                    ),
                    Offset(0f, end),
                    Size(size.width, size.height - end),
                )
                drawLine(p.gold, Offset(0f, end), Offset(size.width, end), .86.dp.toPx())
            }
        ) {
            val padding = ((maxWidth - band) / 2).coerceAtLeast(0.dp)
            HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxWidth().height(268.dp).testTag("reading.rail"),
                pageSize = PageSize.Fixed(band),
                contentPadding =
                    PaddingValues(start = padding, end = padding, top = 12.dp, bottom = 16.dp),
                key = { books[it].readingItemId },
                verticalAlignment = Alignment.Bottom,
            ) { i ->
                val book = books[i]
                val rows = marks[book.readingItemId].orEmpty()
                Box(
                    Modifier.fillMaxWidth().graphicsLayer {
                        val offset =
                            (i - pager.currentPage - pager.currentPageOffsetFraction).coerceIn(
                                -3f,
                                3f,
                            )
                        val front = (1f - abs(offset)).coerceIn(0f, 1f)
                        if (!quiet) {
                            cameraDistance = 10f * density
                            rotationY = -offset * 10f
                            rotationZ = offset * 1.35f
                            translationY = -front * 14.dp.toPx()
                            scaleX = .91f + .09f * front
                            scaleY = .93f + .07f * front
                            transformOrigin = TransformOrigin(.5f, 1f)
                        }
                        alpha = 1f - .11f * abs(offset)
                    },
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    StandingBook(
                        book,
                        repository,
                        i == index,
                        rows.find { it.actorId == INFOSET_USER_ACTOR_ID }?.progress ?: 0f,
                        rows.find { it.actorId == actor }?.progress ?: 0f,
                    ) {
                        if (i == index && !pager.isScrollInProgress) read(book.readingItemId)
                        else
                            scope.launch {
                                if (quiet) pager.scrollToPage(i) else pager.animateScrollToPage(i)
                            }
                    }
                }
            }
            Canvas(Modifier.align(Alignment.TopCenter).size(26.dp)) {
                fourStar(center, 8.dp.toPx(), p.gold, glow = p.glow)
            }
        }
    }
    val details: @Composable () -> Unit = {
        AnimatedContent(
            targetState = featured,
            contentKey = { it.readingItemId },
            transitionSpec = {
                (fadeIn(tween(if (quiet) 0 else 240)) +
                        slideInVertically(tween(if (quiet) 0 else 260)) { it / 9 })
                    .togetherWith(fadeOut(tween(if (quiet) 0 else 115)))
            },
            label = "Selected volume",
        ) { book ->
            val rows = marks[book.readingItemId].orEmpty()
            val mine = rows.find { it.actorId == INFOSET_USER_ACTOR_ID }
            val theirs = rows.find { it.actorId == actor }
            Column(
                Modifier.fillMaxWidth().padding(vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier.width(77.dp)
                            .height(106.dp)
                            .graphicsLayer {
                                rotationY = if (quiet) 0f else -13f
                                cameraDistance = 12f * density
                                shadowElevation = 6.dp.toPx()
                                shape = RoundedCornerShape(2.dp, 7.dp, 7.dp, 2.dp)
                                clip = true
                            }
                            .background(
                                Brush.linearGradient(
                                    listOf(Color(0xFF102348), Color(0xFF294C7D), Color(0xFF0C162F))
                                )
                            )
                            .clickable(onClickLabel = "打开" + book.title) {
                                read(book.readingItemId)
                            }
                            .drawBehind {
                                val gold = Color(0xFFF5D8A2)
                                val a = book.readingItemId.hashCode().ushr(12) % 100 * .063f
                                val t = clock.value * .28f + a
                                drawRect(
                                    Brush.horizontalGradient(
                                        listOf(
                                            Color.Black.copy(.42f),
                                            Color.White.copy(.25f),
                                            Color.Transparent,
                                        ),
                                        0f,
                                        11.dp.toPx(),
                                    )
                                )
                                val inset = 7.dp.toPx()
                                drawRect(
                                    gold,
                                    Offset(inset, inset),
                                    Size(size.width - inset * 2, size.height - inset * 2),
                                    alpha = .6f,
                                    style = Stroke(.72.dp.toPx()),
                                )
                                for (j in 0..45) {
                                    val pos =
                                        center +
                                            Offset(cos(j * 2.4f + a), sin(j * 2.4f + a) * 1.46f) *
                                                sqrt(j / 46f) *
                                                size.width *
                                                .39f
                                    drawCircle(gold, .72.dp.toPx(), pos, alpha = .67f)
                                }
                                ringedWorld(
                                    center,
                                    size.width * .183f,
                                    t,
                                    Color(0xFF7DB6FF),
                                    gold,
                                    1f,
                                )
                                fourStar(Offset(center.x, inset), 5.dp.toPx(), gold)
                            }
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            seriesTitle(book) ?: book.author ?: book.sourceKind.uppercase(),
                            color = p.ink2,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            book.title,
                            Modifier.clickable { read(book.readingItemId) },
                            fontFamily = FontFamily.Serif,
                            style = MaterialTheme.typography.headlineSmall,
                            color = p.ink,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(15.dp),
                        ) {
                            Text(
                                "我  " + (mine?.let { "${(it.progress*100).toInt()}%" } ?: "未读"),
                                color = p.accent,
                            )
                            Text(
                                "Aire  " +
                                    (theirs?.let { "${(it.progress*100).toInt()}%" } ?: "未读"),
                                color = p.gold,
                            )
                        }
                    }
                }
                Canvas(Modifier.fillMaxWidth().height(11.dp)) {
                    drawLine(
                        p.line,
                        Offset(0f, center.y),
                        Offset(size.width, center.y),
                        .75.dp.toPx(),
                    )
                    for (i in 0..40) {
                        val h = (if (i % 5 == 0) 3 else 1).dp.toPx()
                        val x = size.width * i / 40f
                        drawLine(
                            p.line2,
                            Offset(x, center.y - h),
                            Offset(x, center.y + h),
                            .55.dp.toPx(),
                        )
                    }
                    listOf(mine to p.accent, theirs to p.gold).forEachIndexed { i, (mark, ink) ->
                        if (mark != null) {
                            val d = Offset(0f, if (i == 0) 2.dp.toPx() else -2.dp.toPx())
                            val end =
                                Offset(size.width * mark.progress.coerceIn(0f, 1f), center.y) + d
                            drawLine(ink, Offset(0f, center.y) + d, end, 1.5.dp.toPx())
                            fourStar(end, 4.dp.toPx(), ink)
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Button(
                        onClick = { read(book.readingItemId) },
                        modifier = Modifier.testTag("reading.book." + book.readingItemId),
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = p.accent,
                                contentColor = p.base,
                            ),
                    ) {
                        Text(if (mine == null) "开始读" else "继续读")
                    }
                    TextButton(onClick = { favorite(book) }) {
                        Text(if (book.favorite) "★ 已收藏" else "☆ 收藏", color = p.ink)
                    }
                    TextButton(onClick = { group(book) }) { Text("分组", color = p.ink2) }
                    var show by remember { mutableStateOf(false) }
                    Box {
                        TextButton(onClick = { show = true }) { Text("来源", color = p.ink2) }
                        DropdownMenu(expanded = show, onDismissRequest = { show = false }) {
                            Text(
                                "v" +
                                    book.documentVersion +
                                    " · " +
                                    book.sourcePath.substringAfterLast('/'),
                                Modifier.padding(14.dp),
                            )
                        }
                    }
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 670.dp)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                Box(Modifier.weight(1f)) { shelf() }
                Box(Modifier.weight(1f)) { details() }
            }
        else
            Column {
                shelf()
                details()
            }
    }
}
