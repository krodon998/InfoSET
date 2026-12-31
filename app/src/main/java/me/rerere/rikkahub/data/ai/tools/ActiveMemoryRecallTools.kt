package me.rerere.rikkahub.data.ai.tools

import androidx.room.withTransaction
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.rikkahub.data.vault.forOrdinaryChat
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity
import me.rerere.rikkahub.data.repository.DADDY_ACTOR_ID
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryRecallFilters
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.model.RecallPreferences
import java.time.Instant
import me.rerere.rikkahub.data.archive.archiveOrigin
import me.rerere.rikkahub.data.archive.sourceClock
import java.time.LocalDate
import java.time.ZoneId
import kotlin.uuid.Uuid

private const val ACTIVE_RECALL_DEFAULT_LIMIT = 6
private const val ACTIVE_RECALL_MAX_LIMIT = 12
private const val ACTIVE_RECALL_ATOM_BUDGET = 1_500
private const val ACTIVE_RECALL_MESSAGE_CHARS = 640
private const val ACTIVE_RECALL_CONTEXT_CHARS = 320
private const val ACTIVE_RECALL_ARCHIVE_CHARS = 6_000
private const val ACTIVE_RECALL_SOURCE_LIMIT = 4

fun buildActiveMemoryRecallTools(
    repository: AtomicMemoryRepository,
    conversationRepository: ConversationRepository,
    memoryId: String,
    assistantId: Uuid,
    currentConversationId: Uuid,
    database: AppDatabase,
    home: DaddyHomeRepository,
    recallPreferences: suspend () -> RecallPreferences = { RecallPreferences() },
    recallBudget: suspend () -> Int,
): List<Tool> = listOf(
    Tool(
        name = "memory_recall",
        description = """
            Deliberately search long-term memory and the canonical Conversation Archive.
            Use this when passive memory surfacing is insufficient, when exact wording or provenance matters,
            or when you need older context by keywords, exact phrase, date range, person, topic, or conversation id.
            Results include stable atom/source ids and archive conversation/message ids. Search returns compact evidence previews.
            Use conversation_id plus message_id to read one specific original, with text_offset and text_limit for additional pages.
            Use if_source_version from the prior result to avoid joining pages of an edited original.
            Set context_radius explicitly to request surrounding visible original messages; previews are not the full original.
            Detailed ranking is available by inspecting trace_id.
        """.trimIndent(),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("query", stringSchema("Keyword query. Optional when another filter is supplied."))
                    put("exact_phrase", stringSchema("Exact phrase that must appear in the atom or archive message."))
                    put("from_date", stringSchema("Inclusive local date in YYYY-MM-DD."))
                    put("to_date", stringSchema("Inclusive local date in YYYY-MM-DD."))
                    put("person", stringSchema("Person/name filter."))
                    put("topic", stringSchema("Topic filter."))
                    put("conversation_id", stringSchema("Restrict archive/source results to one conversation id."))
                    put("source_ref", stringSchema("Source reference or original external window ID. Restricts both atoms and archive hits."))
                    put("message_id", stringSchema("Read this exact visible original; requires conversation_id."))
                    put("text_offset", intSchema("UTF-16 offset when reading one original (default 0)."))
                    put("text_limit", intSchema("Original page size in characters (default/max 6000); only for message_id."))
                    put("if_source_version", stringSchema("Expected visible original version from a previous result; only for message_id."))
                    put("context_radius", intSchema("Archive messages before and after each hit (default 0, max 5)."))
                    put("include_ranking", buildJsonObject { put("type", "boolean") })
                    put("token_budget", intSchema("Atom recall tokens for this call, capped by the assistant recall budget."))
                    put("threshold", buildJsonObject { put("type", "number"); put("minimum", 0) })
                    put("include_archive", buildJsonObject { put("type", "boolean") })
                    put("limit", intSchema("Maximum atom and archive results each (default 6, max 12)."))
                }
            )
        },
        execute = { raw ->
            val preferences = recallPreferences()
            val userBudget = preferences.budget(recallBudget())
            database.withTransaction {
                home.requireCapability(DaddyCapability.TOOL_EXECUTE)
                home.requireCapability(DaddyCapability.MEMORY_READ)
                val args = raw.jsonObject
                val includeArchive = preferences.includeArchive && (args["include_archive"]?.jsonPrimitive?.boolean ?: true)
                if (includeArchive) home.requireCapability(DaddyCapability.ARCHIVE_READ)
                val budget = (args["token_budget"]?.jsonPrimitive?.int ?: preferences.tokenBudget ?: ACTIVE_RECALL_ATOM_BUDGET).coerceIn(0, userBudget)
                val threshold = args["threshold"]?.jsonPrimitive?.double ?: preferences.threshold
                val query = args.stringOrNull("query")
                val exactPhrase = args.stringOrNull("exact_phrase")
                val person = args.stringOrNull("person")
                val topic = args.stringOrNull("topic")
                val conversationFilter = args.stringOrNull("conversation_id")
                val sourceRef = args.stringOrNull("source_ref")
                val messageId = args.stringOrNull("message_id")?.let {
                    runCatching { Uuid.parse(it) }.getOrElse { error("invalid message_id") }
                }
                require(messageId == null || (!conversationFilter.isNullOrBlank() && includeArchive)) {
                    "message_id requires conversation_id and enabled archive access"
                }
                require(messageId != null || (!args.containsKey("text_offset") && !args.containsKey("text_limit") && !args.containsKey("if_source_version"))) {
                    "text_offset, text_limit and if_source_version require message_id"
                }
                val expectedSourceVersion = args.stringOrNull("if_source_version")
                val textOffset = (args["text_offset"]?.jsonPrimitive?.intOrNull ?: 0).coerceAtLeast(0)
                val textLimit = (args["text_limit"]?.jsonPrimitive?.intOrNull ?: ACTIVE_RECALL_ARCHIVE_CHARS)
                    .coerceIn(2, ACTIVE_RECALL_ARCHIVE_CHARS)
                val fromDate = args.dateOrNull("from_date")
                val toDate = args.dateOrNull("to_date")
                require(
                    listOf(query, exactPhrase, person, topic, conversationFilter, sourceRef).any { !it.isNullOrBlank() } ||
                        fromDate != null || toDate != null
                ) { "memory_recall needs at least one query or filter" }
                require(fromDate == null || toDate == null || !fromDate.isAfter(toDate)) {
                    "from_date must be on or before to_date"
                }

                val targetConversationId = conversationFilter?.let {
                    runCatching { Uuid.parse(it) }.getOrElse { error("invalid conversation_id") }
                }
                val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: preferences.topK ?: ACTIVE_RECALL_DEFAULT_LIMIT)
                    .coerceIn(1, ACTIVE_RECALL_MAX_LIMIT)
                val radius = (args["context_radius"]?.jsonPrimitive?.intOrNull ?: 0).coerceIn(0, 5)
                val zone = ZoneId.systemDefault()
                val atomQuery = exactPhrase ?: query ?: person ?: topic ?: ""
                val atomResult = repository.activeRecall(
                    memoryId = memoryId,
                    query = atomQuery,
                    tokenBudget = budget,
                    topK = limit, threshold = threshold, weights = preferences.weights, includeAtoms = preferences.includeAtoms && messageId == null,
                    conversationId = currentConversationId.toString(),
                    destination = "ACTIVE_RECALL_TOOL",
                    scopeKeys = setOfNotNull("assistant:$assistantId", conversationRepository.getConversationById(currentConversationId)
                        ?.config?.projectContext?.projectId?.let { "project:$it" }),
                    filters = MemoryRecallFilters(
                        exactPhrase = exactPhrase,
                        person = person,
                        topic = topic,
                        occurredFrom = fromDate?.atStartOfDay(zone)?.toInstant()?.toEpochMilli(),
                        occurredTo = toDate?.plusDays(1)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli()?.minus(1),
                        sourceRef = sourceRef ?: conversationFilter,
                        conversationRef = conversationFilter.takeIf { sourceRef != null },
                    ),
                )
                val selectedAtoms = atomResult.candidates.filter { it.injected }.take(limit)
                val sourcesByAtom = selectedAtoms.associate { candidate ->
                    candidate.atom.id to repository.sourcesOf(memoryId, candidate.atom.id)
                }
                val archive = if (includeArchive) searchArchive(
                    conversationRepository = conversationRepository,
                    assistantId = assistantId,
                    query = query,
                    exactPhrase = exactPhrase,
                    person = person,
                    topic = topic,
                    fromDate = fromDate,
                    toDate = toDate,
                    conversationId = targetConversationId,
                    sourceRef = sourceRef,
                    messageId = messageId,
                    expectedSourceVersion = expectedSourceVersion,
                    limit = limit,
                ) else emptyList()

                database.daddyHomeDao().upsertAuditEvent(ActorAuditEventEntity(
                    id = atomResult.traceId, actorId = DADDY_ACTOR_ID, action = "memory_recall",
                    capability = DaddyCapability.MEMORY_READ.name, executionSource = "CHAT_TOOL", sourceRef = memoryId,
                    targetRef = currentConversationId.toString(), result = "SUCCEEDED", occurredAt = atomResult.createdAt,
                ))
                listOf(
                    UIMessagePart.Text(
                        buildJsonObject {
                            put("mode", "ACTIVE_RECALL")
                            put("trace_id", atomResult.traceId)
                            put("operationId", atomResult.traceId)
                            put("token_budget", atomResult.tokenBudget)
                            put("injected_tokens", atomResult.injectedTokens)
                            put("total_candidates", atomResult.candidates.size)
                            val rankingLimit = if (args["include_ranking"]?.jsonPrimitive?.boolean == true) 24 else 8
                            put("ranking_truncated", atomResult.candidates.size > rankingLimit)
                            put("ranking", buildJsonArray {
                                atomResult.candidates.take(rankingLimit).forEach { candidate ->
                                    add(buildJsonObject {
                                        put("atom_id", candidate.atom.id)
                                        put("rank", candidate.rank)
                                        put("score", candidate.totalScore)
                                        put("token_cost", candidate.tokenCost)
                                        put("injected", candidate.injected)
                                        candidate.filteredReason?.let { put("filtered_reason", it.name) }
                                    })
                                }
                            })
                            put("atoms", buildJsonArray {
                                selectedAtoms.forEach { candidate ->
                                    val atom = candidate.atom
                                    add(buildJsonObject {
                                        put("atom_id", atom.id)
                                        put("statement", atom.statement)
                                        atom.occurredAt?.let {
                                            put("occurred_at", Instant.ofEpochMilli(it).toString())
                                        }
                                        put("sources", buildJsonArray {
                                            val sources = sourcesByAtom[atom.id].orEmpty()
                                            sources.take(ACTIVE_RECALL_SOURCE_LIMIT).forEach { (kind, ref) ->
                                                add(buildJsonObject {
                                                    put("kind", kind)
                                                    put("ref", ref)
                                                })
                                            }
                                        })
                                        put("source_count", sourcesByAtom[atom.id].orEmpty().size)
                                        // Atom statements are not archive originals. Explicit evidence reading is separate.
                                        atom.sourceExcerpt?.let {
                                            put("source_excerpt", it.take(ACTIVE_RECALL_CONTEXT_CHARS))
                                            put("source_excerpt_truncated", it.length > ACTIVE_RECALL_CONTEXT_CHARS)
                                        }
                                    })
                                }
                            })
                            val archiveBudget = ArchivePreviewBudget(ACTIVE_RECALL_ARCHIVE_CHARS)
                            val hitIds = archive.map { it.messages[it.index].id }.toSet()
                            val emittedContext = mutableSetOf<Uuid>()
                            put("archive", buildJsonArray {
                                for (hit in archive) {
                                    if (archiveBudget.remaining <= 0) break
                                    add(hit.toJson(
                                        radius = radius,
                                        budget = archiveBudget,
                                        excerptQuery = exactPhrase ?: query,
                                        directOffset = textOffset.takeIf { messageId != null },
                                        directLimit = textLimit,
                                        hitIds = hitIds,
                                        emittedContext = emittedContext,
                                        // Reserve a fair share so the first long hit does not consume all other hits.
                                        hitLimit = if (messageId != null) textLimit else
                                            minOf(ACTIVE_RECALL_MESSAGE_CHARS, ACTIVE_RECALL_ARCHIVE_CHARS / archive.size),
                                        perHitLimit = ACTIVE_RECALL_ARCHIVE_CHARS / archive.size,
                                    ))
                                }
                            })
                            put("archive_text_chars_used", ACTIVE_RECALL_ARCHIVE_CHARS - archiveBudget.remaining)
                            put("archive_text_char_limit", ACTIVE_RECALL_ARCHIVE_CHARS)
                        }.toString()
                    )
                )
            }
        }
    ),
    Tool(
        name = "memory_recall_trace",
        description = "Inspect or delete one recall trace belonging to this memory library. Inspect returns the stored trace and ranked candidates. Delete removes the trace and its candidates only; memory atoms and Conversation Archive stay unchanged.",
        needsApproval = { it.jsonObject["action"]?.jsonPrimitive?.contentOrNull == "delete" },
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("action", buildJsonObject {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            add(JsonPrimitive("inspect"))
                            add(JsonPrimitive("delete"))
                        })
                    })
                    put("trace_id", stringSchema("Stable trace_id returned by memory_recall."))
                },
                required = listOf("action", "trace_id"),
            )
        },
        execute = { raw ->
            home.requireCapability(DaddyCapability.TOOL_EXECUTE)
            home.requireCapability(DaddyCapability.MEMORY_READ)
            val args = raw.jsonObject
            val action = args.getValue("action").jsonPrimitive.content
            val traceId = args.getValue("trace_id").jsonPrimitive.content
            val trace = repository.trace(traceId)
            require(trace == null || trace.memoryId == memoryId) { "Recall trace belongs to another memory library" }
            val result = when (action) {
                "inspect" -> buildJsonObject {
                    put("found", trace != null)
                    if (trace != null) {
                        put("trace_id", trace.id)
                        put("query", trace.query)
                        put("created_at", trace.createdAt)
                        put("conversation_id", trace.conversationId)
                        put("destination", trace.destination)
                        put("mode", trace.mode)
                        put("token_budget", trace.tokenBudget)
                        put("injected_tokens", trace.injectedTokens)
                        put("feedback", trace.feedback)
                        put("candidates", buildJsonArray {
                            repository.candidates(traceId).forEach { candidate ->
                                add(buildJsonObject {
                                    put("atom_id", candidate.atomId)
                                    put("rank", candidate.rank)
                                    put("score", candidate.totalScore)
                                    put("injected", candidate.injected)
                                    candidate.filteredReason?.let { put("filtered_reason", it) }
                                    put("token_cost", candidate.tokenCost)
                                })
                            }
                        })
                    }
                }
                "delete" -> {
                    requireNotNull(trace) { "Recall trace not found" }
                    val deleted = repository.deleteTrace(memoryId, traceId)
                    if (deleted) {
                        home.recordAudit(
                            action = "memory_recall_trace_delete",
                            capability = DaddyCapability.MEMORY_READ,
                            sourceRef = memoryId,
                            targetRef = traceId,
                            result = "SUCCEEDED",
                            executionSource = "CHAT_TOOL",
                        )
                    }
                    buildJsonObject {
                        put("trace_id", traceId)
                        put("deleted", deleted)
                    }
                }
                else -> error("Unsupported recall trace action")
            }
            listOf(UIMessagePart.Text(result.toString()))
        },
    )
)

