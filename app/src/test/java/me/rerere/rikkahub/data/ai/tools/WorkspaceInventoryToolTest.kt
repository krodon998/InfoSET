package me.rerere.rikkahub.data.ai.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceInventoryToolTest {
    @Test
    fun movedFileIsRecognizedByStableContentHash() {
        val hash = "a".repeat(64)
        val before = WorkspaceInventory(
            workspaceId = "fixture",
            root = "",
            builtAt = 1,
            entries = listOf(
                WorkspaceInventoryEntry("old/a.md", 12, 10, hash),
                WorkspaceInventoryEntry("same.md", 5, 10, "b".repeat(64)),
            ),
        )
        val after = WorkspaceInventory(
            workspaceId = "fixture",
            root = "",
            builtAt = 2,
            entries = listOf(
                WorkspaceInventoryEntry("new/a.md", 12, 20, hash),
                WorkspaceInventoryEntry("same.md", 5, 30, "b".repeat(64)),
            ),
        )

        val delta = compareWorkspaceInventories(before, after)

        assertEquals(1, delta.unchanged)
        assertEquals(listOf("old/a.md"), delta.removed.map { it.path })
        assertEquals(listOf("new/a.md"), delta.added.map { it.path })
        assertTrue(delta.changed.isEmpty())
        assertEquals(
            WorkspaceInventoryMove("old/a.md", "new/a.md", hash),
            delta.movedOrRenamed.single(),
        )
    }

    @Test
    fun samePathChangedContentIsNotMisreportedAsMove() {
        val before = WorkspaceInventory(
            workspaceId = "fixture",
            root = "",
            builtAt = 1,
            entries = listOf(WorkspaceInventoryEntry("a.md", 3, 1, "c".repeat(64))),
        )
        val after = WorkspaceInventory(
            workspaceId = "fixture",
            root = "",
            builtAt = 2,
            entries = listOf(WorkspaceInventoryEntry("a.md", 4, 2, "d".repeat(64))),
        )

        val delta = compareWorkspaceInventories(before, after)

        assertEquals(listOf("a.md"), delta.changed.map { it.path })
        assertTrue(delta.added.isEmpty())
        assertTrue(delta.removed.isEmpty())
        assertTrue(delta.movedOrRenamed.isEmpty())
    }
}
