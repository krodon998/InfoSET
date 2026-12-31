package me.rerere.rikkahub.ui.software

import android.content.Intent
import android.util.Base64
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.R
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.datastore.InfoSetMode
import me.rerere.rikkahub.data.datastore.RequirePasscode
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.opening.OpeningDestination
import me.rerere.rikkahub.data.opening.OpeningDisplayFrequency
import me.rerere.rikkahub.ui.pages.setting.hashPasscode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class ConverterJourneyTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun firstWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                firstWebView(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun script(activity: ActivityScenario<RouteActivity>, expression: String): String? {
        val done = CountDownLatch(1)
        var result: String? = null
        activity.onActivity { host ->
            val web = firstWebView(host.window.decorView)
            if (web == null) {
                done.countDown()
            } else {
                web.evaluateJavascript(expression) {
                    result = it
                    done.countDown()
                }
            }
        }
        done.await(2, TimeUnit.SECONDS)
        return result
    }

    private fun awaitNode(matcher: SemanticsMatcher) {
        compose.waitUntil(20_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun shell(command: String): String {
        val fd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().use { it.readText().trim() }
    }

    private fun swipeVisibleEdge(activity: ActivityScenario<RouteActivity>) {
        val geometry =
            script(activity, """
            (() => {
                window.edgeTrace = []
                for (const type of ["pointerdown", "pointermove", "pointerup", "pointercancel", "touchstart", "touchmove", "touchend"]) {
                    document.addEventListener(type, e => {
                        const pt = e.changedTouches?.[0] ?? e
                        const sample = [type, e.target?.tagName, e.target?.id, pt.clientX, pt.clientY, phase, route, drag?.type, drag?.geo?.edge?.i]
                        if (type.endsWith("move") && window.edgeTrace.at(-1)?.[0] === type) window.edgeTrace.pop()
                        window.edgeTrace.push(sample)
                    })
                }
                const edges = E.map(([i,j],id) => {
                    const a=project(V[i]), b=project(V[j]), x=(a[0]+b[0])/2, y=(a[1]+b[1])/2
                    const hit=nearGeometry(x,y)
                    return { x,y,id,hit,len:dist(a,b) }
                }).filter(e => e.hit.vertex===null && e.hit.edge?.i===e.id).sort((a,b)=>b.len-a.len)
                const best = edges[0]
                const bounds=fx.getBoundingClientRect()
                const report = { viewport:[W,H], canvas:[bounds.x,bounds.y,bounds.width,bounds.height],
                    bodyHeight:document.body.clientHeight, candidates:edges.length, phase, route }
                if (!best) return report
                const {x,y,hit}=best, {ax,ay}=hit.edge
                const target = document.elementFromPoint(x,y)
                report.target = target?.tagName
                report.point = [x,y]
                if (bounds.height >= H-1 && bounds.width >= W-1 && target === fx)
                    report.coordinates = [x/W,y/H,(x+ax*45)/W,(y+ay*45)/H]
                return report
            })()
            """.trimIndent())
        val coordinates = geometry?.takeIf { it.startsWith("{") }?.let {
            org.json.JSONObject(it).optJSONArray("coordinates")
        } ?: throw AssertionError("Expected a visible canvas edge before swipe: $geometry")
        val pixels = IntArray(4)
        activity.onActivity { host ->
            val web = requireNotNull(firstWebView(host.window.decorView))
            android.util.Log.i("ConverterJourney", "web focused=${web.hasWindowFocus()} shown=${web.isShown}")
            web.setOnTouchListener { _, event ->
                if (event.actionMasked in
                    listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL)) {
                    android.util.Log.i(
                        "ConverterJourney",
                        "WebView touch=${event.actionMasked} x=${event.x} y=${event.y}"
                    )
                }
                false
            }
            val offset = IntArray(2).also(web::getLocationOnScreen)
            for (i in pixels.indices) {
                val span = if (i % 2 == 0) web.width else web.height
                pixels[i] = offset[i % 2] + (coordinates.getDouble(i) * span).toInt()
            }
        }
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val down = android.os.SystemClock.uptimeMillis()
        for (step in 0..12) {
            val action = when (step) {
                0 -> MotionEvent.ACTION_DOWN
                12 -> MotionEvent.ACTION_UP
                else -> MotionEvent.ACTION_MOVE
            }
            val fraction = step / 12f
            val event = MotionEvent.obtain(
                down,
                android.os.SystemClock.uptimeMillis(),
                action,
                pixels[0] + (pixels[2] - pixels[0]) * fraction,
                pixels[1] + (pixels[3] - pixels[1]) * fraction,
                0
            )
            try {
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                check(automation.injectInputEvent(event, true)) { "System rejected edge touch $step" }
            } finally {
                event.recycle()
            }
            if (step < 12) android.os.SystemClock.sleep(24)
        }
        val trace =
            script(
                activity,
                "JSON.stringify([phase,route,W,H,document.hidden,fx.getBoundingClientRect(),window.edgeTrace])"
            )
        android.util.Log.i("ConverterJourney", "edge pixels=${pixels.toList()} state=$trace")
    }

    /** Keep a device recording only for the opt-in preview CI invocation. */
    private fun recordEntry(name: String = "Entry", block: () -> Unit) {
        if (InstrumentationRegistry.getArguments().getString("captureJourneyVideo") == "false") {
            block()
            return
        }
        val folder = "/sdcard/Download/InfoSET-native-preview"
        shell("mkdir -p $folder")
        fun recorderPids() = shell("pidof screenrecord").split(" ").mapNotNull(String::toIntOrNull).toSet()
        val existing = recorderPids()
        val fd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(
            "screenrecord --size 540x1200 --bit-rate 4000000 --time-limit 25 $folder/InfoSET-$name.mp4"
        )
        android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().use { reader ->
            var pid: Int? = null
            val deadline = android.os.SystemClock.elapsedRealtime() + 3500
            while (pid == null && android.os.SystemClock.elapsedRealtime() < deadline) {
                android.os.SystemClock.sleep(75)
                pid = (recorderPids() - existing).singleOrNull()
            }
            requireNotNull(pid) { "Device recorder failed to start" }
            try {
                android.os.SystemClock.sleep(650)
                block()
                android.os.SystemClock.sleep(1100)
            } finally {
                shell("kill -2 $pid")
                reader.readText()
            }
        }
    }

    @Test
    fun wanxiangTaskReopensCompletedAtTheSameId() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(ctx, RouteActivity::class.java).setAction(Intent.ACTION_MAIN)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val title = "Synthetic task " + java.util.UUID.randomUUID()
        val actor = me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
        val tasks = GlobalContext.get().get<me.rerere.rikkahub.data.repository.TaskRepository>()
        ActivityScenario.launch<RouteActivity>(intent).use { activity ->
            compose.waitUntil(60_000) {
                script(activity, "typeof phase !== 'undefined' && phase === 'inspect'") ==
                    "true"
            }
            compose.waitUntil(30_000) {
                var focused = false
                activity.onActivity { focused = it.hasWindowFocus() }
                focused
            }
            swipeVisibleEdge(activity)
            awaitNode(hasTestTag("software.timeline"))
            compose.onNode(hasTestTag("software.axis.armillary")).performClick()
            val instrument = hasTestTag("software.armillary.instrument")
            awaitNode(instrument)
            compose.onNode(instrument).performTouchInput { swipeUp() }
            val expanded = androidx.compose.ui.test.hasStateDescription("分离圆环")
            awaitNode(expanded)
            val taskNode = hasContentDescription("待办节点")
            compose.onNode(taskNode).performClick()
            compose.onNode(hasSetTextAction()).performTextInput(title)
            compose.onNode(hasText("创建待办")).performClick()
            awaitNode(hasText(title))
            val id = runBlocking { tasks.observeOwned(actor).first().single { it.title == title }.id }
            suspend fun idOf(label: String) = tasks.observeOwned(actor).first { rows ->
                rows.any { it.title == label }
            }.single { it.title == label }.id
            fun addChild(parent: String, label: String): String {
                compose.onNode(hasTestTag("todo.actions." + parent)).performScrollTo().performClick()
                compose.onNode(hasText("添加子项")).performClick()
                compose.onNode(hasText("子项名称")).performTextInput(label)
                compose.onNode(hasText("创建", substring = false)).performClick()
                return runBlocking { kotlinx.coroutines.withTimeout(10_000) { idOf(label) } }
            }
            val branchId = addChild(id, title + " branch")
            val leafId = addChild(branchId, title + " leaf")
            compose.onNode(hasTestTag("todo.edit." + id)).performClick()
            compose.onNode(hasText("计划日期 YYYY-MM-DD")).performTextInput("2026-12-02")
            compose.onNode(hasText("截止 YYYY-MM-DD HH:mm")).performTextInput("2026-12-01 00:00")
            compose.onNode(hasText("保存")).performClick()
            compose.onNode(hasTestTag("todo.list.PLANNED")).performClick()
            awaitNode(hasText(title))
            compose.onNode(hasTestTag("todo.complete." + id)).performClick()
            compose.onNode(hasTestTag("todo.list.COMPLETED")).performClick()
            awaitNode(hasTestTag("todo.done." + id))
            val completeTree = runBlocking { tasks.observeOwned(actor).first() }.associateBy { it.id }
            org.junit.Assert.assertTrue(listOf(id, branchId, leafId).all { completeTree[it]?.completedAt != null })
            fun back() = activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            back()
            awaitNode(expanded)
            compose.onNode(taskNode).performClick()
            awaitNode(hasTestTag("todo.done." + id))
            awaitNode(hasText(title))
            back()
            awaitNode(expanded)
        }
    }

    @Test
    fun memoryAxisSwitchesOwnersAndDropsOpenFileOnGlobalToggle() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val store = GlobalContext.get().get<SettingsStore>()
        val files = GlobalContext.get().get<me.rerere.rikkahub.data.repository.MemoryRepository>()
        val galaxies = GlobalContext.get().get<me.rerere.rikkahub.data.repository.MemoryGalaxyRepository>()
        val atoms = GlobalContext.get().get<me.rerere.rikkahub.data.repository.AtomicMemoryRepository>()
        val previous = runBlocking { store.awaitLoaded().assistantId }
        val first = me.rerere.rikkahub.data.model.Assistant(name = "Synthetic A", useGlobalMemory = false)
        val second = me.rerere.rikkahub.data.model.Assistant(name = "Synthetic B", useGlobalMemory = false)
        val path = "fixture-" + java.util.UUID.randomUUID() + ".md"
        val titleA = "Fixture A " + first.id
        val titleB = "Fixture B " + second.id
        val sharedTitle = "Shared fixture " + second.id
        val sharedLibrary = me.rerere.rikkahub.data.repository.MemoryRepository.GLOBAL_MEMORY_ID
        fun global(enabled: Boolean) = runBlocking {
            store.update { settings ->
                settings.copy(assistants = settings.assistants.map {
                    if (it.id == second.id) it.copy(useGlobalMemory = enabled) else it
                })
            }
        }
        val normalizedPath = requireNotNull(me.rerere.rikkahub.data.model.MemoryFile.normalizePath(path))
        val overview = hasTestTag("memory.galaxy.overview")
        val settingsGear = hasTestTag("memory.galaxy.settings")
        val managementBack = hasTestTag("memory.management.back")
        fun loaded(owner: String) = hasTestTag("memory.file.loaded/$owner/$normalizedPath")
        fun capture(stage: String) {
            shell("mkdir -p /sdcard/Download/InfoSET-native-preview")
            shell("screencap -p /sdcard/Download/InfoSET-native-preview/InfoSET-Memory-$stage.png")
        }
        fun trace(stage: String, matcher: SemanticsMatcher) {
            val node = compose.onNode(matcher).assertIsDisplayed().fetchSemanticsNode()
            android.util.Log.i("MemorySource", "journey $stage bounds=${node.boundsInRoot}")
        }
        fun openFile(owner: String, body: String, chapterId: String? = null) {
            // Identify the fixture by its persisted provenance; all navigation is through the UI.
            val atom = runBlocking {
                atoms.getAtoms(owner).single { it.sourceKind == "MARKDOWN" && it.sourceRef == normalizedPath }
            }
            org.junit.Assert.assertEquals(body, atom.statement)
            awaitNode(overview)
            val archive = hasTestTag("memory.mode.archive") and hasClickAction()
            val list = hasTestTag("memory.archive.list")
            // The display preference survives an owner change. In Archive the title is
            // static, and the only mode action goes back to the sky.
            awaitNode(archive or list)
            if (compose.onAllNodes(list).fetchSemanticsNodes().isEmpty()) {
                trace("archive owner=$owner", archive)
                compose.onNode(archive).performClick()
                awaitNode(list)
            }
            trace("archive list owner=$owner", list)
            val row = hasTestTag("memory.archive.atom/${atom.id}") and hasClickAction()
            if (chapterId != null) {
                val header = hasTestTag("memory.archive.galaxy/$chapterId")
                awaitNode(header)
                compose.onNode(row).assertDoesNotExist()
                compose.onNode(header).performClick()
            }
            compose.onNode(list).performScrollToNode(row)
            awaitNode(row)
            trace("atom owner=$owner id=${atom.id}", row)
            compose.onNode(row).performClick()
            val detail = hasTestTag("memory.atom.details/${atom.id}")
            awaitNode(detail)
            trace("details owner=$owner id=${atom.id}", detail)
            val source = hasContentDescription("在文档中编辑") and hasClickAction() and hasAnyAncestor(detail)
            awaitNode(source)
            trace("editSource owner=$owner path=$normalizedPath", source)
            if (owner == first.id.toString()) capture("before-source")
            // The old overlay was above the detail's edit action. It must not exist in the detail.
            compose.onNode(settingsGear).assertDoesNotExist()
            compose.onNode(source).performClick()
            android.util.Log.i("MemorySource", "journey editSource click returned owner=$owner")
            compose.onNode(managementBack).assertDoesNotExist()
            val document = loaded(owner)
            awaitNode(document)
            val content = hasText(body, substring = true) and hasAnyAncestor(document)
            awaitNode(content)
            trace("loaded owner=$owner path=$normalizedPath", content)
            if (owner == first.id.toString()) capture("loaded-source")
        }
        fun verifyReturnedToLibrary(oldOwner: String, oldBody: String) {
            awaitNode(overview)
            // The axis bar is visible only with the root at stack depth two.
            awaitNode(hasTestTag("software.axis.memory"))
            compose.onNode(loaded(oldOwner)).assertDoesNotExist()
            compose.onNode(hasText(oldBody, substring = true)).assertDoesNotExist()
            compose.onNode(settingsGear).assertIsDisplayed()
            android.util.Log.i("MemorySource", "journey reset oldOwner=$oldOwner")
        }
        fun dumpFailureEvidence() {
            runCatching { capture("failure") }
            for (unmerged in listOf(false, true)) {
                runCatching {
                    compose.onRoot(useUnmergedTree = unmerged).printToString().chunked(3000).forEach { part ->
                        android.util.Log.i("MemorySource", "journey tree unmerged=$unmerged\n$part")
                    }
                }
            }
        }
        try {
            runBlocking {
                store.update { it.copy(assistants = it.assistants + first + second, assistantId = first.id) }
                files.writeFile(first.id.toString(), path, "---\ntitle: $titleA\n---\nBody A")
                files.writeFile(second.id.toString(), path, "---\ntitle: $titleB\n---\nBody B")
                files.writeFile(sharedLibrary, path, "---\ntitle: $sharedTitle\n---\nBody shared")
            }
            val intent = Intent(ctx, RouteActivity::class.java).setAction(Intent.ACTION_MAIN)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ActivityScenario.launch<RouteActivity>(intent).use { activity ->
                compose.waitUntil(60_000) {
                    script(activity, "typeof phase !== 'undefined' && phase === 'inspect'") ==
                        "true"
                }
                compose.waitUntil(30_000) {
                    var focused = false
                    activity.onActivity { focused = it.hasWindowFocus() }
                    focused
                }
                swipeVisibleEdge(activity)
                awaitNode(hasTestTag("software.timeline"))
                try {
                    val axis = hasTestTag("software.axis.memory")
                    compose.onNode(axis).performClick()
                    val canvas = hasTestTag("memory.galaxy.canvas")
                    awaitNode(canvas)
                    compose.assertGalaxyOverview(6)
                    val chapter = runBlocking {
                        val owner = first.id.toString()
                        val atom = atoms.getAtoms(owner).single()
                        galaxies.ensurePrimaryGalaxies(owner)
                        val galaxy = galaxies.observe(owner).first().first { it.name == "关于隐" }
                        check(galaxies.galaxyIdsForAtom(atom.id).isEmpty())
                        galaxies.addAtomToGalaxy(atom.id, galaxy.id, owner)
                        check(galaxy.id in galaxies.galaxyIdsForAtom(atom.id))
                        galaxy.id
                    }
                    compose.assertGalaxyOverview(6)
                    openFile(first.id.toString(), "Body A", chapter)
                    runBlocking { store.selectAssistant(second.id) }
                    verifyReturnedToLibrary(first.id.toString(), "Body A")
                    openFile(second.id.toString(), "Body B")
                    compose.onNode(hasText("Body A", substring = true)).assertDoesNotExist()
                    global(true)
                    verifyReturnedToLibrary(second.id.toString(), "Body B")
                    openFile(sharedLibrary, "Body shared")
                    compose.onNode(hasText("Body B", substring = true)).assertDoesNotExist()
                    global(false)
                    verifyReturnedToLibrary(sharedLibrary, "Body shared")
                    openFile(second.id.toString(), "Body B")
                } catch (failure: Throwable) {
                    dumpFailureEvidence()
                    throw failure
                }
            }
        } finally {
            runBlocking {
                store.update { settings ->
                    settings.copy(
                        assistantId = previous,
                        assistants = settings.assistants.filterNot { it.id == first.id || it.id == second.id }
                    )
                }
                galaxies.deleteAll(first.id.toString())
                galaxies.deleteAll(second.id.toString())
                galaxies.deleteAll(sharedLibrary)
                files.deleteFilesOfAssistant(first.id.toString())
                files.deleteFilesOfAssistant(second.id.toString())
                files.deleteFile(sharedLibrary, path)
            }
        }
    }

    @Test
    fun wanxiangMomentPublishesAndReopensFromTheSameRing() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(ctx, RouteActivity::class.java).setAction(Intent.ACTION_MAIN)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val body = "Synthetic ring post " + java.util.UUID.randomUUID()
        ActivityScenario.launch<RouteActivity>(intent).use { activity ->
            compose.waitUntil(60_000) {
                script(activity, "typeof phase !== 'undefined' && phase === 'inspect'") ==
                    "true"
            }
            compose.waitUntil(30_000) {
                var focused = false
                activity.onActivity { focused = it.hasWindowFocus() }
                focused
            }
            swipeVisibleEdge(activity)
            awaitNode(hasTestTag("software.timeline"))
            compose.onNode(hasTestTag("software.axis.armillary")).performClick()
            val ring = hasTestTag("software.armillary.instrument")
            awaitNode(ring)
            compose.onNode(ring).performTouchInput { swipeUp() }
            val expanded = androidx.compose.ui.test.hasStateDescription("分离圆环")
            awaitNode(expanded)
            val taskId = java.util.UUID.randomUUID().toString()
            val taskTitle = "Source " + taskId
            val tasks = GlobalContext.get().get<me.rerere.rikkahub.data.repository.TaskRepository>()
            val user = me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
            runBlocking { tasks.create(user, taskId, taskTitle) }
            val moment = hasContentDescription("此刻节点")
            compose.onNode(moment).performClick()
            awaitNode(hasText("写一条"))
            compose.onNode(hasText("写一条")).performClick()
            compose.onNode(hasSetTextAction()).performTextInput(body)
            compose.onNode(hasText("选择附件")).performScrollTo().performClick()
            awaitNode(hasText("引用待办"))
            compose.onNode(hasText("引用待办")).performScrollTo().performClick()
            awaitNode(hasText(taskTitle))
            compose.onNode(hasText(taskTitle)).performClick()
            awaitNode(hasText("已添加附件"))
            compose.onNode(hasText("记下此刻")).performClick()
            val repo = GlobalContext.get().get<me.rerere.rikkahub.data.repository.DynamicPostRepository>()
            var id: String? = null
            compose.waitUntil(10_000) {
                id = runBlocking { repo.observeTimeline().first().singleOrNull { it.body == body }?.id }
                id != null
            }
            fun back() = activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            back()
            awaitNode(expanded)
            compose.onNode(moment).performClick()
            compose.onNode(hasTestTag("software.timeline")).performScrollToKey("post:" + id)
            compose.onNode(hasTestTag("moment:" + id)).performClick()
            awaitNode(hasText(body))
            val card = hasText("待办 · " + taskTitle + " · 未完成")
            awaitNode(card)
            compose.onNode(card).performScrollTo().performClick()
            awaitNode(hasText(taskTitle))
            runBlocking { tasks.retire(user, taskId, delete = false) }
            awaitNode(hasText("暂不可访问"))
            compose.onNode(hasText("返回此刻")).performClick()
            awaitNode(hasText(body))
            awaitNode(hasText("待办 · 暂不可访问"))
            back()
            awaitNode(hasTestTag("software.timeline"))
            back()
            awaitNode(expanded)
        }
    }

    @Test
    fun wanxiangNodesReturnToTheSameOrbitOnPhoneAndRail() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(ctx, RouteActivity::class.java).setAction(Intent.ACTION_MAIN)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<RouteActivity>(intent).use { activity ->
            compose.waitUntil(60_000) {
                script(activity, "typeof phase !== 'undefined' && phase === 'inspect'") ==
                    "true"
            }
            compose.waitUntil(30_000) {
                var focused = false
                activity.onActivity { focused = it.hasWindowFocus() }
                focused
            }
            swipeVisibleEdge(activity)
            awaitNode(hasTestTag("software.timeline"))
            val instrument = compose.onNode(hasTestTag("software.armillary.instrument"))
            fun capture(name: String) {
                shell("mkdir -p /sdcard/Download/InfoSET-native-preview")
                shell("screencap -p /sdcard/Download/InfoSET-native-preview/InfoSET-Axis-$name.png")
            }
            fun mailboxReturn(state: String) {
                android.util.Log.i("ConverterJourney", "open mailbox from $state")
                compose.onNode(hasText("信箱")).performClick()
                awaitNode(hasText("收信"))
                activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                awaitNode(androidx.compose.ui.test.hasStateDescription(state))
                android.util.Log.i("ConverterJourney", "returned to $state")
            }
            capture("home")
            val original = shell("settings get global animator_duration_scale")
            try {
                shell("settings put global animator_duration_scale 1")
                recordEntry("Axis") {
                    compose.onNode(hasTestTag("software.axis.armillary")).performClick()
                    awaitNode(androidx.compose.ui.test.hasStateDescription("同心圆"))
                }
                capture("wanxiang-concentric")
                mailboxReturn("同心圆")
                recordEntry("Wanxiang") {
                    instrument.performTouchInput { swipeUp() }
                    awaitNode(androidx.compose.ui.test.hasStateDescription("分离圆环"))
                    compose.waitForIdle()
                    capture("wanxiang-separated")
                    instrument.performTouchInput { swipeDown() }
                    awaitNode(androidx.compose.ui.test.hasStateDescription("同心圆"))
                }
                instrument.performTouchInput { swipeUp() }
                mailboxReturn("分离圆环")
                val core = hasContentDescription("星核节点")
                fun openDaddyHome() {
                    compose.onNode(core).performClick()
                    awaitNode(hasText("星核 · Daddy Home"))
                }
                openDaddyHome()
                compose.onNode(hasText("连接")).performClick()
                awaitNode(hasText("已配置的模型提供商"))
                compose.onNode(hasContentDescription(ctx.getString(R.string.back))).performClick()
                awaitNode(androidx.compose.ui.test.hasStateDescription("分离圆环"))
                compose.onNode(hasTestTag("software.timeline")).assertDoesNotExist()
                openDaddyHome()
                if (InstrumentationRegistry.getArguments().getString("systemBackGesture") == "true") {
                    val size = IntArray(2)
                    activity.onActivity { host ->
                        size[0] = host.window.decorView.width
                        size[1] = host.window.decorView.height
                    }
                    recordEntry("DaddyBack") {
                        val y = size[1] / 2
                        shell("input swipe 1 $y ${size[0] * 2 / 3} $y 480")
                        awaitNode(androidx.compose.ui.test.hasStateDescription("分离圆环"))
                    }
                } else {
                    activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                    awaitNode(androidx.compose.ui.test.hasStateDescription("分离圆环"))
                }
                compose.onNode(hasTestTag("software.timeline")).assertDoesNotExist()
                capture("wanxiang-after-daddy")

                compose.onNode(hasTestTag("software.axis.home")).performClick()
                awaitNode(hasTestTag("software.timeline"))
                compose.onNode(hasTestTag("software.axis.armillary")).performClick()
                awaitNode(androidx.compose.ui.test.hasStateDescription("分离圆环"))
                activity.recreate()
                awaitNode(androidx.compose.ui.test.hasStateDescription("分离圆环"))
                // The first semantic node can appear before the recreated window has focus.
                compose.waitUntil(20_000) {
                    var ready = false
                    activity.onActivity { host ->
                        val view = host.window.decorView
                        ready = view.hasWindowFocus() && view.width == 720 && view.isLaidOut
                    }
                    ready
                }
                compose.waitForIdle()
                val initialSize = shell("wm size")
                android.util.Log.i("ConverterJourney", "resize to navigation rail from $initialSize")
                val nativeWide = initialSize.lineSequence().any { it.trim() == "Physical size: 2000x1560" }
                shell(if (nativeWide) "wm size reset" else "wm size 2000x1560")
                android.util.Log.i("ConverterJourney", "display configured " + shell("wm size"))
                compose.waitUntil(30_000) {
                    var wide = false
                    activity.onActivity { host ->
                        val view = host.window.decorView
                        wide = view.hasWindowFocus() && view.width == 2000 && view.isLaidOut
                    }
                    wide
                }
                android.util.Log.i("ConverterJourney", "wide decor focused")
                awaitNode(hasTestTag("software.axis.rail"))
                awaitNode(androidx.compose.ui.test.hasStateDescription("分离圆环"))
                capture("wide-wanxiang-separated")
                instrument.performTouchInput { swipeDown() }
                awaitNode(androidx.compose.ui.test.hasStateDescription("同心圆"))
                compose.waitForIdle()
                capture("wide-wanxiang-concentric")
            } finally {
                shell("settings put global animator_duration_scale $original")
                shell("wm size 720x1560")
            }
        }
    }

    @Test
    fun setAxisRetainsChatDraftAndHidesForKeyboardAndDetail() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(ctx, RouteActivity::class.java).setAction(Intent.ACTION_MAIN)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<RouteActivity>(intent).use { activity ->
            compose.waitUntil(60_000) {
                script(activity, "typeof phase !== 'undefined' && phase === 'inspect'") ==
                    "true"
            }
            compose.waitUntil(30_000) {
                var focused = false
                activity.onActivity { focused = it.hasWindowFocus() }
                focused
            }
            swipeVisibleEdge(activity)
            awaitNode(hasTestTag("software.timeline"))
            fun axis(name: String) = hasTestTag("software.axis.$name")
            fun capture(name: String) {
                shell("mkdir -p /sdcard/Download/InfoSET-native-preview")
                shell("screencap -p /sdcard/Download/InfoSET-native-preview/InfoSET-Axis-$name.png")
            }
            fun back() = activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            for (name in listOf("home", "chat", "memory", "core", "armillary")) awaitNode(axis(name))
            capture("home")
            compose.onNode(axis("chat")).performClick()
            awaitNode(hasSetTextAction())
            capture("chat")
            compose.onNode(axis("armillary")).performClick()
            val instrument = compose.onNode(hasTestTag("software.armillary.instrument"))
            awaitNode(hasTestTag("software.armillary.instrument"))
            capture("wanxiang-concentric")
            compose.onNode(hasText("信箱")).performClick()
            awaitNode(hasText("收信"))
            back()
            awaitNode(androidx.compose.ui.test.hasStateDescription("同心圆"))
            for (name in listOf("此间", "栖所", "叙说")) {
                compose.onNode(hasText(name) and hasAnyAncestor(hasTestTag("software.armillary.instrument"))).assertDoesNotExist()
            }
            compose.onNode(axis("core")).performClick()
            awaitNode(hasText("Atelier"))
            compose.onNode(axis("armillary")).performClick()
            awaitNode(androidx.compose.ui.test.hasStateDescription("同心圆"))
            compose.onNode(hasTestTag("software.armillary.searchToggle")).performClick()
            val directorySearch = hasTestTag("software.armillary.search")
            compose.onNode(directorySearch).performTextInput("runtime")
            compose.onNode(directorySearch).performImeAction()
            compose.onNode(hasText("设置 / Provider / Runtime", substring = true)).performClick()
            awaitNode(hasTestTag("settings.root"))
            val intelligence = hasText(ctx.getString(R.string.infoos_settings_aire_intelligence))
            val providerRow = hasText(ctx.getString(R.string.setting_page_providers))
            compose.onNode(hasScrollToIndexAction() and hasAnyAncestor(hasTestTag("settings.root")))
                .performScrollToNode(intelligence)
            compose.onNode(intelligence).performClick()
            awaitNode(providerRow)
            compose.onNode(providerRow).performScrollTo().performClick()
            awaitNode(hasTestTag("settings.providers"))
            back()
            awaitNode(providerRow)
            back()
            awaitNode(hasTestTag("settings.root"))
            back()
            compose.onNode(directorySearch).assertDoesNotExist()
            awaitNode(androidx.compose.ui.test.hasStateDescription("同心圆"))
            val momentLabel = compose.onNode(hasText("此刻"))
            val momentBounds = momentLabel.fetchSemanticsNode().boundsInRoot
            val memoryBounds = compose.onNode(
                hasText("记忆之宇") and hasAnyAncestor(hasTestTag("software.armillary.instrument"))
            ).fetchSemanticsNode().boundsInRoot
            org.junit.Assert.assertFalse(
                "此刻 $momentBounds overlaps 记忆之宇 $memoryBounds",
                momentBounds.overlaps(memoryBounds),
            )
            momentLabel.performTouchInput { click() }
            awaitNode(hasText("写一条"))
            android.util.Log.i(
                "ConverterJourney",
                "axis: Moment composer entry visible after tapping the concentric label"
            )
            back()
            awaitNode(androidx.compose.ui.test.hasStateDescription("同心圆"))
            instrument.performTouchInput { swipeLeft() }
            instrument.assert(androidx.compose.ui.test.hasStateDescription("同心圆"))
            recordEntry("Wanxiang") {
                instrument.performTouchInput { swipeUp() }
                awaitNode(androidx.compose.ui.test.hasStateDescription("分离圆环"))
                capture("wanxiang-separated")
                instrument.performTouchInput { swipeDown() }
                instrument.assert(androidx.compose.ui.test.hasStateDescription("同心圆"))
                instrument.performTouchInput { swipeUp() }
            }
            compose.onNode(hasText("信箱")).performClick()
            awaitNode(hasText("收信"))
            compose.onNode(axis("home")).assertDoesNotExist()
            back()
            awaitNode(androidx.compose.ui.test.hasStateDescription("分离圆环"))
            compose.onNode(axis("core")).performClick()
            awaitNode(hasTestTag("software.habitat.floors"))
            compose.onNode(hasContentDescription("栖所设置")).assertExists()
            compose.onNode(hasContentDescription(ctx.getString(R.string.back))).assertDoesNotExist()
            capture("core")
            compose.onNode(axis("chat")).performClick()
            compose.onNode(hasSetTextAction()).performClick().performTextInput("Synthetic axis draft")
            // The rail remains painted behind the IME so dismissing it cannot expose an empty strip.
            // Its semantics still exist while the keyboard physically covers the tabs.
            fun imeTop(): Int? {
                var top: Int? = null
                activity.onActivity { host ->
                    val view = host.window.decorView
                    val insets = androidx.core.view.ViewCompat.getRootWindowInsets(view)
                    val ime = androidx.core.view.WindowInsetsCompat.Type.ime()
                    if (insets?.isVisible(ime) == true) top = view.height - insets.getInsets(ime).bottom
                }
                return top
            }
            compose.waitUntil(10_000) {
                val top = imeTop()
                top != null && compose.onNode(axis("home")).fetchSemanticsNode().boundsInWindow.top >= top
            }
            capture("keyboard")
            shell("input keyevent KEYCODE_BACK")
            compose.waitUntil(10_000) { imeTop() == null }
            awaitNode(axis("home"))
            compose.onNode(axis("memory")).performClick()
            val map = hasTestTag("memory.galaxy.overview")
            val settingsGear = hasTestTag("memory.galaxy.settings")
            val managementBack = hasTestTag("memory.management.back")
            awaitNode(map)
            val fullMapBounds = compose.onNode(map).fetchSemanticsNode().boundsInRoot
            fun checkMapReturn(action: () -> Unit) {
                compose.onNode(settingsGear).performClick()
                awaitNode(managementBack)
                compose.onNode(map).assertDoesNotExist()
                compose.onNode(hasText(ctx.getString(R.string.memory_universe_overview))).assertDoesNotExist()
                compose.onNode(axis("home")).assertDoesNotExist()
                action()
                compose.waitUntil(10_000) {
                    compose.onAllNodes(managementBack).fetchSemanticsNodes().isEmpty() &&
                        compose.onAllNodes(map).fetchSemanticsNodes().singleOrNull()?.boundsInRoot == fullMapBounds
                }
            }
            checkMapReturn { compose.onNode(managementBack).performClick() }
            checkMapReturn { back() }
            compose.onNode(settingsGear).assertExists()
            compose.onNode(hasContentDescription(ctx.getString(R.string.back))).assertDoesNotExist()
            compose.onNode(axis("home")).performClick()
            awaitNode(hasTestTag("software.timeline"))
            compose.onNode(axis("chat")).performClick()
            awaitNode(hasText("Synthetic axis draft"))
            android.util.Log.i("ConverterJourney", "axis: chat draft restored after switching to memory and back")
            capture("chat-restored")
            back()
            awaitNode(hasTestTag("software.timeline"))
            try {
                shell("wm size 2000x1560")
                awaitNode(hasTestTag("software.axis.rail"))
                capture("wide-home")
                compose.onNode(axis("armillary")).performClick()
                awaitNode(androidx.compose.ui.test.hasStateDescription("分离圆环"))
                capture("wide-wanxiang-separated")
                instrument.performTouchInput { swipeDown() }
                awaitNode(androidx.compose.ui.test.hasStateDescription("同心圆"))
                capture("wide-wanxiang-concentric")
            } finally {
                shell("wm size 720x1560")
            }
        }
    }

    @Test
    fun converterModeAvailabilityAndRootBackFollowExplicitModePolicy() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val places = listOf("lodge", "tide", "coast", "duplex", "villa", "garden", "studio", "glass", "train", "roof")
        places.forEach { place ->
            ctx.assets.open("converter/models/$place.bin").use { model ->
                org.junit.Assert.assertEquals("packaged model $place", 0x1f, model.read())
                org.junit.Assert.assertEquals("gzip header $place", 0x8b, model.read())
            }
        }

        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        val intent = Intent(ctx, RouteActivity::class.java).setAction(Intent.ACTION_MAIN)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val unlock = hasContentDescription(ctx.getString(R.string.infoset_lock_swipe_up))
        val store = GlobalContext.get().get<SettingsStore>()
        val old = runBlocking { store.awaitLoaded().infoOsSettings }

        fun configure(
            modes: Set<InfoSetMode>,
            destination: OpeningDestination,
            passcode: String? = null,
        ) {
            val salt = ByteArray(16) { it.toByte() }
            runBlocking {
                store.update { settings ->
                    settings.copy(
                        infoOsSettings = settings.infoOsSettings.copy(
                            enabledModes = modes,
                            opening = settings.infoOsSettings.opening.copy(
                                displayFrequency = OpeningDisplayFrequency.EVERY_TIME,
                                directMode = destination,
                            ),
                            passcodeSalt = if (passcode == null) "" else Base64.encodeToString(salt, Base64.NO_WRAP),
                            passcodeHash = if (passcode == null) "" else hashPasscode(passcode, salt),
                            requirePasscode = RequirePasscode.IMMEDIATELY,
                            fingerprintEnabled = false,
                        )
                    )
                }
            }
        }

        try {
            // Software-only: point/face are gone from the converter, line still enters software.
            configure(setOf(InfoSetMode.SOFTWARE), OpeningDestination.SOFTWARE)
            ActivityScenario.launch<RouteActivity>(intent).use { activity ->
                fun ready() = compose.waitUntil(60_000) {
                    script(activity, "typeof phase !== 'undefined' && phase === 'inspect'") == "true"
                }
                ready()
                org.junit.Assert.assertEquals(
                    "true",
                    script(activity, "allowPoint === false && allowLine === true && allowFace === false"),
                )
                script(activity, "dispatchEvent(new KeyboardEvent('keydown',{key:'p'})); activateFace();")
                org.junit.Assert.assertEquals(
                    "true",
                    script(activity, "phase === 'inspect' && route === ''"),
                )
                swipeVisibleEdge(activity)
                awaitNode(hasTestTag("software.timeline"))
                activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                compose.waitUntil(10_000) { activity.state == Lifecycle.State.DESTROYED }
            }

            // OS-only: point remains, and the OS lock screen no longer offers the software shortcut.
            configure(setOf(InfoSetMode.OS), OpeningDestination.OS)
            ActivityScenario.launch<RouteActivity>(intent).use { activity ->
                compose.waitUntil(60_000) {
                    script(activity, "typeof phase !== 'undefined' && phase === 'inspect'") == "true"
                }
                org.junit.Assert.assertEquals(
                    "true",
                    script(activity, "allowPoint === true && allowLine === false && allowFace === false"),
                )
                script(activity, "dispatchEvent(new KeyboardEvent('keydown',{key:'p'}))")
                awaitNode(unlock)
                compose.onNode(hasText("打开 Infoset 软件")).assertDoesNotExist()
                compose.onNode(unlock).performClick()
                awaitNode(hasTestTag("infoset.desktop.root"))
                activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                awaitNode(unlock)
            }

            // All modes: the game face remains available, and both software/OS PIN gates still work.
            configure(InfoSetMode.entries.toSet(), OpeningDestination.SOFTWARE, passcode = "241305")
            ActivityScenario.launch<RouteActivity>(intent).use { activity ->
                fun ready() = compose.waitUntil(60_000) {
                    script(activity, "typeof phase !== 'undefined' && phase === 'inspect'") == "true"
                }
                ready()
                org.junit.Assert.assertEquals(
                    "true",
                    script(activity, "allowPoint && allowLine && allowFace"),
                )
                script(activity, "activateFace()")
                compose.waitUntil(10_000) {
                    script(activity, "phase === 'landing' && route === 'face'") == "true"
                }
                activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                ready()

                swipeVisibleEdge(activity)
                val passwordPrompt = hasText(ctx.getString(R.string.infoos_lock_enter_password))
                val submit = hasContentDescription(ctx.getString(R.string.infoos_lock_unlock))
                awaitNode(passwordPrompt)
                fun enterPin(code: String) {
                    for (digit in code) compose.onNode(hasContentDescription(digit.toString())).performClick()
                    compose.onNode(submit).performClick()
                }
                enterPin("241306")
                awaitNode(hasText(ctx.getString(R.string.infoos_lock_wrong_password)))
                enterPin("241305")
                awaitNode(hasTestTag("software.timeline"))
                activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                compose.waitUntil(10_000) { activity.state == Lifecycle.State.DESTROYED }
            }

            configure(InfoSetMode.entries.toSet(), OpeningDestination.OS, passcode = "241305")
            ActivityScenario.launch<RouteActivity>(intent).use { activity ->
                compose.waitUntil(60_000) {
                    script(activity, "typeof phase !== 'undefined' && phase === 'inspect'") == "true"
                }
                script(activity, "dispatchEvent(new KeyboardEvent('keydown',{key:'p'}))")
                awaitNode(unlock)
                compose.onNode(unlock).performClick()
                val passwordPrompt = hasText(ctx.getString(R.string.infoos_lock_enter_password))
                val submit = hasContentDescription(ctx.getString(R.string.infoos_lock_unlock))
                awaitNode(passwordPrompt)
                for (digit in "241305") compose.onNode(hasContentDescription(digit.toString())).performClick()
                compose.onNode(submit).performClick()
                awaitNode(hasTestTag("infoset.desktop.root"))
            }
        } finally {
            runBlocking { store.update { it.copy(infoOsSettings = old) } }
        }
    }
}
