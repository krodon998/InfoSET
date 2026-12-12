package me.rerere.rikkahub.ui.software

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag

internal fun hasUniverseOverviewCounts(galaxies: Int, drifting: Int): SemanticsMatcher {
    // The V2 readout can also report hidden labels once the camera settles.
    val pattern = Regex("""$galaxies\s*个星系\s*·\s*漂流\s*$drifting(?:\s*·\s*\d+\s*个名称已收起)?""")
    val counts = SemanticsMatcher("Overview with $galaxies galaxies and $drifting drifting atoms") { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.any { pattern.matches(it.text) } == true
    }
    return hasTestTag("memory.universe.footer") and counts
}
