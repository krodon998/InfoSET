package me.rerere.rikkahub.ui.pages.memory.universe

import kotlinx.coroutines.CancellationException
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.rikkahub.data.archive.sourceClock
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.memoryId
import me.rerere.rikkahub.data.ai.RecallIntent
import kotlin.uuid.Uuid

internal data class AtomSourcePreview(
    val key: String,
    val day: String?,
    val label: String,
    val preview: String,
    val conversationId: String? = null,
    val messageId: String? = null,
    val markdownPath: String? = null,
)

/** Read only visible actual source versions belonging to the viewed Agent.
 * Never substitute a different chat version, archived tool payload or import time.
 * Each preview is ephemeral and bounded; the full source is opened on demand. */
internal suspend fun readAtomSourcePreviews(
    library: String, atomId: String, owner: Uuid, settings: SettingsStore,
    atoms: AtomicMemoryRepository, chats: ConversationRepository, files: MemoryRepository,
): List<AtomSourcePreview> {
    val agent = settings.awaitLoaded().getAssistantById(owner)
        ?.takeIf { it.memoryId == library && !it.isSecretary } ?: return emptyList()
    val atom = atoms.getAtom(library, atomId) ?: return emptyList()
    if (atom.state == me.rerere.rikkahub.data.model.MemoryAtomState.TOMBSTONED) return emptyList()
    val results = mutableListOf<AtomSourcePreview>()
    val privacy = RecallIntent("")
    for ((kind, ref) in atoms.sourcesOf(library, atomId).distinct()) {
        try {
            when (kind) {
                AtomicMemoryRepository.CHAT_SOURCE -> {
                    val window = Uuid.parse(ref.substringBefore('#'))
                    val target = Uuid.parse(ref.substringAfter('#', ""))
                    if (!chats.belongsToAssistant(window, owner)) continue
                    val row = chats.sourceNode(window.toString(), target.toString()) ?: continue
                    val message = row.messages.getOrNull(row.selectIndex)?.takeIf { it.id == target } ?: continue
                    if (message.isPermanentlyDeleted || message.isHiddenFromTimeline || message.isContextCheckpoint ||
                        message.role !in setOf(MessageRole.USER, MessageRole.ASSISTANT) ||
                        message.getTools().isNotEmpty()) continue
                    val body = message.parts.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }
                    if (body.isBlank() || privacy.maintenanceRestricted(body)) continue
                    results += AtomSourcePreview(ref, message.sourceClock().day()?.toString(),
                        if (message.role == MessageRole.USER) "隐" else agent.name.ifBlank { "Agent" },
                        body.take(360) + if (body.length > 360) "…" else "",
                        conversationId = window.toString(), messageId = target.toString())
                }
                "MANUAL" -> {
                    if (ref != atom.id || atom.sourceKind != "MANUAL" || atom.sourceRef != ref) continue
                    val original = atom.sourceExcerpt?.takeIf(String::isNotBlank) ?: continue
                    if (privacy.maintenanceRestricted(original)) continue
                    val day = atom.occurredAt?.let { java.time.Instant.ofEpochMilli(it)
                        .atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString() }
                    results += AtomSourcePreview(ref, day, "手写来源说明", original.take(360) +
                        if (original.length > 360) "…" else "")
                }
                AtomicMemoryRepository.MARKDOWN_SOURCE -> {
                    val document = files.getFile(library, ref) ?: continue
                    val text = atom.sourceExcerpt?.takeIf { it.isNotBlank() && it in document.content }
                        ?: atom.statement.takeIf { it in document.content } ?: continue
                    if (privacy.maintenanceRestricted(text)) continue
                    results += AtomSourcePreview(ref, null, "来源文档", text.take(360), markdownPath = document.path)
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Unavailable evidence is not a new link. */ }
    }
    return results.sortedWith(compareBy<AtomSourcePreview> { it.day == null }.thenBy { it.day })
}
