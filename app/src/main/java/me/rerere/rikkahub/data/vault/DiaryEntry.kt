package me.rerere.rikkahub.data.vault

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Base64
import java.util.UUID
import kotlinx.serialization.json.*

internal enum class DiaryOwner { YIN, AIRE }
internal enum class DiaryVisibility { SHARED, PRIVATE }
internal enum class DiaryAction { REQUEST, WITHDRAW, DENY, ALLOW_HOUR, ALLOW_ALWAYS, REVOKE }
internal data class DiaryEvent(val action: DiaryAction, val actor: DiaryOwner, val at: Long)
internal class DiaryVersionChanged : IllegalStateException()
internal const val DIARY_HOUR = 3_600_000L

internal data class DiaryAccess(val pending: Boolean = false, val until: Long? = null) {
    fun active(now: Long) = until != null && now < until

    fun canRead(owner: DiaryOwner, visibility: DiaryVisibility, viewer: DiaryOwner, now: Long) =
        viewer == owner || visibility == DiaryVisibility.SHARED || active(now)

    fun apply(owner: DiaryOwner, event: DiaryEvent): DiaryAccess {
        val mine = event.actor == owner
        return when (event.action) {
            DiaryAction.REQUEST -> {
                check(!mine && !pending && !active(event.at))
                DiaryAccess(pending = true)
            }
            DiaryAction.WITHDRAW, DiaryAction.DENY -> {
                check(pending && mine == (event.action == DiaryAction.DENY))
                DiaryAccess()
            }
            DiaryAction.ALLOW_HOUR, DiaryAction.ALLOW_ALWAYS -> {
                check(mine)
                DiaryAccess(until = if (event.action == DiaryAction.ALLOW_ALWAYS) Long.MAX_VALUE else Math.addExact(event.at, DIARY_HOUR))
            }
            DiaryAction.REVOKE -> {
                check(mine && until != null)
                DiaryAccess()
            }
        }
    }
}

internal class DiaryFile private constructor(val name: String, private val payload: String?, metadataOnly: Boolean) {
    constructor(name: String, encoded: String) : this(name, encoded, false)
    val encoded: String get() = checkNotNull(payload)
    companion object {
        fun label(name: String) = DiaryFile(name, null, true)
    }
    init {
        require(name.isNotBlank() && name.length <= 180 && name.none { it.isISOControl() || it == '/' || it == '\\' })
        if (!metadataOnly) require(encoded.length in 1..5_592_408 && Base64.getDecoder().decode(encoded).size in 1..4_194_304)
    }

    fun json() = buildJsonObject { put("name", name); put("data", encoded) }
}

internal fun diaryDay(at: Long): String =
    Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate().toString()

// A locked page has no content object, even for search, attachments or accessibility.
internal class DiaryContent(
    val body: String,
    val title: String,
    val tags: List<String>,
    val files: List<DiaryFile>,
    val source: String,
    val category: String,
)

internal class DiaryPageView(
    val id: UUID,
    val version: Long,
    val owner: DiaryOwner,
    val visibility: DiaryVisibility,
    val day: String,
    val created: Long,
    val edited: Long,
    val access: DiaryAccess,
    val events: List<DiaryEvent>,
    val content: DiaryContent?,
    val imported: Boolean,
) {
    fun locked() = if (content == null) this else DiaryPageView(id, version, owner, visibility, day, created, edited, access, events, null, imported)

    fun matches(word: String): Boolean {
        if (word.isBlank() || day.contains(word)) return true
        val visible = content ?: return false
        return with(visible) {
            body.contains(word, true) || title.contains(word, true) || source.contains(word, true) ||
                tags.any { it.contains(word.removePrefix("#"), true) } || files.any { it.name.contains(word, true) }
        }
    }
}

internal fun JsonObject.withDiaryDefaults(): JsonObject {
    if (field("kind") != "JRN" || "diarySchema" in this) return this
    // Pre-1215 JRN never carried access controls. Do not infer grants from imported fields.
    return JsonObject(this - "diaryRecycle" + buildJsonObject {
        put("diarySchema", 2)
        put("owner", "aire")
        put("visibility", "private")
        put("day", diaryDay(field("createdAt").toLong()))
        put("editedAt", field("createdAt").toLong())
        put("events", JsonArray(emptyList()))
        put("tags", JsonArray(emptyList()))
        put("attachments", JsonArray(emptyList()))
    })
}

internal fun diaryFields(body: String, tags: List<String>, files: List<DiaryFile>) = buildJsonObject {
    require(body.isNotBlank() && body.length <= 80_000)
    val labels = tags.map { it.trim().removePrefix("#") }.filter { it.isNotEmpty() }.distinct()
    require(labels.size <= 24 && labels.all { it.length <= 48 })
    require(files.size <= 6 && files.sumOf { it.encoded.length.toLong() } <= 11_184_820L)
    put("body", body)
    put("tags", JsonArray(labels.map(::JsonPrimitive)))
    put("attachments", JsonArray(files.map { it.json() }))
}

