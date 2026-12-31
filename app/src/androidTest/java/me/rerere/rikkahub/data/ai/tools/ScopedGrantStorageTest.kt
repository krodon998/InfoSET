package me.rerere.rikkahub.data.ai.tools

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Exercise the real Android Keystore/AtomicFile path using only an isolated test ledger. */
@RunWith(AndroidJUnit4::class)
class ScopedGrantStorageTest {
    @Test
    fun onlyExactDurableGrantsSurviveReopenAndRevocation() {
        val root = InstrumentationRegistry.getInstrumentation().targetContext.noBackupFilesDir
        val directory = File(root, "instrumentation-grants-${UUID.randomUUID()}")
        val target =
            requireNotNull(
                grantTarget(
                    "conversation_read",
                    buildJsonObject { put("conversation_id", "fixture-conversation-only") },
                )
            )
        val permanent = GrantKey("actor", "project", "library", target)
        val ephemeral = permanent.copy(project = "other", session = "temporary")
        try {
            val original = ToolGrants.open(directory)
            original.recordAll(listOf(permanent to "批准", ephemeral to "批准"))
            assertEquals(setOf(permanent, ephemeral), original.read().keys)
            val files = directory.walk().filter { it.isFile }.toList()
            assertTrue(files.isNotEmpty())
            assertFalse(files.any { it.readText().contains("fixture-conversation-only") })
            val reopened = ToolGrants.open(directory)
            assertEquals(setOf(permanent), reopened.read().keys)
            reopened.recordAll(listOf(permanent to "撤销"))
            val revoked = ToolGrants.open(directory).read()
            assertTrue(revoked.keys.isEmpty())
            assertTrue("撤销" in revoked.audit.first())
        } finally {
            directory.deleteRecursively()
        }
    }
}
