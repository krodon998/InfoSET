package me.rerere.rikkahub.data.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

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
)