internal fun newDiary(
    owner: DiaryOwner, visibility: DiaryVisibility, body: String, tags: List<String>, files: List<DiaryFile>,
    id: UUID = UUID.randomUUID(), created: Long = System.currentTimeMillis(), day: String = diaryDay(created),
    edited: Long = created, origin: String = "infoset",
): JsonObject = JsonObject(buildJsonObject {
    put("id", id.toString())
    put("kind", "JRN")
    put("source_tag", "AIRE-JRN-$origin-$id")
    put("origin", origin)
    put("createdAt", created)
    put("version", 1)
    put("title", "")
    put("category", "journal")
    put("day", day)
    put("editedAt", edited)
    put("diarySchema", 2)
    put("owner", owner.name.lowercase())
    put("visibility", visibility.name.lowercase())
    put("events", JsonArray(emptyList()))
} + diaryFields(body, tags, files))

internal class DiaryEntry(val row: JsonObject) {
    val id = UUID.fromString(row.field("id"))
    val owner = DiaryOwner.valueOf(row.field("owner").uppercase())
    val visibility = DiaryVisibility.valueOf(row.field("visibility").uppercase())
    val version = row.field("version").toLong()
    val day = LocalDate.parse(row.field("day")).toString()
    val created = row.field("createdAt").toLong()
    val edited = row.field("editedAt").toLong()
    val imported = "receipt" in row
    val events = row.getValue("events").jsonArray.map {
        val e = it.jsonObject
        DiaryEvent(DiaryAction.valueOf(e.field("action")), DiaryOwner.valueOf(e.field("actor")), e.field("at").toLong())
    }
    val access = events.fold(DiaryAccess()) { state, event -> state.apply(owner, event) }
    val privatePage get() = visibility == DiaryVisibility.PRIVATE

    val recycle = recycleRecord()
    val trashed get() = recycle?.trashed == true

    init {
        require(row.field("kind") == "JRN" && row.field("diarySchema") == (if (trashed) "3" else "2"))
        require(created > 0 && edited > 0 && version > events.size && (privatePage || events.isEmpty()))
        require(events.all { it.at > 0 } && events.zipWithNext().all { (a,b) -> a.at <= b.at })
        require(row.field("owner") == owner.name.lowercase() && row.field("visibility") == visibility.name.lowercase())
        if (imported) {
            require(owner == DiaryOwner.AIRE && privatePage)
            check(row.field("digest") == journalHash(row.field("body")))
        }
    }

    private fun requireActive() {
        if (trashed) throw DiaryPageRecycled()
    }

    fun canRead(viewer: DiaryOwner, now: Long) = !trashed && access.canRead(owner, visibility, viewer, now)

    // An access lookup never needs the author's text, tags or attachment data.
    fun header(): DiaryPageView {
        requireActive()
        return snapshot(null)
    }

    private fun snapshot(content: DiaryContent?) =
        DiaryPageView(id, version, owner, visibility, day, created, edited, access, events, content, imported)

    fun view(viewer: DiaryOwner, now: Long, metadataOnly: Boolean = false): DiaryPageView {
        requireActive()
        return snapshot(if (canRead(viewer, now)) content(metadataOnly) else null)
    }

    fun validateStoredContent() {
        content(metadataOnly = false)
    }

    private fun content(metadataOnly: Boolean): DiaryContent {
        val tags = row.getValue("tags").jsonArray.map { it.jsonPrimitive.content }
        val attachments = row.getValue("attachments").jsonArray
        require(attachments.size <= 6 && tags.size <= 24 && tags.all { it.length <= 48 })
        return DiaryContent(
            row.field("body"), row.field("title"), tags,
            attachments.map {
                val name = it.jsonObject.field("name")
                if (metadataOnly) DiaryFile.label(name) else DiaryFile(name, it.jsonObject.field("data"))
            },
            row.field("source_tag"), row.field("category")
        )
    }

    fun change(actor: DiaryOwner, action: DiaryAction, now: Long): JsonObject {
        require(privatePage && now >= (events.lastOrNull()?.at ?: 1))
        access.apply(owner, DiaryEvent(action, actor, now))
        val event = buildJsonObject { put("actor", actor.name); put("action", action.name); put("at", now) }
        return JsonObject(row + buildJsonObject {
            put("version", version + 1)
            put("events", JsonArray(row.getValue("events").jsonArray + event))
        })
    }

    fun edit(actor: DiaryOwner, body: String, tags: List<String>, files: List<DiaryFile>, now: Long): JsonObject {
        requireActive()
        require(actor == owner && !imported && day == diaryDay(now))
        return JsonObject(row - "diaryRecycle" + diaryFields(body, tags, files) + buildJsonObject {
            put("editedAt", now)
            put("version", version + 1)
        })
    }
}
