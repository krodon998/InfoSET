package me.rerere.rikkahub.ui.pages.software

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import me.rerere.rikkahub.data.db.dao.MailboxLetterDAO
import me.rerere.rikkahub.data.db.dao.MomentNotificationSummary
import me.rerere.rikkahub.data.db.dao.PublishedMomentRow
import me.rerere.rikkahub.data.datastore.InfoOsNotificationPreference
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.repository.ActivityRange
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.DynamicPostRepository
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.ui.pages.software.visual.ChipSide
import me.rerere.rikkahub.ui.pages.software.visual.Glyph
import me.rerere.rikkahub.ui.pages.software.visual.HomeComposerState
import me.rerere.rikkahub.ui.pages.software.visual.HomeNode
import me.rerere.rikkahub.ui.pages.software.visual.InfosetHomeScreen
import me.rerere.rikkahub.ui.pages.software.visual.MomentUi
import me.rerere.rikkahub.ui.pages.software.visual.ObjectSource
import me.rerere.rikkahub.ui.pages.software.visual.homeItemKeys
import me.rerere.rikkahub.ui.pages.software.visual.timeLabel
import me.rerere.rikkahub.ui.context.LocalSettings
import org.koin.androidx.compose.koinViewModel
import org.koin.core.context.GlobalContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/*
 * 此间 · Infoset software home. Real data: the 此刻 timeline (DynamicPostRepository), the
 * publish composer, mailbox counts and today's activity count.
 */

fun PublishedMomentRow.toUi() = MomentUi(
    id = post.id,
    author = post.authorLabel,
    aire = post.authorId != INFOSET_USER_ACTOR_ID,
    publishedAt = post.publishedAt,
    body = post.body,
    comments = commentCount,
    photos = objects.momentPhotos(),
    likes = reactionCount,
    liked = viewerReacted,
)

