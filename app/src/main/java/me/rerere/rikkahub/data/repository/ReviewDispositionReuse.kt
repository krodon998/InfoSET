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
internal data class ReviewNoChangeDisposition(val basis: String, val retained: Map<String, String>)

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
    return dispositionStamp("review-no-change-v1", actor, library, source, scope, route, policy,
        dispositionStamp(*range.flatMap { it.fields() }.toTypedArray()),
        dispositionStamp(*pageIds.toTypedArray()), catalogue, permission, dispositionStamp(reference))
}

internal fun reusableReviewDisposition(basis: String?, pageIds: List<String>, retained: Map<String, String>,
    hasProposal: Boolean, hasLedgerCandidates: Boolean, expectedModel: String,
    modelEvidence: List<Pair<String, String?>>, expectedCalls: Int): ReviewNoChangeDisposition? {
    if (basis == null || hasProposal || hasLedgerCandidates || expectedModel.isBlank() || expectedCalls <= 0 ||
        modelEvidence.size != expectedCalls || modelEvidence.any { (model, source) ->
            model != expectedModel || source != "response.model" }) return null
    return ReviewNoChangeDisposition(basis, retained.toMap()).takeIf { it.matches(basis, pageIds) }
}

internal fun ReviewNoChangeDisposition.matches(basis: String, pageIds: List<String>): Boolean =
    this.basis == basis && pageIds.isNotEmpty() && pageIds.distinct().size == pageIds.size &&
        retained.keys == pageIds.toSet() && retained.values.all { it in reusableReasons }

/** One encrypted slot per actor/store/source/page, overwritten rather than adding
 * unbounded versions. A failed or missing cache read never means a verified page. */
internal class ReviewDispositionStore(directory: File, private val identity: String) {
    private val snapshots = EncryptedSnapshotStore(directory, ReviewNoChangeDisposition.serializer(), compress = true)
    private fun slot(page: Int) = UUID.nameUUIDFromBytes("no-change/$identity/$page".toByteArray(Charsets.UTF_8))

    fun read(page: Int, basis: String, ids: List<String>): ReviewNoChangeDisposition? =
        runCatching { snapshots.read(slot(page)) }.getOrNull()?.takeIf { it.matches(basis, ids) }

    fun write(page: Int, proof: ReviewNoChangeDisposition) {
        runCatching { snapshots.write(slot(page), proof) }
    }

    fun discard(page: Int) { runCatching { snapshots.discard(slot(page)) } }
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
    if (url.scheme != "https" || url.host.isNullOrBlank() || url.rawQuery != null || url.rawUserInfo != null) return null
    val profile = settings.taskModelProfile(owner, TaskModelKey.GALAXY_REVIEW)
    // User-specified runtime instruction projection may be model-dependent; do not
    // infer equality from a partially evaluated profile or a truncated prompt.
    if (profile?.instructions.orEmpty().any { it.enabled }) return null
    val adult = if (settings.contextConfiguration.adultPermissionEnabled()) MEMORY_PERMISSION_TEXT else "disabled"
    return ReviewDispositionRoute(dispositionStamp("route-v1", BuildConfig.VERSION_CODE.toString(),
        candidate.ref.providerId.toString(), candidate.ref.modelId.toString(), model.toString(),
        url.toString(), provider.useResponseApi.toString(), provider.chatCompletionsPath, provider.responsesPath,
        provider.includeHistoryReasoning.toString(), settings.memoryModelReasoningLevel.name,
        settings.modelRoutingPolicy.version.toString(), actor.taskRouting.version.toString(),
        profile?.copy(instructions = null).toString(), galaxyAuditSystem(actor, true), adult), model.modelId)
}

internal fun reviewDispositionRange(progress: ReviewProgress): List<ReviewDispositionMember>? {
    if (!progress.fullReview || progress.reviewPass != 0 || progress.changes.isNotEmpty() || progress.notes.isNotEmpty()) return null
    return progress.ids.map { id -> ReviewDispositionMember(id, progress.versions[id] ?: return null,
        progress.stamps[id] ?: return null, progress.originalStamps[id] ?: return null,
        progress.frozenMembers[id] ?: return null) }
}

internal fun reviewDispositionCatalogue(rows: List<MemoryGalaxy>): String = dispositionStamp(*rows.sortedBy { it.id }.map {
    dispositionStamp(it.id, it.revision.toString(), it.name, it.description.orEmpty(), it.status, it.lockLevel,
        dispositionStamp(*it.atomIds.sorted().toTypedArray()))
}.toTypedArray())

internal fun reviewDispositionPermission(scopes: Map<String, String>, windows: Set<String>, hidden: Set<String>): String =
    dispositionStamp(dispositionStamp(*scopes.toSortedMap().map { dispositionStamp(it.key, it.value) }.toTypedArray()),
        dispositionStamp(*windows.sorted().toTypedArray()), dispositionStamp(*hidden.sorted().toTypedArray()))

internal fun reviewDispositionGate(route: ReviewDispositionRoute, catalogue: String, permission: String,
    members: List<ReviewDispositionMember>): String = dispositionStamp(route.stamp, catalogue, permission,
    dispositionStamp(*members.flatMap { it.fields() }.toTypedArray()))
