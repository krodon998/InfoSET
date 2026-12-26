package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.ai.prompts.TaskPrompt

import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.rikkahub.data.datastore.ModelCandidateRef
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.runtime.RuntimeModelExecutor
import me.rerere.rikkahub.utils.applyPlaceholders
import java.util.Locale

/** 用 Runtime 候选池生成会话标题和聊天建议；业务写回完成后再推进任务。 */
class ConversationMetaGenerator(
    private val runtimeModelExecutor: RuntimeModelExecutor,
) {
    suspend fun generateTitle(
        settings: Settings,
        conversation: Conversation,
        commit: suspend (String) -> Unit = {},
    ): String = runMeta(
        settings = settings,
        conversation = conversation,
        operation = ModelOperation.TITLE,
        source = UsageSource.TITLE,
        prompt = TaskPrompt.TITLE.resolve(settings.assistants.singleOrNull { it.id == conversation.assistantId }, settings.titlePrompt),
        recentMessages = 4,
        parse = { it.trim() },
        commit = commit,
    )

    suspend fun generateSuggestions(
        settings: Settings,
        conversation: Conversation,
        commit: suspend (List<String>) -> Unit = {},
    ): List<String> = runMeta(
        settings = settings,
        conversation = conversation,
        operation = ModelOperation.SUGGESTION,
        source = UsageSource.SUGGESTION,
        prompt = TaskPrompt.SUGGEST.resolve(settings.assistants.singleOrNull { it.id == conversation.assistantId }, settings.suggestionPrompt),
        recentMessages = 8,
        parse = { raw ->
            raw.split("\n")
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .take(10)
        },
        commit = commit,
    )

    private suspend fun <T> runMeta(
        settings: Settings,
        conversation: Conversation,
        operation: ModelOperation,
        source: UsageSource,
        prompt: String,
        recentMessages: Int,
        parse: (String) -> T,
        commit: suspend (T) -> Unit,
    ): T {
        val preferredModel = settings.findModelById(settings.fastModelId)
        val preferredProvider = preferredModel?.findProvider(settings.providers)
        val preferred = if (preferredModel != null && preferredProvider != null) {
            ModelCandidateRef(preferredProvider.id, preferredModel.id)
        } else {
            null
        }
        val tail = conversation.currentMessages.lastOrNull()?.id?.toString() ?: "empty"
        val checkpoint = "meta:${operation.name.lowercase()}:${conversation.id}:$tail"
        return runtimeModelExecutor.executeSingleStep(
            taskId = checkpoint,
            operation = operation,
            checkpointRef = checkpoint,
            usageTag = UsageTag(source, conversation.assistantId, conversation.id),
            preferredCandidate = preferred,
            request = { prepared ->
                val params = backgroundTextGenerationParams(
                    prepared.model,
                    conversation.id,
                    settings.fastModelReasoningLevel,
                )
                runtimeModelExecutor.annotateAttempt(prepared.attempt.id, params)
                val result = prepared.provider.generateText(
                    providerSetting = prepared.providerSetting,
                    messages = listOf(
                        UIMessage.user(
                            prompt.applyPlaceholders(
                                "locale" to Locale.getDefault().displayName,
                                "content" to conversation.currentMessages.filterNot {
                                    it.isSynthetic || it.developerInstruction || it.isPermanentlyDeleted ||
                                        it.isHiddenFromTimeline || it.role == me.rerere.ai.core.MessageRole.SYSTEM
                                }.takeLast(recentMessages)
                                    .joinToString("\n\n") { it.summaryAsText(maxLength = 500) },
                            )
                        ),
                    ),
                    params = params,
                )
                parse(result.message.toText())
            },
            commit = commit,
        )
    }
}
