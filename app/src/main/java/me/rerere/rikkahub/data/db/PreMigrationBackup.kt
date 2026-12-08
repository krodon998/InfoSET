package me.rerere.rikkahub.data.db

import android.content.Context
import android.util.Log
import io.requery.android.database.sqlite.SQLiteDatabase
import io.requery.android.database.sqlite.SQLiteDatabaseConfiguration
import java.io.File
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

internal object PreMigrationBackup {
    private const val TAG = "PreMigrationBackup"
    private const val ROOT = "pre-migration"

    fun protectIfNeeded(context: Context) {
        protectDatabaseIfNeeded(context, context.getDatabasePath(SQLiteConfiguration.DATABASE_NAME))
    }

    internal fun protectDatabaseIfNeeded(context: Context, database: File) {
        if (!database.isFile) return
        try {
            val version = userVersion(context, database)
            if (version >= APP_DATABASE_VERSION) return
            val files =
                listOf(
                        database,
                        File(database.path + "-wal"),
                        File(database.path + "-shm"),
                    )
                    .filter(File::isFile)
            val totalSize = files.sumOf(File::length)
            val root = File(context.noBackupFilesDir, ROOT)
            if (root.usableSpace < totalSize * 2L) {
                Log.w(TAG, "Skipping pre-migration backup: insufficient free space")
                return
            }

            val staging = File(root, ".v$version.tmp")
            if (staging.exists()) staging.deleteRecursively()
            check(staging.mkdirs()) { "Cannot create pre-migration staging directory" }

            val manifestFiles = JSONArray()
            files.forEach { source ->
                val target = File(staging, source.name)
                source.inputStream().use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
                manifestFiles.put(
                    JSONObject()
                        .put("name", target.name)
                        .put("size", target.length())
                        .put("sha256", sha256(target))
                )
            }
            File(staging, "manifest.json").writeText(
                JSONObject()
                    .put("sourceVersion", version)
                    .put("timestamp", System.currentTimeMillis())
                    .put("files", manifestFiles)
                    .toString(2)
            )

            root.listFiles()
                .orEmpty()
                .filter { it != staging }
                .forEach(File::deleteRecursively)
            val destination = File(root, "v$version")
            if (destination.exists()) destination.deleteRecursively()
            check(staging.renameTo(destination)) { "Cannot publish pre-migration backup" }
        } catch (error: Throwable) {
            Log.e(TAG, "Failed to protect database before migration; Room migration will continue", error)
        }
    }

    fun latestDirectory(context: Context): File? =
        File(context.noBackupFilesDir, ROOT)
            .listFiles()
            .orEmpty()
            .filter { it.isDirectory && !it.name.startsWith(".") }
            .maxByOrNull(File::lastModified)

    private fun userVersion(context: Context, file: File): Int {
        val configuration =
            SQLiteConfiguration.configure(
                context,
                SQLiteDatabaseConfiguration(file.absolutePath, SQLiteDatabase.OPEN_READONLY),
            )
        return SQLiteDatabase.openDatabase(configuration, null) {
                error("Cannot open database read-only")
            }
            .use { db ->
                db.query("PRAGMA user_version").use { cursor ->
                    check(cursor.moveToFirst())
                    cursor.getInt(0)
                }
            }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
