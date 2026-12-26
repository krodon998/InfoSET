package me.rerere.rikkahub.data.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@kotlinx.serialization.Serializable
@Entity(tableName = "todo_task", indices = [Index("ownerId", "createdAt")])
data class TaskEntity(
    @PrimaryKey val id: String,
    val ownerId: String,
    val title: String,
    val createdAt: Long,
    val completedAt: Long? = null,
    val completedBy: String? = null,
    val creationZone: String? = null,
    val scheduledFor: String? = null,
    val dueAt: Long? = null,
    val parentTaskId: String? = null,
    val archivedAt: Long? = null,
    val deletedAt: Long? = null,
    val details: String? = null,
    val repeatDays: Int? = null,
    val remindMinutes: Int? = null,
    val reminderId: String? = null,
    val swatch: Int? = null,
    val noticeAt: Long? = null,
    val noticeDays: Int? = null,
    val alarmTone: Boolean? = null,
)

@Entity(tableName = "todo_transition", indices = [Index("taskId")])
data class TaskTransition(
    @PrimaryKey(autoGenerate = true) val sequence: Long = 0,
    val taskId: String,
    val actor: String,
    val timestamp: Long,
    val action: String,
    val source: String,
)
