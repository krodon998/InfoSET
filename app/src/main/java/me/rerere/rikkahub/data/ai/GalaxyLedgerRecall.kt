package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.model.MemoryRecallCandidate
import me.rerere.rikkahub.data.repository.AIRE_LEDGER_LOCAL
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.MemoryGalaxy

internal data class LedgerSource(val name: String, val ref: String)

/** A ledger is a selection of local facts, never a Markdown prompt. */
internal class GalaxyLedgerRecall(
    private val library: String,
    galaxies: List<MemoryGalaxy>,
    files: List<MemoryFile>,
    private val intent: RecallIntent,
) {
    private val pages = files.associateBy { it.path }.let { byPath ->
        galaxies.asSequence()
            .filter { it.memoryId == library && it.status == "ACTIVE" && !intent.sensitive(it.name) }
            .sortedBy { it.id }
            .mapNotNull { galaxy ->
                val content = byPath[galaxyLedgerPath(galaxy.id)]?.content ?: return@mapNotNull null
                if (!content.contains("\n---\n")) return@mapNotNull null
                val page = parseLedger(content) ?: return@mapNotNull null
                if (page.refs.isEmpty()) return@mapNotNull null
                galaxy to page.refs.toHashSet()
            }.toList()
    }

    // Input already excludes archived evidence edges. A locally granted scoped atom
    // may still be recalled as an atom, but cannot masquerade as a shared ledger fact.
    fun sources(
        rows: List<MemoryAtom>, scoped: Set<String>,
        evidence: Map<String, Set<Pair<String, String>>> = emptyMap(),
        semanticIds: Set<String> = emptySet(),
    ): Map<String, LedgerSource> {
        if (pages.isEmpty() || intent.quiet) return emptyMap()
        return buildMap {
            for (atom in rows) {
                if (atom.memoryId != library || atom.id in scoped ||
                    pages.none { atom.id in it.first.atomIds }) continue
                if (atom.sourceKind == AtomicMemoryRepository.MARKDOWN_SOURCE &&
                    atom.sourceRef != AIRE_LEDGER_LOCAL) continue
                if ((intent.relevance(atom) <= 0.0 && atom.id !in semanticIds) || intent.personal(atom)) continue
                val fact = atom.ledgerFact(evidence[atom.id].orEmpty()) ?: continue
                val owner = pages.firstOrNull { (galaxy, refs) ->
                    atom.id in galaxy.atomIds && fact.ref in refs
                }?.first ?: continue
                put(atom.id, LedgerSource(owner.name.lineSequence().first().trim().take(96), fact.ref))
            }
        }
    }
}

internal fun MemoryRecallCandidate.recallSummary(): String? =
    listOfNotNull(atom.sourceSummary, galaxyLedger?.let { "星系账本 · $it" },
        semanticScore?.let { "语义向量 " + "%.3f".format(java.util.Locale.ROOT, it) })
        .joinToString(" · ").takeIf { it.isNotBlank() }

internal fun MemoryRecallCandidate.recallMessage(): String =
    if (galaxyLedger == null) "<memory_atom id=\"${atom.id}\">${atom.statement}</memory_atom>"
    else "<galaxy_ledger_entry id=\"${atom.id}\">${atom.statement}</galaxy_ledger_entry>"

internal fun MemoryAtom.repeatsDecision(decision: String?): Boolean =
    !decision.isNullOrBlank() && decision.lineSequence().any {
        sameRecallEvidence(it.removePrefix("- "), statement)
    }
