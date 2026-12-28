package me.rerere.rikkahub.data.repository

import java.io.File
import java.util.UUID
import java.net.URI
import kotlin.uuid.Uuid
import kotlinx.serialization.Serializable
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.BuildConfig
import me.rerere.rikkahub.data.ai.MEMORY_PERMISSION_TEXT
import me.rerere.rikkahub.data.ai.adultPermissionEnabled
import me.rerere.rikkahub.data.ai.memoryStamp
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.TaskModelKey
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.datastore.taskModelProfile
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

/** Only complete, accepted *no-change* page dispositions can be reused. No raw
 * source text, output suggestions, ledger selection, or authorization is stored. */
@Serializable
internal data class ReviewNoChangeDisposition(val basis: String, val retained: Map<String, String>,
    // Only explicit user retention can replay ledger nominations recorded by that very same page.
    val ledger: Set<String> = emptySet())

@Serializable
internal data class ReviewHumanPage(val basis: String, val ids: List<String>, val candidates: Map<String, Set<String>>,
    val otherReasons: Map<String, String>, val ledger: Set<String>) {
    fun retainedBy(dismissed: Set<String>): ReviewNoChangeDisposition? {
        if (candidates.isEmpty() || !dismissed.containsAll(candidates.keys)) return null
        val reasons = otherReasons + candidates.values.flatten().associateWith { "user_kept" }
        return ReviewNoChangeDisposition(basis, reasons, ledger).takeIf { it.matches(basis, ids) }
    }
}

private val reusableReasons = setOf("independent", "different_subject", "no_change")

/** Length-prefix components prevent ambiguous separator concatenations. */
internal fun dispositionStamp(vararg fields: String): String = memoryStamp(buildString {
    for (field in fields) append(field.length).append(':').append(field)
})

internal data class ReviewDispositionMember(val id: String, val version: Long, val rowStamp: String,
    val originalStamp: String, val memberships: Set<String>) {
    fun fields(): List<String> = listOf(id, version.toString(), rowStamp, originalStamp,
        memberships.size.toString()) + memberships.sorted()
}

/** Basis is sensitive to actor/store, original/source identity, order, candidate range,
 * catalog, permission policy, model route and exact projected request references. */
internal fun reviewDispositionBasis(actor: String, library: String, source: String, scope: String,
    route: String, policy: String, range: List<ReviewDispositionMember>, pageIds: List<String>,
    catalogue: String, permission: String, reference: String): String? {
    if (listOf(actor, library, source, scope, route, policy, catalogue, permission).any(String::isBlank) ||
        range.isEmpty() || pageIds.isEmpty() || range.map { it.id }.distinct().size != range.size ||
        pageIds.distinct().size != pageIds.size || !range.mapTo(hashSetOf()) { it.id }.containsAll(pageIds) ||
        range.any { it.rowStamp.isBlank() || it.originalStamp.isBlank() }) return null
    return dispositionStamp("review-no-change-v2-page", actor, library, source, scope, route, policy,
        dispositionStamp(*range.flatMap { it.fields() }.toTypedArray()),
        dispositionStamp(*pageIds.toTypedArray()), catalogue, permission, dispositionStamp(reference))
}

internal fun reusableReviewDisposition(basis: String?, pageIds: List<String>, retained: Map<String, String>,
    hasProposal: Boolean, hasLedgerCandidates: Boolean, expectedModel: String,
    modelEvidence: List<Pair<String, String?>>, expectedCalls: Int): ReviewNoChangeDisposition? {
    if (basis == null || hasProposal || hasLedgerCandidates || expectedModel.isBlank() || expectedCalls <= 0 ||
        retained.values.any { it !in reusableReasons } || modelEvidence.size != expectedCalls || modelEvidence.any { (model, source) ->
            model != expectedModel || source != "response.model" }) return null
    return ReviewNoChangeDisposition(basis, retained.toMap()).takeIf { it.matches(basis, pageIds) }
}

