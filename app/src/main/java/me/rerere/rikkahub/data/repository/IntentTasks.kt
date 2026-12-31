package me.rerere.rikkahub.data.repository

import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import me.rerere.ai.core.intentPlanFields
import me.rerere.ai.core.validIntentArguments
import me.rerere.rikkahub.data.db.entity.TaskEntity
import me.rerere.rikkahub.data.vault.*

internal class IntentFailure(val code: String) : Exception() {
    fun receipt(args: JsonObject) = buildJsonObject {
        put("ref", args.getValue("ref"))
        put("code", code)
    }
}

private fun requireIntent(ok: Boolean, code: String = "CONFLICT") {
    if (!ok) throw IntentFailure(code)
}

private fun IntentRecord.revised(args: JsonObject): JsonObject {
    val values = plan.toMutableMap()
    for (key in intentPlanFields) {
        val value = args[key] ?: continue
        if (value == JsonPrimitive("") || value == JsonPrimitive(0)) values.remove(key) else values[key] = value
    }
    if ("intentState" in args) {
        // Public execution remains authoritative while bound. Only private work-in-progress is independent.
        requireIntent(target == null || args.field("intentState") in setOf("PENDING", "IN_PROGRESS"))
        values.remove("duplicateOf")
    }
    if (values["trigger"] != JsonPrimitive("AT_TIME")) {
        requireIntent("triggerAt" !in args || "triggerAt" !in values, "INVALID_PLAN")
        values.remove("triggerAt")
    }
    val dependency = when (values["trigger"]?.jsonPrimitive?.content) {
        "AT_TIME" -> "triggerAt"
        "OBJECT_CHANGED" -> "object_ref"
        "ON_DEADLINE" -> "dueAt"
        else -> null
    }
    requireIntent(dependency == null || dependency in values, "INVALID_PLAN")
    return JsonObject(values)
}

private fun IntentPromotion.expected(actor: String) = TaskEntity(
    id, actor, title, createdAt, creationZone = zone, details = "", repeatDays = 0,
)

/** References, revisions, private planning and undo live in the encrypted INT. Only an explicit
 * public title can be promoted. No reads of journal or handoff text are exposed to the caller. */
