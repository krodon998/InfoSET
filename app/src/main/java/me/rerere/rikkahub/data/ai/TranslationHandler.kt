package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.ai.prompts.TaskPrompt

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.CustomBody
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.registry.ModelRegistry
import me.rerere.ai.ui.StreamChunkHandler
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.datastore.ModelCandidateRef
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.runtime.RuntimeModelExecutor
import me.rerere.rikkahub.utils.applyPlaceholders
import java.util.Locale
import kotlin.uuid.Uuid

class TranslationHandler(
    private val runtimeModelExecutor: RuntimeModelExecutor,
) {
    fun translateText(
        settings: Settings,
        sourceText: String,
        targetLanguage: Locale,
        conversationId: Uuid? = null,
        messageId: Uuid? = null,
        onStreamUpdate: ((String) -> Unit)? = null,
        owner: Uuid? = null,
        commitTranslation: suspend (String) -> Unit = {},
    ): Flow<String> = flow {
        val preferredModel = settings.providers.findModelById(settings.translateModeId)
        val preferredProvider = preferredModel?.findProvider(settings.providers)
        val preferred = if (preferredModel != null && preferredProvider != null) {
            ModelCandidateRef(preferredProvider.id, preferredModel.id)
        } else {
            null
        }
        val translation = TaskPrompt.TRANSLATE.resolve(settings.assistants.singleOrNull { it.id == owner }, settings.translatePrompt)
        val sourceKey = messageId?.toString() ?: sourceText.hashCode().toString()
        val checkpoint = "translation:${owner ?: "shared"}:${conversationId ?: "global"}:$sourceKey:${targetLanguage.toLanguageTag()}:${memoryStamp(translation).take(16)}"

        runtimeModelExecutor.executeSingleStep(
            taskId = checkpoint,
            operation = ModelOperation.TRANSLATION,
            checkpointRef = checkpoint,
            usageTag = UsageTag(UsageSource.TRANSLATION, assistantId = owner, conversationId = conversationId),
            preferredCandidate = preferred,
            request = { prepared ->
                if (!ModelRegistry.QWEN_MT.match(prepared.model.modelId)) {
                    val prompt = translation.applyPlaceholders(
                        "source_text" to sourceText,
                        "target_lang" to targetLanguage.toString(),
                    )
                    var messages = listOf(UIMessage.user(prompt))
                    var translatedText = ""
                    val streamChunkHandler = StreamChunkHandler(prepared.model)
                    val params = TextGenerationParams(
                        model = prepared.model,
                        reasoningLevel = ReasoningLevel.fromBudgetTokens(settings.translateThinkingBudget),
                    )
                    runtimeModelExecutor.annotateAttempt(prepared.attempt.id, params)
                    prepared.provider.streamText(
                        providerSetting = prepared.providerSetting,
                        messages = messages,
                        params = params,
                    ).collect { chunk ->
                        messages = streamChunkHandler.handle(messages, chunk)
                        translatedText = messages.lastOrNull()?.toText().orEmpty()
                        if (translatedText.isNotBlank()) {
                            onStreamUpdate?.invoke(translatedText)
                            emit(translatedText)
                        }
                    }
                    translatedText.ifBlank { error("Translation returned empty") }
                } else {
                    val messages = listOf(UIMessage.user(sourceText))
                    val params = TextGenerationParams(
                        model = prepared.model,
                        temperature = 0.3f,
                        topP = 0.95f,
                        customBody = listOf(
                            CustomBody(
                                key = "translation_options",
                                value = buildJsonObject {
                                    put("source_lang", JsonPrimitive("auto"))
                                    put(
                                        "target_lang",
                                        JsonPrimitive(targetLanguage.getDisplayLanguage(Locale.ENGLISH)),
                                    )
                                },
                            )
                        ),
                    )
                    runtimeModelExecutor.annotateAttempt(prepared.attempt.id, params)
                    val result = prepared.provider.generateText(
                        providerSetting = prepared.providerSetting,
                        messages = messages,
                        params = params,
                    )
                    result.message.toText().ifBlank { error("Translation returned empty") }.also {
                        onStreamUpdate?.invoke(it)
                        emit(it)
                    }
                }
            },
            commit = commitTranslation,
        )
    }.flowOn(Dispatchers.IO)
}
