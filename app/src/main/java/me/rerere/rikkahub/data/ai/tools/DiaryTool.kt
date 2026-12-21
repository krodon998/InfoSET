package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import me.rerere.ai.core.Tool
import me.rerere.ai.core.InputSchema
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.db.dao.LifeDAO
import me.rerere.rikkahub.data.repository.*

internal fun diaryTool(actor: String, dao: LifeDAO, home: DaddyHomeRepository) = Tool(
    name="infoset_diary",
    description="普通日记，隐可读。仅处理自己普通日记。list 可用 day、query，append 写今天，edit 需今天的 segmentId。私密记录只用私库。",
    needsApproval={ true },
    parameters={ InputSchema.Obj(buildJsonObject {
        for(k in listOf("action","day","query","body","segmentId")) put(k,buildJsonObject { put("type","string") })
    },listOf("action")) },
    execute={ raw ->
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.ACTIVITY_JOURNAL_WRITE)
        fun arg(k:String)=raw.jsonObject[k]?.jsonPrimitive?.contentOrNull
        val action=arg("action")
        val result=when(action) {
            "list" -> buildJsonArray {
                dao.journal(listOf(actor)).first().filter {
                    it.day.startsWith(arg("day").orEmpty()) && it.body.contains(arg("query").orEmpty(),true)
                }.take(24).forEach { row -> add(buildJsonObject {
                    put("segmentId",row.id); put("day",row.day); put("body",row.body.take(3000))
                }) }
            }.toString()
            "append","edit" -> dao.writeToday(actor,requireNotNull(arg("body")),
                if(action=="edit") requireNotNull(arg("segmentId")) else null)
            else -> error("Unknown diary action")
        }
        home.recordInstantActivity(ActivityCategory.WORK,if(action=="list") "翻阅日记" else "写日记",
            executionSource="infoset_diary")
        listOf(UIMessagePart.Text(result))
    }
)
