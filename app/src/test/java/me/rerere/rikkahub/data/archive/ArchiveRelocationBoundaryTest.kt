package me.rerere.rikkahub.data.archive

import me.rerere.ai.ui.UIMessageAnnotation
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveRelocationBoundaryTest {
    private fun origin(id: String, parent: String? = null, children: List<String> = emptyList(),
                       source: String = "synthetic") = UIMessageAnnotation.ArchiveOrigin(
        source = source, sourceConversationId = "window", sourceNodeId = id,
        sourceMessageId = id, sourceParentNodeId = parent, sourceChildNodeIds = children,
        sourceOrder = 0, frontend = "fixture",
    )

    @Test fun parentOnlyCannotStrandChildEvenWhenOnlyChildDeclaresTheEdge() {
        val parent = origin("parent")
        val child = origin("child", parent = "parent")
        assertTrue(runCatching { requireArchiveRelocationClosed(listOf(parent), listOf(child)) }.isFailure)
        assertTrue(runCatching { requireArchiveRelocationClosed(listOf(child), listOf(parent)) }.isFailure)
        requireArchiveRelocationClosed(listOf(parent, child), emptyList())
    }

    @Test fun childListAloneAlsoPreventsSplittingAndSourcesDoNotCollide() {
        val parent = origin("parent", children = listOf("child"))
        val child = origin("child")
        assertTrue(runCatching { requireArchiveRelocationClosed(listOf(parent), listOf(child)) }.isFailure)
        assertTrue(runCatching { requireArchiveRelocationClosed(listOf(child), listOf(parent)) }.isFailure)
        requireArchiveRelocationClosed(listOf(parent), listOf(child.copy(source = "other-source")))
    }
}