internal fun ReviewNoChangeDisposition.matches(basis: String, pageIds: List<String>): Boolean =
    this.basis == basis && pageIds.isNotEmpty() && pageIds.distinct().size == pageIds.size &&
        retained.keys == pageIds.toSet() && ledger.all { it in retained } && retained.values.all { it in reusableReasons || it == "user_kept" }

internal data class ReviewDispositionLookup(val proof: ReviewNoChangeDisposition?, val reason: String?)

/** Content-addressed page member sets, bounded independently per authorized
 * actor/store/source. Reordering other pages does not lose this receipt. Old
 * ordinal-only receipts remain untouched and are deliberately not promoted. */
internal class ReviewDispositionStore(directory: File, private val identity: String) {
    private val folder = File(directory, UUID.nameUUIDFromBytes("page-v2/$identity".toByteArray(Charsets.UTF_8)).toString())
    private val snapshots = EncryptedSnapshotStore(folder, ReviewNoChangeDisposition.serializer(), compress = true)
    private fun slot(ids: List<String>) = UUID.nameUUIDFromBytes(
        dispositionStamp("no-change-page-v2", identity, dispositionStamp(*ids.sorted().toTypedArray())).toByteArray(Charsets.UTF_8))

    fun read(basis: String, ids: List<String>): ReviewDispositionLookup {
        val proof = try { snapshots.read(slot(ids)) }
        catch (_: java.io.FileNotFoundException) { return ReviewDispositionLookup(null, "missing") }
        catch (_: Exception) { return ReviewDispositionLookup(null, "unreadable") }
        return if (proof.matches(basis, ids)) ReviewDispositionLookup(proof, null)
        else ReviewDispositionLookup(null, "changed")
    }

    fun write(ids: List<String>, proof: ReviewNoChangeDisposition) {
        if (!proof.matches(proof.basis, ids)) return
        runCatching {
            snapshots.write(slot(ids), proof)
            // Only derived no-change receipts in this scope's dedicated folder.
            // Eviction is a safe cache miss, never deletion of memory or source.
            folder.listFiles().orEmpty().filter { it.name.endsWith(".snapshot") }
                .sortedByDescending { it.lastModified() }.drop(512).forEach { file ->
                    runCatching { snapshots.discard(UUID.fromString(file.name.removeSuffix(".snapshot"))) }
                }
        }
    }

    fun discard(ids: List<String>) { runCatching { snapshots.discard(slot(ids)) } }
}

internal data class ReviewDispositionRoute(val stamp: String, val model: String)

/** Fail closed if a route can switch models, custom middleware can rewrite identity,
 * or the effective runtime instructions are not the known static review contract. */
internal fun reviewDispositionRoute(settings: Settings, owner: Uuid): ReviewDispositionRoute? {
    val actor = settings.getAssistantById(owner) ?: return null
    if (!actor.enableMemory || !actor.atomizationModelEnabled || actor.isSecretary) return null
    val candidate = reviewRouteSettings(settings, owner).singleOrNull()?.takeIf { it.providerEnabled } ?: return null
    val model = candidate.model
    val provider = settings.providers.singleOrNull { it.id == candidate.ref.providerId } as? ProviderSetting.OpenAI ?: return null
    if (model.modelId.isBlank() || model.customHeaders.isNotEmpty() || model.customBodies.isNotEmpty() ||
        model.providerOverwrite != null || provider.customHeaders.isNotEmpty()) return null
    val url = runCatching { URI(provider.baseUrl) }.getOrNull() ?: return null
    val fixtureLoopback = BuildConfig.DEBUG && url.scheme == "http" && url.host in setOf("127.0.0.1", "::1", "localhost")
    if ((url.scheme != "https" && !fixtureLoopback) || url.host.isNullOrBlank() || url.rawQuery != null || url.rawUserInfo != null) return null
    val profile = settings.taskModelProfile(owner, TaskModelKey.GALAXY_REVIEW)
    // User-specified runtime instruction projection may be model-dependent; do not
    // infer equality from a partially evaluated profile or a truncated prompt.
    if (profile?.instructions.orEmpty().any { it.enabled }) return null
    val adult = if (settings.contextConfiguration.adultPermissionEnabled()) MEMORY_PERMISSION_TEXT else "disabled"
    return ReviewDispositionRoute(dispositionStamp("route-v1", BuildConfig.VERSION_CODE.toString(),
        candidate.ref.providerId.toString(), candidate.ref.modelId.toString(), model.toString(),
        url.toString(), dispositionStamp("provider-account", candidate.ref.providerId.toString(), provider.apiKey),
        provider.useResponseApi.toString(), provider.chatCompletionsPath, provider.responsesPath,
        provider.includeHistoryReasoning.toString(), settings.memoryModelReasoningLevel.name,
        settings.modelRoutingPolicy.version.toString(), actor.taskRouting.version.toString(),
        profile?.copy(instructions = null).toString(), galaxyAuditSystem(actor, true), adult), model.modelId)
}

