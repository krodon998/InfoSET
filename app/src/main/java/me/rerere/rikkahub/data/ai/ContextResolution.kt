package me.rerere.rikkahub.data.ai

import java.security.MessageDigest
import java.text.Normalizer
import java.util.Base64
import java.util.Locale
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

enum class ContextResolutionStatus(val label: String) {
    KEPT("kept"), MERGED("merged"), DROPPED_DUPLICATE("dropped_duplicate"), DROPPED_CONFLICT("dropped_conflict"),
}

data class ContextResolution(
    val original: ContextItem,
    val retained: ContextItem,
    val status: ContextResolutionStatus,
    val reason: String,
    val savedTokens: Int,
)

internal fun contextText(messages: List<UIMessage>): String {
    val message = messages.singleOrNull() ?: return ""
    if (message.parts.any { it !is UIMessagePart.Text }) return ""
    return message.toText()
}

private val field = Regex("""^([\p{L}][\p{L}\p{N}_. /-]{0,63}?)\s*[:：=]\s*(?!//)(\S.+|\S)$""")
private val possessive = Regex("""^((?:我的|本项目的|[\p{L}\p{N}_-]{1,24}\s*的)[\p{L}\p{N}_ -]{1,24}?)\s*是\s*(\S.+|\S)$""")
private val englishPossessive = Regex("""^(my [\p{L}\p{N}_ -]{1,48}?)\s+is\s+(\S.+|\S)$""", RegexOption.IGNORE_CASE)
private val whitespace = Regex("""\s+""")

/** Infer keys only for single explicit declarations. Opaque text can still match byte for byte. */
internal fun contextSemanticKey(content: String, provenance: ContextProvenance): String {
    val text = content.trim()
    if (text.length in 3..4096 && text.none { it in "\n\r?？;；" }) {
        val match = field.matchEntire(text) ?: possessive.matchEntire(text) ?: englishPossessive.matchEntire(text)
        val label = match?.groupValues?.get(1)
        val value = match?.groupValues?.get(2)?.trimEnd('。', '.', '!', '！').orEmpty()
        if (label != null && value.isNotBlank() && value.none { it in ":：=。" } &&
            ". " !in value && !value.endsWith("吗") && !value.endsWith("呢") &&
            listOf("什么", "多少", "哪", "谁").none { value.startsWith(it) }) {
            val normalized = Normalizer.normalize(label.trim(), Normalizer.Form.NFKC)
                .lowercase(Locale.ROOT).replace(whitespace, " ")
            return "fact:$normalized"
        }
    }
    if (content.isBlank()) return "source:${provenance.sourceType}:${provenance.fileRef ?: provenance.sourceId}"
    val digest = MessageDigest.getInstance("SHA-256").digest(content.toByteArray(Charsets.UTF_8))
    return "text:" + Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
}

private fun ContextItem.isTranscript() =
    layer == ContextLayerKind.CURRENT_USER_MESSAGE || layer == ContextLayerKind.RECENT_RAW

private fun ContextItem.isStyle() = layer == ContextLayerKind.STYLE_PROFILE || sourceType == "style_profile"

private fun ContextItem.factRank(): Int = when {
    isStyle() -> 0
    layer == ContextLayerKind.TOOL_CONTRACT || layer == ContextLayerKind.RUNTIME_STATE ||
        type == ContextContentKind.TOOL || type == ContextContentKind.RUNTIME -> 0
    layer == ContextLayerKind.CURRENT_USER_MESSAGE -> 7
    layer == ContextLayerKind.RECENT_RAW && messages.any { it.role == MessageRole.USER } -> 6
    layer == ContextLayerKind.PROJECT_CONTEXT && sourceType == "conversation" -> 6
    layer == ContextLayerKind.PROJECT_CONTEXT || layer == ContextLayerKind.CORE_IDENTITY -> 5
    type == ContextContentKind.RAW -> 4
    layer == ContextLayerKind.USER_PROFILE || layer == ContextLayerKind.CORE_BOND ||
        sourceType == "memory_atom" || sourceType == "memory_file" -> 3
    else -> 2
}

