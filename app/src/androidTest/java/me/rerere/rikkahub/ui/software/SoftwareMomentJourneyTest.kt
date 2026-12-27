package me.rerere.rikkahub.ui.software

import androidx.compose.ui.test.performTextClearance
import android.content.ContentValues
import android.graphics.Bitmap
import android.provider.MediaStore
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.ai.tools.NowToolNames
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.repository.DynamicPostRepository
import me.rerere.rikkahub.data.repository.FilesRepository
import me.rerere.rikkahub.ui.components.message.ChatMessageToolStep
import me.rerere.rikkahub.ui.components.message.LocalOpenChatMoment
import me.rerere.rikkahub.ui.components.ui.ChainOfThought
import me.rerere.rikkahub.ui.pages.software.LocalMomentFiles
import me.rerere.rikkahub.ui.pages.software.MomentDetailPage
import me.rerere.rikkahub.ui.pages.software.MomentDetailVM
import me.rerere.rikkahub.ui.pages.software.SoftwareHomePage
import me.rerere.rikkahub.ui.pages.software.SoftwareHomeVM
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.File

@org.junit.runner.RunWith(AndroidJUnit4::class)
class SoftwareMomentJourneyTest {
    private val compose = createComposeRule()
    private var mailboxFixtureDb: AppDatabase? = null
    private var mailboxFixtureHistoryDir: File? = null

    @get:Rule val resources: org.junit.rules.RuleChain = org.junit.rules.RuleChain
        .outerRule(object : org.junit.rules.ExternalResource() {
            override fun after() {
                mailboxFixtureDb?.close()
                mailboxFixtureHistoryDir?.deleteRecursively()
            }
        })
        .around(compose)

