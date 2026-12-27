package me.rerere.rikkahub.data.repository

import java.io.File
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

@Serializable
internal data class AtomRevision(val atom: MemoryAtom, val sources: Set<Pair<String, String>>, val scope: String = "library")

@Serializable
internal data class AtomEditSnapshot(
    val before: AtomRevision,
    val after: AtomRevision,
    val recycle: AtomRecycleProof? = null,
)

@Serializable
internal data class AtomRecycleProof(
    val owner: String,
    val sources: Map<String, String>,
    val memberships: List<me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity>,
    val activeHomes: Set<String>,
)

internal class AtomSnapshotStore(directory: File) :
    EncryptedSnapshotStore<AtomEditSnapshot>(directory, AtomEditSnapshot.serializer())
