package me.rerere.rikkahub.data.sync

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class ToolOutputStartupRetentionTest {
    @Test fun startupWithdrawsPriorOutputAccessButNeverDestroysUniqueBytesOrReplaysGrants() {
        val root = Files.createTempDirectory("output-retention").toFile()
        try {
            val files = File(root,"files").apply { mkdirs() }
            val privateRoot = File(root,"no_backup").apply { mkdirs() }
            val live = File(files,"tool_outputs").apply { mkdirs() }
            File(live,"referenced.txt").writeText("unique")
            File(live,"unknown.txt").writeText("unproven or expired")
            File(live,"explicitly-removed.txt").apply { writeText("gone"); delete() }
            val first = checkNotNull(ToolOutputStartupRetention.withdrawLiveMount(files, privateRoot))
            assertFalse(live.exists()); assertTrue(first.toPath().startsWith(privateRoot.toPath()))
            assertEquals("unique",File(first,"referenced.txt").readText())
            assertEquals("unproven or expired",File(first,"unknown.txt").readText())
            assertFalse(File(first,"explicitly-removed.txt").exists())
            assertNull(ToolOutputStartupRetention.withdrawLiveMount(files,privateRoot))
            live.mkdirs(); File(live,"referenced.txt").writeText("new run")
            val second = checkNotNull(ToolOutputStartupRetention.withdrawLiveMount(files,privateRoot))
            assertNotEquals(first,second); assertFalse(live.exists())
            assertEquals("new run",File(second,"referenced.txt").readText())
            assertEquals("unique",File(first,"referenced.txt").readText())
            assertFalse(BackupManager.ATTACHMENT_FOLDERS.contains("tool_outputs"))
            assertFalse(BackupManager.ATTACHMENT_FOLDERS.contains(ToolOutputStartupRetention.RETAINED))
        } finally { root.deleteRecursively() }
    }
}
