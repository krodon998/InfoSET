package me.rerere.rikkahub.ui.pages.software

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.data.datastore.InfoOsNotificationPreference
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.dao.MomentNotificationSummary
import me.rerere.rikkahub.data.db.dao.PublishedMomentRow
import me.rerere.rikkahub.data.repository.DynamicPostRepository
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.ui.pages.software.visual.Glyph
import me.rerere.rikkahub.ui.pages.software.visual.HomeComposerState
import me.rerere.rikkahub.ui.pages.software.visual.HomeNode
import me.rerere.rikkahub.ui.pages.software.visual.HomeOrbit
import me.rerere.rikkahub.ui.pages.software.visual.InfosetHomeScreen
import me.rerere.rikkahub.ui.pages.software.visual.MomentUi
import me.rerere.rikkahub.ui.pages.software.visual.ObjectSource
import me.rerere.rikkahub.ui.pages.software.visual.homeItemKeys
import me.rerere.rikkahub.ui.pages.software.visual.timeLabel
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/*
 * 此间 · Infoset software home. Real data: the 此刻 timeline (DynamicPostRepository), the
 * publish composer, mailbox counts and today's activity count.
 */

internal fun inHomePreview(publishedAt: Long?, start: Long, endExclusive: Long): Boolean =
    publishedAt != null && publishedAt >= start && publishedAt < endExclusive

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
    onOpenMoments: () -> Unit = {},
    onOpenConversation: (String) -> Unit = { onOpenChat() },
    onOpenLetter: (String) -> Unit = { onOpenMailbox() },
    onOpenActivity: (String) -> Unit = { onOpenHabitat() },
    onOpenPending: () -> Unit = onOpenDaddyHome,
    onOpenMomentFrom: ((id: String, source: String) -> Unit)? = null,
    videoPublishingEnabled: Boolean = true,
    momentsOnly: Boolean = false,
) {
    val posts by vm.timeline.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    var rowsShown by rememberSaveable { mutableStateOf(false) }
    val reveal = remember { Animatable(if (rowsShown || systemReducedMotion()) 1f else 0f) }
    LaunchedEffect(momentsOnly && posts == null) {
        if ((momentsOnly && posts == null) || rowsShown) return@LaunchedEffect
        if (!systemReducedMotion()) reveal.animateTo(1f, tween(460, delayMillis = 120)) else reveal.snapTo(1f)
        rowsShown = true
    }
    var day by remember { mutableStateOf(java.time.LocalDate.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(60_000)
            day = java.time.LocalDate.now()
        }
    }
    val moments = remember(posts, momentsOnly, day) {
        val zone = java.time.ZoneId.systemDefault()
        val start = day.minusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        posts?.asSequence()?.filter { momentsOnly || inHomePreview(it.post.publishedAt, start, end) }
            ?.map { it.toUi() }?.toList()
    }
    var anchor by rememberSaveable { mutableStateOf<String?>(null) }
    var offset by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(moments != null) {
        val key = anchor ?: return@LaunchedEffect
        if (moments == null) return@LaunchedEffect
        val index = homeItemKeys(moments, emptyList(), momentsOnly).indexOf(key)
        if (index >= 0) list.scrollToItem(index, offset)
        anchor = null
    }
    val files = LocalMomentFiles.current
    val taskId by vm.taskId.collectAsStateWithLifecycle()
    val objectRefs by vm.objectRefs.collectAsStateWithLifecycle()
    val photo by vm.photo.collectAsStateWithLifecycle()
    val video by vm.video.collectAsStateWithLifecycle()
    val draft by vm.draft.collectAsStateWithLifecycle()
    var composing by rememberSaveable {
        mutableStateOf(
            draft.isNotEmpty() || photo != null || video != null || taskId != null || objectRefs.isNotEmpty()
        )
    }
    var composerCommitInFlight by remember { mutableStateOf(false) }
    val composerBusy = vm.publishing || vm.draftBusy || vm.scheduleBusy
    val hasComposerContent =
        draft.isNotBlank() || photo != null || video != null || taskId != null || objectRefs.isNotEmpty()
    LaunchedEffect(composerBusy, hasComposerContent) {
        if (composerBusy && hasComposerContent) {
            composerCommitInFlight = true
        } else if (!composerBusy && composerCommitInFlight) {
            if (!hasComposerContent) composing = false
            composerCommitInFlight = false
        }
    }
    val density = LocalDensity.current
    val showHorizon = !momentsOnly && !composing && WindowInsets.ime.getBottom(density) == 0
    val statusInset = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val navInset = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val projection = if (momentsOnly) HomeProjection(loading = false) else rememberHomeProjection()
    val settingsStore = koinInject<SettingsStore>()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val dynamicPosts = koinInject<DynamicPostRepository>()
    val nowNotification = settings.infoOsSettings.notifications["now"] ?: InfoOsNotificationPreference()
    LaunchedEffect(momentsOnly, posts != null) {
        if (momentsOnly && posts != null) {
            val seenAt = System.currentTimeMillis()
            settingsStore.update { current ->
                val currentPreference = current.infoOsSettings.notifications["now"] ?: InfoOsNotificationPreference()
                current.copy(
                    infoOsSettings = current.infoOsSettings.copy(
                        notifications = current.infoOsSettings.notifications +
                            ("now" to currentPreference.copy(lastSeenAt = maxOf(currentPreference.lastSeenAt, seenAt)))
                    )
                )
            }
        }
    }
    val rawNowSummary by remember(dynamicPosts, nowNotification.lastSeenAt) {
        dynamicPosts.observeNotificationSummary(since = nowNotification.lastSeenAt)
    }.collectAsStateWithLifecycle(initialValue = MomentNotificationSummary(0, 0, 0))
    val visibleNowSummary = MomentNotificationSummary(
        newPosts = if (nowNotification.categoryEnabled("new_post")) rawNowSummary.newPosts else 0,
        comments = if (nowNotification.categoryEnabled("comment")) rawNowSummary.comments else 0,
        reactions = if (nowNotification.categoryEnabled("reaction")) rawNowSummary.reactions else 0,
    )
    val nowUnread = if (nowNotification.enabled) visibleNowSummary.total else 0
    val nowBadge = if (nowNotification.enabled && nowNotification.badge) nowUnread else 0
    val nodes = remember(onOpenMailbox, onOpenHabitat, onOpenMoments, onOpenChat, onOpenMemory, nowBadge) {
        homeNodes(onOpenMailbox, onOpenHabitat, onOpenMoments, onOpenChat, onOpenMemory, nowBadge)
    }
    val today = moments.orEmpty().filter { isToday(it.publishedAt) }
    // Each destination already has an orbit. Repeat only live updates below it.
    val annotations = buildList<Triple<HomeNode, String, String?>> {
        if (projection.readyLetters > 0 || projection.nextLetterAt != null) {
            val label = if (projection.readyLetters > 0) "${projection.readyLetters} 封可以拆开的信" else "下一封未来信"
            add(Triple(nodes[0], label, projection.nextLetterAt?.let { "开启 · " + dayFmt.format(Date(it)) }))
        }
        if (projection.todayActivityCount > 0) {
            add(
                Triple(
                    nodes[1],
                    "今天 ${projection.todayActivityCount} 项活动",
                    projection.activities.maxByOrNull { it.startedAt }?.title
                )
            )
        }
        if (nowUnread > 0 && nowNotification.floating) {
            val updates = buildList {
                if (visibleNowSummary.newPosts > 0) add("新动态 ${visibleNowSummary.newPosts}")
                if (visibleNowSummary.comments > 0) add("评论和回复 ${visibleNowSummary.comments}")
                if (visibleNowSummary.reactions > 0) add("回应 ${visibleNowSummary.reactions}")
            }
            add(Triple(nodes[2], "$nowUnread 条提醒", updates.joinToString(" · ")))
        } else if (today.isNotEmpty()) {
            add(
                Triple(
                    nodes[2],
                    "今天 ${today.size} 条动态",
                    today.firstOrNull()?.let { "${it.author} · ${timeLabel(it.publishedAt)}" }
                )
            )
        }
    }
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
            bottomInset = navInset + LocalSoftwareDockInset.current,
            nodes = nodes,
            annotations = annotations,
            caption = projection.lastActivityAt?.let { "Aire · 最近活动 " + timeLabel(it) }.orEmpty(),
            activityTitle = projection.activities.maxByOrNull { it.startedAt }?.title?.takeIf {
                projection.todayActivityCount ==
                    0
            },
            moments = moments,
            timelineFailed = vm.timelineFailed,
            demo = emptyList(),
            composer = HomeComposerState(
                composing = composing,
                onToggle = { composing = !composing },
                draft = draft,
                onDraft = vm::edit,
                publishing = vm.publishing || vm.importingVideo,
                failed = vm.publishFailed,
                onPublish = {
                    composerCommitInFlight = true
                    vm.publish(authorLabel, files)
                },
                hasPhoto = photo != null || video != null || taskId != null || objectRefs.isNotEmpty(),
                archive = {
                    if (momentsOnly) MomentArchive(vm)
                },
                sharedState = { if (momentsOnly) MomentSharedStateSummary(authorLabel) },
                attachmentPicker = {
                    MomentTaskPicker(taskId, !vm.publishing, vm::selectTask)
                    MomentObjectReferencePicker(
                        selected = objectRefs,
                        enabled = !vm.publishing && !vm.importingVideo,
                        toggle = vm::toggleObjectRef,
                    )
                    if (files != null) {
                        MomentPhotoPicker(files, photo, !vm.publishing && !vm.importingVideo, vm::selectPhoto)
                        if (videoPublishingEnabled) MomentVideoPicker(files, vm, video != null)
                    }
                },
                editorTools = {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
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
                    }
                },
                onClose = { composing = false },
            ),
            onOpenMoment = { m, _ -> openFrom(m.id) },
            onOpenChat = onOpenChat,
            showHorizon = showHorizon,
            reveal = reveal.value,
            life = {
                HomeLifeHub(
                    authorLabel = authorLabel,
                    projection = projection,
                    moments = moments,
                    onOpenConversation = onOpenConversation,
                    onOpenMoment = ::openFrom,
                    onOpenLetter = onOpenLetter,
                    onOpenActivity = onOpenActivity,
                    onOpenPending = onOpenPending,
                )
            },
        )
    }
}

