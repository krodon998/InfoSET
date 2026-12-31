package me.rerere.rikkahub.ui.pages.software.universe.events

import me.rerere.rikkahub.data.memory.universe.events.UniverseEventKind
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhenomenaReadModelTest {
    @Test
    fun cometPayloadBecomesHumanFactsAndTraceRoute() {
        val item = PhenomenaReadModel.present(
            event(
                kind = UniverseEventKind.COMET,
                sourceKind = "TRACE",
                payload = """{"query":"成都","mode":"PASSIVE_SURFACE","sourceTime":123} """.trim(),
            ),
            atomLabels = mapOf("atom" to "回成都的记忆"),
        )

        assertEquals("彗星回归", item.kindLabel)
        assertEquals("回成都的记忆", item.subjectLabel)
        assertTrue(item.summary.contains("成都"))
        assertTrue(item.facts.any { it.contains("浮现") })
        assertEquals(PhenomenaSourceKind.TRACE, item.route.sourceKind)
        assertEquals("source", item.route.sourceId)
    }

    @Test
    fun atomAndAuditPayloadsStayHumanReadable() {
        val ignite =
            PhenomenaReadModel.present(
                event(
                    kind = UniverseEventKind.IGNITE,
                    sourceKind = "ATOM",
                    payload = """{"creatorType":"MARKDOWN","sourceKind":"MARKDOWN","sourceRef":"markdown:notes.md","createdAt":123}""",
                )
            )
        val merge =
            PhenomenaReadModel.present(
                event(
                    kind = UniverseEventKind.ATOM_MERGE,
                    sourceKind = "AUDIT",
                    payload = """{"relatedAtomIds":["a","b"],"actorId":"user:self","executionSource":"MEMORY_UNIVERSE_UI"}""",
                )
            )

        assertTrue(ignite.facts.any { it.contains("Markdown") })
        assertTrue(ignite.facts.any { it.contains("创建时间") })
        assertEquals(PhenomenaSourceKind.ATOM, ignite.route.sourceKind)
        assertTrue(merge.facts.any { it.contains("执行者") })
        assertTrue(merge.facts.any { it.contains("MEMORY_UNIVERSE_UI") })
        assertEquals(PhenomenaSourceKind.AUDIT, merge.route.sourceKind)
    }

    @Test
    fun malformedPayloadFallsBackWithoutCrashing() {
        val item = PhenomenaReadModel.present(event(UniverseEventKind.LENS, payload = "not-json"))

        assertEquals("引力透镜", item.kindLabel)
        assertTrue(item.summary.isNotBlank())
        assertEquals(listOf("source id · source", "event id · event"), item.technicalFacts)
    }

    @Test
    fun sourceKindsRouteToExistingInspectorFacts() {
        val expected = mapOf(
            "CHANGE" to PhenomenaSourceKind.CHANGE,
            "TRACE" to PhenomenaSourceKind.TRACE,
            "AUDIT" to PhenomenaSourceKind.AUDIT,
            "ATOM" to PhenomenaSourceKind.ATOM,
        )
        expected.forEach { (source, kind) ->
            assertEquals(kind, PhenomenaReadModel.present(event(sourceKind = source)).route.sourceKind)
        }
    }

    private fun event(
        kind: UniverseEventKind = UniverseEventKind.IGNITE,
        sourceKind: String = "ATOM",
        payload: String = "{}",
    ) = UniverseEvent(
        id = "event",
        kind = kind.name,
        subjectKind = "ATOM",
        subjectId = "atom",
        relatedIdsJson = "[]",
        occurredAt = 1L,
        sourceKind = sourceKind,
        sourceId = "source",
        intensity = .5,
        payloadJson = payload,
        seenAt = null,
    )
}
