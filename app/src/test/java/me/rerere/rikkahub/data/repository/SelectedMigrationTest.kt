package me.rerere.rikkahub.data.repository

import org.junit.Assert.*
import org.junit.Test

class SelectedMigrationTest {
    @Test fun folderBoundaryAndSelectionSurviveMoreThanOnePage() {
        val letters = (1..612).map { SourceTreeEntry("letters/2026/$it.md", "b$it") }
        val tree = letters + SourceTreeEntry("letters-old/work.md", "other") + SourceTreeEntry("root.md", "root")
        val root = sourceFolder(tree, "")
        assertEquals(listOf("letters", "letters-old"), root.folders)
        assertEquals("root.md", root.files.single().path)
        assertEquals(612, sourceFolder(tree, "letters/2026").files.size)
        val paths = root.descendants.getValue("letters").map { it.path }
        val selected = selectPaths(emptySet(), paths)
        assertEquals(612, selected.size)
        assertFalse("letters-old/work.md" in selected)
        assertEquals(611, selectPaths(selected, paths.take(1)).size)
        assertTrue(selectPaths(selected, paths).isEmpty())
    }

    @Test fun resumingPinsTheScopeAndEachSelectedBlob() {
        val binding = SourceBinding("a", "repo", "main", "scope")
        val plan = SelectedMigration("op", "a", "repo", "scope", "ref",
            listOf(MigrationChoice("p", "1", null), MigrationChoice("q", "2", "mailbox")))
        val rows = plan.items.map { SourceTreeEntry(it.path, it.blob) }
        plan.validate(binding, rows)
        assertTrue(runCatching { plan.validate(binding.copy(pathPrefix = null), rows) }.isFailure)
        assertTrue(runCatching { plan.validate(binding, rows.drop(1)) }.isFailure)
        assertTrue(runCatching { plan.validate(binding, rows + rows[1].copy(blobSha = "changed")) }.isFailure)
        val cursor = MigrationCursor("op").advance(plan, 0)
        assertEquals(1, cursor.completed)
        assertTrue(runCatching { cursor.advance(plan, 0) }.isFailure)
        assertTrue(runCatching { cursor.advance(plan.copy(operationId = "other"), 1) }.isFailure)
    }
}
