package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import me.rerere.rikkahub.data.db.dao.ArchivedLetterProjection
import me.rerere.rikkahub.data.db.dao.MailboxLetterDAO
import me.rerere.rikkahub.data.db.entity.ActivityJournalEntity
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.repository.ActivityCategory
import me.rerere.rikkahub.data.repository.ActivityRange
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.CrossAppOperationRepository
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.runtime.RuntimeExecutionStatus
import me.rerere.rikkahub.data.runtime.RuntimeExecutionStore
import me.rerere.rikkahub.data.runtime.RuntimePersistedState
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.software.visual.Annotation
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.MomentUi
import me.rerere.rikkahub.ui.pages.software.visual.PlateTitle
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import me.rerere.rikkahub.ui.pages.software.visual.timeLabel
import org.koin.core.context.GlobalContext
import java.util.Calendar

internal data class HomeProjection(
    val readyLetters: Int = 0,
    val nextLetterAt: Long? = null,
    val activities: List<ActivityJournalEntity> = emptyList(),
    val conversations: List<Conversation> = emptyList(),
    val archivedLetters: List<ArchivedLetterProjection> = emptyList(),
    val pendingHuman: Int = 0,
    val runtime: RuntimePersistedState = RuntimePersistedState(),
    val loading: Boolean = true,
    val failedSources: Set<String> = emptySet(),
) {
    val todayActivityCount: Int
        get() {
            val start = dayStart(System.currentTimeMillis())
            return activities.count { it.startedAt >= start && it.startedAt < start + DAY_MS }
        }

    val lastActivityAt: Long? get() = activities.maxOfOrNull { it.startedAt }
}

private data class ProjectionLoad<T>(val value: T? = null, val failed: Boolean = false)

private fun <T> Flow<T>.projection(): Flow<ProjectionLoad<T>> =
    map { ProjectionLoad(value = it) }.catch { error ->
        if (error is CancellationException) throw error
        emit(ProjectionLoad(failed = true))
    }

@Composable
internal fun rememberHomeProjection(includeRuntime: Boolean = false): HomeProjection {
    val settings = LocalSettings.current
    val koin = remember { GlobalContext.getOrNull() }
    val conversations = remember { koin?.getOrNull<ConversationRepository>() }
    val mailbox = remember { koin?.getOrNull<MailboxLetterDAO>() }
    val daddy = remember { koin?.getOrNull<DaddyHomeRepository>() }
    val operations = remember { koin?.getOrNull<CrossAppOperationRepository>() }
    val runtimeStore =
        remember(includeRuntime) { if (includeRuntime) koin?.getOrNull<RuntimeExecutionStore>() else null }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val todayStart = dayStart(now)
    val from = todayStart - 6L * DAY_MS
    val to = todayStart + DAY_MS

    val conversationLoad by remember(conversations, settings.assistantId) {
        conversations?.getConversationsOfAssistant(settings.assistantId)?.projection()
            ?: flowOf(ProjectionLoad<List<Conversation>>(failed = true))
    }.collectAsState(ProjectionLoad())
    val readyLoad by remember(mailbox, now) {
        mailbox?.observeReady(now)?.projection()
            ?: flowOf(ProjectionLoad<List<me.rerere.rikkahub.data.db.dao.ReadyLetterProjection>>(failed = true))
    }.collectAsState(ProjectionLoad())
    val upcomingLoad by remember(mailbox, now) {
        mailbox?.observeUpcoming(now)?.projection()
            ?: flowOf(ProjectionLoad<List<me.rerere.rikkahub.data.db.dao.UpcomingLetterProjection>>(failed = true))
    }.collectAsState(ProjectionLoad())
    val archiveLoad by remember(mailbox, now) {
        mailbox?.observeArchived(now)?.projection()
            ?: flowOf(ProjectionLoad<List<ArchivedLetterProjection>>(failed = true))
    }.collectAsState(ProjectionLoad())
    val activityLoad by remember(daddy, from, to) {
        daddy?.observeActivities(ActivityRange(from, to))?.projection()
            ?: flowOf(ProjectionLoad<List<ActivityJournalEntity>>(failed = true))
    }.collectAsState(ProjectionLoad())
    val pendingLoad by remember(operations) {
        operations?.observeWaitingForHumanCount()?.projection()
            ?: flowOf(ProjectionLoad<Int>(failed = true))
    }.collectAsState(ProjectionLoad())
    val runtime = if (runtimeStore !=
        null) {
        runtimeStore.state.collectAsState(RuntimePersistedState()).value
    } else {
        remember { RuntimePersistedState() }
    }

    val nextArrival = upcomingLoad.value?.firstOrNull()?.unlockAt
    LaunchedEffect(nextArrival, now) {
        val remaining = nextArrival?.let { (it - System.currentTimeMillis()).coerceAtLeast(1L) }
        kotlinx.coroutines.delay(minOf(remaining ?: 60_000L, 60_000L))
        now = System.currentTimeMillis()
    }

    val failed = buildSet {
        if (conversations == null || conversationLoad.failed) add("chat")
        if (mailbox == null || readyLoad.failed || upcomingLoad.failed || archiveLoad.failed) add("mailbox")
        if (daddy == null || activityLoad.failed) add("activity")
        if (operations == null || pendingLoad.failed) add("operations")
        if (includeRuntime && runtimeStore == null) add("runtime")
    }
    val loading = listOf(
        conversationLoad.value,
        readyLoad.value,
        upcomingLoad.value,
        archiveLoad.value,
        activityLoad.value,
        pendingLoad.value,
    ).any { it == null } && failed.isEmpty()

    return HomeProjection(
        readyLetters = readyLoad.value?.size ?: 0,
        nextLetterAt = upcomingLoad.value?.firstOrNull()?.unlockAt,
        activities = activityLoad.value.orEmpty(),
        conversations = conversationLoad.value.orEmpty(),
        archivedLetters = archiveLoad.value.orEmpty(),
        pendingHuman = pendingLoad.value ?: 0,
        runtime = runtime,
        loading = loading,
        failedSources = failed,
    )
}

