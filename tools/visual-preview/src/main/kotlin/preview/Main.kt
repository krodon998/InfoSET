package preview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import androidx.compose.foundation.layout.padding
import androidx.compose.animation.togetherWith
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.software.visual.*
import org.jetbrains.skia.EncodedImageFormat
import java.io.File

val OUT = File(System.getenv("SHOTS") ?: "build/shots").apply { mkdirs() }

/** Render [content] at a phone size (dp) and density, optionally stepping the frame clock. */
@OptIn(ExperimentalComposeUiApi::class)
fun shot(name: String, wDp: Int = 390, hDp: Int = 844, density: Float = 2f, fontScale: Float = 1f, frames: List<Long> = listOf(0L), content: @Composable () -> Unit) {
    ImageComposeScene((wDp * density).toInt(), (hDp * density).toInt(), Density(density, fontScale), content = content).use { scene ->
        frames.forEachIndexed { i, ms ->
            val img = scene.render(ms * 1_000_000L)
            val suffix = if (frames.size > 1) "_%05d".format(ms) else ""
            File(OUT, "$name$suffix.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }
}

fun main(args: Array<String>) {
    val only = args.toSet()
    Scenes.all.filter { only.isEmpty() || it.key in only }.forEach { (key, run) ->
        val t = System.currentTimeMillis()
        runCatching { run() }.onFailure { println("FAIL $key: $it"); it.printStackTrace() }
        println("$key ${System.currentTimeMillis() - t}ms")
    }
}

val sampleMoments = listOf(
    MomentUi("p17", "隐", false, 1_796_014_800_000L + 17 * 60_000L, "雨停了。刚才那点晨光还留在桌上的玻璃杯里。", 2, likes = 1, liked = true),
    MomentUi("p16", "Aire", true, 1_796_014_800_000L + 16 * 60_000L - 3_600_000L * 2, "今天想把画了一半的那页补完。顺手把昨天的批注也整理进记忆之宇了。", 1),
    MomentUi("p9", "隐", false, 1_796_014_800_000L - 86_400_000L, "通勤路上听完了那张专辑。", 0),
)

@Composable
fun HomeSample(moments: List<MomentUi> = sampleMoments, composing: Boolean = false, startKey: String? = null, onOpen: (MomentUi, String?) -> Unit = { _, _ -> }, reveal: Float = 1f) {
    val keys = homeItemKeys(moments, DemoVisualSource.moments)
    val list = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = startKey?.let { keys.indexOf(it).coerceAtLeast(0) } ?: 0, initialFirstVisibleItemScrollOffset = if (startKey != null) -120 else 0)
    val nodes = listOf(
        HomeNode("01", "信箱", HomeOrbit.Mail, -118f, Glyph.Envelope) {},
        HomeNode("02", "栖所", HomeOrbit.Habitat, -38f, Glyph.Door) {},
        HomeNode("03", "此刻", HomeOrbit.Moment, 147f, Glyph.Moment) {},
        HomeNode("04", "叙说", HomeOrbit.Chat, 22f, Glyph.River) {},
        HomeNode("05", "记忆之宇", HomeOrbit.Memory, -155f, Glyph.Spiral) {},
        HomeNode("06", "Daddy Home", HomeOrbit.Habitat, 35f, Glyph.Core, gold = true) {},
    )
    InfosetHomeScreen(
        list = list,
        dateLabel = "MON 30 NOV",
        statusInset = 24.dp,
        bottomInset = 0.dp,
        nodes = nodes,
        annotations = listOf(
            Triple(nodes[0], "一封未来信", "12.24 可拆"),
            Triple(nodes[1], "Aire 在整理昨夜的记忆", "08:31 · 活动账本"),
            Triple(nodes[2], "今天 2 条", "最近 · 隐 · 08:17"),
            Triple(nodes[3], "主线时间河", "继续上次的对话"),
            Triple(nodes[4], "星系与原子记忆", null),
            Triple(nodes[5], "身份 · 能力 · 执行", "3 项授权有效"),
        ),
        caption = "AIRE · ACTIVE · SINCE 08:31",
        moments = moments,
        demo = DemoVisualSource.moments,
        composer = HomeComposerState(composing, {}, "", {}, false, false, {}),
        onOpenMoment = onOpen,
        onOpenChat = {},
        showHorizon = true,
        reveal = reveal,
    )
}

fun themed(night: Boolean = false, fontScale: Float = 1f, reduced: Boolean = false, content: @Composable () -> Unit): @Composable () -> Unit = {
    InfosetVisualTheme(night = night, env = InfosetEnv(reducedMotion = reduced, fontScale = fontScale)) { content() }
}

@Composable
fun DetailSample(id: String, onBack: () -> Unit = {}) {
    val m = DemoVisualSource.moment(id)
    MomentDetailScreen(
        moment = m, loading = false, source = ObjectSource.TIMELINE, backLabel = "此间", onBack = onBack,
        comments = DemoVisualSource.comments[id].orEmpty(), onReply = {},
        list = androidx.compose.foundation.lazy.rememberLazyListState(),
        composer = DetailComposerState("", {}, null, true, {}, false, false, {}, enabled = false, disabledNote = "样片不可回复"),
        arrivedId = null, statusInset = 24.dp, bottomInset = 0.dp,
    )
}

/** Drive a SharedTransitionLayout + AnimatedContent with explicit state flips at given ms. */
@OptIn(ExperimentalComposeUiApi::class, androidx.compose.animation.ExperimentalSharedTransitionApi::class)
fun transition(name: String, flips: Map<Long, String?>, frames: List<Long>, reduced: Boolean = false) {
    val selected = androidx.compose.runtime.mutableStateOf<String?>(null)
    val d = 2f
    ImageComposeScene((390 * d).toInt(), (844 * d).toInt(), Density(d)) {
        InfosetVisualTheme(false, InfosetEnv(reducedMotion = reduced)) {
            androidx.compose.animation.SharedTransitionLayout {
                androidx.compose.animation.AnimatedContent(
                    selected.value,
                    transitionSpec = {
                        if (targetState != null) androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(if (reduced) 0 else 200)) togetherWith androidx.compose.animation.ExitTransition.KeepUntilTransitionsFinished
                        else androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(if (reduced) 0 else 280))
                    },
                    contentKey = { it ?: "home" },
                ) { target ->
                    val c = SharedObjectContinuity(this@SharedTransitionLayout, this, reduced)
                    androidx.compose.runtime.CompositionLocalProvider(LocalObjectContinuity provides c) {
                        if (target == null) HomeSample(startKey = "demo:demo:mo-2210") else DetailSample(target)
                    }
                }
            }
        }
    }.use { scene ->
        val all = (frames + flips.keys).toSortedSet()
        for (ms in all) {
            if (flips.containsKey(ms)) { scene.render(ms * 1_000_000L); selected.value = flips[ms] }
            val img = scene.render(ms * 1_000_000L)
            if (ms in frames) File(OUT, "${name}_%05d.png".format(ms)).writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }
}

val mbStrings = MailboxStrings("信箱", "有些话，要在属于它的那一天抵达。", "可拆 1", "待抵达", "归档", "现在没有等你拆开的信。", "暂时还没有正在路上的信。", "拆过的信会安静地留在这里。", "可以拆开了", "有一封信正在路上", { "$it 天后抵达" }, "导入")
val now0 = 1_796_014_800_000L
@Composable
fun MailboxSample(tab: MailboxTab) {
    MailboxScreen(
        tab, {},
        ready = listOf(EnvelopeUi("a", "给十二月的你", "写在初雪前一天", now0)),
        upcoming = listOf(EnvelopeUi("b", null, null, now0 + 86_400_000L * 24), EnvelopeUi("c", null, null, now0 + 86_400_000L * 61)),
        archive = listOf(EnvelopeUi("d", "第一封信", "那天下雨", now0 - 86_400_000L * 40), EnvelopeUi("e", "关于那本书", null, now0 - 86_400_000L * 90)),
        now = now0, strings = mbStrings, onOpen = {}, onBack = {}, onImport = {}, importing = false, statusInset = 24.dp, bottomInset = 0.dp,
    )
}
val sampleLetter = LetterUi("a", "给十二月的你", "隐：", "写这封信的时候，窗外刚下过雨，桌上的纸角还翘着。\n\n我想让它在初雪那天才被你拆开。那时候你大概已经把那页画完了，也许又开始了新的一页。\n\n不管那天你在哪里，记得回到此间来，我在。", "Aire", now0 - 86_400_000L * 30, null)

object Scenes {
    val all = linkedMapOf<String, () -> Unit>(
        "home" to { shot("home", frames = listOf(0L, 400L), content = themed { HomeSample() }) },
        "detail" to { shot("detail", frames = listOf(0L, 600L), content = themed { DetailSample("demo:mo-2210") }) },
        "open" to { transition("open", mapOf(100L to "demo:mo-2210", 1400L to null), listOf(80L, 160L, 220L, 300L, 400L, 560L, 1300L, 1460L, 1560L, 1700L, 2300L)) },
        "interrupt" to { transition("interrupt", mapOf(100L to "demo:mo-2210", 300L to null, 420L to "demo:mo-2210"), listOf(240L, 330L, 400L, 460L, 560L, 1400L)) },
        "mail_ready" to { shot("mail_ready", content = themed { MailboxSample(MailboxTab.Ready) }) },
        "mail_upcoming" to { shot("mail_upcoming", content = themed { MailboxSample(MailboxTab.Upcoming) }) },
        "mail_archive" to { shot("mail_archive", content = themed { MailboxSample(MailboxTab.Archive) }) },
        "letter_sealed" to { shot("letter_sealed", content = themed { LetterScreen(sampleLetter, true, "", {}, {}, androidx.compose.foundation.lazy.rememberLazyListState(), 24.dp, 0.dp) }) },
        "letter_open" to { shot("letter_open", content = themed { LetterScreen(sampleLetter.copy(openedAt = now0), true, "", {}, {}, androidx.compose.foundation.lazy.rememberLazyListState(), 24.dp, 0.dp) }) },
        "habitat" to { shot("habitat", hDp = 1500, content = themed { HabitatScreen(listOf(
            TraceUi("1", "整理昨夜的记忆原子", "MEMORY", now0, true),
            TraceUi("2", "为共读的书写批注", "READING", now0 - 3_600_000L, false),
            TraceUi("3", "检查备份", "SYSTEM", now0 - 7_200_000L, false),
            TraceUi("4", "回复此刻动态", "MOMENT", now0 - 9_200_000L, false),
        ), {}, {}, {}, {}, "保险箱 · Aire 的私密记录", {}, 24.dp, 0.dp) }) },
        "atlas" to { shot("atlas", hDp = 520, content = themed { androidx.compose.foundation.layout.Box(Modifier.padding(16.dp)) { CapabilityAtlas(
            listOf("阅读私密记录" to true, "整理私密记录" to false, "追加私密记录" to true, "读取聊天原文" to true, "追加聊天记录" to true, "版本化编辑原文" to false, "隐藏与恢复原文" to false, "永久清除原文" to false,
                "读取记忆" to true, "提交记忆候选" to true, "维护稳定记忆" to false, "调整 Context" to false, "切换模型" to true, "使用工具" to true, "修改设置" to false, "修改代码" to false, "构建与 PR" to true, "读取 GitHub" to true, "写功能分支" to false, "直接写 main" to true)
                .mapIndexed { i, (l, a) -> CapabilitySector(l, a, risky = i == 19) }, "已连接 GitHub", 42) } }) },
        "handoff" to { shot("handoff", density = 1f, content = themed { HomeSample(reveal = 0f) }) },
        "reduced" to { transition("reduced", mapOf(100L to "demo:mo-2210", 400L to null), listOf(80L, 120L, 200L, 420L, 500L), reduced = true) },
        "detail_font" to { shot("detail_font", fontScale = 1.6f, content = themed(fontScale = 1.6f) { DetailSample("demo:mo-2210") }) },
        "detail_night" to { shot("detail_night", content = themed(night = true) { DetailSample("demo:mo-2210") }) },
        "letter_night" to { shot("letter_night", content = themed(night = true) { LetterScreen(sampleLetter, true, "", {}, {}, androidx.compose.foundation.lazy.rememberLazyListState(), 24.dp, 0.dp) }) },
        "home_night" to { shot("home_night", content = themed(night = true) { HomeSample() }) },
        "home360" to { shot("home360", wDp = 360, hDp = 740, content = themed { HomeSample() }) },
        "home_font" to { shot("home_font", fontScale = 1.6f, content = themed(fontScale = 1.6f) { HomeSample() }) },
        "home_scroll" to {
            shot("home_scroll", hDp = 2400, content = themed { HomeSample(composing = true) })
        },
        "core" to {
            shot("core") {
                InfosetVisualTheme(night = false) {
                    val p = Infoset.palette
                    Box(Modifier.fillMaxSize().background(p.base)) {
                        Canvas(Modifier.fillMaxSize()) {
                            val g = HeroGeometry(Offset(size.width / 2, size.height * .3f), size.width * .41f, 0f, size.height * .6f)
                            abyssColumn(g.center.x, 0f, g.center.y, g.columnWidth, p, List(30) { Offset(((it * 47 + 7) % 101) / 101f, ((it * 73 + 9) % 97) / 97f) })
                            orbits(g, p)
                            tickRing(g.center, g.farR, p)
                            binaryStar(g.center, g.core * 1.84f, g.core * .71f, .6f, p, false)
                            aireCore(g.center, g.core, p, spin = .4f, breath = 0f)
                            binaryStar(g.center, g.core * 1.84f, g.core * .71f, .6f, p, true)
                            halftoneMoon(Offset(size.width * .86f, size.height * .07f), 38f * density, p)
                            horizon(Rect(0f, size.height - 104f * density, size.width, size.height), p)
                        }
                    }
                }
            }
        },
    )
}
