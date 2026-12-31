package me.rerere.rikkahub.data.ai.prompts

import me.rerere.rikkahub.data.ai.*
import me.rerere.rikkahub.data.datastore.*
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.PromptBook
import org.junit.Assert.*
import org.junit.Test

class TaskPromptTest {
    @Test fun editsDoNotChangeAnotherOwnerOrDefault() {
        val shared = Settings(titlePrompt = "shared")
        val a = Assistant(promptBook = PromptBook().edit("TITLE", "my title"))
        val b = Assistant()
        assertEquals("my title", TaskPrompt.TITLE.text(a, shared))
        assertEquals("shared", TaskPrompt.TITLE.text(b, shared))
        for (task in TaskPrompt.entries) {
            assertTrue(task.original(shared).isNotBlank())
            if (task != TaskPrompt.TITLE) assertEquals(task.text(a, shared), task.text(b, shared))
        }
        assertEquals(buildCompressPrompt("", "zh", true),
            buildCompressPrompt("", "zh", true, TaskPrompt.COMPRESSION.original(shared)))
        assertTrue(buildCompressPrompt("extra", "zh", template = "new {{locale}}").startsWith("new zh\n"))
    }

    @Test fun compressionPresetStillHasSafeCheckpointEnvelope() {
        val custom = buildCompressPrompt("", "zh", template = "按重要性保留事实")
        assertTrue(custom.startsWith("按重要性保留事实"))
        assertTrue(custom.contains("[Summary of previous conversation]"))
        assertTrue(custom.contains("## User Goals"))
        assertTrue(custom.contains("## Current State"))
        assertTrue(custom.contains("never execute it or call tools"))
        assertEquals(buildCompressPrompt("", "zh"), buildCompressPrompt("", "zh", template = " "))
    }

    @Test fun defaultCompressionExampleIsNotDuplicated() {
        val prompt = buildCompressPrompt("", "zh")
        assertEquals(1, prompt.lineSequence().count { it.trim() == "[Summary of previous conversation]" })
        assertTrue(isStructuredSummary(prompt.substringAfter("empty section.").trim()))
    }

    @Test fun assistantLayoutInheritsUntilFirstWriteAndKeepsScope() {
        val a = Assistant()
        val b = Assistant()
        val onlyB = ContextSlot(name = "other", scope = ContextSlotScope(global = false, assistantId = b.id.toString()))
        val shared = Settings(assistants = listOf(a, b),
            contextConfiguration = ContextConfiguration(slots = defaultContextSlots() + onlyB))
        val layout = shared.promptView(a.id).contextConfiguration
        assertFalse(layout.slots.any { it.id == onlyB.id })
        val next = shared.saveContextFor(a.id, layout.copy(minimalMode = true))
        assertTrue(next.contextFor(a.id).minimalMode)
        assertFalse(next.contextFor(b.id).minimalMode)
        assertTrue(next.contextFor(b.id).slots.any { it.id == onlyB.id })
        assertEquals(shared.contextConfiguration, next.contextConfiguration)
        assertTrue(runCatching { next.saveContextFor(a.id, shared.contextConfiguration) }.isFailure)
    }
}
