package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.vault.forOrdinaryChat
import kotlin.uuid.Uuid

private const val MAX_ARCHIVE_CANDIDATES = 24
private const val MAX_ARCHIVE_EXCERPT_TOKENS = 1_200

/** Mechanical archive recall. No generation or summarization occurs on this path. */
class ArchiveRawRecallEngine(
    private val conversationRepository: ConversationRepository,
) {
    suspend fun recall(
        query: String,
        assistantId: Uuid,
        currentConversationId: Uuid,
        currentProjectId: String?,
        excludedMessageIds: Set<String>,
        intent: RecallIntent = RecallIntent(query),
    ): List<ContextItem> {
        if (!intent.archiveAllowed) return emptyList()
        val searches = intent.searchTerms
        if (searches.isEmpty()) return emptyList()
        val rawResults = buildList {
            for (search in searches) {
                addAll(
                    runCatching {
                        conversationRepository.searchMessages(search, assistantId = assistantId)
                    }.getOrDefault(emptyList())
                )
                if (distinctBy { it.messageId }.size >= MAX_ARCHIVE_CANDIDATES) break
            }
        }.distinctBy { it.messageId }

        val conversations = mutableMapOf<String, Conversation?>()
        return rawResults.mapIndexedNotNull { rank, result ->
            if (!result.selectedBranch || result.conversationId in intent.excludedWindows ||
                result.messageId in excludedMessageIds) return@mapIndexedNotNull null
            val conversation = if (conversations.containsKey(result.conversationId)) {
                conversations[result.conversationId]
            } else {
                runCatching {
                    conversationRepository.getConversationById(Uuid.parse(result.conversationId))
                }.getOrNull().also { conversations[result.conversationId] = it }
            } ?: return@mapIndexedNotNull null
            if (!sameProjectScope(currentProjectId, conversation.config?.projectContext?.projectId)) {
                return@mapIndexedNotNull null
            }
            val messageId = runCatching { Uuid.parse(result.messageId) }.getOrNull()
                ?: return@mapIndexedNotNull null
            val message = conversation.getMessageNodeByMessageId(messageId)
                ?.messages
                ?.firstOrNull { it.id == messageId }
                ?.forOrdinaryChat()
                ?: return@mapIndexedNotNull null
            if (message.isContextCheckpoint || message.role !in setOf(MessageRole.USER, MessageRole.ASSISTANT)) {
                return@mapIndexedNotNull null
            }
            val rawText = message.toText().trim()
            if (rawText.isBlank() || !intent.visible(rawText, result.title) || intent.sensitive(rawText)) return@mapIndexedNotNull null
            val best = rawText.lineSequence().take(96).map { it.trim() }
                .filter { it.isNotBlank() }.map { it to intent.relevance(it) }
                .maxByOrNull { it.second } ?: return@mapIndexedNotNull null
            val excerpt = trimExcerpt(best.first, minOf(MAX_ARCHIVE_EXCERPT_TOKENS, 180))
            val match = intent.relevance(excerpt)
            if (match == 0.0) return@mapIndexedNotNull null
            val authority = if (message.role == MessageRole.USER) 1.0 else .55
            val relevance = (.67 * match + .18 * authority + .15 *
                intent.recency(message.contextTimestamp(), System.currentTimeMillis())).toFloat()
            val prompt = buildString {
                appendLine("<retrieved_archive_evidence>")
                appendLine("source_conversation=${result.conversationId}")
                appendLine("source_node=${result.nodeId}")
                appendLine("source_message=${result.messageId}")
                appendLine("source_role=${message.role.name.lowercase()}")
                appendLine("verbatim_excerpt:")
                appendLine(excerpt)
                append("</retrieved_archive_evidence>")
            }
            ContextComposer.item(
                id = "archive:${result.conversationId}:${result.messageId}",
                layer = ContextLayerKind.RETRIEVED_EVIDENCE,
                contentKind = ContextContentKind.RAW,
                source = "conversation_archive_fts",
                content = excerpt,
                sourceTimestamp = message.contextTimestamp(),
                selectionReason = "当前问题匹配 · 原话 · ${message.role.name} · 权重 $authority · 评分 $relevance",
                provenance = ContextProvenance(
                    sourceType = "conversation_archive",
                    sourceId = result.messageId,
                    conversationId = result.conversationId,
                    nodeId = result.nodeId,
                    messageId = result.messageId,
                    partId = result.partId,
                    branchIndex = result.branchIndex,
                    selectedBranch = result.selectedBranch,
                ),
                messages = listOf(UIMessage.system(prompt).copy(isSynthetic = true)),
                priority = ContextLayerKind.RETRIEVED_EVIDENCE.retentionPriority +
                    (relevance * 60).toInt() +
                    if (result.conversationId == currentConversationId.toString()) 10 else 0,
                insertionOrder = rank,
                relevance = relevance,
            )
        }
            .sortedWith(compareByDescending<ContextItem> { it.relevance ?: 0f }.thenBy(ContextItem::insertionOrder))
            .distinctBy { it.provenance.conversationId }
            .take(2)
            .mapIndexed { index, item -> item.copy(insertionOrder = index) }
    }

    companion object {
        internal fun sameProjectScope(current: String?, candidate: String?): Boolean {
            val normalizedCurrent = current?.trim().orEmpty()
            val normalizedCandidate = candidate?.trim().orEmpty()
            return normalizedCurrent == normalizedCandidate
        }

        internal fun recallQueries(query: String): List<String> {
            val normalized = query.replace(Regex("\\s+"), " ").trim()
            if (normalized.isBlank()) return emptyList()
            val clauses = normalized
                .split(Regex("[，。！？；、,.!?;:\\n\\r\\t]+"))
                .map(String::trim)
                .filter { it.length >= 2 }
                .sortedByDescending(String::length)
            val words = Regex("[\\p{L}\\p{N}_-]{2,}")
                .findAll(normalized)
                .map { it.value }
                .filterNot { it.length == 2 && it.all(Char::isDigit) }
                .sortedByDescending(String::length)
                .toList()
            return (listOf(normalized.take(120)) + clauses + words)
                .map { it.take(120).trim() }
                .filter(String::isNotBlank)
                .distinct()
                .take(3)
        }

        internal fun archiveRelevance(
            query: String,
            rawText: String,
            rank: Int,
            selectedBranch: Boolean,
        ): Float {
            val terms = recallQueries(query).flatMap { candidate ->
                Regex("[\\p{L}\\p{N}_-]{2,}").findAll(candidate).map { it.value.lowercase() }.toList()
            }.distinct()
            val matched = terms.count { it in rawText.lowercase() }
            val lexical = if (terms.isEmpty()) 0.5f else matched.toFloat() / terms.size
            val rankScore = (1f - rank.coerceAtMost(20) / 25f).coerceIn(0f, 1f)
            val branchScore = if (selectedBranch) 0.08f else 0f
            return (lexical * 0.62f + rankScore * 0.30f + branchScore).coerceIn(0f, 1f)
        }

        private fun trimExcerpt(text: String, tokenBudget: Int): String {
            if (ContextComposer.estimateTextTokens(text) <= tokenBudget) return text
            var low = 0
            var high = text.length
            while (low < high) {
                val middle = (low + high + 1) / 2
                if (ContextComposer.estimateTextTokens(text.take(middle)) <= tokenBudget) {
                    low = middle
                } else {
                    high = middle - 1
                }
            }
            return text.take(low).trimEnd() + "\n[verbatim excerpt truncated by recall budget]"
        }
    }
}

/** Messages still present after the latest checkpoint are already supplied as recent raw context. */
internal fun List<UIMessage>.hotHistoryMessageIds(): Set<String> {
    val checkpoint = indexOfLast(UIMessage::isContextCheckpoint)
    val hot = if (checkpoint >= 0) drop(checkpoint) else this
    return hot.mapTo(linkedSetOf()) { it.id.toString() }
}
