package me.rerere.rikkahub.data.ai.intelligent

import kotlin.uuid.Uuid
import kotlinx.serialization.json.*
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.*
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import org.junit.Assert.*
import org.junit.Test

class IntelligentUiTest {
    private val header = """{"id":"lab","state":{"a":2,"b":3,"note":"local-only"}}"""
    private val result = """{"type":"text","value":"=a*b"}"""
    private val press = """{"type":"button","label":"加一","set":{"a":"=a+1"}}"""
    private val send = """{"type":"button","id":"send","label":"问 Aire","event":"report","send":["a"]}"""
    private fun block(vararg lines: String) = UI_FENCE + "\n" + lines.joinToString("\n") + "\n```"
    private fun surface(vararg lines: String) = UiStream().read(block(*lines), false).single() as UiSurface
    private fun text(s: String, role: MessageRole = MessageRole.ASSISTANT) =
        UIMessage(role = role, parts = listOf(UIMessagePart.Text(s)))

    @Test fun chunkedCodexAndOpenAiTextShareTheSameInlineTimeline() {
        val first = block(header, result, press)
        val second = block("""{"id":"other","nodes":[$result]}""")
        val answer = "看这个\n$first\n再比较\n$second\n结束"
        val final = UiStream().read(answer, false)
        assertEquals(listOf("看这个", "再比较", "结束"), final.filterIsInstance<UiPiece.Prose>().map { it.text })
        assertEquals(listOf("lab", "other"), final.filterIsInstance<UiSurface>().map { it.id })
        for (size in listOf(1, 7, 29, answer.length)) {
            val stream = UiStream()
            var raw = ""
            for (delta in answer.chunked(size)) {
                raw += delta
                val pieces = stream.read(raw, true)
                assertTrue(pieces.none { it is UiPiece.Problem })
                if (raw.contains("$result\n")) assertTrue(pieces.filterIsInstance<UiSurface>().isNotEmpty())
            }
            assertEquals(final, stream.read(raw, false))
        }
        val nested = "````markdown\n$first\n````"
        assertEquals(listOf(UiPiece.Prose(nested)), UiStream().read(nested, false))
        val interrupted = UI_FENCE + "\n" + header + "\n" + result + "\n{\"ty"
        assertEquals(1, (UiStream().read(interrupted, true).single() as UiSurface).nodes.size)
        assertTrue(UiStream().read(interrupted, false).single() is UiPiece.Problem)
    }

    @Test fun immediateCalculatorGraphAndTableReactToTheSameState() {
        val ui = surface(header, result, press,
            """{"type":"plot","y":"=a*x^2+b","xmin":-1,"xmax":1,"ymax":10}""",
            """{"type":"chart","values":[-2,0,"=a*b"]}""",
            """{"type":"table","rows":[["a","b"],["=a","=b"]]}""")
        val before = UiVars(ui.initial)
        val after = UiVars(ui.press(ui.nodes[1], ui.initial))
        assertEquals("6", before.text(ui.nodes[0].fields["value"]))
        assertEquals("9", after.text(ui.nodes[0].fields["value"]))
        assertEquals(5f, ui.nodes[2].series(before).points.first()!!.y)
        assertEquals(6f, ui.nodes[2].series(after).points.first()!!.y)
        assertEquals(9f, ui.nodes[3].series(after).top)
        assertEquals("3", after.text(ui.nodes[4].fields.getValue("rows").jsonArray[1].jsonArray[0]))
        assertEquals("7", after.text(JsonPrimitive("=if(b>0,1+2*3,1/0)")))
        assertEquals("1", after.text(JsonPrimitive("=sin(pi/2)")))
        assertTrue(runCatching { after.number(JsonPrimitive("=1/0")) }.isFailure)
    }

