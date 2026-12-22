package me.rerere.rikkahub.data.ai.tools

import android.content.Context
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.core.VAULT_INTENT
import me.rerere.ai.core.validIntentArguments
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.data.vault.*

internal fun vaultIntentTool(
    context: Context,
    actor: Uuid,
    conversation: Uuid,
    tasks: TaskRepository,
    home: DaddyHomeRepository,
    scheduler: RecoverySchedulerRepository? = null,
) = Tool(
    name = VAULT_INTENT,
    description = """
        关联 Aire 私密意图和自己的正式待办。仅使用 infoset_vault_search 或写入回执返回的 intent ref，日记与交接不可用。
        先用 status 取 version 和执行进度。link 另带现有公开待办的 taskId。无合适待办时用 infoset_tasks 单独创建可公开事项，勿转抄私密信息。
        complete、reopen 按正式待办原规则更新完成状态。unlink 仅解除关联。变更须带 version，失败先复查 status。
        OCCURRENCE_CHANGED 表示重复任务已进入其他日期，重新核对后才能解除并另行关联。禁止传正文、标题或其他作者。
    """.trimIndent().replace("\n", " "),
    parameters = {
        InputSchema.Obj(buildJsonObject {
            putJsonObject("action") {
                put("type", "string")
                put("enum", JsonArray(listOf("status", "link", "complete", "reopen", "unlink").map(::JsonPrimitive)))
            }
            putJsonObject("ref") { put("type", "string") }
            putJsonObject("taskId") {
                put("type", "string")
                put("pattern", "^[A-Za-z0-9._:-]{1,128}$")
            }
            putJsonObject("version") { put("type", "integer"); put("minimum", 1) }
        }, listOf("action", "ref"))
    },
    execute = { raw ->
        val args = raw as? JsonObject
        if (args == null || !validIntentArguments(args)) return@Tool listOf(UIMessagePart.Text("私密操作暂不可用"))
        val action = args.getValue("action").jsonPrimitive.content
        val linking = action == "link" || action == "unlink"
        val capability = if (linking) DaddyCapability.PRIVATE_VAULT_ORGANIZE else DaddyCapability.PRIVATE_VAULT_READ
        val binding = VaultBrainBinding(actor, conversation, "local", "device")
        var success = false
        val result = try {
            suspend fun grants(): Set<String> {
                home.requireCapability(DaddyCapability.TOOL_EXECUTE)
                val read = checkNotNull(activeVaultGrants(home, DaddyCapability.PRIVATE_VAULT_READ))
                return if (linking) read + checkNotNull(activeVaultGrants(home, capability)) else read
            }
            val initial = grants()
            val receipt = withContext(Dispatchers.IO) {
                val local = DeviceJournal.open(context.applicationContext, binding)
                IntentTasks(actor.toString(), local, tasks).execute(args) { grants() == initial }
            }
            if (linking) DeviceJournal.changed()
            if (action == "complete" || action == "reopen") scheduler?.reconcile(RecoveryReconcileReason.APP_START)
            check(grants() == initial)
            success = true
            receipt.toString()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            "私密操作暂不可用"
        } finally {
            home.recordAudit(
                action = "PRIVATE_VAULT_INTENT", capability = capability,
                result = if (success) "SUCCEEDED" else "FAILED", executionSource = "VAULT_ACTOR",
            )
        }
        listOf(UIMessagePart.Text(result))
    },
)
