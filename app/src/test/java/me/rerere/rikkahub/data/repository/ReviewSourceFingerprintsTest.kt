package me.rerere.rikkahub.data.repository

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test

class ReviewSourceFingerprintsTest {
    private val window = "12345678-1234-1234-1234-123456789abc"
    private val a = "$window#12345678-1234-1234-1234-123456789abd"
    private val b = "$window#12345678-1234-1234-1234-123456789abe"
    private val edges = setOf("CHAT" to a, "CHAT" to b)
    private val atom = MemoryAtom("atom", "library", "隐喜欢蓝色星图", sourceKind = "CHAT",
        sourceRef = a, sourceExcerpt = "隐：「我喜欢蓝色星图」\nAire：「蓝色星图怎么样？」",
        createdAt = 1L, updatedAt = 1L)
    private fun proof(ref: String, text: String, speaker: String?, grant: String = "grant-v1") =
        ReviewSourceProof(EvidenceLine(ref, text, speaker, atomDigest(text)), grant, "clock")
    private val live = mapOf(a to proof(a, "我喜欢蓝色星图。今天看了图册。", null), b to proof(b, "蓝色星图怎么样？", "Aire"))

    @Test fun exactDuplicatesNeedActualSameAuthorAndAnUnambiguousFact() {
        val text = "我喜欢薄荷茶"
        val x = atom.copy(id = "x", statement = text, sourceRef = a, sourceExcerpt = "隐：「$text」",
            tags = listOf("偏好"))
        val y = x.copy(id = "y", sourceRef = b)
        fun attribution(ref: String, author: String, actual: String = text) =
            reviewClaimAttribution(x.copy(sourceRef = ref), setOf("CHAT" to ref),
                mapOf(ref to proof(ref, actual, null).copy(authorKey = author)))!!
        val same = mapOf(x.id to attribution(a, "USER"), y.id to attribution(b, "USER"))
        assertTrue(sameFact(x, y))
        assertTrue(verifiedSameFact(x, y, same))
        assertEquals(1, exactPairs(listOf(x, y), same).size)
        val different = same + (y.id to attribution(b, "ASSISTANT:uuid-two"))
        assertFalse(verifiedSameFact(x, y, different))
        assertTrue(exactPairs(listOf(x, y), different).isEmpty())
        val sameDisplayDifferentOwners = mapOf(x.id to attribution(a, "ASSISTANT:uuid-one"),
            y.id to attribution(b, "ASSISTANT:uuid-two"))
        assertFalse(sameVerifiedAuthor(listOf(x, y), sameDisplayDifferentOwners))
        assertTrue(exactPairs(listOf(x, y), emptyMap()).isEmpty())
        assertFalse(verifiedSameFact(x, y, same + (y.id to attribution(b, "USER", "我不喜欢薄荷茶"))))
        val episode = "我去公园散步"
        val ex = x.copy(statement = episode, tags = listOf("日常"))
        val ey = y.copy(statement = episode, tags = listOf("日常"))
        val episodes = mapOf(ex.id to reviewClaimAttribution(ex, setOf("CHAT" to a),
            mapOf(a to proof(a, episode, null).copy(authorKey = "USER")))!!,
            ey.id to reviewClaimAttribution(ey, setOf("CHAT" to b),
                mapOf(b to proof(b, episode, null).copy(authorKey = "USER")))!!)
        assertTrue(sameVerifiedAuthor(listOf(ex, ey), episodes))
        assertFalse(verifiedSameFact(ex, ey, episodes))
        // Repeated extraction of the very same message is distinguishable from a
        // new independent occurrence even when event dates were not captured.
        val sameOccurrence = ey.copy(sourceRef = a)
        val sameOccurrenceClaims = episodes + (ey.id to episodes.getValue(ex.id))
        assertTrue(verifiedSameFact(ex, sameOccurrence, sameOccurrenceClaims))
        val mixedProof = mapOf(a to proof(a, text, null).copy(authorKey = "USER"),
            b to proof(b, text, "Aire").copy(authorKey = "ASSISTANT:uuid-two"))
        assertNull(reviewClaimAttribution(x, edges, mixedProof))
    }

