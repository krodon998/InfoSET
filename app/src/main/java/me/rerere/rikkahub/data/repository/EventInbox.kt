package me.rerere.rikkahub.data.repository

import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.db.dao.SharedStateDAO
import me.rerere.rikkahub.data.db.entity.AireInboxEventEntity
import me.rerere.rikkahub.data.db.entity.AireEventRule

internal val inboxKinds = linkedMapOf(
    "now.state.mood.updated" to "心情", "now.state.moment.updated" to "此刻状态",
    "now.post.published" to "动态", "now.post.mentioned" to "动态提到我", "now.reaction.created" to "反应",
    "now.comment.created" to "评论", "now.reply.created" to "回复", "now.mention.created" to "提到我",
    "mailbox.letter.opened" to "拆信", "diary.access.requested" to "日记申请",
    "reading.highlight.created" to "划线", "reading.note.created" to "批注", "reading.comment.created" to "共读回复",
    "lottery.draw.created" to "抽取纸条", "calendar.event.created" to "日程与节日",
)
internal val inboxApps = linkedMapOf("now" to "此刻", "diary" to "日记", "mailbox" to "信箱",
    "reading" to "共读", "lottery" to "天象台", "calendar" to "日历")
internal val inboxModes = linkedMapOf("ALL" to "正常", "SUMMARY" to "摘要", "MUTE" to "静音", "OFF" to "关闭")
internal fun List<AireEventRule>.modeFor(e: AireInboxEventEntity): String {
    val relevant = filter { it.recipient == e.recipientRef && (it.scope == e.type || it.scope == e.sourceApp) }
    return relevant.maxByOrNull { inboxModes.keys.indexOf(it.mode) }?.mode ?: "ALL"
}

internal data class HomeNotice(
    val row: AireInboxEventEntity, val preview: String? = null, val summary: Boolean = false,
) {
    val important = row.sourceApp in setOf("diary", "calendar", "mailbox") ||
        row.type in setOf("now.comment.created", "now.reply.created", "now.mention.created", "now.post.mentioned", "reading.comment.created")
    fun payload(count: Int = 1) = buildJsonObject {
        put("event_id", row.eventId)
        put("type", row.type)
        put("source_app", row.sourceApp)
        put("actor_ref", "user:self")
        put("recipient_ref", "aire:self")
        put("object_ref", row.objectRef)
        row.interactionRef?.let { put("interaction_ref", it) }
        put("occurred_at", row.occurredAt)
        put("revision", row.revision)
        put("priority", if (important) "HIGH" else "NORMAL")
        put("sensitivity", if (row.sourceApp == "diary") "PRIVATE_METADATA" else "PARTNER")
        put("requires_action", row.sourceApp == "diary" && row.status !in listOf("ACTED", "RETRACTED"))
        put("dedupe_key", row.eventId)
        put("status", row.status)
        put("change_count", if (count > 1) count else row.changeCount)
        if (count > 1 || summary) put("summary", true)
        if (!summary && count == 1 && row.sourceApp != "diary" && row.status != "RETRACTED") {
            preview?.let { put("preview", it) }
        }
        val actions = when {
            row.status == "RETRACTED" -> emptyList()
            row.type.startsWith("now.state.") -> listOf("read_partner")
            row.sourceApp == "diary" && row.status == "ACTED" -> listOf("access")
            row.sourceApp == "diary" -> listOf("inbox","access","allow_hour","allow_always","deny")
            row.sourceApp == "reading" -> listOf("read", "reply")
            row.type in setOf("now.comment.created", "now.reply.created", "now.mention.created") ->
                listOf("read", "interactions", "reply")
            row.sourceApp == "now" -> listOf("read", "interactions", "comment", "reaction")
            else -> listOf("read")
        }
        put("allowed_actions", JsonArray(actions.map(::JsonPrimitive)))
    }
}

internal suspend fun SharedStateDAO.liveNotice(row: AireInboxEventEntity, summary: Boolean): HomeNotice {
    val id = row.objectRef.substringAfter('/', "").substringAfter('/', "")
    val related = row.interactionRef.orEmpty().substringAfter('/')
    val preview = if (summary || row.status == "RETRACTED") null else when {
        row.type.startsWith("now.state.") -> null
        row.type.startsWith("now.post.") -> eventPost(id)
        row.sourceApp == "now" -> eventComment(related, id)
        row.sourceApp == "calendar" -> null // Only explicit reads check TASK_USER_MANAGE.
        row.type == "reading.comment.created" -> eventBookComment(row.eventId.removePrefix("reading-comment:"), related, id)
        row.sourceApp == "reading" -> eventNote(related, id, row.revision)
        else -> null
    }
    return HomeNotice(row, preview, summary)
}

/** A grouped envelope carries a sample ID, not a lossy database update. Fetch all members by batch and type. */
internal fun noticeGroups(items: List<HomeNotice>): List<List<HomeNotice>> {
    val groups = mutableListOf<MutableList<HomeNotice>>()
    for (item in items) {
        val last = groups.lastOrNull()?.last()
        val consecutive = last != null && last.row.type == item.row.type &&
            last.row.recipientRef == item.row.recipientRef && last.row.actorRef == item.row.actorRef &&
            last.summary == item.summary && item.row.occurredAt - last.row.occurredAt in 0..120_000L
        if (consecutive && (item.summary ||
                (item.row.type == "now.reaction.created" && last?.preview == item.preview))) {
            groups.last().add(item)
        } else groups.add(mutableListOf(item))
    }
    return groups
}

