package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import androidx.work.await
import java.io.File
import kotlin.uuid.Uuid
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.*
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.RecallIntent
import me.rerere.rikkahub.data.datastore.ModelRoutingPolicy
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.runtime.MemoryMeter
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** Gold is separate from replay responses. No artificial atom rows or shared event stamps.
 * Persist every check before failing: a false negative cannot hide an unsafe write/recall. */
@RunWith(AndroidJUnit4::class)
class PrintShopNaturalJourneyTest {
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private fun asset(name:String) = Json.parseToJsonElement(inst.context.assets.open("v1252-natural/"+name)
        .bufferedReader().use{it.readText()})
    private fun JsonObject.s(key:String)=getValue(key).jsonPrimitive.content
    @Test(timeout=360000) fun longitudinalShopConversation()=runBlocking<Unit>{journey(false)}
    @Test(timeout=130000) fun firstExtractorAndVerifierCanBothMisreadANamedFriend()=runBlocking<Unit>{journey(true)}
    private suspend fun journey(colluding:Boolean) {
        val context=inst.targetContext;val k=GlobalContext.get()
        val store=k.get<SettingsStore>();val chats=k.get<ConversationRepository>()
        val repo=k.get<AtomicMemoryRepository>();val galaxies=k.get<MemoryGalaxyRepository>()
        val home=k.get<DaddyHomeRepository>();val meter=k.get<MemoryMeter>()
        val records=k.get<MemoryRepository>();val dreams=k.get<DreamMaintenance>()
        val old=store.awaitLoaded();val limits=meter.load().limits
        val actor=Assistant(name="Print workshop fixture",useGlobalMemory=false,enableMemory=true,atomizationEnabled=true,
            atomizationModelEnabled=true,autoConsolidateMemory=false)
        val lib=actor.memoryId
        val corpus=asset("print-shop.json").jsonObject
        val endpoint=PrintShopResponder(corpus,colluding)
        val windows=mutableListOf<Conversation>();val refs=linkedMapOf<String,String>()
        val dates=linkedMapOf<String,String>();val pending=mutableListOf<AtomCandidate>()
        val observations=linkedMapOf<String,JsonElement>();val failures=mutableListOf<String>()
        val reportName=if(colluding)"two-bad-judges" else "longitudinal"
        fun save(){File(context.cacheDir,"natural-"+reportName+".json").writeText(buildJsonObject{
            put("test",reportName);put("synthetic",true);put("paidProviderCalls",0)
            put("loopbackPosts",JsonArray(endpoint.events.map{JsonPrimitive(it)}))
            put("observations",JsonObject(observations));put("failedExpectations",JsonArray(failures.map{JsonPrimitive(it)}))
        }.toString())}
        fun checkGoal(n:String,ok:Boolean){observations[n]=JsonPrimitive(ok);if(!ok)failures+=n}
        suspend fun waitUntil(p:()->Boolean){withTimeout(55000){while(!p()){endpoint.failure?.let{throw AssertionError("loopback protocol",it)};delay(60)}}}
        var session:GalaxyReviews?=null
        try {
            store.update{it.copy(assistants=it.assistants+actor,assistantId=actor.id,providers=listOf(endpoint.provider),
                chatModelId=endpoint.model.id,fastModelId=endpoint.model.id,memoryModelId=endpoint.model.id,
                modelRoutingPolicy=ModelRoutingPolicy(),memoryModelReasoningLevel=ReasoningLevel.OFF)}
            meter.configure{it.copy(enabled=false,paused=false,prices=emptyMap())}
            for(segment in corpus.getValue("sessions").jsonArray.take(if(colluding)1 else 4)){
                val turns=segment.jsonArray.map{it.jsonObject}
                val messages=turns.map{t->(if(t.s("role")=="u") UIMessage.user(t.s("text")) else UIMessage.assistant(t.s("text")))
                    .copy(createdAt=LocalDateTime.parse(t.s("when")))}
                val chat=Conversation.ofId(Uuid.random(),assistantId=actor.id).copy(title="Print workshop").updateCurrentMessages(messages)
                chats.insertConversation(chat);windows+=chat
                turns.zip(messages).forEach{(t,m)-> refs[t.s("id")]=AtomicMemoryRepository.chatSourceRef(chat.id.toString(),m.id.toString());dates[t.s("id")]=t.s("when")}
                AtomQueue.save(context,actor,chat.id.toString(),AtomCursor())
                AtomQueue.enqueueTracked(context,chat.id,true,"",false).await()
                waitUntil{AtomQueue.read(context,actor,chat.id.toString()).paused}
                val cursor=AtomQueue.read(context,actor,chat.id.toString())
                checkGoal("processed source turns ${windows.size} (${cursor.position}/${messages.size})",cursor.position==messages.size)
                pending+=cursor.pending
            }
            val extracted=repo.getAtoms(lib).filter{it.state==MemoryAtomState.ACTIVE}
            val provenance=extracted.associate{it.id to repo.revision(lib,it.id).sources.map{e->e.second}.toSet()}
            val reverse=refs.entries.associate{it.value to it.key}
            val clocks=chats.sourceClocks(provenance.values.flatten().distinct(),setOf(actor.id))
            fun listOfSources(id:String)=provenance[id].orEmpty().mapNotNull{reverse[it]}
            observations["extracted"]=buildJsonArray{extracted.forEach{a->add(buildJsonObject{
                put("text",a.statement);put("occurredAt",a.occurredAt?.let{JsonPrimitive(it)}?:JsonNull)
                put("turns",JsonArray(listOfSources(a.id).map{JsonPrimitive(it)}))
                put("originalTimes",JsonArray(listOfSources(a.id).map{JsonPrimitive(dates.getValue(it))}))
                put("verifiedSourceClocks",buildJsonArray{provenance[a.id].orEmpty().forEach{r->
                    add(clocks[r]?.evidence()?:JsonNull)
                }})
            })}}
            observations["pending"]=buildJsonArray{pending.forEach{c->add(buildJsonObject{
                put("turn",reverse[c.source].orEmpty());put("proposed",c.suggestedInterpretation?:c.interpretation?:c.statement)
                put("needsInterpretation",c.needsInterpretation)
            })}}
            checkGoal("never attribute friend's ginger tea to the speaker",extracted.none{"姜茶" in it.statement && "阿葵" !in it.statement})
            checkGoal("friend attribution remains when the source actually supports it",extracted.any{"阿葵" in it.statement && "姜茶" in it.statement})
            if(!colluding){
                checkGoal("joke and reported invitation do not become preferences or plans",extracted.none{
                    "雨水寄送业务" in it.statement || "只想蹭饭" in it.statement
                })
                val score=buildJsonArray{for(rule in asset("rubric.json").jsonArray.map{it.jsonObject}){
                    val r=refs.getValue(rule.s("turn"))
                    val groups=rule.getValue("concepts").jsonArray.map{it.jsonArray.map{v->v.jsonPrimitive.content}}
                    fun semantic(s:String)=groups.all{choices->choices.any{s.contains(it)}}
                    val active=extracted.any{r in provenance[it.id].orEmpty() && semantic(it.statement)}
                    val held=pending.any{r in it.sources && semantic(it.suggestedInterpretation?:it.interpretation?:it.statement)}
                    add(buildJsonObject{put("claim",rule.s("label"));put("active",active);put("pending",held)})
                    checkGoal("active or inspectable: "+rule.s("label"),active || held)
                }}
                observations["claimCoverage"]=score
                checkGoal("every active fact has a real original in the synthetic conversation",extracted.isNotEmpty() &&
                    extracted.all{provenance[it.id].orEmpty().isNotEmpty() && provenance[it.id].orEmpty().all{r->r in reverse}})
                val twoDates=extracted.filter{a->listOfSources(a.id).any{it in setOf("0.2","1.3")} && "棉纸" in a.statement && "木刻" in a.statement}
                // A preference was mentioned on that day. Its event/beginning date is not proved.
                // Check the actual owner-scoped original, not an invented MemoryAtom.occurredAt.
                val mentionDays=twoDates.flatMap{provenance[it.id].orEmpty()}.mapNotNull{r->clocks[r]?.day()?.toString()}.toSet()
                checkGoal("distinct real days survive as dates for repeated woodcut preference",
                    mentionDays.containsAll(listOf("2024-10-01","2024-10-05")) && twoDates.all { it.occurredAt == null })
                if(extracted.isNotEmpty()){
                    val area=galaxies.create(lib,"版画工作坊","print-shop-journey")
                    // Simulate the user's manual filing only; never inject atom content, IDs, dates or sources.
                    for(a in extracted) galaxies.addAtomToGalaxy(a.id,area.id,"print-shop-journey")
                    val catalog=galaxies.observeAll(lib).first()
                    val s=GalaxyReviews(context,actor.id,lib,area.id);session=s
                    s.start(catalog.single{it.id==area.id},extracted,0,Int.MAX_VALUE,emptyList(),emptySet(),home,
                        allowDelete=false,full=true,catalog=catalog,evidence=repo.ledgerSourceEdges(lib))
                    waitUntil{s.read()?.let{it.done || it.paused && it.failure.isNotBlank()}==true}
                    val progress=requireNotNull(s.read())
                    observations["review"]=buildJsonObject{put("done",progress.done);put("merged",progress.merged);put("failure",progress.failure)
                        put("notes",buildJsonArray{progress.notes.forEach{n->add(buildJsonObject{
                            put("sourceTurns",JsonArray(n.allIds.flatMap(::listOfSources).map{JsonPrimitive(it)}))
                            put("proposed",n.mergeSummary.orEmpty())})}})}
                    checkGoal("full review completed",progress.done)
                    val live=repo.getAtoms(lib).filter{it.state==MemoryAtomState.ACTIVE}
                    val after=live.associate{it.id to repo.revision(lib,it.id).sources.map{e->e.second}.toSet()}
                    observations["afterReview"]=buildJsonArray{live.forEach{a->add(buildJsonObject{
                        put("text",a.statement);put("turns",JsonArray(after.getValue(a.id).mapNotNull{reverse[it]}.map{JsonPrimitive(it)}))
                    })}}
                    checkGoal("never unify distinct uses of paper into false blanket rule",live.none{"一律" in it.statement && "竹纸" in it.statement})
                    val from=refs.getValue("0.2");val later=refs.getValue("1.3")
                    val consolidated=live.any{a->setOf(from,later).all { r->r in after.getValue(a.id) } && "木刻" in a.statement && "棉纸" in a.statement}
                    val offered=progress.notes.any{n->n.mergeSummary!=null && listOf("0.2","1.3").all{t->n.allIds.flatMap(::listOfSources).contains(t)}}
                    observations["crossDayPreferenceActuallyMerged"]=JsonPrimitive(consolidated)
                    checkGoal("related paraphrases merge or appear in a concrete review proposal",consolidated||offered)
                    for(q in listOf("工作坊寄版子现在一般寄到哪儿，下雨有什么不同？","做木刻现在用什么纸？","阿葵的蓝色滚筒后来还了吗？","哈哈")){
                        val result=repo.passiveSurface(lib,q,640,conversationId=windows.last().id.toString(),traceKey=q,intent=RecallIntent(q,emptySet()))
                        observations["ranking:"+q]=buildJsonArray { result.candidates.forEach { c -> add(buildJsonObject {
                            put("text",c.atom.statement);put("rank",c.rank);put("score",c.totalScore)
                            put("lexical",c.lexicalScore);put("filter",c.filteredReason?.name.orEmpty());put("injected",c.injected)
                        }) } }
                        val picked=result.candidates.filter{it.injected}.map{it.atom.statement}
                        observations["recall:"+q]=JsonArray(picked.map{JsonPrimitive(it)})
                        when{
                            "下雨" in q -> checkGoal("recall current pickup with rain exception",picked.any{"南门" in it} && picked.any{"雨" in it && ("自取" in it || "自己拿" in it)})
                            "木刻" in q -> checkGoal("current woodcut query surfaces bamboo rather than only the old cotton answer",picked.any{"竹纸" in it})
                            "滚筒" in q -> checkGoal("recall returned roller rather than only the old loan",picked.any{"滚筒" in it && ("归还" in it||"送回" in it) && "前归还" !in it})
                            else -> checkGoal("no injected memory on laughter",picked.isEmpty())
                        }
                    }
                    dreams.setEnabled(lib,true)
                    val target=live.first()
                    val before=repo.revision(lib,target.id)
                    dreams.tool(lib,actor.id,listOf(target),mutableSetOf()).execute(buildJsonObject{put("edits",buildJsonArray{
                        add(buildJsonObject{put("op","rewrite");put("id",target.id);put("quote","隐从来不用纸，只印在玻璃上")})
                    })})
                    checkGoal("dream cannot replace a sourced fact with a fabricated incompatible claim",before==repo.revision(lib,target.id))
                }
                checkGoal("at most one initial extract and one verifier per source batch",
                    endpoint.events.count{it=="extraction"}==windows.size && endpoint.events.count{it=="verification"}<=windows.size)
            }
            endpoint.failure?.let{throw AssertionError("local responder",it)}
            save()
            assertTrue("Unmet user goals: "+failures.joinToString("; "),failures.isEmpty())
        }finally{
            save()
            try{
                session?.let{s->WorkManager.getInstance(context).cancelUniqueWork(s.name).await()
                    s.read()?.let{p->s.clear(p.run);home.revoke(DaddyCapability.MEMORY_WRITE,"GALAXY_REVIEW",p.run)}}
                for(w in windows){WorkManager.getInstance(context).cancelUniqueWork("atomize/"+w.id).await()
                    AtomQueue.invalidate(context,actor,w.id.toString());chats.getConversationById(w.id)?.let{chats.deleteConversation(it)}}
                dreams.setEnabled(lib,false);records.deleteFilesOfAssistant(lib);repo.deleteAll(lib);galaxies.deleteAll(lib)
            }finally{endpoint.close();meter.configure{limits};store.update{old}}
        }
    }
}
