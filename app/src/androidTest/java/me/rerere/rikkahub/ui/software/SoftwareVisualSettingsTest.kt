package me.rerere.rikkahub.ui.software

import android.content.Context
import android.content.Intent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click as tapCenter
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isOff
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import androidx.core.view.WindowCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.R
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.ai.mcp.isOfficialGitHubMcp
import me.rerere.rikkahub.data.ai.mcp.withOfficialGitHubMcp
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.ui.pages.setting.SettingCatalog
import me.rerere.rikkahub.ui.pages.setting.SettingDestination
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class SoftwareVisualSettingsTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun waitFor(matcher: SemanticsMatcher, visible: Boolean = true) {
        compose.waitUntil(25_000) {
            if (!compose.mainClock.autoAdvance) compose.mainClock.advanceTimeBy(80)
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() == visible
        }
    }

    @Test
    fun armillaryTitleTogglesTheInstrumentInPlace() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<RouteActivity>(intent).use {
            fun click(matcher: SemanticsMatcher) {
                waitFor(matcher)
                compose.onNode(matcher).performClick()
            }
            click(hasText("打开 Infoset 软件"))
            click(hasTestTag("software.axis.armillary"))
            val instrument = hasTestTag("software.armillary.instrument")
            val title = hasTestTag("software.armillary.title") and hasText("万象") and hasClickAction() and
                SemanticsMatcher("万象保留可操作的标题语义") {
                    SemanticsProperties.Heading in it.config && SemanticsProperties.Role !in it.config
                }
            val compact = instrument and androidx.compose.ui.test.hasStateDescription("同心圆")
            val separated = instrument and androidx.compose.ui.test.hasStateDescription("分离圆环")
            waitFor(instrument)
            val initiallyCompact = compose.onAllNodes(compact).fetchSemanticsNodes().isNotEmpty()
            repeat(2) { turn ->
                waitFor(hasContentDescription("万象节点"), visible = false)
                waitFor(hasText("万象") and hasAnyAncestor(instrument), visible = false)
                waitFor(title)
                if (turn == 0) compose.onNode(title).performTouchInput { tapCenter() }
                else compose.onNode(title).performSemanticsAction(SemanticsActions.OnClick)
                waitFor(if (initiallyCompact == (turn == 0)) separated else compact)
                if (InstrumentationRegistry.getArguments().getString("captureAtlas") == "true") {
                    android.os.SystemClock.sleep(1650)
                    captureJourneyWindow("atlas-rings-$turn.png")
                }
            }
            click(hasTestTag("software.armillary.searchToggle"))
            waitFor(hasTestTag("software.armillary.search"))
        }
    }

    @Test fun settingsOne() = walkCatalog(0)

    @Test fun statusBarFollowsAppearanceAndForegroundRoute() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("rikkahub.preferences", Context.MODE_PRIVATE)
        val previous = prefs.getString("colorMode", null)
        val intent = Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            prefs.edit().putString("colorMode", "LIGHT").apply()
            ActivityScenario.launch<RouteActivity>(intent).use { activity ->
                fun open(matcher: SemanticsMatcher) {
                    waitFor(matcher)
                    compose.onNode(matcher).performClick()
                    compose.waitForIdle()
                }
                fun checkIcons(dark: Boolean) {
                    compose.waitUntil(10_000) {
                        var matches = false
                        activity.onActivity {
                            val controller = WindowCompat.getInsetsController(it.window, it.window.decorView)
                            matches = controller.isAppearanceLightStatusBars == dark
                        }
                        matches
                    }
                }
                open(hasText("打开 Infoset 软件"))
                val home = hasTestTag("software.axis.home")
                waitFor(home)
                checkIcons(dark = true)
                open(hasTestTag("software.axis.core"))
                waitFor(hasTestTag("software.habitat.floors"))
                checkIcons(dark = true)
                open(hasTestTag("software.axis.memory"))
                checkIcons(dark = false)
                open(home)
                checkIcons(dark = true)
                prefs.edit().putString("colorMode", "DARK").apply()
                checkIcons(dark = false)
                captureJourneyWindow("home-dark-status-bar.png")
                prefs.edit().putString("colorMode", "LIGHT").apply()
                checkIcons(dark = true)
                captureJourneyWindow("home-light-status-bar.png")
            }
        } finally {
            prefs.edit().putString("colorMode", previous).apply()
        }
    }

    @Test fun settingsTwo() = walkCatalog(1)

    @Test fun settingsThree() = walkCatalog(2)

    private fun openSoftwareSetting(query: String, resultId: String) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        fun open(node: SemanticsMatcher) {
            waitFor(node)
            compose.onNode(node).performClick()
        }
        open(hasText("打开 Infoset 软件"))
        open(hasTestTag("software.axis.armillary"))
        compose.onNode(hasTestTag("software.armillary.searchToggle")).performClick()
        val search = hasTestTag("software.armillary.search")
        waitFor(search)
        compose.onNode(search).performTextReplacement("runtime")
        compose.onNode(search).performImeAction()
        open(hasText("设置 / Provider / Runtime", substring = true))
        open(hasContentDescription(context.getString(R.string.setting_search_placeholder)))
        val field = hasSetTextAction() and hasAnyAncestor(hasTestTag("settings.root"))
        waitFor(field)
        compose.onNode(field).performTextReplacement(query)
        open(hasTestTag("settings.result." + resultId))
    }

    @Test fun recallSettingSearchRevealsTheActualSliderAndReturnsToTheGroupList() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<RouteActivity>(intent).use { activity ->
            openSoftwareSetting("原子记忆最低匹配分", "memory.recall.score")
            val matched = hasTestTag("memory.recall.score")
            waitFor(matched)
            compose.waitForIdle()
            compose.onNode(matched).assertIsDisplayed()
            activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            val recallFolder = hasTestTag("memory.settings.recall-settings")
            val peerFolder = hasTestTag("memory.settings.atom-settings")
            waitFor(recallFolder)
            compose.onNode(recallFolder).assertIsDisplayed()
            compose.onNode(peerFolder).assertIsDisplayed()
            compose.onNode(recallFolder).performClick()
            waitFor(matched)
            compose.onNode(matched).assertIsDisplayed()
            // A visible toolbar Back must follow the same real folder parent,
            // not jump out to the original global settings search.
            compose.onNode(hasTestTag("memory.management.back")).performClick()
            waitFor(recallFolder)
            compose.onNode(recallFolder).assertIsDisplayed()
            compose.onNode(peerFolder).assertIsDisplayed()
        }
    }

    @Test fun ledgerRecallSearchRevealsIndependentSwitch() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = GlobalContext.get().get<SettingsStore>()
        val before = runBlocking { store.awaitLoaded() }.assistants.associate { it.id to it.recallPolicy }
        val intent = Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            ActivityScenario.launch<RouteActivity>(intent).use {
                openSoftwareSetting("召回星系账本条目", "memory.recall.ledgers")
                val row = hasTestTag("memory.recall.ledgers")
                waitFor(row)
                compose.waitForIdle()
                val wasOn = compose.onAllNodes(row and isOn()).fetchSemanticsNodes().isNotEmpty()
                // A normal settings row is deliberately not pointer-toggleable;
                // its labeled accessibility action is retained, but touch must
                // land on the real switch control.
                compose.onNode(row).assertIsDisplayed().assertIsEnabled()
                    .performTouchInput { tapCenter() }
                compose.waitForIdle()
                compose.onNode(row and (if (wasOn) isOn() else isOff())).assertIsDisplayed()
                val control = hasTestTag("memory.recall.ledgers.control")
                compose.waitUntil(25_000) {
                    compose.onAllNodes(control, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNode(control, useUnmergedTree = true).assertIsDisplayed()
                    .performTouchInput { tapCenter() }
                waitFor(row and (if (wasOn) isOff() else isOn()))
                val changed = runBlocking { store.awaitLoaded() }.assistants.single {
                    it.id in before && it.recallPolicy != before[it.id]
                }
                val previous = before.getValue(changed.id).current
                org.junit.Assert.assertEquals(previous.copy(includeGalaxyLedgers = !wasOn), changed.recallPolicy.current)
            }
        } finally {
            runBlocking {
                store.update { settings ->
                    settings.copy(assistants = settings.assistants.map { assistant ->
                        assistant.copy(recallPolicy = before[assistant.id] ?: assistant.recallPolicy)
                    })
                }
            }
        }
    }

    @Test fun hundredModelPickerKeepsSaveVisibleAndPersistsTheLastCandidate() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = GlobalContext.get().get<SettingsStore>()
        val initial = runBlocking { store.awaitLoaded() }
        val models = (1..110).map {
            me.rerere.ai.provider.Model(
                modelId = "qa-model-$it",
                displayName = "QA model $it"
            )
        }
        val provider = ProviderSetting.OpenAI(
            name = "Vivo picker fixture",
            models = models,
            enabled = true,
            apiKey = "local-fixture",
            baseUrl = "http://127.0.0.1:1/v1"
        )
        val intent = Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            runBlocking { store.update { it.copy(providers = listOf(provider) + it.providers) } }
            ActivityScenario.launch<RouteActivity>(intent).use {
                fun open(matcher: SemanticsMatcher) {
                    waitFor(matcher)
                    compose.onNode(matcher).performClick()
                }
                openSoftwareSetting(context.getString(R.string.setting_model_routing_title), "models.routing")
                open(hasText("叙说") and hasClickAction())
                val save = hasContentDescription(context.getString(R.string.setting_model_routing_save)) and hasClickAction()
                waitFor(save)
                compose.onNode(save).assertIsDisplayed()
                val list = hasScrollToIndexAction() and hasAnyAncestor(hasTestTag("routing.candidates"))
                compose.onNode(list).performScrollToKey("candidate:${provider.id}:${models.last().id}")
                open(hasText(models.last().displayName))
                compose.onNode(save).assertIsDisplayed().performClick()
                waitFor(list, visible = false)
                compose.waitUntil(10_000) {
                    runBlocking { store.awaitLoaded() }.modelRoutingPolicy.pools.any { pool ->
                        pool.operation == me.rerere.rikkahub.data.datastore.ModelOperation.CHAT &&
                            pool.allowedCandidates.any {
                                it.providerId == provider.id && it.modelId == models.last().id
                            }
                    }
                }
                open(hasText("叙说") and hasClickAction())
                waitFor(hasTestTag("routing.picker"))
                val chosen = hasTestTag("selected:${provider.id}:${models.last().id}")
                waitFor(chosen)
                compose.onNode(chosen).assertIsOn()
                compose.onNode(save).assertIsDisplayed()
            }
        } finally {
            runBlocking {
                store.update {
                    it.copy(
                        providers = initial.providers,
                        chatModelId = initial.chatModelId,
                        modelRoutingPolicy = initial.modelRoutingPolicy
                    )
                }
            }
        }
    }

    @Test fun removingTheActiveAssistantKeepsTheVisibleListAnchor() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = GlobalContext.get().get<SettingsStore>()
        val before = runBlocking { store.awaitLoaded() }
        val assistants = (1..45).map { me.rerere.rikkahub.data.model.Assistant(name = "Vivo assistant " + it) }
        val target = assistants[34]
        val anchor = assistants[33]
        val intent = Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        fun open(node: SemanticsMatcher) {
            waitFor(node)
            compose.onNode(node).performClick()
        }
        try {
            runBlocking { store.update { it.copy(assistantId = target.id, assistants = it.assistants + assistants) } }
            ActivityScenario.launch<RouteActivity>(intent).use {
                openSoftwareSetting(context.getString(R.string.setting_page_assistant), "assistants.page")
                val list = hasTestTag("assistants.list")
                waitFor(list)
                compose.onNode(list).performScrollToKey(anchor.id)
                val previous = compose.onNode(
                    hasTestTag("assistant." + anchor.id)
                ).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
                val menu =
                    hasContentDescription(context.getString(R.string.more_options)) and
                        hasAnyAncestor(hasTestTag("assistant." + target.id))
                open(menu)
                open(hasText(context.getString(R.string.assistant_page_delete)))
                open(hasText(context.getString(R.string.delete)) and hasClickAction() and hasAnyAncestor(isDialog()))
                waitFor(hasTestTag("assistant." + target.id), visible = false)
                val current = compose.onNode(
                    hasTestTag("assistant." + anchor.id)
                ).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
                org.junit.Assert.assertEquals(previous, current, 2f)
                org.junit.Assert.assertTrue(runBlocking { store.awaitLoaded() }.assistants.none { it.id == target.id })
            }
        } finally {
            runBlocking { store.update { before } }
        }
    }

    /** Real SDK over loopback → real settings card → sanitized clipboard. No remote accounts. */
    @Test fun mcpFailureHasRedactedConnectionReceipt() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = GlobalContext.get().get<SettingsStore>()
        val previous = runBlocking { store.awaitLoaded() }.mcpServers
        java.net.ServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1")).use { server ->
            val stopping = java.util.concurrent.atomic.AtomicBoolean(false)
            val served = java.util.concurrent.atomic.AtomicInteger(0)
            val worker = kotlin.concurrent.thread(isDaemon = true, name = "v83-loopback") {
                while (!stopping.get()) {
                    val peer = try { server.accept() } catch (_: java.net.SocketException) { break }
                    peer.use {
                        it.soTimeout = 4000
                        runCatching {
                            val input = it.getInputStream().bufferedReader(Charsets.US_ASCII)
                            var bodySize = 0
                            while (true) {
                                val line = input.readLine() ?: break
                                if (line.isEmpty()) break
                                if (line.startsWith("Content-Length:", true))
                                    bodySize = line.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                            repeat(bodySize.coerceIn(0, 64_000)) { input.read() }
                            val body = "private-body-sentinel"
                            val wire = "HTTP/1.1 503 Service Unavailable\r\nContent-Type: text/plain\r\n" +
                                "Content-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
                            served.incrementAndGet()
                            it.getOutputStream().write(wire.toByteArray(Charsets.US_ASCII))
                            it.getOutputStream().flush()
                        }
                    }
                }
            }
            val testConfig = me.rerere.rikkahub.data.ai.mcp.McpServerConfig.StreamableHTTPServer(
                commonOptions = me.rerere.rikkahub.data.ai.mcp.McpCommonOptions(
                    name = "MCP 本地验收", enable = true,
                    headers = listOf("Authorization" to "Bearer private-header-sentinel"),
                ),
                url = "http://127.0.0.1:${server.localPort}/private-path-sentinel?token=private-query-sentinel",
            )
            try {
                runBlocking { store.update { it.copy(mcpServers = listOf(testConfig)) } }
                val intent = Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ActivityScenario.launch<RouteActivity>(intent).use {
                    openSoftwareSetting(context.getString(R.string.setting_page_mcp), "mcp.page")
                    val open = hasTestTag("mcp.failure.open")
                    waitFor(open)
                    val capture = InstrumentationRegistry.getArguments().getString("captureAtlas") == "true"
                    compose.onNode(open).assertIsDisplayed()
                    if (capture) captureJourneyWindow("atlas-v83-mcp-row.png")
                    compose.onNode(open).performClick()
                    val detail = hasTestTag("mcp.failure.detail")
                    waitFor(detail)
                    compose.onNode(detail).assertIsDisplayed()
                    val receipt = compose.onNode(detail).fetchSemanticsNode().config[SemanticsProperties.Text]
                        .joinToString("") { text -> text.text }
                    org.junit.Assert.assertTrue(served.get() > 0)
                    org.junit.Assert.assertTrue(receipt.contains("连接与握手") && receipt.contains("HTTP：503"))
                    org.junit.Assert.assertFalse(receipt.contains("sentinel") || receipt.contains("Bearer") || receipt.contains("127.0.0.1"))
                    if (capture) captureJourneyWindow("atlas-v83-mcp-receipt.png")
                    compose.onNode(hasTestTag("mcp.failure.copy")).performClick()
                    waitFor(detail, false)
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    compose.runOnIdle {
                        org.junit.Assert.assertEquals(receipt, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
                    }
                }
            } finally {
                stopping.set(true)
                server.close()
                worker.join(4500)
                runBlocking { store.update { it.copy(mcpServers = previous) } }
            }
        }
    }

    @Test fun officialGitHubMcpCanBeOpenedSavedAndReopened() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = GlobalContext.get().get<SettingsStore>()
        val previous = runBlocking { store.awaitLoaded() }
        val stored = previous.withOfficialGitHubMcp(enabled = false).mcpServers.first { it.isOfficialGitHubMcp() }
        val legacy = stored.clone(commonOptions = stored.commonOptions.copy(name = "GitHub · Daddy"))
        val intent = Intent(
            context,
            RouteActivity::class.java
        ).setAction(Intent.ACTION_VIEW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            runBlocking { store.update { it.copy(mcpServers = listOf(legacy)) } }
            ActivityScenario.launch<RouteActivity>(intent).use { activity ->
                openSoftwareSetting(context.getString(R.string.setting_page_mcp), "mcp.page")
                val name = hasText("GitHubDaddy")
                waitFor(name)
                compose.onNode(name).performClick()
                val save = hasContentDescription(context.getString(R.string.setting_mcp_page_save))
                waitFor(save)
                compose.onNode(save).assertIsEnabled().performClick()
                val options = runBlocking { store.awaitLoaded() }.mcpServers.single { it.id == stored.id }.commonOptions
                org.junit.Assert.assertEquals("GitHubDaddy", options.name)
                // The detail keeps its editor after saving.
                activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                waitFor(name)
                compose.onNode(name).performClick()
                waitFor(save)
                compose.onNode(save).assertIsEnabled()
            }
        } finally {
            runBlocking { store.update { previous } }
        }
    }

    @Test fun chatSettingsAndAssistant() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<RouteActivity>(intent).use { activity ->
            fun open(matcher: SemanticsMatcher) {
                waitFor(matcher)
                compose.onNode(matcher).performClick()
            }
            fun visit(label: String, name: String) {
                val text = hasText(label)
                val list = compose.onNode(hasScrollToIndexAction())
                list.performScrollToNode(text)
                open(hasClickAction() and (text or hasAnyDescendant(text)))
                compose.waitForIdle()
                captureJourneyWindow("$name.png")
                activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                waitFor(text)
            }
            open(hasText("打开 Infoset 软件"))
            open(hasTestTag("software.axis.chat"))
            open(hasContentDescription("聊天设置"))
            waitFor(hasText("窗口与档案"))
            captureJourneyWindow("chat-settings.png")
            visit("窗口与档案", "chat-settings-search")
            visit("收藏的消息", "chat-settings-favorites")
            visit("仪表盘", "chat-settings-stats")
            open(hasText("Aire 与智能"))
            val sections = listOf(
                "basic" to R.string.assistant_page_tab_basic,
                "prompt" to R.string.assistant_page_tab_prompt,
                "extensions" to R.string.assistant_page_tab_extensions,
                "memory" to R.string.assistant_page_tab_memory,
                "mcp" to R.string.assistant_page_tab_mcp,
                "local-tools" to R.string.assistant_page_tab_local_tools,
                "request" to R.string.assistant_advanced_settings,
            )
            waitFor(hasText(context.getString(R.string.assistant_detail_basic_desc)))
            captureJourneyWindow("assistant-detail.png")
            for ((name, res) in sections) visit(context.getString(res), "assistant-$name")
        }
    }

    private fun walkCatalog(shard: Int) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<RouteActivity>(intent).use { activity ->
            fun click(matcher: SemanticsMatcher) {
                waitFor(matcher)
                compose.onNode(matcher).performClick()
            }
            click(hasText("打开 Infoset 软件"))
            click(hasTestTag("software.axis.armillary"))
            compose.onNode(hasTestTag("software.armillary.searchToggle")).performClick()
            val directory = hasTestTag("software.armillary.search")
            waitFor(directory)
            compose.onNode(directory).performTextReplacement("runtime")
            compose.onNode(directory).performImeAction()
            click(hasText("设置 / Provider / Runtime", substring = true))
            val root = hasTestTag("settings.root")
            val field = hasSetTextAction() and hasAnyAncestor(root)
            val list = hasScrollToIndexAction() and hasAnyAncestor(root)
            fun openSearch() {
                click(hasContentDescription(context.getString(R.string.setting_search_placeholder)))
                waitFor(field)
                compose.onNode(field).assertIsDisplayed()
            }
            waitFor(root)
            if (shard == 0) {
                compose.onNode(list).performScrollToKey("infoOsDisplaySettings")
                openSearch()
                compose.onNode(hasTestTag("settings.recent")).assertIsDisplayed()
                compose.onNode(hasText(context.getString(R.string.infoos_settings_local_profile))).assertDoesNotExist()
                compose.onNode(field).performTextReplacement("zz-no-such-setting-zz")
                waitFor(hasText(context.getString(R.string.setting_search_no_results)))
                captureJourneyWindow("settings-no-results.png")
                click(hasContentDescription(context.getString(R.string.setting_search_clear)))
                waitFor(hasText(context.getString(R.string.setting_search_no_results)), visible = false)
                compose.onNode(field).performTextReplacement("字体大小")
                click(hasTestTag("settings.result.interface.font_size"))
                waitFor(root, visible = false)
                waitFor(hasText(context.getString(R.string.setting_display_page_font_size_title)))
                activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                waitFor(root)
            }
            val targets = SettingCatalog.entries.distinctBy { it.destination }
                .filter { it.destination != SettingDestination.ROOT }
            for ((index, entry) in targets.withIndex()) {
                if (index % 3 != shard) continue
                val title = context.getString(entry.titleRes)
                val query = (listOf(title) + entry.aliases.map { "$title $it" }).firstOrNull { query ->
                    SettingCatalog.search(query) { context.getString(it) }
                        .filter { it.titleRes == entry.titleRes && it.breadcrumbRes == entry.breadcrumbRes }
                        .all { it.destination == entry.destination }
                } ?: title
                openSearch()
                compose.onNode(field).performTextReplacement(query)
                compose.onNode(list).performScrollToKey("settingSearch:" + entry.id)
                compose.onNode(field).assertIsDisplayed()
                val breadcrumb = entry.breadcrumbRes.joinToString(" › ") { context.getString(it) }
                val titleNode = hasText(title)
                val pathNode = hasText(breadcrumb)
                val row = hasClickAction() and hasAnyAncestor(root) and
                    (titleNode or hasAnyDescendant(titleNode)) and
                    (pathNode or hasAnyDescendant(pathNode))
                val matches = compose.onAllNodes(row, useUnmergedTree = true)
                check(matches.fetchSemanticsNodes().isNotEmpty()) {
                    "Expected a result for ${entry.id}, $title / $breadcrumb\n" +
                        compose.onRoot(useUnmergedTree = true).printToString(maxDepth = 12)
                }
                // The baseline About screen runs a particle frame loop even with no particles.
                if (entry.destination == SettingDestination.ABOUT) compose.mainClock.autoAdvance = false
                matches[0].performClick()
                waitFor(root, visible = false)
                compose.waitForIdle()
                captureJourneyWindow("settings-" + entry.destination.name.lowercase() + ".png")
                if (entry.destination == SettingDestination.BACKUP) {
                    val recovery = hasText("备份恢复码") and hasAnyAncestor(isDialog())
                    waitFor(recovery)
                    InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                    waitFor(isDialog(), visible = false)
                    captureJourneyWindow("backup-import-export.png")
                }
                val dialogs = when (entry.destination) {
                    SettingDestination.PERSONAL_INFO -> listOf(R.string.infoos_settings_display_name)
                    SettingDestination.LOGIN_SECURITY -> listOf(
                        R.string.infoos_settings_set_password,
                        R.string.infoos_settings_require_password
                    )
                    SettingDestination.SOFTWARE_UPDATE -> listOf(R.string.infoos_settings_automatic_updates)
                    SettingDestination.DISPLAY_BRIGHTNESS -> listOf(R.string.infoos_settings_appearance_schedule)
                    SettingDestination.HOME_DOCK -> listOf(
                        R.string.infoos_settings_desktop_layout,
                        R.string.infoos_settings_new_apps,
                        R.string.infoos_settings_material
                    )
                    SettingDestination.DESKTOP_FOLDERS -> listOf(R.string.infoos_settings_new_folder)
                    else -> emptyList()
                }
                val showDock = hasText(context.getString(R.string.infoos_settings_show_dock))
                val revealDock = entry.destination == SettingDestination.HOME_DOCK &&
                    !runBlocking { GlobalContext.get().get<SettingsStore>().awaitLoaded().infoOsSettings.dockVisible }
                if (revealDock) {
                    compose.onNode(hasScrollToIndexAction()).performScrollToNode(showDock)
                    click(showDock)
                }
                val settingsStore = GlobalContext.get().get<SettingsStore>()
                val beforeSecurity = if (entry.destination == SettingDestination.LOGIN_SECURITY) {
                    runBlocking { settingsStore.awaitLoaded().infoOsSettings }
                } else {
                    null
                }
                for (label in dialogs) {
                    val action = hasText(context.getString(label))
                    compose.onNode(hasScrollToIndexAction()).performScrollToNode(action)
                    val row = hasClickAction() and (action or hasAnyDescendant(action))
                    click(row)
                    waitFor(isDialog())
                    captureJourneyWindow("dialog-" + context.resources.getResourceEntryName(label) + ".png")
                    if (label == R.string.infoos_settings_set_password) {
                        val fieldInDialog = hasSetTextAction() and hasAnyAncestor(isDialog())
                        click(hasText(context.getString(R.string.confirm)) and hasAnyAncestor(isDialog()))
                        waitFor(hasText(context.getString(R.string.infoos_settings_password_invalid)))
                        captureJourneyWindow("dialog-passcode-validation.png")
                        compose.onNode(fieldInDialog).performTextReplacement("123456")
                        click(hasText(context.getString(R.string.confirm)) and hasAnyAncestor(isDialog()))
                    } else {
                        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(
                            android.view.KeyEvent.KEYCODE_BACK
                        )
                    }
                    waitFor(isDialog(), visible = false)
                }
                if (beforeSecurity != null) {
                    runBlocking { settingsStore.update { it.copy(infoOsSettings = beforeSecurity) } }
                }
                if (revealDock) {
                    compose.onNode(hasScrollToIndexAction()).performScrollToNode(showDock)
                    click(showDock)
                }
                if (entry.destination == SettingDestination.EXTENSIONS) {
                    val modules = listOf(
                        "quick-messages" to R.string.assistant_page_quick_messages,
                        "prompts" to R.string.extensions_page_prompts,
                        "skills" to R.string.extensions_page_agent_skills,
                        "workspaces" to R.string.extensions_page_workspace,
                    )
                    for ((name, label) in modules) {
                        val text = hasText(context.getString(label))
                        val item = hasClickAction() and (text or hasAnyDescendant(text))
                        click(item)
                        compose.waitForIdle()
                        captureJourneyWindow("extension-$name.png")
                        activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                        waitFor(item)
                    }
                }
                if (entry.destination == SettingDestination.ABOUT) {
                    val version = hasText(context.getString(R.string.about_page_version))
                    compose.onNode(hasScrollToIndexAction()).performScrollToNode(version)
                    compose.onNode(version).performTouchInput { longClick() }
                    waitFor(hasText("Debug Mode"))
                    captureJourneyWindow("about-version-long-press.png")
                    activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                    waitFor(version)
                }
                if (entry.destination == SettingDestination.PROVIDERS) {
                    val provider = ProviderSetting.OpenAI(name = "Studio test", baseUrl = "https://example.invalid/v1")
                    val store = GlobalContext.get().get<SettingsStore>()
                    runBlocking { store.update { it.copy(providers = it.providers + provider) } }
                    try {
                        val name = hasText(provider.name)
                        val providerList = hasScrollToIndexAction() and hasAnyAncestor(hasTestTag("settings.providers"))
                        compose.onNode(providerList).performScrollToNode(name)
                        click(name)
                        val models = hasText(context.getString(R.string.setting_provider_page_models))
                        waitFor(models)
                        captureJourneyWindow("provider-configuration.png")
                        click(models)
                        waitFor(hasText(context.getString(R.string.setting_provider_page_no_models)))
                        captureJourneyWindow("provider-models-empty.png")
                        click(hasContentDescription(context.getString(R.string.setting_provider_page_add_model)))
                        waitFor(hasText(context.getString(R.string.setting_provider_page_basic_settings)))
                        captureJourneyWindow("provider-add-model.png")
                        val advanced = hasText(context.getString(R.string.setting_provider_page_advanced_settings))
                        val inModelForm =
                            hasAnyAncestor(
                                hasAnyDescendant(
                                    hasText(context.getString(R.string.setting_provider_page_basic_settings))
                                )
                            )
                        click(advanced and inModelForm)
                        waitFor(hasText(context.getString(R.string.assistant_max_output_tokens)))
                        captureJourneyWindow("model-advanced.png")
                        click(hasText(context.getString(R.string.setting_page_built_in_tools)) and inModelForm)
                        waitFor(hasText(context.getString(R.string.setting_page_built_in_tools_desc)))
                        captureJourneyWindow("model-tools.png")
                        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(
                            android.view.KeyEvent.KEYCODE_BACK
                        )
                        click(hasText(context.getString(R.string.setting_provider_page_advanced_settings)))
                        waitFor(hasText(context.getString(R.string.assistant_page_custom_headers)))
                        captureJourneyWindow("provider-advanced.png")
                        activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                        waitFor(hasTestTag("settings.providers"))
                    } finally {
                        runBlocking {
                            store.update {
                                it.copy(providers = it.providers.filterNot { row ->
                                    row.id ==
                                        provider.id
                                })
                            }
                        }
                    }
                }
                activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                waitFor(root)
                compose.mainClock.autoAdvance = true
            }
        }
    }
}
