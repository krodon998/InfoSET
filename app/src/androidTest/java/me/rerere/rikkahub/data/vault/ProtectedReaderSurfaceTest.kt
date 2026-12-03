package me.rerere.rikkahub.data.vault

import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.HabitatRoomRepository
import me.rerere.rikkahub.ui.pages.home.ProtectedVaultReader
import org.junit.After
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
            if (visible.value) ProtectedVaultReader(entrance.value, home, room = room, grants = grants) { visible.value = false }
        }
        fun read(version: Int) {
            compose.waitUntil(5000) { compose.onAllNodesWithText("阅读获准的记录").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("阅读获准的记录").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Fixture revision $version").fetchSemanticsNodes().isNotEmpty() }
        }
        read(1)
        compose.onNodeWithText("关闭").assertDoesNotExist()
        val visibleFrame = compose.runOnIdle {
            Rect().also { compose.activity.window.decorView.getWindowVisibleDisplayFrame(it) }
        }
        val downTime = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val tap = MotionEvent.obtain(
                downTime, SystemClock.uptimeMillis(), action,
                visibleFrame.exactCenterX(), visibleFrame.top + 2f, 0,
            )
            try {
                tap.source = InputDevice.SOURCE_TOUCHSCREEN
                InstrumentationRegistry.getInstrumentation().sendPointerSync(tap)
            } finally {
                tap.recycle()
            }
        }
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
