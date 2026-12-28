package me.rerere.rikkahub.data.ai

import kotlinx.coroutines.flow.first
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.memoryId
import kotlin.uuid.Uuid

// A human approving a birth proposal supplies a library, not necessarily an assistant.
// Never guess among multiple owners or fall back when a named requester lost access.
internal fun Settings.stageActor(library: String, requestedBy: Uuid?): Assistant? {
    val owners = assistants.filter { it.memoryId == library }
    val actor = if (requestedBy != null) owners.singleOrNull { it.id == requestedBy }
        else owners.singleOrNull { it.id == assistantId } ?: owners.singleOrNull()
    return actor?.takeIf { it.enableMemory }
}

internal fun MemoryAtom.availableForStage(
    library: String, original: String, excluded: Set<String>, guard: RecallIntent,
): Boolean = memoryId == library && statement == original && id !in excluded &&
    state != MemoryAtomState.TOMBSTONED && !guard.maintenanceRestricted(this)

/** Standalone model calls have no chat prompt. Use the same read-only background as a review.
 * The selected source IDs are provided by the caller, never by the generated response. */
class MemoryStageReader(
    private val records: MemoryRepository,
    private val atoms: AtomicMemoryRepository,
    private val chats: ConversationRepository,
    private val context: android.content.Context? = null,
) {
    internal suspend fun read(
        settings: Settings, library: String, actorId: Uuid, stage: String, sources: Map<String, String>,
    ): String {
        val (actor, archived) = validate(settings, library, actorId, sources)
        return memoryStageContext(records, actor, stage, settings = settings, atoms = atoms, archived = archived, context = context)
    }

    internal suspend fun validate(
        settings: Settings, library: String, actorId: Uuid, sources: Map<String, String>,
    ): Pair<Assistant, Set<String>> {
        val actor = checkNotNull(settings.stageActor(library, actorId)) { "记忆库或助手已变动" }
        val archived = settings.assistants.filter { it.memoryId == library }.flatMap { a ->
            chats.observeBranchMetadata(a.id).first().mapNotNull { it.join?.archiveId?.toString() }
        }.toSet()
        val guard = RecallIntent("", archived)
        val excluded = atoms.recallScopes(library).keys + atoms.excludedSources(library, guard)
        check(sources.isNotEmpty() && sources.all { (id, original) ->
            atoms.getAtom(library, id)?.availableForStage(library, original, excluded, guard) == true
        }) { "所选原子或授权已变化，请重新选择" }
        return actor to archived
    }
}
