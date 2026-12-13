package me.rerere.rikkahub.data.vault

import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.HabitatRoomRepository
import me.rerere.rikkahub.ui.pages.home.ProtectedVaultReader
import me.rerere.rikkahub.ui.pages.home.vaultWindowPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ProtectedReaderSurfaceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var database: AppDatabase
    private lateinit var home: DaddyHomeRepository
    private lateinit var room: HabitatRoomRepository

    @Before fun prepare() {
        database = Room.inMemoryDatabaseBuilder(compose.activity, AppDatabase::class.java).build()
        home = DaddyHomeRepository(database.daddyHomeDao())
        room = HabitatRoomRepository(database.habitatRoomDao())
    }

    @After fun close() = database.close()

    @Test fun onlyAnEmptyHabitatRequestCanInheritHostWindowPolicy() {
        for (entrance in VaultEntrance.entries) {
            for (flags in 0..7) {
                val expected = if (entrance == VaultEntrance.HABITAT && flags == 0) {
                    SecureFlagPolicy.Inherit
                } else {
                    SecureFlagPolicy.SecureOn
                }
                assertEquals(
                    expected,
                    vaultWindowPolicy(entrance, (flags and 1) != 0, (flags and 2) != 0, (flags and 4) != 0),
                )
            }
        }
    }

    @Test fun expiredGrantReturnsToRequestWithoutFetchingBody() {
        val expired = object : VaultReadingGrant {
            override val ref = PrivateVaultRef(UUID.randomUUID())
            override val expiresAt = 1L
            override suspend fun read(ref: PrivateVaultRef): PrivateVaultEntry = error("Unexpected read")
        }
        val grants = MutableStateFlow<VaultReadingGrant?>(expired)
        runBlocking {
            home.grant(DaddyCapability.ACTIVITY_JOURNAL_WRITE)
            home.grant(DaddyCapability.PRIVATE_VAULT_READ)
        }
        compose.setContent {
            ProtectedVaultReader(VaultEntrance.HABITAT, home, room, grants) {}
        }
        compose.waitUntil(5000) {
            compose.onAllNodesWithText("本次授权已到期，请重新申请。").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("申请阅读一条记录").assertExists()
        compose.onNodeWithText("阅读获准的记录").assertDoesNotExist()
        compose.onNodeWithText("结束阅读授权").assertDoesNotExist()
    }

    @Test fun bothEntrancesReadFreshRevisionAndHideBodyOnRevoke() {
        val reference = PrivateVaultRef(UUID.randomUUID())
        var revision = 1
        val fixture = object : VaultReadingGrant {
            override val ref = reference
            override val expiresAt = Long.MAX_VALUE
            override suspend fun read(ref: PrivateVaultRef) =
                PrivateVaultEntry(ref, revision.toString(), "Fixture revision $revision")
        }
        val grants = MutableStateFlow<VaultReadingGrant?>(fixture)
        val entrance = mutableStateOf(VaultEntrance.HABITAT)
        val visible = mutableStateOf(true)
        runBlocking {
            home.grant(DaddyCapability.ACTIVITY_JOURNAL_WRITE)
            home.grant(DaddyCapability.PRIVATE_VAULT_READ)
        }
        compose.setContent {
            if (visible.value) {
                ProtectedVaultReader(entrance.value, home, room = room, grants = grants) {
                    visible.value =
                        false
                }
            }
        }
        fun read(version: Int) {
            compose.waitUntil(5000) { compose.onAllNodesWithText("阅读获准的记录").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("阅读获准的记录").performClick()
            compose.waitUntil(
                5000
            ) { compose.onAllNodesWithText("Fixture revision $version").fetchSemanticsNodes().isNotEmpty() }
        }
        read(1)
        compose.onNodeWithText("关闭").assertDoesNotExist()
        compose.runOnIdle { visible.value = false }
        compose.waitUntil(5000) { !visible.value }
        compose.onNodeWithText("Fixture revision 1").assertDoesNotExist()
        compose.runOnIdle {
            revision++
            entrance.value = VaultEntrance.CHAT
            visible.value = true
        }
        read(2)
        runBlocking { home.revoke(DaddyCapability.PRIVATE_VAULT_READ) }
        compose.waitUntil(5000) { compose.onAllNodesWithText("Fixture revision 2").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("暂不可访问", substring = true).assertExists()
    }
}