    private fun awaitText(label: String) {
        try {
            compose.waitUntil(10_000) {
                compose.onAllNodes(androidx.compose.ui.test.hasText(label)).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (failure: Throwable) {
            val roots = compose.onAllNodes(isRoot())
            for (i in roots.fetchSemanticsNodes().indices) {
                android.util.Log.i(
                    "MomentJourney",
                    roots[i].printToString(6)
                )
            }
            throw failure
        }
    }

    @Test
    fun futureMailSendReviewAndRecipientUnseal() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        mailboxFixtureDb = db
        val mailbox = db.mailboxLetterDao()
        val historyDir = File(context.cacheDir, "mailbox-journey-" + System.nanoTime()).apply { mkdirs() }
        mailboxFixtureHistoryDir = historyDir
        val mailboxHome = me.rerere.rikkahub.data.repository.DaddyHomeRepository(db.daddyHomeDao())
        val mailboxScheduler = me.rerere.rikkahub.data.repository.RecoverySchedulerRepository(
            database = db,
            dao = db.recoveryScheduleDao(),
            dynamicPostDao = db.dynamicPostDao(),
            mailboxLetterDao = mailbox,
        )
        val mailboxDrafts = me.rerere.rikkahub.data.repository.MailboxDraftService(
            me.rerere.rikkahub.data.repository.MailboxRepository(mailbox),
            me.rerere.rikkahub.data.repository.HistoricalImportService(db, historyDir),
            mailboxHome,
            mailboxScheduler,
        )
        val arrival = System.currentTimeMillis() - 1000
        val fixture = me.rerere.rikkahub.data.db.entity.MailboxLetterEntity(
            id = java.util.UUID.randomUUID().toString(), title = "合成收件标题", summary = "合成的封存摘要",
            salutation = null, body = "只有亲手拆封才能读到的合成正文", signature = null,
            unlockAt = arrival, writtenAt = arrival - 1000, openedAt = null, source = "ai", sourceRef = null,
        )
        runBlocking { mailbox.insert(fixture) }
        val stack = androidx.compose.runtime.mutableStateListOf<androidx.navigation3.runtime.NavKey>(
            me.rerere.rikkahub.Screen.SoftwareHome,
            me.rerere.rikkahub.Screen.Mailbox
        )
        val nav = me.rerere.rikkahub.ui.context.Navigator(stack)
        compose.setJourneyContent {
            // A bare component rule defaults to a light Material palette even under OS night.
            // Use the same application theme provider as a live route on both sides.
            me.rerere.rikkahub.ui.theme.RikkahubTheme(me.rerere.rikkahub.ui.theme.ColorMode.SYSTEM) {
                check(me.rerere.rikkahub.ui.theme.LocalDarkMode.current == androidx.compose.foundation.isSystemInDarkTheme())
                CompositionLocalProvider(
                    me.rerere.rikkahub.ui.context.LocalNavController provides nav,
                    me.rerere.rikkahub.ui.context.LocalToaster provides me.rerere.ui.toast.rememberToasterState(),
                ) {
                    val route = stack.last()
                    if (route is me.rerere.rikkahub.Screen.MailboxLetter) {
                        me.rerere.rikkahub.ui.pages.mailbox.MailboxLetterPage(route.id, dao = mailbox)
                    } else {
                        me.rerere.rikkahub.ui.pages.mailbox.MailboxPage(
                            onOpenLetter = { nav.navigate(me.rerere.rikkahub.Screen.MailboxLetter(it)) },
                            dao = mailbox,
                            drafts = mailboxDrafts,
                            outgoingRecipientId = "synthetic-recipient",
                        )
                    }
                }
            }
        }
        val inboxTab = hasText("收信") and hasAnySibling(hasText("寄信"))
        fun selectFolder(label: String) {
            compose.onNodeWithContentDescription("信箱菜单").performClick()
            compose.waitForIdle()
            // The drawer can stay composed offscreen. Match the folder, not the page title.
            val option = hasText(label) and hasAnySibling(hasText("收藏的信件"))
            compose.onNode(option).performScrollTo().assertIsDisplayed().performClick()
            compose.waitForIdle()
        }
        awaitText("收信")
        compose.onNodeWithContentDescription("搜索").assertExists()
        selectFolder("未到的信件")
        awaitText("未到的信件")
        // The bottom tab returns to the last inbound folder, so choose the inbox explicitly.
        selectFolder("收信")
        compose.onNode(inboxTab).assertIsDisplayed()
        selectFolder("已寄出")
        awaitText("写信")
        compose.onNode(hasText("写信")).performClick()
        compose.onNodeWithText("保存草稿").assertDoesNotExist()
        compose.onNodeWithText("现在寄出").assertDoesNotExist()
        compose.onNodeWithContentDescription("标题").performTextInput("合成标题")
        compose.onNodeWithContentDescription("正文").performTextInput("合成的已寄原文")
        compose.waitForIdle()
        compose.captureJourneyFrame("InfoSET-Mail-write.png")
        // The compose root resizes while the IME is visible. Preserve the
        // complete real window (including keyboard) for full-screen evidence.
        captureJourneyWindow("InfoSET-Mail-write-window.png")
        compose.onNode(hasText("装信封")).performClick()
        awaitText("完成")
        compose.waitForIdle()
        compose.captureJourneyFrame("InfoSET-Mail-envelope.png")
        compose.onNodeWithContentDescription("返回编辑").performClick()
        awaitText("合成的已寄原文")
        compose.onNode(hasText("装信封")).performClick()
        awaitText("完成")
        check(runBlocking { mailbox.observeSentByUserTo("synthetic-recipient").first() }.isEmpty())
        compose.onNode(hasText("完成")).performClick()
        awaitText("存草稿")
        awaitText("现在寄出")
        compose.onNode(hasText("现在寄出")).performClick()
        awaitText("已寄出")
        val sentCard = hasText("已寄给 Aire")
        compose.waitUntil(10_000) { compose.onAllNodes(sentCard).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(sentCard).performClick()
        awaitText("合成的已寄原文")
        android.util.Log.i("MailJourney", "sent original visible")
        compose.onNodeWithContentDescription("返回信箱").performClick()
        compose.awaitUniverseFrame()
        compose.captureJourneyFrame("InfoSET-Mail-sent.png")
        compose.onNode(inboxTab).performClick()
        awaitText("待拆的信")
        compose.awaitUniverseFrame()
        compose.captureJourneyFrame("InfoSET-Mail-inbox.png")
        compose.onNode(hasText("待拆的信")).performClick()
        awaitText("拆封")
        check(compose.onAllNodes(hasText(fixture.body)).fetchSemanticsNodes().isEmpty())
        check(runBlocking { mailbox.getOpened(fixture.id, System.currentTimeMillis()) } == null)
        android.util.Log.i("MailJourney", "due envelope still sealed")
        compose.onNode(hasText("拆封")).performClick()
        awaitText(fixture.body)
        compose.awaitUniverseFrame()
        compose.captureJourneyFrame("InfoSET-Mail-open.png")
        android.util.Log.i("MailJourney", "recipient opened original")
        check(runBlocking { mailbox.getOpened(fixture.id, System.currentTimeMillis()) }?.openedAt != null)
        compose.onNodeWithContentDescription("返回信箱").performClick()
        awaitText("收信")
    }

    @Test
    fun chatToolResultOpensOriginalPostAndReturnsToItsMessage() {
        val posts = org.koin.core.context.GlobalContext.get().get<DynamicPostRepository>()
        val post = runBlocking { posts.publishNow("assistant:test", "测试作者", body = "来自源帖的合成正文") }
        val result = UIMessagePart.Tool(
            toolCallId = "synthetic-chat-result",
            toolName = NowToolNames.POST,
            input = """{"body":"旧参数不可显示"}""",
            output = listOf(UIMessagePart.Text("""{"status":"published","post_id":"${post.id}"}""")),
        )
        val detail = MomentDetailVM(post.id, posts, SavedStateHandle())
        try {
            compose.setJourneyContent {
                var selected by rememberSaveable { mutableStateOf<String?>(null) }
                val id = selected
                if (id == null) {
                    CompositionLocalProvider(LocalOpenChatMoment provides { postId, messageId ->
                        check(messageId == "synthetic-message")
                        selected = postId
                    }) {
                        ChainOfThought(steps = listOf(result)) { ChatMessageToolStep(it, "synthetic-message") }
                    }
                } else {
                    MomentDetailPage(id, "测试用户", { selected = null }, vm = detail, source = "chat", backLabel = "聊天")
                }
            }
            awaitText("此刻动态")
            compose.onNodeWithText("此刻动态").performClick()
            awaitText("来自源帖的合成正文")
            compose.onNodeWithText("前往此刻").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodes(
                    androidx.compose.ui.test.hasContentDescription("返回聊天")
                ).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("返回聊天").performClick()
            awaitText("此刻动态")
            runBlocking { posts.archive(post.id, "assistant:test") }
            awaitText("动态暂不可用")
            compose.onNodeWithText("来自源帖的合成正文").assertDoesNotExist()
            compose.onNodeWithText("旧参数不可显示").assertDoesNotExist()
        } finally {
            detail.viewModelScope.cancel()
            runBlocking { posts.deletePost(post.id, "assistant:test") }
        }
    }

    @Test
    fun choosePhotoPublishOpenAndHandleRemovedSource() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val scope = AppScope()
        val files = FilesManager(context, FilesRepository(db.managedFileDao()), scope)
        val posts = DynamicPostRepository(db.dynamicPostDao())
        val home = SoftwareHomeVM(posts, SavedStateHandle())
        val bitmap = Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.BLUE)
        val bytes = java.io.ByteArrayOutputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            it.toByteArray()
        }
        val image =
            runBlocking { files.saveManagedFromBytes(FileFolders.MOMENT_IMAGES, bytes, "合成色块.png", "image/png") }
        var detail: MomentDetailVM? = null
        val active = mutableStateOf(true)
        try {
            compose.setJourneyContent {
                if (!active.value) return@setJourneyContent
                var selected by rememberSaveable { mutableStateOf<String?>(null) }
                CompositionLocalProvider(LocalMomentFiles provides files) {
                    val id = selected
                    if (id == null) {
                        SoftwareHomePage("测试用户", {}, { selected = it }, {}, {}, vm = home)
                    } else {
                        val vm = androidx.compose.runtime.remember(id) {
                            MomentDetailVM(id, posts, SavedStateHandle()).also {
                                detail =
                                    it
                            }
                        }
                        MomentDetailPage(id, "测试用户", onBack = { selected = null }, vm = vm)
                    }
                }
            }
            compose.onNodeWithTag("software.timeline").performScrollToKey("composer")
            compose.onNodeWithText("写一条").performClick()
            compose.onNodeWithTag("moment.composer.fullscreen").assertExists()
            compose.onNodeWithTag("software.timeline").assertDoesNotExist()
            compose.captureJourneyFrame("InfoSET-Moment-isolated-editor.png")
            compose.onNodeWithTag("moment.composer.body").performTextInput("草稿回到纸面")
            compose.onNodeWithContentDescription("返回此刻").performClick()
            compose.onNodeWithTag("software.timeline").assertExists()
            compose.onNodeWithText("继续写").performClick()
            compose.onNodeWithText("草稿回到纸面").assertExists()
            compose.onNodeWithTag("software.timeline").assertDoesNotExist()
            compose.onNodeWithTag("moment.composer.body").performTextClearance()
            val draftTop = compose.onNodeWithText("草稿箱").fetchSemanticsNode().boundsInRoot.top
            val scheduleTop = compose.onNodeWithText("定时发布").fetchSemanticsNode().boundsInRoot.top
            assertEquals(draftTop, scheduleTop, 1f)
            compose.onNodeWithTag("moment.composer.addAttachment").performClick()
            awaitText("添加附件")
            compose.onNodeWithText("添加图片").performClick()
            awaitText("选择一张图片")
            awaitText("合成色块.png")
            compose.onNodeWithText("合成色块.png").performClick()
            compose.waitUntil(10_000) { home.photo.value == image.relativePath }
            compose.onNodeWithText("记下此刻").performClick()
            compose.waitUntil(10_000) { home.timeline.value?.size == 1 || home.publishFailed }
            check(!home.publishFailed) { "Publishing the readable, selected synthetic image failed" }
            compose.waitUntil(10_000) {
                compose.onAllNodes(androidx.compose.ui.test.hasTestTag("moment.composer.fullscreen"))
                    .fetchSemanticsNodes().isEmpty()
            }
            val row = home.timeline.value!!.single()
            assertEquals(image.relativePath, row.objects.single().ref)
            compose.onNodeWithTag("software.timeline").performScrollToKey("post:" + row.post.id)
            compose.onNodeWithTag("moment:" + row.post.id).performClick()
            awaitText("管理动态")
            compose.captureJourneyFrame("InfoSET-Moment-photo.png")
            compose.onNodeWithText("管理动态").performScrollTo().performClick()
            compose.onNodeWithText("编辑正文").performClick()
            compose.onNodeWithTag("moment.edit.body").performTextInput("修订的合成正文")
            compose.onNodeWithText("保存").performClick()
            awaitText("修订的合成正文")
            val edited = runBlocking { posts.observePublishedRows().first().single() }
            assertEquals(row.post.id, edited.post.id)
            assertEquals(row.post.publishedAt, edited.post.publishedAt)
            assertEquals(row.objects, edited.objects)
            check(runBlocking { files.removeMomentImage(image) })
            compose.waitUntil(
                10_000
            ) { compose.onAllNodes(androidx.compose.ui.test.hasText("图片不可用")).fetchSemanticsNodes().isNotEmpty() }
            compose.captureJourneyFrame("InfoSET-Moment-missing.png")
            assertEquals(row.objects.single(), runBlocking { posts.observeObjects(row.post.id).first().single() })
            compose.onNodeWithContentDescription("返回此间").performClick()
        } finally {
            compose.runOnIdle { active.value = false }
            compose.waitForIdle()
            runBlocking { files.delete(image.id) }
            home.viewModelScope.cancel()
            detail?.viewModelScope?.cancel()
            scope.cancel()
            db.close()
        }
    }

    @Test
    fun replyReturnsToSameTimelineItemWithUpdatedCount() {
        val db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java
        ).allowMainThreadQueries().build()
        val posts = DynamicPostRepository(db.dynamicPostDao())
        val home = SoftwareHomeVM(posts, SavedStateHandle())
        val detail = MomentDetailVM("p5", posts, SavedStateHandle())
        try {
            runBlocking {
                // Home previews only three local calendar days. Keep the fixture recent
                // while preserving the one-minute spacing and the original scroll order.
                val firstPublishedAt = System.currentTimeMillis() - 18L * 60_000L
                repeat(18) { i ->
                    val body = when (i) {
                        17 -> "雨停了。刚才那点晨光还留在桌上的玻璃杯里。"
                        16 -> "今天想把画了一半的那页补完。"
                        else -> "动态 " + i
                    }
                    val objects = if (i == 5) {
                        listOf(
                            me.rerere.rikkahub.data.repository.DynamicPostObjectDraft(
                                "PHOTO",
                                "file:///synthetic-restricted-file"
                            )
                        )
                    } else {
                        emptyList()
                    }
                    posts.publishNow("user:self", "隐", body, objects = objects, id = "p" + i, now =
                        firstPublishedAt + i * 60_000L)
                }
                posts.addComment("p5", "assistant:aire", "Aire", "第一条", id = "c5")
            }
            compose.setJourneyContent {
                val holder = rememberSaveableStateHolder()
                var selected by rememberSaveable { mutableStateOf<String?>(null) }
                if (selected == null) {
                    holder.SaveableStateProvider("home") {
                        SoftwareHomePage(
                            "隐",
                            onOpenChat = {},
                            onOpenMoment = { selected = it },
                            onOpenHabitat = {},
                            onOpenMailbox = {},
                            vm = home
                        )
                    }
                } else {
                    MomentDetailPage("p5", "隐", onBack = { selected = null }, vm = detail)
                }
            }
            compose.waitUntil(10_000) { home.timeline.value?.size == 18 }
            if (InstrumentationRegistry.getArguments().getString("captureSoftwareHome") == "true") {
                compose.onNodeWithContentDescription("Aire 的核心 · 与 Aire 聊天").assertExists()
                compose.captureJourneyFrame("InfoSET-Home.png")
            }
            compose.onNodeWithTag("software.timeline").performScrollToKey("post:p5")
            val source = compose.onNodeWithTag("moment:p5")
            val top = source.fetchSemanticsNode().boundsInRoot.top
            if (InstrumentationRegistry.getArguments().getString("captureAtlas") == "true") {
                compose.captureJourneyFrame("atlas-timeline.png")
            }
            source.performClick()
            compose.waitUntil(10_000) {
                detail.detail.value is me.rerere.rikkahub.ui.pages.software.MomentState.Open
            }
            compose.onNodeWithText("图片不可用").assertExists()
            compose.onNodeWithText("喜欢 0").performClick()
            awaitText("👍 喜欢 1")
            compose.onNodeWithText("收藏").performClick()
            awaitText("已收藏")
            compose.onNodeWithText("评论 1").assertExists()
            val discussion = compose.onNodeWithTag("software.discussion")
            discussion.performScrollToKey("comment:c5")
            val controls = compose.onNodeWithTag("software.comment.controls")
            val editor = compose.onNodeWithTag("software.comment.editor")
            fun checkFloatingTail() {
                val feedBounds = discussion.fetchSemanticsNode().boundsInRoot
                val barBounds = controls.fetchSemanticsNode().boundsInRoot
                val editorBounds = editor.fetchSemanticsNode().boundsInRoot
                org.junit.Assert.assertTrue(feedBounds.bottom >= editorBounds.bottom)
                org.junit.Assert.assertTrue(
                    compose.onNodeWithText("第一条").fetchSemanticsNode().boundsInRoot.bottom <= barBounds.top
                )
            }
            checkFloatingTail()
            // The IME can move the entire bar between two semantics fetches. Read
            // both live bounds together on the UI thread to compare the same frame.
            fun commentOffset(): Float {
                val field = editor.fetchSemanticsNode()
                val bar = controls.fetchSemanticsNode()
                return compose.runOnUiThread { field.boundsInRoot.top - bar.boundsInRoot.top }
            }
            val beforeReply = commentOffset()
            compose.onNodeWithText("回复").performClick()
            compose.onNodeWithText("取消回复").assertDoesNotExist()
            compose.onNodeWithText("回复 Aire").assertDoesNotExist()
            compose.onNodeWithContentDescription("写回复").assertExists()
            assertEquals(
                beforeReply,
                commentOffset(),
                1f,
            )
            editor.performTextInput("在同一条下面")
            checkFloatingTail()
            compose.onNodeWithText("回复").performClick()
            compose.onNodeWithContentDescription("写评论").assertExists()
            compose.runOnIdle {
                assertEquals(null, detail.target.value)
                assertEquals("在同一条下面", detail.text.value)
            }
            compose.onNodeWithText("回复").performClick()
            compose.runOnIdle { assertEquals("c5", detail.target.value) }
            compose.onNodeWithTag("software.comment.send").performClick()
            compose.waitUntil(10_000) {
                runBlocking { posts.observePublishedRows().first().single { it.post.id == "p5" }.commentCount == 2 }
            }
            val reply =
                runBlocking { posts.observeInteractions("p5").first().single { it.parentInteractionId == "c5" } }
            assertEquals("在同一条下面", reply.value)
            compose.onNodeWithContentDescription("返回此间").performClick()
            compose.waitUntil(10_000) { home.timeline.value?.firstOrNull { it.post.id == "p5" }?.commentCount == 2 }
            compose.onNodeWithText("2 条评论").assertExists()
            compose.waitUntil(10_000) {
                kotlin.math.abs(top - source.fetchSemanticsNode().boundsInRoot.top) <= 1f
            }
            assertEquals(top, source.fetchSemanticsNode().boundsInRoot.top, 1f)
        } finally {
            home.viewModelScope.cancel()
            detail.viewModelScope.cancel()
            db.close()
        }
    }
}

