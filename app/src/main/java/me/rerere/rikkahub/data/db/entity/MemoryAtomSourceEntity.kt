package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/**
 * Provenance edge only. MemoryAtom remains the sole fact body; this table stores zero or more
 * stable source references without duplicating atom content.
 */
@Entity(
    tableName = "memory_atom_source",
    primaryKeys = ["atom_id", "source_kind", "source_ref"],
    foreignKeys = [
        ForeignKey(
            entity = MemoryAtomEntity::class,
            parentColumns = ["id"],
            childColumns = ["atom_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["atom_id"]),
        Index(value = ["source_kind", "source_ref"]),
    ],
)
data class MemoryAtomSourceEntity(
    @ColumnInfo("atom_id")
    val atomId: String,
    @ColumnInfo("source_kind")
    val sourceKind: String,
    @ColumnInfo("source_ref")
    val sourceRef: String,
    @ColumnInfo("created_at")
    val createdAt: Long,
)
