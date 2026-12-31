package me.rerere.rikkahub.data.vault

import java.util.UUID
import kotlinx.serialization.json.*

internal class DiaryPageRecycled : IllegalStateException()
internal class DiaryReceiptMismatch : IllegalStateException()

/** A receipt identifies one deletion cycle, not just a page. Old receipts cannot restore a later deletion. */
internal data class DiaryReceipt(
    val id: UUID,
    val owner: DiaryOwner,
    val day: String,
    val receipt: UUID,
    val deletedAt: Long,
    val deletedVersion: Long,
    val restoredAt: Long? = null,
) {
    val trashed get() = restoredAt == null
    val version get() = if (trashed) deletedVersion else Math.addExact(deletedVersion, 1L)

    fun stored() = buildJsonObject {
        put("receipt", receipt.toString())
        put("deletedAt", deletedAt)
        put("deletedVersion", deletedVersion)
        restoredAt?.let { put("restoredAt", it) }
    }
}

internal data class DiaryTrashItem(val record: DiaryReceipt, val preview: String, val fileCount: Int)

internal fun DiaryEntry.recycleRecord(): DiaryReceipt? {
    val saved = row["diaryRecycle"]?.jsonObject ?: return null
    require(!privatePage && !imported)
    val value = DiaryReceipt(
        id, owner, day, UUID.fromString(saved.field("receipt")), saved.field("deletedAt").toLong(),
        saved.field("deletedVersion").toLong(), saved["restoredAt"]?.jsonPrimitive?.long,
    )
    require(saved == value.stored() && value.deletedAt > 0 && value.deletedVersion >= 2 &&
        (value.restoredAt ?: 1L) > 0 && value.version == version)
    return value
}

internal fun DiaryEntry.recycleChange(
    actor: DiaryOwner, expected: Long, restoring: UUID?, now: Long,
): DiaryReceipt {
    check(owner == actor && !privatePage && !imported)
    val last = recycle
    if (restoring != null) {
        if (last == null || restoring != last.receipt) throw DiaryReceiptMismatch()
        if (expected != last.deletedVersion) throw DiaryVersionChanged()
        return if (last.trashed) last.copy(restoredAt = now) else last
    }
    if (last != null && last.trashed && expected == last.deletedVersion - 1) return last
    if (expected != version || trashed) throw DiaryVersionChanged()
    return DiaryReceipt(id, owner, day, UUID.randomUUID(), now, Math.addExact(version, 1L))
}

internal fun DiaryEntry.withReceipt(record: DiaryReceipt): JsonObject = JsonObject(row + buildJsonObject {
    // Older readers reject schema 3 rather than showing a recycled page as a normal shared entry.
    put("diarySchema", if (record.trashed) 3 else 2)
    put("version", record.version)
    put("diaryRecycle", record.stored())
})