private suspend fun searchArchive(
    conversationRepository: ConversationRepository,
    assistantId: Uuid,
    query: String?,
    exactPhrase: String?,
    person: String?,
    topic: String?,
    fromDate: LocalDate?,
    toDate: LocalDate?,
    conversationId: Uuid?,
    sourceRef: String?,
    messageId: Uuid?,
    expectedSourceVersion: String?,
    limit: Int,
): List<ArchiveHit> {
    val textQuery = exactPhrase ?: query
    val conversations = mutableMapOf<Uuid, Conversation>()
    suspend fun load(id: Uuid): Conversation? =
        conversations[id] ?: conversationRepository.getConversationById(id)
            ?.takeIf { it.assistantId == assistantId }
            ?.also { conversations[id] = it }

    if (messageId != null) {
        val conversation = conversationId?.let { load(it) } ?: return emptyList()
        val messages = conversation.recallMessages()
        val index = messages.indexOfFirst { it.id == messageId }
        if (index == -1) return emptyList()
        val message = messages[index]
        return if (message.matchesArchiveSource(sourceRef, conversation.id) &&
            message.matchesArchiveFilters(exactPhrase, person, topic, fromDate, toDate)) {
            require(expectedSourceVersion == null || expectedSourceVersion == archivePreviewVersion(message.toText())) {
                "Original changed since the previous preview; search again before assembling pages"
            }
            listOf(ArchiveHit(conversation, messages, index))
        } else emptyList()
    }

    val hits = mutableListOf<ArchiveHit>()
    if (!textQuery.isNullOrBlank()) {
        val indexed = conversationRepository.searchMessagesOfAssistants(textQuery, setOf(assistantId))
        for (result in indexed) {
            if (hits.size >= limit) break
            val id = runCatching { Uuid.parse(result.conversationId) }.getOrNull() ?: continue
            if (conversationId != null && id != conversationId) continue
            val conversation = load(id) ?: continue
            val messages = conversation.recallMessages()
            val index = messages.indexOfFirst { it.id.toString() == result.messageId }
            if (index < 0) continue
            val message = messages[index]
            if (!message.matchesArchiveSource(sourceRef, conversation.id)) continue
            if (!message.matchesArchiveFilters(exactPhrase, person, topic, fromDate, toDate)) continue
            hits += ArchiveHit(conversation, messages, index)
        }
        return hits
    }

    val summaries = conversationRepository.getConversationsOfAssistant(assistantId).first()
    for (summary in summaries) {
        if (hits.size >= limit) break
        if (conversationId != null && summary.id != conversationId) continue
        val conversation = load(summary.id) ?: continue
        val messages = conversation.recallMessages()
        for ((index, message) in messages.withIndex()) {
            if (hits.size >= limit) break
            if (message.matchesArchiveSource(sourceRef, conversation.id) && message.matchesArchiveFilters(exactPhrase, person, topic, fromDate, toDate)) {
                hits += ArchiveHit(conversation, messages, index)
            }
        }
    }
    return hits
}

