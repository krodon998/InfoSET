package me.rerere.rikkahub.data.db

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import me.rerere.ai.core.TokenUsage
import me.rerere.rikkahub.data.db.dao.ConversationDAO
import me.rerere.rikkahub.data.db.dao.CrossAppOperationDAO
import me.rerere.rikkahub.data.db.dao.DaddyHomeDAO
import me.rerere.rikkahub.data.db.dao.DynamicPostDAO
import me.rerere.rikkahub.data.db.dao.FavoriteDAO
import me.rerere.rikkahub.data.db.dao.FolderDAO
import me.rerere.rikkahub.data.db.dao.GenMediaDAO
import me.rerere.rikkahub.data.db.dao.HabitatRoomDAO
import me.rerere.rikkahub.data.db.dao.MailboxLetterDAO
import me.rerere.rikkahub.data.db.dao.LifeRandomDAO
import me.rerere.rikkahub.data.db.dao.ManagedFileDAO
import me.rerere.rikkahub.data.db.dao.MediaCreationDAO
import me.rerere.rikkahub.data.db.dao.MemoryAtomDAO
import me.rerere.rikkahub.data.db.dao.MemoryConsolidationDAO
import me.rerere.rikkahub.data.db.dao.MemoryDAO
import me.rerere.rikkahub.data.db.dao.MemoryGalaxyDAO
import me.rerere.rikkahub.data.db.dao.MemoryUniverseDAO
import me.rerere.rikkahub.data.db.dao.MessageNodeDAO
import me.rerere.rikkahub.data.db.dao.NavigationOriginDAO
import me.rerere.rikkahub.data.db.dao.ObjectReferenceDAO
import me.rerere.rikkahub.data.db.dao.SourceMigrationDAO
import me.rerere.rikkahub.data.db.dao.RecoveryScheduleDAO
import me.rerere.rikkahub.data.db.dao.ReadingDAO
import me.rerere.rikkahub.data.db.dao.SharedStateDAO
import me.rerere.rikkahub.data.db.dao.TaskDAO
import me.rerere.rikkahub.data.db.dao.TranslationHistoryDAO
import me.rerere.rikkahub.data.db.dao.UsageRecordDAO
import me.rerere.rikkahub.data.db.dao.WorkspaceDAO
import me.rerere.rikkahub.data.db.entity.ActivityJournalEntity
import me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity
import me.rerere.rikkahub.data.db.entity.ActorCapabilityGrantEntity
import me.rerere.rikkahub.data.db.entity.ConversationEntity
import me.rerere.rikkahub.data.db.entity.CrossAppConfirmationEntity
import me.rerere.rikkahub.data.db.entity.CrossAppOperationAttemptEntity
import me.rerere.rikkahub.data.db.entity.CrossAppOperationEntity
import me.rerere.rikkahub.data.db.entity.CrossAppOperationResultEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostInteractionEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostObjectEntity
import me.rerere.rikkahub.data.db.entity.FavoriteEntity
import me.rerere.rikkahub.data.db.entity.FolderEntity
import me.rerere.rikkahub.data.db.entity.GenMediaEntity
import me.rerere.rikkahub.data.db.entity.GitHubRepositoryBindingEntity
import me.rerere.rikkahub.data.db.entity.HabitatRoomLayoutEntity
import me.rerere.rikkahub.data.db.entity.HabitatRoomObjectEntity
import me.rerere.rikkahub.data.db.entity.HabitatRoomObjectLinkEntity
import me.rerere.rikkahub.data.db.entity.HabitatRoomPlacementEntity
import me.rerere.rikkahub.data.db.entity.HomeMaintenanceIncidentEntity
import me.rerere.rikkahub.data.db.entity.MailboxLetterEntity
import me.rerere.rikkahub.data.db.entity.LifeRandomDrawEntity
import me.rerere.rikkahub.data.db.entity.LifeRandomPoolEntity
import me.rerere.rikkahub.data.db.entity.LifeRandomPoolMemberEntity
import me.rerere.rikkahub.data.db.entity.ManagedFileEntity
import me.rerere.rikkahub.data.db.entity.MediaCreationNodeEntity
import me.rerere.rikkahub.data.db.entity.MediaCreationRecordEntity
import me.rerere.rikkahub.data.db.entity.MediaCreationSessionEntity
import me.rerere.rikkahub.data.db.entity.MemoryAtomEntity
import me.rerere.rikkahub.data.db.entity.MemoryConsolidationEntity
import me.rerere.rikkahub.data.db.entity.MemoryFileEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyAliasEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyChangeEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyLineageEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyProposalEntity
import me.rerere.rikkahub.data.db.entity.MemoryRecallCandidateEntity
import me.rerere.rikkahub.data.db.entity.MemoryRecallTraceEntity
import me.rerere.rikkahub.data.db.entity.MemoryUniverseEventEntity
import me.rerere.rikkahub.data.db.entity.MessageNodeEntity
import me.rerere.rikkahub.data.db.entity.NavigationOriginEntity
import me.rerere.rikkahub.data.db.entity.ObjectReferenceEdgeEntity
import me.rerere.rikkahub.data.db.entity.ObjectSourceStateEntity
import me.rerere.rikkahub.data.db.entity.SourceDocumentVersionEntity
import me.rerere.rikkahub.data.db.entity.SourceImportReceiptEntity
import me.rerere.rikkahub.data.db.entity.SourceObjectEntity
import me.rerere.rikkahub.data.db.entity.ReadingAnnotationEntity
import me.rerere.rikkahub.data.db.entity.ReadingCommentEntity
import me.rerere.rikkahub.data.db.entity.ReadingGroupEntity
import me.rerere.rikkahub.data.db.entity.ReadingGroupMembershipEntity
import me.rerere.rikkahub.data.db.entity.ReadingItemEntity
import me.rerere.rikkahub.data.db.entity.ReadingPreferenceEntity
import me.rerere.rikkahub.data.db.entity.ReadingProgressEntity
import me.rerere.rikkahub.data.db.entity.ReadingSeriesEntity
import me.rerere.rikkahub.data.db.entity.ReadingSeriesMemberEntity
import me.rerere.rikkahub.data.db.entity.ReminderDeliveryEventEntity
import me.rerere.rikkahub.data.db.entity.ReminderScheduleEntity
import me.rerere.rikkahub.data.db.entity.SchedulerCheckpointEntity
import me.rerere.rikkahub.data.db.entity.SchedulerDependencyEntity
import me.rerere.rikkahub.data.db.entity.SharedStateEventEntity
import me.rerere.rikkahub.data.db.entity.TaskEntity
import me.rerere.rikkahub.data.db.entity.TranslationHistoryEntity
import me.rerere.rikkahub.data.db.entity.UsageRecordEntity
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import me.rerere.rikkahub.data.db.migrations.Migration_16_17
import me.rerere.rikkahub.data.db.migrations.Migration_22_23
import me.rerere.rikkahub.data.db.migrations.Migration_28_29
import me.rerere.rikkahub.data.db.migrations.Migration_8_9
import me.rerere.rikkahub.utils.JsonInstant

