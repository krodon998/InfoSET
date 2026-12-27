package me.rerere.rikkahub.ui.software

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import me.rerere.rikkahub.ui.pages.software.visual.AtelierFloor
import me.rerere.rikkahub.ui.pages.software.visual.HabitatObjectUi
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import me.rerere.rikkahub.ui.pages.software.visual.TraceUi
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HabitatWorkbenchObjectTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun deskObjectsOpenTheirOwnSourceInsteadOfTasksOrAdjacentTrace() {
        val opens = mutableListOf<String>()
        val objects = listOf("a", "b").mapIndexed { slot, id ->
            HabitatObjectUi(id, "物件 $id", "NOTE", slot, 0, containerKey = "WORKBENCH")
        }
        val trace = TraceUi("entry", "活动记录", "活动", 1L, false)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                InfosetVisualTheme(night = false) {
                    Box(Modifier.width(320.dp)) {
                        AtelierFloor(listOf(trace), emptyList(),
                            { opens.add(it) }, {}, tasks = { opens.add("tasks") },
                            benchObjects = objects, onObject = { opens.add(it.id) })
                    }
                }
            }
        }
        objects.forEach {
            compose.onNodeWithTag("habitat.workbench." + it.id).performTouchInput { click() }
        }
        compose.onNodeWithTag("software.habitat.paper.0").performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf("a", "b", "entry"), opens) }
    }
}
