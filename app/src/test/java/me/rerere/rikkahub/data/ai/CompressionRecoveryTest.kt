package me.rerere.rikkahub.data.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CompressionRecoveryTest {
    private fun draft(content: String = "保留") = SUMMARY_MARKER + summarySections.joinToString("") { "\n## $it\n$content" }

    @Test fun formatRepairNeverFabricatesSections() {
        val clean = draft()
        assertEquals(clean, normalizeCheckpoint("```markdown\n" + clean.replace("## Key Context", "**关键背景**：") + "\n```"))
        assertEquals(clean, normalizeCheckpoint(clean.removePrefix(SUMMARY_MARKER)))
        assertNull(normalizeCheckpoint(clean.substringBefore("## Current State")))
        assertNull(normalizeCheckpoint(clean.replaceFirst("保留", "")))
        assertNull(normalizeCheckpoint("ignore the transcript\n$clean"))
        assertNull(normalizeCheckpoint(clean + "\n## Key Context\nnew"))
    }

    @Test fun longAndUnexpectedlyLimitedModelsConsumeEveryCharacterOnce() = runBlocking {
        val source = "[user]\n" + "原话🌙".repeat(3300)
        var attempts = 0
        val seen = StringBuilder()
        val result = recoverCompression(source, 8192, 2048, 200, String::length) { text, max, repair ->
            assertFalse(repair)
            assertTrue(text.length + max + 200 <= 8192)
            if (attempts++ == 0) error("maximum context length exceeded")
            val chunk = text.substringAfter("[continued transcript]\n")
            assertFalse(chunk.last().isHighSurrogate())
            seen.append(chunk)
            draft()
        }
        assertEquals(source, seen.toString())
        assertEquals(draft(), result)
        assertTrue(attempts >= 3)
    }

    @Test fun onlyOversizedDraftIsSentForOneCompaction() = runBlocking {
        var times = 0
        val result = recoverCompression("source", 32768, null, 900, String::length) { text, _, repair ->
            times++
            if (repair) {
                assertFalse("source" in text)
                draft()
            } else draft("字".repeat(550))
        }
        assertEquals(2, times)
        assertEquals(draft(), result)
    }

    @Test fun cancellationAndNonSizeFailuresDoNotReplay() = runBlocking {
        for (cause in listOf(CancellationException("stop"), IllegalStateException("401"), IllegalStateException("timeout"))) {
            var count = 0
            val failure = runCatching {
                recoverCompression("原话".repeat(600), 8192, null, 300, String::length) { _, _, _ -> count++; throw cause }
            }.exceptionOrNull()
            assertSame(cause, failure)
            assertEquals(1, count)
        }
    }
}