    @Test fun differentObservationDatesRequireCompleteTimelessSameAuthorProof() {
        fun preference(id: String, ref: String, text: String, date: Long?) = atom.copy(id = id,
            statement = text, sourceRef = ref, sourceExcerpt = "隐：「$text」", occurredAt = date,
            tags = listOf("偏好"), topic = "偏好")
        fun claims(x: MemoryAtom, y: MemoryAtom) = listOf(x,y).associate { row ->
            val ref = requireNotNull(row.sourceRef)
            row.id to requireNotNull(reviewClaimAttribution(row, setOf("CHAT" to ref),
                mapOf(ref to proof(ref, row.statement, null).copy(authorKey = "USER"))))
        }
        val x = preference("x", a, "我喜欢薄荷绿书签", 100L)
        for (date in listOf(null, 86_400_100L)) {
            val y = preference("y", b, "我喜欢薄荷绿书签", date)
            val actual = claims(x,y)
            assertFalse(sameFact(x,y))
            assertTrue(verifiedSameFact(x,y,actual))
            assertEquals(1, exactPairs(listOf(x,y),actual).size)
            assertEquals(1, executableCrossPairs(listOf(x,y), mapOf(x.id to setOf("A"), y.id to setOf("B")), actual).size)
            assertFalse(verifiedSameFact(x,y,actual + (y.id to actual.getValue(y.id).copy(authorKey="OTHER"))))
            assertFalse(verifiedSameFact(x,y,actual + (y.id to actual.getValue(y.id).copy(timelessFacts=false))))
        }
        val past = preference("x", a, "以前我喜欢薄荷绿书签", 100L)
        val later = preference("y", b, "现在我喜欢薄荷绿书签", 86_400_100L)
        assertFalse(verifiedSameFact(past,later,claims(past,later)))
        val episodeA = preference("x", a, "我喜欢薄荷绿书签", 100L).copy(event="书店购物")
        val episodeB = episodeA.copy(id="y",sourceRef=b,occurredAt=86_400_100L)
        assertFalse(verifiedSameFact(episodeA,episodeB,claims(episodeA,episodeB)))
    }

    @Test fun requiresEveryCurrentOriginalAndEveryQuote() {
        val stamp = reviewSourceFingerprint(atom, edges, live)
        assertNotNull(stamp)
        assertNull(reviewSourceFingerprint(atom, edges, live - b))
        assertNull(reviewSourceFingerprint(atom, edges, live + (a to proof(a, "更喜欢红色", null))))
        assertNull(reviewSourceFingerprint(atom, edges, live + (b to proof(b, "蓝色星图怎么样？", null))))
        assertNull(reviewSourceFingerprint(atom.copy(sourceExcerpt = "隐：「我喜欢蓝色星图」"), edges, live))
        assertNull(reviewSourceFingerprint(atom, edges + ("MARKDOWN" to "file"), live))
        assertNull(reviewSourceFingerprint(atom, edges - ("CHAT" to a), live))
    }

    @Test fun oldExcerptCannotReauthorizeWhenItsContextNowDeniesOrAttributesTheClaim() {
        val fact = atom.copy(statement = "喜欢蓝色", sourceExcerpt = "喜欢蓝色")
        val single = setOf("CHAT" to a)
        assertNotNull(reviewSourceFingerprint(fact, single, mapOf(a to proof(a, "我喜欢蓝色", null).copy(authorKey = "USER"))))
        assertNull(reviewSourceFingerprint(fact, single, mapOf(a to proof(a, "我不喜欢蓝色", null))))
        assertNull(reviewSourceFingerprint(fact.copy(sourceExcerpt = "隐：「喜欢蓝色」"), single,
            mapOf(a to proof(a, "她表示喜欢蓝色", null))))
    }

    @Test fun editOutsideQuotationOrGrantChangeInvalidatesEvenIfQuoteRemains() {
        val stamp = reviewSourceFingerprint(atom, edges, live)
        assertNotEquals(stamp, reviewSourceFingerprint(atom, edges,
            live + (a to proof(a, "我喜欢蓝色星图。昨天看了图册。", null))))
        assertNotEquals(stamp, reviewSourceFingerprint(atom, edges,
            live + (a to proof(a, "我喜欢蓝色星图。今天看了图册。", null, "grant-v2"))))
        assertNotEquals(stamp, reviewSourceFingerprint(atom, edges,
            live + (a to live.getValue(a).copy(clock = "new"))))
    }

    @Test fun rawMultiSourceDisplayAndVerifiedCappedLineageKeepCanonicalHash() {
        val raw = atom.copy(sourceExcerpt = "我喜欢蓝色星图\n蓝色星图怎么样？")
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
        assertNull(reviewSourceFingerprint(atom.copy(sourceExcerpt = "隐：「我喜欢蓝色星图」\nAire：「蓝色"), edges, live))
        assertNotNull(reviewSourceFingerprint(atom.copy(sourceExcerpt = "我喜欢蓝色星图"), setOf("CHAT" to a), live))
    }