private data class RecentHomeItem(
    val ref: String,
    val category: String,
    val title: String,
    val detail: String?,
    val at: Long,
    val open: () -> Unit,
)

@Composable
internal fun HomeLifeHub(
    authorLabel: String,
    projection: HomeProjection,
    moments: List<MomentUi>?,
    onOpenConversation: (String) -> Unit,
    onOpenMoment: (String) -> Unit,
    onOpenLetter: (String) -> Unit,
    onOpenActivity: (String) -> Unit,
    onOpenPending: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            PlateTitle("正在发生", "Live", compact = true)
        }
        MomentSharedStateSummary(authorLabel)

        if (projection.pendingHuman > 0) {
            QuietAction("待本人确认 · ${projection.pendingHuman}", onOpenPending)
        }

        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            PlateTitle("最近发生", "Recent", compact = true)
        }
        val recent = buildRecentItems(
            projection = projection,
            moments = moments,
            onOpenConversation = onOpenConversation,
            onOpenMoment = onOpenMoment,
            onOpenLetter = onOpenLetter,
            onOpenActivity = onOpenActivity,
        )
        when {
            projection.loading && recent.isEmpty() -> IText("正在读取最近的生活痕迹…", Infoset.type.bodySmall)
            recent.isEmpty() -> IText("这里还没有最近记录。", Infoset.type.bodySmall)
            else -> recent.forEach { item ->
                Annotation(
                    category = item.category,
                    title = item.title,
                    sub = listOfNotNull(item.detail, timeLabel(item.at)).joinToString(" · "),
                    onClick = item.open,
                )
            }
        }
        if (projection.failedSources.isNotEmpty()) {
            IText("有一部分生活投影暂时没有读到。", Infoset.type.bodySmall, color = Infoset.palette.ink2)
        }

        ShakeLifeSurface()
    }
}

private fun buildRecentItems(
    projection: HomeProjection,
    moments: List<MomentUi>?,
    onOpenConversation: (String) -> Unit,
    onOpenMoment: (String) -> Unit,
    onOpenLetter: (String) -> Unit,
    onOpenActivity: (String) -> Unit,
): List<RecentHomeItem> = buildList {
    projection.conversations.maxByOrNull { it.updateAt }?.let { conversation ->
        add(
            RecentHomeItem(
                ref = "chat:${conversation.id}",
                category = "叙说 · CHAT",
                title = conversation.title.ifBlank { "未命名对话" },
                detail = "继续最近聊天",
                at = conversation.updateAt.toEpochMilli(),
                open = { onOpenConversation(conversation.id.toString()) },
            )
        )
    }
    moments?.maxByOrNull { it.publishedAt ?: Long.MIN_VALUE }?.let { moment ->
        val publishedAt = moment.publishedAt ?: return@let
        add(
            RecentHomeItem(
                ref = "moment:${moment.id}",
                category = "此刻 · MOMENT",
                title = moment.body?.trim()?.takeIf(String::isNotEmpty)?.take(56) ?: "${moment.author} 的动态",
                detail = moment.author,
                at = publishedAt,
                open = { onOpenMoment(moment.id) },
            )
        )
    }
    projection.archivedLetters.maxByOrNull { it.openedAt }?.let { letter ->
        add(
            RecentHomeItem(
                ref = "mailbox:${letter.id}",
                category = "信箱 · MAILBOX",
                title = letter.title,
                detail = letter.summary,
                at = letter.openedAt,
                open = { onOpenLetter(letter.id) },
            )
        )
    }
    projection.activities.maxByOrNull { it.startedAt }?.let { activity ->
        val category = runCatching { ActivityCategory.valueOf(activity.category).label }.getOrDefault("活动")
        add(
            RecentHomeItem(
                ref = "activity:${activity.id}",
                category = "栖所 · ACTIVITY",
                title = "Aire · $category",
                detail = activityResultLabel(activity.result),
                at = activity.startedAt,
                open = { onOpenActivity(activity.id) },
            )
        )
    }
}.sortedByDescending { it.at }.take(4)

private fun activityResultLabel(result: String): String = when (result) {
    "RUNNING" -> "进行中"
    "SUCCEEDED" -> "已完成"
    "FAILED" -> "需要处理"
    "CANCELLED" -> "已取消"
    "RESTED" -> "休息"
    else -> result
}

private fun dayStart(now: Long): Long = Calendar.getInstance().apply {
    timeInMillis = now
    set(Calendar.HOUR_OF_DAY, 0)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}.timeInMillis

private const val DAY_MS = 86_400_000L