/** Explicit lookup only. Automatic notifications, history pages and receipts never load draw bodies or agenda notes. */
internal suspend fun SharedStateDAO.readEventObject(item: HomeNotice, replyId: String? = null): JsonObject {
    val row = item.row
    fun unavailable(reason: String) = buildJsonObject {
        put("unavailable_reason", reason)
        put("allowed_actions", JsonArray(emptyList()))
    }
    if (row.status == "RETRACTED") return unavailable("原操作已撤回")
    require(replyId == null || (replyId.isNotBlank() && (row.sourceApp == "reading" ||
        row.type in setOf("now.comment.created", "now.reply.created", "now.mention.created")))) {
        "reply_id 仅用于核验共读或此刻回复"
    }
    val id = row.objectRef.substringAfter('/', "").substringAfter('/', "")
    val related = row.interactionRef.orEmpty().substringAfter('/')
    val detail = when (row.sourceApp) {
        "lottery" -> {
            val bytes = eventDraw(id, related, row.revision)
                ?: return unavailable("抽取事件或原版本快照不可用")
            val original = decodeLifeSnapshot(bytes)
            val selected = if (":card:" in id) {
                val index = id.substringAfterLast(":card:").toIntOrNull()
                    ?: return unavailable("抽取编号无效")
                poolCards(original).getOrNull(index) ?: return unavailable("原版本中找不到该纸条")
            } else original
            buildJsonObject {
                put("draw_id", id)
                put("document_version", row.revision)
                put("text", selected)
            }
        }
        "calendar" -> {
            val event = eventCalendarRecord(id) ?: return unavailable("原日程已删除或不再可见")
            buildJsonObject {
                put("id", event.id)
                put("title", event.title)
                put("details", event.details)
                put("start_at", event.startAt)
                put("zone", event.originalTimeZoneId)
                put("all_day", event.allDay)
                put("repeat_days", event.repeatDays)
                event.remindMinutes?.let { put("remind_minutes", it) }
                event.completedOn?.let { put("completed_on", it) }
            }
        }
        "mailbox" -> {
            val title = eventLetterTitle(id, row.occurredAt) ?: return unavailable("信件已移除或拆信记录已变更")
            buildJsonObject {
                put("letter_id", id)
                put("title", title)
                put("opened_at", row.occurredAt)
            }
        }
        "reading" -> {
            val mark = eventAnnotation(related, id, row.recipientRef)
                ?: return unavailable("划线、批注或关联章节不可用")
            val comment = if (row.type == "reading.comment.created") {
                eventThreadComment(related, row.eventId.removePrefix("reading-comment:"), INFOSET_USER_ACTOR_ID)
                    ?: return unavailable("共读评论已移除或不可见")
            } else {
                if (mark.actorId != INFOSET_USER_ACTOR_ID || mark.documentVersion.toLong() != row.revision)
                    return unavailable("划线作者或版本与原事件不符")
                null
            }
            val reply = replyId?.let { eventThreadComment(related, it, row.recipientRef) }
            buildJsonObject {
                put("item_id", id)
                put("annotation_id", related)
                put("document_version", mark.documentVersion)
                put("section_id", mark.sectionId)
                put("start_offset", mark.startOffset)
                put("end_offset", mark.endOffset)
                put("quote", mark.quote)
                mark.note?.let { put("note", it) }
                if (comment != null) {
                    put("comment_id", comment.commentId)
                    put("body", comment.body)
                }
                if (replyId != null) put("reply_verified", reply != null)
                if (reply != null) putJsonObject("reply") {
                    put("comment_id", reply.commentId)
                    put("annotation_id", reply.annotationId)
                    put("body", reply.body)
                    put("created_at", reply.createdAt)
                }
            }
        }
        "now" -> {
            if (row.type.startsWith("now.state.")) return JsonObject(emptyMap())
            val body = (if (related.isBlank()) eventPostBody(id)
                else eventInteractionBody(related, id, INFOSET_USER_ACTOR_ID, null))
                ?: return unavailable("原动态或互动已移除或不再可见")
            val reply = replyId?.let { eventInteractionBody(it, id, row.recipientRef, related) }
            buildJsonObject {
                put("post_id", id)
                if (related.isNotBlank()) put("interaction_id", related)
                put(if (row.type == "now.reaction.created") "reaction" else "body", body)
                if (replyId != null) put("reply_verified", reply != null)
                if (reply != null) putJsonObject("reply") {
                    put("interaction_id", replyId)
                    put("parent_id", related)
                    put("body", reply)
                }
            }
        }
        "diary" -> buildJsonObject { put("segmentId", id) }
        else -> return JsonObject(emptyMap()) // Diary requests expose metadata only.
    }
    return buildJsonObject { put("detail", detail) }
}
