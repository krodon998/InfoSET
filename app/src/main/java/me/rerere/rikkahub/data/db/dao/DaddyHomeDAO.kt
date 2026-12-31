package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.ActivityJournalEntity
import me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity
import me.rerere.rikkahub.data.db.entity.ActorCapabilityGrantEntity
import me.rerere.rikkahub.data.db.entity.GitHubRepositoryBindingEntity

@Dao
interface DaddyHomeDAO {
    @Query("""SELECT * FROM actor_audit_event WHERE source_ref = :library AND detail = :owner
        AND actor_id = 'user:self' AND execution_source = 'MEMORY_UNIVERSE_UI'
        AND action = 'memory_atom_delete' AND result = 'SUCCEEDED' ORDER BY occurred_at DESC, id DESC""")
    fun removedAtomReceipts(library: String, owner: String): Flow<List<ActorAuditEventEntity>>

    @Query("""SELECT * FROM actor_audit_event WHERE source_ref = :library AND detail = :owner AND id = :id
        AND actor_id = 'user:self' AND execution_source = 'MEMORY_UNIVERSE_UI'
        AND action = 'memory_atom_delete' AND result = 'SUCCEEDED'""")
    suspend fun removedAtomReceipt(library: String, owner: String, id: String): ActorAuditEventEntity?

    @Query("""SELECT * FROM actor_audit_event WHERE source_ref = :library
        AND actor_id = 'user:self' AND execution_source = 'GALAXY_REMOVAL'
        AND action = 'galaxy_remove' AND result = 'SUCCEEDED' ORDER BY occurred_at DESC, id DESC""")
    fun removedGalaxyReceipts(library: String): Flow<List<ActorAuditEventEntity>>

    @Query("""SELECT * FROM actor_audit_event WHERE source_ref = :library AND id = :id
        AND actor_id = 'user:self' AND execution_source = 'GALAXY_REMOVAL'
        AND action = 'galaxy_remove' AND result = 'SUCCEEDED'""")
    suspend fun removedGalaxyReceipt(library: String, id: String): ActorAuditEventEntity?

    @Query("""SELECT * FROM actor_audit_event WHERE actor_id = :actor AND source_ref = :library
        AND execution_source = 'DREAM' ORDER BY occurred_at DESC, id DESC LIMIT 100""")
    fun dreamReceipts(library: String, actor: String): Flow<List<ActorAuditEventEntity>>

    @Query("""SELECT * FROM actor_audit_event WHERE source_ref = :library AND actor_id = :actor
        AND id = :id AND execution_source = 'DREAM' LIMIT 1""")
    suspend fun dreamReceiptById(library: String, actor: String, id: String): ActorAuditEventEntity?


    @Query("""SELECT DISTINCT detail FROM actor_audit_event WHERE actor_id = :actor AND source_ref = :library
        AND execution_source = 'CROSS_GALAXY_REVIEW_UI' AND action = 'cross_galaxy_retain'
        AND result = 'SUCCEEDED' AND target_ref NOT LIKE 'pair-v2/%' AND detail IS NOT NULL""")
    suspend fun crossGalaxyLegacyRetainedGroups(library: String, actor: String): List<String>

    @Query("""SELECT target_ref FROM actor_audit_event WHERE actor_id = :actor AND source_ref = :library
        AND execution_source = 'CROSS_GALAXY_REVIEW_UI' AND action = 'cross_galaxy_retain'
        AND result = 'SUCCEEDED' AND target_ref IS NOT NULL""")
    suspend fun crossGalaxyRetainedKeys(library: String, actor: String): List<String>

    @Query("""SELECT target_ref FROM actor_audit_event WHERE actor_id = :actor AND source_ref = :library
        AND execution_source = 'CROSS_GALAXY_REVIEW_UI' AND action = 'cross_galaxy_retain'
        AND result = 'SUCCEEDED' AND target_ref IN (:keys)""")
    suspend fun crossGalaxyRetainedKeysByIds(library: String, actor: String, keys: List<String>): List<String>

