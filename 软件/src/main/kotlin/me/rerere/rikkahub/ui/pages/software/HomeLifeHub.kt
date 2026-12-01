package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.layout.Arrangement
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
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import me.rerere.rikkahub.ui.pages.software.visual.SectionHead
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
internal fun rememberHomeProjection(): HomeProjection {
    val settings = LocalSettings.current
    val koin = remember { GlobalContext.getOrNull() }
    val conversations = remember { koin?.getOrNull<ConversationRepository>() }
    val mailbox = remember { koin?.getOrNull<MailboxLetterDAO>() }
    val daddy = remember { koin?.getOrNull<DaddyHomeRepository>() }
    val operations = remember { koin?.getOrNull<CrossAppOperationRepository>() }
    val runtimeStore = remember { koin?.getOrNull<RuntimeExecutionStore>() }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val from = remember { dayStart(System.currentTimeMillis()) - 6L * DAY_MS }
    val to = remember { dayStart(System.currentTimeMillis()) + DAY_MS }

    val conversationLoad by remember(conversations, settings.assistantId) {
        conversations?.getConversationsOfAssistant(settings.assistantId)?.projection()
            ?: flowOf(ProjectionLoad<List<Conversation>>(failed = true))
    }.collectAsState(ProjectionLoad())
    val readyLoad by remember(mailbox, now) {
        mailbox?.observeReady(now)?.projection() ?: flowOf(ProjectionLoad<List<me.rerere.rikkahub.data.db.dao.ReadyLetterProjection>>(failed = true))
    }.collectAsState(ProjectionLoad())
    val upcomingLoad by remember(mailbox, now) {
        mailbox?.observeUpcoming(now)?.projection() ?: flowOf(ProjectionLoad<List<me.rerere.rikkahub.data.db.dao.UpcomingLetterProjection>>(failed = true))
    }.collectAsState(ProjectionLoad())
    val archiveLoad by remember(mailbox, now) {
        mailbox?.observeArchived(now)?.projection() ?: flowOf(ProjectionLoad<List<ArchivedLetterProjection>>(failed = true))
    }.collectAsState(ProjectionLoad())
    val activityLoad by remember(daddy, from, to) {
        daddy?.observeActivities(ActivityRange(from, to))?.projection()
            ?: flowOf(ProjectionLoad<List<ActivityJournalEntity>>(failed = true))
    }.collectAsState(ProjectionLoad())
    val pendingLoad by remember(operations) {
        operations?.observeWaitingForHumanCount()?.projection()
            ?: flowOf(ProjectionLoad<Int>(failed = true))
    }.collectAsState(ProjectionLoad())
    val runtime by (runtimeStore?.state ?: flowOf(RuntimePersistedState())).collectAsState(RuntimePersistedState())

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
        if (runtimeStore == null) add("runtime")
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
    onOpenRuntime: () -> Unit,
    onOpenArmillary: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionHead("正在发生", "LIVE · REAL PROJECTIONS")
        MomentSharedStateSummary(authorLabel)

        val activeTasks = projection.runtime.tasks.filterNot { it.status.isTerminal() }
        val permissionWaiting = activeTasks.count { it.status == RuntimeExecutionStatus.WAITING_PERMISSION }
        val modelWaiting = activeTasks.count { it.status == RuntimeExecutionStatus.WAITING_MODEL }
        val toolWaiting = activeTasks.count { it.status == RuntimeExecutionStatus.WAITING_TOOL }
        val readyToResume = activeTasks.count { it.status == RuntimeExecutionStatus.READY_TO_RESUME }
        val currentAttemptIds = activeTasks.mapNotNull { it.currentAttemptId }.toSet()
        val currentModel = projection.runtime.attempts
            .filter { it.id in currentAttemptIds }
            .maxByOrNull { it.startedAt }
            ?.modelName
        val runtimeText = when {
            activeTasks.isEmpty() -> "Runtime · 空闲"
            permissionWaiting > 0 -> "Runtime · $permissionWaiting 项等待权限"
            modelWaiting > 0 -> "Runtime · $modelWaiting 项等待模型"
            toolWaiting > 0 -> "Runtime · $toolWaiting 项等待工具"
            readyToResume > 0 -> "Runtime · $readyToResume 项可以恢复"
            currentModel != null -> "Runtime · ${activeTasks.size} 项进行中 · $currentModel"
            else -> "Runtime · ${activeTasks.size} 项进行中"
        }
        QuietAction(runtimeText, onOpenRuntime, color = Infoset.palette.ink)
        if (projection.pendingHuman > 0) {
            QuietAction("待本人确认 · ${projection.pendingHuman}", onOpenPending)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            QuietAction("万象", onOpenArmillary, Modifier.weight(1f))
            QuietAction("设置", onOpenSettings, Modifier.weight(1f))
        }

        SectionHead("最近发生", "RECENT · STABLE REFERENCES")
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
            else -> recent.forEachIndexed { index, item ->
                Annotation(
                    number = (index + 1).toString().padStart(2, '0'),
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

private fun RuntimeExecutionStatus.isTerminal(): Boolean = this in setOf(
    RuntimeExecutionStatus.COMPLETED,
    RuntimeExecutionStatus.FAILED,
    RuntimeExecutionStatus.CANCELLED,
)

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
