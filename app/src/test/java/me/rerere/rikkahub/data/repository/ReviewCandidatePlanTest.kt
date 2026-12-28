package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.ai.MAX_ATOM_EVIDENCE
import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewCandidatePlanTest {
    private fun atom(id: String, statement: String = id, topic: String? = null,
                     tags: List<String> = emptyList(), time: Long? = null,
                     event: String? = null, relations: List<String> = emptyList(),
                     excerpt: String? = null, library: String = "local") =
        MemoryAtom(id = id, memoryId = library, statement = statement, topic = topic,
            tags = tags, occurredAt = time, event = event, relations = relations,
            sourceKind = "CHAT", sourceRef = "fixture-$id", sourceExcerpt = excerpt,
            createdAt = 0L, updatedAt = 1L)

    @Test fun complementaryDistantReadingPreferencesReachTheSamePage() {
        val old = atom("past", "以前阅读时喜欢纸质书和中文小说", "阅读习惯", listOf("偏好"), 11)
        val recent = atom("present", "现在阅读改用平板看英文小说", "阅读习惯", listOf("长期偏好"), 99)
        val others = (0 until 34).map { atom("noise-$it", "z$it", tags = listOf("日常")) }
        val selected = listOf(old) + others + recent
        val pages = reviewCandidatePages(selected)
        assertTrue(pages.any { it.containsAll(listOf("past", "present")) })
        assertEquals(selected.map { it.id }.toSet(), pages.flatten().toSet())
        assertEquals(selected.size, pages.flatten().size)
        // Retrieval has NOT made distinct mentions identical facts.
        assertFalse(sameFact(old, recent))
    }

    @Test fun genericTagsAloneDoNotLinkUnrelatedEvents() {
        val a = atom("meeting", "签订合同", tags = listOf("生活", "记录"), time = 1, event = "签约")
        val b = atom("journey", "抵达车站", tags = listOf("生活", "记录"), time = 2, event = "乘车")
        val fillers = (0 until 33).map { atom("f-$it", "x$it", tags = listOf("生活")) }
        assertFalse(candidateRetrievalKeys(a).any { it in candidateRetrievalKeys(b) })
        assertFalse(reviewCandidatePages(listOf(a) + fillers + b).any { it.containsAll(listOf(a.id, b.id)) })
        assertFalse(sameFact(a, b))
    }

    @Test fun localCrossFieldTextAndDirectedRelationFindFarAwayCandidates() {
        val a = atom("reading", "阅读偏好是小字号", topic = "电子书")
        val b = atom("new", "改用电子书看小说")
        val c = atom("relation", "食堂晚餐")
        val d = atom("target", "图书馆座位", relations = listOf(c.id, "outside"))
        val fillers = (0 until 40).map { atom("f-$it", "z$it") }
        val pages = reviewCandidatePages(listOf(a, c) + fillers + listOf(b, d))
        assertTrue(pages.any { it.containsAll(listOf(a.id, b.id)) })
        assertTrue(pages.any { it.containsAll(listOf(c.id, d.id)) })
        assertFalse(pages.flatten().contains("outside"))
    }

    @Test fun budgetAndLargeThemeNeverDropAnySelectedId() {
        val selected = (0 until 103).map {
            atom("a$it", "read " + "q".repeat(920), topic = "reading",
                excerpt = "e".repeat(MAX_ATOM_EVIDENCE + 100))
        }
        val pages = reviewCandidatePages(selected + selected.first())
        val byId = selected.associateBy { it.id }
        assertEquals(selected.map { it.id }.toSet(), pages.flatten().toSet())
        assertEquals(selected.size, pages.flatten().size)
        assertTrue(pages.all { page ->
            page.isNotEmpty() && page.size <= 16 &&
                page.sumOf { id -> byId.getValue(id).let {
                    minOf(900, it.statement.length) +
                        minOf(MAX_ATOM_EVIDENCE, it.sourceExcerpt.orEmpty().length) + 640
                } } <= 12500
        })
        assertEquals(pages, reviewCandidatePages(selected))
        assertTrue(candidateRetrievalKeys(selected.first()).any { it in candidateRetrievalKeys(selected.last()) })
    }

    @Test fun frozenIncrementalSelectionAndSemanticNeighboursStayWithinScope() {
        val first = atom("changed", "读英文")
        val peer = atom("peer", "英语共读")
        val crossLibrary = atom("cross", "图书馆借阅", library = "other")
        val fillers = (0 until 20).map { atom("noise$it", "z$it") }
        val selected = listOf(first) + fillers + listOf(peer, crossLibrary)
        val neighbours = mapOf(first.id to listOf("not-selected", crossLibrary.id, peer.id, peer.id))
        val pages = reviewCandidatePages(selected, neighbours)
        assertTrue(pages.any { it.containsAll(listOf(first.id, peer.id)) })
        assertFalse(pages.flatten().contains("not-selected"))
        assertEquals(selected.map { it.id }.toSet(), pages.flatten().toSet())
        assertEquals(selected.size, pages.flatten().size)
        assertEquals(listOf(listOf(first.id)), reviewCandidatePages(listOf(first), neighbours))
        val reverseOnly = mapOf(peer.id to listOf(first.id))
        assertTrue(reviewCandidatePages(selected, reverseOnly).any { it.containsAll(listOf(first.id, peer.id)) })
    }

    @Test fun unrelatedOrderAndEmptyInputAreStable() {
        val selected = (0 until 40).map { atom("id$it", "z$it") }
        assertTrue(reviewCandidatePages(emptyList()).isEmpty())
        assertEquals(selected.map { it.id }, reviewCandidatePages(selected).flatten())
        assertEquals(listOf(16, 16, 8), reviewCandidatePages(selected).map { it.size })
    }
}