    @Query("""SELECT * FROM actor_audit_event WHERE actor_id = :actor AND source_ref = :library
        AND execution_source = 'CROSS_GALAXY_REVIEW_UI' AND action = 'cross_galaxy_merge'
        ORDER BY occurred_at DESC, id DESC LIMIT 100""")
    suspend fun crossGalaxyMergeHistory(library: String, actor: String): List<ActorAuditEventEntity>

    @Query("""SELECT * FROM actor_audit_event WHERE actor_id = :actor AND source_ref = :library AND id = :id
        AND execution_source = 'CROSS_GALAXY_REVIEW_UI' AND action = 'cross_galaxy_merge' LIMIT 1""")
    suspend fun crossGalaxyMergeReceipt(library: String, actor: String, id: String): ActorAuditEventEntity?

    @Query("""SELECT * FROM actor_audit_event WHERE id = :id AND actor_id = :actor
        AND action = 'life_import_commit' AND result = 'SUCCEEDED'""")
    suspend fun committedLifeImport(actor: String, id: String): ActorAuditEventEntity?

    @Query("""SELECT a.* FROM actor_audit_event a
        WHERE a.actor_id = :actor AND a.action = 'historical_import' AND a.result = 'SUCCEEDED'
        AND NOT EXISTS(SELECT 1 FROM actor_audit_event u WHERE u.id = 'undo/' || a.id)
        AND (a.occurred_at < :before OR (a.occurred_at = :before AND a.id > :afterId))
        ORDER BY a.occurred_at DESC, a.id LIMIT 9""")
    suspend fun recentLetterImports(actor: String, before: Long, afterId: String): List<ActorAuditEventEntity>

    @Query("""SELECT * FROM actor_audit_event WHERE actor_id = :actor AND id = :id
        AND result = 'SUCCEEDED' AND action IN ('letter_index','letter_undo','letter_restore','letter_lookup')""")
    suspend fun letterOperation(actor: String, id: String): ActorAuditEventEntity?

    @Query(
        "SELECT * FROM actor_capability_grant WHERE actor_id = :actorId " +
            "ORDER BY capability, created_at DESC"
    )
    fun observeGrants(actorId: String): Flow<List<ActorCapabilityGrantEntity>>

    @Query(
        "SELECT * FROM actor_capability_grant WHERE actor_id = :actorId AND capability = :capability " +
            "AND scope_type = :scopeType AND scope_value = :scopeValue AND revoked_at IS NULL " +
            "AND (expires_at IS NULL OR expires_at > :now) ORDER BY created_at DESC LIMIT 1"
    )
    suspend fun findActiveGrant(
        actorId: String,
        capability: String,
        scopeType: String,
        scopeValue: String,
        now: Long,
    ): ActorCapabilityGrantEntity?

    @Query(
        "SELECT EXISTS(SELECT 1 FROM actor_capability_grant WHERE actor_id = :actorId " +
            "AND capability = :capability AND scope_type = 'MEMORY_DREAM' AND scope_value = :library)"
    )
    suspend fun hasDreamChoice(actorId: String, capability: String, library: String): Boolean

    // A deliberate per-capability choice (including revocation or expiry) takes precedence.
    @Query("""SELECT EXISTS(SELECT 1 FROM actor_capability_grant
        WHERE actor_id=:actorId AND capability=:capability AND
        ((scope_type='GLOBAL' AND scope_value='*') OR
        (:repository IS NOT NULL AND scope_type='REPOSITORY' AND scope_value=:repository)))""")
    suspend fun hasToolChoice(actorId: String, capability: String, repository: String?): Boolean

    @Upsert
    suspend fun upsertGrant(grant: ActorCapabilityGrantEntity)

    @Query(
        "UPDATE actor_capability_grant SET revoked_at = :revokedAt, revoked_by = :revokedBy " +
            "WHERE actor_id = :actorId AND capability = :capability AND scope_type = :scopeType " +
            "AND scope_value = :scopeValue AND revoked_at IS NULL"
    )
    suspend fun revokeGrant(
        actorId: String,
        capability: String,
        scopeType: String,
        scopeValue: String,
        revokedAt: Long,
        revokedBy: String,
    ): Int