internal class IntentTasks(
    private val actor: String,
    private val journal: LocalJournal,
    private val tasks: TaskRepository,
) {
    private companion object { val lock = Mutex() }

    suspend fun execute(args: JsonObject, allowed: suspend () -> Boolean): JsonObject = lock.withLock {
        require(validIntentArguments(args))
        suspend fun verify() {
            currentCoroutineContext().ensureActive()
            check(allowed())
        }
        verify()
        val response = when (args.field("action")) {
            "handoff_list", "handoff_restore", "handoff_archive" -> {
                verify()
                journal.handoffs(actor, args)
            }
            "list" -> {
                val source = journal.intents(actor, args["duplicatesOnly"] == JsonPrimitive(true))
                verify()
                val rows = if (source.any { it.target != null }) tasks.snapshotAll(actor) else emptyList()
                IntentProjection(rows).page(source, args)
            }
            "batch" -> {
                val common = (args - setOf("operation", "items")) + ("action" to args.getValue("operation"))
                val results = args.getValue("items").jsonArray.map { item ->
                    verify()
                    val input = JsonObject(common + item.jsonObject)
                    try {
                        single(input, ::verify)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: IntentFailure) {
                        failure.receipt(input)
                    } catch (_: Exception) {
                        verify()
                        IntentFailure("VERIFY_STATUS").receipt(input)
                    }
                }
                buildJsonObject { put("items", JsonArray(results)) }
            }
            else -> single(args, ::verify)
        }
        verify()
        response
    }

    private suspend fun single(args: JsonObject, verify: suspend () -> Unit): JsonObject {
        val ref = UUID.fromString(args.field("ref"))
        val action = args.field("action")
        val before = journal.intent(actor, ref, action == "deduplicate")
        val record = if (action == "status") before else {
            val version = args.getValue("version").jsonPrimitive.long
            val operation = journalHash(JsonObject(args.toSortedMap()).toString())
            if (version != before.version) {
                // Re-read the actual state on a lost response, never replay an earlier command.
                requireIntent(before.version - 1 == version && before.operation == operation, "STALE_VERSION")
                before.copy(bodyKey = null)
            } else {
                requireIntent(before.reservation == null || action in setOf("promote", "undo", "unlink"))
                requireIntent(!before.archived || action in setOf("restore", "undo", "archive"))
                mutate(before, action, operation, args, verify)
            }
        }
        val rows = if (record.target == null) emptyList() else tasks.snapshotAll(actor)
        verify()
        requireIntent(journal.intent(actor, ref) == record, "VERIFY_STATUS")
        return IntentProjection(rows).row(record, args.field("ref"))
    }

    private suspend fun active(target: IntentTaskTarget): TaskEntity {
        val row = tasks.readOwned(actor, target.id) ?: throw IntentFailure("NOT_FOUND")
        requireIntent(row.intentTarget() == target && row.archivedAt == null && row.deletedAt == null)
        return row
    }

    private suspend fun mutate(
        before: IntentRecord, action: String, operation: String, args: JsonObject, verify: suspend () -> Unit,
    ): IntentRecord {
        suspend fun commit(
            plan: JsonObject = before.plan, target: IntentTaskTarget? = before.target,
            undo: Boolean = false, duplicate: IntentRecord? = null,
        ): IntentRecord {
            verify()
            return journal.commitIntent(actor, before, plan, target, operation, undo, duplicate)
        }
        fun openPlan() = requireIntent(before.state in setOf("PENDING", "IN_PROGRESS"))
        if (before.reservation != null && action in setOf("undo", "unlink")) {
            val pending = before.reservation.expected(actor)
            if (action == "undo" && tasks.readOwned(actor, pending.id) != null) {
                verify()
                requireIntent(journal.intent(actor, before.id) == before, "STALE_VERSION")
                requireIntent(tasks.archiveUnchangedTask(pending))
            }
            // Explicit unlink abandons the reservation and leaves any edited public work alone.
            return commit(undo = true)
        }
        return when (action) {
            "update" -> commit(before.revised(args))
            "archive", "restore" -> {
                val plan = if (action == "archive") before.plan + ("archived" to JsonPrimitive(true))
                    else before.plan - "archived"
                commit(JsonObject(plan))
            }
            "deduplicate" -> {
                requireIntent(before.target == null)
                val keep = journal.intent(actor, UUID.fromString(args.field("keepRef")), withBodyKey = true)
                requireIntent(keep.bodyKey == before.bodyKey && !keep.archived &&
                    keep.state !in setOf("DISMISSED", "SUPERSEDED"))
                val plan = JsonObject(before.plan + mapOf(
                    "intentState" to JsonPrimitive("SUPERSEDED"), "duplicateOf" to JsonPrimitive(keep.id.toString()),
                ))
                commit(plan, duplicate = keep)
            }
            "promote" -> {
                openPlan()
                promote(before, operation, args, verify)
            }
            "link" -> {
                openPlan()
                val task = tasks.readOwned(actor, args.field("taskId")) ?: throw IntentFailure("NOT_FOUND")
                requireIntent(task.archivedAt == null && task.deletedAt == null)
                requireIntent(before.target == null || before.target == task.intentTarget())
                commit(target = task.intentTarget())
            }
            "unlink" -> {
                val snapshot = IntentProjection(tasks.snapshotAll(actor)).row(before)
                val plan = if (before.target != null) JsonObject(before.plan +
                    ("intentState" to snapshot.getValue("intentState"))) else before.plan
                commit(plan, target = null)
            }
            "complete", "reopen" -> {
                val done = action == "complete"
                if (before.target == null) {
                    val state = if (done) "DONE" else "PENDING"
                    commit(JsonObject((before.plan - "duplicateOf") + ("intentState" to JsonPrimitive(state))))
                } else {
                    val task = active(before.target)
                    verify()
                    requireIntent(journal.intent(actor, before.id) == before, "STALE_VERSION")
                    tasks.setCompletedIfUnchanged(task, done)
                    before
                }
            }
            "undo" -> {
                val prior = before.prior ?: throw IntentFailure("CONFLICT")
                if (before.target != prior.target) prior.target?.let { active(it) }
                prior.promotion?.let {
                    requireIntent(before.target == it.expected(actor).intentTarget() && prior.target == null)
                    verify()
                    requireIntent(journal.intent(actor, before.id) == before, "STALE_VERSION")
                    requireIntent(tasks.archiveUnchangedTask(it.expected(actor)))
                }
                commit(prior.plan, prior.target, undo = true)
            }
            else -> error("Unknown intent action")
        }
    }

    private suspend fun promote(
        record: IntentRecord, operation: String, args: JsonObject, verify: suspend () -> Unit,
    ): IntentRecord {
        val title = args["publicTitle"]?.jsonPrimitive?.content?.trim()
        requireIntent(record.target == null)
        val reserved = record.reservation?.let {
            requireIntent(title == null || it.title == title)
            record
        } ?: run {
            val publicTitle = title ?: throw IntentFailure("INVALID_PLAN")
            val pending = IntentPromotion(
                UUID.randomUUID().toString(), publicTitle, System.currentTimeMillis(), ZoneId.systemDefault().id,
            )
            verify()
            journal.reserveIntent(actor, record, pending)
        }
        val promotion = checkNotNull(reserved.reservation)
        verify()
        if (tasks.readOwned(actor, promotion.id) == null) {
            tasks.create(actor, promotion.id, promotion.title, createdAt = promotion.createdAt, zone = ZoneId.of(promotion.zone))
        }
        val public = promotion.expected(actor)
        requireIntent(tasks.readOwned(actor, public.id) == public, "CONFLICT")
        verify()
        return journal.commitIntent(actor, reserved, reserved.plan, public.intentTarget(), operation)
    }
}