internal fun androidx.compose.ui.test.junit4.ComposeTestRule.captureJourneyFrame(name: String) {
    if (InstrumentationRegistry.getArguments().getString("captureSoftwareHome") != "true") return
    val image = onRoot().captureToImage().asAndroidBitmap()
    writeJourneyFrame(name, image)
}

// A Compose root excludes a platform Dialog window. Capture the complete window stack for menus.
internal fun captureJourneyWindow(name: String) {
    if (InstrumentationRegistry.getArguments().getString("captureSoftwareHome") != "true") return
    val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    try {
        automation.waitForIdle(150, 1_500)
    } catch (_: java.util.concurrent.TimeoutException) {
        // An animated cursor can keep dispatching accessibility events.
    }
    fun launcherAnrVisible(): Boolean {
        if (InstrumentationRegistry.getArguments().getString("captureAtlas") != "true") return false
        val windows = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            automation.executeShellCommand("dumpsys -t 5 window windows")
        ).bufferedReader().use { it.readText() }
        return Regex(
            "Application Not Responding.*com\\.android\\.launcher3|com\\.android\\.launcher3.*Application Not Responding|Quickstep isn.t responding",
            RegexOption.IGNORE_CASE,
        ).containsMatchIn(windows)
    }
    val blockedBefore = launcherAnrVisible()
    val image = requireNotNull(automation.takeScreenshot())
    try {
        // Keep the real bad frame as diagnostic evidence, never count it as
        // a passed image if the system launcher ANR overlays the app.
        writeJourneyFrame(name, image)
    } finally {
        image.recycle()
    }
    check(!blockedBefore && !launcherAnrVisible()) { "Atlas system launcher ANR overlay on " + name }
}

private fun writeJourneyFrame(name: String, image: Bitmap) {
    val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
        put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/InfoSET-native-preview")
    }
    val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
    requireNotNull(resolver.openOutputStream(uri)).use { stream ->
        check(image.compress(Bitmap.CompressFormat.PNG, 100, stream))
    }
}