private fun Conversation.recallMessages() = dialogueMessages()
    .filterNot { it.isPermanentlyDeleted || it.isHiddenFromTimeline }
    .map { it.forOrdinaryChat() }

private fun UIMessage.matchesArchiveSource(ref: String?, window: Uuid): Boolean {
    if (ref == null || ref == window.toString() || ref == "$window#$id") return true
    val origin = archiveOrigin ?: return false
    return ref in listOf(origin.source, origin.sourceConversationId, origin.sourceMessageId)
}

private fun UIMessage.matchesArchiveFilters(
    exactPhrase: String?,
    person: String?,
    topic: String?,
    fromDate: LocalDate?,
    toDate: LocalDate?,
): Boolean {
    val text = toText()
    if (!exactPhrase.isNullOrBlank() && !text.contains(exactPhrase, ignoreCase = true)) return false
    if (!person.isNullOrBlank() && !text.contains(person, ignoreCase = true)) return false
    if (!topic.isNullOrBlank() && !text.contains(topic, ignoreCase = true)) return false
    if (fromDate == null && toDate == null) return true
    val date = sourceClock().day() ?: return false
    if (fromDate != null && date.isBefore(fromDate)) return false
    if (toDate != null && date.isAfter(toDate)) return false
    return true
}

private data class ArchiveHit(
    val conversation: Conversation,
    val messages: List<UIMessage>,
    val index: Int,
) {
    fun toJson(
        radius: Int,
        budget: ArchivePreviewBudget,
        excerptQuery: String?,
        directOffset: Int?,
        directLimit: Int,
        hitIds: Set<Uuid>,
        emittedContext: MutableSet<Uuid>,
        hitLimit: Int,
        perHitLimit: Int,
    ): JsonObject {
        val message = messages[index]
        val start = (index - radius).coerceAtLeast(0)
        val endExclusive = (index + radius + 1).coerceAtMost(messages.size)
        val raw = message.toText()
        val foundAt = excerptQuery?.takeIf { it.isNotBlank() }
            ?.let { raw.indexOf(it, ignoreCase = true) }?.takeIf { it >= 0 }
        val offset = directOffset ?: (foundAt?.minus(hitLimit / 3)?.coerceAtLeast(0) ?: 0)
        val page = budget.take(raw, offset, if (directOffset != null) directLimit else hitLimit)
        var contextRemaining = (perHitLimit - page.text.length).coerceAtLeast(0)
        return buildJsonObject {
            put("source", buildJsonObject {
                put("kind", "CONVERSATION_ARCHIVE")
                put("conversation_id", conversation.id.toString())
                put("message_id", message.id.toString())
                put("message_time", message.sourceClock().evidence())
                message.sourceClock().day()?.let { put("date", it.toString()) }
            })
            put("title", conversation.title.ifBlank { "Untitled" }.take(160))
            put("role", message.role.name)
            put("text", page.text)
            put("text_offset", page.offset)
            put("text_length", raw.length)
            put("source_version", archivePreviewVersion(raw))
            put("text_truncated", page.offset > 0 || page.nextOffset != null)
            page.nextOffset?.let { put("next_text_offset", it) }
            put("context", buildJsonArray {
                messages.subList(start, endExclusive).forEach { nearby ->
                    // Never repeat the hit itself, or the same nearby message across overlapping hits.
                    if (nearby.id !in hitIds && budget.remaining > 0 && contextRemaining > 0 &&
                        emittedContext.add(nearby.id)) {
                        val nearbyRaw = nearby.toText()
                        val nearbyPage = budget.take(nearbyRaw, 0, minOf(ACTIVE_RECALL_CONTEXT_CHARS, contextRemaining))
                        contextRemaining -= nearbyPage.text.length
                        add(buildJsonObject {
                            put("message_id", nearby.id.toString())
                            put("role", nearby.role.name)
                            put("message_time", nearby.sourceClock().evidence())
                            nearby.sourceClock().day()?.let { put("date", it.toString()) }
                            put("text", nearbyPage.text)
                            put("text_length", nearbyRaw.length)
                            put("source_version", archivePreviewVersion(nearbyRaw))
                            nearbyPage.nextOffset?.let { put("next_text_offset", it) }
                        })
                    }
                }
            })
        }
    }
}

private fun stringSchema(description: String) = buildJsonObject {
    put("type", "string")
    put("description", description)
}

private fun intSchema(description: String) = buildJsonObject {
    put("type", "integer")
    put("description", description)
}

private fun JsonObject.stringOrNull(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

private fun JsonObject.dateOrNull(key: String): LocalDate? = stringOrNull(key)?.let { value ->
    runCatching { LocalDate.parse(value) }.getOrElse { error("$key must be YYYY-MM-DD") }
}
