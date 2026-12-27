package me.rerere.rikkahub.data.repository

import kotlinx.serialization.json.*
import me.rerere.ai.provider.*
import me.rerere.ai.provider.providers.openai.OfficialOpenAITier
import me.rerere.rikkahub.data.db.entity.TaskEntity
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class DiscountWindowReviewTest {
    private val p = ProviderSetting.OpenAI(apiKey="fixture-key",useResponseApi=true)
    private val m = Model(modelId="gpt-6.2-sol",backgroundReviewWindow="8h",pricing=ModelPricing(inputPerMillion=2.0,outputPerMillion=15.0))
    private val task = TaskEntity("task",INFOSET_USER_ACTOR_ID,"取书",100,details="下班后")
    private val j = WindowReview("job",task.ownerId,task.id,task.fixedReviewScheduleStamp(),p.id.toString(),
        m.id.toString(),m.modelId,DiscountWindow.configuration(p,m),DiscountWindow.access(p),"8h",512,0.05,120)
    @Test fun routeIsExplicitAndRevisionBound() {
        assertNull(Model().backgroundReviewWindow)
        assertTrue(DiscountWindow.eligible(p,m))
        assertFalse(DiscountWindow.eligible(p.copy(useResponseApi=false),m))
        assertFalse(DiscountWindow.eligible(p.copy(baseUrl="https://example.invalid/v1"),m))
        assertFalse(DiscountWindow.eligible(p,m.copy(officialProcessingTier=OfficialOpenAITier.FLEX)))
        assertFalse(DiscountWindow.eligible(p,m.copy(modelId="gpt-5.6-sol")))
        assertTrue(DiscountWindow.sourceValid(task,j))
        assertFalse(DiscountWindow.sourceValid(task.copy(title="改了"),j))
        assertFalse(DiscountWindow.sourceValid(task.copy(ownerId="someone"),j))
        assertNotEquals(j.configuration,DiscountWindow.configuration(p,m.copy(backgroundReviewWindow="2h")))
        assertNotEquals(j.access,DiscountWindow.access(p.copy(apiKey="different")))
        assertNull(DiscountWindow.quote(m.copy(pricing=ModelPricing()),"x"))
        assertNull(DiscountWindow.quote(m,"x".repeat(8193)))
        assertTrue(ReviewDispatch.withinBudget(DiscountWindow.quote(m,"fixture")!!,j.approvedUSD))
    }

    @Test fun createRecoverQueryCancelUsesOriginalIdAndNoReplayOrAgentTools() {
        val requests = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request(); requests += req
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .body("""{"id":"resp_fixture","status":"queued"}""".toResponseBody()).build()
        }.build()
        val (code,raw) = WindowWire.call("fixture-key",WindowOp.CREATE,j,DiscountWindow.input(task),client)
        assertEquals(200,code)
        val create = requests.single()
        val bytes=Buffer(); requireNotNull(create.body).writeTo(bytes)
        val wire = Json.parseToJsonElement(bytes.readUtf8()).jsonObject
        assertEquals("default",wire.getValue("service_tier").jsonPrimitive.content)
        assertEquals("8h",wire.getValue("background_options").jsonObject.getValue("completion_window").jsonPrimitive.content)
        assertEquals(JsonPrimitive(false),wire["stream"]); assertEquals(JsonPrimitive(true),wire["background"])
        assertFalse("tools" in wire); assertTrue(requireNotNull(create.body).isOneShot())
        val persisted = DiscountWindow.receipt(j.copy(state="SENDING",remote="resp_fixture"),requireNotNull(raw),true)
        val recovered = Json.decodeFromString(WindowReview.serializer(),Json.encodeToString(WindowReview.serializer(),persisted))
        assertEquals(WindowOp.POLL,DiscountWindow.decision(recovered,true,true))
        WindowWire.call("fixture-key",WindowOp.POLL,recovered,"",client)
        WindowWire.call("fixture-key",DiscountWindow.decision(recovered.copy(cancel=true),true,true),recovered,"",client)
        assertEquals(listOf("POST /v1/responses","GET /v1/responses/resp_fixture","POST /v1/responses/resp_fixture/cancel"),
            requests.map { it.method+" "+it.url.encodedPath })
        assertEquals(WindowOp.UNKNOWN,DiscountWindow.decision(j.copy(state="SENDING"),true,true))
    }

    @Test fun onlyResponseConfirmedEvidenceAndNonRevokedFinalText() {
        val x=j.copy(remote="resp_fixture",state="WAITING")
        val r=Json.parseToJsonElement("""{"id":"resp_fixture","status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"建议"}]}],"usage":{"input_tokens":15,"output_tokens":6}}""").jsonObject
        val done=DiscountWindow.receipt(x,r,true)
        assertEquals("DONE",done.state);assertEquals(15L,done.tokensIn);assertEquals("建议",done.result)
        assertNull(done.verifiedWindow); assertEquals("",DiscountWindow.receipt(x,r,false).result)
        assertEquals(WindowOp.NONE,DiscountWindow.decision(done,true,true))
        assertEquals(WindowOp.CANCEL,DiscountWindow.decision(x,false,true))
        assertEquals(WindowOp.PAUSE,DiscountWindow.decision(x,true,false))
        assertEquals("UNCONFIRMED",DiscountWindow.receipt(x.copy(remote="resp_other"),r,true).state)
    }
}
