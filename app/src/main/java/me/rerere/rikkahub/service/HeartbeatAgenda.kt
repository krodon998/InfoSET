package me.rerere.rikkahub.service

import me.rerere.rikkahub.data.ai.tools.isWakeGame
import me.rerere.rikkahub.data.ai.tools.wakeAllows
import me.rerere.rikkahub.data.datastore.AutonomousActivityKind

internal data class WakeAgenda(val prompt: String, val preferred: String? = null)

private data class Idea(val topic: String, val tool: String?, val suggestion: String)

/** Short choices from the resolved directory. Never interpolate MCP descriptions, user content or receipts. */
internal fun heartbeatAgenda(
    allowed: Set<AutonomousActivityKind>,
    tools: Set<String>,
    diaryInbox: Boolean,
    turn: Int,
    pendingInbox: Boolean = false,
    roomCount: Int = 0,
    taskCount: Int = 0,
): WakeAgenda {
    val kinds = allowed.mapTo(mutableSetOf()) { it.name }
    val live = tools.filterTo(mutableSetOf()) { wakeAllows(kinds, it, discovery = true) }
    val ideas = mutableListOf<Idea>()
    val priority = mutableListOf<Idea>()
    fun offer(topic: String, tool: String, text: String, vararg needs: String) {
        if (tool in live && needs.all { it in live }) ideas += Idea(topic, tool, "用 $tool $text")
    }
    if (AutonomousActivityKind.CREATE in allowed) {
        ideas += Idea("叙说", null, "有想说的话就直接给隐留言")
        offer("此刻状态", "infoset_shared_state", "查看伴侣心情，更新自己的状态")
        if ("infoset_now_interact" in live) {
            offer("动态", "infoset_now_manage", "读未读互动和原帖，再点赞或回复")
        } else {
            offer("动态", "infoset_now_manage", "查看已有动态和未读互动")
        }
        offer("动态", "infoset_now_post", "写草稿、发布近况或安排定时动态")
        offer("日记", "infoset_diary", "翻看可读的日记或写一篇，私密正文留在专用通道")
        offer("写信", "mailbox_draft", "接着写自己的草稿，寄出前核对已寄信件", "mailbox_query")
        offer("写信", "mailbox_write_letter", "给未来写一封信，先在信箱查重", "mailbox_query")
        offer("小说创作", "infoset_reading", "按书名找系列，读上章后续写、修订或开新书")
        if (diaryInbox && "infoset_diary" in live) {
            priority += Idea("申请", "infoset_diary", "用 infoset_diary 的 inbox 查日记申请，自主决定分享，核对 access")
        }
    }
    if (AutonomousActivityKind.ORGANIZE in allowed) {
        offer("原话", "memory_recall", "找相关经历和原话，核对说话人与来源")
        offer("记忆", "memory_atom_find", "找一组原子，先核对当前内容")
        offer("记忆原话", "memory_atom_provenance", "核对候选原子的来源和版本")
        offer("记忆", "memory_atom_commit", "按原消息来源补充证据，核对批次回执")
        offer("记忆", "memory_dream_sweep", "做一组可撤回整理，检查实际变动数")
        offer("星系", "memory_galaxy_manage", "核对星系，给漂流星归类", "memory_galaxy_assign")
        offer("星系", "memory_galaxy_transfer", "核对来源后合并重复星系或拆分混杂主题，保留回执")
        offer("记忆片段", "memory_segment", "查旧版本，按原子来源用 memory_regenerate_segment 重写并回读", "memory_regenerate_segment")
        offer("记忆决策", "memory_review", "核对整理状态，原子有变化时按需更新星系账本或整库决策", "memory_galaxy_manage")
        offer("账本", "memory_ledger", "查绑定版本，按需刷新并核对记忆归类")
        offer("栖所", "infoset_habitat_room", "查看房间，挑选或摆放物件（$roomCount 件）")
        offer("收藏室", "infoset_favorites", "翻看收藏室，搜索旧藏或收藏一条消息")
        offer("书架", "infoset_reading", "整理书架分组与收藏")
    }
    if ("mailbox_open_letter" in live) {
        offer("信箱", "mailbox_query", "找一封到期的信，再按 ID 拆阅")
    } else {
        offer("信箱", "mailbox_query", "查看信件的到期状态")
    }
    if (AutonomousActivityKind.PLAY in allowed) {
        offer("共读", "infoset_reading", "读小说、回复批注或更新进度")
        offer("抽奖池", "infoset_add_prize", "丰富抽奖池、小奖励或纸条，重试沿用同一 request_id")
    }
    if (AutonomousActivityKind.MAINTAIN in allowed) {
        offer("日历", "infoset_agenda", "看自己的日程，补充提醒或更新完成情况")
        offer("待办", "infoset_tasks", "查看自己的待办（$taskCount 件未完成），按进展新建或更新")
        offer("操作回执", "infoset_operation_audit", "复核自己的近期操作是否完成")
        offer("私密待办", "infoset_vault_intent", "私读自己的待办和交接，选一件接续，只核对回执")
        offer("GitHub", "github_project_files", "查已绑定项目的版本，按授权读写分支文件并回读")
    }
    val services = live.filter { it.startsWith("mcp__") }.map { it.removePrefix("mcp__").substringBefore("__") }
    if (services.any(::isWakeGame)) ideas += Idea("游戏 MCP", null, "在目录搜游戏，查存档后接着玩")
    if (services.any { !isWakeGame(it) }) ideas += Idea("其他 MCP", null, "在目录按 mcp 分类查已连接服务，自选要做的事")
    if (pendingInbox && "infoset_event_inbox" in live) {
        priority += Idea("事件", "infoset_event_inbox", "用 infoset_event_inbox 按 event_id 读已送达事件，仅在处理成功后凭 event_id 和 batch_id 标 acted")
    }
    if (ideas.isEmpty() && priority.isEmpty()) return WakeAgenda("")
    val start = if (ideas.isEmpty()) 0 else turn.coerceAtLeast(0) % ideas.size
    val rotated = ideas.drop(start) + ideas.take(start)
    val suggestions = (priority + rotated).distinctBy { it.topic }.take(3)
    val prompt = buildString {
        append(suggestions.joinToString("；") { it.suggestion })
        val alternatives = ideas.map { it.topic }.distinct().filterNot { topic -> suggestions.any { topic in it.suggestion } }
        if (alternatives.isNotEmpty()) append("。可自由串联或改选" + alternatives.joinToString("、"))
        if ("activity_journal" in live) append("。可用 activity_journal 的 list 查看上次行动")
    }
    return WakeAgenda(prompt, suggestions.first().tool)
}