/** Only InfoSET-owned candidates enter here. The Provider projection and its hidden system state are outside this pass. */
internal fun resolveContextItems(items: List<ContextItem>): List<ContextResolution> {
    val order = compareByDescending<ContextItem> { it.factRank() }
        .thenByDescending { if (it.type == ContextContentKind.RAW) it.sourceTimestamp ?: Long.MIN_VALUE else Long.MIN_VALUE }
        .thenByDescending { it.priority }
        .thenByDescending { it.sourceTimestamp ?: Long.MIN_VALUE }
        .thenByDescending { it.relevance ?: 0f }
        .thenBy { it.sourceType }.thenBy { it.sourceId }.thenBy { it.id }
    val indices = items.indices.sortedWith { a, b -> order.compare(items[a], items[b]) }
    val parent = IntArray(items.size) { it }

    fun groupBy(keyOf: (ContextItem) -> String?) {
        val best = mutableMapOf<Pair<String, String>, Int>()
        for (i in indices) {
            if (parent[i] != i) continue
            val item = items[i]
            val key = keyOf(item) ?: continue
            // A rule and an identically worded quote are not interchangeable. Keep explicit
            // rule sources separate so that neither a user fact nor a newer file can erase
            // instructions before the provider knows their role and scope.
            val domain = when {
                item.type == ContextContentKind.RULE &&
                    (item.mappedRole != null || item.sourceType == "project_instructions") ->
                    "rule:${item.id}"
                item.layer == ContextLayerKind.CORE_BOND &&
                    item.mappedRole == ContextSlotRole.DEVELOPER -> "bond:${item.id}"
                item.isStyle() -> "style"
                else -> "fact"
            }
            val domainKey = domain to key
            val winner = best.putIfAbsent(domainKey, i) ?: continue
            val retained = items[winner]
            // A real exchange may carry paired tool calls or belong to the guaranteed recent window.
            if (item.isTranscript() && item.id != retained.id &&
                (item.required || item.messages.size != 1 ||
                    (retained.isTranscript() && !item.semanticKey.startsWith("fact:")))) continue
            parent[i] = winner
        }
    }

    groupBy { it.semanticKey.takeIf(String::isNotBlank) }
    groupBy { "${it.layer}:${it.id}" }
    groupBy { it.content.takeIf(String::isNotBlank) }

    return items.mapIndexed { i, original ->
        var root = i
        while (parent[root] != root) root = parent[root]
        val retained = items[root]
        val sameContent = original.content == retained.content &&
            (original.content.isNotBlank() || original.messages == retained.messages)
        val sameSource = original.provenance == retained.provenance
        val status = when {
            root == i -> ContextResolutionStatus.KEPT
            sameContent && sameSource -> ContextResolutionStatus.DROPPED_DUPLICATE
            sameContent -> ContextResolutionStatus.MERGED
            else -> ContextResolutionStatus.DROPPED_CONFLICT
        }
        val reason = when (status) {
            ContextResolutionStatus.KEPT -> "保留到预算筛选"
            ContextResolutionStatus.MERGED -> "内容完全相同，合用保留来源"
            ContextResolutionStatus.DROPPED_DUPLICATE -> "同一来源重复提供了相同条目"
            ContextResolutionStatus.DROPPED_CONFLICT -> when {
                retained.factRank() != original.factRank() -> "同一语义发生冲突，保留更权威的来源"
                retained.type == ContextContentKind.RAW && retained.sourceTimestamp != original.sourceTimestamp -> "同一语义发生冲突，保留更新的原文"
                retained.priority != original.priority -> "同一语义发生冲突，保留更高优先级"
                else -> "同一语义发生冲突，按来源时间和稳定来源标识裁决"
            }
        }
        ContextResolution(original, retained, status, reason, if (root == i) 0 else original.tokenEstimate)
    }
}