const val APP_DATABASE_VERSION = 61

@Database(
    entities = [
        ConversationEntity::class,
        MemoryFileEntity::class,
        MemoryConsolidationEntity::class,
        GenMediaEntity::class,
        MessageNodeEntity::class,
        ManagedFileEntity::class,
        FavoriteEntity::class,
        WorkspaceEntity::class,
        FolderEntity::class,
        MediaCreationSessionEntity::class,
        MediaCreationNodeEntity::class,
        MediaCreationRecordEntity::class,
        TranslationHistoryEntity::class,
        UsageRecordEntity::class,
        MailboxLetterEntity::class,
        MemoryAtomEntity::class,
        MemoryGalaxyEntity::class,
        MemoryGalaxyMembershipEntity::class,
        MemoryGalaxyAliasEntity::class,
        MemoryGalaxyLineageEntity::class,
        MemoryGalaxyChangeEntity::class,
        MemoryGalaxyProposalEntity::class,
        MemoryUniverseEventEntity::class,
        MemoryRecallTraceEntity::class,
        MemoryRecallCandidateEntity::class,
        ActorCapabilityGrantEntity::class,
        ActorAuditEventEntity::class,
        GitHubRepositoryBindingEntity::class,
        ActivityJournalEntity::class,
        SharedStateEventEntity::class,
        me.rerere.rikkahub.data.db.entity.AireInboxEventEntity::class,
        me.rerere.rikkahub.data.db.entity.AireEventRule::class,
        TaskEntity::class,
        me.rerere.rikkahub.data.db.entity.DiarySegment::class,
        me.rerere.rikkahub.data.db.entity.CalendarEvent::class,
        me.rerere.rikkahub.data.db.entity.TaskTransition::class,
        DynamicPostEntity::class,
        DynamicPostObjectEntity::class,
        DynamicPostInteractionEntity::class,
        ObjectReferenceEdgeEntity::class,
        ObjectSourceStateEntity::class,
        SourceObjectEntity::class,
        SourceDocumentVersionEntity::class,
        SourceImportReceiptEntity::class,
        ReadingItemEntity::class,
        ReadingSeriesEntity::class,
        ReadingSeriesMemberEntity::class,
        ReadingGroupEntity::class,
        ReadingGroupMembershipEntity::class,
        ReadingProgressEntity::class,
        ReadingAnnotationEntity::class,
        ReadingCommentEntity::class,
        ReadingPreferenceEntity::class,
        LifeRandomPoolEntity::class,
        LifeRandomPoolMemberEntity::class,
        LifeRandomDrawEntity::class,
        CrossAppOperationEntity::class,
        CrossAppOperationAttemptEntity::class,
        CrossAppConfirmationEntity::class,
        CrossAppOperationResultEntity::class,
        HomeMaintenanceIncidentEntity::class,
        NavigationOriginEntity::class,
        ReminderScheduleEntity::class,
        SchedulerCheckpointEntity::class,
        SchedulerDependencyEntity::class,
        ReminderDeliveryEventEntity::class,
        HabitatRoomLayoutEntity::class,
        HabitatRoomObjectEntity::class,
        HabitatRoomPlacementEntity::class,
        HabitatRoomObjectLinkEntity::class,
    ],
    version = APP_DATABASE_VERSION,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 7, to = 8),
        AutoMigration(from = 8, to = 9, spec = Migration_8_9::class),
        AutoMigration(from = 9, to = 10),
        AutoMigration(from = 10, to = 11),
        AutoMigration(from = 12, to = 13),
        AutoMigration(from = 16, to = 17, spec = Migration_16_17::class),
        AutoMigration(from = 17, to = 18),
        AutoMigration(from = 18, to = 19),
        AutoMigration(from = 19, to = 20),
        AutoMigration(from = 20, to = 21),
        AutoMigration(from = 21, to = 22),
        AutoMigration(from = 22, to = 23, spec = Migration_22_23::class),
        AutoMigration(from = 23, to = 24),
        AutoMigration(from = 24, to = 25),
        AutoMigration(from = 25, to = 26),
        AutoMigration(from = 26, to = 27),
        AutoMigration(from = 28, to = 29, spec = Migration_28_29::class),
        AutoMigration(from = 29, to = 30),
        AutoMigration(from = 31, to = 32),
        AutoMigration(from = 33, to = 34),
        AutoMigration(from = 37, to = 38),
        AutoMigration(from = 39, to = 40),
        AutoMigration(from = 40, to = 41),
        AutoMigration(from = 41, to = 42),
        AutoMigration(from = 42, to = 43),
        AutoMigration(from = 43, to = 44),
        AutoMigration(from = 44, to = 45),
        AutoMigration(from = 45, to = 46),
        AutoMigration(from = 46, to = 47),
        AutoMigration(from = 47, to = 48),
        AutoMigration(from = 48, to = 49),
        AutoMigration(from = 49, to = 50),
        AutoMigration(from = 50, to = 51),
    ]
)
@TypeConverters(TokenUsageConverter::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDAO

    abstract fun memoryDao(): MemoryDAO

    abstract fun memoryConsolidationDao(): MemoryConsolidationDAO

    abstract fun genMediaDao(): GenMediaDAO

    abstract fun messageNodeDao(): MessageNodeDAO

    abstract fun managedFileDao(): ManagedFileDAO

    abstract fun favoriteDao(): FavoriteDAO

    abstract fun workspaceDao(): WorkspaceDAO

    abstract fun folderDao(): FolderDAO

    abstract fun mediaCreationDao(): MediaCreationDAO

    abstract fun translationHistoryDao(): TranslationHistoryDAO

    abstract fun usageRecordDao(): UsageRecordDAO

    abstract fun mailboxLetterDao(): MailboxLetterDAO

    abstract fun memoryAtomDao(): MemoryAtomDAO

    abstract fun memoryGalaxyDao(): MemoryGalaxyDAO

    abstract fun memoryUniverseDao(): MemoryUniverseDAO

    abstract fun daddyHomeDao(): DaddyHomeDAO

    abstract fun sharedStateDao(): SharedStateDAO

    abstract fun lifeDao(): me.rerere.rikkahub.data.db.dao.LifeDAO
    abstract fun taskDao(): TaskDAO

    abstract fun dynamicPostDao(): DynamicPostDAO

    abstract fun objectReferenceDao(): ObjectReferenceDAO

    abstract fun sourceMigrationDao(): SourceMigrationDAO

    abstract fun readingDao(): ReadingDAO

    abstract fun lifeRandomDao(): LifeRandomDAO

    abstract fun crossAppOperationDao(): CrossAppOperationDAO

    abstract fun navigationOriginDao(): NavigationOriginDAO

    abstract fun recoveryScheduleDao(): RecoveryScheduleDAO

    abstract fun habitatRoomDao(): HabitatRoomDAO
}

object TokenUsageConverter {
    @TypeConverter
    fun fromTokenUsage(usage: TokenUsage?): String {
        return JsonInstant.encodeToString(usage)
    }

    @TypeConverter
    fun toTokenUsage(usage: String): TokenUsage? {
        return JsonInstant.decodeFromString(usage)
    }
}
