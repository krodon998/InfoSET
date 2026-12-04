package me.rerere.rikkahub.data.db.dao

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.ActivityJournalEntity
import me.rerere.rikkahub.data.db.entity.ActorCapabilityGrantEntity
import me.rerere.rikkahub.data.db.entity.GitHubRepositoryBindingEntity
import me.rerere.rikkahub.data.vault.*
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.DaddyCapability
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DaddyHomeDAOTest {
    private lateinit var database: AppDatabase
    private lateinit var dao: DaddyHomeDAO

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        dao = database.daddyHomeDao()
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun grantRevocationAndSparseActivityRoundTrip() = runBlocking {
        val grant = ActorCapabilityGrantEntity(
            id = "grant",
            actorId = "daddy",
            capability = "GITHUB_REPOSITORY_READ",
            scopeType = "REPOSITORY",
            scopeValue = "krodon998/InfoSET",
            grantedBy = "user:hidden",
            executionSource = "TEST",
            createdAt = 10,
        )
        dao.upsertGrant(grant)
        assertEquals(grant.id, dao.findActiveGrant("daddy", grant.capability, grant.scopeType, grant.scopeValue, 20)?.id)
        assertEquals(1, dao.revokeGrant("daddy", grant.capability, grant.scopeType, grant.scopeValue, 30, "user:hidden"))
        assertNull(dao.findActiveGrant("daddy", grant.capability, grant.scopeType, grant.scopeValue, 40))

        val activity = ActivityJournalEntity(
            id = "activity",
            actorId = "daddy",
            category = "WORK",
            title = "Inspect repository",
            executionSource = "TEST",
            executionOrganizationRef = null,
            startedAt = 100,
            endedAt = 200,
            activeDurationMs = 25,
            waitingDurationMs = 75,
            result = "SUCCEEDED",
            createdAt = 100,
            updatedAt = 200,
        )
        dao.upsertActivity(activity)
        val restored = dao.observeActivities("daddy", 0, 1_000).first().single()
        assertEquals(25L, restored.activeDurationMs)
        assertEquals(75L, restored.waitingDurationMs)
        assertNull(restored.executionOrganizationRef)
        assertNull(restored.outputRefsJson)

        val binding = GitHubRepositoryBindingEntity(
            id = "binding",
            accountId = 998,
            actorId = "daddy",
            owner = "krodon998",
            repository = "InfoSET",
            createdAt = 300,
            updatedAt = 300,
        )
        dao.upsertRepositoryBinding(binding)
        assertEquals(
            binding.id,
            dao.findRepositoryBinding("daddy", 998, "KRODON998", "infoset")?.id,
        )
        assertNull(dao.findRepositoryBinding("daddy", 999, "krodon998", "InfoSET"))
    }

    @Test
    fun assistantCanDeleteOnlyItsOwnJournalRows() = runBlocking {
        val home = DaddyHomeRepository(dao)
        home.grant(DaddyCapability.ACTIVITY_JOURNAL_WRITE)

        val mine = home.recordInstantActivity(
            category = me.rerere.rikkahub.data.repository.ActivityCategory.WORK,
            title = "Aire fixture",
            executionSource = "TEST",
            relatedKind = "assistant",
            relatedRef = "assistant:aire",
        )
        val other = home.recordInstantActivity(
            category = me.rerere.rikkahub.data.repository.ActivityCategory.WORK,
            title = "Other fixture",
            executionSource = "TEST",
            relatedKind = "assistant",
            relatedRef = "assistant:other",
        )

        assertEquals(false, home.deleteAssistantActivity("assistant:aire", other.id))
        assertEquals(true, home.deleteAssistantActivity("assistant:aire", mine.id))
        assertNull(dao.getActivity(mine.id))
        assertEquals(other.id, dao.getActivity(other.id)?.id)
    }

    @Test
    fun assistantActivityListingIsOwnershipScoped() = runBlocking {
        val home = DaddyHomeRepository(dao)
        home.grant(DaddyCapability.ACTIVITY_JOURNAL_WRITE)
        val mine = home.recordInstantActivity(
            category = me.rerere.rikkahub.data.repository.ActivityCategory.WORK,
            title = "Aire own row",
            executionSource = "TEST",
            relatedKind = "assistant",
            relatedRef = "assistant:aire",
        )
        home.recordInstantActivity(
            category = me.rerere.rikkahub.data.repository.ActivityCategory.WORK,
            title = "Other assistant row",
            executionSource = "TEST",
            relatedKind = "assistant",
            relatedRef = "assistant:other",
        )
        home.recordInstantActivity(
            category = me.rerere.rikkahub.data.repository.ActivityCategory.SYSTEM,
            title = "System row",
            executionSource = "TEST",
            relatedKind = "runtime",
            relatedRef = "system",
        )

        val rows = home.observeAssistantActivities(
            "assistant:aire",
            me.rerere.rikkahub.data.repository.ActivityRange(0, Long.MAX_VALUE),
        ).first()
        assertEquals(listOf(mine.id), rows.map { it.id })
    }

    @Test
    fun assistantCurrentActivityLifecycleIsOwnershipScoped() = runBlocking {
        val home = DaddyHomeRepository(dao)
        home.grant(DaddyCapability.ACTIVITY_JOURNAL_WRITE)

        val mine = home.startAssistantActivity(
            assistantId = "assistant:aire",
            category = me.rerere.rikkahub.data.repository.ActivityCategory.WORK,
            title = "Current task",
        )
        assertEquals("RUNNING", mine.result)
        assertNull(mine.endedAt)

        assertTrue(runCatching {
            home.finishAssistantActivity(
                assistantId = "assistant:other",
                id = mine.id,
                result = me.rerere.rikkahub.data.repository.ActivityResult.SUCCEEDED,
            )
        }.isFailure)

        val finished = home.finishAssistantActivity(
            assistantId = "assistant:aire",
            id = mine.id,
            result = me.rerere.rikkahub.data.repository.ActivityResult.SUCCEEDED,
            waitingDurationMs = 5,
        )
        assertEquals("SUCCEEDED", finished.result)
        assertTrue(finished.endedAt != null)
        assertTrue(runCatching {
            home.finishAssistantActivity(
                assistantId = "assistant:aire",
                id = mine.id,
                result = me.rerere.rikkahub.data.repository.ActivityResult.SUCCEEDED,
            )
        }.isFailure)
    }

    @Test
    fun protectedEntrancesResolveSingleReferenceAndAuditOnlyActions() = runBlocking {
        val home = DaddyHomeRepository(dao)
        home.grant(DaddyCapability.ACTIVITY_JOURNAL_WRITE)
        home.grant(DaddyCapability.PRIVATE_VAULT_READ)
        val ref = PrivateVaultRef(UUID.randomUUID())
        var revision = 1
        val reader = PrivateVaultReader(home) { PrivateVaultEntry(it, revision.toString(), "fixture-private-text") }
        assertEquals("1", reader.open(ref, VaultEntrance.CHAT).version)
        revision++
        val updated = reader.open(ref, VaultEntrance.HABITAT)
        assertEquals(ref, updated.ref)
        assertEquals("2", updated.version)
        assertEquals("2", reader.open(ref, VaultEntrance.CHAT).version)
        val audits = home.observeRecentAudit().first().filter { it.action == "PRIVATE_VAULT_READ" }
        assertEquals(3, audits.size)
        assertEquals(setOf("VAULT_CHAT", "VAULT_HABITAT"), audits.map { it.executionSource }.toSet())
        audits.forEach { assertNull(it.detail); assertNull(it.targetRef) }
        val journal = dao.observeActivities("daddy", 0, Long.MAX_VALUE).first()
        assertEquals(3, journal.size)
        journal.forEach { assertEquals("阅读私密记录", it.title); assertNull(it.summary); assertNull(it.outputRefsJson) }
    }

    @Test
    fun revokedAndMidReadRevokedGrantsNeverReleaseBody() = runBlocking {
        val home = DaddyHomeRepository(dao)
        val ref = PrivateVaultRef(UUID.randomUUID())
        var requests = 0
        val reader = PrivateVaultReader(home) {
            requests++
            home.revoke(DaddyCapability.PRIVATE_VAULT_READ)
            PrivateVaultEntry(it, "1", "fixture-private-text")
        }
        home.grant(DaddyCapability.ACTIVITY_JOURNAL_WRITE)
        check(runCatching { reader.open(ref, VaultEntrance.CHAT) }.isFailure)
        assertEquals(0, requests)
        home.grant(DaddyCapability.PRIVATE_VAULT_READ)
        check(runCatching { reader.open(ref, VaultEntrance.HABITAT) }.isFailure)
        assertEquals(1, requests)
        assertEquals(listOf("FAILED", "FAILED"),
            home.observeRecentAudit().first().filter { it.action == "PRIVATE_VAULT_READ" }.map { it.result })
    }
}
