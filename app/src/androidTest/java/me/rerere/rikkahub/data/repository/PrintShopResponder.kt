package me.rerere.rikkahub.data.repository

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlinx.serialization.json.*
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting

/** Only the network boundary is replaced. Original turns, replies and gold are separate. */
internal class PrintShopResponder(val corpus: JsonObject, val colluding: Boolean = false) : AutoCloseable {
    private val socket = ServerSocket(0,8,InetAddress.getByName("127.0.0.1"))
    val model = Model(modelId="print-shop-fixture", contextLength=131072,maxOutputTokens=16384)
    val provider = ProviderSetting.OpenAI(name="localhost print shop",models=listOf(model),
        baseUrl="http://127.0.0.1:${socket.localPort}/v1",apiKey="synthetic-fixture")
    val events = CopyOnWriteArrayList<String>()
    @Volatile var failure: Throwable? = null
    private val offers = corpus.getValue("replies").jsonArray.map { it.jsonObject }
    private val originals = corpus.getValue("sessions").jsonArray.flatMap { it.jsonArray }.map { it.jsonObject }
    private fun JsonObject.s(k:String) = getValue(k).jsonPrimitive.content
    private fun reply(p:JsonObject): JsonObject = when {
        "messages" in p -> {
            events += "extraction"
            buildJsonObject {
                put("summary","印坊和日常杂事。")
                put("quotes",buildJsonArray {
                    for (line in p.getValue("messages").jsonArray.map { it.jsonObject }) {
                        val n=line.getValue("n").jsonPrimitive.int
                        if(n<0) continue
                        val turn=originals.single { it.s("text")==line.s("text") }
                        for (o in offers.filter { it.s("turn")==turn.s("id") }) add(buildJsonObject {
                            put("n",n); put("quote",o.getValue("quote")); put("interpretation",o.getValue("fact"))
                            put("topic",o.getValue("topic")); put("confidence",0.99)
                        })
                    }
                })
            }
        }
        "checks" in p -> {
            events += "verification"
            buildJsonObject { put("checks",buildJsonArray {
                for(c in p.getValue("checks").jsonArray.map { it.jsonObject }) {
                    val o=offers.single { it.s("fact")==c.s("interpretation") }
                    val flaw=o["flaw"]?.jsonPrimitive?.content
                    val ok=flaw==null || colluding && flaw=="wrong-person"
                    add(buildJsonObject {
                        put("id",c.getValue("id")); put("supported",ok); put("subject",ok)
                        for(key in listOf("polarity","time","conditions","independent")) put(key,true)
                    })
                }
            }) }
        }
        "stars" in p -> {
            events += "review"
            val stars=p.getValue("stars").jsonArray.map { it.jsonObject }
            val used=mutableSetOf<Int>()
            buildJsonObject {
                put("changes",buildJsonArray {
                    fun proposal(a:(String)->Boolean,b:(String)->Boolean,summary:String,kind:String){
                        val x=stars.firstOrNull{it.getValue("n").jsonPrimitive.int !in used && a(it.s("text"))}?:return
                        val y=stars.firstOrNull{it.getValue("n").jsonPrimitive.int !in used && it!=x && b(it.s("text"))}?:return
                        val i=x.getValue("n").jsonPrimitive.int; val j=y.getValue("n").jsonPrimitive.int
                        used+=i;used+=j
                        add(buildJsonObject { put("n",i);put("synthesize",buildJsonObject {
                            put("members",buildJsonArray{add(j)});put("text",summary);put("kind",kind)
                        }) })
                    }
                    proposal({ "补" in it && "棉纸" in it },{ "木刻" in it && "偏爱棉纸" in it },
                        "隐做木刻版画偏爱棉纸，补纸也会选棉纸","theme")
                    proposal({ "暂放北门" in it },{ "改为南门" in it },
                        "工作坊的版子以前放在北门值班室，现在改寄南门书店","evolution")
                    // A plausible bad topic-only shortcut: do not merge separate substrates and uses.
                    proposal({ "内页" in it && "薄棉纸" in it },{ "改用竹纸" in it },
                        "隐一律用竹纸做木刻和内页","theme")
                })
                put("kept",buildJsonArray { for(s in stars) if(s.getValue("n").jsonPrimitive.int !in used)
                    add(buildJsonObject {put("n",s.getValue("n"));put("reason","independent")}) })
                put("ledger",JsonArray(emptyList()))
            }
        }
        "entries" in p -> {
            events += "ledger"
            buildJsonObject {put("keep",buildJsonArray {p.getValue("entries").jsonArray.take(4).forEach {add(it.jsonObject.getValue("n"))}})}
        }
        else -> error("unexpected request keys: ${p.keys}")
    }
    private fun line(i:BufferedInputStream)=buildString{while(true){val c=i.read();require(c>=0);if(c==10)break;if(c!=13)append(c.toChar())}}
    private val server=thread(isDaemon=true){try{
        while(!socket.isClosed)socket.accept().use{conn->
            conn.soTimeout=12000
            val i=conn.getInputStream().buffered()
            check(line(i).startsWith("POST /v1/chat/completions "))
            val headers=generateSequence{line(i).takeIf(String::isNotEmpty)}.associate{it.substringBefore(':').lowercase() to it.substringAfter(':').trim()}
            val data=ByteArray(headers.getValue("content-length").toInt());DataInputStream(i).readFully(data)
            val msg=Json.parseToJsonElement(data.decodeToString()).jsonObject.getValue("messages").jsonArray.last().jsonObject.getValue("content")
            val raw=if(msg is JsonPrimitive) msg.content else msg.jsonArray.first().jsonObject.s("text")
            val ans=reply(Json.parseToJsonElement(raw).jsonObject).toString()
            val body="""{"id":"fixture","model":"print-shop-fixture","choices":[{"message":{"role":"assistant","content":${JsonPrimitive(ans)}},"finish_reason":"stop"}],"usage":{"prompt_tokens":300,"completion_tokens":100,"total_tokens":400}}""".toByteArray()
            conn.getOutputStream().apply {write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray());write(body);flush()}
        }
    }catch(t:Throwable){if(!socket.isClosed)failure=t}}
    override fun close(){socket.close();server.join(1500)}
}
