package me.rerere.rikkahub.data.search

import android.content.Context
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.AppLocalSearchState
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.fts.MessageSearchSort
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.ui.pages.setting.SettingCatalog
import kotlin.uuid.Uuid

object AppLocalSearchApps {
    const val CHAT = "infoset.chat"
    const val SETTINGS = "infoset.settings"
    const val APP_DRAWER = "infoset.app-drawer"
}

object AppLocalSearchActors {
    const val HUMAN = "human:user"
}

enum class AppLocalSearchKind {
    BUSINESS_CONTENT,
    NAVIGATION_ENTRY,
}

data class AppLocalSearchHit(
    val appId: String,
    val kind: AppLocalSearchKind,
    val stableId: String,
    val title: String,
    val snippet: String? = null,
    val navigationTarget: String,
)

data class AppLocalSearchCapability(
    val appId: String,
    val kind: AppLocalSearchKind,
)

interface AppLocalSearchProvider {
    val appId: String
    val kind: AppLocalSearchKind

    suspend fun search(actorId: String, query: String, limit: Int): List<AppLocalSearchHit>
}

interface AppLocalSearchStateStore {
    suspend fun get(actorId: String, appId: String): AppLocalSearchState?
    suspend fun save(state: AppLocalSearchState)
    suspend fun list(actorId: String): List<AppLocalSearchState>
}

class SettingsAppLocalSearchStateStore(
    private val settingsStore: SettingsStore,
) : AppLocalSearchStateStore {
    override suspend fun get(actorId: String, appId: String): AppLocalSearchState? =
        settingsStore.awaitLoaded().infoOsSettings.appLocalSearchStates
            .firstOrNull { it.actorId == actorId && it.appId == appId }

    override suspend fun save(state: AppLocalSearchState) {
        require(state.actorId.isNotBlank()) { "Search actor is required" }
        require(state.appId.isNotBlank()) { "Search App is required" }
        settingsStore.update { settings ->
            val retained = settings.infoOsSettings.appLocalSearchStates.filterNot {
                it.actorId == state.actorId && it.appId == state.appId
            }
            settings.copy(
                infoOsSettings = settings.infoOsSettings.copy(
                    appLocalSearchStates = (retained + state)
                        .sortedWith(compareBy(AppLocalSearchState::actorId, AppLocalSearchState::appId)),
                )
            )
        }
    }

    override suspend fun list(actorId: String): List<AppLocalSearchState> =
        settingsStore.awaitLoaded().infoOsSettings.appLocalSearchStates
            .filter { it.actorId == actorId }
            .sortedBy(AppLocalSearchState::appId)
}

class AppLocalSearchRuntime(
    providers: List<AppLocalSearchProvider>,
    private val stateStore: AppLocalSearchStateStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val providers = providers.associateBy(AppLocalSearchProvider::appId).also { indexed ->
        require(indexed.size == providers.size) { "Duplicate App-local search provider" }
    }

    fun capabilities(): List<AppLocalSearchCapability> = providers.values
        .map { AppLocalSearchCapability(it.appId, it.kind) }
        .sortedBy(AppLocalSearchCapability::appId)

    suspend fun search(
        actorId: String,
        appId: String,
        query: String,
        limit: Int = 20,
    ): List<AppLocalSearchHit> {
        require(actorId.isNotBlank()) { "Search actor is required" }
        require(query.length <= MAX_QUERY_CHARS) { "Search query is too long" }
        require(limit in 1..MAX_RESULTS) { "Search limit must be between 1 and $MAX_RESULTS" }
        val provider = providers[appId]
            ?: throw IllegalArgumentException("Unknown or cross-App search scope: $appId")
        val normalized = query.trim()
        val hits = if (normalized.isEmpty()) emptyList() else provider.search(actorId, normalized, limit)
        check(hits.all { it.appId == appId && it.kind == provider.kind }) {
            "App-local search provider crossed its declared boundary"
        }
        check(provider.kind != AppLocalSearchKind.NAVIGATION_ENTRY || hits.all { it.snippet == null }) {
            "Navigation-only search exposed business content"
        }
        stateStore.save(
            AppLocalSearchState(
                actorId = actorId,
                appId = appId,
                query = normalized,
                mode = provider.kind.name,
                updatedAt = clock(),
            )
        )
        return hits.take(limit)
    }

    suspend fun recordNavigationState(
        actorId: String,
        appId: String,
        query: String,
        mode: String,
        anchorKey: String? = null,
    ) {
        require(appId in providers) { "Unknown or cross-App search scope: $appId" }
        require(query.length <= MAX_QUERY_CHARS) { "Search query is too long" }
        stateStore.save(
            AppLocalSearchState(
                actorId = actorId,
                appId = appId,
                query = query.trim(),
                mode = mode,
                anchorKey = anchorKey,
                updatedAt = clock(),
            )
        )
    }

    suspend fun state(actorId: String, appId: String): AppLocalSearchState? {
        require(appId in providers) { "Unknown or cross-App search scope: $appId" }
        return stateStore.get(actorId, appId)
    }

    suspend fun states(actorId: String): List<AppLocalSearchState> = stateStore.list(actorId)

    companion object {
        const val MAX_QUERY_CHARS = 256
        const val MAX_RESULTS = 50
    }
}

