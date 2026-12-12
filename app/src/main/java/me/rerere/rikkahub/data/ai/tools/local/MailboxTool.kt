package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.int
import kotlinx.serialization.json.long
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.db.dao.MailboxLetterDAO
import me.rerere.rikkahub.data.db.entity.MailboxLetterEntity
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID

private val MAILBOX_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")

internal fun buildMailboxWriteTool(
    mailboxLetterDAO: MailboxLetterDAO,
    nowMillis: () -> Long = System::currentTimeMillis,
    senderId: String? = null,
    home: DaddyHomeRepository? = null,
    onScheduled: suspend () -> Unit = {},
): Tool = Tool(
    name = "mailbox_write_letter",
    description = """
        Place a private letter in the user's InfoSET mailbox for a future date.
        Use this only when deliberately sending words that should arrive later.
        The user can see that a letter is waiting, while its contents remain hidden until the recipient manually opens the letter after unlock_at.
        New letters contain plain text only; media and rich objects belong in Moment posts instead.
        Date-only and offset-free values use Asia/Shanghai time. The result never repeats the private letter body.
        After scheduling, do not quote or summarize the body in chat; only say that the letter was sealed.
    """.trimIndent().replace("\n", " "),
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("body", buildJsonObject {
                    put("type", "string")
                    put("maxLength", 12000)
                    put("description", "Plain text body, readable only after manual opening in the mailbox.")
                })
                put("unlock_at", buildJsonObject {
                    put("type", "string")
                    put(
                        "description",
                        "Future delivery time as yyyy-MM-dd, ISO-8601 date-time, or epoch milliseconds. " +
                            "Dates and local date-times use Asia/Shanghai."
                    )
                })
                put("source_ref", buildJsonObject {
                    put("type", "string")
                    put("maxLength", 512)
                    put("description", "Optional stable source reference for later tracing.")
                })
            },
            required = listOf("body", "unlock_at"),
        )
    },
    execute = { args ->
        home?.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val params = args.jsonObject
        val body = params.string("body")
        val unlockRaw = params.string("unlock_at")?.trim()

        if (body.isNullOrBlank() || unlockRaw.isNullOrEmpty()) {
            return@Tool mailboxToolResult(
                error = "MISSING_REQUIRED",
                message = "body and unlock_at are required.",
            )
        }
        if (body.length > 12000) {
            return@Tool mailboxToolResult(
                error = "CONTENT_TOO_LONG",
                message = "body must be at most 12000 characters.",
            )
        }

        val sourceRef = try {
            params.optionalString("source_ref", 512)
        } catch (e: IllegalArgumentException) {
            return@Tool mailboxToolResult("CONTENT_TOO_LONG", e.message ?: "source_ref is too long.")
        }

        val unlockAt = try {
            parseMailboxUnlockAt(unlockRaw)
        } catch (e: IllegalArgumentException) {
            return@Tool mailboxToolResult("INVALID_TIME", e.message ?: "Invalid unlock_at.")
        }
        val writtenAt = nowMillis()
        if (unlockAt <= writtenAt) {
            return@Tool mailboxToolResult("TIME_NOT_FUTURE", "unlock_at must be in the future.")
        }

        val id = UUID.randomUUID().toString()
        mailboxLetterDAO.insert(
            MailboxLetterEntity(
                id = id,
                title = "未来信",
                summary = null,
                salutation = null,
                body = body,
                signature = null,
                unlockAt = unlockAt,
                writtenAt = writtenAt,
                openedAt = null,
                source = if (senderId == null) "ai" else "assistant_sent",
                sourceRef = if (senderId == null) sourceRef else buildJsonObject {
                    put("senderId", senderId); put("location", sourceRef)
                }.toString(),
            )
        )
        onScheduled()
        home?.recordAudit(
            action = "MAILBOX_WRITE",
            capability = DaddyCapability.TOOL_EXECUTE,
            sourceRef = senderId,
            targetRef = id,
            result = "SUCCEEDED",
            detail = "unlockAt=$unlockAt",
            executionSource = "CHAT_TOOL",
        )

        listOf(
            UIMessagePart.Text(
                buildJsonObject {
                    put("status", "scheduled")
                    put("id", id)
                    put("unlock_at", Instant.ofEpochMilli(unlockAt).atZone(MAILBOX_ZONE).toString())
                }.toString()
            )
        )
    },
)


