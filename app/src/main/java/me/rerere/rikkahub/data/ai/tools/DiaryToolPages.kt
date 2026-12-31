package me.rerere.rikkahub.data.ai.tools

import java.util.UUID
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.vault.*

private const val DIARY_PAGE_SIZE = 24

/** Both rights refer to this exact revision and instant. The tool caller is always Aire. */
internal fun DiaryPageView.diaryAccessReceipt(now: Long): JsonObject = buildJsonObject {
    val yin = access.canRead(owner, visibility, DiaryOwner.YIN, now)
    val aire = access.canRead(owner, visibility, DiaryOwner.AIRE, now)
    val last = events.lastOrNull()
    val state = when {
        visibility == DiaryVisibility.SHARED -> "shared"
        access.pending -> "pending"
        access.until == Long.MAX_VALUE -> "always"
        access.active(now) -> "hour"
        access.until != null -> "expired"
        last?.action == DiaryAction.REVOKE -> "revoked"
        last?.action == DiaryAction.DENY -> "denied"
        last?.action == DiaryAction.WITHDRAW -> "withdrawn"
        else -> "private"
    }
    put("segmentId", id.toString())
    put("version", version)
    put("owner", owner.name.lowercase())
    put("day", day)
    put("visibility", visibility.name.lowercase())
    put("pending", access.pending)
    put("access_state", state)
    put("readable", aire)
    put("aire_readable", aire)
    put("yin_readable", yin)
    if (access.pending && last != null) put("requested_at", last.at)
    if (access.active(now)) put("until", checkNotNull(access.until))
}

internal fun diaryToolPage(
    pages: List<DiaryPageView>,
    inbox: Boolean,
    day: String,
    query: String,
    segmentId: UUID?,
    offset: Int,
    now: Long,
): JsonObject {
    val matching = pages.filter { row ->
        (!inbox || (row.owner == DiaryOwner.AIRE && row.visibility == DiaryVisibility.PRIVATE && row.access.pending)) &&
            (segmentId == null || row.id == segmentId) && row.day.startsWith(day) &&
            (if (row.visibility == DiaryVisibility.SHARED) row.matches(query) else row.day.contains(query))
    }
    val ordered = if (inbox) {
        matching.sortedWith(compareByDescending<DiaryPageView> { it.events.lastOrNull()?.at }.thenBy { it.id })
    } else matching
    return diaryBatch(ordered, offset) { row ->
        val receipt = row.diaryAccessReceipt(now)
        if (row.visibility == DiaryVisibility.SHARED) {
            val content = checkNotNull(row.content)
            JsonObject(receipt + buildJsonObject {
                put("body", content.body.take(1500))
                put("tags", JsonArray(content.tags.map(::JsonPrimitive)))
            })
        } else receipt
    }
}

internal fun DiaryReceipt.toolReceipt() = buildJsonObject {
    put("status", if (trashed) "trashed" else "restored")
    put("segmentId", id.toString())
    put("owner", owner.name.lowercase())
    put("day", day)
    put("version", version)
    put("receipt", receipt.toString())
    put("deleted_at", deletedAt)
    put("can_restore", trashed)
    restoredAt?.let { put("restored_at", it) }
}

internal fun diaryTrashPage(
    items: List<DiaryTrashItem>, day: String, segmentId: UUID?, offset: Int,
): JsonObject {
    val records = items.map { it.record }.filter {
        it.owner == DiaryOwner.AIRE && it.trashed && (segmentId == null || it.id == segmentId) && it.day.startsWith(day)
    }
    return diaryBatch(records, offset) { it.toolReceipt() }
}

private fun <T> diaryBatch(ordered: List<T>, offset: Int, render: (T) -> JsonObject): JsonObject {
    require(offset >= 0)
    val batch = ordered.drop(offset).take(DIARY_PAGE_SIZE)
    val next = offset + batch.size
    return buildJsonObject {
        put("total", ordered.size)
        put("offset", offset)
        put("has_more", next < ordered.size)
        if (next < ordered.size) put("next_offset", next)
        put("items", JsonArray(batch.map(render)))
    }
}