internal fun reviewDispositionPageContextIntact(progress: ReviewProgress): Boolean {
    if (!progress.fullReview || progress.reviewPass != 0 || progress.batch.isEmpty()) return false
    val page = progress.batch.toSet()
    // A committed edit or pending candidate elsewhere is not part of this
    // page's outbound input. Do reject every touched current member (including
    // linked-row receipts/contributors/split children) and every current note.
    if (progress.notes.any { note -> note.allIds.any(page::contains) }) return false
    return progress.changes.none { change ->
        change.atomId in page || change.contributors.keys.any(page::contains) ||
            change.priorProofs.keys.any(page::contains) || change.splitChildIds.any(page::contains)
    }
}

internal fun reviewDispositionRange(progress: ReviewProgress): List<ReviewDispositionMember>? {
    if (!reviewDispositionPageContextIntact(progress)) return null
    return progress.batch.map { id -> ReviewDispositionMember(id, progress.versions[id] ?: return null,
        progress.stamps[id] ?: return null, progress.originalStamps[id] ?: return null,
        progress.frozenMembers[id] ?: return null) }
}

internal fun reviewDispositionCatalogue(rows: List<MemoryGalaxy>, pageIds: Set<String>): String = dispositionStamp(*rows.sortedBy { it.id }.map {
    // Catalogue definitions remain strict. A different page's membership
    // revision does not alter this page's actual outbound home ordinals.
    dispositionStamp(it.id, it.name, it.description.orEmpty(), it.status, it.lockLevel,
        dispositionStamp(*it.atomIds.filter(pageIds::contains).sorted().toTypedArray()))
}.toTypedArray())

internal fun reviewDispositionScope(progress: ReviewProgress): String = dispositionStamp(
    "full-scope-v2", progress.wholeLibrary.toString(), progress.offset.toString(), progress.portion.toString(),
    progress.allowDelete.toString(), dispositionStamp(*progress.nextIds.toTypedArray()),
    // Only the destination names/IDs disclosed at intake are valid transfer
    // consent; never borrow another run's wider catalogue grant.
    dispositionStamp(*progress.transferCatalog.orEmpty().toSortedMap().map {
        dispositionStamp(it.key, it.value)
    }.toTypedArray()), (progress.transferCatalog != null).toString(),
    if (progress.transferCatalog == null) dispositionStamp(*progress.affectedGalaxyIds.orEmpty().sorted().toTypedArray()) else "")

internal fun reviewDispositionPermission(scopes: Map<String, String>, windows: Set<String>, hidden: Set<String>): String =
    dispositionStamp(dispositionStamp(*scopes.toSortedMap().map { dispositionStamp(it.key, it.value) }.toTypedArray()),
        dispositionStamp(*windows.sorted().toTypedArray()), dispositionStamp(*hidden.sorted().toTypedArray()))

internal fun reviewDispositionGate(route: ReviewDispositionRoute, catalogue: String, permission: String,
    members: List<ReviewDispositionMember>): String = dispositionStamp(route.stamp, catalogue, permission,
    dispositionStamp(*members.flatMap { it.fields() }.toTypedArray()))
