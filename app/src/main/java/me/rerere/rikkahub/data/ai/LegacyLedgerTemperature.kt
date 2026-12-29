package me.rerere.rikkahub.data.ai

/** Adopt a selection only when its whole ordered old input index AND page basis verify
 * against freshly authorized facts. Read compatibility only; never a mutation grant. */
internal suspend fun migrateLedgerTemperatures(
    page: LedgerPage, current: List<LedgerFact>, oldInputKeys: List<String>,
    basisFor: (List<LedgerFact>) -> String,
    liveVariants: suspend (Set<String>) -> Map<String,Set<String>>,
): List<LedgerFact>? {
    if (page.configuration != null || current.size != oldInputKeys.size ||
        current.map { it.ref }.distinct().size != current.size) return null
    fun key(f: LedgerFact) = memoryStamp(f.ref + f.context + (f.sourceProof?.let { "\u0000$it" } ?: ""))
    val changed = current.indices.filter { key(current[it]) != oldInputKeys[it] }
    if (changed.any { current[it].sourceProof == null }) return null
    val options = if (changed.isEmpty()) emptyMap() else liveVariants(changed.mapTo(hashSetOf()) { current[it].ref })
    val old = current.mapIndexed { i,f ->
        if (key(f) == oldInputKeys[i]) f else {
            options[f.ref].orEmpty().map { f.copy(sourceProof = it) }
                .singleOrNull { key(it) == oldInputKeys[i] } ?: return null
        }
    }
    if (basisFor(old) != page.basis) return null
    return page.submitted(current,page.basis,false)
}