    @Query(
        "SELECT id FROM actor_audit_event WHERE source_ref = :owner AND actor_id = :actor AND detail = :reference " +
            "AND action = 'archive_undo_relocation' AND result = 'SUCCEEDED' AND execution_source = 'CHAT_TOOL' LIMIT 1"
    )
    suspend fun relocationUndo(owner: String, actor: String, reference: String): String?

    @Query(
        "SELECT id FROM actor_audit_event WHERE source_ref = :owner AND actor_id = :actor AND detail = :reference " +
            "AND action = :action AND result = 'SUCCEEDED' AND (execution_source = 'CHAT_TOOL' " +
            "OR (action = 'window_restore' AND execution_source = 'ARCHIVE_UI')) LIMIT 1"
    )
    suspend fun purgeUndo(owner: String, actor: String, reference: String, action: String): String?

    @Query(
        "SELECT * FROM actor_audit_event WHERE source_ref = :owner AND actor_id = :actor AND action = 'window_selection' ORDER BY occurred_at DESC LIMIT 100"
    )
    suspend fun windowRemovalReceipts(owner: String, actor: String): List<ActorAuditEventEntity>

    @Query("""SELECT r.* FROM actor_audit_event r
        WHERE r.source_ref = :owner AND r.actor_id = :actor AND r.execution_source = 'ARCHIVE_UI'
          AND r.action = 'window_remove' AND r.result = 'SUCCEEDED'
          AND r.detail NOT IN (
              SELECT detail FROM actor_audit_event
              WHERE source_ref = :owner AND actor_id = :actor AND result = 'SUCCEEDED'
                AND action = 'window_restore' AND detail IS NOT NULL
              UNION ALL
              SELECT target_ref FROM actor_audit_event
              WHERE source_ref = :owner AND actor_id = :actor AND result = 'SUCCEEDED'
                AND action = 'window_finalize' AND target_ref IS NOT NULL
          )
        ORDER BY r.occurred_at DESC""")
    fun archivedRemovalReceipts(owner: String, actor: String): Flow<List<ActorAuditEventEntity>>

    @Query(
        "SELECT detail FROM actor_audit_event WHERE id = :id AND action = 'window_selection' AND source_ref = :owner"
    )
    suspend fun windowSelection(id: String, owner: String): String?

    @Query(
        "SELECT * FROM actor_audit_event WHERE source_ref = :owner AND actor_id = :actor AND detail = :batch " +
            "AND action = 'window_remove' AND result = 'SUCCEEDED' ORDER BY target_ref"
    )
    suspend fun removedWindows(owner: String, actor: String, batch: String): List<ActorAuditEventEntity>

    @Query(
        "SELECT * FROM actor_audit_event WHERE source_ref = :memoryId AND actor_id = :actor AND id = :id " +
            "AND execution_source = 'CHAT_TOOL' AND action IN ('memory_recall', 'memory_atom_create', 'memory_atom_update', 'memory_atom_delete', 'memory_atom_purge', 'memory_atom_read', 'memory_atom_receipt', 'memory_atom_revision', 'memory_atom_restore', 'memory_atom_merge', 'memory_atom_undo_merge', 'memory_atom_split', 'memory_atom_undo_split', 'memory_atom_batch', 'memory_atom_undo_batch', 'memory_atom_import', 'memory_atom_undo_import', 'memory_atom_provenance', 'memory_atom_undo_provenance', 'memory_atom_galaxy_removal', 'memory_atom_undo_galaxy_removal')"
    )
    suspend fun atomOperationReceipt(memoryId: String, actor: String, id: String): ActorAuditEventEntity?

    @Query("""SELECT EXISTS(SELECT 1 FROM actor_audit_event WHERE actor_id = 'user:self'
        AND source_ref = :library AND target_ref = :atom AND detail = :owner
        AND action = 'memory_atom_create' AND execution_source = 'MEMORY_UNIVERSE_UI' AND result = 'SUCCEEDED')""")
    suspend fun hasManualAtomCreation(library: String, atom: String, owner: String): Boolean