    @Test fun clippedLegacyPointersCanLocateButNeverBecomeAutomaticFactProofs() {
        val stale = atom.copy(statement = "偏好蓝色星图", sourceExcerpt = "隐：「喜欢蓝色」\nAire：「蓝色星图」")
        val originals = mapOf(a to proof(a, "我喜欢蓝色的界面", null), b to proof(b, "画蓝色星图", "Aire"))
        assertNull(reviewSourceFingerprint(stale, edges, originals))
        val locator = reviewSourceLocatorFingerprint(stale, edges, originals)
        assertNotNull(locator)
        assertNotEquals(locator, reviewSourceLocatorFingerprint(stale, edges,
            originals + (a to proof(a, "我喜欢蓝色的窗框", null))))
        assertNull(reviewSourceLocatorFingerprint(stale, edges, originals - b))
        assertNull(reviewSourceLocatorFingerprint(stale, edges, originals + (b to proof(b, "画蓝色星图", null))))
        val tea = atom.copy(statement = "我喜欢红茶", sourceExcerpt = "隐：「我喜欢红茶」")
        val teaSource = mapOf(a to proof(a,"我喜欢红茶色的头发",null).copy(authorKey = "USER"))
        assertNotNull(reviewSourceLocatorFingerprint(tea, setOf("CHAT" to a), teaSource))
        assertNull(reviewSourceFingerprint(tea, setOf("CHAT" to a), teaSource))
        assertFalse(reviewClaimAttribution(tea, setOf("CHAT" to a), teaSource)!!.schemaGrounded)
        val repaired = tea.copy(statement = "隐喜欢红茶色的头发")
        val complete = mutableListOf<String>()
        val recovered = reviewSourceFingerprint(repaired, setOf("CHAT" to a), teaSource, onRecovered = { complete.add(it) })
        assertNotNull("complete current source independently proves the entire existing atom", recovered)
        assertEquals(listOf("隐：「我喜欢红茶色的头发」"), complete)
        val galaxy = MemoryGalaxy("g", "library", "偏好", null, null, "user", 1, 1, setOf(repaired.id))
        val wire = mapOf(repaired.id to complete.single())
        val json = galaxyAuditInput(galaxy, emptyList(), listOf(repaired), "", wire)
        assertEquals(complete.single(), json.getValue("stars").jsonArray.single().jsonObject.getValue("quotes").jsonPrimitive.content)
        assertEquals("隐：「我喜欢红茶」", repaired.sourceExcerpt) // no database/display rewrite
        assertTrue(reviewPageDemand(repaired, complete.single()).legacyMaterial > reviewPageDemand(repaired).legacyMaterial)
        val longProof = "原".repeat(13_000) + "我不喜欢红茶"
        assertEquals(longProof, galaxyAuditInput(galaxy, emptyList(), listOf(repaired), "", mapOf(repaired.id to longProof))
            .getValue("stars").jsonArray.single().jsonObject.getValue("quotes").jsonPrimitive.content)
        assertFalse(ReviewPageBudget.legacy().fits(reviewPageDemand(repaired, longProof)))
        val neverProjected = mutableListOf<String>()
        assertNull(reviewSourceFingerprint(tea, setOf("CHAT" to a), teaSource, onRecovered = { neverProjected.add(it) }))
        assertTrue(neverProjected.isEmpty())
        val changed = mapOf(a to proof(a, "我不喜欢红茶色的头发", null).copy(authorKey = "USER"))
        assertNull(reviewSourceFingerprint(repaired, setOf("CHAT" to a), changed, onRecovered = { neverProjected.add(it) }))
        assertTrue(neverProjected.isEmpty())
        assertNotEquals(recovered, reviewSourceLocatorFingerprint(repaired, setOf("CHAT" to a), teaSource))
        assertNull(reviewSourceFingerprint(repaired, setOf("CHAT" to a), teaSource.mapValues { (_, p) -> p.copy(authorKey = null) }))
        val sameSpeaker = originals.mapValues { (_, p) -> p.copy(authorKey = "USER") }
        assertNull("lexical overlap alone still cannot establish a stitched fact", reviewSourceFingerprint(stale, edges, sameSpeaker))
        for (text in listOf("我不喜欢红茶", "朋友问我喜欢红茶还是咖啡", "我喜欢红茶吗？", "我喜欢红茶。现在不喜欢了。"))
            assertNull(text, reviewSourceLocatorFingerprint(tea, setOf("CHAT" to a), mapOf(a to proof(a,text,null))))
        val strict = reviewSourceFingerprint(atom, edges, live)
        assertNotNull(strict)
        assertNotEquals(strict, reviewSourceLocatorFingerprint(atom, edges, live))
    }
}
