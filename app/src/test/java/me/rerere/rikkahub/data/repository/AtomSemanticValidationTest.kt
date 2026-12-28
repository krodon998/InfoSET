package me.rerere.rikkahub.data.repository

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class AtomSemanticValidationTest {
    private val natural = "以后碰头前咱俩先确认地点吧"
    private val duplicateQuote = "我喜欢山茶，我打算周五去青岛"
    private val unknown = "我把旧蓝色杯子放回橱柜了"
    private val lines = mapOf(
        0 to EvidenceLine("w#a", natural, null, "stamp-a"),
        1 to EvidenceLine("w#b", duplicateQuote, null, "stamp-b"),
        2 to EvidenceLine("w#c", unknown, null, "stamp-c"))
    private val body = """{"summary":"","quotes":[
        {"n":0,"quote":"$natural","interpretation":"隐希望两人见面前先确认地点","topic":"约定","confidence":0.99},
        {"n":1,"quote":"$duplicateQuote","interpretation":"隐喜欢山茶","topic":"偏好","confidence":0.99},
        {"n":1,"quote":"$duplicateQuote","interpretation":"隐打算周五去青岛","topic":"计划","confidence":0.99},
        {"n":2,"quote":"$unknown","interpretation":"隐把旧杯子送给朋友","topic":"共同经历","confidence":0.99}]}"""
    @Test fun sameFullQuoteKeepsDistinctFactsAndOnlyValidatedNaturalMeaningIsAutomatic() {
        val primary = parseWindowDigest(body, lines.mapValues { it.value.text })
        assertEquals(4, primary.entries.size)
        assertEquals(2, primary.evidenceEntries(1).size)
        val plan = primary.semanticPlan(lines)
        assertTrue(plan.entries.any { it.n == 0 })
        val answer = buildJsonObject { put("checks", buildJsonArray {
            plan.entries.forEachIndexed { i, e -> add(buildJsonObject {
                put("id", i); put("supported", e.n != 2); put("subject", true); put("polarity", true)
                put("time", true); put("conditions", true); put("independent", true)
            }) }
        }) }.toString()
        val verified = plan.accept(answer)
        val receipt = AtomSemanticReceipt("token", "basis", "", primary.entries, verified)
        val roundtrip = Json.decodeFromString(AtomSemanticReceipt.serializer(),
            Json.encodeToString(AtomSemanticReceipt.serializer(), receipt))
        val rows = pageCandidates(AtomizationPlan(emptyList()), lines, roundtrip.digest(), true, "")
        assertEquals(4, rows.size)
        assertEquals(4, rows.map { it.proposalKey() }.distinct().size)
        assertTrue(rows.any { it.fact == "隐希望两人见面前先确认地点" && it.validLocalInterpretation() })
        assertEquals(setOf("隐喜欢山茶", "隐打算周五去青岛"),
            rows.filter { it.source == "w#b" && !it.needsInterpretation }.map { it.fact }.toSet())
        assertTrue(rows.single { it.source == "w#c" }.needsInterpretation)
        assertFalse(rows.single { it.source == "w#c" }.validLocalInterpretation())
    }
    @Test fun knownPrimaryResponseNeverGetsClearedForRetryAndCorrectionsDoNotDisappear() {
        val primary = parseWindowDigest(body, lines.mapValues { it.value.text })
        val receipt = AtomSemanticReceipt("token", "basis", "", primary.entries, checking = true)
        val saved = AtomCursor(paused = true, extractionDispatch = AtomDispatchFence("token", "basis"), semanticReceipt = receipt)
        val resumed = saved.confirmExtractionRetry()
        assertNotNull(resumed.extractionDispatch)
        assertEquals(primary.entries, resumed.semanticReceipt?.entries)
        assertTrue(resumed.semanticReceipt?.checkIncomplete == true)
        assertFalse(resumed.paused)
        val correction = AtomCandidate("update", "我不喜欢红茶", "w#correction",
            target = "old", confidence = .45, conflict = true, interpretation = "隐不喜欢红茶", stamp = "correct")
        assertEquals(listOf(correction), candidatesForReview(listOf(correction), emptyList(), 0))
    }
    @Test fun verifierCannotApproveWrongNumberOrPartialMalformedResponse() {
        assertNull(semanticInterpretationSafe("隐明天买两本书", "我以前买过一本书", emptyList(), "隐"))
        assertNull(semanticInterpretationSafe("Aire喜欢杯子", "我把蓝杯子收好", emptyList(), "隐"))
        val plan = parseWindowDigest(body, lines.mapValues { it.value.text }).semanticPlan(lines)
        assertThrows(IllegalArgumentException::class.java) { plan.accept("""{"checks":[]}""") }
    }
}