    @Query(
        "SELECT * FROM actor_audit_event WHERE source_ref = :memoryId AND actor_id = :actor AND detail = :reference " +
            "AND action = 'memory_atom_restore' AND execution_source = 'CHAT_TOOL' AND result = 'SUCCEEDED' LIMIT 1"
    )
    suspend fun restoredAtomRevision(memoryId: String, actor: String, reference: String): ActorAuditEventEntity?

    @Query(
        "SELECT id FROM actor_audit_event WHERE source_ref = :memoryId AND actor_id = :actor AND detail = :reference " +
            "AND action = :action AND execution_source = 'CHAT_TOOL' AND result = 'SUCCEEDED' LIMIT 1"
    )
    suspend fun restoredAtomChange(memoryId: String, actor: String, reference: String, action: String): String?

    @Query(
        "SELECT * FROM actor_audit_event WHERE id = :id AND source_ref = :library AND actor_id = :actor " +
            "AND execution_source = 'CHAT_TOOL' AND action IN ('memory_segment_write', 'memory_segment_delete', 'memory_segment_undo', 'memory_segment_read', 'memory_segment_merge', 'memory_segment_split', 'memory_segment_group_undo')"
    )
    suspend fun segmentReceipt(library: String, actor: String, id: String): ActorAuditEventEntity?

    @Query(
        "SELECT * FROM actor_audit_event WHERE source_ref = :library AND actor_id = :actor AND target_ref = :path " +
            "AND execution_source = 'CHAT_TOOL' AND action IN ('memory_segment_write', 'memory_segment_delete', 'memory_segment_undo', 'memory_segment_group_change') ORDER BY rowid DESC LIMIT 1"
    )
    suspend fun lastSegmentChange(library: String, actor: String, path: String): ActorAuditEventEntity?

    @Query("""SELECT * FROM actor_audit_event WHERE id = :id AND actor_id = :actor AND
        action IN ('historical_import','historical_rollback') LIMIT 1""")
    suspend fun historicalReceipt(id: String, actor: String): ActorAuditEventEntity?

    @Query(
        "SELECT EXISTS(SELECT 1 FROM actor_audit_event WHERE id = :id AND actor_id = :actor " +
            "AND source_ref = :library AND action = :action AND execution_source = 'CHAT_TOOL' AND result = 'SUCCEEDED')"
    )
    suspend fun hasGalaxyReceipt(id: String, actor: String, library: String, action: String): Boolean

    @Query(
        "SELECT EXISTS(SELECT 1 FROM actor_audit_event WHERE id = :id AND actor_id = :actor AND action = :action AND result = 'SUCCEEDED')"
    )
    suspend fun hasLetterChange(id: String, actor: String, action: String): Boolean

