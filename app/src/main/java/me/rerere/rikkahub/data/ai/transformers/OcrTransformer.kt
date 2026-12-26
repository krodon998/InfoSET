package me.rerere.rikkahub.data.ai.transformers

import me.rerere.rikkahub.data.ai.prompts.TaskPrompt

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.common.cache.LruCache
import me.rerere.common.cache.SingleFileCacheStore
import me.rerere.rikkahub.data.ai.UsageSource
import me.rerere.rikkahub.data.ai.UsageTag
import me.rerere.rikkahub.data.datastore.ModelCandidateRef
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.datastore.resolveModelCandidates
import me.rerere.rikkahub.data.datastore.routingForAssistant
import me.rerere.rikkahub.data.runtime.RuntimeExecutionWaitingException
import me.rerere.rikkahub.data.runtime.RuntimeModelExecutor
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import java.io.File
import kotlin.time.Duration.Companion.days

private const val TAG = "OcrTransformer"

object OcrTransformer : InputMessageTransformer, KoinComponent {
    private val cache by lazy {
        val context = get<Context>()
        val json = Json { allowStructuredMapKeys = true }
        val store = SingleFileCacheStore(
            file = File(context.cacheDir, "ocr_cache.json"),
            keySerializer = String.serializer(),
            valueSerializer = String.serializer(),
            json = json
        )
        LruCache(
            capacity = 64,
            store = store,
            deleteOnEvict = true,
            preloadFromStore = true,
            expireAfterWriteMillis = 3.days.inWholeMilliseconds,
        )
    }

    override suspend fun transform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> {
        if (ctx.model.inputModalities.contains(Modality.IMAGE)) {
            return messages
        }

        val hasImages = messages.any { message ->
            message.parts.any { it is UIMessagePart.Image && it.url.startsWith("file:") }
        }
        if (!hasImages) return messages

        return withContext(Dispatchers.IO) {
            try {
                ctx.processingStatus.value = "正在识别图片..."
                messages.map { message ->
                    message.copy(
                        parts = message.parts.map { part ->
                            when {
                                part is UIMessagePart.Image && part.url.startsWith("file:") ->
                                    UIMessagePart.Text(performOcr(part, ctx.assistant))
                                else -> part
                            }
                        }
                    )
                }
            } finally {
                ctx.processingStatus.value = null
            }
        }
    }

    suspend fun performOcr(part: UIMessagePart.Image, actor: me.rerere.rikkahub.data.model.Assistant? = null): String {
        try {
            val settings = get<SettingsStore>().awaitLoaded()
            val currentActor = actor?.id?.let { id -> settings.assistants.singleOrNull { it.id == id } }
            check(actor == null || currentActor != null) { "OCR assistant no longer exists" }
            val prompt = TaskPrompt.OCR.resolve(currentActor, settings.ocrPrompt)
            val routes = settings.routingForAssistant(currentActor?.id, ModelOperation.OCR)
            val routeIdentity = routes.resolveModelCandidates(ModelOperation.OCR).joinToString { it.ref.toString() } +
                "/" + routes.modelRoutingPolicy.version + "/" + routes.modelRoutingPolicy.effort[ModelOperation.OCR]
            val key = me.rerere.rikkahub.data.ai.memoryStamp("${currentActor?.id}/$routeIdentity/$prompt/${part.url}")
            cache.get(key)?.let { cachedResult ->
                Log.i(TAG, "performOcr: reused scoped result")
                return cachedResult
            }

            val preferredModel = settings.findModelById(settings.ocrModelId)
            val preferredProvider = preferredModel?.findProvider(settings.providers)
            val preferred = if (preferredModel != null && preferredProvider != null) {
                ModelCandidateRef(preferredProvider.id, preferredModel.id)
            } else {
                null
            }
            val runtime = get<RuntimeModelExecutor>()
            val checkpoint = "ocr:$key"
            return runtime.executeSingleStep(
                taskId = checkpoint,
                operation = ModelOperation.OCR,
                checkpointRef = checkpoint,
                usageTag = UsageTag(UsageSource.OCR, assistantId = currentActor?.id),
                preferredCandidate = preferred,
                requiredInputModalities = setOf(Modality.IMAGE),
                request = { prepared ->
                    val params = TextGenerationParams(
                        model = prepared.model,
                        customHeaders = prepared.model.customHeaders,
                        customBody = prepared.model.customBodies,
                    )
                    runtime.annotateAttempt(prepared.attempt.id, params)
                    val result = prepared.provider.generateText(
                        providerSetting = prepared.providerSetting,
                        messages = listOf(
                            UIMessage.system(prompt),
                            UIMessage(
                                role = MessageRole.USER,
                                parts = listOf(UIMessagePart.Image(part.url))
                            )
                        ),
                        params = params,
                    )
                    val content = result.message.toText().ifBlank { "[ERROR, OCR failed]" }
                    Log.i(TAG, "performOcr: completed")
                    """
                        <image_file_ocr>
                           $content
                        </image_file_ocr>
                        * The image_file_ocr tag contains a description of an image that the user uploaded to you, not the user's prompt.
                    """.trimIndent()
                },
                commit = { cache.put(key, it) },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: RuntimeExecutionWaitingException) {
            throw e
        } catch (e: Exception) {
            return "[ERROR, OCR failed: ${e::class.simpleName ?: "request_error"}]"
        }
    }
}
