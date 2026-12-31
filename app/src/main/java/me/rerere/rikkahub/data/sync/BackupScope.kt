package me.rerere.rikkahub.data.sync

import kotlinx.serialization.Serializable

@Serializable
enum class BackupCategory {
    SETTINGS,
    APP_DATA,
    FILES,
}

@Serializable
enum class InfoSetBackupApp(
    val appId: String,
    val displayName: String,
    internal val tables: List<String>,
) {
    CHAT(
        "infoset.chat",
        "聊天",
        listOf("conversation_folder", "ConversationEntity", "message_node", "usage_record"),
    ),
    DIARY("infoset.diary", "日记", listOf("diary_segment")),
    CALENDAR("infoset.calendar", "日历与待办", listOf("calendar_event", "todo_task", "todo_transition")),
    MAILBOX("infoset.mailbox", "信箱", listOf("mailbox_letters")),
    NOW(
        "infoset.now",
        "此刻",
        listOf("shared_state_event", "dynamic_post", "dynamic_post_object", "dynamic_post_interaction"),
    ),
    MEMORY(
        "infoset.memory",
        "记忆",
        listOf(
            "memory_file",
            "memory_consolidation",
            "memory_atom",
            "memory_galaxy",
            "memory_galaxy_membership",
            "memory_galaxy_alias",
            "memory_galaxy_lineage",
            "memory_galaxy_change",
            "memory_galaxy_proposal",
            "memory_recall_trace",
            "memory_recall_candidate",
        ),
    ),
    MEDIA(
        "infoset.media",
        "媒体创作",
        listOf(
            "GenMediaEntity",
            "media_creation_session",
            "media_creation_node",
            "media_creation_record",
            "translation_history",
        ),
    ),
    WORKSPACE(
        "infoset.workspace",
        "工作区",
        listOf(
            "workspaces",
            "github_repository_binding",
            "source_object_registry",
            "source_document_version",
            "source_import_receipt",
        ),
    ),
    RANDOM(
        "infoset.random",
        "摇一摇",
        listOf("life_random_pool", "life_random_pool_member", "life_random_draw"),
    ),
    READING(
        "infoset.reading",
        "共读",
        listOf(
            "reading_item",
            "reading_series",
            "reading_series_member",
            "reading_group",
            "reading_group_membership",
            "reading_progress",
            "reading_annotation",
            "reading_comment",
            "reading_preference",
        ),
    ),
    HABITAT(
        "infoset.habitat",
        "栖所",
        listOf(
            "habitat_room_layout",
            "habitat_room_object",
            "habitat_room_placement",
            "habitat_room_object_link",
        ),
    ),
    ACTIVITY(
        "infoset.activity",
        "活动日志",
        listOf(
            "activity_journal",
            "reminder_schedule",
            "reminder_delivery_event",
            "scheduler_checkpoint",
            "scheduler_dependency",
            "cross_app_operation",
            "cross_app_operation_attempt",
            "cross_app_confirmation",
            "cross_app_operation_result",
            "home_maintenance_incident",
        ),
    );

    companion object {
        val allIds: List<String> = entries.map(InfoSetBackupApp::appId)

        fun requireKnown(ids: Collection<String>): List<InfoSetBackupApp> {
            val unique = ids.map(String::trim).filter(String::isNotEmpty).distinct()
            return unique.map { id ->
                entries.firstOrNull { it.appId == id }
                    ?: throw IllegalArgumentException("Unknown backup app: $id")
            }
        }
    }
}

@Serializable
data class BackupSelection(
    val categories: List<BackupCategory> = BackupCategory.entries,
    val appIds: List<String> = InfoSetBackupApp.allIds,
) {
    fun validated(): BackupSelection {
        val cleanCategories = categories.distinct()
        require(cleanCategories.isNotEmpty()) { "Select at least one backup category" }
        val cleanApps = InfoSetBackupApp.requireKnown(appIds).map(InfoSetBackupApp::appId)
        if (BackupCategory.APP_DATA in cleanCategories) {
            require(cleanApps.isNotEmpty()) { "Select at least one app" }
        }
        return copy(categories = cleanCategories, appIds = cleanApps)
    }

    val isAllApps: Boolean
        get() = appIds.toSet() == InfoSetBackupApp.allIds.toSet()

    val isSingleAppExport: Boolean
        get() = categories == listOf(BackupCategory.APP_DATA) && appIds.size == 1

    companion object {
        fun all() = BackupSelection()

        fun legacy(includeDatabase: Boolean, includeFiles: Boolean) = BackupSelection(
            categories = buildList {
                add(BackupCategory.SETTINGS)
                if (includeDatabase) add(BackupCategory.APP_DATA)
                if (includeFiles) add(BackupCategory.FILES)
            },
        )
    }
}

@Serializable
data class InfoSetBackupManifest(
    val format: String = FORMAT,
    val version: Int = VERSION,
    val createdAt: Long,
    val databaseSchemaVersion: Int?,
    val selection: BackupSelection,
) {
    // Before Habitat joined the selection in v52, a complete export listed seven apps.
    internal fun restoresWholeDatabase(requested: BackupSelection): Boolean {
        if (!requested.isAllApps) return false
        if (selection.isAllApps) return true
        val life = setOf(InfoSetBackupApp.DIARY.appId, InfoSetBackupApp.CALENDAR.appId)
        val currentIds = InfoSetBackupApp.allIds.toSet() - life
        val prior = selection.appIds.toSet() - life
        if (databaseSchemaVersion != null && databaseSchemaVersion in 56..57 && prior == currentIds) return true
        val preRandomIds = currentIds - InfoSetBackupApp.RANDOM.appId
        if (databaseSchemaVersion != null && databaseSchemaVersion in 1..55 &&
            prior == preRandomIds
        ) return true
        val preReadingIds = preRandomIds - InfoSetBackupApp.READING.appId
        if (databaseSchemaVersion != null && databaseSchemaVersion in 52..54 &&
            prior == preReadingIds
        ) return true
        val preHabitatIds = preReadingIds - InfoSetBackupApp.HABITAT.appId
        return databaseSchemaVersion != null && databaseSchemaVersion in 1..51 &&
            prior == preHabitatIds
    }

    init {
        require(format == FORMAT) { "Unsupported backup format" }
        require(version == VERSION) { "Unsupported backup manifest version: $version" }
    }

    companion object {
        const val FORMAT = "infoset-backup"
        const val VERSION = 2
        const val ARCHIVE_PATH = "infoset-backup-manifest.json"
    }
}