@Composable
fun SoftwareHomePage(
    authorLabel: String,
    onOpenChat: () -> Unit,
    onOpenMoment: (String) -> Unit,
    onOpenHabitat: () -> Unit,
    onOpenMailbox: () -> Unit,
    vm: SoftwareHomeVM = koinViewModel(),
    onOpenMemory: () -> Unit = onOpenChat,
    onOpenDaddyHome: () -> Unit = onOpenHabitat,
    onOpenMomentFrom: ((id: String, source: String) -> Unit)? = null,
    videoPublishingEnabled: Boolean = true,
    momentsOnly: Boolean = false,
) {
    val posts by vm.timeline.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    var rowsShown by rememberSaveable { mutableStateOf(false) }
    val reveal = remember { Animatable(if (rowsShown || systemReducedMotion()) 1f else 0f) }
    LaunchedEffect(posts != null) {
        if (posts == null || rowsShown) return@LaunchedEffect
        if (!systemReducedMotion()) reveal.animateTo(1f, tween(460, delayMillis = 120)) else reveal.snapTo(1f)
        rowsShown = true
    }
    val moments = posts?.map { it.toUi() }
    var anchor by rememberSaveable { mutableStateOf<String?>(null) }
    var offset by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(moments != null) {
        val key = anchor ?: return@LaunchedEffect
        if (moments == null) return@LaunchedEffect
        val index = homeItemKeys(moments, emptyList()).indexOf(key)
        if (index >= 0) list.scrollToItem(index, offset)
        anchor = null
    }
    val files = LocalMomentFiles.current
    val taskId by vm.taskId.collectAsStateWithLifecycle()
    val photo by vm.photo.collectAsStateWithLifecycle()
    val video by vm.video.collectAsStateWithLifecycle()
    val draft by vm.draft.collectAsStateWithLifecycle()
    var composing by rememberSaveable { mutableStateOf(draft.isNotEmpty() || photo != null || video != null) }
    val density = LocalDensity.current
    val showHorizon = !momentsOnly && !composing && WindowInsets.ime.getBottom(density) == 0
    val statusInset = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val navInset = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val settings = LocalSettings.current
    val mailboxNotification = settings.infoOsSettings.notifications["mailbox"] ?: InfoOsNotificationPreference()
    val momentNotification = settings.infoOsSettings.notifications["now"] ?: InfoOsNotificationPreference()
    val koin = remember { GlobalContext.getOrNull() }
    val dynamicPosts = remember { koin?.getOrNull<DynamicPostRepository>() }
    val settingsStore = remember { koin?.getOrNull<SettingsStore>() }
    val rawMomentNotifications by remember(dynamicPosts, momentNotification.lastSeenAt) {
        dynamicPosts?.observeNotificationSummary(since = momentNotification.lastSeenAt)
            ?: flowOf(MomentNotificationSummary(0, 0, 0))
    }.collectAsState(MomentNotificationSummary(0, 0, 0))
    val visibleMomentNotifications = MomentNotificationSummary(
        newPosts = if (momentNotification.categoryEnabled("new_post")) rawMomentNotifications.newPosts else 0,
        comments = if (momentNotification.categoryEnabled("comment")) rawMomentNotifications.comments else 0,
        reactions = if (momentNotification.categoryEnabled("reaction")) rawMomentNotifications.reactions else 0,
    )
    val momentUnread = if (momentNotification.enabled) visibleMomentNotifications.total else 0
    val momentBadge = if (momentNotification.enabled && momentNotification.badge) momentUnread else 0
    LaunchedEffect(momentsOnly) {
        if (!momentsOnly) return@LaunchedEffect
        val seenAt = System.currentTimeMillis()
        settingsStore?.update { current ->
            val currentPreference = current.infoOsSettings.notifications["now"] ?: InfoOsNotificationPreference()
            current.copy(
                infoOsSettings = current.infoOsSettings.copy(
                    notifications = current.infoOsSettings.notifications +
                        ("now" to currentPreference.copy(lastSeenAt = maxOf(currentPreference.lastSeenAt, seenAt)))
                )
            )
        }
    }
    val signals = if (momentsOnly) Signals() else rememberHomeSignals()
    val nodes = remember(onOpenMailbox, onOpenHabitat, onOpenChat, onOpenMemory, onOpenDaddyHome, momentBadge) {
        homeNodes(
            mailbox = onOpenMailbox,
            habitat = onOpenHabitat,
            moment = { composing = true },
            chat = onOpenChat,
            memory = onOpenMemory,
            daddy = onOpenDaddyHome,
            momentBadge = momentBadge,
        )
    }
    val today = moments.orEmpty().filter { isToday(it.publishedAt) }
    val annotations = listOf(
        Triple(nodes[0], when {
            signals.ready > 0 && mailboxNotification.enabled && mailboxNotification.floating ->
                "有一封可以拆开的信"
            signals.next != null -> "下一封未来信"
            else -> "收信与寄信"
        }, signals.next?.let { "开启 · " + dayFmt.format(Date(it)) }),
        Triple(nodes[1], "Aire 的生活痕迹", if (signals.activities > 0) "今天 ${signals.activities} 项活动" else "陈列 · 工作台 · 门"),
        Triple(
            nodes[2],
            when {
                momentNotification.enabled && momentNotification.floating && momentUnread > 0 ->
                    "有 ${momentUnread} 条新的此刻提醒"
                today.isEmpty() -> "今天还没有动态"
                else -> "今天 ${today.size} 条"
            },
            if (momentNotification.enabled && momentNotification.floating && momentUnread > 0) {
                buildList {
                    if (visibleMomentNotifications.newPosts > 0) add("新动态 ${visibleMomentNotifications.newPosts}")
                    if (visibleMomentNotifications.comments > 0) add("评论/回复 ${visibleMomentNotifications.comments}")
                    if (visibleMomentNotifications.reactions > 0) add("Reaction ${visibleMomentNotifications.reactions}")
                }.joinToString(" · ")
            } else {
                moments?.firstOrNull()?.let { "最近 · ${it.author} · ${timeLabel(it.publishedAt)}" }
            },
        ),
        Triple(nodes[3], "主线时间河", "继续与 Aire 的对话"),
        Triple(nodes[4], "星系与原子记忆", "进入观察面"),
        Triple(nodes[5], "身份 · 能力 · 执行", "授权与运行记录"),
    )
    fun openFrom(id: String) {
        anchor = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == list.firstVisibleItemIndex }?.key as? String
        offset = list.firstVisibleItemScrollOffset
        onOpenMomentFrom?.invoke(id, ObjectSource.TIMELINE) ?: onOpenMoment(id)
    }
    SoftwareVisualHost {
        InfosetHomeScreen(
            list = list,
            dateLabel = shortDate(),
            momentsOnly = momentsOnly,
            statusInset = statusInset,
            bottomInset = navInset,
            nodes = nodes,
            annotations = annotations,
            caption = "AIRE · 此间 · " + (signals.lastActivityAt?.let { "LAST TRACE " + timeLabel(it) } ?: "IN RESIDENCE"),
            moments = moments,
            demo = emptyList(),
            composer = HomeComposerState(
                composing = composing,
                onToggle = { composing = !composing },
                draft = draft,
                onDraft = vm::edit,
                publishing = vm.publishing || vm.importingVideo,
                failed = vm.publishFailed,
                onPublish = { vm.publish(authorLabel, files) },
                hasPhoto = photo != null || video != null || taskId != null,
                archive = {
                    MomentSharedStateEditor(authorLabel)
                    val hasComposerContent = draft.isNotBlank() || photo != null || video != null || taskId != null
                    MomentDraftBox(
                        vm = vm,
                        authorLabel = authorLabel,
                        files = files,
                        hasComposerContent = hasComposerContent,
                        onContinue = { composing = true },
                    )
                    MomentScheduleBox(
                        vm = vm,
                        authorLabel = authorLabel,
                        files = files,
                        hasComposerContent = hasComposerContent,
                        onContinue = { composing = true },
                    )
                    MomentArchive(vm)
                },
                sharedState = { MomentSharedStateSummary(authorLabel) },
                attachmentPicker = {
                    MomentTaskPicker(taskId, !vm.publishing, vm::selectTask)
                    if (files != null) {
                        MomentPhotoPicker(files, photo, !vm.publishing && !vm.importingVideo, vm::selectPhoto)
                        if (videoPublishingEnabled) MomentVideoPicker(files, vm, video != null)
                    }
                },
            ),
            onOpenMoment = { m, _ -> openFrom(m.id) },
            onOpenChat = onOpenChat,
            showHorizon = showHorizon,
            reveal = reveal.value,
        )
    }
}

