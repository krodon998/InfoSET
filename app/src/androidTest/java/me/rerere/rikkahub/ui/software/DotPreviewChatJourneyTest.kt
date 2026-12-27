package me.rerere.rikkahub.ui.software

import android.content.Intent
import android.content.ContentValues
import android.graphics.Bitmap
import android.provider.MediaStore
import android.os.SystemClock
import android.util.Log
import android.view.ViewConfiguration
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.SemanticsProperties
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
import me.rerere.rikkahub.data.model.insertContextCheckpoint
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
    /** The radial menu is composed in the same real window as the blurred chat.
     * A semantic action may exist while still scaled/translucent at the centre;
     * prove the actual dispersed icons on the physical display, not only the blur. */
    private fun captureOpenedMessageOrbit(before: Bitmap) {
        val actions = listOf("Copy", "Quote", "React", "Fork", "Renew", "Edit", "Remove")
        val minIcon = with(compose.density) { 14.dp.toPx() }
        val minSeparation = with(compose.density) { 25.dp.toPx() }
        val pad = with(compose.density) { 3.dp.toPx() }
        data class OrbitProof(val geometry: Boolean, val ink: Set<String>, val detail: String) {
            val valid get() = geometry && ink.size >= 6 && "Copy" in ink && "React" in ink
        }
        fun examine(frame: Bitmap): OrbitProof {
            val rects = linkedMapOf<String, Rect>()
            for (action in actions) {
                val target = hasTestTag("chat.orbit.$action")
                val icon = hasAnyAncestor(target) and SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription)
                val node = compose.onAllNodes(icon, useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
                    ?: continue
                rects[action] = compose.runOnIdle {
                    node.boundsInWindow.translate(node.positionOnScreen - node.positionInWindow)
                }
            }
            val all = rects.values.toList()
            val geometry = rects.size == actions.size && all.all {
                it.width >= minIcon && it.height >= minIcon && it.left >= 0f && it.top >= 0f &&
                    it.right <= frame.width && it.bottom <= frame.height
            } && all.indices.all { i ->
                (i + 1 until all.size).all { j -> (all[i].center - all[j].center).getDistance() >= minSeparation }
            }
            val ink = linkedSetOf<String>()
            val detail = mutableListOf<String>()
            if (geometry) for ((name, area) in rects) {
                // Allow the actual 1.9dp idle drift between semantics and the next
                // presented frame, but never include a whole glass lens or background.
                val target = Rect(area.left - pad, area.top - pad, area.right + pad, area.bottom + pad)
                val observed = checkpointTextInk(before, frame, target)
                if (observed.total >= .025f && observed.fresh >= .012f && observed.fresh >= observed.total * .25f) {
                    ink += name
                }
                detail += "$name:$observed"
            }
            return OrbitProof(geometry, ink, "bounds=$rects ink=$detail")
        }
        compose.mainClock.advanceTimeBy(1_500)
        var frame = checkpointWindow()
        try {
            var proof = examine(frame)
            repeat(3) {
                if (!proof.valid) {
                    frame.recycle()
                    compose.mainClock.advanceTimeBy(400)
                    frame = checkpointWindow()
                    proof = examine(frame)
                }
            }
            // Store the same physical window bitmap we measured, even on failure.
            // The journey's failing assertion keeps it out of passing evidence.
            checkpointEvidence("03-message-actions", frame)
            Log.i("DotPreviewChat", "Message Orbit: geometry=${proof.geometry} visible=${proof.ink} ${proof.detail}")
            assertTrue("Long-press menu remained transitional or actual action icons were not visible: " +
                "geometry=${proof.geometry} visible=${proof.ink} ${proof.detail}", proof.valid)
        } finally { if (!frame.isRecycled) frame.recycle() }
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
                val beforeOrbit = checkpointWindow()
                val react = hasTestTag("chat.orbit.React") and hasContentDescription("回应")
                try {
                    compose.onNode(bubble).assertIsDisplayed().performTouchInput { longClick() }
                    awaitNode(react)
                    compose.onNode(react).assertIsDisplayed()
                    captureOpenedMessageOrbit(beforeOrbit)
                } finally { beforeOrbit.recycle() }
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

    /** Read the actual app window after a SurfaceFlinger-presented frame. Semantics can exist
     * before the translucent checkpoint layer has been physically composited. */
    private fun checkpointWindow(): Bitmap {
        compose.awaitUniverseFrame()
        Thread.sleep(180)
        val captured = requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        if (captured.config != Bitmap.Config.HARDWARE) return captured
        return requireNotNull(captured.copy(Bitmap.Config.ARGB_8888, false)).also { captured.recycle() }
    }

    /** Save exactly the bitmap whose pixels were verified; never take a second screenshot. */
    private fun checkpointEvidence(name: String, frame: Bitmap) {
        if (InstrumentationRegistry.getArguments().getString("captureSoftwareHome") != "true") return
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "dot-chat-$name.png")
                put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/InfoSET-native-preview")
            }))
        requireNotNull(resolver.openOutputStream(uri)).use {
            check(frame.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    private fun checkpointDelta(a: Bitmap, b: Bitmap, area: Rect, threshold: Int = 18): Float {
        require(a.width == b.width && a.height == b.height)
        val left = area.left.toInt().coerceIn(0, a.width - 1)
        val right = area.right.toInt().coerceIn(left + 1, a.width)
        val top = area.top.toInt().coerceIn(0, a.height - 1)
        val bottom = area.bottom.toInt().coerceIn(top + 1, a.height)
        val width = right - left
        val height = bottom - top
        val x = IntArray(width * height)
        val y = IntArray(width * height)
        a.getPixels(x, 0, width, left, top, width, height)
        b.getPixels(y, 0, width, left, top, width, height)
        var different = 0
        for (i in x.indices) {
            if ((0..16 step 8).any { shift ->
                    kotlin.math.abs(((x[i] ushr shift) and 255) - ((y[i] ushr shift) and 255)) >= threshold
                }) different++
        }
        return different.toFloat() / x.size
    }

    private data class CheckpointInk(val total: Float, val fresh: Float, val spread: Float, val paper: Int)

    /** Match font polarity and spatially distributed *new* ink at the actual summary text node.
     * Light-on-dark and dark-on-light both work. A generic blurred/dimmed background cannot
     * pass merely by changing the paper; old chat glyphs moving out of view are not new ink. */
    private fun checkpointTextInk(before: Bitmap, frame: Bitmap, area: Rect): CheckpointInk {
        val x = area.left.toInt().coerceIn(0, frame.width - 1)
        val y = area.top.toInt().coerceIn(0, frame.height - 1)
        val w = area.right.toInt().coerceIn(x + 1, frame.width) - x
        val h = area.bottom.toInt().coerceIn(y + 1, frame.height) - y
        val pixels = IntArray(w * h)
        val previous = IntArray(w * h)
        frame.getPixels(pixels, 0, w, x, y, w, h)
        before.getPixels(previous, 0, w, x, y, w, h)
        fun luma(px: Int) = (((px ushr 16 and 255) * 77) + ((px ushr 8 and 255) * 150) + ((px and 255) * 29)) ushr 8
        val histogram = IntArray(256)
        for (px in pixels) histogram[luma(px)]++
        var accumulated = 0
        val paper = histogram.indices.first { i ->
            accumulated += histogram[i]
            accumulated >= pixels.size / 2
        }
        val polarity = if (paper >= 128) -1 else 1
        val bands = IntArray(8)
        var ink = 0
        var fresh = 0
        for (i in pixels.indices) {
            val value = luma(pixels[i])
            if ((value - paper) * polarity < 60) continue
            ink++
            if ((value - luma(previous[i])) * polarity < 32) continue
            fresh++
            bands[(i % w) * bands.size / w]++
        }
        // Actual strokes must occupy a sequence across the line, not just one icon,
        // corner shadow or old glyph. Ignore an isolated changed pixel in a band.
        val spread = bands.count { it >= maxOf(3, pixels.size / 1_000) }.toFloat() / bands.size
        return CheckpointInk(ink.toFloat() / pixels.size, fresh.toFloat() / pixels.size, spread, paper)
    }

    /** Saved checkpoint via the same repository and real chat route as normal messages.
     * Endpoint stills only: explicitly settle animation and wait for compositor presentation.
     * No inference, compression request, provider call or generated checkpoint is made. */
    @Test fun savedCheckpointOrbitReturnsToChat() = fixture { seed ->
        val summary = "本地预览摘要：今晚看过星光，约好明日沿河散步。"
        val following = "明天见，我们带上那本书。"
        val source = seed.updateCurrentMessages(seed.currentMessages + listOf(
            UIMessage.user("就这样约定吧。"), UIMessage.assistant(following),
        ))
        val chat = requireNotNull(source.insertContextCheckpoint(source.messageNodes[1].id, summary))
        val saved = chat.currentMessages.single { it.isContextCheckpoint }
        val marker = hasTestTag("chat.checkpoint.marker.${saved.id}")
        val panel = hasTestTag("chat.checkpoint.summary")
        val close = hasTestTag("chat.checkpoint.collapse")
        withPrimaryChat(chat) {
            awaitNode(hasText(following, substring = true))
            awaitNode(marker)
            val parked = compose.onNode(marker, useUnmergedTree = true)
            parked.assertIsDisplayed()
            val y = parked.fetchSemanticsNode().boundsInRoot.center.y
            val before = checkpointWindow()
            try {
                checkpointEvidence("checkpoint-parked", before)
                parked.performTouchInput { click() }
                awaitNode(panel)
                awaitNode(hasText(summary, substring = true))
                val summaryPanel = compose.onNode(panel, useUnmergedTree = true)
                summaryPanel.assertIsDisplayed()
                // The reading layer's production animation is 820ms. Never capture the
                // semantic-but-transparent intermediate frame as proof of an opened summary.
                compose.mainClock.advanceTimeBy(1_200)
                compose.waitForIdle()
                val panelNode = summaryPanel.fetchSemanticsNode()
                val textNode = compose.onNode(hasText(summary, substring = true)).assertIsDisplayed().fetchSemanticsNode()
                val (region, textRegion) = compose.runOnIdle {
                    panelNode.boundsInWindow.translate(panelNode.positionOnScreen - panelNode.positionInWindow) to
                        textNode.boundsInWindow.translate(textNode.positionOnScreen - textNode.positionInWindow)
                }
                assertTrue("Summary text must have a real laid-out screen region", textRegion.width > 12f && textRegion.height > 8f)
                val interior = Rect(before.width * .08f, before.height * .10f,
                    before.width * .92f, before.height * .88f)
                fun visible(frame: Bitmap): Boolean {
                    val ink = checkpointTextInk(before, frame, textRegion)
                    // Paper-on-paper may have a low-intensity edge/wash; use a gentler
                    // channel threshold there, but require independently confirmed new
                    // high-contrast, correct-polarity strokes across the real text target.
                    val panelChanged = checkpointDelta(before, frame, region, threshold = 8)
                    return checkpointDelta(before, frame, interior) >= .035f && panelChanged >= .12f &&
                        checkpointDelta(before, frame, textRegion) >= .10f &&
                        ink.total >= .015f && ink.fresh >= .012f && ink.fresh >= ink.total * .35f && ink.spread >= .5f
                }
                var opened = checkpointWindow()
                try {
                    repeat(3) {
                        if (!visible(opened)) {
                            opened.recycle()
                            compose.mainClock.advanceTimeBy(400)
                            opened = checkpointWindow()
                        }
                    }
                    val bodyChange = checkpointDelta(before, opened, region)
                    val softBodyChange = checkpointDelta(before, opened, region, threshold = 8)
                    val windowChange = checkpointDelta(before, opened, interior)
                    val textChange = checkpointDelta(before, opened, textRegion)
                    val textInk = checkpointTextInk(before, opened, textRegion)
                    val proved = visible(opened)
                    Log.i("DotPreviewChat", "Checkpoint opened: interior=$windowChange panel=$bodyChange paperPanel=$softBodyChange area=$region text=$textChange ink=$textInk")
                    // Keep the exact raw full-window bitmap even on failure. The evidence
                    // manifest keys this name, and an assertion failure still marks the
                    // case as failed; it must not discard the very frame we need to inspect.
                    checkpointEvidence("checkpoint-summary", opened)
                    assertTrue("Summary semantics existed but no physically presented optical panel: " +
                        "interior=$windowChange panel=$bodyChange paperPanel=$softBodyChange text=$textChange ink=$textInk", proved)
                    compose.onNode(close, useUnmergedTree = true).assertIsDisplayed().performTouchInput { click() }
                    compose.waitUntil(15_000) {
                        compose.onAllNodes(panel, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
                    }
                    awaitNode(marker)
                    parked.assertIsDisplayed()
                    compose.onNode(hasText(following, substring = true)).assertIsDisplayed()
                    assertEquals("The parked checkpoint must return to its actual chat anchor",
                        y, parked.fetchSemanticsNode().boundsInRoot.center.y, 1.5f)
                    compose.mainClock.advanceTimeBy(800)
                    val restored = checkpointWindow()
                    try {
                        val collapseChange = checkpointDelta(opened, restored, interior)
                        val restoration = checkpointDelta(before, restored, interior)
                        Log.i("DotPreviewChat", "Checkpoint restored: collapse=$collapseChange parked=$restoration")
                        val restoredVisible = collapseChange >= .035f && restoration < windowChange * .5f
                        checkpointEvidence("checkpoint-restored", restored)
                        assertTrue("Summary did not physically collapse back to the parked chat: " +
                            "collapse=$collapseChange parked=$restoration opened=$windowChange", restoredVisible)
                    } finally { restored.recycle() }
                } finally { if (!opened.isRecycled) opened.recycle() }
            } finally { before.recycle() }
            val persisted = runBlocking {
                GlobalContext.get().get<ConversationRepository>().getConversationById(chat.id)
            }
            assertTrue(persisted?.currentMessages?.any { it.id == saved.id && it.isContextCheckpoint } == true)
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
                            if (!beforeFollowup) {
                                compose.onNode(searchField).performTextReplacement("模型 B")
                                compose.onNode(hasText("预览 · 模型 B")).assertIsDisplayed()
                                compose.onNode(hasText("预览 · 模型 A")).assertDoesNotExist()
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
