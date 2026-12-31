package me.rerere.rikkahub.ui.software

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule

internal fun ComposeTestRule.assertGalaxyOverview(galaxies: Int) {
    fun target(kind: String) = SemanticsMatcher("Sky target $kind") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("memory.universe.semantic.$kind/") == true
    }
    waitUntil(25_000) { onAllNodes(target("galaxy")).fetchSemanticsNodes().size == galaxies }
    onNode(target("atom")).assertDoesNotExist()
    onNode(hasTestTag("memory.universe.footer")).assertDoesNotExist()
    onNode(hasText("漂流", substring = true)).assertDoesNotExist()
}
