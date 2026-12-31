package me.rerere.rikkahub.data.ai.tools

import java.io.File
import java.util.UUID
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.db.entity.TaskEntity
import me.rerere.rikkahub.data.ai.mcp.McpServerConfig
import me.rerere.rikkahub.data.ai.mcp.McpTool
import me.rerere.rikkahub.data.ai.mcp.FixedMcpReadGrant
import me.rerere.rikkahub.data.ai.mcp.MAX_FIXED_MCP_GRANT_MS
import me.rerere.rikkahub.data.ai.mcp.fixedMcpBinding
import me.rerere.rikkahub.data.ai.mcp.fixedMcpArgumentsAllowed
import me.rerere.rikkahub.data.ai.mcp.canonicalFixedJson
import me.rerere.rikkahub.data.ai.mcp.matches
import me.rerere.rikkahub.data.ai.mcp.serverUrl
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

@Serializable
internal data class TaskBatchChange(
    val actor: String,
    val action: String,
    val before: List<TaskEntity>,
    val after: List<TaskEntity>? = null,
)

/** Reuses the same owner-scoped TaskRepository/Room transitions as TaskPage. */
internal fun taskManageTool(
    actor: String,
    repository: TaskRepository,
    home: DaddyHomeRepository,
    revisionDirectory: File? = null,
    scheduler: RecoverySchedulerRepository? = null,
    notes: WakeNotes? = null,
    scheduleFixed: (suspend (TaskEntity, String) -> ScheduledLocalAction)? = null,
    cancelFixed: (suspend (String) -> Boolean)? = null,
    scheduleFixedReview: (suspend (TaskEntity, FixedReviewTarget) -> ScheduledLocalAction)? = null,
    fixedMcpCandidates: (suspend () -> List<Pair<McpServerConfig, McpTool>>)? = null,
    scheduleFixedMcp: (suspend (TaskEntity, FixedMcpReadGrant) -> ScheduledLocalAction)? = null,
) = Tool(
    name = "infoset_tasks",
    description = "待办、子任务、计划与到期时间。给醒来的我用 wake_pin / wake_unpin，传自己未完成的公开待办 taskId。只把标题带进主叙说，最多六条。wake_pin 可选 wakeUntil（带时区的 ISO 时间，或 never 表示取消便签期限）；省略则保留原期限。到期仅撤便签，不修改原待办。List, read, create, edit, complete, reopen or delete tasks using the shared task service. Bulk lifecycle actions accept up to 100 stable task ids and run in one Room transaction. Completion/reopen support conflict-safe encrypted rollback; deletion cannot be restored. Create needs only action=create and title. Omit taskId for automatic creation. To deduplicate retries supply a stable requestId or taskId, never both. A conflicting payload returns REQUEST_CONFLICT with the id to read. scheduledFor is YYYY-MM-DD, dueLocal is YYYY-MM-DDTHH:mm. For read, taskId accepts the full object_ref. Read/list return object_ref, executionState and completedSteps/totalSteps from active subtasks. Own tasks are the default. scope=user needs TASK_USER_MANAGE. createdAt preserves imported historical creation time. Delete removes a task and cancels its reminder. Deleted tasks are unavailable; only active and completed tasks are listed. For scheduled tasks use details, remindMinutes (-1 disables) and repeatDays (0 disables). " +
        (if (scheduleFixed != null) "For an existing future own task, action=schedule_fixed_message, taskId, exact message body in fixedText: a user-approved prewritten local narration message, no new model call and no external send. A changed task revokes the old action. cancel_fixed_message cancels any fixed action by taskId. Actual receipt/status belongs to that task." else "") +
        (if (scheduleFixedReview != null) " Schedule a deterministic status check of a different own public task without a model: action=schedule_fixed_task_review. First read both tasks. Supply the scheduling taskId and its scheduleStamp, dueAt, repeatDays; reviewTaskId, reviewCreatedAt and exact reviewTitle from the target read. Show the user both tasks, time and repetition before approval. Only status (active/completed/archived) will be checked, not its details. Neither task is edited or marked complete. The receipt and cancellation are on the scheduling task. No arbitrary tool replay." else "") +
        (if (scheduleFixedMcp != null) " For a fixed MCP read, list_fixed_mcp_reads lists only opted-in existing read-only HTTPS tools. describe_fixed_mcp_read supplies exact schema and binding (mcpServerId, mcpToolName). For schedule_fixed_mcp_read supply an existing future own taskId, scheduleStamp, dueAt, repeatDays, the described mcpServerId/mcpToolName/mcpBinding, immutable mcpArguments object, human-readable purpose and grantUntil (ISO instant with offset, max 30 days). Show exact tool, arguments, destination, schedule and expiry to the user; a new schedule needs explicit approval. No external write, purchase or private access; no arbitrary tool replay. Results are bounded text receipts on the existing task, never automatic prompt input. cancel_fixed_message cancels this plan too. Expiration or changed service/authorization stops it." else ""),
    needsApproval = { it.jsonObject["action"]?.jsonPrimitive?.content in setOf("delete", "bulk_delete", "schedule_fixed_message", "schedule_fixed_task_review", "schedule_fixed_mcp_read", "cancel_fixed_message") },
    parameters = { InputSchema.Obj(buildJsonObject {
        fun choices(vararg values: String) = buildJsonObject {
            put("type", "string"); put("enum", JsonArray(values.map(::JsonPrimitive)))
        }
        put("action", choices("list", "read", "wake_pin", "wake_unpin", "create", "edit", "complete", "reopen", "delete",
            "bulk_complete", "bulk_reopen", "bulk_delete", "rollback",
            *(if (scheduleFixed != null) arrayOf("schedule_fixed_message", "cancel_fixed_message") else emptyArray()),
            *(if (scheduleFixedReview != null) arrayOf("schedule_fixed_task_review") else emptyArray()),
            *(if (scheduleFixedMcp != null) arrayOf("list_fixed_mcp_reads", "describe_fixed_mcp_read", "schedule_fixed_mcp_read") else emptyArray())))
        put("scope", choices("self", "user"))
        put("list", choices("TODAY", "PLANNED", "ALL", "COMPLETED"))
        for (key in listOf("taskId", "requestId", "parentId", "title", "details", "scheduledFor", "dueLocal", "zone", "query", "after", "receipt", "fixedText", "wakeUntil", "scheduleStamp", "reviewTaskId", "reviewTitle", "mcpServerId", "mcpToolName", "mcpBinding", "purpose", "grantUntil"))
            put(key, buildJsonObject { put("type", "string") })
        put("limit", buildJsonObject { put("type", "integer") })
        put("mcpArguments", buildJsonObject { put("type", "object") })
        for (k in listOf("remindMinutes","repeatDays")) put(k,buildJsonObject {put("type","integer")})
        for (k in listOf("createdAt", "dueAt", "reviewCreatedAt")) put(k, buildJsonObject { put("type", "integer") })
        put("taskIds", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
    }, listOf("action")) },
    execute = { raw ->
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val args = raw.jsonObject
        fun arg(key: String) = args[key]?.jsonPrimitive?.contentOrNull
        val action = requireNotNull(arg("action"))
        val owner = when (arg("scope") ?: "self") {
            "self" -> actor
            "user" -> {
                home.requireCapability(DaddyCapability.TASK_USER_MANAGE)
                INFOSET_USER_ACTOR_ID
            }
            else -> error("Unknown task scope")
        }
        val pins = if (notes != null && owner == actor && action in setOf("read", "list") &&
            home.hasCapability(DaddyCapability.MEMORY_READ)) notes.selection() else null
        fun project(row: TaskEntity, progress: TaskProgress?) = buildJsonObject {
            put("taskId", row.id)
            if (pins?.rows?.any { it.id == row.id } == true) {
                put("wakePinned", true)
                pins.expiresAt[row.id]?.let { put("wakeUntil", Instant.ofEpochMilli(it).toString()) }
            }
            put("object_ref", ObjectRef(InfoSetObjectTypes.TODO_APP, InfoSetObjectTypes.TASK, row.id).stableKey)
            put("ownerId", row.ownerId)
            put("createdAt", row.createdAt)
            if (owner == actor) {
                val key = row.ownerId + "/" + row.id
                ScheduledLocalActions.statuses.value[key]?.let { put("fixedActionStatus", it) }
                ScheduledLocalActions.reviewReceipts.value[key]?.let { review ->
                    put("lastFixedReview", buildJsonObject {
                        put("receipt", review.id)
                        put("targetTaskId", review.targetTaskId)
                        put("occurrence", review.occurrence)
                        put("checkedAt", review.checkedAt)
                        put("status", review.status.name)
                    })
                }
                ScheduledLocalActions.mcpReadReceipts.value[key]?.let { view ->
                    put("lastFixedMcpRead", buildJsonObject {
                        put("tool", view.toolLabel); put("receipt", view.receipt.id)
                        put("checkedAt", view.receipt.checkedAt); put("result", view.receipt.result)
                        put("truncated", view.receipt.truncated)
                        put("notice", "实际返回的有限正文在该待办的定时回执内查看，不自动注入对话。")
                    })
                }
                if ((scheduleFixedReview != null || scheduleFixedMcp != null) && row.parentTaskId == null && row.completedAt == null &&
                    row.archivedAt == null && row.deletedAt == null && row.dueAt != null && row.dueAt > System.currentTimeMillis())
                    put("scheduleStamp", row.fixedReviewScheduleStamp())
            }
            if (row.deletedAt != null) put("status", "deleted")
            else if (row.archivedAt != null) put("status", "archived")
            else {
                put("status", if (row.completedAt != null) "completed" else "active")
                if (progress != null) {
                    put("executionState", progress.state.name)
                    put("completedSteps", progress.done)
                    put("totalSteps", progress.total)
                }
                put("title", row.title)
                put("details", row.details.orEmpty())
                put("repeatDays", row.repeatDays ?: 0)
                put("remindMinutes", row.remindMinutes ?: -1)
                put("swatch", row.swatch ?: -1)
                row.noticeAt?.let { put("noticeAt", it); put("noticeDays", row.noticeDays ?: 0); put("alarmTone", row.alarmTone == true) }
                row.parentTaskId?.let { put("parentId", it) }
                row.scheduledFor?.let { put("scheduledFor", it) }
                row.dueAt?.let { put("dueAt", it) }
                row.creationZone?.let { put("zone", it) }
                row.completedAt?.let { put("completedAt", it) }
            }
        }
        suspend fun currentMcpReads() = requireNotNull(fixedMcpCandidates)()
        fun Pair<McpServerConfig, McpTool>.readKey() = first.id.toString() + "/" + second.name
        fun Pair<McpServerConfig, McpTool>.readDescriptor(detailed: Boolean) = buildJsonObject {
            val (config, tool) = this@readDescriptor
            put("mcpServerId", config.id.toString()); put("server", config.commonOptions.name)
            put("host", java.net.URI(config.serverUrl).host.orEmpty())
            put("mcpToolName", tool.name); put("mcpBinding", fixedMcpBinding(config, tool))
            if (detailed) {
                val schema = tool.inputSchema as InputSchema.Obj
                put("properties", schema.properties)
                put("required", JsonArray(schema.required.orEmpty().map(::JsonPrimitive)))
            }
        }
        val result = if (action in setOf("list_fixed_mcp_reads", "describe_fixed_mcp_read")) {
            require(owner == actor)
            val choices = currentMcpReads()
            if (action == "describe_fixed_mcp_read") {
                val selected = requireNotNull(choices.singleOrNull { (cfg, tool) ->
                    cfg.id.toString() == arg("mcpServerId") && tool.name == arg("mcpToolName")
                }) { "该服务或工具未选择定时只读资格" }
                selected.readDescriptor(true)
            } else buildJsonObject {
                val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: 12).coerceIn(1, 20)
                val page = choices.filter { it.readKey() > arg("after").orEmpty() }
                    .sortedBy { it.readKey() }.take(limit + 1)
                put("tools", JsonArray(page.take(limit).map { it.readDescriptor(false) }))
                if (page.size > limit) put("next", page[limit - 1].readKey())
            }
        } else if (action in setOf("schedule_fixed_message", "schedule_fixed_task_review", "schedule_fixed_mcp_read", "cancel_fixed_message")) {
            require(owner == actor)
            if (kotlinx.coroutines.currentCoroutineContext()[me.rerere.ai.core.ExecutionApproval]?.approved != true)
                throw me.rerere.ai.core.ToolApprovalRequiredException()
            val id = requireNotNull(arg("taskId"))
            if (action == "schedule_fixed_message") {
                val task = requireNotNull(repository.readOwned(actor, id))
                val plan = requireNotNull(scheduleFixed)(task, requireNotNull(arg("fixedText")))
                buildJsonObject {
                    put("taskId", id); put("status", plan.status); put("nextAt", plan.nextAt)
                    put("action_type", "FIXED_LOCAL_NARRATION"); put("model_calls", 0)
                    put("notice", "已记录用户批准的指定原文；系统执行时间可能受设备调度影响。")
                }
            } else if (action == "schedule_fixed_task_review") {
                val task = requireNotNull(repository.readOwned(actor, id))
                // Include exact visible time/repetition and both identities in the approved args.
                require(task.fixedReviewScheduleStamp() == arg("scheduleStamp") &&
                    task.dueAt == args["dueAt"]?.jsonPrimitive?.longOrNull &&
                    (task.repeatDays ?: 0) == args["repeatDays"]?.jsonPrimitive?.intOrNull) {
                    "定时待办已变化，请重读并重新确认"
                }
                val targetId = requireNotNull(arg("reviewTaskId"))
                require(targetId != id)
                val target = FixedReviewTarget(targetId, requireNotNull(args["reviewCreatedAt"]?.jsonPrimitive?.longOrNull))
                val reviewed = repository.readOwned(actor, targetId)
                require(target.accepts(actor, reviewed) && reviewed?.archivedAt == null &&
                    reviewed?.title == arg("reviewTitle")) { "复查目标已变化或不在本人可用待办内" }
                val plan = requireNotNull(scheduleFixedReview)(task, target)
                buildJsonObject {
                    put("taskId", id); put("status", plan.status); put("nextAt", plan.nextAt)
                    put("targetTaskId", target.taskId); put("action_type", "FIXED_OWN_TASK_REVIEW"); put("model_calls", 0)
                    put("notice", "已记录用户确认的待办状态复查；实际核对结果将在定时待办中显示，不自动完成任何待办。")
                }
            } else if (action == "schedule_fixed_mcp_read") {
                val task = requireNotNull(repository.readOwned(actor, id))
                val now = System.currentTimeMillis()
                val due = requireNotNull(task.dueAt)
                require(task.fixedReviewScheduleStamp() == arg("scheduleStamp") &&
                    due == args["dueAt"]?.jsonPrimitive?.longOrNull && due > now &&
                    (task.repeatDays ?: 0) == args["repeatDays"]?.jsonPrimitive?.intOrNull) {
                    "定时待办已变化，请重读并重新确认"
                }
                val selected = requireNotNull(currentMcpReads().singleOrNull { (cfg, tool) ->
                    cfg.id.toString() == arg("mcpServerId") && tool.name == arg("mcpToolName") &&
                        fixedMcpBinding(cfg, tool) == arg("mcpBinding")
                }) { "服务、工具、凭据或定时资格已变化" }
                val (config, tool) = selected
                val input = canonicalFixedJson(requireNotNull(args["mcpArguments"] as? JsonObject)) as JsonObject
                require(fixedMcpArgumentsAllowed(tool, input))
                val expiry = Instant.parse(requireNotNull(arg("grantUntil"))).toEpochMilli()
                val purpose = requireNotNull(arg("purpose")).trim()
                require(purpose.isNotBlank() && purpose.length <= 240 && expiry > due && expiry - now in 1..MAX_FIXED_MCP_GRANT_MS)
                val grant = FixedMcpReadGrant(config.id.toString(), config.commonOptions.name, tool.name,
                    fixedMcpBinding(config, tool), input, purpose, expiry)
                require(grant.matches(config, tool, now))
                val plan = requireNotNull(scheduleFixedMcp)(task, grant)
                buildJsonObject {
                    put("taskId", id); put("status", plan.status); put("nextAt", plan.nextAt)
                    put("action_type", "FIXED_MCP_READ"); put("model_calls", 0); put("grantUntil", expiry)
                    put("notice", "已登记明确批准的只读操作。实际返回才形成回执；取消或到期停止，不会重试未确认的外部请求。")
                }
            } else buildJsonObject {
                put("taskId", id); put("cancelled", requireNotNull(cancelFixed)(id))
            }
        } else if (action == "wake_pin" || action == "wake_unpin") {
            require(owner == actor && notes != null)
            home.requireCapability(DaddyCapability.MEMORY_WRITE)
            val id = requireNotNull(arg("taskId"))
            val deadline = arg("wakeUntil")
            require(deadline == null || action == "wake_pin")
            val until = deadline?.takeUnless { it == "never" }?.let { Instant.parse(it).toEpochMilli() }
            notes.change(id, action == "wake_pin", editExpiry = deadline != null, until = until)
            val selected = notes.selection()
            home.recordAudit("TASK_" + action.uppercase(), DaddyCapability.MEMORY_WRITE,
                sourceRef = actor, targetRef = id, result = "SUCCEEDED", executionSource = "CHAT_TOOL")
            buildJsonObject {
                put("taskId", id)
                put("wakePinned", selected.rows.any { it.id == id })
                selected.expiresAt[id]?.let { put("wakeUntil", Instant.ofEpochMilli(it).toString()) }
            }
        } else if (action == "list") {
            val requested = TaskList.valueOf(arg("list") ?: "ALL")
            val requestedLimit = args["limit"]?.jsonPrimitive?.int ?: 12
            require(requestedLimit in 1..100)
            val limit = requestedLimit.coerceAtMost(20)
            val now = Instant.now()
            val source = repository.observeOwned(owner).first()
            val progress = taskProgressById(source)
            val rows = source.filter {
                val statusMatch = it.archivedAt == null && it.deletedAt == null && requested.includes(it, now)
                statusMatch && it.id > arg("after").orEmpty() && it.title.contains(arg("query").orEmpty(), true)
            }.sortedBy { it.id }.take(limit + 1)
            buildJsonObject {
                put("tasks", JsonArray(rows.take(limit).map { row ->
                    JsonObject(project(row, progress[row.id]).let { item ->
                        if ("details" in item) (item - "details") + ("preview" to JsonPrimitive(row.details.orEmpty().nowPreview(160))) else item
                    })
                }))
                if (rows.size > limit) put("next", rows[limit - 1].id)
            }
        } else if (action == "bulk_delete") {
            val ids = args["taskIds"]?.jsonArray?.map { it.jsonPrimitive.content }?.distinct().orEmpty()
            require(ids.isNotEmpty() && ids.size <= 100)
            val active = repository.observeOwned(owner).first().mapTo(hashSetOf()) { it.id }
            require(active.containsAll(ids)) { "仅可删除当前存在的待办" }
            repository.retireBatch(owner, ids, true)
            home.recordAudit("TASK_BULK_DELETE", DaddyCapability.TOOL_EXECUTE,
                sourceRef = actor, result = "SUCCEEDED", detail = "changed=${ids.size}", executionSource = "CHAT_TOOL")
            buildJsonObject {
                put("status", "deleted"); put("changed", ids.size)
                put("taskIds", JsonArray(ids.map(::JsonPrimitive)))
            }
        } else if (action.startsWith("bulk_")) {
            val ids = args["taskIds"]?.jsonArray?.map { it.jsonPrimitive.content }?.distinct().orEmpty()
            require(ids.isNotEmpty() && ids.size <= 100) { "taskIds must contain 1..100 unique ids" }
            val store = EncryptedSnapshotStore(
                requireNotNull(revisionDirectory) { "Task rollback storage unavailable" },
                TaskBatchChange.serializer(),
            )
            val receipt = UUID.randomUUID()
            val before = repository.snapshotAll(owner)
            store.write(receipt, TaskBatchChange(owner, action, before))
            try {
                when (action) {
                    "bulk_complete" -> repository.completeBatch(owner, ids)
                    "bulk_reopen" -> repository.reopenBatch(owner, ids)
                    else -> error("Unknown task bulk action")
                }
                val after = repository.snapshotAll(owner)
                val changed = before.zip(after).count { (a, b) -> a != b }
                store.write(receipt, TaskBatchChange(owner, action, before, after))
                home.recordAudit("TASK_" + action.uppercase(), DaddyCapability.TOOL_EXECUTE,
                    sourceRef = actor, targetRef = receipt.toString(), result = "SUCCEEDED",
                    detail = "changed=$changed", executionSource = "CHAT_TOOL")
                buildJsonObject {
                    put("status", action.removePrefix("bulk_"))
                    put("changed", changed)
                    put("receipt", receipt.toString())
                    put("taskIds", JsonArray(ids.map(::JsonPrimitive)))
                }
            } catch (failure: Throwable) {
                runCatching { store.discard(receipt) }
                throw failure
            }
        } else if (action == "rollback") {
            val store = EncryptedSnapshotStore(
                requireNotNull(revisionDirectory) { "Task rollback storage unavailable" },
                TaskBatchChange.serializer(),
            )
            val receipt = UUID.fromString(requireNotNull(arg("receipt")))
            val change = store.read(receipt)
            require(change.action in setOf("bulk_complete", "bulk_reopen")) { "删除的待办不可恢复" }
            require(change.actor == owner) { "Task receipt belongs to another owner" }
            val after = requireNotNull(change.after) { "Task batch did not complete" }
            repository.restoreSnapshot(owner, after, change.before)
            home.recordAudit("TASK_BATCH_ROLLBACK", DaddyCapability.TOOL_EXECUTE,
                sourceRef = actor, targetRef = receipt.toString(), result = "SUCCEEDED",
                detail = change.action, executionSource = "CHAT_TOOL")
            buildJsonObject {
                put("status", "restored")
                put("receipt", receipt.toString())
            }
        } else {
            val created = if (action == "create") {
                try {
                    createTaskFromTool(owner, args, repository)
                } catch (failure: TaskCreateFailure) {
                    return@Tool listOf(UIMessagePart.Text(failure.response().toString()))
                }
            } else null
            val rawId = created?.id ?: requireNotNull(arg("taskId")?.takeIf { it.isNotBlank() }) { "$action 需要 taskId" }
            val id = if (action == "read") ChatReferenceKind.TASK.id(rawId) else rawId
            if (action == "edit") {
                val old = requireNotNull(repository.readOwned(owner, id)) { "Task unavailable" }
                val zone = old.creationZone?.let(ZoneId::of) ?: arg("zone")?.let(ZoneId::of) ?: ZoneId.systemDefault()
                val scheduled = if ("scheduledFor" in args) arg("scheduledFor")?.takeIf(String::isNotBlank)?.let(LocalDate::parse)
                    else old.scheduledFor?.let(LocalDate::parse)
                val due = if ("dueLocal" in args) arg("dueLocal")?.takeIf(String::isNotBlank)?.let(LocalDateTime::parse)
                    else old.dueAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime() }
                repository.edit(owner, id, arg("title") ?: old.title, scheduled, due, zone,
                    arg("details"),arg("repeatDays")?.toInt(),arg("remindMinutes")?.toInt()?.takeUnless { it == -1 },"remindMinutes" in args)
            } else when (action) {
                "read", "create" -> Unit
                "complete" -> repository.complete(owner, id)
                "reopen" -> repository.reopen(owner, id)
                "delete" -> {
                    require(repository.readOwned(owner, id)?.let { it.archivedAt == null && it.deletedAt == null } == true)
                    repository.retire(owner, id, true)
                }
                else -> error("Unknown task action")
            }
            val snapshot = repository.snapshotAll(owner)
            val persisted = requireNotNull(snapshot.firstOrNull { it.id == id }) { "Task unavailable" }
            if (action != "read") home.recordAudit("TASK_" + action.uppercase(),
                DaddyCapability.TOOL_EXECUTE, sourceRef = actor, targetRef = id,
                result = "SUCCEEDED", executionSource = "CHAT_TOOL")
            if (action == "delete") buildJsonObject { put("taskId", id); put("status", "deleted") }
            else {
                require(persisted.archivedAt == null && persisted.deletedAt == null) { "待办不存在" }
                project(persisted, taskProgressById(snapshot)[id])
            }
        }
        if (action !in setOf("list","read","list_fixed_mcp_reads","describe_fixed_mcp_read")) {
            scheduler?.reconcile(RecoveryReconcileReason.APP_START)
            if(home.hasCapability(DaddyCapability.ACTIVITY_JOURNAL_WRITE))
                home.recordInstantActivity(ActivityCategory.WORK,"更新待办",executionSource="infoset_tasks")
        }
        listOf(UIMessagePart.Text(result.toString()))
    },
)