internal fun buildMailboxOpenTool(
    mailboxLetterDAO: MailboxLetterDAO,
    recipientId: String,
    home: DaddyHomeRepository? = null,
    nowMillis: () -> Long = System::currentTimeMillis,
): Tool {
    require(recipientId.isNotBlank()) { "recipientId must not be blank" }
    return Tool(
        name = "mailbox_open_letter",
        description = """
            Open one future letter addressed to you by its stable letter_id.
            Before unlock_at, this returns only a sealed status and the delivery time.
            On or after unlock_at, calling this tool is your deliberate opening action: openedAt is recorded
            and the plain-text body is returned. It cannot read letters addressed to another assistant.
        """.trimIndent().replace("\n", " "),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("letter_id", buildJsonObject {
                        put("type", "string")
                        put("description", "Stable mailbox letter id.")
                    })
                },
                required = listOf("letter_id"),
            )
        },
        execute = { args ->
            home?.requireCapability(DaddyCapability.TOOL_EXECUTE)
            val id = args.jsonObject.string("letter_id")?.trim().orEmpty()
            if (id.isEmpty()) {
                return@Tool mailboxToolResult("MISSING_REQUIRED", "letter_id is required.")
            }

            val availability = mailboxLetterDAO.getRecipientAvailability(id, recipientId)
                ?: return@Tool listOf(
                    UIMessagePart.Text(
                        buildJsonObject {
                            put("status", "unavailable")
                            put("id", id)
                        }.toString()
                    )
                )

            val now = nowMillis()
            if (availability.unlockAt > now) {
                return@Tool listOf(
                    UIMessagePart.Text(
                        buildJsonObject {
                            put("status", "sealed")
                            put("id", id)
                            put("unlock_at", Instant.ofEpochMilli(availability.unlockAt).atZone(MAILBOX_ZONE).toString())
                        }.toString()
                    )
                )
            }

            val opened = mailboxLetterDAO.open(id, now, recipientId)
                ?: return@Tool listOf(
                    UIMessagePart.Text(
                        buildJsonObject {
                            put("status", "unavailable")
                            put("id", id)
                        }.toString()
                    )
                )

            home?.recordAudit(
                action = "MAILBOX_OPEN",
                capability = DaddyCapability.TOOL_EXECUTE,
                sourceRef = recipientId,
                targetRef = opened.id,
                result = "SUCCEEDED",
                executionSource = "CHAT_TOOL",
            )
            listOf(
                UIMessagePart.Text(
                    buildJsonObject {
                        put("status", "opened")
                        put("id", opened.id)
                        put("unlock_at", Instant.ofEpochMilli(opened.unlockAt).atZone(MAILBOX_ZONE).toString())
                        put("opened_at", Instant.ofEpochMilli(opened.openedAt ?: now).atZone(MAILBOX_ZONE).toString())
                        put("body", opened.body)
                    }.toString()
                )
            )
        },
    )
}

internal fun parseMailboxUnlockAt(value: String): Long {
    value.toLongOrNull()?.let { return it }

    val instant = runCatching { Instant.parse(value) }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(value).toInstant() }.getOrNull()
        ?: runCatching { ZonedDateTime.parse(value).toInstant() }.getOrNull()
        ?: runCatching { LocalDateTime.parse(value).atZone(MAILBOX_ZONE).toInstant() }.getOrNull()
        ?: runCatching { LocalDate.parse(value).atStartOfDay(MAILBOX_ZONE).toInstant() }.getOrNull()
        ?: throw IllegalArgumentException(
            "unlock_at must be yyyy-MM-dd, an ISO-8601 date-time, or epoch milliseconds."
        )
    return instant.toEpochMilli()
}

