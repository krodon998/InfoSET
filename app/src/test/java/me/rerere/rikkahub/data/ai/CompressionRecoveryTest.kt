package me.rerere.rikkahub.data.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CompressionRecoveryTest {
    private fun draft(content: String = "保留") = SUMMARY_MARKER + summarySections.joinToString("") { "\n## $it\n$content" }

    @Test fun ambiguousProviderOutcomeNeverAutomaticallyReplaysSource() = runBlocking {
        val failures = listOf(
            java.net.SocketTimeoutException("timed out"),
            java.io.IOException("connection reset"),
            IllegalStateException("message is null"),
            IllegalArgumentException("invalid JSON HTTP 400"),
            Exception("Failed to get response: 503 context_length_exceeded"),
            Exception("Failed to get response: 408 request timeout"),
            Exception("Failed to get response: 409 conflict"),
        )
        for (error in failures) {
            assertTrue(compressionDispatchAmbiguous(error))
            var calls = 0
            val failure = runCatching {
                recoverCompression("source".repeat(1000), 32768, 2048, 400, String::length) { _, _, _ ->
                    calls++
                    throw CompressionUnknownDispatchException(compressionProviderFailureDetail(error))
                }
            }.exceptionOrNull()
            assertEquals(1, calls)
            assertTrue(failure is CompressionUnknownDispatchException)
        }
    }

    @Test fun explicitTransportRejectionsRemainEligibleForKnownRecovery() {
        for (status in listOf(400, 401, 402, 403, 404, 413, 422, 429)) {
            assertFalse(compressionDispatchAmbiguous(Exception("Failed to get response: $status rejection")))
            assertFalse(compressionDispatchAmbiguous(java.io.IOException("Provider request failed ($status)")))
        }
        assertTrue(compressionDispatchAmbiguous(Exception("remote body: status code 413")))
    }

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
            assertEquals(CompressionPass.SUMMARY, repair)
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
            if (repair == CompressionPass.COMPACT) {
                assertFalse("source" in text)
                draft()
            } else draft("字".repeat(550))
        }
        assertEquals(2, times)
        assertEquals(draft(), result)
    }

    @Test fun malformedOutputGetsOneExactEvidenceRetry() = runBlocking {
        val source = "事实和未完成任务"
        val passes = mutableListOf<CompressionPass>()
        val result = recoverCompression(source, 8192, 2048, 400, String::length) { input, _, pass ->
            assertEquals(source, input)
            passes.add(pass)
            if (pass == CompressionPass.SUMMARY) draft().substringBefore("## Current State")
            else draft()
        }
        assertEquals(listOf(CompressionPass.SUMMARY, CompressionPass.FORMAT_RETRY), passes)
        assertEquals(draft(), result)
    }

    @Test fun truncatedProviderOutputAndRepeatedMalformedRepliesNeverCommit() = runBlocking {
        var count = 0
        val failure = runCatching {
            recoverCompression("source", 8192, 2048, 400, String::length) { _, _, pass ->
                count++
                if (pass == CompressionPass.SUMMARY) throw CompressionOutputInterrupted()
                draft().substringBefore("## Current State")
            }
        }.exceptionOrNull()
        assertEquals(3, count)
        assertEquals("compression_invalid_format", failure?.message)
        assertTrue(compressionOutputInterrupted("MAX_TOKENS"))
        assertFalse(compressionOutputInterrupted("content_filter"))
    }

    @Test fun outputTruncationSplitsUncommittedEvidenceWithoutDroppingCharacters() = runBlocking {
        val source = "原话".repeat(4200)
        val seen = StringBuilder()
        var failures = 0
        val result = recoverCompression(source, 8192, 2048, 200, String::length) { input, cap, pass ->
            assertEquals(2048, cap)
            val chunk = input.substringAfter("[continued transcript]\n")
            if (chunk.length > 3000) {
                failures++
                throw CompressionOutputInterrupted()
            }
            assertEquals(CompressionPass.OUTPUT_RETRY, pass)
            seen.append(chunk)
            draft()
        }
        assertTrue(failures > 0)
        assertEquals(source, seen.toString())
        assertEquals(draft(), result)
    }

    @Test fun onlyKnownHigherCeilingCanIncreaseOutputAfterTruncation() = runBlocking {
        val caps = mutableListOf<Int>()
        val result = recoverCompression("source", 65536, 12000, 500, String::length) { input, cap, pass ->
            caps.add(cap)
            assertEquals("source", input)
            if (pass == CompressionPass.SUMMARY) throw CompressionOutputInterrupted()
            assertEquals(CompressionPass.OUTPUT_RETRY, pass)
            draft()
        }
        assertEquals(listOf(8192, 12000), caps)
        assertEquals(draft(), result)
        val unknown = mutableListOf<Int>()
        val failure = runCatching {
            recoverCompression("source", 65536, null, 500, String::length) { _, cap, _ ->
                unknown.add(cap)
                throw CompressionOutputInterrupted()
            }
        }.exceptionOrNull()
        assertTrue(failure is CompressionOutputInterrupted)
        assertEquals(listOf(8192, 8192), unknown)
    }

    @Test fun explicitOutputAllowanceUsesActualProviderCeilingWithoutUnboundedGrowth() = runBlocking {
        val caps = mutableListOf<Int>()
        val result = recoverCompression("source", 65_536, 16_000, 500, String::length,
            requestedOutputLimit = 12_000, summaryTargetTokens = 512) { _, cap, _ ->
            caps.add(cap)
            if (caps.size == 1) throw CompressionOutputInterrupted()
            draft()
        }
        assertEquals(listOf(12_000, 12_000), caps)
        assertEquals(draft(), result)
        val providerBound = recoverCompression("source", 65_536, 4_096, 500, String::length,
            requestedOutputLimit = 12_000) { _, cap, _ ->
            assertEquals(4_096, cap)
            draft()
        }
        assertEquals(draft(), providerBound)
    }

    @Test fun incompleteAndMissingReceiptsDoNotMasqueradeAsFinished() {
        assertTrue(compressionOutputInterrupted("incomplete:max_output_tokens"))
        assertTrue(compressionOutputInterrupted(null, 8192, 8192))
        assertFalse(compressionOutputInterrupted("stop", 8192, 8192))
        assertTrue(compressionUnsuccessfulFinish("incomplete:content_filter"))
        assertEquals("finish=unknown usage=unknown", compressionReceiptDiagnostic("private body", null))
        assertEquals("finish=missing usage=unknown", compressionReceiptDiagnostic(null, null))
    }

    @Test fun providerDiagnosticsDoNotPersistEchoedSecrets() {
        val secret = "DO_NOT_STORE_sample_bearer"
        val detail = compressionProviderFailureDetail(IllegalStateException(
            "Failed to get response: 400 context_length_exceeded $secret"
        ))
        assertTrue(detail.contains("HTTP 400"))
        assertTrue(compressionContextRejected(detail))
        assertFalse(detail.contains(secret))
        assertTrue(compressionProviderFailureDetail(IllegalStateException("Failed to get response: 401 $secret"))
            .contains("HTTP 401"))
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
