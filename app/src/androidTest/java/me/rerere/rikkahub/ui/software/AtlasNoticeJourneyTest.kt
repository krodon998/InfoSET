package me.rerere.rikkahub.ui.software

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlin.time.Duration
import me.rerere.rikkahub.ui.components.ui.GlassNotice
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import me.rerere.rikkahub.ui.components.ui.noticeLens
import me.rerere.ui.toast.Toaster
import me.rerere.ui.toast.ToasterState
import me.rerere.ui.toast.rememberToasterState
import org.junit.Rule
import org.junit.Test

class AtlasNoticeJourneyTest {
    @get:Rule val compose = createComposeRule()

    @Test fun contrastAndQueue() {
        var dark by mutableStateOf(false)
        val state = SnackbarHostState()
        var result: SnackbarResult? = null
        lateinit var toasterState: ToasterState
        compose.setContent {
            CompositionLocalProvider(LocalDarkMode provides dark) {
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                val front = rememberHazeState()
                val queue = rememberToasterState()
                SideEffect { toasterState = queue }
                val colors = MaterialTheme.colorScheme
                Box(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().hazeSource(front).background(Brush.linearGradient(
                        listOf(colors.surface, colors.tertiaryContainer, colors.surface, colors.primaryContainer)))) {
                        repeat(28) {
                            Text("第 " + (it + 1) + " 行    ·    归档与阅读", Modifier.padding(9.dp), color = colors.onSurface)
                        }
                    }
                    Toaster(queue, Modifier.align(Alignment.TopCenter), glass = noticeLens(front))
                    GlassNotice(state, front, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
                }
                LaunchedEffect(Unit) {
                    queue.show("保存完成", duration = Duration.INFINITE)
                    result = state.showSnackbar("收藏已移除", "撤销", withDismissAction = true,
                        duration = SnackbarDuration.Indefinite)
                }
            }
            }
        }
        fun frame(name: String) {
            compose.waitForIdle()
            Thread.sleep(600)
            captureJourneyWindow("atlas-notice-" + name + ".png")
        }
        compose.onNodeWithText("撤销").assertIsDisplayed()
        compose.onNodeWithText("保存完成").assertIsDisplayed()
        // Routine confirmations deliberately share one visible slot. Verify a real
        // replacement after the first toast has appeared, rather than tapping a stale item.
        compose.runOnIdle { toasterState.show("分类已更新", duration = Duration.INFINITE) }
        compose.waitForIdle()
        compose.onNodeWithText("分类已更新").assertIsDisplayed()
        compose.onNodeWithText("保存完成").assertDoesNotExist()
        frame("day")
        compose.runOnIdle { dark = true }
        frame("night")
        compose.onNodeWithText("分类已更新").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("分类已更新").assertDoesNotExist()
        compose.onNodeWithText("撤销").performClick()
        compose.runOnIdle { check(result == SnackbarResult.ActionPerformed) }
    }
}
