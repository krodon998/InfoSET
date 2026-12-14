package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.db.dao.DynamicPostDAO
import me.rerere.rikkahub.data.db.dao.MailboxLetterDAO
import me.rerere.rikkahub.data.db.dao.ReadingDAO
import me.rerere.rikkahub.data.db.dao.SourceMigrationDAO
import me.rerere.rikkahub.data.db.entity.DynamicPostStatuses

object InfoSetObjectTypes {
    const val TODO_APP = "infoset.todo"
    const val TASK = "task"
    const val NOW_APP = "infoset.now"
    const val NOW_POST = "post"
    const val MAILBOX_APP = "infoset.mailbox"
    const val MAILBOX_LETTER = "letter"
    const val SOURCE_APP = "infoset.source"
    const val SOURCE_DOCUMENT = "document"
    const val READING_APP = "infoset.reading"
    const val READING_ITEM = "item"
}

class DynamicPostObjectResolver(
    private val dao: DynamicPostDAO,
) : ObjectSourceResolver {
    override val sourceAppId = InfoSetObjectTypes.NOW_APP
    override val objectType = InfoSetObjectTypes.NOW_POST

    override suspend fun resolve(ref: ObjectRef, requestingActorId: String): ObjectResolution? {
        val post = dao.getPost(ref.objectId) ?: return null
        if (post.deletedAt != null || post.status == DynamicPostStatuses.DELETED) {
            return ObjectResolution(ref, ObjectAvailability.DELETED, "动态已删除", summary = null, updatedAt = post.updatedAt)
        }
        if (
            requestingActorId != INFOSET_USER_ACTOR_ID &&
            requestingActorId != post.authorId &&
            post.status != DynamicPostStatuses.PUBLISHED
        ) {
            return ObjectResolution(ref, ObjectAvailability.RESTRICTED, "暂不可访问", updatedAt = post.updatedAt)
        }
        return ObjectResolution(
            ref = ref,
            availability = ObjectAvailability.AVAILABLE,
            title = "${post.authorLabel}的此刻",
            summary = post.body,
            updatedAt = post.updatedAt,
        )
    }
}

class MailboxLetterObjectResolver(
    private val dao: MailboxLetterDAO,
) : ObjectSourceResolver {
    override val sourceAppId = InfoSetObjectTypes.MAILBOX_APP
    override val objectType = InfoSetObjectTypes.MAILBOX_LETTER

    override suspend fun resolve(ref: ObjectRef, requestingActorId: String): ObjectResolution? {
        val availability = dao.getReferenceAvailability(ref.objectId) ?: return null
        val now = System.currentTimeMillis()
        if (requestingActorId != INFOSET_USER_ACTOR_ID || availability.unlockAt > now) {
            return ObjectResolution(ref, ObjectAvailability.RESTRICTED, "暂不可访问")
        }
        val letter = dao.getOpened(ref.objectId, now) ?: return ObjectResolution(ref, ObjectAvailability.RESTRICTED, "暂不可访问")
        return ObjectResolution(
            ref = ref,
            availability = ObjectAvailability.AVAILABLE,
            title = letter.title,
            summary = letter.summary,
            updatedAt = letter.openedAt ?: letter.unlockAt,
        )
    }
}

class TaskObjectResolver(private val dao: me.rerere.rikkahub.data.db.dao.TaskDAO) : ObjectSourceResolver {
    override val sourceAppId = InfoSetObjectTypes.TODO_APP
    override val objectType = InfoSetObjectTypes.TASK

    override suspend fun resolve(ref: ObjectRef, requestingActorId: String): ObjectResolution? {
        val task = dao.owned(requestingActorId, ref.objectId) ?: return null
        return when {
            task.deletedAt != null -> ObjectResolution(ref, ObjectAvailability.DELETED, "已删除")
            task.archivedAt != null -> ObjectResolution(ref, ObjectAvailability.RESTRICTED, "暂不可访问")
            else -> ObjectResolution(ref, ObjectAvailability.AVAILABLE, task.title,
                if (task.completedAt == null) "未完成" else "已完成")
        }
    }
}


class SourceDocumentObjectResolver(
    private val dao: SourceMigrationDAO,
) : ObjectSourceResolver {
    override val sourceAppId = InfoSetObjectTypes.SOURCE_APP
    override val objectType = InfoSetObjectTypes.SOURCE_DOCUMENT

    override suspend fun resolve(ref: ObjectRef, requestingActorId: String): ObjectResolution? {
        val row = dao.getObject(ref.objectId) ?: return null
        if (row.documentVersion <= 0) {
            return ObjectResolution(
                ref = ref,
                availability = ObjectAvailability.UNRESTORED,
                title = row.currentPath.substringAfterLast('/'),
                summary = "来源已登记，尚未迁入",
                updatedAt = row.updatedAt,
            )
        }
        return ObjectResolution(
            ref = ref,
            availability = ObjectAvailability.AVAILABLE,
            title = row.currentPath.substringAfterLast('/'),
            summary = "已迁入 v" + row.documentVersion + " · 来源状态 " + row.state,
            updatedAt = row.updatedAt,
        )
    }
}


class ReadingItemObjectResolver(
    private val dao: ReadingDAO,
) : ObjectSourceResolver {
    override val sourceAppId = InfoSetObjectTypes.READING_APP
    override val objectType = InfoSetObjectTypes.READING_ITEM

    override suspend fun resolve(ref: ObjectRef, requestingActorId: String): ObjectResolution? {
        val item = dao.getItem(ref.objectId) ?: return null
        return ObjectResolution(
            ref = ref,
            availability = ObjectAvailability.AVAILABLE,
            title = item.title,
            summary = buildString {
                item.author?.let { append(it); append(" · ") }
                append(item.sourceKind.uppercase())
                append(" · v")
                append(item.documentVersion)
            },
            updatedAt = item.updatedAt,
        )
    }
}
