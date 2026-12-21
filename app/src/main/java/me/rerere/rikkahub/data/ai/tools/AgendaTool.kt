package me.rerere.rikkahub.data.ai.tools

import java.time.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.repository.*

internal fun agendaTool(actor:String, db:AppDatabase, scheduler:RecoverySchedulerRepository, home:DaddyHomeRepository) = Tool(
    name="infoset_agenda",
    description="内部日历，独立于设备系统日历。list 可传 day，create/edit 用 title、dateTime (YYYY-MM-DDTHH:mm)、zone、details、allDay、repeatDays、remindMinutes（-1 取消）。edit/delete 传 id。scope 默认 self，user 需另行授权。",
    needsApproval={true},
    parameters={InputSchema.Obj(buildJsonObject {
        for(k in listOf("scope","action","id","dateTime","day","zone","title","details"))
            put(k,buildJsonObject { put("type","string") })
        put("allDay",buildJsonObject {put("type","boolean")})
        for(k in listOf("repeatDays","remindMinutes")) put(k,buildJsonObject {put("type","integer")})
    },listOf("action"))},
    execute={ raw ->
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.ACTIVITY_JOURNAL_WRITE)
        fun arg(k:String)=raw.jsonObject[k]?.jsonPrimitive?.contentOrNull
        val owner=when(arg("scope") ?: "self") {
            "self" -> actor
            "user" -> { home.requireCapability(DaddyCapability.TASK_USER_MANAGE); INFOSET_USER_ACTOR_ID }
            else -> error("scope")
        }
        val dao=db.lifeDao()
        val action=arg("action")
        val result=when(action) {
            "list" -> {
                val day=arg("day")?.let(LocalDate::parse)
                buildJsonArray {
                    dao.events(listOf(owner)).first().filter { day==null || appears(it.localStart().toLocalDate(),day,it.repeatDays) }
                        .take(100).forEach { e -> add(buildJsonObject {
                            put("id",e.id);put("title",e.title);put("details",e.details)
                            put("dateTime",e.localStart().toLocalDateTime().toString());put("zone",e.originalTimeZoneId)
                            put("repeatDays",e.repeatDays);put("allDay",e.allDay);put("remindMinutes",e.remindMinutes ?: -1)
                        }) }
                }.toString()
            }
            "create","edit" -> {
                val old=if(action=="edit") requireNotNull(dao.event(requireNotNull(arg("id")))).also {check(it.owner==owner)} else null
                db.saveEvent(owner,old?.id,requireNotNull(arg("title") ?: old?.title),arg("details") ?: old?.details.orEmpty(),
                    requireNotNull(arg("dateTime")?.let(LocalDateTime::parse) ?: old?.localStart()?.toLocalDateTime()),
                    arg("zone")?.let(ZoneId::of) ?: ZoneId.systemDefault(),
                    arg("allDay")?.toBooleanStrict() ?: old?.allDay ?: false,
                    arg("repeatDays")?.toInt() ?: old?.repeatDays ?: 0,
                    (arg("remindMinutes")?.toInt() ?: old?.remindMinutes)?.takeUnless { it == -1 })
            }
            "delete" -> {check(dao.remove(requireNotNull(arg("id")),owner)==1); "已删除"}
            else -> error("action")
        }
        if(action!="list") scheduler.reconcile(RecoveryReconcileReason.APP_START)
        home.recordInstantActivity(ActivityCategory.WORK,if(action=="list") "查看日历" else "更新日程",executionSource="infoset_agenda")
        listOf(UIMessagePart.Text(result))
    }
)
