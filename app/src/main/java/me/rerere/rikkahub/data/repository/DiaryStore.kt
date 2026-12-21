package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.db.dao.LifeDAO
import me.rerere.rikkahub.data.db.entity.DiarySegment
import java.time.LocalDate
import java.util.UUID

internal suspend fun LifeDAO.writeToday(author: String, text: String, segment: String? = null): String {
    val now = System.currentTimeMillis()
    val today = LocalDate.now().toString()
    val body = diaryText(text)
    val id = segment ?: UUID.randomUUID().toString()
    if (segment == null) append(DiarySegment(id,author,today,now,now,body))
    else check(revise(id,author,today,body,now)==1) { "只能修改自己当天的段落" }
    return id
}

internal class DiaryResolver(private val dao: LifeDAO) : ObjectSourceResolver {
    override val sourceAppId = "infoset.diary"
    override val objectType = "segment"
    override suspend fun resolve(ref: ObjectRef, requestingActorId: String): ObjectResolution? {
        val row = dao.segment(ref.objectId) ?: return null
        if (requestingActorId != INFOSET_USER_ACTOR_ID && row.author != requestingActorId) return null
        return ObjectResolution(ref,ObjectAvailability.AVAILABLE,row.day+" · 日记",row.body.take(64))
    }
}

internal class EventResolver(private val dao: LifeDAO) : ObjectSourceResolver {
    override val sourceAppId = "infoset.calendar"
    override val objectType = "event"
    override suspend fun resolve(ref: ObjectRef, requestingActorId: String): ObjectResolution? {
        val row = dao.event(ref.objectId) ?: return null
        if (row.owner != requestingActorId && requestingActorId != INFOSET_USER_ACTOR_ID) return null
        return ObjectResolution(ref,ObjectAvailability.AVAILABLE,row.title,row.details.take(64))
    }
}