/** The converter mirrors these five slots at the flat handoff frame. */
internal fun homeNodes(
    mailbox: () -> Unit,
    habitat: () -> Unit,
    moment: () -> Unit,
    chat: () -> Unit,
    memory: () -> Unit,
    momentBadge: Int = 0,
) = listOf(
    HomeNode("信箱", HomeOrbit.Mail, -118f, Glyph.Envelope, onClick = mailbox),
    HomeNode("栖所", HomeOrbit.Habitat, -38f, Glyph.Door, onClick = habitat),
    HomeNode("此刻", HomeOrbit.Moment, 147f, Glyph.Moment, badgeCount = momentBadge, onClick = moment),
    HomeNode("叙说", HomeOrbit.Chat, 22f, Glyph.River, onClick = chat),
    HomeNode("记忆之宇", HomeOrbit.Memory, -155f, Glyph.Spiral, onClick = memory),
)

private val dayFmt = SimpleDateFormat("MM.dd", Locale.getDefault())

private fun shortDate(): String = SimpleDateFormat("M 月 d 日  EEE", Locale.SIMPLIFIED_CHINESE).format(Date())

private fun isToday(at: Long?): Boolean {
    if (at == null) return false
    val a = Calendar.getInstance().apply { timeInMillis = at }
    val b = Calendar.getInstance()
    return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
}