    @Test fun circuitAndSvgAnimationHaveRealGeometry() {
        val xml = """<svg viewBox="0 0 160 80"><g fill="none" stroke="currentColor"><path d="M10 40 H45 l5 -8 10 16 10 -16 5 8 H130 V70 H10 Z"/><line x1="22" y1="30" x2="22" y2="50"/></g><text x="50" y="22">R1</text></svg>"""
        val src = buildJsonObject { put("type", "svg"); put("svg", xml) }
        val compiled = surface(header, src.toString())
        val circuit = parseUiVector(compiled.nodes.single().fields.str("svg")!!)
        assertEquals(3, circuit.shapes.size)
        assertEquals('Z', circuit.shapes.first().path.last().code)
        assertEquals("currentColor", circuit.shapes[0].attrs["stroke"])
        assertEquals("R1", circuit.shapes.last().label)
        val animation = parseUiVector("""<svg><circle cx="10" cy="=a*4" r="4"><animate attributeName="cx" from="10" to="110" dur="2s" repeatCount="indefinite"/></circle></svg>""")
        assertTrue(animation.animated)
        val shape = animation.shapes.single()
        val v = UiVars(compiled.initial, t = 1.0)
        assertEquals(60f, shape.number("cx", v))
        assertEquals(8f, shape.number("cy", v))
        assertEquals(10f, shape.number("cx", v.copy(t = 2.0)))
    }

    @Test fun localGameAndInkNeverRequireAnAgent() {
        val game = surface("""{"id":"guess","state":{"pos":0,"score":0,"ink":""}}""",
            """{"type":"grid","id":"cells","columns":2}""",
            """{"parent":"cells","type":"button","label":"左","set":{"score":"=score+if(pos==0,1,0)","pos":"=1-pos"}}""",
            """{"parent":"cells","type":"button","label":"右","set":{"score":"=score+if(pos==1,1,0)","pos":"=1-pos"}}""",
            """{"type":"draw","bind":"ink"}""")
        val left = game.press(game.nodes[1], game.initial)
        val right = game.press(game.nodes[2], left)
        assertEquals("2", right.getValue("score").jsonPrimitive.display())
        assertEquals("0", right.getValue("pos").jsonPrimitive.display())
        val ink = UiInk.add(UiInk.add("", listOf(UiPoint(.1f, .2f))), listOf(UiPoint(1f, 1f)))
        val state = game.apply(right, buildJsonObject { put("ink", ink) })
        assertEquals(2, UiInk.read(state.str("ink")!!).size)
        assertEquals(UiPoint(.1f, .2f), UiInk.read(ink).first().single())
        assertTrue(runCatching { game.outbound(game.nodes[1], right) }.isFailure)
    }

    @Test fun persistenceEventPatchRegenerationAndBranchOwnership() {
        val ui = surface(header, result, press, send)
        val original = text(block(header, result, press, send))
        val node = MessageNode(messages = listOf(original))
        val c = Conversation(assistantId = Uuid.random(), messageNodes = listOf(node))
        val a = UiAddress(c.id, node.id, original.id, original.partIdAt(0)!!, ui.id, ui.signature)
        val start = ui.resolve(a, emptyMap(), emptyMap())
        val touched = ui.apply(ui.press(ui.nodes[1], start.values), buildJsonObject { put("note", "typed-secret") })
        val action = UiAction(a, start, touched)
        val local = c.applyUiAction(action)
        assertNull(local.event)
        val reopened = Json.decodeFromString(Conversation.serializer(), Json.encodeToString(Conversation.serializer(), local.updated))
        val saved = reopened.messageNodes.first().currentMessage
        val state = ui.resolve(a, saved.inlineUiState, reopened.uiPatches())
        assertEquals(action.values, state.values)
        assertTrue(saved.asModelHistoryVersion().inlineUiState.isEmpty())
        assertTrue(saved.asPermanentDeleteTombstone().inlineUiState.isEmpty())
        assertTrue(saved.inlineUiState.isNotEmpty())
        assertTrue(runCatching { reopened.applyUiAction(action) }.isFailure)
        assertTrue(runCatching { c.copy(id = Uuid.random()).applyUiAction(action) }.isFailure)
        val edited = original.copy(parts = listOf(UIMessagePart.Text(block(header, result))))
        assertTrue(runCatching { c.upsertMessage(node.id, edited).applyUiAction(action) }.isFailure)
        val event = reopened.applyUiAction(UiAction(a, state, state.values, "send")).event!!
        assertFalse(event.text.contains("typed-secret"))
        assertFalse(event.metadata.toString().contains("typed-secret"))
        val payload = uiObject(event.text.substringAfter('\n'))
        assertEquals(setOf("a"), payload.getValue("values").jsonObject.keys)
        val token = payload.str("token")
        val user = UIMessage(role = MessageRole.USER, parts = listOf(event))
        val patch = text(block("""{"patch":"$token","set":{"a":8}}"""))
        val other = text(block("""{"patch":"$token","set":{"note":"no"}}"""))
        val replies = MessageNode(messages = listOf(patch, other))
        val history = reopened.copy(messageNodes = reopened.messageNodes + MessageNode(messages = listOf(user)) + replies)
        assertEquals("8", ui.resolve(a, saved.inlineUiState, history.uiPatches()).values.str("a"))
        val regen = history.copy(messageNodes = history.messageNodes.dropLast(1) + replies.copy(selectIndex = 1))
        assertEquals(state, ui.resolve(a, saved.inlineUiState, regen.uiPatches()))
        assertTrue(history.copy(messageNodes = listOf(node, replies)).uiPatches().isEmpty())
        val replacement = original.copy(id = Uuid.random(), inlineUiState = emptyMap())
        assertTrue(runCatching { reopened.upsertMessage(node.id, replacement).applyUiAction(action) }.isFailure)
    }