class ChatAppLocalSearchProvider(
    private val conversationRepository: ConversationRepository,
) : AppLocalSearchProvider {
    override val appId = AppLocalSearchApps.CHAT
    override val kind = AppLocalSearchKind.BUSINESS_CONTENT

    override suspend fun search(actorId: String, query: String, limit: Int): List<AppLocalSearchHit> {
        val assistantId = runCatching { Uuid.parse(actorId) }
            .getOrElse { throw IllegalArgumentException("Chat search actor must be an assistant id") }
        return conversationRepository.searchMessages(
            keyword = query,
            sort = MessageSearchSort.RELEVANCE,
            assistantId = assistantId,
        ).take(limit).map { result ->
            AppLocalSearchHit(
                appId = appId,
                kind = kind,
                stableId = result.messageId,
                title = result.title,
                snippet = result.snippet,
                navigationTarget = "chat:${result.conversationId}:${result.nodeId}:${result.messageId}",
            )
        }
    }
}

class SettingsNavigationSearchProvider(
    private val context: Context,
) : AppLocalSearchProvider {
    override val appId = AppLocalSearchApps.SETTINGS
    override val kind = AppLocalSearchKind.NAVIGATION_ENTRY

    override suspend fun search(actorId: String, query: String, limit: Int): List<AppLocalSearchHit> =
        SettingCatalog.search(query) { resourceId -> context.getString(resourceId) }.take(limit).map { entry ->
            AppLocalSearchHit(
                appId = appId,
                kind = kind,
                stableId = entry.id,
                title = context.getString(entry.titleRes),
                navigationTarget = "settings:${entry.destination.name}",
            )
        }
}

class AppDrawerNavigationSearchProvider(
    private val context: Context,
) : AppLocalSearchProvider {
    override val appId = AppLocalSearchApps.APP_DRAWER
    override val kind = AppLocalSearchKind.NAVIGATION_ENTRY

    private data class DrawerEntry(
        val id: String,
        val titleRes: Int,
        val aliases: Set<String>,
    )

    private val entries = listOf(
        DrawerEntry("chat", R.string.infoset_desktop_chat, setOf("聊天", "chat")),
        DrawerEntry("memory", R.string.infoset_desktop_memory, setOf("记忆", "memory")),
        DrawerEntry("habitat", R.string.infoset_desktop_habitat, setOf("栖所", "habitat")),
        DrawerEntry("mailbox", R.string.infoset_desktop_mailbox, setOf("信箱", "mailbox")),
        DrawerEntry("settings", R.string.infoset_desktop_settings, setOf("设置", "settings")),
    )

    override suspend fun search(actorId: String, query: String, limit: Int): List<AppLocalSearchHit> {
        val tokens = query.lowercase().split(Regex("\\s+")).filter(String::isNotBlank)
        return entries.filter { entry ->
            val searchable = (entry.aliases + context.getString(entry.titleRes) + entry.id).map { it.lowercase() }
            tokens.all { token -> searchable.any { token in it } }
        }.take(limit).map { entry ->
            AppLocalSearchHit(
                appId = appId,
                kind = kind,
                stableId = entry.id,
                title = context.getString(entry.titleRes),
                navigationTarget = "infoos:${entry.id}",
            )
        }
    }
}
