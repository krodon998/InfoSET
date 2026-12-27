package me.rerere.rikkahub.data.db

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import me.rerere.rikkahub.data.db.fts.createMessageFtsTables
import me.rerere.rikkahub.data.db.migrations.Migration_11_12
import me.rerere.rikkahub.data.db.migrations.Migration_13_14
import me.rerere.rikkahub.data.db.migrations.Migration_14_15
import me.rerere.rikkahub.data.db.migrations.Migration_15_16
import me.rerere.rikkahub.data.db.migrations.Migration_27_28
import me.rerere.rikkahub.data.db.migrations.Migration_30_31
import me.rerere.rikkahub.data.db.migrations.Migration_32_33
import me.rerere.rikkahub.data.db.migrations.Migration_34_35
import me.rerere.rikkahub.data.db.migrations.Migration_35_36
import me.rerere.rikkahub.data.db.migrations.Migration_36_37
import me.rerere.rikkahub.data.db.migrations.Migration_38_39
import me.rerere.rikkahub.data.db.migrations.Migration_51_52
import me.rerere.rikkahub.data.db.migrations.Migration_52_53
import me.rerere.rikkahub.data.db.migrations.Migration_53_54
import me.rerere.rikkahub.data.db.migrations.Migration_54_55
import me.rerere.rikkahub.data.db.migrations.Migration_55_56
import me.rerere.rikkahub.data.db.migrations.Migration_56_57
import me.rerere.rikkahub.data.db.migrations.Migration_6_7
import java.io.File

/** Shared schema, migrations and extensions for the app and staged backup validation. */
internal object AppDatabaseFactory {
    fun create(
        context: Context,
        name: String = SQLiteConfiguration.DATABASE_NAME,
        inboxRecipient: (() -> String)? = null,
    ): AppDatabase {
        if (name == SQLiteConfiguration.DATABASE_NAME) {
            PreMigrationBackup.protectIfNeeded(context)
        }
        return Room.databaseBuilder(context, AppDatabase::class.java, name)
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .addMigrations(
                Migration_6_7,
                Migration_11_12,
                Migration_13_14,
                Migration_14_15,
                Migration_15_16,
                Migration_27_28,
                Migration_30_31,
                Migration_32_33,
                Migration_34_35,
                Migration_35_36,
                Migration_36_37,
                Migration_38_39,
                Migration_51_52,
                Migration_52_53,
                Migration_53_54,
                Migration_54_55,
                Migration_55_56,
                Migration_56_57,
                me.rerere.rikkahub.data.db.migrations.Migration_57_58,
                me.rerere.rikkahub.data.db.migrations.Migration_58_59,
                me.rerere.rikkahub.data.db.migrations.Migration_59_60,
                me.rerere.rikkahub.data.db.migrations.Migration_60_61,
                me.rerere.rikkahub.data.db.migrations.Migration_61_62,
                me.rerere.rikkahub.data.db.migrations.Migration_62_63,
                me.rerere.rikkahub.data.db.migrations.Migration_63_64,
            )
            .addCallback(object : RoomDatabase.Callback() {
                override fun onOpen(db: SupportSQLiteDatabase) {
                    // 旧版本搜索用 jieba 分词，会把词典解压到这里（约 14MB），现在不再需要
                    File(context.filesDir, "simple_dict").takeIf { it.exists() }?.deleteRecursively()
                    createMessageFtsTables(db)
                    installMemoryRecallPrivacy(db)
                    installAireEvents(db)
                    inboxRecipient?.let { current ->
                        db.execSQL(
                            "INSERT OR REPLACE INTO aire_event_rule(recipient,scope,mode) VALUES ('','bound',?)",
                            arrayOf<Any>(current()),
                        )
                    }
                }
            })
            .openHelperFactory(SQLiteConfiguration.openHelperFactory(context))
            .build()
    }
}
