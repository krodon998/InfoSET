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
    description="内部日历，独立于设备系统日历。list 可传 day，create/edit 用 title、dateTime (YYYY-MM-DDTHH:mm)、zone、details、allDay、repeatDays、remindMinutes（-1 取消）。edit/delete 传 id。complete/reopen 传 id 和 day，重复日程完成本次后进入下次。color 传 swatch 0..4，set_notice 传 dateTime、noticeDays(0 仅一次，1 每天，7 每周)、alarmTone(bool)，clear_notice 关闭。后三种操作传 id 和 kind=event/task。scope 默认 self，user 需另行授权。",
    needsApproval={true},
    parameters={InputSchema.Obj(buildJsonObject {
        for(k in listOf("scope","action","id","dateTime","day","zone","title","details","kind"))
            put(k,buildJsonObject { put("type","string") })
        put("allDay",buildJsonObject {put("type","boolean")})
        put("alarmTone",buildJsonObject {put("type","boolean")})
        for(k in listOf("repeatDays","remindMinutes","noticeDays","swatch")) put(k,buildJsonObject {put("type","integer")})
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
                            put("completed",(day ?: e.localStart().toLocalDate()).toString() in e.finishedDays())
                            put("swatch",e.swatch ?: -1)
                            e.notice()?.let { put("noticeAt",it.at); put("noticeDays",it.days); put("alarmTone",it.alarm) }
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
                    (arg("remindMinutes")?.toInt() ?: old?.remindMinutes)?.takeUnless { it == -1 }, changeReminder = "remindMinutes" in raw.jsonObject, viaAssistant = true)
            }
            "complete", "reopen" -> {
                val id = requireNotNull(arg("id"))
                require(arg("kind") != "task")
                db.updateAgenda(false, owner, id, occurrence = LocalDate.parse(requireNotNull(arg("day"))), done = action == "complete")
                id
            }
            "color", "set_notice", "clear_notice" -> {
                val id = requireNotNull(arg("id"))
                val task = when (arg("kind") ?: "event") {
                    "task" -> true
                    "event" -> false
                    else -> error("kind")
                }
                val zone = if (task) requireNotNull(db.taskDao().owned(owner, id)).creationZone?.let(ZoneId::of)
                    ?: ZoneId.systemDefault() else requireNotNull(dao.event(id)).also { check(it.owner == owner) }.localStart().zone
                val notice = if (action == "set_notice") {
                    localNotice(LocalDateTime.parse(requireNotNull(arg("dateTime"))), zone,
                        arg("noticeDays")?.toInt() ?: 0, arg("alarmTone")?.toBooleanStrict() ?: false)
                        .also { require(it.at > System.currentTimeMillis()) }
                } else null
                db.updateAgenda(task, owner, id, color = if (action == "color") requireNotNull(arg("swatch")).toInt() else null,
                    changeNotice = action != "color", notice = notice, zone = zone)
                id
            }
            "delete" -> {check(dao.remove(requireNotNull(arg("id")),owner)==1); "已删除"}
            else -> error("action")
        }
        if(action!="list") scheduler.reconcile(RecoveryReconcileReason.APP_START)
        home.recordInstantActivity(ActivityCategory.WORK,if(action=="list") "查看日历" else "更新日程",executionSource="infoset_agenda")
        listOf(UIMessagePart.Text(result))
    }
)