    @Test fun controlsSelectLayoutAndPreserveEditableValues() {
        val ui = surface("""{"id":"view","state":{"tab":"A","label":"3","visible":true}}""",
            """{"type":"tabs","bind":"tab","options":["A","B"]}""",
            """{"type":"select","bind":"tab","options":["A","B"]}""",
            """{"type":"toggle","bind":"visible"}""",
            """{"type":"input","bind":"label"}""",
            """{"type":"text","show":"=visible && tab=='A'","value":"=label*4"}""")
        val node = ui.nodes.last()
        val first = UiVars(ui.initial)
        assertTrue(first.test(node.fields["show"]))
        assertEquals("12", first.text(node.fields["value"]))
        val next = UiVars(ui.apply(ui.initial, buildJsonObject { put("tab", "B"); put("label", "7") }))
        assertFalse(next.test(node.fields["show"]))
        assertEquals("28", next.text(node.fields["value"]))
        assertTrue(runCatching { ui.apply(ui.initial, buildJsonObject { put("tab", "C") }) }.isFailure)
    }

    @Test fun unsupportedCodeResourcesAndUnboundedInputFailClosed() {
        for (svg in listOf("<svg><script/></svg>", "<svg><image href='https://invalid.example'/></svg>",
            "<!DOCTYPE svg><svg/>", "<svg><circle onclick='a'/></svg>", "<svg><path d='M0 0 Z1'/></svg>")) {
            assertTrue(runCatching { parseUiVector(svg) }.isFailure)
        }
        val v = UiVars(JsonObject(emptyMap()))
        for (src in listOf("=exec('x')", "=1/0", "=network()", "=" + "-".repeat(300) + "1")) {
            assertTrue(runCatching { v.value(JsonPrimitive(src)) }.isFailure)
        }
        val bad = listOf("""{"type":"webview"}""", """{"type":"row","id":"self","parent":"self"}""",
            """{"type":"button","event":"go","send":["unknown"]}""", """{"type":"input","bind":"missing"}""")
        for (invalid in bad) assertTrue(UiStream().read(block(header, invalid), false).single() is UiPiece.Problem)
        assertTrue(runCatching { uiObject("[".repeat(5000)) }.isFailure)
    }

    @Test fun guideAndFallbackProduceTheSameDeclarativeFormat() {
        assertTrue(uiHint(true, "画图").length < 100)
        assertTrue(uiHint(false, "你好").length < 160)
        assertEquals(uiCatalog(), uiHint(false, "数学交互图像"))
        assertTrue(uiHint(true, "交互结果\n{}").contains("patch"))
        val demo = UiStream().read(uiCatalog(), false).filterIsInstance<UiSurface>().single()
        assertEquals(listOf("plot", "slider", "button"), demo.nodes.map { it.type })
    }
}
