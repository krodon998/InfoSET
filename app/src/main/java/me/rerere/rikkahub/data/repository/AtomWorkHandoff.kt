package me.rerere.rikkahub.data.repository

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.ai.RecallIntent
import me.rerere.rikkahub.data.datastore.Settings
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.model.Assistant
import kotlin.uuid.Uuid

/** These are locators, not copies of source text. The only durable state is the existing
 * encrypted queue cursor. The full rolling digest and underlying archive are not edited. */
@Serializable
internal data class AtomWorkSource(val index: Int, val ref: String, val stamp: String)

@Serializable
internal data class AtomWorkHandoff(
    val lease: String, val refs: List<AtomWorkSource>, val chars: Int, val selected: Boolean = false,
)

internal class AtomHandoffExpired : CancellationException("工作交接已失效")

private fun handoffLease(actor: Assistant, window: String, c: AtomCursor) = atomDigest(
    listOf(actor.id, actor.memoryId, actor.name, actor.enableMemory, actor.atomizationEnabled,
        actor.atomizationModelEnabled, actor.useGlobalMemory, actor.recallPolicy.revision, actor.isSecretary,
        window, c.inputEpoch, c.anchor, c.position, c.offset, c.batchNumber, c.partialStamp, c.lastExtractionTrigger, c.digest)
        .joinToString("") { val s = it.toString(); "${s.length}:$s" },
)

private val workGuard = RecallIntent("")
private const val LIMIT = 224
private const val HEADER = "上批重点（原话）：\n"

private fun rendered(l: EvidenceLine): String? {
    // Only whole independent turns, never an isolated clause of a negation,
    // fictional premise, or a quote cut across an oversized turn.
    if (l.text.length !in 4..160 || !extractableMemory(l.text) || workGuard.sensitive(l.text) ||
        storyMaterial.containsMatchIn(l.text) || needsAntecedent(l.text) || shortPreference(l.text) ||
        l.stamp != atomDigest("${l.source}/${if (l.speaker == null) "USER" else "ASSISTANT"}/${l.text}"))
        return null
    return (if (l.speaker == null) "用户" else "Agent") + "：「" + l.text + "」"
}

/** Materialize at most four complete turns selected by the *actual* completed model step.
 * Keep the newer excerpts, in chronological order. This is an extractive short handoff,
 * not a competing model or a second billable 'summary job'. */
internal fun buildAtomHandoff(actor: Assistant, window: String, state: AtomCursor, from: Int,
    lines: Map<Int, EvidenceLine>, result: WindowDigest): AtomWorkHandoff? {
    if (state.digest.isBlank() || result.localOnly || !actor.enableMemory ||
        !actor.atomizationEnabled || !actor.atomizationModelEnabled || actor.isSecretary) return null
    val refs = mutableListOf<AtomWorkSource>()
    var size = HEADER.length
    for (i in result.quotes.keys.sortedDescending()) {
        val line = lines[i] ?: continue
        if (i < 0 || line.source.substringBefore('#') != window ||
            result.evidenceEntries(i).none { e -> e.quote.isNotBlank() && e.quote in line.text &&
                buildEvidence(i, e.quote, lines, e.bundle) != null }) continue
        val text = rendered(line) ?: continue
        val next = size + text.length + if (refs.isEmpty()) 0 else 1
        if (next > LIMIT || next >= state.digest.length) continue
        refs += AtomWorkSource(from + i, line.source, line.stamp)
        size = next
        if (refs.size == 4) break
    }
    return if (refs.isEmpty()) null else AtomWorkHandoff(handoffLease(actor, window, state),
        refs.asReversed().toList(), size)
}

internal fun resolveAtomHandoff(actor: Assistant, window: String, state: AtomCursor, short: AtomWorkHandoff,
    keys: List<String>, lineAt: (Int) -> EvidenceLine?): String? {
    if (!actor.enableMemory || !actor.atomizationEnabled || !actor.atomizationModelEnabled ||
        actor.isSecretary || short.lease != handoffLease(actor, window, state) || short.refs.size !in 1..4 ||
        short.refs.zipWithNext().any { (a,b) -> a.index >= b.index } ||
        short.chars !in 1..LIMIT || short.chars >= state.digest.length ||
        resumePosition(keys, state.position, state.anchor) != state.position) return null
    val text = short.refs.map { ref ->
        if (ref.index !in keys.indices || ref.ref != "$window#${keys[ref.index]}") return null
        val actual = lineAt(ref.index) ?: return null
        if (actual.stamp != ref.stamp || actual.source != ref.ref) return null
        rendered(actual) ?: return null
    }.joinToString("\n", prefix = HEADER)
    return text.takeIf { it.length == short.chars }
}

internal suspend fun ConversationRepository.resolveAtomHandoff(actor: Assistant, window: String,
    state: AtomCursor, short: AtomWorkHandoff): String? {
    if (observeBranchMetadata(actor.id).first().any { it.join?.archiveId?.toString() == window }) return null
    return withAtomMessages(Uuid.parse(window)) { chat, keys, read ->
        if (chat.assistantId != actor.id) null else resolveAtomHandoff(actor, window, state, short, keys) {
            read(it).evidenceLine(window, actor)
        }
    }
}

/** The old free-form digest can contain any previous page, profile or reference.
 * No per-sentence source dependency exists; never put that opaque prose on the wire.
 * Only explicitly chosen, freshly resolved exact source excerpts may be sent. */
internal fun atomHandoffPrior(short: AtomWorkHandoff?, validated: String?): String =
    if (short?.selected == true) validated.orEmpty() else ""