/** Same order, rings and angles as opening.js HOME_NODES; the converter draws these discs. */
internal fun homeNodes(
    mailbox: () -> Unit,
    habitat: () -> Unit,
    moment: () -> Unit,
    chat: () -> Unit,
    memory: () -> Unit,
    daddy: () -> Unit,
    momentBadge: Int = 0,
) = listOf(
    HomeNode("01", "信箱", 4, -140f, Glyph.Envelope, onClick = mailbox),
    HomeNode("02", "栖所", 4, -40f, Glyph.Door, onClick = habitat),
    HomeNode("03", "此刻", 4, 150f, Glyph.Moment, badgeCount = momentBadge, onClick = moment),
    HomeNode("04", "叙说", 4, 30f, Glyph.River, onClick = chat),
    HomeNode("05", "记忆之宇", 5, 128f, Glyph.Spiral, chip = ChipSide.Below, onClick = memory),
    HomeNode("06", "Daddy Home", 5, 52f, Glyph.Core, gold = true, chip = ChipSide.Below, onClick = daddy),
)

private val dayFmt = SimpleDateFormat("MM.dd", Locale.getDefault())

private fun shortDate(): String = SimpleDateFormat("EEE d MMM", Locale.ENGLISH).format(Date()).uppercase()

private fun isToday(at: Long?): Boolean {
    if (at == null) return false
    val a = Calendar.getInstance().apply { timeInMillis = at }
    val b = Calendar.getInstance()
    return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
}

private data class Signals(val ready: Int = 0, val next: Long? = null, val activities: Int = 0, val lastActivityAt: Long? = null)

/**
 * Read-only counts for the home annotations. Only counts and times are shown: activity titles are
 * not, because the journal may describe protected work. Missing Koin (isolated UI tests) or a
 * failing source simply shows the neutral caption.
 */
@Composable
private fun rememberHomeSignals(): Signals {
    val koin = remember { GlobalContext.getOrNull() }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val mailbox = remember { koin?.getOrNull<MailboxLetterDAO>() }
    val daddy = remember { koin?.getOrNull<DaddyHomeRepository>() }
    val start = remember {
        Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
    }
    val ready by remember(mailbox, now) { mailbox?.observeReady(now) ?: flowOf(emptyList()) }.collectAsState(emptyList())
    val upcoming by remember(mailbox, now) { mailbox?.observeUpcoming(now) ?: flowOf(emptyList()) }.collectAsState(emptyList())
    val nextArrival = upcoming.firstOrNull()?.unlockAt
    LaunchedEffect(nextArrival, now) {
        val remaining = nextArrival?.let { (it - System.currentTimeMillis()).coerceAtLeast(1L) }
        kotlinx.coroutines.delay(minOf(remaining ?: 60_000L, 60_000L))
        now = System.currentTimeMillis()
    }
    val activities by remember {
        (daddy?.observeActivities(ActivityRange(start, start + 86_400_000L)) ?: flowOf(emptyList())).safe()
    }.collectAsState(emptyList())
    return Signals(ready.size, upcoming.firstOrNull()?.unlockAt, activities.size, activities.maxOfOrNull { it.startedAt })
}

private fun <T> Flow<List<T>>.safe(): Flow<List<T>> = kotlinx.coroutines.flow.flow {
    try { collect { emit(it) } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { emit(emptyList()) }
}
