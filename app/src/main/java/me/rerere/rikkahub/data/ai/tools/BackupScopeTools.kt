package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.sync.BackupCategory
import me.rerere.rikkahub.data.sync.BackupSelection
import me.rerere.rikkahub.data.sync.InfoSetBackupApp

object BackupScopeToolNames {
    const val INSPECT = "infoset_backup_scope"
}

/**
 * Runtime-visible planning surface. Archive creation and restore stay human-owned in the backup UI;
 * the assistant can inspect and validate a scope without reading or exporting any business content.
 */
fun buildBackupScopeTools(assistant: Assistant): List<Tool> = listOf(
    Tool(
        name = BackupScopeToolNames.INSPECT,
        description = """
            List or validate InfoSET backup scopes. Single-app exports contain only that app's canonical
            tables and owner-scoped stable object references. This tool never creates, reads or restores
            an archive. Use domain_snapshot to create, inspect or stage a single-app data restore.
        """.trimIndent().replace("\n", " "),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("action", backupEnumSchema("list", "validate"))
                    put("categories", backupStringSchema("Comma-separated SETTINGS, APP_DATA, FILES."))
                    put("app_ids", backupStringSchema("Comma-separated stable InfoSET app ids."))
                },
                required = listOf("action"),
            )
        },
        execute = { args ->
            val obj = args.jsonObject
            val result = when (obj.backupString("action")) {
                "list" -> buildJsonObject {
                    put("status", "listed")
                    put("requesting_actor_id", assistant.id.toString())
                    put("human_execution_required", true)
                    put("categories", JsonArray(BackupCategory.entries.map { JsonPrimitive(it.name) }))
                    put("apps", buildJsonArray {
                        InfoSetBackupApp.entries.forEach { app ->
                            add(buildJsonObject {
                                put("app_id", app.appId)
                                put("label", app.displayName)
                            })
                        }
                    })
                }
                "validate" -> {
                    val selection = BackupSelection(
                        categories = obj.backupCsv("categories").map { BackupCategory.valueOf(it) },
                        appIds = obj.backupCsv("app_ids"),
                    ).validated()
                    buildJsonObject {
                        put("status", "valid")
                        put("human_execution_required", true)
                        put("single_app", selection.isSingleAppExport)
                        put("categories", JsonArray(selection.categories.map { JsonPrimitive(it.name) }))
                        put("app_ids", JsonArray(selection.appIds.map(::JsonPrimitive)))
                    }
                }
                else -> error("Unsupported backup scope action")
            }
            listOf(UIMessagePart.Text(result.toString()))
        },
    )
)

private fun JsonObject.backupString(key: String): String =
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
        ?: error("$key is required")

private fun JsonObject.backupCsv(key: String): List<String> =
    backupString(key).split(',').map(String::trim).filter(String::isNotEmpty)

private fun backupStringSchema(description: String) = buildJsonObject {
    put("type", "string")
    put("description", description)
}

private fun backupEnumSchema(vararg values: String) = buildJsonObject {
    put("type", "string")
    put("enum", JsonArray(values.map(::JsonPrimitive)))
}
