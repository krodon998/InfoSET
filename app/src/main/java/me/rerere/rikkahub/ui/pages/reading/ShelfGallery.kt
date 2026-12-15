package me.rerere.rikkahub.ui.pages.reading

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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.zIndex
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
    lift: BookLift,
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
    val viewport = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    val height = with(LocalDensity.current) { viewport.height.toDp() }
    val railHeight = ((height - 400.dp) * .64f + 98.dp).coerceIn(245.dp, 416.dp)
    val mini = if (fontScale > 1.3f) 76.dp else (height * .16f).coerceIn(80.dp, 129.dp)
    val band = (72f * fontScale.coerceIn(1f, 1.45f)).dp
    var rail by remember { mutableStateOf(Rect.Zero) }
    var seat by remember { mutableStateOf(Rect.Zero) }
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == LayoutDirection.Rtl
    LaunchedEffect(pager.settledPage, books) {
        val settled = books.getOrNull(pager.settledPage) ?: return@LaunchedEffect
        if (focus != null && focus != settled.readingItemId && !quiet)
            haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
        select(settled.readingItemId)
    }
    val shelf: @Composable () -> Unit = {
        BoxWithConstraints(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).drawBehind {
                libraryVault(pager.currentPage + pager.currentPageOffsetFraction, lift.clock.value)
            }
        ) {
            val padding = ((maxWidth - band) / 2).coerceAtLeast(0.dp)
            HorizontalPager(
                state = pager,
                modifier =
                    Modifier.fillMaxWidth()
                        .height(railHeight)
                        .onGloballyPositioned { rail = it.jacketBounds() }
                        .testTag("reading.rail"),
                pageSize = PageSize.Fixed(band),
                contentPadding =
                    PaddingValues(start = padding, end = padding, top = 25.dp, bottom = 36.dp),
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
                            rotationY = -offset * 13f
                            rotationZ = offset * 1.45f
                            translationY = -front * 16.dp.toPx()
                            scaleX = .91f + .09f * front
                            scaleY = .91f + .09f * front
                            transformOrigin = TransformOrigin(.5f, 1f)
                        }
                        alpha = 1f - .055f * abs(offset)
                    },
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    StandingBook(
                        book,
                        repository,
                        i == index,
                        rows.find { it.actorId == INFOSET_USER_ACTOR_ID }?.progress ?: 0f,
                        rows.find { it.actorId == actor }?.progress ?: 0f,
                        lift.clock,
                        railHeight,
                        {
                            if (quiet) {
                                if (i == index) 1f else 0f
                            } else
                                smooth(
                                    1f -
                                        abs(i - pager.currentPage - pager.currentPageOffsetFraction)
                                )
                        },
                    ) {
                        if (i == index && !pager.isScrollInProgress) read(book.readingItemId)
                        else
                            scope.launch {
                                if (quiet) pager.scrollToPage(i)
                                else
                                    pager.animateScrollToPage(
                                        i,
                                        animationSpec = InfosetMotion.settle(),
                                    )
                            }
                    }
                }
            }
            Canvas(Modifier.align(Alignment.TopCenter).padding(top = 7.dp).size(26.dp)) {
                fourStar(center, 9.dp.toPx(), Color(0xffffedcc), glow = p.gold)
            }
            Text(
                (index + 1).toString().padStart(2, '0') +
                    "  /  " +
                    books.size.toString().padStart(2, '0'),
                Modifier.align(Alignment.TopStart).padding(14.dp),
                fontFamily = FontFamily.Monospace,
                color = Color(0xffe9d7bc),
                fontSize = (11f / fontScale.coerceAtLeast(1f)).sp,
            )
            Canvas(Modifier.align(Alignment.BottomCenter).width(83.dp).height(26.dp)) {
                val pivot = Offset(center.x, center.y - 3.dp.toPx())
                halo(pivot, center.x, p.gold, .22f)
                for (i in -5..5) {
                    val x = center.x + i * 7.dp.toPx()
                    val y = (if (i == 0) 5f else if (i % 2 == 0) 3f else 1.5f).dp.toPx()
                    drawLine(
                        Color(0xffffdfaf),
                        Offset(x, pivot.y - y),
                        Offset(x, pivot.y + y),
                        .7.dp.toPx(),
                    )
                }
                fourStar(pivot, 5.dp.toPx(), Color.White, glow = p.gold)
            }
        }
    }
    val details: @Composable () -> Unit = {
        val book = featured
        Box {
            val rows = marks[book.readingItemId].orEmpty()
            val mine = rows.find { it.actorId == INFOSET_USER_ACTOR_ID }
            val theirs = rows.find { it.actorId == actor }
            Column(
                Modifier.fillMaxWidth()
                    .padding(top = if (height > 750.dp) 28.dp else 18.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // The jacket moves out of the rail itself. A single landing slot is shared
                    // by the incoming and outgoing books, including during a reversed swipe.
                    Box(
                        Modifier.width(mini)
                            .aspectRatio(77f / 106f)
                            .onGloballyPositioned { seat = it.jacketBounds() }
                            .zIndex(2f)
                    ) {
                        val nearest =
                            if (quiet) index..index
                            else max(0, index - 1)..min(books.lastIndex, index + 1)
                        for (i in nearest) key(books[i].readingItemId) {
                            val face = books[i]
                            val location =
                                Modifier.width(mini)
                                    .zIndex(if (i == index) 1f else 0f)
                                    .graphicsLayer {
                                        if (quiet || seat.width <= 0f || rail.width <= 0f) {
                                            alpha = if (i == index) 1f else 0f
                                        } else {
                                            val offset =
                                                i -
                                                    pager.currentPage -
                                                    pager.currentPageOffsetFraction
                                            val unfolded = smooth(1f - abs(offset))
                                            val side = if (rtl) -1f else 1f
                                            val start =
                                                rail.center +
                                                    Offset(
                                                        side * offset * band.toPx(),
                                                        -6.dp.toPx(),
                                                    )
                                            val travel = start - seat.center
                                            translationX = travel.x * (1f - unfolded)
                                            translationY =
                                                travel.y * (1f - unfolded) -
                                                    sin(unfolded * PI.toFloat()) * 24.dp.toPx()
                                            cameraDistance = 12f * density
                                            rotationY = side * (1f - unfolded) * -89f
                                            scaleX = 1f + .21f * (1f - unfolded)
                                            scaleY = 1f + .46f * (1f - unfolded)
                                            alpha = window(unfolded, 0f, .24f)
                                        }
                                    }
                            val active = i == index
                            LiftSource(
                                face,
                                lift,
                                if (active) location else location.clearAndSetSemantics {},
                                enabled = active && !pager.isScrollInProgress,
                                pullToExpand = active,
                            )
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(
                            listOfNotNull(
                                    seriesTitle(book),
                                    book.author,
                                    book.sourceKind.uppercase(),
                                )
                                .joinToString("  ·  "),
                            color = p.ink2,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            book.title,
                            Modifier.clickable { read(book.readingItemId) },
                            fontFamily = FontFamily.Serif,
                            style =
                                MaterialTheme.typography.headlineSmall.copy(
                                    fontWeight = FontWeight.SemiBold
                                ),
                            color = p.ink,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        listOf("我" to mine, "Aire" to theirs).forEachIndexed { i, (name, mark) ->
                            val ink =
                                if (i == 0) p.accent else if (p.night) p.gold else Color(0xff94631f)
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    name,
                                    color = ink,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                Text(
                                    mark?.let { "${(it.progress*100).toInt()}%" } ?: "未读",
                                    color = ink,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                            Canvas(Modifier.fillMaxWidth().height(5.dp)) {
                                val x = size.width * (mark?.progress ?: 0f).coerceIn(0f, 1f)
                                drawLine(
                                    p.line,
                                    Offset(0f, center.y),
                                    Offset(size.width, center.y),
                                    .9.dp.toPx(),
                                )
                                for (k in 1..19) drawLine(
                                    p.line2,
                                    Offset(k * size.width / 20f, 0f),
                                    Offset(k * size.width / 20f, size.height),
                                    .45.dp.toPx(),
                                )
                                if (mark != null) {
                                    drawLine(
                                        ink,
                                        Offset.Zero.copy(y = center.y),
                                        Offset(x, center.y),
                                        1.8.dp.toPx(),
                                    )
                                    fourStar(Offset(x, center.y), 5.dp.toPx(), ink)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(1.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Button(
                        onClick = { read(book.readingItemId) },
                        modifier =
                            Modifier.widthIn(min = 117.dp)
                                .heightIn(min = 49.dp)
                                .testTag("reading.book." + book.readingItemId),
                        shape = RoundedCornerShape(15.dp),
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
                    var show by remember(book.readingItemId) { mutableStateOf(false) }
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
                Box(Modifier.weight(1f).zIndex(2f)) { details() }
            }
        else
            Column {
                shelf()
                details()
            }
    }
}
