package me.rerere.rikkahub.ui.software

import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.view.ViewConfiguration
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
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
import me.rerere.rikkahub.ui.hooks.readStringPreference
import me.rerere.rikkahub.ui.hooks.writeStringPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import kotlin.uuid.Uuid

@RunWith(AndroidJUnit4::class)
class ChatTimelineJourneyTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun awaitNode(matcher: SemanticsMatcher) {
        compose.waitUntil(25_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun composerMeasuresNarrowGlyphsAndKeepsFocusedDraftAcrossLayoutChanges() {
        val owner = runBlocking { GlobalContext.get().get<SettingsStore>().awaitLoaded().assistantId }
        val chat = Conversation.ofId(Uuid.random(), assistantId = owner)
            .updateCurrentMessages(listOf(UIMessage.assistant("你好")))
        withPrimaryChat(chat) {
            val input = hasTestTag("chat_input")
            awaitNode(input)
            val editor = compose.onNode(input, useUnmergedTree = true)
            editor.performTouchInput { click() }
            val narrow = "iiiiiiiiiiiiiiiiii"
            editor.performTextReplacement(narrow)
            awaitNode(hasTestTag("chat.composer.compact"))
            val compactHeight = editor.fetchSemanticsNode().boundsInRoot.height
            val long = "今天想看星星。This is a much longer mixed-language draft."
            editor.performTextReplacement(long)
            awaitNode(hasTestTag("chat.composer.stacked"))
            assertEquals(long, editor.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
            assertTrue(editor.fetchSemanticsNode().config[SemanticsProperties.Focused])
            editor.performTextReplacement("一行\n第二行")
            awaitNode(hasTestTag("chat.composer.stacked"))
            editor.performTextReplacement("短句")
            awaitNode(hasTestTag("chat.composer.compact"))
            assertEquals("短句", editor.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
            assertTrue(editor.fetchSemanticsNode().config[SemanticsProperties.Focused])
            assertTrue(editor.fetchSemanticsNode().boundsInRoot.height <= compactHeight + 8f)
            compose.onNode(hasTestTag("chat_send_button"), useUnmergedTree = true).assertIsDisplayed()
        }
    }

    @Test
    fun cacheSettingsAreScopedToTheCurrentChatAndNeedExplicitConsent() {
        val owner = runBlocking { GlobalContext.get().get<SettingsStore>().awaitLoaded().assistantId }
        val chat = Conversation.ofId(Uuid.random(), assistantId = owner)
            .updateCurrentMessages(listOf(UIMessage.assistant("沿着河走。")))
        val service = GlobalContext.get().get<ChatService>()
        withPrimaryChat(chat) { scenario ->
            fun open(matcher: SemanticsMatcher) {
                awaitNode(matcher)
                compose.onNode(matcher).performClick()
            }
            fun backTo(label: String) {
                // Hardware Back may be consumed by the keyboard after entering a duration.
                // Exercise the real app toolbar on both historical and current builds.
                val context = InstrumentationRegistry.getInstrumentation().targetContext
                val back = hasContentDescription(context.getString(R.string.back)) and hasClickAction()
                compose.waitForIdle()
                awaitNode(back)
                compose.onNode(back).assertIsDisplayed().performClick()
                awaitNode(hasText(label))
                compose.waitForIdle()
            }
            fun awaitKeyboardHidden() {
                compose.waitUntil(10_000) {
                    var visible = false
                    scenario.onActivity { activity ->
                        visible = ViewCompat.getRootWindowInsets(activity.window.decorView)
                            ?.isVisible(WindowInsetsCompat.Type.ime()) == true
                    }
                    !visible
                }
            }
            fun frame(name: String) {
                compose.awaitUniverseFrame()
                captureJourneyWindow("cache-$name.png")
            }
            val toggle = hasTestTag("chat.cache.switch")
            open(hasContentDescription("聊天设置"))
            awaitNode(hasText("窗口与档案"))
            compose.onNode(hasText("设置")).performScrollTo()
            compose.onNode(toggle).assertDoesNotExist()
            compose.onNode(hasText("缓存保活")).assertDoesNotExist()
            compose.onNode(hasText("缓存设置")).assertDoesNotExist()
            frame("chat")
            open(hasText("设置"))
            awaitNode(hasText("界面背景"))
            frame("folder")
            fun top(label: String) = compose.onNode(hasText(label)).fetchSemanticsNode().boundsInRoot.top
            assertTrue(top("压缩设置") < top("缓存设置") && top("缓存设置") < top("界面背景"))
            compose.onNode(toggle).assertDoesNotExist()
            open(hasText("缓存设置"))
            awaitNode(toggle)
            compose.onNode(toggle).assertIsOff().assertIsNotEnabled()
            frame("detail")
            val limit = compose.onNode(hasTestTag("chat.cache.limit"))
            limit.performTextReplacement("1.01")
            compose.onNode(toggle).assertIsNotEnabled()
            limit.performTextReplacement("0.01")
            // Row labels remain accessible, but a normal pointer touch only
            // toggles the switch itself. A valid budget is not consent.
            compose.onNode(toggle).assertIsEnabled().assertIsOff()
                .performTouchInput { click() }
            compose.waitForIdle()
            compose.onNode(toggle).assertIsOff()
            compose.onNode(hasText("确认开启")).assertDoesNotExist()
            val control = hasTestTag("chat.cache.switch.control")
            compose.waitUntil(25_000) {
                compose.onAllNodes(control, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNode(control, useUnmergedTree = true).assertIsDisplayed()
                .performTouchInput { click() }
            awaitNode(hasText("确认开启"))
            frame("confirm")
            open(hasText("取消"))
            compose.waitForIdle()
            compose.onNode(toggle).assertIsOff()
            assertTrue(chat.id !in service.getCacheKeepWarmDisplay().value)
            frame("cancelled")
            if (!baseline1246 || atlasFollowup) {
                open(hasText("持续"))
                awaitNode(hasTestTag("chat.cache.span"))
                open(hasText(if (beforeFollowup) "8 小时" else "12 小时"))
                if (atlasFollowup && !beforeFollowup) {
                    compose.onNode(hasTestTag("chat.cache.span.12")).assertIsSelected()
                    open(hasTestTag("chat.cache.span.24"))
                    compose.onNode(hasTestTag("chat.cache.span.24")).assertIsSelected()
                    open(hasTestTag("chat.cache.span.2"))
                    compose.onNode(hasTestTag("chat.cache.span.2")).assertIsSelected()
                    val editor = hasTestTag("chat.cache.span") and hasSetTextAction()
                    val input = compose.onNode(editor, useUnmergedTree = true)
                    input.performTextReplacement("840")
                    assertEquals("840", input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
                    input.performImeAction()
                    awaitKeyboardHidden()
                    compose.onNode(hasTestTag("chat.cache.span.2")).assertIsNotSelected()
                }
                compose.onNode(toggle).assertIsOff()
                frame("continuous")
                if (after1249) {
                    val chips = listOf(2, 12, 24).map { hours ->
                        val target = hasTestTag("chat.cache.span.$hours")
                        val chip = compose.onNode(target, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                        val label = compose.onNode(hasText("$hours 小时") and hasAnyAncestor(target),
                            useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                        check(kotlin.math.abs(chip.center.x-label.center.x) <= 2f)
                        check(chip.width <= with(compose.density) { 83.dp.toPx() })
                        chip
                    }
                    check(chips.all { kotlin.math.abs(it.width-chips.first().width) <= 1.5f })
                    check(kotlin.math.abs((chips[1].center.x-chips[0].center.x) -
                        (chips[2].center.x-chips[1].center.x)) <= 2f)
                }
                open(hasText("单次"))
            }
            backTo("压缩设置")
            compose.onNode(toggle).assertDoesNotExist()
            backTo("窗口与档案")
            compose.onNode(hasText("缓存设置")).assertDoesNotExist()
        }
    }

    @Test
    fun scrubDraftWithGlassAndVisitArchive() {
        val owner = runBlocking { GlobalContext.get().get<SettingsStore>().awaitLoaded().assistantId }
        val chat = Conversation.ofId(Uuid.random(), assistantId = owner)
            .updateCurrentMessages(listOf(UIMessage.assistant("风把海面吹成了细碎的星光。")))
        val capture = InstrumentationRegistry.getArguments().getString("captureSoftwareHome") == "true"
        withPrimaryChat(chat) {
            val draft = "InfoSET 软件 74 · 把今晚的星光留在这里"
            val input = hasTestTag("chat_input")
            awaitNode(input)
            val editor = compose.onNode(input, useUnmergedTree = true)
            editor.performTouchInput { click() }
            editor.performTextReplacement(draft)
            compose.waitForIdle()
            val track = compose.onNode(hasTestTag("chat.cursor.track"), useUnmergedTree = true)
            val lens = hasTestTag("chat.cursor.lens")
            fun frame(name: String) {
                if (capture) {
                    compose.awaitUniverseFrame()
                    captureJourneyWindow("software74-$name.png")
                }
            }
            frame("1-editor")
            track.performTouchInput {
                down(Offset(center.x * .46f, center.y))
                moveTo(Offset(center.x * .81f, center.y), 90)
            }
            try {
                compose.waitUntil(5_000) {
                    compose.onAllNodes(lens, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNode(lens, useUnmergedTree = true).assertIsDisplayed()
                frame("2-lens")
                val first = editor.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
                for (step in 1..10) {
                    track.performTouchInput { moveTo(Offset(center.x * (.81f + step * .05f), center.y), 30) }
                    if (capture) SystemClock.sleep(55)
                }
                compose.waitForIdle()
                val second = editor.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
                assertTrue(first.collapsed && second.collapsed && first.start < second.start)
                frame("3-caret")
            } finally {
                track.performTouchInput { up() }
            }
            compose.waitForIdle()
            compose.onNode(lens, useUnmergedTree = true).assertDoesNotExist()
            assertEquals(draft, editor.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
            editor.performTextReplacement("")
            fun visit(matcher: SemanticsMatcher) {
                awaitNode(matcher)
                compose.onNode(matcher).performClick()
                if (capture) SystemClock.sleep(530)
            }
            visit(hasContentDescription("聊天设置"))
            visit(hasText("窗口与档案"))
            awaitNode(hasText("档案馆"))
            frame("4-windows")
            visit(hasText("档案馆"))
            visit(hasContentDescription("展开分类"))
            for (label in listOf("已隐藏窗口", "已归档分支", "已隐藏消息", "合流记录", "已移除")) {
                awaitNode(hasText(label))
                compose.onNode(hasText(label)).assertIsDisplayed()
            }
            frame("5-archive")
        }
    }

    @Test
    fun projectSurvivesProcessRestart() {
        val phase = InstrumentationRegistry.getArguments().getString("deliveryPhase")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("test-project-restart", android.content.Context.MODE_PRIVATE)
        val koin = GlobalContext.get()
        val repo = koin.get<ConversationRepository>()
        val service = koin.get<ChatService>()
        runBlocking {
            val owner = koin.get<SettingsStore>().awaitLoaded().assistantId
            val project = me.rerere.rikkahub.data.model.ProjectContext(
                projectId = "fixture", instructions = "saved after restart", adultFiction = true,
            )
            if (phase == "write") {
                val chat = Conversation.ofId(Uuid.random(), assistantId = owner)
                    .updateCurrentMessages(listOf(UIMessage.assistant("重启测试")))
                repo.insertConversation(chat)
                service.replaceProjectContext(chat.id, owner, null, project)
                check(prefs.edit().putString("id", chat.id.toString()).commit())
            } else if (phase == "read") {
                val id = Uuid.parse(requireNotNull(prefs.getString("id", null)))
                try {
                    assertEquals(project, repo.projectContext(id, owner))
                    assertEquals(project, repo.getConversationById(id)?.config?.projectContext)
                } finally {
                    service.deleteConversation(id)
                    prefs.edit().clear().commit()
                }
            }
            Unit
        }
    }

    @Test
    fun savedProjectIsReadFromDiskAndStaleEditsCannotOverwriteIt() {
        val koin = GlobalContext.get()
        val repo = koin.get<ConversationRepository>()
        val service = koin.get<ChatService>()
        runBlocking {
            val owner = koin.get<SettingsStore>().awaitLoaded().assistantId
            val chat = Conversation.ofId(Uuid.random(), assistantId = owner)
                .updateCurrentMessages(listOf(UIMessage.assistant("项目回读")))
            repo.insertConversation(chat)
            try {
                val first = me.rerere.rikkahub.data.model.ProjectContext("fixture", "first", listOf("doc"))
                service.replaceProjectContext(chat.id, owner, null, first)
                val draft = first.copy(instructions = "updated")
                assertEquals(first, repo.projectContext(chat.id, owner))
                service.replaceProjectContext(chat.id, owner, first, draft)
                assertEquals(draft, repo.getConversationById(chat.id)?.config?.projectContext)
                assertTrue(runCatching { service.replaceProjectContext(chat.id, owner, first, null) }.isFailure)
                assertEquals(draft, repo.projectContext(chat.id, owner))
                assertEquals(null, repo.projectContext(chat.id, Uuid.random()))
            } finally {
                service.deleteConversation(chat.id)
            }
        }
    }

    @Test
    fun archivedPrimaryRestartsOnWritableMain() {
        val koin = GlobalContext.get()
        val owner = runBlocking { koin.get<SettingsStore>().awaitLoaded() }.assistantId
        val main = Conversation.ofId(Uuid.random(), assistantId = owner)
            .updateCurrentMessages(listOf(UIMessage.assistant("主线恢复测试")))
        val archivedId = Uuid.random()
        val archived = Conversation.ofId(archivedId, assistantId = owner)
            .copy(config = ConversationConfig(branchJoin = me.rerere.rikkahub.data.model.BranchJoin(
                main.id, archivedId, null, "user:self", 1L, "fixture"
            )))
            .updateCurrentMessages(listOf(UIMessage.assistant("已归档的测试窗口")))
        runBlocking { koin.get<ConversationRepository>().insertConversation(main) }
        try {
            withPrimaryChat(archived) {
                val context = InstrumentationRegistry.getInstrumentation().targetContext
                val field = hasTestTag("chat_input")
                awaitNode(field)
                compose.onNode(hasText("已归档 · 查看主线")).assertDoesNotExist()
                assertEquals(main.id.toString(), context.readStringPreference("infoset.primaryConversationIdV2.$owner"))
                // Wait for the actually measured writable-main bubble, not just the
                // input affordance appearing during the incoming route transition.
                val restored = hasTestTag("chat.node.${main.messageNodes.single().id}")
                awaitNode(restored)
                compose.onNode(restored).assertIsDisplayed()
                val editor = compose.onNode(field, useUnmergedTree = true)
                editor.performTextReplacement("可编辑")
                compose.waitForIdle()
                assertEquals("可编辑", editor.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
                editor.performTextReplacement("")
            }
        } finally {
            runBlocking { koin.get<ChatService>().deleteConversation(main.id) }
        }
    }

    @Test
    fun removingJoinedBranchKeepsMainAndRestoresRecordExactlyOnce() {
        val koin = GlobalContext.get()
        val repo = koin.get<ConversationRepository>()
        val service = koin.get<ChatService>()
        runBlocking {
            val owner = koin.get<SettingsStore>().awaitLoaded().assistantId
            val main = Conversation.ofId(Uuid.random(), assistantId = owner)
                .updateCurrentMessages(listOf(UIMessage.assistant("主线保留")))
            val id = Uuid.random()
            val join = me.rerere.rikkahub.data.model.BranchJoin(
                main.id, id, null, "user:self", 1L, "fixture", label = "合流测试"
            )
            val side = Conversation.ofId(id, assistantId = owner)
                .copy(config = ConversationConfig(branchJoin = join))
                .updateCurrentMessages(listOf(UIMessage.assistant("旁支恢复")))
            val batch = java.util.UUID.randomUUID()
            repo.insertConversation(main)
            try {
                repo.insertConversation(side)
                assertEquals(1, service.deleteSelectedWindows(owner, listOf(id), batch, "ARCHIVE_UI"))
                assertEquals(null, repo.getConversationById(id))
                assertTrue(repo.getConversationById(main.id) != null)
                assertTrue(repo.archivedRemovals(owner).first().any { it.detail == batch.toString() })
                assertEquals(1, service.restoreSelectedWindows(owner, batch))
                assertEquals(join, repo.getConversationById(id)?.config?.branchJoin)
                assertTrue(repo.archivedRemovals(owner).first().none { it.detail == batch.toString() })
                assertEquals(0, service.restoreSelectedWindows(owner, batch))
            } finally {
                service.deleteConversation(id)
                service.deleteConversation(main.id)
            }
        }
    }

    @Test
    fun cancellingAttachmentsReturnsToTheSameFullScreenDraft() {
        val owner = runBlocking { GlobalContext.get().get<SettingsStore>().awaitLoaded() }.assistantId
        val chat = Conversation.ofId(Uuid.random(), assistantId = owner)
            .updateCurrentMessages(listOf(UIMessage.assistant("草稿复测")))
        withPrimaryChat(chat, true) {
            val input = hasTestTag("chat_input")
            val draft = "第一行\n第二行\n第三行"
            awaitNode(input)
            // A real tap drives the idle -> focused spring through every frame before typing.
            compose.onNode(input, useUnmergedTree = true).performTouchInput { click() }
            compose.waitForIdle()
            compose.onNode(input, useUnmergedTree = true).performTextReplacement(draft)
            val expand = hasContentDescription("展开详细编辑")
            compose.waitUntil(
                10_000
            ) { compose.onAllNodes(expand, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(expand, useUnmergedTree = true).performClick()
            val full = hasTestTag("chat.editor.fullscreen")
            awaitNode(full)
            compose.onNode(full).assertIsDisplayed()
            val editor = hasTestTag("chat.editor.text")
            val updated = draft + "，未发送"
            compose.onNode(editor).performTextReplacement(updated)
            compose.onNode(hasTestTag("chat.editor.more")).performClick()
            val picker = hasText("选择窗口")
            awaitNode(picker)
            compose.waitForIdle()
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            compose.waitUntil(10_000) { compose.onAllNodes(picker).fetchSemanticsNodes().isEmpty() }
            compose.onNode(full).assertIsDisplayed()
            compose.onNode(editor and hasText(updated)).assertIsDisplayed()
            compose.onNode(hasContentDescription("关闭详细编辑")).performClick()
            compose.waitUntil(10_000) { compose.onAllNodes(full).fetchSemanticsNodes().isEmpty() }
            compose.onNode(input and hasText(updated), useUnmergedTree = true).assertIsDisplayed()
        }
    }

    @Test
    fun consecutivePermanentDeletionsLeaveNoRowOrGapBetweenSurvivingBubbles() {
        val owner = runBlocking { GlobalContext.get().get<SettingsStore>().awaitLoaded() }.assistantId
        val messages = (1..5).map { UIMessage.user("消息" + it) }
        val chat = Conversation.ofId(Uuid.random(), assistantId = owner).updateCurrentMessages(messages)
        val deleted = chat.deleteMessage(messages[2].id)!!.deleteMessage(messages[3].id)!!
        withPrimaryChat(deleted) {
            awaitNode(hasText("消息5"))
            compose.onNode(hasText("此消息已永久删除")).assertDoesNotExist()
            fun bounds(label: String) = compose.onNode(hasText(label)).fetchSemanticsNode().boundsInRoot
            val first = bounds("消息1")
            val second = bounds("消息2")
            val last = bounds("消息5")
            assertEquals(second.top - first.bottom, last.top - second.bottom, 1f)
        }
    }

    @Test
    fun expandingFloatingReplyFromHomeOpensPrimaryChatAndFitsShortTextOnOneLine() {
        val assistantId = runBlocking { GlobalContext.get().get<SettingsStore>().awaitLoaded() }.assistantId
        val chat = Conversation.ofId(Uuid.random(), assistantId = assistantId).updateCurrentMessages(
            listOf(UIMessage.user("测试"), UIMessage.assistant("收到，测试正常。")),
        )
        withPrimaryChat(chat) { scenario ->
            compose.onNode(hasTestTag("software.axis.home")).performClick()
            scenario.onActivity { activity ->
                activity.startActivity(me.rerere.rikkahub.floatingConversationIntent(activity, chat.id.toString()))
            }
            val reply = hasText("收到，测试正常。")
            awaitNode(reply)
            compose.onNode(hasTestTag("software.axis.chat")).assertIsDisplayed()
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            compose.onNode(reply, useUnmergedTree = true).performSemanticsAction(
                androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult,
            ) { get -> get(layouts) }
            assertEquals(1, layouts.single().lineCount)
        }
    }

    @Test
    fun softwareChatPlacesPortraitsBesideBubblesWithModelIconsHidden() {
        val store = GlobalContext.get().get<SettingsStore>()
        val previous = runBlocking { store.awaitLoaded() }
        val assistant = Assistant(name = "Fixture", avatar = Avatar.Emoji("🌙"), useAssistantAvatar = true)
        val chat = Conversation.ofId(Uuid.random(), assistantId = assistant.id).updateCurrentMessages(
            listOf(
                UIMessage.user("嗯。明天 再聊…"),
                UIMessage.user("嗯。 明天 再聊..."),
                UIMessage.assistant("收到，测试正常。"),
            ),
        )
        try {
            runBlocking {
                store.update {
                    it.copy(
                        assistants = it.assistants + assistant,
                        assistantId = assistant.id,
                        displaySetting = it.displaySetting.copy(
                            showUserAvatar = true,
                            showModelIcon = false,
                            showModelName = false,
                            showAssistantBubble = true,
                            userAvatar = Avatar.Emoji("☀️"),
                            userNickname = "隐藏的己方名称"
                        ),
                    )
                }
            }
            withPrimaryChat(chat) {
                for ((index, node) in chat.messageNodes.withIndex()) {
                    val inRow = hasAnyAncestor(hasTestTag("chat.node.${node.id}"))
                    val incoming = index == chat.messageNodes.lastIndex
                    val avatar = inRow and hasText(if (incoming) "🌙" else "☀️")
                    val bubble = inRow and hasTestTag("chat.bubble")
                    awaitNode(avatar)
                    val portrait = compose.onNode(avatar).fetchSemanticsNode().boundsInRoot
                    val frame = compose.onNode(bubble).fetchSemanticsNode().boundsInRoot
                    assertTrue(portrait.top < frame.bottom && frame.top < portrait.bottom)
                    assertTrue(if (incoming) portrait.right <= frame.left else frame.right <= portrait.left)
                }
                for (sample in listOf("嗯。明天 再聊…", "嗯。 明天 再聊...", "收到，测试正常。")) {
                    val lines = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                    compose.onNode(hasText(sample), useUnmergedTree = true).performSemanticsAction(
                        androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult,
                    ) { get -> get(lines) }
                    assertEquals(sample, 1, lines.single().lineCount)
                    assertTrue(!lines.single().hasVisualOverflow)
                }
                fun bubbleAt(index: Int) = compose.onNode(
                    hasTestTag("chat.bubble") and hasAnyAncestor(hasTestTag("chat.node." + chat.messageNodes[index].id))
                ).fetchSemanticsNode().boundsInRoot
                val gapPx = 10f * compose.density.density
                assertEquals(gapPx, bubbleAt(1).top - bubbleAt(0).bottom, 1f)
                assertEquals(14f * compose.density.density, bubbleAt(2).top - bubbleAt(1).bottom, 1f)
                compose.onNode(hasText("隐藏的己方名称")).assertDoesNotExist()
                if (InstrumentationRegistry.getArguments().getString("captureAtlas") == "true") {
                    captureJourneyWindow("atlas-bubbles.png")
                }
                runBlocking {
                    store.update {
                        it.copy(
                            displaySetting = it.displaySetting.copy(showAssistantBubble = false)
                        )
                    }
                }
                awaitNode(hasTestTag("chat.plainText"))
                compose.onNode(hasText("🌙")).assertIsDisplayed()
            }
        } finally {
            runBlocking {
                store.update {
                    it.copy(
                        assistants = previous.assistants,
                        assistantId = previous.assistantId,
                        displaySetting = previous.displaySetting
                    )
                }
            }
        }
    }

    @Test
    fun actualManualCompressionFallsIntoTheCommittedOneLineRecord() = compressionLandingJourney(false)

    @Test
    fun actualQuietCompressionReservesEarlierRowWhileLaterChatContinues() = compressionLandingJourney(true)

    private fun compressionLandingJourney(background: Boolean) {
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val prior = runBlocking { store.awaitLoaded() }
        val repository = koin.get<ConversationRepository>()
        val service = koin.get<ChatService>()
        CompressionLandingFixture().use { fixture ->
            val assistant = Assistant(name = "真实压缩验收", chatModelId = fixture.model.id,
                streamOutput = false, localTools = emptyList(), autoConsolidateMemory = false)
            val ref = me.rerere.rikkahub.data.datastore.ModelCandidateRef(fixture.provider.id, fixture.model.id)
            val chat = Conversation.ofId(Uuid.random(), assistantId = assistant.id)
                .copy(title = "本地压缩样本", config = ConversationConfig(
                    chatModelId = fixture.model.id, windowTokenBudget = if (background) 16_000 else null,
                ))
                .updateCurrentMessages((0 until 8).map {
                    // The real pressure gate requires meaningful raw history, not
                    // merely a large reported context receipt from schemas/prefix.
                    // Keep the actual compression boundary compact and build genuine
                    // hot tokens into the older part of the synthetic conversation.
                    val text = "压缩原话 $it" + if (background && it < 4)
                        ("\n合成旧对话中的原始内容保留在本机。".repeat(50)) else ""
                    (if (it % 2 == 0) UIMessage.user(text) else UIMessage.assistant(text)).copy(
                        createdAt = kotlinx.datetime.LocalDateTime(2025, 2, 1, 0, it))
                })
            try {
                runBlocking {
                    store.update {
                        it.copy(assistants = it.assistants + assistant, assistantId = assistant.id,
                            chatModelId = fixture.model.id, fastModelId = fixture.model.id,
                            providers = listOf(fixture.provider), enableAutoTitle = false, enableSuggestion = false,
                            enableAutoCompress = background, enableProactiveCompress = background,
                            autoCompressTokenThreshold = 8_000, autoCompressHeadroomTokens = 8_000, compressKeepRecentMessages = 0,
                            displaySetting = it.displaySetting.copy(enableAutoScroll = true))
                            .withOrderedPool(me.rerere.rikkahub.data.datastore.ModelOperation.CHAT, listOf(ref), listOf(ref))
                            .withOrderedPool(me.rerere.rikkahub.data.datastore.ModelOperation.COMPRESSION, listOf(ref), listOf(ref))
                    }
                }
                withPrimaryChat(chat) { scenario ->
                    val live = service.getConversationFlow(chat.id)
                    val timeline = compose.onNode(hasTestTag("chat.timeline"))
                    fun currentCheckpoint() = live.value.messageNodes.firstOrNull { it.currentMessage.isContextCheckpoint }
                    fun reply(text: String) = live.value.messageNodes.lastOrNull { it.currentMessage.toText().startsWith(text) }
                    fun send(text: String) {
                        compose.onNode(hasTestTag("chat_input"), useUnmergedTree = true).performTextReplacement(text)
                        compose.onNode(hasTestTag("chat_send_button"), useUnmergedTree = true).performTouchInput { click() }
                    }
                    awaitNode(hasTestTag("chat.node.${chat.messageNodes.last().id}"))
                    if (!background) {
                        // The preview intentionally has continuous shader/ink motion.
                        // A real device recording showed the confirm button visible
                        // while Espresso tried to auto-advance an infinite animation.
                        // Keep the real UI entry; drive finite sampled frame time just
                        // as the existing compression component journey does.
                        compose.mainClock.autoAdvance = false
                        compose.onNode(hasTestTag("chat.compression.toggle")).performClick()
                        compose.mainClock.advanceTimeBy(480)
                        val confirm = compose.onNode(hasTestTag("chat.compression.confirm"))
                        confirm.assertIsDisplayed().assertIsEnabled().performClick()
                        compose.mainClock.advanceTimeBy(80)
                    } else {
                        val hot = me.rerere.rikkahub.data.ai.ContextComposer.estimateTokens(chat.currentMessages)
                        assertTrue("Quiet fixture must contain meaningful raw history: hot=$hot", hot >= 2_000)
                        assertTrue("Fixture must satisfy the production proactive gate",
                            me.rerere.rikkahub.service.shouldCompressHistory(
                                hot = hot, actual = 12_020, window = null, budget = 8_000,
                                manualLimit = me.rerere.rikkahub.service.proactiveCompressionThreshold(16_000, 8_000),
                            ))
                        send("开启后台压缩的原话")
                    }
                    compose.waitUntil(25_000) {
                        fixture.failure?.let { throw AssertionError("本地压缩供应商", it) }
                        fixture.summaryRequested.count == 0L
                    }
                    // The actual summary HTTP request is still suspended. A second live
                    // conversation must be able to proceed in the no-sensation case.
                    var followingKey: Uuid? = null
                    var earlierKey: Uuid? = null
                    var beforeY: Float? = null
                    var beforeGap: Float? = null
                    fun rowY(key: Uuid): Float? = compose.onAllNodes(hasTestTag("chat.node.$key"))
                        .fetchSemanticsNodes().singleOrNull()?.positionInRoot?.y
                    if (background) {
                        assertEquals(1, fixture.chats.get())
                        send("正在压缩时继续说的话")
                        compose.waitUntil(25_000) { reply(fixture.secondReply.take(15)) != null }
                        runBlocking {
                            kotlinx.coroutines.withTimeout(15_000) {
                                service.getGenerationJobStateFlow(chat.id).first { it == null || it.isCompleted }
                            }
                        }
                        assertEquals(2, fixture.chats.get())
                        val earlier = requireNotNull(reply(fixture.firstReply))
                        val following = requireNotNull(reply("正在压缩时继续说的话"))
                        followingKey = following.id
                        earlierKey = earlier.id
                        timeline.performScrollToKey(earlier.id)
                        awaitNode(hasTestTag("chat.node.${following.id}"))
                        beforeY = compose.onNode(hasTestTag("chat.node.${following.id}")).assertIsDisplayed()
                            .fetchSemanticsNode().positionInRoot.y
                        beforeGap = requireNotNull(beforeY) - requireNotNull(rowY(earlier.id))
                    }
                    // Observe real intermediate Android frames, not a mock image.
                    compose.mainClock.autoAdvance = false
                    compose.mainClock.advanceTimeBy(32)
                    compose.captureJourneyFrame(if (background) "v1256-quiet-before.png" else "v1256-manual-before.png")
                    fixture.releaseSummary.countDown()
                    val markerHeights = mutableListOf<Float>()
                    val followingPositions = mutableListOf<Float>()
                    val boundaryGaps = mutableListOf<Float>()
                    var sawFlight = false
                    var shot = false
                    try {
                        for (frame in 0 until 320) {
                            compose.mainClock.advanceTimeBy(32)
                            SystemClock.sleep(22)
                            fixture.failure?.let { throw AssertionError("本地压缩供应商", it) }
                            val cp = currentCheckpoint()
                            if (cp != null) {
                                val id = cp.currentMessage.id.toString()
                                val marker = compose.onAllNodes(hasTestTag("chat.checkpoint.marker.$id")).fetchSemanticsNodes().singleOrNull()
                                marker?.let { markerHeights += it.boundsInRoot.height }
                                followingKey?.let { key ->
                                    rowY(key)?.let { y ->
                                        followingPositions += y
                                        earlierKey?.let(::rowY)?.let { earlierY ->
                                            boundaryGaps += y - earlierY
                                        }
                                    }
                                }
                                val tag = if (background) "chat.checkpoint.docking.$id" else "chat.compression.flight.$id"
                                if (compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()) {
                                    sawFlight = true
                                    if (!shot) {
                                        compose.captureJourneyFrame(if (background) "v1256-quiet-flight.png" else "v1256-manual-flight.png")
                                        shot = true
                                    }
                                } else if (sawFlight && marker != null) {
                                    // Outcome observed at the actual marker; let all final
                                    // frames settle before checking height and row positions.
                                    compose.mainClock.advanceTimeBy(600)
                                    break
                                }
                            }
                        }
                    } finally {
                        compose.mainClock.autoAdvance = true
                    }
                    assertTrue("Durable checkpoint never reached real visible landing", sawFlight)
                    val checkpoint = requireNotNull(currentCheckpoint())
                    val marker = compose.onNode(hasTestTag("chat.checkpoint.marker.${checkpoint.currentMessage.id}"))
                    val height = marker.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.height
                    assertTrue("Actual line reservation must grow before settling: $markerHeights height=$height",
                        markerHeights.any { it > 0f && it < height - 2f })
                    assertEquals(1, fixture.compressions.get())
                    val persisted = runBlocking { requireNotNull(repository.getConversationById(chat.id)) }
                    val i = persisted.messageNodes.indexOfFirst { it.id == checkpoint.id }
                    assertTrue(i > 0)
                    assertEquals(fixture.summary, checkpoint.currentMessage.toText())
                    val rows = koin.get<AppDatabase>().openHelper.readableDatabase.query(
                        androidx.sqlite.db.SimpleSQLiteQuery(me.rerere.rikkahub.data.repository.IMPORTED_HISTORY_SQL,
                            arrayOf(chat.id.toString(), assistant.id.toString(), chat.id.toString(), "[]"))
                    ).use { c ->
                        buildList { while (c.moveToNext()) add(c.getString(c.getColumnIndexOrThrow("id"))) }
                    }
                    assertEquals(persisted.messageNodes.map { it.id.toString() }, rows)
                    if (background) {
                        assertTrue("The visible later message must be pushed by the spring reservation: $followingPositions from $beforeY",
                            followingPositions.any { it > requireNotNull(beforeY) + 5f })
                        val oldGap = requireNotNull(beforeGap)
                        val settledGap = requireNotNull(rowY(requireNotNull(followingKey))) -
                            requireNotNull(rowY(requireNotNull(earlierKey)))
                        assertTrue("Following message must move gradually relative to its source: $boundaryGaps old=$oldGap",
                            boundaryGaps.any { it > oldGap + 2f && it < oldGap + height - 2f })
                        assertEquals("Exactly one row; no invented date, extra speaker gap or double insertion",
                            height, settledGap - oldGap, 4f)
                        assertEquals("正在压缩时继续说的话", persisted.messageNodes[i + 1].currentMessage.toText())
                        assertEquals(fixture.secondReply, persisted.messageNodes[i + 2].currentMessage.toText())
                    }
                    compose.captureJourneyFrame(if (background) "v1256-quiet-landed.png" else "v1256-manual-landed.png")
                    scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
                    scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
                    compose.waitForIdle()
                    compose.onNode(hasTestTag("chat.compression.flight.${checkpoint.currentMessage.id}")).assertDoesNotExist()
                    compose.onNode(hasTestTag("chat.checkpoint.docking.${checkpoint.currentMessage.id}")).assertDoesNotExist()
                    assertEquals(1, fixture.compressions.get())
                }
            } finally {
                compose.mainClock.autoAdvance = true
                fixture.releaseSummary.countDown()
                runBlocking { store.update { prior } }
            }
        }
    }

    @Test
    fun longUnifiedTimelineKeepsLatestOrExactReadingKeyAcrossStreamingAndRoomRefresh() {
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val repository = koin.get<ConversationRepository>()
        val service = koin.get<ChatService>()
        val prior = runBlocking { store.awaitLoaded() }
        TimelineStreamFixture().use { fixture ->
            val assistant = Assistant(name = "跨页滚动验收", chatModelId = fixture.model.id,
                streamOutput = true, localTools = emptyList(), contextMessageLimit = 30,
                autoConsolidateMemory = false)
            val modelRef = me.rerere.rikkahub.data.datastore.ModelCandidateRef(fixture.provider.id, fixture.model.id)
            fun row(index: Int, day: Int, prefix: String): UIMessage {
                val text = "$prefix $index " + "可变高度的原文。".repeat(index % 13)
                val msg = if (index % 2 == 0) UIMessage.user(text) else UIMessage.assistant(text)
                return msg.copy(createdAt = kotlinx.datetime.LocalDateTime(2025, 2, day, index / 60, index % 60),
                    parts = if (index % 7 == 0) msg.parts + UIMessagePart.Text("第二个段落 $index") else msg.parts)
            }
            val old = Conversation.ofId(Uuid.random(), assistantId = assistant.id)
                .copy(title = "旧窗合成样本").updateCurrentMessages((0 until 88).map { row(it, 1, "跨窗") })
            val chat = Conversation.ofId(Uuid.random(), assistantId = assistant.id)
                .copy(title = "主线合成样本", config = ConversationConfig(chatModelId = fixture.model.id))
                .updateCurrentMessages((0 until 218).map { row(it, 2, "主线") })
            val list = compose.onNode(hasTestTag("chat.timeline"))
            fun tag(index: Int) = hasTestTag("chat.node.${chat.messageNodes[index].id}")
            fun evidence(): String {
                val read = list.fetchSemanticsNode().config[me.rerere.rikkahub.ui.pages.chat.ReadingViewportEvidenceKey]
                return compose.runOnIdle { read() }
            }
            fun latest() {
                val total = Regex("totalItems=(\\d+)").find(evidence())!!.groupValues[1].toInt()
                list.performScrollToIndex(total - 1)
            }
            fun assertTail(id: Uuid) {
                val marker = hasTestTag("chat.node.$id")
                compose.waitUntil(25_000) {
                    compose.onAllNodes(marker).fetchSemanticsNodes().isNotEmpty() &&
                        compose.onNode(marker).isDisplayed() && evidence().contains("ScrollBottomKey")
                }
                compose.onNode(marker).assertIsDisplayed()
            }
            fun waitReply(turn: Int): MessageNode {
                val live = service.getConversationFlow(chat.id)
                compose.waitUntil(25_000) {
                    fixture.failure?.let { throw AssertionError("Loopback stream failed", it) }
                    live.value.messageNodes.lastOrNull()?.currentMessage?.toText()?.contains("结束-$turn") == true
                }
                runBlocking {
                    kotlinx.coroutines.withTimeout(20_000) {
                        service.getGenerationJobStateFlow(chat.id).first { it == null || it.isCompleted }
                    }
                }
                return requireNotNull(live.value.messageNodes.lastOrNull())
            }
            fun invalidateOldPage(idle: Boolean = true) {
                runBlocking {
                    val dao = koin.get<AppDatabase>().messageNodeDao()
                    val data = dao.getNodesOfConversation(old.id.toString()).first()
                    dao.update(data.copy(messages = data.messages))
                }
                if (idle) compose.waitForIdle()
            }
            try {
                runBlocking {
                    store.update { it.copy(assistants = it.assistants + assistant, assistantId = assistant.id,
                        chatModelId = fixture.model.id, providers = listOf(fixture.provider),
                        enableAutoTitle = false, enableSuggestion = false,
                        displaySetting = it.displaySetting.copy(enableAutoScroll = true)).withOrderedPool(
                        me.rerere.rikkahub.data.datastore.ModelOperation.CHAT, listOf(modelRef), listOf(modelRef)) }
                    repository.insertConversation(old)
                }
                withPrimaryChat(chat) { scenario ->
                    assertTail(chat.messageNodes.last().id)
                    invalidateOldPage()
                    assertTail(chat.messageNodes.last().id)
                    compose.onNode(hasTestTag("chat_input"), useUnmergedTree = true).performTextReplacement("第一轮合成流")
                    compose.onNode(hasTestTag("chat_send_button"), useUnmergedTree = true).performTouchInput { click() }
                    val firstReply = waitReply(1)
                    assertTail(firstReply.id)
                    compose.captureJourneyFrame("v1256-latest-after-stream.png")

                    // Read across the original 64-row page, then trigger real Room refresh
                    // and a second streaming reply while the main timeline is parked.
                    list.performScrollToIndex(0)
                    compose.waitUntil(25_000) {
                        list.fetchSemanticsNode().config[SemanticsProperties.IndexForKey](chat.messageNodes[115].id) >= 0
                    }
                    list.performScrollToKey(chat.messageNodes[115].id)
                    awaitNode(tag(115))
                    compose.waitForIdle()
                    val anchorY = compose.onNode(tag(115)).assertIsDisplayed().fetchSemanticsNode().positionInRoot.y
                    compose.captureJourneyFrame("v1256-reading-before-refresh.png")
                    fun readStable() {
                        compose.waitUntil(25_000) {
                            val item = compose.onAllNodes(tag(115)).fetchSemanticsNodes().singleOrNull()
                            item != null && kotlin.math.abs(item.positionInRoot.y - anchorY) <= 2f
                        }
                        assertEquals(anchorY, compose.onNode(tag(115)).assertIsDisplayed().fetchSemanticsNode().positionInRoot.y, 2f)
                    }
                    invalidateOldPage()
                    readStable()
                    service.sendMessage(chat.id, listOf(UIMessagePart.Text("第二轮后台合成流")))
                    val secondReply = waitReply(2)
                    readStable()
                    scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
                    invalidateOldPage(idle = false)
                    scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
                    readStable()
                    compose.captureJourneyFrame("v1256-reading-after-refresh.png")
                    latest()
                    assertTail(secondReply.id)
                    compose.captureJourneyFrame("v1256-return-to-real-latest.png")
                    assertEquals(2, fixture.requests.get())
                }
            } finally {
                runBlocking {
                    service.deleteConversation(old.id)
                    store.update { prior }
                }
            }
        }
    }

    @Test
    fun coldLongHistoryAndDeliberateSendExposeUserAndLiveDeltaBeforeTerminal() {
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val repository = koin.get<ConversationRepository>()
        val service = koin.get<ChatService>()
        val prior = runBlocking { store.awaitLoaded() }
        TimelineStreamFixture(gatedTurn = 1, maxTurns = 1).use { fixture ->
            val assistant = Assistant(name = "长历史可见性验收", chatModelId = fixture.model.id,
                streamOutput = true, localTools = emptyList(), contextMessageLimit = 30, autoConsolidateMemory = false)
            val ref = me.rerere.rikkahub.data.datastore.ModelCandidateRef(fixture.provider.id, fixture.model.id)
            fun row(i: Int, month: Int, day: Int, prefix: String): UIMessage {
                val text = "$prefix $i " + "合成历史内容。".repeat(2 + i % 15)
                return (if (i % 2 == 0) UIMessage.user(text) else UIMessage.assistant(text)).copy(
                    createdAt = kotlinx.datetime.LocalDateTime(2025, month, day, i / 60, i % 60))
            }
            // The real global archive spans thousands of rows across windows,
            // while the current conversation has its own bounded local tail.
            val archive = List(8) { d ->
                Conversation.ofId(Uuid.random(), assistantId = assistant.id)
                    .copy(title = "合成旧窗 $d")
                    .updateCurrentMessages((0 until 256).map { row(it, 1, d + 1, "旧窗$d") })
            }
            val chat = Conversation.ofId(Uuid.random(), assistantId = assistant.id)
                .copy(title = "合成主叙说", config = ConversationConfig(chatModelId = fixture.model.id))
                .updateCurrentMessages((0 until 512).map { row(it, 2, 1, "主线") })
            val timeline = compose.onNode(hasTestTag("chat.timeline"))
            fun marker(id: Uuid) = hasTestTag("chat.node.$id")
            fun evidence(): String {
                val read = timeline.fetchSemanticsNode().config[me.rerere.rikkahub.ui.pages.chat.ReadingViewportEvidenceKey]
                return compose.runOnIdle { read() }
            }
            fun visible(id: Uuid) {
                val tag = marker(id)
                compose.waitUntil(25_000) {
                    compose.onAllNodes(tag).fetchSemanticsNodes().size == 1 && compose.onNode(tag).isDisplayed()
                }
                compose.onNode(tag).assertIsDisplayed()
            }
            fun isActualTail() = evidence().contains("ScrollBottomKey")
            fun invalidateOldPage() = runBlocking {
                val dao = koin.get<AppDatabase>().messageNodeDao()
                val old = dao.getNodesOfConversation(archive.first().id.toString()).first()
                dao.update(old.copy(messages = old.messages))
            }
            val outgoing = "从旧页主动说出的合成新话"
            val live = service.getConversationFlow(chat.id)
            try {
                runBlocking {
                    store.update { it.copy(assistants = it.assistants + assistant, assistantId = assistant.id,
                        chatModelId = fixture.model.id, providers = listOf(fixture.provider),
                        enableAutoTitle = false, enableSuggestion = false,
                        displaySetting = it.displaySetting.copy(enableAutoScroll = true)).withOrderedPool(
                        me.rerere.rikkahub.data.datastore.ModelOperation.CHAT, listOf(ref), listOf(ref)) }
                    archive.forEach { repository.insertConversation(it) }
                }
                withPrimaryChat(chat) { scenario ->
                    // Neither initial local projection nor the eventual complete
                    // latest page may strand the reader at a placeholder.
                    visible(chat.messageNodes.last().id)
                    compose.captureJourneyFrame("v1260-cold-local-tail.png")
                    compose.waitUntil(25_000) { isActualTail() }
                    visible(chat.messageNodes.last().id)
                    val total = Regex("totalItems=(\\d+)").find(evidence())!!.groupValues[1].toInt()
                    check(total in 64..70) { "Cold latest expanded the entire history instead of one page: $total" }

                    // The real reader requests an older page; automatic refresh
                    // preserves its exact stable key and physical screen offset.
                    timeline.performScrollToIndex(0)
                    compose.waitUntil(25_000) {
                        timeline.fetchSemanticsNode().config[SemanticsProperties.IndexForKey](chat.messageNodes[420].id) >= 0
                    }
                    timeline.performScrollToKey(chat.messageNodes[420].id)
                    visible(chat.messageNodes[420].id)
                    val y = compose.onNode(marker(chat.messageNodes[420].id)).fetchSemanticsNode().positionInRoot.y
                    invalidateOldPage()
                    compose.waitUntil(25_000) {
                        val n = compose.onAllNodes(marker(chat.messageNodes[420].id)).fetchSemanticsNodes().singleOrNull()
                        n != null && kotlin.math.abs(n.positionInRoot.y - y) <= 2f
                    }
                    assertEquals(y, compose.onNode(marker(chat.messageNodes[420].id)).assertIsDisplayed()
                        .fetchSemanticsNode().positionInRoot.y, 2f)
                    compose.captureJourneyFrame("v1260-reading-before-deliberate-send.png")

                    // Send through the user's actual input and click target, with
                    // the provider held before even one visible response delta.
                    compose.onNode(hasTestTag("chat_input"), useUnmergedTree = true).performTextReplacement(outgoing)
                    compose.onNode(hasTestTag("chat_send_button"), useUnmergedTree = true).performTouchInput { click() }
                    compose.waitUntil(25_000) {
                        fixture.failure?.let { throw AssertionError("Loopback failure", it) }
                        fixture.requests.get() == 1 && live.value.messageNodes.any { it.currentMessage.toText() == outgoing }
                    }
                    val user = live.value.messageNodes.single { it.currentMessage.toText() == outgoing }
                    visible(user.id)
                    compose.onNode(hasText(outgoing, substring = true) and
                        (marker(user.id) or hasAnyAncestor(marker(user.id)))).assertIsDisplayed()
                    check(live.value.messageNodes.none { it.currentMessage.toText().contains("真实流片 0") })
                    compose.captureJourneyFrame("v1260-outgoing-visible-before-first-delta.png")
                    fixture.releaseFirstDelta()
                    // First stream delta must actually be visible while the
                    // terminal response is withheld, not only after final Room save.
                    compose.waitUntil(25_000) {
                        fixture.failure?.let { throw AssertionError("Loopback failure", it) }
                        live.value.messageNodes.lastOrNull()?.currentMessage?.toText()?.contains("真实流片 0") == true
                    }
                    val reply = requireNotNull(live.value.messageNodes.lastOrNull())
                    visible(reply.id)
                    val firstText = hasText("真实流片 0", substring = true) and
                        (marker(reply.id) or hasAnyAncestor(marker(reply.id)))
                    awaitNode(firstText)
                    compose.onNode(firstText).assertIsDisplayed()
                    check(!reply.currentMessage.toText().contains("结束-1"))
                    repeat(4) {
                        invalidateOldPage()
                        compose.waitForIdle()
                        compose.onNode(marker(reply.id)).assertIsDisplayed()
                        compose.onNode(firstText).assertIsDisplayed()
                    }
                    compose.captureJourneyFrame("v1260-stream-visible-before-terminal.png")
                    fixture.releaseTerminal()
                    compose.waitUntil(25_000) {
                        live.value.messageNodes.lastOrNull()?.currentMessage?.toText()?.contains("结束-1") == true
                    }
                    runBlocking {
                        kotlinx.coroutines.withTimeout(20_000) {
                            service.getGenerationJobStateFlow(chat.id).first { it == null || it.isCompleted }
                        }
                    }
                    val final = requireNotNull(live.value.messageNodes.lastOrNull())
                    assertEquals(reply.id, final.id)
                    visible(final.id)
                    compose.waitUntil(25_000) { isActualTail() }
                    assertEquals(1, fixture.requests.get())
                    assertEquals(1, live.value.messageNodes.count { it.id == user.id })
                    assertEquals(1, live.value.messageNodes.count { it.id == final.id })
                    // Actual axis navigation and Activity re-entry retain the
                    // newly committed end, not the old reader anchor.
                    compose.onNode(hasTestTag("software.axis.memory")).performClick()
                    awaitNode(hasTestTag("memory.galaxy.canvas"))
                    invalidateOldPage()
                    compose.onNode(hasTestTag("software.axis.chat")).performClick()
                    visible(final.id)
                    compose.waitUntil(25_000) { isActualTail() }
                    scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
                    invalidateOldPage()
                    scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
                    visible(final.id)
                    compose.waitUntil(25_000) { isActualTail() }
                    compose.captureJourneyFrame("v1260-terminal-tail-after-return.png")
                }
            } finally {
                fixture.releaseFirstDelta()
                fixture.releaseTerminal()
                runBlocking {
                    archive.forEach { service.deleteConversation(it.id) }
                    store.update { prior }
                }
            }
        }
    }

    @Test
    fun resumeKeepsTheTailOrTheMessageBeingRead() {
        val owner = runBlocking { GlobalContext.get().get<SettingsStore>().awaitLoaded().assistantId }
        val chat = Conversation.ofId(Uuid.random(), assistantId = owner)
            .updateCurrentMessages((0 until 200).map { UIMessage.user("阅读位置 $it") })
        fun node(index: Int) = hasTestTag("chat.node.${chat.messageNodes[index].id}")
        withPrimaryChat(chat) { scenario ->
            fun resume() {
                compose.waitForIdle()
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
                compose.waitForIdle()
            }
            awaitNode(node(199))
            resume()
            compose.onNode(node(199)).assertIsDisplayed()
            compose.onNode(hasTestTag("chat.timeline")).performScrollToKey(chat.messageNodes[156].id)
            val anchor = compose.onNode(node(158))
            val before = anchor.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
            resume()
            assertEquals(before, anchor.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top, 2f)
        }
    }

    @Test
    fun switchingBetweenNarrationAndMemoryKeepsTheTailAndReadingAnchor() {
        val owner = runBlocking { GlobalContext.get().get<SettingsStore>().awaitLoaded().assistantId }
        val chat = Conversation.ofId(Uuid.random(), assistantId = owner)
            .updateCurrentMessages((0 until 200).map { UIMessage.user("切换页面位置 $it") })
        fun node(index: Int) = hasTestTag("chat.node.${chat.messageNodes[index].id}")
        withPrimaryChat(chat) {
            fun switchAwayAndBack() {
                val memory = hasTestTag("software.axis.memory")
                val narration = hasTestTag("software.axis.chat")
                awaitNode(memory)
                compose.onNode(memory).performClick()
                compose.onNode(memory).assertIsSelected()
                // A Room write while the narration axis is suspended invalidates its
                // Paging generation, even if the visible message has not changed.
                val dao = GlobalContext.get().get<AppDatabase>().messageNodeDao()
                runBlocking {
                    val row = dao.getNodesOfConversation(chat.id.toString()).first()
                    dao.update(row.copy(messages = row.messages))
                }
                compose.waitForIdle()
                awaitNode(narration)
                compose.onNode(narration).performClick()
                compose.onNode(narration).assertIsSelected()
            }
            awaitNode(node(199))
            switchAwayAndBack()
            awaitNode(node(199))
            compose.onNode(node(199)).assertIsDisplayed()

            compose.onNode(hasTestTag("chat.timeline")).performScrollToKey(chat.messageNodes[156].id)
            val anchor = compose.onNode(node(158))
            val before = anchor.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
            switchAwayAndBack()
            awaitNode(node(158))
            assertEquals(before, anchor.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top, 2f)
        }
    }

    @Test
    fun returningFromMemorySettingsAndRecreatingKeepsNarrationViewport() {
        val lastPhase = java.util.concurrent.atomic.AtomicReference("fixture begin")
        val lastProgress = java.util.concurrent.atomic.AtomicLong(SystemClock.uptimeMillis())
        fun phase(label: String) {
            lastPhase.set(label)
            lastProgress.set(SystemClock.uptimeMillis())
            android.util.Log.i("PreflightViewport", "settings-restore: $label")
        }
        // This watchdog observes the real UI/test threads without touching the
        // Compose clock, navigation stack, app state, or input. Both manual and
        // automatic clock fixtures stalled after a dispatched workbench Back
        // (artifacts 18248899951 / 18252605968); capture the actual blocked stacks
        // before the runner's outer timeout so we do not guess at a fix.
        val testThread = Thread.currentThread()
        val watchdog = java.util.Timer("viewport-stall-diagnostics", true)
        val dump = object : java.util.TimerTask() {
            private var lastDumpPhase: String? = null
            override fun run() {
                val label = lastPhase.get()
                if (SystemClock.uptimeMillis() - lastProgress.get() < 30_000 || label == lastDumpPhase) return
                lastDumpPhase = label
                android.util.Log.w("PreflightViewport", "STALL after: $label")
                Thread.getAllStackTraces().entries
                    .sortedBy { it.key.name }
                    .forEach { (thread, trace) ->
                        if (thread == testThread || thread.name == "main" ||
                            thread.state == Thread.State.BLOCKED || thread.name.contains("Render", ignoreCase = true) ||
                            thread.name.contains("DefaultDispatcher", ignoreCase = true) ||
                            thread.name.contains("Choreographer", ignoreCase = true)) {
                            android.util.Log.w("PreflightViewport", "THREAD ${thread.name} ${thread.state}")
                            trace.take(100).forEach { frame ->
                                android.util.Log.w("PreflightViewport", "  at $frame")
                            }
                        }
                    }
            }
        }
        watchdog.schedule(dump, 15_000L, 15_000L)
        try {
        phase("fixture begin")
        val owner = runBlocking { GlobalContext.get().get<SettingsStore>().awaitLoaded().assistantId }
        val chat = Conversation.ofId(Uuid.random(), assistantId = owner)
            .updateCurrentMessages((0 until 200).map { UIMessage.user("设置返回位置 $it") })
        fun node(index: Int) = hasTestTag("chat.node.${chat.messageNodes[index].id}")
        withPrimaryChat(chat) { scenario ->
            phase("primary chat open")
            var visit = 0
            fun visitMemorySettings() {
                visit++
                phase("visit $visit dock memory")
                val memory = hasTestTag("software.axis.memory")
                val narration = hasTestTag("software.axis.chat")
                awaitNode(memory)
                compose.onNode(memory).performClick()
                val settings = hasTestTag("memory.galaxy.settings")
                awaitNode(settings)
                phase("visit $visit memory map visible")
                compose.onNode(settings).performClick()
                // The workbench now separates processing and settings into folders.
                val settingsFolder = hasTestTag("memory.settings.settings")
                awaitNode(settingsFolder)
                phase("visit $visit settings folder visible")
                compose.onNode(settingsFolder).performClick()
                val baseSettings = hasTestTag("memory.settings.base")
                awaitNode(baseSettings)
                phase("visit $visit base entry visible")
                compose.onNode(baseSettings).performClick()
                awaitNode(hasText("记忆费用"))
                compose.onNode(hasText("记忆费用")).assertIsDisplayed()
                phase("visit $visit base settings shown, invalidating Room")
                val dao = GlobalContext.get().get<AppDatabase>().messageNodeDao()
                runBlocking {
                    val row = dao.getNodesOfConversation(chat.id.toString()).first()
                    dao.update(row.copy(messages = row.messages))
                }
                phase("visit $visit Room invalidated, awaiting idle")
                compose.waitForIdle()
                phase("visit $visit idle; backing out")
                // Keep the default automatic Compose clock during navigation. With
                // the manual clock paused, the workbench-to-map transition reached
                // the live galaxy viewport then stalled at an intermediate frame
                // (CI artifact 18248899951). The real device never freezes that
                // clock. Await each unique incoming page and the disappearance of the
                // outgoing page before taking the next real Back action.
                val back = hasTestTag("memory.management.back")
                val feePage = hasText("记忆费用")
                fun visiblePage(tag: SemanticsMatcher): Boolean =
                    compose.onAllNodes(tag).fetchSemanticsNodes().size == 1 &&
                        compose.onNode(tag).isDisplayed()
                fun routeHidden(tag: SemanticsMatcher): Boolean {
                    return when (compose.onAllNodes(tag).fetchSemanticsNodes().size) {
                        0 -> true
                        1 -> !compose.onNode(tag).isDisplayed()
                        else -> false // an animated duplicate is not a settled route
                    }
                }
                fun waitRouteGone(oldPage: SemanticsMatcher, choices: List<SemanticsMatcher>): SemanticsMatcher {
                    var settled: SemanticsMatcher? = null
                    compose.waitUntil(25_000) {
                        settled = if (routeHidden(oldPage)) {
                            choices.firstOrNull(::visiblePage)
                        } else null
                        settled != null
                    }
                    return requireNotNull(settled)
                }
                fun toolbarBack() {
                    // Both animated route entries may briefly expose the shared
                    // Back tag. Only dispatch a touch after one active toolbar
                    // exists, so no outgoing-transition hit can steal the event.
                    compose.waitUntil(25_000) { visiblePage(back) }
                    compose.onNode(back).assertIsDisplayed().performTouchInput { click() }
                }
                assertTrue("Navigation must run with the real advancing animation clock",
                    compose.mainClock.autoAdvance)
                compose.waitUntil(25_000) {
                    visiblePage(feePage) &&
                        routeHidden(baseSettings) &&
                        visiblePage(back)
                }
                compose.waitForIdle()
                captureJourneyWindow("v1256-settings-visit-$visit-before-back.png")
                var focused = false
                scenario.onActivity { host -> focused = host.hasWindowFocus() }
                phase("visit $visit focused=$focused before actual Back")
                assertTrue("Real Back requires a focused InfoSET Activity, not a system overlay", focused)
                if (visit == 1) {
                    InstrumentationRegistry.getInstrumentation().uiAutomation
                        .executeShellCommand("input keyevent 4").use { descriptor ->
                            android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).readBytes()
                        }
                    phase("visit $visit actual system Back dispatched")
                } else {
                    toolbarBack()
                    phase("visit $visit toolbar Back dispatched")
                }
                var at = waitRouteGone(feePage, listOf(baseSettings, settingsFolder, settings))
                if (at === baseSettings) {
                    phase("visit $visit intermediate settled, toolbar Back")
                    toolbarBack()
                    phase("visit $visit intermediate Back dispatched")
                    at = waitRouteGone(baseSettings, listOf(settingsFolder, settings))
                }
                if (at === settingsFolder) {
                    phase("visit $visit workbench root settled, toolbar Back")
                    toolbarBack()
                    phase("visit $visit workbench Back dispatched")
                    at = waitRouteGone(settingsFolder, listOf(settings))
                }
                assertTrue("Must exit workbench to the actual memory map", at === settings)
                val settingsBounds = compose.onNode(settings).assertIsDisplayed()
                    .fetchSemanticsNode().boundsInWindow
                scenario.onActivity { host ->
                    val decor = host.window.decorView
                    val insets = requireNotNull(ViewCompat.getRootWindowInsets(decor))
                        .getInsets(WindowInsetsCompat.Type.systemBars())
                    assertTrue("Star-map settings must clear the status bar",
                        settingsBounds.top >= insets.top - 2f)
                    assertTrue("Star-map settings must clear horizontal system bars",
                        settingsBounds.left >= insets.left - 2f &&
                            settingsBounds.right <= decor.width - insets.right + 2f)
                }
                captureJourneyWindow("v1256-settings-visit-$visit-returned-map.png")
                phase("visit $visit returned to actual memory map (safe-area verified)")
                compose.onNode(narration).assertIsDisplayed().performTouchInput { click() }
                waitRouteGone(settings, listOf(hasTestTag("chat.timeline")))
                compose.onNode(narration).assertIsSelected()
                phase("visit $visit narration selected")
            }
            awaitNode(node(199))
            visitMemorySettings()
            awaitNode(node(199))
            compose.onNode(node(199)).assertIsDisplayed()
            val list = compose.onNode(hasTestTag("chat.timeline"))
            fun readAt(index: Int) {
                phase("readAt $index begin")
                list.performScrollToKey(chat.messageNodes[index].id)
                val target = compose.onNode(node(index))
                // ScrollToIndex launches its movement asynchronously. Wait for
                // the one requested ID to become visible, without another scroll.
                compose.waitUntil(10_000) {
                    compose.onAllNodes(node(index)).fetchSemanticsNodes().isNotEmpty() && target.isDisplayed()
                }
                val aligned = target.assertIsDisplayed().fetchSemanticsNode().positionInRoot.y
                val slop = ViewConfiguration.get(InstrumentationRegistry.getInstrumentation().targetContext).scaledTouchSlop
                val distance = slop + 11f * compose.density.density
                list.performTouchInput {
                    down(center)
                    moveBy(Offset(0f, -distance / 2f), 150)
                    moveBy(Offset(0f, -distance / 2f), 150)
                    advanceEventTime(300)
                    moveBy(Offset.Zero)
                    up()
                }
                compose.waitForIdle()
                assertTrue("The reading offset must be non-zero",
                    target.assertIsDisplayed().fetchSemanticsNode().positionInRoot.y < aligned - 1f)
                phase("readAt $index actual nonzero offset")
            }
            fun viewportEvidence(): String {
                val read = compose.onAllNodes(hasTestTag("chat.timeline")).fetchSemanticsNodes().singleOrNull()
                    ?.config?.getOrNull(me.rerere.rikkahub.ui.pages.chat.ReadingViewportEvidenceKey)
                return if (read != null) compose.runOnIdle { read() } else "No active timeline"
            }
            fun assertRestored(index: Int, expectedY: Float, beforeEvidence: String) {
                phase("assertRestored $index expectedY=$expectedY")
                // A composed item alone need not be inside the new viewport yet.
                try {
                    compose.waitUntil(10_000) {
                        val restored = compose.onAllNodes(node(index)).fetchSemanticsNodes().singleOrNull()
                        restored != null && kotlin.math.abs(restored.positionInRoot.y - expectedY) <= 2f
                    }
                } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
                    val actual = compose.onAllNodes(node(index)).fetchSemanticsNodes().singleOrNull()?.positionInRoot?.y
                    val timeline = compose.onAllNodes(hasTestTag("chat.timeline")).fetchSemanticsNodes().singleOrNull()
                    val loaded = timeline?.config?.getOrNull(SemanticsProperties.IndexForKey)?.invoke(chat.messageNodes[index].id)
                    val selected = compose.onAllNodes(hasTestTag("software.axis.chat")).fetchSemanticsNodes()
                        .singleOrNull()?.config?.getOrNull(SemanticsProperties.Selected)
                    val tags = chat.messageNodes.mapIndexed { i, row -> "chat.node.${row.id}" to i }.toMap()
                    val visible = compose.onAllNodes(SemanticsMatcher("fixture rows") {
                        it.config.getOrNull(SemanticsProperties.TestTag)?.let { tag -> tags.containsKey(tag) } == true
                    }).fetchSemanticsNodes().map {
                        "${it.config.getOrNull(SemanticsProperties.TestTag)?.let { tag -> tags[tag] }}@${it.positionInRoot.y}"
                    }
                    throw AssertionError("Anchor $index expectedY=$expectedY actualY=$actual loadedIndex=$loaded narrationSelected=$selected timelineBounds=${timeline?.boundsInRoot} fixtureRows=$visible before=$beforeEvidence after=${viewportEvidence()}", failure)
                }
                assertEquals(expectedY, compose.onNode(node(index)).assertIsDisplayed()
                    .fetchSemanticsNode().positionInRoot.y, 2f)
                phase("assertRestored $index passed")
            }
            // Select the actual anchor, not another row that we assume is two
            // messages above it. Leave a non-zero reading offset to restore.
            readAt(158)
            val anchor = compose.onNode(node(158))
            val before = anchor.assertIsDisplayed().fetchSemanticsNode().positionInRoot.y
            val beforeEvidence = viewportEvidence()
            captureJourneyWindow("v1256-settings-reading-before-158.png")
            visitMemorySettings()
            assertRestored(158, before, beforeEvidence)
            captureJourneyWindow("v1256-settings-reading-after-158.png")
            // Leave the initial 64-row page. A new Pager starts at 136 again,
            // where the old local row index now points at a different message.
            phase("loading earlier page")
            list.performScrollToIndex(0)
            compose.waitUntil(10_000) {
                list.fetchSemanticsNode().config[SemanticsProperties.IndexForKey](chat.messageNodes[94].id) >= 0
            }
            readAt(94)
            val older = compose.onNode(node(94))
            val olderTop = older.assertIsDisplayed().fetchSemanticsNode().positionInRoot.y
            val beforeSettingsEvidence = viewportEvidence()
            captureJourneyWindow("v1256-settings-reading-before-94.png")
            visitMemorySettings()
            assertRestored(94, olderTop, beforeSettingsEvidence)
            captureJourneyWindow("v1256-settings-reading-after-94.png")
            val beforeRecreateEvidence = viewportEvidence()
            phase("Activity recreation begin")
            scenario.recreate()
            phase("Activity recreation returned")
            assertRestored(94, olderTop, beforeRecreateEvidence)
            captureJourneyWindow("v1256-settings-recreated-94.png")
            phase("journey passed")
        }
        phase("fixture cleanup complete")
        } finally {
            watchdog.cancel()
        }
    }

    @Test
    fun readTwoOlderPagesAndOpenAnArchivedQuote() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val owner = runBlocking { koin.get<SettingsStore>().awaitLoaded().assistantId }
        val messages = (0 until 200).map { UIMessage.user("历史消息 $it") }.toMutableList()
        val reference = UIMessageAnnotation.ReplyReference(
            targetMessageId = messages.first().id,
            targetRole = messages.first().role,
            speakerSnapshot = "引用",
            previewSnapshot = "查看最早的原文",
        )
        messages[20] = messages[20].copy(annotations = listOf(reference))
        val chat = Conversation.ofId(Uuid.random(), assistantId = owner).updateCurrentMessages(messages)
        val listTag = hasTestTag("chat.timeline")
        val list = compose.onNode(listTag)
        fun indexOf(i: Int) = list.fetchSemanticsNode().config[SemanticsProperties.IndexForKey](chat.messageNodes[i].id)
        fun row(i: Int) = hasTestTag("chat.node.${chat.messageNodes[i].id}")
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        val distance = context.resources.displayMetrics.density * 64f

        fun releaseDrag() = list.performTouchInput {
            advanceEventTime(300)
            moveBy(Offset.Zero)
            up()
        }

        fun dragForPage(oldStart: Int, restorePage: (() -> Unit)? = null) {
            // A Room update may briefly replace the Paging generation. Await
            // the exact same page before issuing the one real scroll; do not
            // mistake an empty interim semantics projection for its loaded page.
            compose.waitUntil(25_000) { indexOf(oldStart) == 0 }
            list.performScrollToIndex(6)
            val anchor = compose.onNode(row(oldStart + 8))
            compose.waitUntil(25_000) {
                indexOf(oldStart) == 0 &&
                    compose.onAllNodes(row(oldStart + 8)).fetchSemanticsNodes().size == 1 &&
                    anchor.isDisplayed()
            }
            assertEquals(0, indexOf(oldStart))
            val before = anchor.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
            list.performTouchInput {
                down(center)
                moveBy(Offset(0f, distance / 2))
                moveBy(Offset(0f, distance / 2))
            }
            var released = false
            try {
                var retryTop: Float? = null
                if (restorePage != null) {
                    val retry = hasText("加载旧消息失败，点此重试")
                    awaitNode(retry)
                    releaseDrag()
                    released = true
                    assertEquals(0, indexOf(oldStart))
                    assertEquals(-1, indexOf(oldStart - 1))
                    retryTop = anchor.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
                    compose.captureJourneyFrame("chat-history-retry.png")
                    captureJourneyWindow("v1256-history-retry.png")
                    restorePage()
                    compose.onNode(retry).performClick()
                }
                compose.waitUntil(25_000) { indexOf(oldStart - 64) == 0 }
                assertEquals(64, indexOf(oldStart))
                val after = anchor.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
                retryTop?.let { assertEquals("Retry moved the reading position", it, after, 1f) }
                val displacement = after - before
                assertTrue(
                    "Anchor moved by $displacement pixels after a $distance pixel drag",
                    displacement in (distance - slop - 3f)..(distance + 3f)
                )
                Log.i("ChatHistory", "Loaded page at ${oldStart - 64}, kept anchor ${oldStart + 8} (dy=$displacement)")
            } finally {
                if (!released) releaseDrag()
            }
        }

        withPrimaryChat(chat) {
            awaitNode(listTag)
            awaitNode(row(199))
            Log.i("ChatHistory", "Initial ordinary chat projection: tailIndex=${indexOf(199)} previousPageIndex=${indexOf(135)}")
            assertEquals(63, indexOf(199))
            assertEquals(-1, indexOf(135))
            val dao = koin.get<AppDatabase>().messageNodeDao()
            val repository = koin.get<ConversationRepository>()
            val row = runBlocking { dao.getNodesOfConversation(chat.id.toString()).first { it.nodeIndex == 100 } }
            // Deliberately invalidate UIMessage decoding, not SQLite's global
            // selected-message JSON projection. A syntactically truncated "{"
            // poisoned COUNT for *all* pages, including the already loaded tail
            // (artifact 18269458067), so the old-page retry was never exercised.
            // Keep id/role/time/annotations valid, changing only the parts field
            // to a scalar that cannot deserialize into List<UIMessagePart>.
            val originalPayload = Json.parseToJsonElement(row.messages)
            fun badParts(messages: JsonArray): JsonArray = JsonArray(messages.mapIndexed { index, message ->
                if (index == row.selectIndex) JsonObject(
                    message.jsonObject + ("parts" to JsonPrimitive("fixture-not-a-parts-list"))
                ) else message
            })
            val brokenPayload = when (originalPayload) {
                is JsonArray -> badParts(originalPayload)
                else -> JsonObject(originalPayload.jsonObject +
                    ("messages" to badParts(originalPayload.jsonObject.getValue("messages").jsonArray)))
            }
            val broken = row.copy(messages = brokenPayload.toString())
            assertTrue("Corrupt row must fail the real UIMessage payload decoder",
                runCatching { me.rerere.rikkahub.data.repository.decodeMessageNodePayload(broken.messages) }.isFailure)
            var repaired = false
            try {
                runBlocking {
                    dao.update(broken)
                    // Both the currently loaded tail and the intentionally
                    // broken preceding page are still valid SQL projections.
                    assertEquals(136, repository.importedHistoryPageStart(
                        owner, chat.id, targetMessageId = chat.messageNodes[199].currentMessage.id
                    ))
                    assertEquals(72, repository.importedHistoryPageStart(
                        owner, chat.id, targetMessageId = chat.messageNodes[100].currentMessage.id
                    ))
                }
                Log.i("ChatHistory", "Broken UIMessage only: SQL tail 136 and previous page 72 still valid")
                dragForPage(136) {
                    runBlocking { dao.update(row) }
                    repaired = true
                }
                assertEquals("The repaired old row must actually re-enter Paging", 28, indexOf(100))
            } finally {
                if (!repaired) runBlocking { dao.update(row) }
            }
            Log.i("ChatHistory", "Retried the same failed page, loaded repaired row, and kept the original bubble position")
            dragForPage(72)
            list.performScrollToIndex(indexOf(20))
            assertEquals(-1, indexOf(0))
            val quotedPreview = hasText(reference.previewSnapshot)
            compose.onNode(quotedPreview).assertIsDisplayed()
            captureJourneyWindow("v1256-quote-before-jump.png")
            compose.onNode(quotedPreview).performTouchInput { click() }
            try {
                awaitNode(row(0))
                compose.onNode(row(0)).assertIsDisplayed()
                captureJourneyWindow("v1256-quote-after-jump.png")
            } catch (failure: Throwable) {
                runCatching { captureJourneyWindow("v1256-quote-failure.png") }
                throw failure
            }
            compose.onNode(hasText("历史消息 0")).assertIsDisplayed()
            Log.i("ChatHistory", "Opened quoted original outside both loaded pages")
        }
    }

    @Test
    fun longModeReopensAndReachesTheProviderFromALongConversation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = GlobalContext.get().get<SettingsStore>()
        val previous = runBlocking { store.awaitLoaded() }
        val mode = PromptInjection.ModeInjection(name = "Vivo long-mode check")
        val content = "VIVO-RULE-BEGIN\n" + "每一段都保留原文。\n".repeat(1024) + "VIVO-RULE-END"
        val model = Model(modelId = "vivo-long-mode")
        val provider = ProviderSetting.OpenAI(
            name = "Vivo test",
            models = listOf(model),
            apiKey = "fixture",
            baseUrl = "http://127.0.0.1:18645/v1"
        )
        val history = (1..224).map { UIMessage.user("历史行 " + it) }
        val conversation = Conversation.ofId(Uuid.random(), assistantId = previous.assistantId)
            .copy(config = ConversationConfig(chatModelId = model.id), modeInjectionIds = setOf(mode.id))
            .updateCurrentMessages(history)
        fun clickNode(node: SemanticsMatcher) {
            awaitNode(node)
            compose.onNode(node).performClick()
        }
        try {
            runBlocking {
                store.update { settings ->
                    settings.copy(
                        providers = listOf(provider),
                        chatModelId = model.id,
                        modeInjections = settings.modeInjections + mode,
                        enableAutoTitle = false,
                        enableSuggestion = false,
                        assistants = settings.assistants.map {
                            if (it.id ==
                                previous.assistantId) {
                                it.copy(
                                    streamOutput = false,
                                    modeInjectionIds = setOf(mode.id),
                                    contextTokenBudgetOverride = 48_000
                                )
                            } else {
                                it
                            }
                        }
                    )
                }
            }
            val intent = Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ActivityScenario.launch<RouteActivity>(intent).use {
                clickNode(hasText("打开 Infoset 软件"))
                clickNode(hasTestTag("software.axis.armillary"))
                compose.onNode(hasTestTag("software.armillary.searchToggle")).performClick()
                val search = hasTestTag("software.armillary.search")
                awaitNode(search)
                compose.onNode(search).performTextReplacement("runtime")
                compose.onNode(search).performImeAction()
                clickNode(hasText("设置 / Provider / Runtime", substring = true))
                clickNode(hasContentDescription(context.getString(R.string.setting_search_placeholder)))
                val input = hasSetTextAction() and hasAnyAncestor(hasTestTag("settings.root"))
                awaitNode(input)
                compose.onNode(input).performTextReplacement("模式注入")
                clickNode(hasTestTag("settings.result.extensions.mode_injections"))
                val fullscreen = hasText(context.getString(R.string.prompt_edit_fullscreen))
                clickNode(hasText(mode.name))
                clickNode(fullscreen)
                val editor = hasTestTag("prompt.mode.content")
                awaitNode(editor)
                compose.onNode(editor).performTextReplacement(content)
                clickNode(hasText(context.getString(R.string.prompt_page_confirm)))
                compose.waitUntil(15_000) {
                    runBlocking { store.awaitLoaded() }.modeInjections.first { it.id == mode.id }.content == content
                }
                clickNode(hasText(mode.name))
                clickNode(fullscreen)
                awaitNode(editor)
                assertEquals(
                    content,
                    compose.onNode(editor).fetchSemanticsNode().config[SemanticsProperties.EditableText].text
                )
            }
            withPrimaryChat(conversation) {
                val timeline = hasTestTag("chat.timeline")
                val dialog = hasText(context.getString(R.string.chat_page_compress_context_title))
                awaitNode(hasText("历史行 224"))
                compose.onNode(dialog).assertDoesNotExist()
                compose.onNode(timeline).performScrollToIndex(8)
                compose.onNode(timeline).performTouchInput { swipeDown() }
                compose.onNode(dialog).assertDoesNotExist()
                val field = compose.onNode(hasTestTag("chat_input"), useUnmergedTree = true)
                field.performTextReplacement("VIVO-CONTINUE")
                compose.onNode(hasTestTag("chat_send_button"), useUnmergedTree = true).performTouchInput { click() }
                val receipt = "Long mode received in full."
                val repository = GlobalContext.get().get<ConversationRepository>()
                fun receiptNode() = runBlocking { repository.getConversationById(conversation.id) }
                    ?.messageNodes?.lastOrNull { it.currentMessage.toText() == receipt }
                compose.waitUntil(30_000) { receiptNode() != null }
                compose.onNode(dialog).assertDoesNotExist()
                // Reading history can keep the viewport anchored away from the reply.
                val target = requireNotNull(receiptNode()).id
                val mainList = compose.onNode(timeline)
                if (mainList.fetchSemanticsNode().config[SemanticsProperties.IndexForKey](target) < 0) {
                    val read = mainList.fetchSemanticsNode().config[me.rerere.rikkahub.ui.pages.chat.ReadingViewportEvidenceKey]
                    val total = Regex("totalItems=(\\d+)").find(compose.runOnIdle { read() })!!.groupValues[1].toInt()
                    mainList.performScrollToIndex(total - 1)
                    compose.waitUntil(15_000) { mainList.fetchSemanticsNode().config[SemanticsProperties.IndexForKey](target) >= 0 }
                }
                mainList.performScrollToKey(target)
                awaitNode(hasText(receipt))
                compose.onNode(hasText(receipt)).assertIsDisplayed()
                compose.onNode(dialog).assertDoesNotExist()
                Log.i(
                    "ChatHistory",
                    "Saved and reopened " + content.length +
                        " characters; HTTP fixture validated the whole rule after 224 messages"
                )
            }
        } finally {
            runBlocking { store.update { previous } }
        }
    }

    @Test
    fun readPagedWindowAndDeleteSelectedWindows() {
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val repository = koin.get<ConversationRepository>()
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val prior = runBlocking { store.awaitLoaded() }
        val model = WindowPromptFixture()
        val assistant = Assistant(name = "窗口验收", chatModelId = model.model.id, streamOutput = false)
        val modelRef = me.rerere.rikkahub.data.datastore.ModelCandidateRef(model.provider.id, model.model.id)
        val homeForPrompt = koin.get<DaddyHomeRepository>()
        val temporaryGrants = runBlocking {
            listOf(
                DaddyCapability.TOOL_EXECUTE,
                DaddyCapability.ARCHIVE_READ,
                DaddyCapability.SETTINGS_WRITE,
                DaddyCapability.CONTEXT_TUNE,
                DaddyCapability.BACKGROUND_WAKE,
            ).filterNot { homeForPrompt.hasCapability(it) }
        }
        fun window(title: String, lines: List<UIMessage>) =
            Conversation.ofId(
                Uuid.random(),
                assistantId = assistant.id
            ).copy(title = title).updateCurrentMessages(lines)
        val primary = window("保留窗口", listOf(UIMessage.assistant("保留记录")))
        val kept = window("保留工作窗口", listOf(UIMessage.assistant("未删除的工作记录")))
        val hidden = (1..34).map { UIMessage.user("隐藏记录 $it").withLifecycleState(MessageLifecycleState.HIDDEN) }
        val longText = "跨页长文本。" + "同一条消息里的正文会自然换行。".repeat(18)
        val visible = (0..49).map { index ->
            when {
                index == 40 -> UIMessage.user(longText)
                index % 2 == 0 -> UIMessage.user("用户第 $index 条")
                else -> UIMessage.assistant("助手第 $index 条")
            }
        }
        val old = window("测试旧窗口", hidden + visible)
        val work = UIMessage.user("fixtureworklog").copy(annotations = listOf(UIMessageAnnotation.ArchiveOrigin(
            source = "fixture",
            sourceConversationId = "work",
            sourceNodeId = "work-node",
            sourceMessageId = "work-message",
            sourceOrder = 1,
            frontend = "fixture",
        )))
        val extra = window("另一个测试窗口", listOf(work))
        fun projectedWork(): Int {
            val omitted = runBlocking { store.awaitLoaded() }.timelineHiddenWindows[assistant.id.toString()].orEmpty()
            val query = androidx.sqlite.db.SimpleSQLiteQuery(
                "SELECT * FROM (" + me.rerere.rikkahub.data.repository.IMPORTED_HISTORY_SQL +
                    ") WHERE conversation_id = ? AND instr(messages, 'fixtureworklog') > 0",
                arrayOf(
                    primary.id.toString(),
                    assistant.id.toString(),
                    primary.id.toString(),
                    me.rerere.rikkahub.utils.JsonInstant.encodeToString(omitted),
                    extra.id.toString(),
                ),
            )
            return koin.get<me.rerere.rikkahub.data.db.AppDatabase>().openHelper.readableDatabase.query(
                query
            ).use { it.count }
        }
        val back = hasContentDescription(ctx.getString(R.string.back))
        val settingsButton = hasContentDescription("聊天设置")
        fun click(matcher: SemanticsMatcher) {
            awaitNode(matcher)
            compose.onNode(matcher).performClick()
        }
        fun openWindows() {
            click(settingsButton)
            click(hasText("窗口与档案"))
        }
        fun closeWindowsToChat() {
            click(back)
            click(back)
        }
        try {
            runBlocking {
                temporaryGrants.forEach { homeForPrompt.grant(it) }
                store.update {
                    it.copy(
                        assistants = it.assistants + assistant,
                        assistantId = assistant.id,
                        chatModelId = model.model.id,
                        // This loopback provider models exactly one CHAT turn, including approval resumption.
                        enableAutoTitle = false,
                        enableSuggestion = false,
                        providers = listOf(model.provider)
                    ).withOrderedPool(
                        me.rerere.rikkahub.data.datastore.ModelOperation.CHAT,
                        listOf(modelRef),
                        listOf(modelRef)
                    )
                }
                repository.insertConversation(old)
                repository.insertConversation(extra)
            }
            // Narration is the union of every visible source window, not only archive_origin imports.
            val ordinaryWindowProbe = androidx.sqlite.db.SimpleSQLiteQuery(
                "SELECT * FROM (" + me.rerere.rikkahub.data.repository.IMPORTED_HISTORY_SQL +
                    ") WHERE instr(messages, '用户第 0 条') > 0",
                arrayOf(primary.id.toString(), assistant.id.toString(), primary.id.toString(), "[]"),
            )
            assertEquals(
                1,
                koin.get<AppDatabase>().openHelper.readableDatabase.query(ordinaryWindowProbe).use { it.count },
            )
            withPrimaryChat(primary) {
                val input = hasTestTag("chat_input")
                awaitNode(input)
                val chatService = koin.get<ChatService>()
                val live = chatService.getConversationFlow(primary.id)
                compose.onNode(input).performTextInput(model.prompt)
                compose.onNode(hasTestTag("chat_send_button")).performTouchInput { click() }
                val timelineTag = hasTestTag("chat.timeline")
                val timeline = compose.onNode(timelineTag)
                fun scrollWhenIndexed(key: Any) {
                    // A successful SQL query can precede the new Paging generation in Compose.
                    // Re-read the attached list during navigation and require the exact key.
                    compose.waitUntil(25_000) {
                        val list = compose.onAllNodes(timelineTag).fetchSemanticsNodes().singleOrNull()
                        val indexForKey = list?.config?.getOrNull(SemanticsProperties.IndexForKey)
                        (indexForKey?.invoke(key) ?: -1) >= 0
                    }
                    timeline.performScrollToKey(key)
                }
                // ARCHIVE_READ authorizes the capability. Reading a different window still
                // requires a decision scoped to that particular conversation.
                val expectedRead = buildJsonObject {
                    put("action", "execute")
                    put("tool_name", "conversation_read")
                    put("arguments", buildJsonObject {
                        put("conversation_id", extra.id.toString())
                        put("offset", 0)
                        put("limit", 20)
                    })
                }
                fun matchesRead(chat: Conversation): Boolean {
                    if (chat.id != primary.id || chat.assistantId != assistant.id) return false
                    val call = chat.pendingToolCalls.singleOrNull() ?: return false
                    return call.toolName == "infoset_tool_directory" &&
                        call.toolCallId == "fixture-directory-11" && Json.parseToJsonElement(call.input) == expectedRead
                }
                compose.waitUntil(60_000) {
                    model.failure?.let { throw AssertionError("本地测试供应商失败", it) }
                    val chat = live.value
                    check(chat.messageNodes.lastOrNull()?.currentMessage?.toText()?.trim() != model.finalText) {
                        "跨窗口读取未经过审批"
                    }
                    chat.pendingToolCalls.isNotEmpty()
                }
                val pending = live.value
                assertTrue("只允许读本次样本窗口的前 20 条", matchesRead(pending))
                val replyId = pending.messageNodes.last().currentMessage.id
                val readCall = pending.pendingToolCalls.single()
                assertTrue(chatService.handleToolApproval(
                    conversationId = primary.id,
                    toolCallId = readCall.toolCallId,
                    approved = true,
                    expectedMessage = replyId,
                    expectedRequest = ::matchesRead,
                ))
                // Wait on session updates. Do not decode the growing transcript from Room on every frame.
                compose.waitUntil(60_000) {
                    model.failure?.let { throw AssertionError("本地测试供应商失败", it) }
                    val chat = live.value
                    check(chat.pendingToolCalls.all { it.toolCallId == readCall.toolCallId }) {
                        "窗口操作出现非预期审批"
                    }
                    chat.messageNodes.lastOrNull()?.currentMessage?.toText()?.trim() == model.finalText
                }
                val finalReply = runBlocking {
                    kotlinx.coroutines.withTimeout(15_000) {
                        chatService.getGenerationJobStateFlow(primary.id).first { it == null || it.isCompleted }
                    }
                    repository.getConversationById(primary.id)
                }?.messageNodes?.lastOrNull { it.currentMessage.toText().trim() == model.finalText }
                    ?: error("最终回复未写入原会话")
                assertEquals(replyId, finalReply.currentMessage.id)
                assertEquals(1, finalReply.currentMessage.getTools().count { it.toolCallId == readCall.toolCallId && it.isExecuted })
                scrollWhenIndexed(finalReply.id)
                val finalReplyFrame = hasTestTag("chat.node.${finalReply.id}")
                awaitNode(finalReplyFrame)
                compose.onNode(hasText(model.finalText) and hasAnyAncestor(finalReplyFrame)).assertIsDisplayed()
                assertEquals(0, projectedWork())
                openWindows()
                click(hasText("档案馆"))
                fun archiveAction(window: Conversation, label: String) =
                    hasContentDescription(label) and hasAnyAncestor(hasTestTag("actions.archive.window.${window.id}"))
                fun revealArchive(window: Conversation, label: String) {
                    val row = hasTestTag("archive.window.${window.id}")
                    awaitNode(row)
                    if (compose.onAllNodes(archiveAction(window, label)).fetchSemanticsNodes().isEmpty()) {
                        compose.onNode(row).performTouchInput { longClick() }
                    }
                    click(archiveAction(window, label))
                }
                revealArchive(extra, "恢复窗口")
                compose.waitUntil(10_000) { projectedWork() == 1 }
                click(hasText("进行中"))
                awaitNode(hasText(extra.title))
                compose.onNode(hasText(extra.title)).performTouchInput { longClick() }
                click(hasContentDescription("更多操作"))
                click(hasText("快速排序"))
                awaitNode(hasText("移动"))
                compose.onNode(hasText("取消") and hasAnyAncestor(androidx.compose.ui.test.isDialog())).performClick()
                awaitNode(hasContentDescription("更多操作"))
                awaitNode(hasContentDescription("重命名"))
                click(hasContentDescription(ctx.getString(R.string.back)))
                closeWindowsToChat()
                val restoredWork = extra.messageNodes.single()
                val restoredWorkTimelineKey = "archive-${extra.id}-${restoredWork.id}"
                scrollWhenIndexed(restoredWorkTimelineKey)
                val importedFrame = hasTestTag("chat.node.${restoredWork.id}")
                awaitNode(importedFrame)
                compose.onNode(hasText("fixtureworklog") and hasAnyAncestor(importedFrame)).assertIsDisplayed()
                openWindows()
                click(hasText(old.title))
                fun bubble(message: UIMessage) = hasTestTag("chat.bubble") and
                    hasAnyAncestor(hasTestTag("history.message.${message.id}"))
                fun checkSides(user: UIMessage, reply: UIMessage) {
                    awaitNode(bubble(reply))
                    val right = compose.onNode(bubble(user)).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                    val left = compose.onNode(bubble(reply)).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                    assertTrue("用户气泡靠右，助手气泡靠左", right.right > left.right && right.left > left.left)
                }
                checkSides(visible[0], visible[1])
                compose.captureJourneyFrame("history-first-page.png")
                val reader = compose.onNode(hasTestTag("history.reader"))
                reader.performScrollToNode(bubble(visible[40]))
                compose.onNode(hasText(longText)).assertIsDisplayed()
                compose.captureJourneyFrame("history-long-message.png")
                reader.performScrollToNode(bubble(visible[44]))
                reader.performScrollToNode(bubble(visible[45]))
                checkSides(visible[44], visible[45])
                compose.captureJourneyFrame("history-next-page.png")
                click(back)
                awaitNode(hasText(old.title))
                compose.onNode(hasText(old.title)).performTouchInput { longClick() }
                click(hasText(extra.title))
                awaitNode(hasText("已选 2"))
                assertEquals(1, projectedWork())
                click(hasContentDescription("隐藏"))
                compose.waitUntil(10_000) { projectedWork() == 0 }
                awaitNode(hasText("档案馆"))
                closeWindowsToChat()
                openWindows()
                click(hasText("档案馆"))
                revealArchive(extra, "查看原文")
                awaitNode(hasText("fixtureworklog"))
                click(back)
                revealArchive(old, "恢复窗口")
                compose.waitUntil(10_000) {
                    compose.onAllNodes(archiveAction(old, "恢复窗口")).fetchSemanticsNodes().isEmpty()
                }
                revealArchive(extra, "恢复窗口")
                compose.waitUntil(10_000) { projectedWork() == 1 }
                click(hasText("进行中"))
                awaitNode(hasText(old.title))
                assertEquals(1, projectedWork())
                runBlocking {
                    val home = koin.get<DaddyHomeRepository>()
                    val grants = listOf(
                        DaddyCapability.TOOL_EXECUTE,
                        DaddyCapability.ARCHIVE_READ,
                        DaddyCapability.SETTINGS_WRITE
                    )
                        .filterNot { home.hasCapability(it) }
                    try {
                        for (grant in grants) home.grant(grant)
                        val tool = windowTimelineTool(assistant.id, store, repository, home)
                        suspend fun execute(payload: JsonObject): JsonObject {
                            val result = tool.execute(payload).single() as me.rerere.ai.ui.UIMessagePart.Text
                            return Json.parseToJsonElement(result.text).jsonObject
                        }
                        val matches =
                            execute(buildJsonObject {
                                put("action", "search")
                                put("query", "fixtureworklog")
                            })
                        val match = matches.getValue("windows").jsonArray
                            .map { it.jsonObject }
                            .single { it.getValue("id").jsonPrimitive.content == extra.id.toString() }
                        assertEquals(extra.id.toString(), match.getValue("id").jsonPrimitive.content)
                        assertTrue(match.getValue("messageMatch").jsonPrimitive.boolean)
                        val moved = execute(buildJsonObject {
                            put("action", "move")
                            put("windowId", extra.id.toString())
                            put("position", 1)
                        })
                        assertEquals(1, moved.getValue("position").jsonPrimitive.int)
                        assertEquals(
                            extra.id.toString(),
                            store.awaitLoaded().windowOrder.getValue(assistant.id.toString()).first()
                        )
                        assertEquals(1, projectedWork())
                        val ids = buildJsonArray {
                            add(extra.id.toString())
                            add(old.id.toString())
                        }
                        suspend fun apply(
                            action: String
                        ) = execute(buildJsonObject {
                            put("action", action)
                            put("windowIds", ids)
                        })
                        assertEquals(2, apply("hide").getValue("changed").jsonPrimitive.int)
                        assertEquals(0, apply("hide").getValue("changed").jsonPrimitive.int)
                        assertEquals(0, projectedWork())
                        assertEquals(2, apply("restore").getValue("changed").jsonPrimitive.int)
                        assertEquals(1, projectedWork())
                    } finally {
                        for (grant in grants) home.revoke(grant)
                    }
                    // The pinned narration host is outside the selectable list. Add a third
                    // work window only now, leaving the earlier paging and tool fixtures intact.
                    repository.insertConversation(kept)
                }
                awaitNode(hasText(kept.title))
                awaitNode(hasText(old.title))
                awaitNode(hasText(extra.title))
                compose.onNode(hasText(old.title)).performTouchInput { longClick() }
                awaitNode(hasText("已选 1"))
                click(hasText(extra.title))
                awaitNode(hasText("已选 2"))
                click(hasText("全选"))
                awaitNode(hasText("已选 3"))
                click(hasText("取消全选"))
                awaitNode(hasText("档案馆"))
                compose.onNode(hasText(old.title)).performTouchInput { longClick() }
                awaitNode(hasText("已选 1"))
                click(hasText("全选"))
                awaitNode(hasText("已选 3"))
                click(hasText(kept.title))
                awaitNode(hasText("已选 2"))
                awaitNode(hasText("全选"))
                val remove = hasContentDescription("删除")
                click(remove)
                click(hasText("取消"))
                awaitNode(hasText("已选 2"))
                click(remove)
                click(hasTestTag("window.delete.confirm"))
                compose.waitUntil(20_000) {
                    compose.onAllNodes(hasText(old.title)).fetchSemanticsNodes().isEmpty() &&
                        compose.onAllNodes(hasText(extra.title)).fetchSemanticsNodes().isEmpty()
                }
                closeWindowsToChat()
                openWindows()
                awaitNode(hasText(kept.title))
                compose.onNode(hasText(old.title)).assertDoesNotExist()
                compose.onNode(hasText(extra.title)).assertDoesNotExist()
                compose.captureJourneyFrame("history-after-delete.png")
                click(hasText(kept.title))
                awaitNode(hasText("未删除的工作记录"))
                runBlocking {
                    assertEquals(kept.id, repository.getConversationById(kept.id)?.id)
                    assertTrue(repository.getConversationById(primary.id)?.messageNodes?.any {
                        it.currentMessage.id == replyId
                    } == true)
                    assertEquals(null, repository.getConversationById(old.id))
                    assertEquals(null, repository.getConversationById(extra.id))
                }
            }
        } finally {
            runBlocking {
                model.close()
                temporaryGrants.forEach { homeForPrompt.revoke(it) }
                listOf(old.id, extra.id, kept.id).forEach { koin.get<ChatService>().deleteConversation(it) }
                store.update { prior }
            }
        }
    }

    @Test
    fun archiveSearchOpensOlderUnselectedMessage() {
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val repository = koin.get<ConversationRepository>()
        val prior = runBlocking { store.awaitLoaded() }
        // A real pinned Narration host is NOT an ordinary source window. Give
        // this journey its own assistant and both roles so the ordinary window
        // opens HistoryReader, while Narration still projects its old messages.
        val assistant = Assistant(name = "跨页搜索验收助手")
        val keyword = "archivetimelineprobe"
        val original = "A saved $keyword from the older branch"
        val targetIndex = 40 // outside both the 64-row tail and the reader's first 32 rows
        fun message(text: String, index: Int) = UIMessage.user(text).copy(
            createdAt = kotlinx.datetime.LocalDateTime(2025, 1, 1, index / 60, index % 60, 0),
        )
        val target = MessageNode(messages = listOf(message("默认版本", targetIndex), message(original, targetIndex)))
        val nodes = (0 until 140).map {
            if (it == targetIndex) target else MessageNode.of(message("历史消息 $it", it))
        }
        val history = Conversation.ofId(Uuid.random(), assistantId = assistant.id)
            .copy(title = "跨页搜索验收", messageNodes = nodes)
        val primary = Conversation.ofId(Uuid.random(), assistantId = assistant.id)
            .copy(title = "不可作为普通窗口的主线标题")
            .updateCurrentMessages(listOf(UIMessage.user("主时间线末尾").copy(
                createdAt = kotlinx.datetime.LocalDateTime(2025, 1, 2, 0, 0, 0),
            )))
        val tail = primary.messageNodes.single()
        try {
            runBlocking {
                store.update { it.copy(assistants = it.assistants + assistant, assistantId = assistant.id) }
                repository.insertConversation(history)
                assertEquals(targetIndex, repository.readerOffset(history.id.toString(), target.id.toString()))
            }
            withPrimaryChat(primary) { activity ->
                // SearchPage supplies these descriptions via stringResource.
                // The other window controls use literal Chinese, so those UI
                // labels do not establish the actual Activity's resource locale.
                lateinit var clearSearchLabel: String
                lateinit var searchTitle: String
                lateinit var searchHint: String
                lateinit var blankQueryHint: String
                activity.onActivity { host ->
                    clearSearchLabel = host.getString(R.string.skills_page_clear_search)
                    searchTitle = host.getString(R.string.search_page_title)
                    searchHint = host.getString(R.string.search_page_placeholder)
                    blankQueryHint = host.getString(R.string.search_page_hint)
                }
                val search = hasSetTextAction() and hasContentDescription(searchHint)
                val clearSearch = hasContentDescription(clearSearchLabel)
                val collapse = hasContentDescription("收起搜索")
                val magnifier = hasContentDescription(searchTitle)
                val blankQueryPrompt = hasText(blankQueryHint)
                fun awaitArchiveStep(step: String, matcher: SemanticsMatcher) {
                    try {
                        compose.waitUntil(25_000) {
                            compose.onAllNodes(matcher).fetchSemanticsNodes().size == 1 &&
                                compose.onNode(matcher).isDisplayed()
                        }
                        compose.onNode(matcher).assertIsDisplayed()
                    } catch (failure: Throwable) {
                        // Bounded labels only, no message bodies; identify the live route that failed.
                        val routes = listOf(
                            "narration" to hasTestTag("chat.timeline"),
                            "windows" to hasContentDescription("搜索窗口"),
                            "sourceWindow" to hasText(history.title),
                            "reader" to hasTestTag("history.reader"),
                            "search" to hasSetTextAction(),
                            "messageEditor" to search,
                            "clear($clearSearchLabel)" to clearSearch,
                            "collapse" to collapse,
                            "magnifier($searchTitle)" to magnifier,
                            "blankQueryPrompt" to blankQueryPrompt,
                            "targetVersion" to hasTestTag("history.message.${target.messages.last().id}"),
                        ).joinToString { (label, node) ->
                            val count = runCatching { compose.onAllNodes(node).fetchSemanticsNodes().size }.getOrNull()
                            "$label=${count ?: "unavailable"}"
                        }
                        val editableLength = runCatching {
                            compose.onAllNodes(search).fetchSemanticsNodes().singleOrNull()
                                ?.config?.getOrNull(SemanticsProperties.EditableText)?.text?.length
                        }.getOrNull()
                        throw AssertionError("Archive search failed at $step; $routes, editableLength=${editableLength ?: "unexposed"}", failure)
                    }
                }
                // Check the real source-aware paging query independently of UI
                // semantics. The unselected target must belong to an earlier page
                // of this same narration projection, not an unrelated window.
                runBlocking {
                    val earlierPage = requireNotNull(repository.importedHistoryPageStart(
                        assistantId = assistant.id, current = primary.id,
                        targetMessageId = target.messages.last().id, targetConversationId = history.id,
                    ))
                    val latestSourcePage = requireNotNull(repository.importedHistoryPageStart(
                        assistantId = assistant.id, current = primary.id,
                        targetMessageId = nodes.last().currentMessage.id, targetConversationId = history.id,
                    ))
                    assertTrue("The exact historical version belongs to an earlier source page", earlierPage < latestSourcePage)
                }
                val timeline = compose.onNode(hasTestTag("chat.timeline"))
                awaitArchiveStep("narration tail", hasTestTag("chat.node.${tail.id}"))
                // The writable live tail can be visible before the asynchronous
                // imported-history Paging refresh publishes its initial page.
                // That one-row interim projection is not evidence of the 64-row
                // narration page. Wait for the actual source-qualified row key,
                // without waiting for the expected numeric indices or scrolling.
                // IndexForKey is a semantics snapshot; reacquire it after refresh.
                fun sourceKey(node: MessageNode) = "archive-${history.id}-${node.id}"
                fun currentIndexForKey() =
                    timeline.fetchSemanticsNode().config[SemanticsProperties.IndexForKey]
                compose.waitUntil(25_000) {
                    runCatching {
                        currentIndexForKey()(sourceKey(nodes.last())) >= 0
                    }.getOrDefault(false)
                }
                awaitArchiveStep("narration tail after projected page load", hasTestTag("chat.node.${tail.id}"))
                val indexForKey = currentIndexForKey()
                // ChatList uses bare UUID keys for the writable primary, but
                // source-qualified keys for projected ordinary windows. Verify
                // that the last ordinary row really is in the same 64-row tail.
                Log.i("ChatHistory", "Archive initial physical projection: tailIndex=${indexForKey(tail.id)} sourceTailIndex=${indexForKey(sourceKey(nodes.last()))} olderTargetIndex=${indexForKey(sourceKey(target))}")
                captureJourneyWindow("v1256-archive-initial-tail.png")
                assertEquals(63, indexForKey(tail.id))
                assertEquals(62, indexForKey(sourceKey(nodes.last())))
                assertEquals(-1, indexForKey(nodes.last().id))
                assertEquals(-1, indexForKey(sourceKey(target)))
                assertEquals(-1, indexForKey(target.id))

                compose.onNode(hasContentDescription("聊天设置")).performClick()
                awaitArchiveStep("window settings", hasText("窗口与档案"))
                compose.onNode(hasText("窗口与档案")).performClick()
                awaitArchiveStep("window browser", hasContentDescription("搜索窗口"))
                awaitArchiveStep("pinned narration row", hasText("主时间线"))
                compose.onNode(hasText(primary.title)).assertDoesNotExist()
                awaitArchiveStep("ordinary source window", hasText(history.title))
                compose.onNode(hasText(history.title)).performClick()
                awaitArchiveStep("history reader", hasTestTag("history.reader"))
                val firstBubble = hasText("历史消息 0") and hasAnyAncestor(hasTestTag("chat.bubble"))
                awaitArchiveStep("first source message", firstBubble)
                compose.onNode(firstBubble).assertIsDisplayed()
                activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                awaitArchiveStep("return to window search", hasContentDescription("搜索窗口"))
                compose.onNode(hasContentDescription("搜索窗口")).performClick()
                val windowSearch = hasSetTextAction() and hasContentDescription("搜索窗口")
                awaitArchiveStep("window search input", windowSearch)
                compose.onNode(windowSearch).performTextReplacement(keyword)
                val searchEntry = hasText("搜索消息正文")
                awaitArchiveStep("message search entry", searchEntry)
                compose.onNode(searchEntry).performClick()
                val seededField = search and hasText(keyword)
                awaitArchiveStep("forwarded query", seededField)
                val hit = hasText(history.title) and hasText(keyword, substring = true) and hasText("版本 2/2 · 历史")
                awaitArchiveStep("historical version result", hit)
                fun awaitEmptyMessageSearch(step: String) {
                    // Observe the actual user-facing state, not the Compose
                    // decoration's EditableText representation of an empty field.
                    // SearchCapsule shows this collapse action ONLY for value.isEmpty(),
                    // and SearchPage shows this prompt ONLY for a blank VM query.
                    awaitArchiveStep("$step editor remains open", search)
                    awaitArchiveStep("$step empty-only collapse control", collapse)
                    awaitArchiveStep("$step blank-query prompt", blankQueryPrompt)
                    compose.onNode(clearSearch).assertDoesNotExist()
                    compose.onNode(search and hasText(keyword)).assertDoesNotExist()
                    compose.waitUntil(25_000) { compose.onAllNodes(hit).fetchSemanticsNodes().isEmpty() }
                    compose.onNode(hit).assertDoesNotExist()
                }
                awaitArchiveStep("clear search", clearSearch)
                compose.onNode(clearSearch).performClick()
                awaitEmptyMessageSearch("after clear")
                awaitArchiveStep("collapse empty search", collapse)
                compose.onNode(collapse).performClick()
                awaitArchiveStep("collapsed search", magnifier)
                compose.waitUntil(25_000) { compose.onAllNodes(search).fetchSemanticsNodes().isEmpty() }
                compose.onNode(search).assertDoesNotExist()
                compose.onNode(magnifier).performClick()
                awaitEmptyMessageSearch("after reopen")
                compose.onNode(search).performTextReplacement(keyword)
                compose.onNode(search).performImeAction()
                awaitArchiveStep("same historical result after reopening", hit)
                compose.onNode(hit).performClick()

                val originalInChat =
                    hasText(original) and hasAnyAncestor(hasTestTag("history.message.${target.messages.last().id}"))
                awaitArchiveStep("exact original version in reader", originalInChat)
                compose.onNode(originalInChat).assertIsDisplayed()
                compose.onNode(hasTestTag("history.message.${target.currentMessage.id}")).assertDoesNotExist()
                runBlocking {
                    val saved = requireNotNull(repository.getConversationById(history.id))
                        .messageNodes.single { it.id == target.id }
                    assertEquals(0, saved.selectIndex)
                    assertEquals(target.currentMessage.id, saved.currentMessage.id)
                    assertEquals(target.messages.last().id, saved.messages.last().id)
                }
                Log.i("ChatHistory", "Opened the exact older unselected version from a paged ordinary source window")
            }
        } finally {
            runBlocking {
                try {
                    koin.get<ChatService>().deleteConversation(history.id)
                } finally {
                    store.update { prior }
                }
            }
        }
    }

    @Test
    fun switchProviderRecallArchiveAndOpenOriginal() {
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val repository = koin.get<ConversationRepository>()
        val oldSettings = runBlocking { store.awaitLoaded() }
        val gpt = Model(modelId = "gpt-fixture", displayName = "GPT Responses fixture")
        val deepSeek =
            Model(
                modelId = "deepseek-fixture",
                displayName = "DeepSeek Chat fixture",
                abilities = listOf(ModelAbility.TOOL)
            )
        val url = "http://127.0.0.1:18645/v1"
        val providers = listOf(
            ProviderSetting.OpenAI(
                name = "GPT",
                models = listOf(gpt),
                apiKey = "fixture",
                baseUrl = url,
                useResponseApi = true
            ),
            ProviderSetting.OpenAI(name = "DeepSeek", models = listOf(deepSeek), apiKey = "fixture", baseUrl = url),
        )
        val chatPool = listOf(
            me.rerere.rikkahub.data.datastore.ModelCandidateRef(providers[0].id, gpt.id),
            me.rerere.rikkahub.data.datastore.ModelCandidateRef(providers[1].id, deepSeek.id),
        )
        val original = "VILLASPRIG: seven blue umbrellas rest by the pool."
        fun fact(text: String, day: Int) = UIMessage.user(text).copy(
            createdAt = kotlinx.datetime.LocalDateTime(2025, 1, day, 12, 0),
        )
        val source = Conversation.ofId(Uuid.random(), assistantId = oldSettings.assistantId)
            .copy(title = "旧聊天原文")
            .updateCurrentMessages(listOf(
                fact(original, 3),
                fact(original, 2),
                fact("VILLASPRIG: the old red scarf.", 1),
            ) + (1..76).map { UIMessage.user("旧消息 $it") })
        val historicalAssistant = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Reasoning(
                    reasoning = "DEVICE-PLAINTEXT-REASONING-MUST-NOT-REPLAY",
                    reasoningType = ReasoningType.REASONING_TEXT,
                ),
                UIMessagePart.Text("Ready for a question."),
            ),
        )
        val chat = Conversation.ofId(Uuid.random(), assistantId = oldSettings.assistantId)
            .copy(title = "模型切换验收", config = ConversationConfig(chatModelId = gpt.id))
            .updateCurrentMessages(listOf(historicalAssistant))
        try {
            runBlocking {
                store.update { settings ->
                    settings.copy(
                        providers = providers,
                        chatModelId = gpt.id,
                        favoriteModels = emptyList(),
                        enableAutoTitle = false,
                        enableSuggestion = false,
                        enableAutoCompress = false,
                        assistants = settings.assistants.map { assistant ->
                            if (assistant.id == chat.assistantId) {
                                assistant.copy(
                                    enableMemory = true,
                                    streamOutput = false,
                                    autoConsolidateMemory = false,
                                )
                            } else {
                                assistant
                            }
                        },
                    ).withOrderedPool(
                        me.rerere.rikkahub.data.datastore.ModelOperation.CHAT,
                        chatPool,
                        chatPool,
                    )
                }
                repository.insertConversation(source)
            }
            withPrimaryChat(chat) {
                val timeline = compose.onNode(hasTestTag("chat.timeline"))
                fun send(text: String) {
                    val input = hasTestTag("chat_input")
                    compose.waitUntil(25_000) {
                        compose.onAllNodes(input, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                    }
                    compose.onNode(input, useUnmergedTree = true).performTextReplacement(text)
                    compose.onNode(hasTestTag("chat_send_button"), useUnmergedTree = true).performTouchInput { click() }
                }
                fun awaitReply(text: String): MessageNode {
                    var node: MessageNode? = null
                    compose.waitUntil(30_000) {
                        node = runBlocking { repository.getConversationById(chat.id) }
                            ?.messageNodes?.lastOrNull { it.currentMessage.toText().trim() == text }
                        node != null
                    }
                    val found = requireNotNull(node)
                    timeline.performScrollToKey(found.id)
                    awaitNode(hasText(text))
                    compose.onNode(hasText(text)).assertIsDisplayed()
                    return found
                }
                send("Find VILLASPRIG")
                awaitReply("I found the earlier entry.")
                compose.onNode(hasTestTag("chat.modelPicker"), useUnmergedTree = true).performTouchInput { click() }
                val model = hasText(deepSeek.displayName)
                awaitNode(model)
                compose.onNode(model).performClick()
                compose.waitUntil(10_000) {
                    runBlocking { repository.getConversationById(chat.id) }?.config?.chatModelId == deepSeek.id
                }
                send("VILLASPRIG?")
                val replyText = "Original: seven blue umbrellas rest by the pool."
                awaitReply(replyText)
                val reply = hasText(replyText)
                compose.onNode(reply).performTouchInput { doubleClick() }
                compose.onNode(hasContentDescription("查看调用详情和原始结构")).performClick()
                compose.onNode(hasText("原始结构")).performClick()
                compose.onNode(hasText("复制 JSON")).assertIsDisplayed()
                compose.onNode(hasText("调用详情")).performClick()
                awaitNode(hasText("本轮上下文"))
                val decisions = hasTestTag("context.resolutions.RETRIEVED_EVIDENCE")
                compose.onNode(decisions).performScrollTo().performClick()
                awaitNode(hasText("merged"))
                awaitNode(hasText("dropped_conflict"))
                compose.onNode(decisions).performClick()
                val link = hasText("打开原聊天 · conversation_archive")
                awaitNode(link)
                compose.onNode(link).performScrollTo()
                captureJourneyWindow("recall-inspector.png")
                compose.onNode(link).performClick()
                val archived =
                    hasText(original) and hasAnyAncestor(hasTestTag("chat.node.${source.messageNodes.first().id}"))
                awaitNode(archived)
                compose.onNode(archived).assertIsDisplayed()
                captureJourneyWindow("recall-original.png")
            }
        } finally {
            runBlocking {
                koin.get<ChatService>().deleteConversation(source.id)
                store.update { oldSettings }
            }
        }
    }

    @Test
    fun usageLineOpensScrollableExistingDetailsAndRealWireReceipts() {
        // Synthetic persisted receipts, never an outbound request or a real account.
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val old = runBlocking { store.awaitLoaded() }
        val db = koin.get<AppDatabase>()
        val facts = koin.get<me.rerere.rikkahub.data.runtime.RuntimeFactStore>()
        val taskId = "v1253-usage-${Uuid.random()}"
        val attemptIds = listOf("$taskId/1", "$taskId/2")
        val prompt = 66_463
        val completion = 696
        val cached = 2560
        val latest = me.rerere.ai.core.TokenUsage(promptTokens = prompt, completionTokens = completion,
            cachedTokens = cached, cacheReadReported = true, cacheWriteReported = true)
        val original = UIMessage.assistant("合成测试：用量与缓存入口。")
            .copy(runtimeTaskId = taskId, usage = latest.copy(promptTokens = 131_712),
                lastUsage = latest, stepCount = 2, finishedAt = kotlinx.datetime.LocalDateTime(2026, 12, 30, 0, 0, 5),
                createdAt = kotlinx.datetime.LocalDateTime(2026, 12, 30, 0, 0), generationTimeMs = 5000)
        val chat = Conversation.ofId(Uuid.random(), assistantId = old.assistantId)
            .updateCurrentMessages(listOf(original))
        val recordIds = mutableListOf<Long>()
        try {
            runBlocking {
                store.update { it.copy(displaySetting = it.displaySetting.copy(showTokenUsage = true)) }
                val operation = me.rerere.rikkahub.data.datastore.ModelOperation.CHAT
                val task = me.rerere.rikkahub.data.runtime.RuntimeTaskExecution(taskId, operation, "step-2",
                    me.rerere.rikkahub.data.runtime.RuntimeExecutionStatus.COMPLETED,
                    me.rerere.rikkahub.data.runtime.ModelRoutingSnapshot(operation, 1L, 1L, emptyList(), 1000L),
                    createdAt = 1000L, updatedAt = 7000L, conversationId = chat.id)
                for ((i, id) in attemptIds.withIndex()) {
                    val start = 1000L + i * 3000L
                    val actual = "synthetic-receipt-model-with-a-very-long-name-for-wrapping-test"
                    val attempt = me.rerere.rikkahub.data.runtime.ModelAttemptFact(id, taskId, "step-${i + 1}", i + 1,
                        providerId = "synthetic", modelId = "synthetic-model", modelName = actual,
                        status = me.rerere.rikkahub.data.runtime.ModelAttemptStatus.RUNNING,
                        decisionReason = "fixture", startedAt = start)
                    facts.recordAttemptStarted(task, attempt, "本机合成回执", actual)
                    facts.recordProviderEvidence(id, me.rerere.ai.ui.ModelCallEvidence(
                        configuredModel = actual, requestedModel = actual, actualModel = actual,
                        actualModelEvidenceSource = "fixture", responseId = "synthetic-response-$i", attemptId = id,
                        timestampEpochMillis = start))
                    val row = db.usageRecordDao().insert(me.rerere.rikkahub.data.db.entity.UsageRecordEntity(
                        createdAt = start, source = "CHAT", providerId = "synthetic", modelId = "synthetic-model",
                        modelName = actual, assistantId = old.assistantId.toString(), conversationId = chat.id.toString(),
                        promptTokens = if (i == 0) 65_249 else prompt, completionTokens = completion,
                        cachedTokens = if (i == 0) 0 else cached, durationMs = 3000L,
                        cacheReadReported = true, cacheWriteReported = i != 0,
                        prefixRelation = if (i == 0) "WIRE/FIRST_OR_PROCESS_RESTART/CHATGPT_RESPONSES/API_DEFAULT" else
                            "WIRE/SAME_TURN/CHATGPT_RESPONSES/EXPLICIT_12H_SENT",
                        prefixSameSegment = if (i == 0) null else true,
                        prefixCommonChars = if (i == 0) null else 25_600,
                        prefixPreviousChars = 65_249, prefixCurrentChars = prompt,
                        prefixChangeKind = if (i == 0) null else "TOOLS_CHANGED", prefixSameTools = if (i == 0) null else false))
                    recordIds += row
                    facts.linkUsage(id, row, null, me.rerere.rikkahub.data.runtime.RuntimeBillingSource.SUBSCRIPTION)
                    facts.finishAttempt(id, me.rerere.rikkahub.data.runtime.ModelAttemptStatus.SUCCEEDED, null, start + 3000)
                }
            }
            // Verify the persisted source of truth before driving the real sheet. A missing
            // insert/usage join must fail distinctly, not look like an offscreen Compose row.
            runBlocking {
                val persisted = requireNotNull(facts.taskDetail(taskId))
                assertEquals(attemptIds, persisted.attempts.map { it.id })
                assertEquals(2, persisted.attempts.count { it.usage != null })
            }
            withPrimaryChat(chat) {
                val usage = hasTestTag("chat.message.usage/${original.id}")
                val calls = hasTestTag("chat.message.detail.calls")
                fun reachReceiptRow(matcher: SemanticsMatcher) {
                    // The production scroll container clips its children on short screens.
                    // Search by scrolling, as a user must, even when an offscreen merged
                    // semantics node is not exposed yet. Wait only for real UI/data, never
                    // inject a synthetic row into the sheet or accept a missing receipt.
                    var lastFailure: Throwable? = null
                    try {
                        compose.waitUntil(25_000) {
                            try {
                                compose.onNode(calls).performScrollToNode(matcher)
                                compose.onNode(matcher).isDisplayed()
                            } catch (failure: AssertionError) {
                                lastFailure = failure
                                false
                            }
                        }
                        compose.onNode(matcher).assertIsDisplayed()
                    } catch (failure: Throwable) {
                        // Retain the still-visible real detail before ActivityScenario closes;
                        // only synthetic fixture content can be present in this journey.
                        Log.e("PreflightUsage", "Cannot reach real attempt row", lastFailure ?: failure)
                        runCatching { captureJourneyWindow("v1253-usage-failure-detail.png") }
                        throw failure
                    }
                }
                awaitNode(usage)
                compose.onNode(usage).performScrollTo()
                val row = compose.onNode(usage).fetchSemanticsNode().boundsInRoot
                // Four separate accessible values remain in one row in the real chat layout.
                val values = compose.onAllNodes(hasAnyAncestor(usage) and
                    (hasContentDescription("2 步") or hasContentDescription("生成速度", substring = true) or
                        hasContentDescription("末次有回执请求上下文占用", substring = true) or
                        hasContentDescription("末次缓存读取", substring = true)), useUnmergedTree = true)
                    .fetchSemanticsNodes()
                assertEquals(4, values.size)
                assertTrue(values.all { kotlin.math.abs(it.boundsInRoot.center.y - row.center.y) < 4f })
                // The prior failure screenshot specifically showed actual speed in the line
                // (1,392 completion tokens / 6 seconds) but fallback totals in the sheet
                // (696 / 5). Assert the canonical persisted snapshot on BOTH surfaces.
                val actualSpeed = hasContentDescription("生成速度 232.0 token 每秒")
                compose.waitUntil(25_000) {
                    compose.onAllNodes(actualSpeed, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNode(actualSpeed, useUnmergedTree = true).assertIsDisplayed()
                captureJourneyWindow("v1253-usage-line.png")
                compose.onNode(usage).performClick()
                awaitNode(calls)
                compose.onNode(hasText("消息详情")).assertIsDisplayed()
                compose.onNode(hasText("用量")).assertIsDisplayed()
                compose.onNode(hasText("131712 / 1392")).assertExists()
                compose.onNode(hasText("131712 / 696")).assertDoesNotExist()
                val attempt1 = hasTestTag("chat.usage.attempt/${attemptIds[0]}")
                val attempt2 = hasTestTag("chat.usage.attempt/${attemptIds[1]}")
                reachReceiptRow(attempt1)
                reachReceiptRow(attempt2)
                compose.onNode(hasText("首次差异")).assertDoesNotExist()
                compose.onNode(attempt2).performClick()
                val prefix = hasText("实际请求相同文本前缀")
                compose.onNode(prefix).performScrollTo().assertIsDisplayed()
                val fmt = java.text.NumberFormat.getIntegerInstance()
                compose.onNode(hasText("至少 ${fmt.format(25600)} 字符 / 前次 ${fmt.format(65249)}")).assertExists()
                compose.onNode(hasText("首次差异")).performScrollTo().assertIsDisplayed()
                compose.onNode(hasText("工具定义变化（可能影响此前缀）")).assertExists()
                compose.onNode(hasText("工具定义比较")).performScrollTo().assertIsDisplayed()
                compose.onNode(hasText("已变")).assertExists()
                compose.onNode(hasText("实际发送缓存设置")).performScrollTo().assertIsDisplayed()
                compose.onNode(hasText("显式 12 小时（已发送；非命中回执）")).assertExists()
                compose.onNode(prefix).performScrollTo()
                captureJourneyWindow("v1253-usage-wire-detail.png")
                reachReceiptRow(attempt2)
                compose.onNode(attempt2).performClick()
                compose.onNode(prefix).assertDoesNotExist()
                // Existing raw and original-content paths are still the same sheet.
                compose.onNode(hasContentDescription("关闭消息详情")).performClick()
                val bubble = hasText(original.toText())
                awaitNode(bubble)
                compose.onNode(bubble).performTouchInput { doubleClick() }
                awaitNode(hasText("原始内容"))
                compose.onNode(hasContentDescription("查看调用详情和原始结构")).performClick()
                awaitNode(calls)
                reachReceiptRow(attempt2)
                compose.onNode(hasText("原始结构")).performClick()
                awaitNode(hasText("复制 JSON"))
            }
        } finally {
            runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                db.openHelper.writableDatabase.execSQL("DELETE FROM runtime_model_attempt_fact WHERE task_id = ?", arrayOf(taskId))
                recordIds.forEach { id -> db.openHelper.writableDatabase.execSQL("DELETE FROM usage_record WHERE id = ?", arrayOf(id)) }
                store.update { old }
            }
        }
    }

    @Test
    fun longPressAssistantBubbleAndCorrectWithoutModel() {
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val settings = runBlocking { store.awaitLoaded() }
        val original = UIMessage.assistant("这是一条待订正的回复")
        val corrected = "这是已经订正的回复"
        val chat = Conversation.ofId(Uuid.random(), assistantId = settings.assistantId)
            .updateCurrentMessages(listOf(original))
        try {
            runBlocking { store.update { it.copy(providers = emptyList()) } }
            assertTrue(runBlocking { store.awaitLoaded() }.getChatModelOf(chat) == null)
            withPrimaryChat(chat) {
                val bubble = hasText(original.toText())
                val context = InstrumentationRegistry.getInstrumentation().targetContext
                val edit = hasTestTag("chat.orbit.Edit") and hasClickAction()
                fun back() = InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(
                    android.view.KeyEvent.KEYCODE_BACK
                )
                fun openMenu() {
                    awaitNode(bubble)
                    compose.onNode(bubble).performTouchInput { longClick() }
                    awaitNode(edit)
                }
                awaitNode(bubble)
                compose.captureJourneyFrame("chat-timeline.png")
                compose.onNode(bubble).performTouchInput { doubleClick() }
                awaitNode(hasText("原始内容"))
                captureJourneyWindow("chat-details.png")
                compose.onNode(hasContentDescription("查看调用详情和原始结构")).performClick()
                compose.onNode(hasText("原始结构")).performClick()
                awaitNode(hasText("复制 JSON"))
                captureJourneyWindow("chat-details-expanded.png")
                back()
                openMenu()
                captureJourneyWindow("chat-menu.png")
                compose.onNode(hasTestTag("chat.orbit.React") and hasClickAction()).performClick()
                awaitNode(hasText("💙"))
                captureJourneyWindow("chat-reactions.png")
                back()
                openMenu()
                compose.onNode(hasTestTag("chat.orbit.Remove") and hasClickAction()).performClick()
                awaitNode(hasText("永久删除"))
                val hideBounds = compose.onNode(hasText("隐藏")).fetchSemanticsNode().boundsInRoot
                val deleteBounds = compose.onNode(hasText("永久删除")).fetchSemanticsNode().boundsInRoot
                assertEquals(hideBounds.center.y, deleteBounds.center.y, 1f)
                assertTrue(hideBounds.right <= deleteBounds.left)
                captureJourneyWindow("chat-hide-delete.png")
                compose.onNode(hasText("永久删除")).performClick()
                awaitNode(hasText("永久删除这条消息？"))
                captureJourneyWindow("chat-confirm.png")
                // Tap the dimmed area above the dialog and verify the original survives.
                val inst = InstrumentationRegistry.getInstrumentation()
                val now = android.os.SystemClock.uptimeMillis()
                for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                    val metrics = context.resources.displayMetrics
                    val event = android.view.MotionEvent.obtain(
                        now,
                        android.os.SystemClock.uptimeMillis(),
                        action,
                        metrics.widthPixels / 2f,
                        metrics.heightPixels * .16f,
                        0
                    )
                    event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                    try {
                        inst.sendPointerSync(event)
                    } finally {
                        event.recycle()
                    }
                }
                compose.waitUntil(5_000) { compose.onAllNodes(hasText("永久删除这条消息？")).fetchSemanticsNodes().isEmpty() }
                val composer = hasTestTag("chat_input")
                val draft = "还未发送的草稿"
                compose.onNode(composer, useUnmergedTree = true).performTextReplacement(draft)
                fun openEditor() {
                    openMenu()
                    compose.onNode(edit).performClick()
                    awaitNode(hasText("编辑消息"))
                }
                val editor = hasSetTextAction() and hasText(original.toText())
                openEditor()
                compose.onNode(editor).performTextReplacement("取消这次修改")
                compose.onNode(hasText("取消") and hasAnyAncestor(androidx.compose.ui.test.isDialog())).performClick()
                awaitNode(bubble)
                openEditor()
                val editorBounds = compose.onNode(editor).fetchSemanticsNode().boundsInWindow
                assertTrue(editorBounds.height > context.resources.displayMetrics.heightPixels * .4f)
                captureJourneyWindow("chat-message-editor.png")
                compose.onNode(editor).performTextReplacement(corrected)
                compose.onNode(hasText("保存") and hasAnyAncestor(androidx.compose.ui.test.isDialog())).performClick()
                val savedText =
                    hasText(corrected) and hasAnyAncestor(hasTestTag("chat.node.${chat.messageNodes.single().id}"))
                awaitNode(savedText)
                compose.onNode(composer and hasText(draft), useUnmergedTree = true).assertExists()
                val repo = koin.get<ConversationRepository>()
                compose.waitUntil(10_000) {
                    runBlocking { repo.getConversationById(chat.id) }?.currentMessages?.singleOrNull()?.toText() ==
                        corrected
                }
                val saved = requireNotNull(runBlocking { repo.getConversationById(chat.id) }).currentMessages.single()
                assertEquals(original.id, saved.id)
                assertEquals(original.createdAt, saved.createdAt)
                assertEquals(original.toText(), saved.asModelHistoryVersion().toText())
                assertTrue(runBlocking { koin.get<ChatService>().getGenerationJobStateFlow(chat.id).first() } == null)
            }
        } finally {
            runBlocking { store.update { it.copy(providers = settings.providers) } }
        }
    }

    @Test
    fun softwareForkRoundTrip() = checkForkRoundTrip(software = true)

    @Test
    fun osForkRoundTrip() = checkForkRoundTrip(software = false)

    private fun awaitSettledInput(scenario: ActivityScenario<RouteActivity>, keyboardOpen: Boolean): Rect {
        val input = compose.onNode(hasTestTag("chat_input"), useUnmergedTree = true)
        var lastBounds: Rect? = null
        var lastImeHeight = 0
        var stableSince = 0L
        // The Android keyboard animates on the system clock, independently of Compose's test clock.
        compose.waitUntil(timeoutMillis = 30_000) {
            var imeHeight = 0
            scenario.onActivity { activity ->
                val insets = ViewCompat.getRootWindowInsets(activity.window.decorView)
                val ime = WindowInsetsCompat.Type.ime()
                if (insets != null && insets.isVisible(ime)) imeHeight = insets.getInsets(ime).bottom
            }
            val bounds = input.fetchSemanticsNode().boundsInRoot
            val now = SystemClock.uptimeMillis()
            if (imeHeight != lastImeHeight || bounds != lastBounds) stableSince = now
            lastImeHeight = imeHeight
            lastBounds = bounds
            (imeHeight > 0) == keyboardOpen && bounds.height > 0f && now - stableSince >= 350
        }
        Log.i("ChatHistory", "Keyboard settled at ${lastImeHeight}px; composer at $lastBounds")
        return requireNotNull(lastBounds)
    }

    private fun checkForkRoundTrip(software: Boolean) {
        val koin = GlobalContext.get()
        val repo = koin.get<ConversationRepository>()
        val service = koin.get<ChatService>()
        val owner = runBlocking { koin.get<SettingsStore>().awaitLoaded().assistantId }
        val anchor = UIMessage.user("在这里分叉")
        val source = Conversation.ofId(Uuid.random(), assistantId = owner).copy(title = "原路线")
            .updateCurrentMessages(listOf(anchor, UIMessage.assistant("原路的后续")))
        withPrimaryChat(source, software) { scenario ->
            val fork = runBlocking { service.forkConversationAtMessage(source.id, anchor.id) }
            try {
                val destination = fork.updateCurrentMessages(fork.currentMessages + UIMessage.assistant("支路的后续"))
                runBlocking { repo.updateConversation(destination) }
                val input = hasTestTag("chat_input")
                val start = hasTestTag("chat.branch.switch.${source.messageNodes.first().id}")
                val back = hasTestTag("chat.branch.switch.${fork.messageNodes.first().id}")
                val title = hasTestTag("chat.branch.title")
                awaitNode(start)
                compose.onNode(
                    input,
                    useUnmergedTree = true
                ).performTouchInput { click() }.performTextReplacement("原路草稿")
                scenario.onActivity { activity ->
                    WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                        .show(WindowInsetsCompat.Type.ime())
                }
                val inputBounds = awaitSettledInput(scenario, keyboardOpen = true)
                val bar = compose.onNode(hasTestTag("chat.topbar"), useUnmergedTree = true)
                val barBounds = bar.fetchSemanticsNode().boundsInRoot
                compose.onNode(title and hasText(source.title)).assertIsDisplayed()

                fun rowX(node: MessageNode): Float? = compose.onAllNodes(
                    hasTestTag("chat.node.${node.id}"),
                    useUnmergedTree = true
                )
                    .fetchSemanticsNodes().singleOrNull()?.positionInRoot?.x
                fun advanceUntil(description: String, match: () -> Boolean) {
                    compose.waitUntil(timeoutMillis = 20_000) {
                        compose.mainClock.advanceTimeByFrame()
                        match()
                    }
                    Log.i("ChatHistory", description)
                }
                val userX = requireNotNull(rowX(source.messageNodes.first()))
                val assistantX = requireNotNull(rowX(source.messageNodes.last()))
                val mode = if (software) "SET" else "OS"
                captureJourneyWindow("CHAT-013-$mode-start.png")
                compose.mainClock.autoAdvance = false
                try {
                    compose.onNode(start).performClick()
                    advanceUntil("selected bubble stays while the following reply leaves") {
                        val u = rowX(source.messageNodes.first())
                        val a = rowX(source.messageNodes.last())
                        u != null && a != null && kotlin.math.abs(u - userX) < 1f && a < assistantX - 1
                    }
                    captureJourneyWindow("CHAT-013-$mode-leaving.png")
                    assertEquals(barBounds, bar.fetchSemanticsNode().boundsInRoot)
                    assertEquals(
                        inputBounds,
                        compose.onNode(input, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                    )
                    advanceUntil("selected bubble stays while the destination reply arrives") {
                        val u = rowX(destination.messageNodes.first())
                        val a = rowX(destination.messageNodes.last())
                        u != null && a != null && kotlin.math.abs(u - userX) < 1f && a < assistantX - 1 &&
                            rowX(source.messageNodes.first()) == null
                    }
                    captureJourneyWindow("CHAT-013-$mode-entering.png")
                    assertEquals(barBounds, bar.fetchSemanticsNode().boundsInRoot)
                    assertEquals(
                        inputBounds,
                        compose.onNode(input, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                    )
                } finally {
                    compose.mainClock.autoAdvance = true
                }
                awaitNode(back)
                compose.onNode(title and hasText(fork.title)).assertIsDisplayed()
                compose.onNode(hasText("支路的后续")).assertIsDisplayed()
                captureJourneyWindow("CHAT-013-$mode-arrived.png")
                compose.onNode(hasText("原路的后续")).assertDoesNotExist()
                assertEquals(
                    inputBounds,
                    compose.onNode(input, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                )
                compose.onNode(hasText("原路草稿")).assertDoesNotExist()
                assertEquals(inputBounds, awaitSettledInput(scenario, keyboardOpen = true))
                scenario.onActivity { activity ->
                    WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                        .hide(WindowInsetsCompat.Type.ime())
                }
                val closedBounds = awaitSettledInput(scenario, keyboardOpen = false)
                compose.onNode(back).performClick()
                awaitNode(start)
                compose.onNode(hasText("原路的后续")).assertIsDisplayed()
                compose.onNode(hasText("支路的后续")).assertDoesNotExist()
                compose.onNode(hasText("原路草稿")).assertExists()
                assertEquals(closedBounds, awaitSettledInput(scenario, keyboardOpen = false))
                runBlocking {
                    for (saved in listOf(source, destination)) {
                        val actual = requireNotNull(repo.getConversationById(saved.id))
                        assertEquals(saved.currentMessages.map { it.id }, actual.currentMessages.map { it.id })
                        assertEquals(
                            saved.messageNodes.map { it.selectIndex },
                            actual.messageNodes.map { it.selectIndex }
                        )
                        assertTrue(service.getGenerationJobStateFlow(saved.id).first() == null)
                    }
                }
            } finally {
                runBlocking { service.deleteConversation(fork.id) }
            }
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
