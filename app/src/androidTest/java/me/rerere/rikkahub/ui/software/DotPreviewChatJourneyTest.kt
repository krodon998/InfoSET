package me.rerere.rikkahub.ui.software

import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.view.ViewConfiguration
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.MessageLifecycleState
import me.rerere.ai.ui.ReasoningType
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.asModelHistoryVersion
import me.rerere.ai.ui.withLifecycleState
import me.rerere.rikkahub.R
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.ai.tools.windowTimelineTool
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.TaskModelKey
import me.rerere.rikkahub.data.datastore.localTaskModelProfile
import me.rerere.rikkahub.data.datastore.routingForTaskProfile
import me.rerere.rikkahub.data.datastore.resolveModelCandidates
import me.rerere.rikkahub.data.datastore.withAssistantPool
import me.rerere.rikkahub.data.datastore.withTaskProfilePool
import me.rerere.rikkahub.data.datastore.withOrderedPool
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.ConversationConfig
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.PromptInjection
import me.rerere.rikkahub.data.model.deleteMessage
import me.rerere.rikkahub.data.model.getChatModelOf
import me.rerere.rikkahub.data.model.pendingToolCalls
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.data.runtime.MemoryMeter
import me.rerere.rikkahub.ui.hooks.readStringPreference
import me.rerere.rikkahub.ui.hooks.writeStringPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import kotlin.uuid.Uuid

import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import me.rerere.rikkahub.data.datastore.ModelCandidateRef
import me.rerere.rikkahub.data.datastore.ModelOperation

