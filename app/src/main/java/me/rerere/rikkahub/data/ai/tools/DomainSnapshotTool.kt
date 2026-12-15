package me.rerere.rikkahub.data.ai.tools

import kotlin.uuid.Uuid
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.sync.DomainSnapshot
import me.rerere.rikkahub.data.sync.DomainSnapshotComparison
import me.rerere.rikkahub.data.sync.DomainSnapshots
import me.rerere.rikkahub.data.sync.InfoSetBackupApp

internal fun domainSnapshotTool(actor: Uuid, snapshots: DomainSnapshots, home: DaddyHomeRepository) = Tool(
    name = "domain_snapshot",
    description = "给聊天、信箱、此刻、记忆、工作区等单个应用创建快照、检查、比较或恢复。Use create with appId; inspect/compare/restore with snapshotId. compare creates a temporary current single-app export and returns only hashes, byte counts and changed=true/false, never business content. Restore replaces the selected app's data at next app launch and first snapshots its current state.",
    needsApproval = { it.jsonObject["action"]?.jsonPrimitive?.content in setOf("restore", "create", "archive", "unarchive") },
    parameters = { InputSchema.Obj(buildJsonObject {
        put("action", buildJsonObject {
            put("type", "string")
            put("enum", JsonArray(listOf("list", "create", "inspect", "compare", "restore", "archived", "archive", "unarchive").map(::JsonPrimitive)))
        })
        put("appId", buildJsonObject {
            put("type", "string")
            put("enum", JsonArray(InfoSetBackupApp.allIds.map(::JsonPrimitive)))
        })
        put("sha256", buildJsonObject { put("type", "string") })
        put("snapshotId", buildJsonObject { put("type", "string") })
    }, listOf("action")) },
    execute = { raw ->
        val args = raw.jsonObject
        val action = args.getValue("action").jsonPrimitive.content
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.DOMAIN_SNAPSHOT)
        val result = when (action) {
            "list" -> JsonArray(snapshots.list(actor).map { Json.encodeToJsonElement(DomainSnapshot.serializer(), it) })
            "archived" -> JsonArray(snapshots.archived(actor).map { Json.encodeToJsonElement(DomainSnapshot.serializer(), it) })
            "archive", "unarchive" -> {
                val entry = snapshots.moveToArchive(actor, args.getValue("snapshotId").jsonPrimitive.content,
                    args.getValue("sha256").jsonPrimitive.content, restore = action == "unarchive")
                home.recordAudit(action, DaddyCapability.DOMAIN_SNAPSHOT, actor.toString(), entry.id, "SUCCEEDED", executionSource = "CHAT_TOOL")
                Json.encodeToJsonElement(DomainSnapshot.serializer(), entry)
            }
            "inspect" -> Json.encodeToJsonElement(DomainSnapshot.serializer(), snapshots.inspect(actor, args.getValue("snapshotId").jsonPrimitive.content))
            "compare" -> Json.encodeToJsonElement(
                DomainSnapshotComparison.serializer(),
                snapshots.compareCurrent(actor, args.getValue("snapshotId").jsonPrimitive.content),
            )
            "create" -> {
                val snapshot = snapshots.create(actor, args.getValue("appId").jsonPrimitive.content)
                home.recordAudit("CREATE_DOMAIN_SNAPSHOT", DaddyCapability.DOMAIN_SNAPSHOT, actor.toString(), snapshot.id, "SUCCEEDED", snapshot.appId, "CHAT_TOOL")
                Json.encodeToJsonElement(DomainSnapshot.serializer(), snapshot)
            }
            "restore" -> {
                home.requireCapability(DaddyCapability.DOMAIN_RESTORE)
                val id = args.getValue("snapshotId").jsonPrimitive.content
                val previous = snapshots.stageRestore(actor, id)
                home.recordAudit("STAGE_DOMAIN_RESTORE", DaddyCapability.DOMAIN_RESTORE, actor.toString(), id, "STAGED", "previous=${previous.id}", "CHAT_TOOL")
                buildJsonObject {
                    put("status", "staged_until_next_app_start")
                    put("snapshotId", id)
                    put("rollbackSnapshotId", previous.id)
                }
            }
            else -> error("Unknown snapshot action")
        }
        listOf(UIMessagePart.Text(result.toString()))
    },
)
