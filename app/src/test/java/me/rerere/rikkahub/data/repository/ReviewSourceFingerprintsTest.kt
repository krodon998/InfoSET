package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test

class ReviewSourceFingerprintsTest {
    private val window = "12345678-1234-1234-1234-123456789abc"
    private val a = "$window#12345678-1234-1234-1234-123456789abd"
    private val b = "$window#12345678-1234-1234-1234-123456789abe"
    private val edges = setOf("CHAT" to a, "CHAT" to b)
    private val atom = MemoryAtom("atom", "library", "偏好蓝色星图", sourceKind = "CHAT",
        sourceRef = a, sourceExcerpt = "隐：「喜欢蓝色」\nAire：「蓝色星图」",
        createdAt = 1L, updatedAt = 1L)
    private fun proof(ref: String, text: String, speaker: String?, grant: String = "grant-v1") =
        ReviewSourceProof(EvidenceLine(ref, text, speaker, atomDigest(text)), grant, "clock")
    private val live = mapOf(a to proof(a, "我喜欢蓝色的界面", null), b to proof(b, "画蓝色星图", "Aire"))

    @Test fun requiresEveryCurrentOriginalAndEveryQuote() {
        val stamp = reviewSourceFingerprint(atom, edges, live)
        assertNotNull(stamp)
        assertNull(reviewSourceFingerprint(atom, edges, live - b))
        assertNull(reviewSourceFingerprint(atom, edges, live + (a to proof(a, "更喜欢红色", null))))
        assertNull(reviewSourceFingerprint(atom, edges, live + (b to proof(b, "蓝色星图", null))))
        assertNull(reviewSourceFingerprint(atom.copy(sourceExcerpt = "隐：「喜欢蓝色」"), edges, live))
        assertNull(reviewSourceFingerprint(atom, edges + ("MARKDOWN" to "file"), live))
        assertNull(reviewSourceFingerprint(atom, edges - ("CHAT" to a), live))
    }

    @Test fun editOutsideQuotationOrGrantChangeInvalidatesEvenIfQuoteRemains() {
        val stamp = reviewSourceFingerprint(atom, edges, live)
        assertNotEquals(stamp, reviewSourceFingerprint(atom, edges,
            live + (a to proof(a, "我喜欢蓝色的窗框", null))))
        assertNotEquals(stamp, reviewSourceFingerprint(atom, edges,
            live + (a to proof(a, "我喜欢蓝色的界面", null, "grant-v2"))))
        assertNotEquals(stamp, reviewSourceFingerprint(atom, edges,
            live + (a to live.getValue(a).copy(clock = "new"))))
    }

    @Test fun rawMultiSourceDisplayAndVerifiedCappedLineageKeepCanonicalHash() {
        val raw = atom.copy(sourceExcerpt = "喜欢蓝色\n蓝色星图")
        assertEquals(reviewSourceFingerprint(atom, edges, live), reviewSourceFingerprint(raw, edges, live))
        val common = "蓝色星图"
        val shared = mapOf(a to proof(a, common, null), b to proof(b, common, "Aire"))
        assertNotNull(reviewSourceFingerprint(atom.copy(sourceExcerpt = common), edges, shared))
        val longText = "甲".repeat(4800)
        val actual = mapOf(a to proof(a, longText, null), b to proof(b, "蓝色星图", "Aire"))
        val capped = atom.copy(sourceExcerpt = longText)
        assertNull(reviewSourceFingerprint(capped, edges, actual))
        val verified = reviewSourceFingerprint(capped, edges, actual, verifiedLineage = true)
        assertNotNull(verified)
        assertEquals(verified, reviewSourceFingerprint(
            atom.copy(sourceExcerpt = "$longText\n蓝色星图"), edges, actual))
        assertNull(reviewSourceFingerprint(capped, edges, actual - b, verifiedLineage = true))
        assertNull(reviewSourceFingerprint(capped.copy(sourceExcerpt = "伪造" + "乙".repeat(4800)),
            edges, actual, verifiedLineage = true))
    }

    @Test fun legacyUnresolvedReferencesAndTruncatedEvidenceDoNotAcquireConsent() {
        assertNotNull(reviewChatReference(a))
        assertNull(reviewChatReference("old-window#old-message"))
        assertNull(reviewChatReference("$a#extra"))
        assertNull(reviewSourceFingerprint(atom.copy(sourceRef = "old-window#old-message"),
            setOf("CHAT" to "old-window#old-message"), emptyMap()))
        assertNull(reviewSourceFingerprint(atom.copy(sourceExcerpt = "隐：「喜欢蓝色」\nAire：「蓝色"), edges, live))
        assertNotNull(reviewSourceFingerprint(atom.copy(sourceExcerpt = "喜欢蓝色"), setOf("CHAT" to a), live))
    }
}
