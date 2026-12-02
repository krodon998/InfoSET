package me.rerere.rikkahub.data.search

import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.datastore.AppLocalSearchState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AppLocalSearchRuntimeTest {
    @Test
    fun `search is confined to exactly one registered App and actor`(): Unit = runBlocking {
        val store = FakeStateStore()
        var seenActor = ""
        val provider = FakeProvider(AppLocalSearchApps.CHAT, AppLocalSearchKind.BUSINESS_CONTENT) {
            actorId, query ->
            seenActor = actorId
            listOf(hit(AppLocalSearchApps.CHAT, AppLocalSearchKind.BUSINESS_CONTENT, query, "body"))
        }
        val runtime = AppLocalSearchRuntime(listOf(provider), store) { 42L }

        val results = runtime.search("assistant-1", AppLocalSearchApps.CHAT, "home")

        assertEquals("assistant-1", seenActor)
        assertEquals(listOf("home"), results.map(AppLocalSearchHit::title))
        assertEquals(
            AppLocalSearchState(
                actorId = "assistant-1",
                appId = AppLocalSearchApps.CHAT,
                query = "home",
                mode = AppLocalSearchKind.BUSINESS_CONTENT.name,
                updatedAt = 42L,
            ),
            store.saved.single(),
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { runtime.search("assistant-1", "infoset.all", "home") }
        }
    }

    @Test
    fun `navigation scopes cannot return business snippets`() {
        val runtime = AppLocalSearchRuntime(
            providers = listOf(
                FakeProvider(AppLocalSearchApps.SETTINGS, AppLocalSearchKind.NAVIGATION_ENTRY) { _, query ->
                    listOf(hit(AppLocalSearchApps.SETTINGS, AppLocalSearchKind.NAVIGATION_ENTRY, query, "secret"))
                }
            ),
            stateStore = FakeStateStore(),
        )

        assertThrows(IllegalStateException::class.java) {
            runBlocking { runtime.search("assistant-1", AppLocalSearchApps.SETTINGS, "backup") }
        }
    }

    @Test
    fun `provider cannot return a hit owned by another App`() {
        val runtime = AppLocalSearchRuntime(
            providers = listOf(
                FakeProvider(AppLocalSearchApps.CHAT, AppLocalSearchKind.BUSINESS_CONTENT) { _, query ->
                    listOf(hit("infoset.diary", AppLocalSearchKind.BUSINESS_CONTENT, query, null))
                }
            ),
            stateStore = FakeStateStore(),
        )

        assertThrows(IllegalStateException::class.java) {
            runBlocking { runtime.search("assistant-1", AppLocalSearchApps.CHAT, "private") }
        }
    }

    private fun hit(appId: String, kind: AppLocalSearchKind, title: String, snippet: String?) =
        AppLocalSearchHit(
            appId = appId,
            kind = kind,
            stableId = "result-1",
            title = title,
            snippet = snippet,
            navigationTarget = "$appId:result-1",
        )

    private class FakeProvider(
        override val appId: String,
        override val kind: AppLocalSearchKind,
        private val block: suspend (String, String) -> List<AppLocalSearchHit>,
    ) : AppLocalSearchProvider {
        override suspend fun search(actorId: String, query: String, limit: Int) = block(actorId, query)
    }

    private class FakeStateStore : AppLocalSearchStateStore {
        val saved = mutableListOf<AppLocalSearchState>()

        override suspend fun get(actorId: String, appId: String) =
            saved.lastOrNull { it.actorId == actorId && it.appId == appId }

        override suspend fun save(state: AppLocalSearchState) {
            saved += state
        }

        override suspend fun list(actorId: String) = saved.filter { it.actorId == actorId }
    }
}