internal fun atomExtractionInput(reference: String, previous: String, data: JsonArray) =
    buildJsonObject { put("reference", reference); put("previous", previous); put("messages", data) }

internal enum class AtomHandoffAction { PAUSE_AFTER, CANCEL_PAUSE, APPLY, UNDO, CONTINUE }

/** The same pause/checkpoint/continue path as the source-window workbench. Observe-only work
 * has no send box. Never accept a stale screen's approval for a different completed batch. */
internal suspend fun changeAtomHandoff(context: Context, currentSettings: () -> Settings,
    archive: ConversationRepository, owner: String, library: String, window: String, expected: AtomCursor,
    action: AtomHandoffAction): Unit = withContext(Dispatchers.IO) {
    val ownerId = Uuid.parse(owner)
    fun currentOwner(): Assistant {
        val live = currentSettings()
        return requireNotNull(live.getAssistantById(ownerId)).also {
            check(live.assistantId == ownerId && it.memoryId == library && !it.isSecretary &&
                it.enableMemory && it.atomizationEnabled && it.atomizationModelEnabled)
        }
    }
    AtomQueue.lock.withLock {
        val actor = currentOwner()
        val c = AtomQueue.read(context, actor, window)
        check(c == expected)
        val id = Uuid.parse(window)
        check(archive.atomHeader(id)?.assistantId == ownerId)
        when (action) {
            AtomHandoffAction.PAUSE_AFTER, AtomHandoffAction.CANCEL_PAUSE -> {
                check(!c.paused && c.idleBatch == null)
                val stop = action == AtomHandoffAction.PAUSE_AFTER
                check(c.pauseRequested != stop)
                currentOwner()
                AtomQueue.save(context, actor, window, c.copy(pauseRequested = stop))
            }
            AtomHandoffAction.APPLY, AtomHandoffAction.UNDO -> {
                check(c.paused && !c.pauseRequested && c.extractionDispatch == null &&
                    c.writing.isEmpty() && c.batchKey == null && c.idleBatch == null)
                val short = requireNotNull(c.workHandoff)
                val use = action == AtomHandoffAction.APPLY
                check(use != short.selected)
                // Undo is always allowed. Keep original raw digest in the cursor; if its source
                // changed, suppress it for this continuation instead of resurrecting stale prose.
                val valid = archive.resolveAtomHandoff(actor, window, c, short) != null
                check(!use || valid)
                check(currentOwner() == actor)
                AtomQueue.save(context, actor, window, c.copy(workHandoff = short.copy(selected = use),
                    suppressPrior = !valid, status = if (use) "已暂停 · 已选择短交接" else "已暂停 · 短交接已撤回"))
            }
            AtomHandoffAction.CONTINUE -> {
                check(c.paused && !c.pauseRequested && c.extractionDispatch == null &&
                    c.writing.isEmpty() && c.batchKey == null && c.idleBatch == null)
                check(archive.withAtomMessages(id) { chat, keys, _ ->
                    chat.assistantId == ownerId && resumePosition(keys, c.position, c.anchor) < keys.size
                } == true)
                val short = requireNotNull(c.workHandoff).also { check(it.selected) }
                check(archive.resolveAtomHandoff(actor, window, c, short) != null)
                val trigger = c.lastExtractionTrigger
                check(trigger == "" || trigger == "idle_main" && actor.autoConsolidateMemory &&
                    actor.atomizationTrigger == trigger && actor.atomizationWindow == window)
                check(currentOwner() == actor)
                // Enqueue while holding the same cursor lock the worker must acquire to start.
                // A failed or interrupted enqueue leaves the original checkpoint paused.
                AtomQueue.enqueueTracked(context, id, true, trigger, follow = true).result.get()
                check(currentOwner() == actor)
                AtomQueue.save(context, actor, window, c.copy(paused = false, status = "等待开始"))
            }
        }
    }
    Unit
}


// Source-bound semantic working context: keep the current few hundred
// characters of useful propositions, backed by the actual current window
// source versions. It is background only; mutation proposals still need
// newly selected exact quotes and the native writer's evidence checks.
internal fun rollingFactEligible(row: AtomCandidate): Boolean =
    !row.needsInterpretation && !row.conflict && row.suggestedInterpretation == null &&
        row.stamp != null && row.evidence.all { it.stamp != null } &&
        row.fact.isNotBlank() && extractableMemory(row.fact) &&
        !workGuard.maintenanceRestricted(row.fact) && !workGuard.sensitive(row.fact) &&
        (row.interpretation == null ||
            row.interpretation == supportedInterpretation(row.interpretation, row.statement,
                row.context.map { it.quote }, row.speaker ?: "隐") || row.validLocalInterpretation())

internal fun compactRollingFacts(prior: List<AtomCandidate>, next: List<AtomCandidate>): List<AtomCandidate> {
    // Keep whole propositions, newest distinct formulation preferred. No
    // character slicing of negations or individual evidence; old facts retain
    // their original references. The normal extraction planner still applies
    // the real provider window budget.
    var remaining = 600
    val result = mutableListOf<AtomCandidate>()
    val seen = mutableSetOf<String>()
    for (row in (prior + next).asReversed().filter(::rollingFactEligible)) {
        val cost = row.fact.length + 1
        if (cost > remaining || !seen.add(row.fact)) continue
        result += row
        remaining -= cost
    }
    return result.asReversed()
}

internal fun renderRollingFacts(rows: List<AtomCandidate>): String =
    if (rows.isEmpty()) "" else rows.joinToString("\n", prefix = "本窗口已核验的工作摘要（只供理解，不是新证据）：\n") { it.fact }