    @Query(
        """
        SELECT * FROM actor_audit_event
        WHERE source_ref = :memoryId
          AND occurred_at >= :fromInclusive
          AND occurred_at <= :throughInclusive
          AND action IN (
            'memory_atom_create',
            'memory_atom_import',
            'memory_atom_merge',
            'memory_atom_split',
            'memory_atom_undo_merge',
            'memory_atom_undo_split',
            'memory_atom_consolidate_create',
            'memory_atom_consolidate_update'
          )
        ORDER BY occurred_at, id
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun atomEventAudits(
        memoryId: String,
        fromInclusive: Long,
        throughInclusive: Long,
        limit: Int,
        offset: Int,
    ): List<ActorAuditEventEntity>

    @Upsert
    suspend fun upsertAuditEvent(event: ActorAuditEventEntity)

    @Query("SELECT * FROM actor_audit_event WHERE action = 'canonical_daydream' AND source_ref = :library " +
        "AND actor_id = :owner ORDER BY occurred_at, id")
    suspend fun daydreamReceipts(library: String, owner: String): List<ActorAuditEventEntity>

    @Query("SELECT * FROM actor_audit_event WHERE action = 'canonical_daydream' AND source_ref = :library " +
        "AND actor_id = :owner ORDER BY occurred_at DESC, id DESC LIMIT 1")
    fun observeDaydreamReceipt(library: String, owner: String): Flow<ActorAuditEventEntity?>


    @Query(
        "SELECT * FROM actor_audit_event WHERE id = :id AND actor_id = :actorId " +
            "AND source_ref = :owner AND execution_source = 'CHAT_TOOL' AND action IN ('archive_source_purge', 'archive_source_undo_purge', 'archive_purge', 'archive_undo_purge', 'archive_source_hide', 'archive_source_restore', 'archive_relocate', 'archive_undo_relocation', 'archive_bulk_insert', 'archive_rebuild_search', 'archive_batch_hide', 'archive_batch_restore', 'archive_bulk_patch', 'archive_undo_patch', 'archive_rollback', 'archive_undo_rollback')"
    )
    suspend fun archiveImportReceipt(id: String, actorId: String, owner: String): ActorAuditEventEntity?

    @Query(
        "SELECT detail FROM actor_audit_event WHERE id = :id AND actor_id = :actorId " +
            "AND source_ref = :owner AND action = 'archive_batch_baseline' AND execution_source = 'CHAT_TOOL'"
    )
    suspend fun archiveBatchBaseline(id: String, actorId: String, owner: String): String?

    @Query(
        "SELECT * FROM actor_audit_event WHERE source_ref = :owner AND target_ref = :batch " +
            "AND actor_id = :actor AND execution_source = 'CHAT_TOOL' AND result = 'SUCCEEDED' " +
            "AND action IN ('archive_rollback', 'archive_undo_rollback') ORDER BY rowid DESC LIMIT 1"
    )
    suspend fun latestArchiveRollback(owner: String, batch: String, actor: String): ActorAuditEventEntity?

    @Query(
        "SELECT id FROM actor_audit_event WHERE source_ref = :owner AND actor_id = :actor " +
            "AND execution_source = 'CHAT_TOOL' AND action = 'archive_undo_patch' AND detail = :reference LIMIT 1"
    )
    suspend fun completedPatchUndo(owner: String, actor: String, reference: String): String?

    @Query("SELECT * FROM actor_audit_event WHERE actor_id = :actorId ORDER BY occurred_at DESC LIMIT :limit")
    fun observeRecentAudit(actorId: String, limit: Int = 100): Flow<List<ActorAuditEventEntity>>

    @Upsert
    suspend fun upsertRepositoryBinding(binding: GitHubRepositoryBindingEntity)

    @Query("DELETE FROM github_repository_binding WHERE id = :id")
    suspend fun deleteRepositoryBinding(id: String)

    @Query("SELECT * FROM github_repository_binding WHERE id = :id")
    suspend fun getRepositoryBinding(id: String): GitHubRepositoryBindingEntity?

    @Query(
        "SELECT * FROM github_repository_binding WHERE actor_id = :actorId AND account_id = :accountId " +
            "AND owner = :owner COLLATE NOCASE AND repository = :repository COLLATE NOCASE LIMIT 1"
    )
    suspend fun findRepositoryBinding(
        actorId: String,
        accountId: Long,
        owner: String,
        repository: String,
    ): GitHubRepositoryBindingEntity?

    @Query("SELECT * FROM github_repository_binding WHERE actor_id = :actorId ORDER BY owner, repository")
    fun observeRepositoryBindings(actorId: String): Flow<List<GitHubRepositoryBindingEntity>>

    @Upsert
    suspend fun upsertActivity(activity: ActivityJournalEntity)

    @Query("SELECT * FROM activity_journal WHERE id = :id")
    suspend fun getActivity(id: String): ActivityJournalEntity?

    @Query("SELECT * FROM activity_journal WHERE id = :id")
    fun observeActivity(id: String): Flow<ActivityJournalEntity?>

    @Query(
        "DELETE FROM activity_journal WHERE id = :id AND actor_id = :actorId " +
            "AND related_kind = 'assistant' AND related_ref = :assistantId"
    )
    suspend fun deleteAssistantActivity(id: String, actorId: String, assistantId: String): Int

    @Query(
        "SELECT * FROM activity_journal WHERE actor_id = :actorId AND started_at >= :fromInclusive " +
            "AND started_at < :toExclusive ORDER BY started_at DESC"
    )
    fun observeActivities(
        actorId: String,
        fromInclusive: Long,
        toExclusive: Long,
    ): Flow<List<ActivityJournalEntity>>
}