@RunWith(AndroidJUnit4::class)
class DotPreviewChatJourneyTest {
    @get:Rule val compose = createEmptyComposeRule()
    private fun awaitNode(matcher: SemanticsMatcher) {
        compose.waitUntil(15_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }
    private fun open(matcher: SemanticsMatcher) {
        awaitNode(matcher)
        compose.onNode(matcher).performClick()
        compose.waitForIdle()
    }
    private fun screenshot(name: String) {
        compose.waitForIdle()
        Thread.sleep(500)
        captureJourneyWindow("dot-chat-$name.png")
    }
    private fun back() {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
    }
    private fun fixture(configurePicker: Boolean = false, block: (Conversation) -> Unit) {
        val store = GlobalContext.get().get<SettingsStore>()
        val prior = runBlocking { store.awaitLoaded() }
        val a = Model(modelId = "gpt-preview", displayName = "预览 · 模型 A")
        val b = Model(modelId = "deepseek-preview", displayName = "预览 · 模型 B", abilities = listOf(ModelAbility.TOOL))
        val provider = ProviderSetting.OpenAI(name = "本地演示（不发送）", models = listOf(a,b),
            apiKey = "fixture", baseUrl = "http://127.0.0.1:18645/v1")
        try {
            runBlocking { store.update { settings ->
                val configured = settings.copy(providers = listOf(provider), chatModelId = a.id,
                    enableAutoTitle = false, enableSuggestion = false)
                if (configurePicker) {
                    val pool = listOf(ModelCandidateRef(provider.id, a.id), ModelCandidateRef(provider.id, b.id))
                    configured.copy(favoriteModels = emptyList()).withOrderedPool(ModelOperation.CHAT, pool, pool)
                } else configured
            } }
            block(Conversation.ofId(Uuid.random(), assistantId = prior.assistantId)
                .copy(title = "预览 · 一封星光来信", config = ConversationConfig(chatModelId = a.id))
                .updateCurrentMessages(listOf(
                    UIMessage.user("今晚的星光很好看，明天再一起散步吧。"),
                    UIMessage.assistant("好呀。\n我们可以带着这本书，在河边慢慢走。\n把今夜的星光留在记忆里。")
                )))
        } finally {
            runBlocking { store.update { prior } }
        }
    }
    @Test fun chatPickerUsesLocalTaskAndPersistsSelection() = fixture(configurePicker = true) { chat ->
        val store = GlobalContext.get().get<SettingsStore>()
        val provider = store.settingsFlow.value.providers.single()
        val a = provider.models.first()
        val b = provider.models.last()
        val shared = listOf(ModelCandidateRef(provider.id, a.id))
        val local = listOf(ModelCandidateRef(provider.id, b.id))
        runBlocking {
            store.update { settings ->
                settings.copy(favoriteModels = listOf(a.id))
                    .withOrderedPool(ModelOperation.CHAT, shared, shared)
                    .withAssistantPool(chat.assistantId, ModelOperation.CHAT, local)
                    .withTaskProfilePool(chat.assistantId, TaskModelKey.CHAT, local)
            }
        }
        withPrimaryChat(chat) {
            awaitNode(hasText("把今夜的星光留在记忆里。", substring = true))
            val picker = compose.onNode(hasTestTag("chat.modelPicker"), useUnmergedTree = true)
            picker.assertIsDisplayed().performClick()
            try {
                awaitNode(hasText(b.displayName))
                compose.onNode(hasText(a.displayName)).assertDoesNotExist()
                screenshot("local-picker")
                open(hasText(b.displayName))
                compose.waitUntil(10_000) {
                    runBlocking { GlobalContext.get().get<ConversationRepository>().getConversationById(chat.id) }
                        ?.config?.chatModelId == b.id
                }
                check(store.settingsFlow.value.favoriteModels == listOf(a.id))
                check(store.settingsFlow.value.resolveModelCandidates(ModelOperation.CHAT).map { it.ref } == shared)
                compose.waitUntil(10_000) { compose.onAllNodes(hasText(b.displayName)).fetchSemanticsNodes().isEmpty() }
                compose.onNode(hasTestTag("chat.modelPicker"), useUnmergedTree = true).assertIsDisplayed().performClick()
                awaitNode(hasText(b.displayName))
                screenshot("local-picked")
            } catch (failure: Throwable) {
                runCatching { screenshot("local-diagnostic") }
                throw failure
            }
        }
    }

    @Test fun narrationAndModelPicker() = fixture(configurePicker = true) { chat ->
        withPrimaryChat(chat) {
            val bubble = hasText("把今夜的星光留在记忆里。", substring = true)
            awaitNode(bubble)
            screenshot("01-narration")
            val picker = compose.onNode(hasTestTag("chat.modelPicker"), useUnmergedTree = true)
            // The production button explicitly exposes an accessibility OnClick
            // which opens the exact same model selector as the pointer gesture.
            picker.assertIsDisplayed().performClick()
            try {
                awaitNode(hasText("预览 · 模型 B"))
            } catch (failure: Throwable) {
                runCatching { screenshot("02-model-picker-diagnostic") }
                runCatching {
                    Log.e("DotPreviewChat", "Model selector after real button click:\n" +
                        compose.onRoot(useUnmergedTree = true).printToString())
                }
                throw failure
            }
            screenshot("02-model-picker")
            open(hasText("预览 · 模型 B"))
            compose.waitUntil(10_000) {
                runBlocking { GlobalContext.get().get<ConversationRepository>().getConversationById(chat.id) }
                    ?.config?.chatModelId == runBlocking { GlobalContext.get().get<SettingsStore>().awaitLoaded() }
                    .providers.single().models.last().id
            }
            // This version presents the actual radial Orbit (icons), not a
            // text row called 回应. OrbitMenu gives the production control
            // the stable tag chat.orbit.React and contentDescription 回应.
            var captureStage = "03-message-actions"
            try {
                awaitNode(bubble)
                compose.onNode(bubble).assertIsDisplayed().performTouchInput { longClick() }
                val react = hasTestTag("chat.orbit.React") and hasContentDescription("回应")
                awaitNode(react)
                compose.onNode(react).assertIsDisplayed()
                screenshot(captureStage)
                captureStage = "04-reactions"
                open(react)
                awaitNode(hasText("💙") or hasContentDescription("💙"))
                screenshot(captureStage)
                captureStage = "05-composer-draft"
                back()
                val editor = compose.onNode(hasTestTag("chat_input"), useUnmergedTree = true)
                editor.assertIsDisplayed().performTextReplacement("这是预览草稿，不会发送。")
                screenshot(captureStage)
            } catch (failure: Throwable) {
                runCatching { screenshot("$captureStage-diagnostic") }
                runCatching {
                    Log.e("DotPreviewChat", "Narration failed at $captureStage:\n" +
                        compose.onRoot(useUnmergedTree = true).printToString())
                }
                throw failure
            }
        }
    }
    @Test fun chronologicalActionReceipts() = fixture { seed ->
        // Synthetic receipts, inserted locally; no model, permission grant or tool is invoked.
        val start = kotlin.time.Instant.fromEpochMilliseconds(1_000)
        val end = kotlin.time.Instant.fromEpochMilliseconds(2_400)
        fun receipt(id: String, name: String, input: String, result: String) =
            UIMessagePart.Tool(id, name, input, output = listOf(UIMessagePart.Text(result)), startedAt = start, finishedAt = end)
        val first = "目录已经核过。"
        val second = "新的一页稍后再写。"
        val parts = listOf(
            UIMessagePart.Reasoning("核对本地目录。", createdAt = start, finishedAt = end),
            receipt("fixture-r1", "infoset_reading", """{"action":"list_sections"}""", """{"ok":true}"""),
            receipt("fixture-r2", "infoset_reading", """{"action":"read_section"}""", """{"ok":true}"""),
            UIMessagePart.Text(first),
            receipt("fixture-w", "workspace_write_file", "{}", """{"status":"failed","error":"fixture-only"}"""),
            receipt("fixture-s", "infoset_tool_directory",
                """{"action":"delegate_read","calls":[{"tool_name":"infoset_reading","arguments":{"action":"list_sections","item_id":"fixture-book"}}]}""",
                """{"actor":"secretary","results":[{"tool_name":"infoset_reading","status":"returned","preview":"fixture-only"}]}"""),
            UIMessagePart.Text(second),
        )
        val chat = seed.copy(messageNodes = emptyList()).updateCurrentMessages(listOf(UIMessage.user("请检查本地样例。"),
            UIMessage.assistant("").copy(parts = parts)))
        withPrimaryChat(chat) {
            val tag = hasTestTag("chat.actionBadges")
            val rows = compose.onAllNodes(tag, useUnmergedTree = true)
            compose.waitUntil(15_000) { rows.fetchSemanticsNodes().size == 2 }
            fun textTop(label: String) = compose.onAllNodes(hasText(label, substring = true), useUnmergedTree = true)
                .fetchSemanticsNodes().first { it.boundsInRoot.height > 0f }.boundsInRoot.top
            val inOrder = rows.fetchSemanticsNodes().sortedBy { it.boundsInRoot.top }
            val a = textTop(first)
            val b = textTop(second)
            if (!baseline1246) {
                val lineHeight = with(compose.density) { 36.dp.toPx() }
                assertTrue("action line should breathe like a single-line bubble",
                    inOrder.all { it.boundsInRoot.height + 1f >= lineHeight })
            }
            assertTrue("each action run must precede its own text",
                inOrder[0].boundsInRoot.center.y < a && a < inOrder[1].boundsInRoot.center.y && inOrder[1].boundsInRoot.center.y < b)
            val details = hasTestTag("chat.toolBlock")
            assertTrue(compose.onAllNodes(details, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
            screenshot("53-closed")
            // Use the actual badge owning each actor, not the long-press emoji menu.
            fun toggle(actor: String) {
                val target = tag and hasAnyDescendant(hasContentDescription(actor, substring = true))
                val row = compose.onNode(target, useUnmergedTree = true)
                row.performScrollTo().assertIsDisplayed().performClick()
                compose.waitForIdle()
            }
            toggle("2 次")
            val success = hasTestTag("chat.tool.Succeeded")
            assertEquals(2, compose.onAllNodes(success, useUnmergedTree = true).fetchSemanticsNodes().size)
            screenshot("53-success")
            if (after1249) {
                fun baselines(label: String): List<Float> {
                    val matches = compose.onAllNodes(hasText(label) and hasAnyAncestor(success), useUnmergedTree = true)
                    return matches.fetchSemanticsNodes().indices.map { i ->
                        val node = matches[i]
                        val textLayouts = mutableListOf<TextLayoutResult>()
                        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(textLayouts) }
                        node.fetchSemanticsNode().boundsInRoot.top + textLayouts.single().firstBaseline
                    }.sorted()
                }
                val names = baselines("查看目录") + baselines("阅读章节")
                val states = baselines("完成")
                val times = baselines("1.4s")
                check(names.size == 2 && states.size == 2 && times.size == 2)
                names.sorted().zip(states).zip(times).forEach { (pair, elapsed) ->
                    check(kotlin.math.abs(pair.first-pair.second) <= 1.5f &&
                        kotlin.math.abs(pair.first-elapsed) <= 1.5f) { "receipt text baselines are not aligned" }
                }
            }
            // Keep a real finger down through the platform long-press interval.
            // Capture while held, then cancel without triggering a second toggle.
            val held = compose.onNode(tag and hasAnyDescendant(hasContentDescription("2 次", substring = true)),
                useUnmergedTree = true)
            held.assertIsDisplayed()
            compose.awaitUniverseFrame()
            val resting = held.captureToImage().asAndroidBitmap()
            held.performTouchInput { down(center) }
            try {
                val holdMs = ViewConfiguration.getLongPressTimeout().toLong() + 350L
                // Advance Compose's clock as well as real Android time: the
                // scroll container delays PressInteraction emission until tap
                // timeout, and screenshots must see a committed pressed frame.
                compose.mainClock.advanceTimeBy(holdMs)
                Thread.sleep(holdMs)
                compose.awaitUniverseFrame()
                assertEquals(2, compose.onAllNodes(success, useUnmergedTree = true).fetchSemanticsNodes().size)
                val pressed = held.captureToImage().asAndroidBitmap()
                assertTrue("holding must change pixels in the action row", !resting.sameAs(pressed))
                screenshot("53-held")
            } finally {
                compose.onRoot(useUnmergedTree = true).performTouchInput { cancel() }
            }
            compose.waitForIdle()
            assertEquals(2, compose.onAllNodes(success, useUnmergedTree = true).fetchSemanticsNodes().size)
            toggle("2 次")
            if (baseline1246) {
                // Honest before-evidence: the old mailbox privacy bridge
                // incorrectly turns the secretary directory receipt into a
                // future-letter placeholder. Do not invent a secretary badge.
                compose.onNode(hasText("未来信 · 请前往信箱查看", substring = true)).assertIsDisplayed()
                toggle("写入／创作")
            } else {
                // Identical persisted fixture must now expose both real statuses.
                toggle("秘书")
                compose.onNode(hasTestTag("chat.tool.Returned"), useUnmergedTree = true).assertIsDisplayed()
                compose.onNode(hasText("未来信 · 请前往信箱查看", substring = true)).assertDoesNotExist()
            }
            val failed = compose.onNode(hasTestTag("chat.tool.Failed"), useUnmergedTree = true)
            failed.performScrollTo().assertIsDisplayed()
            screenshot("53-failed-secretary")
            failed.performTouchInput { click() }
            // Verify the underlying sheet really opened; no raw provider result is put into a badge.
            compose.waitUntil(8_000) {
                compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle), useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
        }
    }

    @Test fun compressionAndCache() = fixture { chat ->
        withPrimaryChat(chat) {
            open(hasContentDescription("聊天设置"))
            awaitNode(hasText("窗口与档案"))
            screenshot("06-chat-settings")
            compose.onNode(hasText("设置")).performScrollTo()
            open(hasText("设置"))
            awaitNode(hasText("压缩设置"))
            screenshot("07-settings-folder")
            open(hasText("压缩设置"))
            awaitNode(hasText("自动压缩"))
            screenshot("08-compression")
            if (!atlasBefore) {
                val keep = hasContentDescription("保留条数") and hasSetTextAction()
                val editor = compose.onNode(keep, useUnmergedTree = true)
                editor.performScrollTo().performTouchInput { click() }
                editor.performTextReplacement("0")
                editor.performImeAction()
                val store = GlobalContext.get().get<SettingsStore>()
                compose.waitUntil(10_000) { store.settingsFlow.value.compressKeepRecentMessages == 0 }
                screenshot("08-compression-zero")
            }
            back()
            awaitNode(hasText("缓存设置"))
            open(hasText("缓存设置"))
            awaitNode(hasTestTag("chat.cache.switch"))
            screenshot("11-cache-settings")
            if (!atlasBefore) {
                open(hasContentDescription("保活说明"))
                awaitNode(hasText("知道了"))
                screenshot("11-cache-info")
                open(hasText("知道了"))
            }
        }
    }
    @Test fun agentSettings() = fixture { chat ->
        withPrimaryChat(chat) {
            open(hasContentDescription("聊天设置"))
            open(hasText("Aire 与智能"))
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            awaitNode(hasText(context.getString(R.string.assistant_detail_basic_desc)))
            screenshot("12-agent")
            fun visit(label: String, name: String) {
                val text = hasText(label)
                compose.onNode(hasScrollToIndexAction()).performScrollToNode(text)
                open(hasClickAction() and (text or hasAnyDescendant(text)))
                screenshot(name)
                if (name == "14-agent-model-prompt") {
                    if (!atlasBefore) {
                        val modelRow = hasTestTag("agent.model.CHAT")
                        open(modelRow)
                        awaitNode(hasTestTag("routing.picker"))
                        screenshot("14-agent-model-pool")
                        if (!baseline1246 || atlasFollowup) {
                            val searchToggle = hasContentDescription("查找模型或供应商") and
                                hasClickAction() and !hasSetTextAction()
                            val searchField = hasContentDescription("查找模型或供应商") and hasSetTextAction()
                            open(searchToggle)
                            awaitNode(searchField)
                            compose.onNode(searchField).assertIsDisplayed()
                            screenshot("14-pool-search")
                            if (after1249) {
                                val close = hasContentDescription("收起搜索") and hasClickAction()
                                val clear = hasContentDescription("清除搜索")
                                compose.onNode(close, useUnmergedTree = true).assertIsDisplayed()
                                compose.onNode(clear).assertDoesNotExist()
                                compose.onNode(hasContentDescription(context.getString(R.string.back))).assertDoesNotExist()
                                compose.onNode(hasContentDescription(context.getString(R.string.setting_model_routing_save))).assertDoesNotExist()
                                val fieldBounds = compose.onNode(searchField, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                                val pickerBounds = compose.onNode(hasTestTag("routing.picker"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                                check(fieldBounds.width >= pickerBounds.width * .55f)
                            }
                            if (!beforeFollowup) {
                                compose.onNode(searchField).performTextReplacement("模型 B")
                                compose.onNode(hasText("预览 · 模型 B")).assertIsDisplayed()
                                compose.onNode(hasText("预览 · 模型 A")).assertDoesNotExist()
                                if (after1249) {
                                    compose.onNode(hasContentDescription("收起搜索")).assertDoesNotExist()
                                    screenshot("14-pool-search-filtered")
                                }
                                open(hasContentDescription("清除搜索"))
                                awaitNode(hasText("预览 · 模型 A"))
                            }
                            if (beforeFollowup) open(searchToggle)
                            else open(hasContentDescription("收起搜索"))
                            compose.waitUntil(15_000) {
                                compose.onAllNodes(searchField).fetchSemanticsNodes().isEmpty()
                            }
                            if (beforeFollowup) {
                                open(hasContentDescription("模型池设置"))
                                open(hasText("恢复继承"))
                                awaitNode(hasText("恢复继承？"))
                                screenshot("14-pool-reset")
                                open(hasText("取消"))
                            } else {
                                val default = hasTestTag("routing.default")
                                awaitNode(default)
                                val store = GlobalContext.get().get<SettingsStore>()
                                val prior = store.settingsFlow.value
                                val sharedPolicy = prior.modelRoutingPolicy
                                val fixtureModel = prior.providers.flatMap { provider -> provider.models.map { provider to it } }
                                    .single { (_, model) -> model.displayName == "预览 · 模型 B" }
                                val localRef = ModelCandidateRef(fixtureModel.first.id, fixtureModel.second.id)
                                val inherited = prior.withAssistantPool(chat.assistantId, ModelOperation.CHAT, null)
                                    .withTaskProfilePool(chat.assistantId, TaskModelKey.CHAT, null)
                                    .routingForTaskProfile(chat.assistantId, ModelOperation.CHAT, TaskModelKey.CHAT.name, "")
                                    .resolveModelCandidates(ModelOperation.CHAT).map { it.ref }
                                val save = hasContentDescription(context.getString(R.string.setting_model_routing_save)) and hasClickAction()
                                // The real picker persists an explicit model before returning to the default row.
                                open(hasText("预览 · 模型 B") and hasClickAction())
                                open(save)
                                compose.waitUntil(15_000) {
                                    store.settingsFlow.value.localTaskModelProfile(chat.assistantId, TaskModelKey.CHAT)
                                        .pool?.allowedCandidates?.contains(localRef) == true &&
                                        compose.onAllNodes(hasTestTag("routing.picker")).fetchSemanticsNodes().isEmpty()
                                }
                                open(modelRow)
                                awaitNode(default)
                                open(default)
                                compose.onNode(default).assertIsDisplayed().assertIsOn()
                                screenshot("14-pool-reset")
                                compose.onNode(hasText("恢复继承")).assertDoesNotExist()
                                open(save)
                                compose.waitUntil(15_000) {
                                    val live = store.settingsFlow.value
                                    live.localTaskModelProfile(chat.assistantId, TaskModelKey.CHAT).pool == null &&
                                        live.assistants.single { it.id == chat.assistantId }.taskRouting.pools.none { it.operation == ModelOperation.CHAT } &&
                                        compose.onAllNodes(hasTestTag("routing.picker")).fetchSemanticsNodes().isEmpty()
                                }
                                check(store.settingsFlow.value.modelRoutingPolicy == sharedPolicy)
                                // The fixture starts with default inheritance; reselecting it restores the shared candidate route.
                                check(store.settingsFlow.value.routingForTaskProfile(chat.assistantId, ModelOperation.CHAT, TaskModelKey.CHAT.name, "")
                                    .resolveModelCandidates(ModelOperation.CHAT).map { it.ref } == inherited)
                            }
                        }
                        // The picker search can leave the IME active after canceling
                        // the reset dialog. Use the visible picker navigation action,
                        // not hardware Back (which may be consumed by the keyboard).
                        val picker = hasTestTag("routing.picker")
                        val pickerBack = hasContentDescription(context.getString(R.string.back)) and
                            hasClickAction() and hasAnyAncestor(picker)
                        if (compose.onAllNodes(picker).fetchSemanticsNodes().isNotEmpty()) {
                            compose.onNode(pickerBack).assertIsDisplayed()
                            open(pickerBack)
                        }
                        compose.waitUntil(15_000) {
                            compose.onAllNodes(picker).fetchSemanticsNodes().isEmpty()
                        }
                        awaitNode(modelRow)
                        compose.onNode(modelRow).assertIsDisplayed()
                    }
                    val promptTab = hasText("提示词") and hasClickAction()
                    open(promptTab)
                    val contextTab = hasText("上下文编排") and hasClickAction()
                    open(contextTab)
                    if (atlasFollowup && !beforeFollowup) {
                        compose.onNode(hasContentDescription("编排详情")).assertIsDisplayed()
                        compose.onNode(hasText("最小上下文")).assertDoesNotExist()
                    }
                    screenshot("14-agent-context")
                    val taskTab = hasText("任务提示词") and hasClickAction()
                    open(taskTab)
                    awaitNode(hasText("会话标题"))
                    screenshot("14-agent-task-prompts")
                    if (!atlasBefore) {
                        val root = hasTestTag("agent.task-prompts")
                        compose.onNode(hasText("另存任务预设")).assertDoesNotExist()
                        compose.onNode(hasText("撤销上一版")).assertDoesNotExist()
                        val model = compose.onNode(hasText("模型配置") and hasClickAction()).fetchSemanticsNode().boundsInRoot
                        val prompt = compose.onNode(promptTab).fetchSemanticsNode().boundsInRoot
                        val extensions = hasText("扩展") and hasClickAction()
                        val ext = compose.onNode(extensions).fetchSemanticsNode().boundsInRoot
                        check(kotlin.math.abs(model.width - prompt.width) <= 1.5f && kotlin.math.abs(prompt.width - ext.width) <= 1.5f)
                        val search = hasContentDescription("查找任务") and hasClickAction()
                        open(search)
                        val field = hasContentDescription("查找任务") and hasSetTextAction()
                        awaitNode(field)
                        compose.onNode(field).performTextReplacement("会话标题")
                        compose.onNode(field).performImeAction()
                        compose.waitForIdle()
                        val titleRow = hasTestTag("agent.task-prompt.TITLE") and hasAnyAncestor(root)
                        val suggestionRow = hasTestTag("agent.task-prompt.SUGGEST") and hasAnyAncestor(root)
                        compose.onNode(titleRow and hasText("会话标题") and hasClickAction()).assertIsDisplayed()
                        compose.onNode(suggestionRow).assertDoesNotExist()
                        screenshot("14-agent-task-search")
                        open(hasContentDescription("清除搜索"))
                        awaitNode(suggestionRow)
                        open(hasContentDescription("收起搜索"))
                        awaitNode(search)
                        compose.onNode(field).assertDoesNotExist()
                        open(extensions)
                        awaitNode(hasText(context.getString(R.string.assistant_extensions_page_title)))
                        screenshot("14-agent-extensions")
                        back()
                        awaitNode(promptTab)
                    }
                }
                back()
                awaitNode(text)
            }
            visit(context.getString(R.string.assistant_page_tab_basic), "13-agent-basic")
            visit(context.getString(R.string.assistant_page_tab_prompt), "14-agent-model-prompt")
            visit(context.getString(R.string.infoos_settings_autonomous_activity), "15-agent-wake")
            visit(context.getString(R.string.assistant_page_tab_local_tools), "16-agent-tools")
        }
    }

    private fun openSoftwareSetting(query: String, resultId: String) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        open(hasText("打开 Infoset 软件"))
        open(hasTestTag("software.axis.armillary"))
        open(hasTestTag("software.armillary.searchToggle"))
        val search = hasTestTag("software.armillary.search")
        awaitNode(search)
        compose.onNode(search).performTextReplacement("runtime")
        compose.onNode(search).performImeAction()
        open(hasText("设置 / Provider / Runtime", substring = true))
        open(hasContentDescription(context.getString(R.string.setting_search_placeholder)))
        val field = hasSetTextAction() and hasAnyAncestor(hasTestTag("settings.root"))
        awaitNode(field)
        compose.onNode(field).performTextReplacement(query)
        open(hasTestTag("settings.result." + resultId))
    }

    @Test fun secretarySettings() {
        val store = GlobalContext.get().get<SettingsStore>()
        val prior = runBlocking { store.awaitLoaded() }
        val secretary = Assistant(name = "预览事务秘书", isSecretary = true, secretaryEnabled = false)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        try {
            runBlocking { store.update { it.copy(assistants = it.assistants + secretary) } }
            ActivityScenario.launch<RouteActivity>(Intent(context, RouteActivity::class.java)
                .setAction(Intent.ACTION_VIEW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).use {
                openSoftwareSetting("智能体", "assistants.page")
                val row = hasText(secretary.name)
                compose.onNode(hasScrollToIndexAction()).performScrollToNode(row)
                awaitNode(row)
                screenshot("17-secretary-list")
                open(hasClickAction() and (row or hasAnyDescendant(row)))
                awaitNode(hasText(context.getString(R.string.assistant_detail_basic_desc)))
                screenshot("18-secretary-detail")
                val prompt = hasText(context.getString(R.string.assistant_page_tab_prompt))
                compose.onNode(hasScrollToIndexAction()).performScrollToNode(prompt)
                open(hasClickAction() and (prompt or hasAnyDescendant(prompt)))
                awaitNode(hasText("秘书工作模型"))
                screenshot("19-secretary-model-prompt")
            }
        } finally {
            runBlocking { store.update { prior } }
        }
    }

    @Test fun providerDiscountControls() {
        val store = GlobalContext.get().get<SettingsStore>()
        val prior = runBlocking { store.awaitLoaded() }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        // Local-only catalog; the official URL is metadata for a model override
        // with a dummy key. No inference, task launch or connection test is invoked.
        val official = ProviderSetting.OpenAI(name = "仅用于档位识别", apiKey = "not-a-real-key",
            baseUrl = "https://api.openai.com/v1", useResponseApi = true)
        val flex = Model(modelId = "gpt-5.6-sol", displayName = "预览 Flex", providerOverwrite = official)
        val discount = Model(modelId = "gpt-6.2-sol", displayName = "预览 2h8h", providerOverwrite = official)
        val local = ProviderSetting.OpenAI(name = "本地档位预览", apiKey = "fixture",
            baseUrl = "http://127.0.0.1:18645/v1", useResponseApi = true, models = listOf(flex, discount))
        try {
            runBlocking { store.update { it.copy(providers = listOf(local), enableAutoTitle = false, enableSuggestion = false) } }
            ActivityScenario.launch<RouteActivity>(Intent(context, RouteActivity::class.java)
                .setAction(Intent.ACTION_VIEW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).use {
                openSoftwareSetting("Provider", "providers.page")
                open(hasText(local.name))
                open(hasText(context.getString(R.string.setting_provider_page_models)))
                val advanced = hasText(context.getString(R.string.setting_provider_page_advanced_settings))
                fun model(name: String) {
                    open(hasText(name))
                    // The model-edit sheet owns this tab. The host provider
                    // also has an advanced tab; select the visible sheet one.
                    awaitNode(advanced)
                    val tabs = compose.onAllNodes(advanced)
                    tabs[tabs.fetchSemanticsNodes().lastIndex].performClick()
                    compose.waitForIdle()
                }
                model(flex.displayName)
                val tier = hasText("Flex · 省费")
                compose.onNode(tier).performScrollTo()
                awaitNode(tier)
                screenshot("20-flex-default")
                if (!atlasBefore) {
                    compose.onNode(hasContentDescription("处理档位说明")).performScrollTo().performClick()
                    awaitNode(hasText("知道了"))
                    screenshot("20-flex-info")
                    open(hasText("知道了"))
                    compose.onNode(tier).performScrollTo()
                }
                open(tier)
                screenshot("21-flex-selected")
                open(hasText("不指定"))
                if (!atlasBefore) {
                    fun price(label: String, value: String) {
                        val field = hasContentDescription(label) and hasSetTextAction()
                        val editor = compose.onNode(field, useUnmergedTree = true)
                        editor.performScrollTo().performTouchInput { click() }
                        editor.performTextReplacement(value)
                        editor.performImeAction()
                    }
                    price("记忆输入单价", "2")
                    price("记忆输出单价", "3")
                    val meter = GlobalContext.get().get<MemoryMeter>()
                    val priceKey = "${local.id}/${flex.id}/${flex.modelId}"
                    compose.waitUntil(15_000) {
                        meter.state.value?.limits?.prices?.get(priceKey)?.let { it.input == "2" && it.output == "3" } == true
                    }
                    screenshot("21-memory-price")
                    if (!baseline1246) {
                        compose.onNode(hasContentDescription("记忆预算单价说明")).performScrollTo().performClick()
                        awaitNode(hasText("知道了"))
                        screenshot("21-price-info")
                        open(hasText("知道了"))
                    }
                }
                open(hasText(context.getString(R.string.cancel)))
            }
        } finally {
            runBlocking { store.update { prior } }
        }
    }

    private fun withPrimaryChat(chat: Conversation, software: Boolean = true, checkChat: (ActivityScenario<RouteActivity>) -> Unit) {
        val koin = GlobalContext.get()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preference = "infoset.primaryConversationId.${chat.assistantId}"
        val trustedPreference = "infoset.primaryConversationIdV2.${chat.assistantId}"
        val previous = context.readStringPreference(preference)
        val previousTrusted = context.readStringPreference(trustedPreference)
        val last = context.readStringPreference("lastConversationId")
        runBlocking { koin.get<ConversationRepository>().insertConversation(chat) }
        try {
            context.writeStringPreference(preference, chat.id.toString())
            context.writeStringPreference(trustedPreference, chat.id.toString())
            val intent = Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (!software) intent.putExtra("conversationId", chat.id.toString())
            ActivityScenario.launch<RouteActivity>(intent).use { scenario ->
                val entries = if (software) {
                    listOf(hasText("打开 Infoset 软件"), hasTestTag("software.axis.chat"))
                } else {
                    listOf(hasContentDescription(context.getString(me.rerere.rikkahub.R.string.infoset_lock_swipe_up)))
                }
                for (entry in entries) {
                    awaitNode(entry)
                    compose.onNode(entry).performClick()
                }
                checkChat(scenario)
            }
        } finally {
            context.writeStringPreference(preference, previous)
            context.writeStringPreference(trustedPreference, previousTrusted)
            context.writeStringPreference("lastConversationId", last)
            runBlocking { koin.get<ChatService>().deleteConversation(chat.id) }
        }
    }
}
