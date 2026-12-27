package me.rerere.rikkahub.ui.software

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.ui.components.message.CompactChatActionBadges
import me.rerere.rikkahub.ui.components.message.ThinkingStep
import me.rerere.rikkahub.ui.components.message.groupChatActionBadges
import org.junit.Rule
import org.junit.Test
import kotlin.time.Instant

/** The real collapsed component with a synthetic active call, not a live model or a routed conversation. */
class AtlasActionReceiptLiveTest {
    @get:Rule val compose = createComposeRule()

    @Test fun activeThenStoppedInDayAndNight() {
        val call = UIMessagePart.Tool("sample-active", "conversation_read", "{}",
            startedAt = Instant.fromEpochMilliseconds(1000))
        var live by mutableStateOf(true)
        var dark by mutableStateOf(false)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, if (dark) 1.8f else 1f)) {
                MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                    Surface(Modifier.fillMaxSize()) {
                        Box(Modifier.padding(24.dp), contentAlignment = Alignment.CenterStart) {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                                Text("组件验收 · 本地合成样本", style = MaterialTheme.typography.titleLarge)
                                Text(if (dark) "深色 · 大字 1.8×" else "浅色 · 默认字号",
                                    style = MaterialTheme.typography.bodyLarge)
                                // These are explicitly labelled component test examples,
                                // not a mockup of the full production route. Glyphs and
                                // status semantics are the actual production component.
                                Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    shape = MaterialTheme.shapes.large) {
                                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(if (live) "读取尚在执行" else "停止 · 尚未收到结果",
                                            style = MaterialTheme.typography.bodyLarge)
                                        val badge = groupChatActionBadges(listOf(ThinkingStep.ToolStep(call)), live)
                                        CompactChatActionBadges(badge, expanded = false, onToggle = {},
                                            modifier = Modifier.testTag("fixture.active"))
                                        Text("本地目录样例，仅用于验证运行状态。", style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                                Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    shape = MaterialTheme.shapes.large) {
                                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("已完成 · 静止对照", style = MaterialTheme.typography.bodyLarge)
                                        val settled = remember {
                                            listOf("memory_recall", "calendar_query", "local_fixture").map { name ->
                                                ThinkingStep.ToolStep(UIMessagePart.Tool(name, name, "{}",
                                                    output = listOf(UIMessagePart.Text("""{"ok":true}"""))))
                                            }
                                        }
                                        CompactChatActionBadges(groupChatActionBadges(settled, false), false, {})
                                        Text("召回 · 安排 · 工具", style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        fun expect(status: String) = compose.onNode(hasContentDescription(status, substring = true), useUnmergedTree = true)
        expect("进行中").assertIsDisplayed()
        compose.awaitUniverseFrame()
        captureJourneyWindow("dot-chat-53-running-day.png")
        compose.runOnIdle { dark = true }
        expect("进行中").assertIsDisplayed()
        compose.awaitUniverseFrame()
        captureJourneyWindow("dot-chat-53-running-night-large.png")
        // No receipt arrived: stopping the same call must be 'unfinished', never 'success' or 'failure'.
        compose.runOnIdle { live = false }
        expect("进行中").assertDoesNotExist()
        expect("需查看").assertIsDisplayed()
    }
}
