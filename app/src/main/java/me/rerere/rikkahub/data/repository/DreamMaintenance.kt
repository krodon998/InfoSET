package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import android.content.Context
import me.rerere.rikkahub.data.ai.tools.HomeToolAccess
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState

internal class DreamUndoUnavailable(val explanation: String) : IllegalStateException(explanation)

/** All writes go through the same versioned operation store as manual maintenance. */
class DreamMaintenance internal constructor(
    private val db: AppDatabase,
    private val atoms: AtomicMemoryRepository,
    private val home: DaddyHomeRepository,
    private val archive: ConversationRepository,
    private val merge: AtomMergeService,
    private val galaxies: MemoryGalaxyService,
    private val settings: SettingsStore,
    private val context: Context? = null,
) {
    private val dao get() = db.daddyHomeDao()
    internal fun receipts(library: String) = dao.dreamReceipts(library, DADDY_ACTOR_ID)
    internal suspend fun allowed(library: String, actor: Uuid): Boolean {
        if (dao.findActiveGrant(DADDY_ACTOR_ID, DaddyCapability.MEMORY_WRITE.name, "MEMORY_DREAM",
                library, System.currentTimeMillis()) != null) return true
        val app = context ?: return false
        val current = settings.awaitLoaded()
        val assistant = current.getAssistantById(actor) ?: return false
        if (current.assistantId != actor || !assistant.enableMemory || assistant.memoryId != library ||
            !HomeToolAccess.enabled(app, actor.toString())) return false
        // A previous opt-out, including those made before the paired default, always wins.
        if (app.getSharedPreferences("memory-dream-choices", Context.MODE_PRIVATE).getBoolean(library, false)) return false
        return !dao.hasDreamChoice(DADDY_ACTOR_ID, DaddyCapability.MEMORY_WRITE.name, library)
    }

    private fun operationKey(operation: String): String = when (operation) {
        "compact", "correct", "local" -> "rewrite"
        "exact" -> "merge"
        "delete" -> "retire"
        else -> operation
    }.also { require(it in setOf("rewrite", "merge", "move", "retag", "retire", "provenance", "assign")) }

    internal fun operationEnabled(library: String, operation: String): Boolean {
        val key = operationKey(operation)
        val prefs = context?.getSharedPreferences("memory-dream-choices", Context.MODE_PRIVATE) ?: return true
        val enabled = prefs.getBoolean("op/$library/$key",
            if (key == "retire") prefs.getBoolean("delete/$library", true) else true)
        val until = prefs.getLong("until/$library/$key", Long.MAX_VALUE)
        return enabled && System.currentTimeMillis() < until
    }

    internal fun setOperation(library: String, operation: String, enabled: Boolean, untilEpochMs: Long? = null) {
        val key = operationKey(operation)
        require(untilEpochMs == null || untilEpochMs > System.currentTimeMillis())
        val edit = requireNotNull(context).getSharedPreferences("memory-dream-choices", Context.MODE_PRIVATE).edit()
            .putBoolean("op/$library/$key", enabled).putLong("until/$library/$key", untilEpochMs ?: Long.MAX_VALUE)
        if (key == "retire") edit.putBoolean("delete/$library", enabled)
        check(edit.commit())
    }

    internal fun operationExpiry(library: String, operation: String): Long? =
        context?.getSharedPreferences("memory-dream-choices", Context.MODE_PRIVATE)
            ?.getLong("until/$library/${operationKey(operation)}", Long.MAX_VALUE)
            ?.takeUnless { it == Long.MAX_VALUE }

    internal fun deleteEnabled(library: String): Boolean = operationEnabled(library, "retire")

    internal fun setDeleteEnabled(library: String, enabled: Boolean) = setOperation(library, "retire", enabled)

    internal suspend fun setEnabled(library: String, value: Boolean) {
        if (value) home.grant(DaddyCapability.MEMORY_WRITE, "MEMORY_DREAM", library)
        else home.revoke(DaddyCapability.MEMORY_WRITE, "MEMORY_DREAM", library)
        context?.getSharedPreferences("memory-dream-choices", Context.MODE_PRIVATE)?.edit()
            ?.putBoolean(library, !value)?.apply()
    }

    private suspend fun live(library: String, actor: Uuid) {
        val a = requireNotNull(settings.awaitLoaded().getAssistantById(actor))
        check(a.enableMemory && a.memoryId == library)
    }

    private suspend fun originalEvidence(library: String, ref: String): EvidenceLine? {
        val window = runCatching { Uuid.parse(ref.substringBefore('#')) }.getOrNull() ?: return null
        val chat = archive.getConversationById(window) ?: return null
        val actor = settings.awaitLoaded().getAssistantById(chat.assistantId) ?: return null
        if (!actor.enableMemory || actor.memoryId != library) return null
        return chat.currentMessages.firstOrNull { it.id.toString() == ref.substringAfter('#') }
            ?.evidenceLine(window.toString(), actor)?.takeIf { it.source == ref }
    }

    private suspend fun original(library: String, ref: String): String? = originalEvidence(library, ref)?.text

    private suspend fun claimAuthors(library: String, actor: Uuid, rows: List<MemoryAtom>): Map<String, ReviewClaimAttribution> {
        val current = settings.awaitLoaded()
        val owner = current.getAssistantById(actor)?.takeIf { it.memoryId == library } ?: return emptyMap()
        val windows = current.assistants.filter { it.memoryId == library }.flatMap { a ->
            archive.observeBranchMetadata(a.id).first().mapNotNull { it.join?.archiveId?.toString() }
        }.toSet()
        val edges = rows.associate { it.id to atoms.sourcesOf(library, it.id).toSet() }
        val verified = mutableMapOf<String, ReviewClaimAttribution>()
        liveReviewSourceFingerprints(archive, current, owner, rows, edges,
            atoms.recallScopes(library), windows, claimAuthors = verified)
        return verified
    }

    // A scoped review can judge any live temperature; only the pure rule input is normalized.
    // All actual writes and source receipts still use the original row and state.
    private fun reviewEvidenceRow(atom: MemoryAtom, fullReview: Boolean) =
        if (fullReview && atom.state != MemoryAtomState.TOMBSTONED) atom.copy(state = MemoryAtomState.ACTIVE) else atom

    private suspend fun checked(library: String, expected: MemoryAtom, movingFrom: String? = null,
        reviewLiveTemperature: Boolean = false): MemoryAtom {
        val row = requireNotNull(atoms.getAtom(library, expected.id))
        check(row == expected && row.memoryId == library && dreamEligible(reviewEvidenceRow(row, reviewLiveTemperature)))
        val revision = atoms.revision(library, row.id)
        check(revision.scope == "library" && revision.sources.isNotEmpty() &&
            revision.sources.all { it.first == AtomicMemoryRepository.CHAT_SOURCE })
        val all = db.memoryGalaxyDao().getGalaxies(library).associateBy { it.id }
        check(galaxies.memberships(library, row.id).all {
            val galaxy = all[it.galaxyId]
            // A move is allowed to preserve the old anchor in a new ACTIVE galaxy.
            // Keep the unrelated anchor as-is; do not permit silent retirement of
            // a classified atom, or moving a membership explicitly locked by the user.
            (it.galaxyId != movingFrom || it.origin != "MANUAL") &&
                galaxy != null && galaxy.status == "ACTIVE" && galaxy.lockLevel != "FIXED"
        })
        return row
    }

    private suspend fun guardRemoval(library: String, a: MemoryAtom) {
        check(!db.objectReferenceDao().referencesMemoryAtoms(listOf(a.id)))
        check(atoms.getAtoms(library).none { it.state != MemoryAtomState.TOMBSTONED && a.id in it.relations })
    }

    // Store only opaque proof fingerprints and IDs. The actual source stays in its
    // own protected store; an unchanged edge alone is not an unchanged source.
    private suspend fun dreamUndoProofs(library: String, actor: Uuid, rows: List<AtomRevision>): Map<String,String> {
        val prefs = settings.awaitLoaded()
        val owner = prefs.getAssistantById(actor)?.takeIf { it.memoryId == library && !it.isSecretary && it.enableMemory }
            ?: return emptyMap()
        val archived = prefs.assistants.filter { it.memoryId == library }.flatMap {
            archive.observeBranchMetadata(it.id).first().mapNotNull { branch -> branch.join?.archiveId?.toString() }
        }.toSet()
        val eligible = rows.filter { it.scope == "library" && it.sources.isNotEmpty() && it.atom.memoryId == library }
        // Some early records used the complete original as their statement and
        // had no excerpt; prove that remembered wording, never substitute a new source.
        return liveReviewSourceFingerprints(archive, prefs, owner, eligible.map {
            it.atom.takeUnless { a -> a.sourceExcerpt.isNullOrBlank() } ?: it.atom.copy(sourceExcerpt = it.atom.statement)
        }, eligible.associate { it.atom.id to it.sources }, atoms.recallScopes(library), archived,
            requireModelEnabled = false)
    }

    private suspend fun record(library: String, operation: String, edit: DreamEdit, target: String,
        actor: Uuid, proofs: Map<String,String>) {
        dao.upsertAuditEvent(ActorAuditEventEntity(
            id = "dream/$operation", actorId = DADDY_ACTOR_ID, action = edit.name,
            capability = DaddyCapability.MEMORY_WRITE.name, executionSource = "DREAM",
            sourceRef = library, targetRef = target, result = "SUCCEEDED", detail = operation + "\n" +
                buildJsonObject { put("owner", actor.toString())
                    put("sources", buildJsonObject { proofs.forEach { (id, proof) -> put(id, proof) } })
                }.toString(),
            occurredAt = System.currentTimeMillis(),
        ))
    }

    internal suspend fun undo(library: String, actor: Uuid, event: ActorAuditEventEntity): String = db.withTransaction {
        live(library, actor)
        check(event.sourceRef == library && event.actorId == DADDY_ACTOR_ID && event.executionSource == "DREAM")
        val saved = requireNotNull(dao.dreamReceiptById(library, DADDY_ACTOR_ID, event.id))
        check(saved == event && saved.result == "SUCCEEDED") { "整理回执已变化，请重新打开" }
        val detail = saved.detail.orEmpty()
        val reference = detail.substringBefore('\n')
        val proof = runCatching { Json.parseToJsonElement(detail.substringAfter('\n', "")).jsonObject }.getOrNull()
        if (proof == null || proof["owner"]?.jsonPrimitive?.content != actor.toString())
            throw DreamUndoUnavailable("这份回执没有可核对的原话或不属于当前 Agent，未恢复旧正文。")
        val expected = requireNotNull(proof["sources"]?.jsonObject)
        val action = if (saved.action == DreamEdit.MERGE.name) "memory_atom_merge" else "memory_atom_batch"
        val result = merge.undoDreamChange(library, reference, action) { before ->
            val atom = before.revision.atom
            check(atom.memoryId == library && before.revision.scope == "library")
            val affectedHomes = (before.memberships + db.memoryGalaxyDao().getMembershipsForAtom(atom.id))
            for (home in affectedHomes) {
                val g = db.memoryGalaxyDao().getGalaxy(home.galaxyId)
                check(!home.locked && g?.let { it.memoryId == library && it.status == "ACTIVE" && it.lockLevel != "FIXED" } == true) {
                    "归属或权限已经变化，不能恢复旧记忆"
                }
            }
            val actual = dreamUndoProofs(library, actor, listOf(before.revision))[atom.id]
            if (actual == null || expected[atom.id]?.jsonPrimitive?.content != actual)
                throw DreamUndoUnavailable("原话或读取权限已变化，未恢复旧记忆。")
        }
        dao.upsertAuditEvent(event.copy(result = "UNDONE"))
        result
    }

    internal suspend fun review(
        library: String, actor: Uuid, expected: MemoryAtom, run: String, note: ReviewNote,
    ): String? {
        require(note.id == expected.id && note.version == expected.updatedAt)
        return apply(library, actor, expected, op = if (note.retireReason != null) "retire" else "rewrite",
            requested = note.rewrite, reviewRun = run, reason = note.retireReason)
    }

    /** Read-only gate for compound edits. The caller must hold the outer Room
     * transaction and commit all validated effects through one compound receipt. */
    internal suspend fun reviewVerifiedRewrite(library: String, actor: Uuid, expected: MemoryAtom,
        run: String, requested: String): String? = attempt {
        live(library, actor)
        check(dao.findActiveGrant(DADDY_ACTOR_ID, DaddyCapability.MEMORY_WRITE.name,
            "GALAXY_REVIEW", run, System.currentTimeMillis()) != null)
        if (!operationEnabled(library, "rewrite")) return@attempt null
        val atom = checked(library, expected, reviewLiveTemperature = true)
        val judgment = reviewEvidenceRow(atom, true)
        val revision = atoms.revision(library, atom.id)
        if (atom.id !in dreamUndoProofs(library, actor, listOf(revision))) return@attempt null
        val primary = originalEvidence(library, requireNotNull(atom.sourceRef)) ?: return@attempt null
        val related = revision.sources.mapNotNull { (_, ref) ->
            if (ref == atom.sourceRef) null else originalEvidence(library, ref) ?: return@attempt null
        }
        val literal = if (related.isEmpty() && (atom.statement.length > 800 || requested.length > 800) &&
            requested == primary.text.trim()) reviewDreamEdit(judgment, primary.text, requested, retire = false)
                ?.takeIf { it.edit == DreamEdit.COMPACT } else null
        val action = literal ?: verifiedEvidenceRewrite(judgment, primary, related, requested) ?: return@attempt null
        action.text.takeIf { action.edit in setOf(DreamEdit.REWRITE, DreamEdit.COMPACT, DreamEdit.CORRECT) && it == requested }
    }

    private suspend fun apply(
        library: String, actor: Uuid, expected: MemoryAtom, peer: MemoryAtom? = null,
        requested: String? = null, op: String = "local", from: String? = null, to: String? = null,
        reviewRun: String? = null, tags: List<String>? = null, reason: String? = null,
    ): String? = db.withTransaction {
        live(library, actor)
        if (reviewRun == null) {
            check(allowed(library, actor))
        } else {
            check(op == "rewrite" || op == "retire")
            check(dao.findActiveGrant(DADDY_ACTOR_ID, DaddyCapability.MEMORY_WRITE.name,
                "GALAXY_REVIEW", reviewRun, System.currentTimeMillis()) != null)
        }
        if (!operationEnabled(library, op)) return@withTransaction null
        val a = checked(library, expected, movingFrom = from.takeIf { op == "move" }, reviewLiveTemperature = reviewRun != null)
        val judgment = reviewEvidenceRow(a, reviewRun != null)
        val proofRows = if (reviewRun == null) listOfNotNull(a, peer).distinctBy { it.id } else emptyList()
        val beforeProofs = if (proofRows.isEmpty()) emptyMap() else dreamUndoProofs(library, actor,
            proofRows.map { atoms.revision(library, it.id) })
        if (beforeProofs.size != proofRows.size) return@withTransaction null
        val primary = originalEvidence(library, requireNotNull(a.sourceRef)) ?: return@withTransaction null
        val source = primary.text
        val relatedLines = atoms.sourcesOf(library, a.id).mapNotNull { (_, ref) ->
            if (ref == a.sourceRef) null else originalEvidence(library, ref) ?: return@withTransaction null
        }
        val related = relatedLines.map { it.text }
        if (op == "local" && related.isNotEmpty()) return@withTransaction null
        val id: String
        val edit: DreamEdit
        when (op) {
            "exact", "merge" -> {
                val b = checked(library, requireNotNull(peer))
                // Both deterministic sweep and model-proposed merge are automatic
                // writes. Independently re-prove the same factual speaker/claim.
                if (!verifiedSameFact(a, b, claimAuthors(library, actor, listOf(a, b)))) return@withTransaction null
                val text = mergeText(a, b) ?: return@withTransaction null
                if (original(library, requireNotNull(b.sourceRef)) == null) return@withTransaction null
                guardRemoval(library, b)
                id = merge.merge(library, a.id, listOf(b.id), text)
                edit = DreamEdit.MERGE
            }
            "retag" -> {
                val values = requireNotNull(tags).map(String::trim).distinct()
                require(values.size <= 12 && values != a.tags && values.all { tag ->
                    tag.length in 1..24 && extractableMemory(tag) && tag.none(Char::isISOControl)
                })
                id = merge.editSelection(library, listOf(a.id)) {
                    atoms.upsert(a.copy(tags = values, updatedAt = maxOf(System.currentTimeMillis(), a.updatedAt + 1)))
                }
                edit = DreamEdit.RETAG
            }
            "move" -> {
                val rows = db.memoryGalaxyDao().getGalaxies(library).associateBy { it.id }
                val before = rows.getValue(requireNotNull(from))
                val after = rows.getValue(requireNotNull(to))
                check(before.id != after.id && listOf(before, after).all {
                    it.status == "ACTIVE" && it.lockLevel == "OPEN"
                })
                val old = galaxies.memberships(library, a.id).map { it.galaxyId }
                check(before.id in old)
                val who = UniverseActor.Aire(DADDY_ACTOR_ID)
                id = merge.editSelection(library, listOf(a.id)) {
                    galaxies.transferMemberships(library, who, listOf(a.id), before.id, after.id,
                        before.revision, after.revision, "做梦整理归属")
                }
                edit = DreamEdit.MOVE
            }
            else -> {
                val action = when {
                    op == "rewrite" || op == "retire" -> {
                        val literal = if (related.isEmpty()) reviewDreamEdit(judgment, source, requested, op == "retire") else null
                        literal ?: if (op == "retire") evidenceEdit(judgment, source, related, null, reason, primary.speaker ?: "隐")
                        else verifiedEvidenceRewrite(judgment, primary, relatedLines, requested)
                    }
                    op == "local" -> localDreamEdit(a, source)
                    op in setOf("compact", "correct") && requested != null ->
                        reviewDreamEdit(a, source, requested, false)
                    else -> decideDreamEdit(a, source, requested)
                } ?: return@withTransaction null
                if (relatedLines.isNotEmpty() && action.edit in setOf(DreamEdit.COMPACT, DreamEdit.CORRECT) &&
                    verifiedEvidenceRewrite(judgment, primary, relatedLines, action.text) == null) return@withTransaction null
                if (op == "retire" && action.edit != DreamEdit.RETIRE) return@withTransaction null
                if (op == "rewrite" && action.edit == DreamEdit.RETIRE) return@withTransaction null
                if (reviewRun == null && op !in setOf("local", "rewrite") && !action.edit.name.equals(op, true))
                    return@withTransaction null
                edit = action.edit
                if (edit == DreamEdit.RETIRE) {
                    if (!deleteEnabled(library) || galaxies.memberships(library, a.id).let { it.size > 1 || it.any { home -> home.locked } }) return@withTransaction null
                    guardRemoval(library, a)
                }
                id = merge.editSelection(library, listOf(a.id)) {
                    if (edit == DreamEdit.RETIRE) check(atoms.delete(a.id))
                    else atoms.upsert(a.copy(statement = action.text,
                        sourceExcerpt = a.sourceExcerpt?.takeIf(String::isNotBlank)
                            ?: a.statement.takeIf { it in source } ?: source.safePrefix(4800),
                        updatedAt = maxOf(System.currentTimeMillis(), a.updatedAt + 1)))
                }
            }
        }
        if (reviewRun == null) record(library, id, edit, a.id, actor, beforeProofs)
        id
    }

    private suspend fun attempt(block: suspend () -> String?): String? = try { block() }
    catch (e: CancellationException) { throw e }
    catch (_: IllegalArgumentException) { null }
    catch (_: IllegalStateException) { null }
    catch (_: NoSuchElementException) { null }

    internal suspend fun sweep(library: String, actor: Uuid, rows: List<MemoryAtom>): Set<String> {
        require(rows.size <= 16)
        if (!allowed(library, actor)) return emptySet()
        val accepted = linkedSetOf<String>()
        val editable = rows.filter(::dreamEligible)
        for (pair in exactPairs(editable, claimAuthors(library, actor, editable))) {
            val a = editable.first { it.id == pair.id }
            val b = editable.first { it.id == pair.merge }
            if (attempt { apply(library, actor, a, b, op = "exact") } != null) accepted += listOf(a.id, b.id)
        }
        run {
            val byWindow = editable.filter { it.id !in accepted && worthLocalCheck(it) }
                .groupBy { it.sourceRef.orEmpty().substringBefore('#') }
            for ((window, group) in byWindow) {
                val key = runCatching { Uuid.parse(window) }.getOrNull() ?: continue
                val chat = archive.getConversationById(key) ?: continue
                val owner = settings.awaitLoaded().getAssistantById(chat.assistantId) ?: continue
                if (!owner.enableMemory || owner.memoryId != library) continue
                for (a in group) {
                    val line = AtomQueue.sourceText(chat, a.sourceRef.orEmpty()) ?: continue
                    if (localDreamEdit(a, line) == null) continue
                    // Recheck provenance and current content inside the write transaction.
                    if (attempt { apply(library, actor, a) } != null) accepted += a.id
                }
            }
        }
        return accepted
    }

    internal fun wakeTool(library: String, actor: Uuid) = Tool(
        name = "memory_dream_sweep",
        description = "本地核对一组聊天记忆并执行可撤回整理。最多16条。只反馈检查数和涉及的记忆数。",
        parameters = { InputSchema.Obj(buildJsonObject {}, emptyList()) },
        execute = {
            home.requireCapability(DaddyCapability.TOOL_EXECUTE)
            check(allowed(library, actor)) { "本记忆库尚未开启做梦时主动整理" }
            live(library, actor)
            val scoped = atoms.recallScopes(library)
            val rows = atoms.getAtoms(library).filter { it.id !in scoped && dreamEligible(it) }
                .sortedWith(compareBy({ it.statement.trim() }, { it.id }))
            val slice = if (rows.size <= 16) rows else {
                val slot = (System.currentTimeMillis() / 900000L) % ((rows.size + 15) / 16)
                rows.drop(slot.toInt() * 16).take(16)
            }
            val changed = sweep(library, actor, slice)
            listOf(UIMessagePart.Text(buildJsonObject {
                put("checked", slice.size)
                put("affected", changed.size)
            }.toString()))
        },
    )

    /** Selection is captured by this closure. Model input cannot choose the actor or a different library. */
    internal fun tool(library: String, actor: Uuid, rows: List<MemoryAtom>, touched: MutableSet<String>,
        assignmentPage: Boolean = false): Tool {
        // Assignment may present more selected atoms, but each invocation still
        // performs at most sixteen already-authorized edits and cannot escape byId.
        require(rows.size <= if (assignmentPage) 64 else 16)
        val byId = rows.associateBy { it.id }
        return Tool(
            name = "memory_dream_tidy",
            description = "Batch up to 16 reversible changes in supplied atoms. Use quote for compact/correct or rewrite a self-contained summary grounded in all quotes. retag replaces tags. retire invalid extractions with reason. merge peer into id, move from/to open galaxies. Check receipts. Leave ambiguous cases intact.",
            parameters = { InputSchema.Obj(buildJsonObject {
                put("edits", buildJsonObject {
                    put("type", "array")
                    put("maxItems", 16)
                    put("items", buildJsonObject {
                        put("type", "object")
                        put("properties", buildJsonObject {
                            put("tags", buildJsonObject {
                                put("type", "array")
                                put("maxItems", 12)
                                put("items", buildJsonObject { put("type", "string") })
                            })
                            for (key in listOf("id", "op", "quote", "peer", "from", "to", "reason"))
                                put(key, buildJsonObject {
                                    put("type", "string")
                                    if (key == "op") put("enum", JsonArray(listOf("compact", "correct", "retire", "merge", "move", "retag", "rewrite").map(::JsonPrimitive)))
                                })
                        })
                        put("required", JsonArray(listOf(JsonPrimitive("id"), JsonPrimitive("op"))))
                    })
                })
            }, listOf("edits")) },
            execute = { args ->
                val edits = args.jsonObject.getValue("edits").jsonArray
                require(edits.size in 1..16)
                val results = mutableListOf<JsonObject>()
                for (row in edits) {
                    val obj = row as? JsonObject ?: continue
                    fun text(key: String) = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
                    val a = text("id")?.let { byId[it] }
                    val op = text("op")
                    val peer = if (op == "merge") text("peer")?.let { byId[it] } else null
                    val receipt = if (a != null && op != null && op in setOf("compact", "correct", "retire", "merge", "move", "retag", "rewrite") &&
                        a.id !in touched && (peer == null || peer.id !in touched)) attempt {
                        apply(library, actor, a, peer, text("quote"), op, text("from"), text("to"),
                            tags = (obj["tags"] as? JsonArray)?.map { value ->
                                require(value is JsonPrimitive && value.isString)
                                value.content
                            }, reason = text("reason"))
                    } else null
                    if (receipt != null && a != null) {
                        touched += a.id
                        if (peer != null) touched += peer.id
                    }
                    results += buildJsonObject {
                        put("id", a?.id)
                        if (receipt == null) put("status", "skipped") else put("receipt", receipt)
                    }
                }
                listOf(UIMessagePart.Text(JsonArray(results).toString()))
            },
        )
    }
}