private fun kotlinx.serialization.json.JsonObject.string(key: String): String? =
    get(key)?.jsonPrimitive?.contentOrNull

private fun kotlinx.serialization.json.JsonObject.optionalString(key: String, maxLength: Int): String? {
    val raw = string(key)?.trim().orEmpty()
    require(raw.length <= maxLength) { "$key must be at most $maxLength characters." }
    return raw.ifEmpty { null }
}

private fun mailboxToolResult(error: String, message: String): List<UIMessagePart> = listOf(
    UIMessagePart.Text(
        buildJsonObject {
            put("error", error)
            put("message", message)
        }.toString()
    )
)

internal fun buildMailboxQueryTool(
    dao: MailboxLetterDAO,
    actor: String,
    home: DaddyHomeRepository? = null,
) = Tool(
    name = "mailbox_query",
    description = "查自己的已寄信件与收件箱，按范围浏览可拆、已拆、未到期的信。从收件箱取得的 ID 可以交给 mailbox_open_letter。Query statuses include upcoming, ready, opened, sent_upcoming, sent_ready, sent_opened. Query returns safe metadata only. Search by ID or already-opened received title/body; sealed content cannot match. Filter unlock time with from/to epoch milliseconds. Use next to page.",
    parameters = { InputSchema.Obj(buildJsonObject {
        put("box", buildJsonObject { put("type", "string"); put("enum", buildJsonArray {
            listOf("sent", "inbox", "upcoming", "ready", "opened", "sent_upcoming", "sent_ready", "sent_opened").forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
        }) })
        put("after", buildJsonObject { put("type", "string") })
        put("limit", buildJsonObject { put("type", "integer") })
        put("query", buildJsonObject { put("type", "string") })
        for (key in listOf("from", "to")) put(key, buildJsonObject { put("type", "integer") })
    }, listOf("box")) },
    execute = { raw ->
        home?.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val args = raw.jsonObject
        val box = args.getValue("box").jsonPrimitive.content
        val limit = args["limit"]?.jsonPrimitive?.int ?: 30
        require(limit in 1..100 && box in setOf("sent", "inbox", "upcoming", "ready", "opened", "sent_upcoming", "sent_ready", "sent_opened"))
        val from = args["from"]?.jsonPrimitive?.long ?: Long.MIN_VALUE
        val to = args["to"]?.jsonPrimitive?.long ?: Long.MAX_VALUE
        require(from <= to)
        val now = System.currentTimeMillis()
        val rows = dao.queryActorMailboxStatus(actor, box, now, args["after"]?.jsonPrimitive?.content.orEmpty(),
            limit + 1, args["query"]?.jsonPrimitive?.content.orEmpty(), from, to)
        home?.recordAudit(
            action = "MAILBOX_QUERY",
            capability = DaddyCapability.TOOL_EXECUTE,
            sourceRef = actor,
            result = "SUCCEEDED",
            detail = "box=$box count=${rows.take(limit).size}",
            executionSource = "CHAT_TOOL",
        )
        listOf(UIMessagePart.Text(buildJsonObject {
            put("letters", buildJsonArray { for (row in rows.take(limit)) add(buildJsonObject {
                put("id", row.id)
                put("unlockAt", row.unlockAt)
                row.writtenAt?.let { put("writtenAt", it) }
                val opened = row.openedAt?.let { it in row.unlockAt..now } == true
                put("status", if (opened) "opened" else if (row.unlockAt > now) "upcoming" else "ready")
                if (opened) row.openedAt?.let { put("openedAt", it) }
            }) })
            if (rows.size > limit) put("next", rows[limit - 1].id)
        }.toString()))
    },
)
