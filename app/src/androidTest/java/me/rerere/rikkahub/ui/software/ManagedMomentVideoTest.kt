package me.rerere.rikkahub.ui.software

import android.util.Base64
import androidx.core.content.FileProvider
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import org.junit.Rule
import me.rerere.rikkahub.ui.pages.software.*
import android.content.Context
import android.content.ContextWrapper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.repository.DynamicPostRepository
import me.rerere.rikkahub.data.repository.DynamicPostObjectDraft
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.sync.BackupManager
import me.rerere.rikkahub.data.sync.BackupRecoveryCode
import me.rerere.rikkahub.data.sync.BackupRecoveryKeyStore
import me.rerere.rikkahub.data.sync.ProtectedBackupArchive
import me.rerere.rikkahub.data.sync.BackupSelection
import me.rerere.rikkahub.data.sync.BackupCategory
import me.rerere.rikkahub.utils.JsonInstant
import org.koin.core.context.GlobalContext
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.repository.FilesRepository
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

private class VideoFixture {
    val app = InstrumentationRegistry.getInstrumentation().targetContext
    val root = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "video-fixture").toFile()
    val context = object : ContextWrapper(app) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
        override fun getNoBackupFilesDir() = File(root, "no-backup").apply { mkdirs() }
        override fun getDatabasePath(name: String) = if (File(name).isAbsolute) File(name)
            else File(root, "db/$name").also { it.parentFile!!.mkdirs() }
    }
    var db = AppDatabaseFactory.create(context)
    val scope = AppScope()
    var files = FilesManager(context, FilesRepository(db.managedFileDao()), scope)
    val source = File.createTempFile("synthetic-video-", ".mp4", context.cacheDir)
    val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", source)
    var posts = DynamicPostRepository(db.dynamicPostDao())
    fun close() {
        scope.cancel()
        db.close()
        root.deleteRecursively()
    }
}

private fun syntheticClip() = Base64.decode("AAAAIGZ0eXBpc29tAAACAGlzb21pc28yYXZjMW1wNDEAAAMybW9vdgAAAGxtdmhkAAAAAAAAAAAAAAAAAAAD6AAAA+gAAQAAAQAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAgAAAl10cmFrAAAAXHRraGQAAAADAAAAAAAAAAAAAAABAAAAAAAAA+gAAAAAAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAABAAAAAACAAAAAgAAAAAAAkZWR0cwAAABxlbHN0AAAAAAAAAAEAAAPoAAAAAAABAAAAAAHVbWRpYQAAACBtZGhkAAAAAAAAAAAAAAAAAABAAAAAQABVxAAAAAAALWhkbHIAAAAAAAAAAHZpZGUAAAAAAAAAAAAAAABWaWRlb0hhbmRsZXIAAAABgG1pbmYAAAAUdm1oZAAAAAEAAAAAAAAAAAAAACRkaW5mAAAAHGRyZWYAAAAAAAAAAQAAAAx1cmwgAAAAAQAAAUBzdGJsAAAAuHN0c2QAAAAAAAAAAQAAAKhhdmMxAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAAAACAAIABIAAAASAAAAAAAAAABFUxhdmM2MS4xOS4xMDEgbGlieDI2NAAAAAAAAAAAAAAAGP//AAAALmF2Y0MBQsAK/+EAFmdCwArZCWwEQAAAAwBAAAADAgPEiZIBAAVoy4PLIAAAABBwYXNwAAAAAQAAAAEAAAAUYnRydAAAAAAAABVgAAAAAAAAABhzdHRzAAAAAAAAAAEAAAAEAAAQAAAAABRzdHNzAAAAAAAAAAEAAAABAAAAHHN0c2MAAAAAAAAAAQAAAAEAAAAEAAAAAQAAACRzdHN6AAAAAAAAAAAAAAAEAAACjgAAAAoAAAAKAAAACgAAABRzdGNvAAAAAAAAAAEAAANiAAAAYXVkdGEAAABZbWV0YQAAAAAAAAAhaGRscgAAAAAAAAAAbWRpcmFwcGwAAAAAAAAAAAAAAAAsaWxzdAAAACSpdG9vAAAAHGRhdGEAAAABAAAAAExhdmY2MS43LjEwMwAAAAhmcmVlAAACtG1kYXQAAAJwBgX//2zcRem95tlIt5Ys2CDZI+7veDI2NCAtIGNvcmUgMTY0IHIzMTA4IDMxZTE5ZjkgLSBILjI2NC9NUEVHLTQgQVZDIGNvZGVjIC0gQ29weWxlZnQgMjAwMy0yMDIzIC0gaHR0cDovL3d3dy52aWRlb2xhbi5vcmcveDI2NC5odG1sIC0gb3B0aW9uczogY2FiYWM9MCByZWY9MyBkZWJsb2NrPTE6MDowIGFuYWx5c2U9MHgxOjB4MTExIG1lPWhleCBzdWJtZT03IHBzeT0xIHBzeV9yZD0xLjAwOjAuMDAgbWl4ZWRfcmVmPTEgbWVfcmFuZ2U9MTYgY2hyb21hX21lPTEgdHJlbGxpcz0xIDh4OGRjdD0wIGNxbT0wIGRlYWR6b25lPTIxLDExIGZhc3RfcHNraXA9MSBjaHJvbWFfcXBfb2Zmc2V0PS0yIHRocmVhZHM9MSBsb29rYWhlYWRfdGhyZWFkcz0xIHNsaWNlZF90aHJlYWRzPTAgbnI9MCBkZWNpbWF0ZT0xIGludGVybGFjZWQ9MCBibHVyYXlfY29tcGF0PTAgY29uc3RyYWluZWRfaW50cmE9MCBiZnJhbWVzPTAgd2VpZ2h0cD0wIGtleWludD0yNTAga2V5aW50X21pbj00IHNjZW5lY3V0PTQwIGludHJhX3JlZnJlc2g9MCByY19sb29rYWhlYWQ9NDAgcmM9Y3JmIG1idHJlZT0xIGNyZj0yMy4wIHFjb21wPTAuNjAgcXBtaW49MCBxcG1heD02OSBxcHN0ZXA9NCBpcF9yYXRpbz0xLjQwIGFxPTE6MS4wMACAAAAAFmWIhAS8RigADMTHAAF9aOAAIkMnXXgAAAAGQZo4CXlgAAAABkGaVAI+WAAAAAZBmmAQ8sA=", Base64.DEFAULT)

@RunWith(AndroidJUnit4::class)
class ManagedMomentVideoUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun pickerCancelPublishAndOpenPlayer() = runBlocking {
        val fixture = VideoFixture()
        with(fixture) {
            val home = SoftwareHomeVM(posts, SavedStateHandle())
            val active = mutableStateOf(true)
            val detailId = mutableStateOf<String?>(null)
            var detail: MomentDetailVM? = null
            var picked: android.net.Uri? = uri
            val registryOwner = object : ActivityResultRegistryOwner {
                override val activityResultRegistry = object : ActivityResultRegistry() {
                    override fun <I, O> onLaunch(code: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                        check(contract is ActivityResultContracts.PickVisualMedia)
                        val intent = android.content.Intent().setData(picked)
                        dispatchResult(code, if (picked == null) android.app.Activity.RESULT_CANCELED else android.app.Activity.RESULT_OK, intent)
                    }
                }
            }
            try {
                // A synthetic blue H.264 baseline clip; only the instrumentation APK contains this fixture.
                val bytes = syntheticClip()
                source.writeBytes(bytes)
                compose.setJourneyContent {
                    if (active.value) CompositionLocalProvider(LocalMomentFiles provides files, LocalActivityResultRegistryOwner provides registryOwner) {
                        val id = detailId.value
                        if (id == null) SoftwareHomePage("合成作者", {}, { detailId.value = it }, {}, {}, vm = home, videoPublishingEnabled = true)
                        else {
                            val vm = androidx.compose.runtime.remember(id) { MomentDetailVM(id, posts, SavedStateHandle()).also { detail = it } }
                            MomentDetailPage(id, "合成作者", { detailId.value = null }, vm = vm)
                        }
                    }
                }
                compose.onNodeWithTag("software.timeline").performScrollToKey("composer")
                compose.onNodeWithText("写一条").performClick()
                compose.onNodeWithTag("moment.composer.addAttachment").performClick()
                compose.onNodeWithText("添加附件").assertExists()
                compose.onNodeWithText("添加视频").performClick()
                compose.waitUntil(15_000) { home.video.value != null }
                val row = requireNotNull(files.getByRelativePath(requireNotNull(home.video.value)))
                picked = null
                compose.onNodeWithTag("moment.composer.addAttachment").performClick()
                compose.onNodeWithText("添加附件").assertExists()
                compose.onNodeWithText("更换视频").performClick()
                compose.waitForIdle()
                assertEquals(row.relativePath, home.video.value)
                compose.onNodeWithText("关闭").performClick()
                compose.onNodeWithText("记下此刻").performClick()
                compose.waitUntil(15_000) { home.timeline.value?.size == 1 && !home.publishing }
                compose.waitUntil(10_000) {
                    compose.onAllNodes(androidx.compose.ui.test.hasTestTag("moment.composer.fullscreen"))
                        .fetchSemanticsNodes().isEmpty()
                }
                val post = posts.observeTimeline().first().single()
                compose.onNodeWithTag("software.timeline").performScrollToKey("post:" + post.id)
                compose.onNodeWithTag("moment:" + post.id).performClick()
                compose.waitUntil(10_000) { compose.onAllNodesWithText("播放视频").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText("播放视频").performScrollTo()
                val resolver = app.contentResolver
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, "InfoSET-Moment-video.png")
                    put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "image/png")
                    put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Download/InfoSET-native-preview")
                }
                val screenshot = requireNotNull(resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
                val image = compose.onRoot().captureToImage().asAndroidBitmap()
                requireNotNull(resolver.openOutputStream(screenshot)).use {
                    check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                }
                compose.onNodeWithText("播放视频").performClick()
                compose.waitUntil(10_000) { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty() }
            } finally {
                compose.runOnUiThread { active.value = false }
                compose.waitForIdle()
                home.viewModelScope.cancel()
                detail?.viewModelScope?.cancel()
                fixture.close()
            }
        }
    }
}

@RunWith(AndroidJUnit4::class)
class ManagedMomentVideoTest {
    @Test fun providerImportRequiresPlayableVideoTrackAndLeavesNoFailedRow() = runBlocking {
        val fixture = VideoFixture()
        with(fixture) {
            try {
                val bytes = syntheticClip()
                source.writeBytes(bytes)
                val row = files.saveManagedFromUri(FileFolders.MOMENT_VIDEOS, uri)
                val memberDraft = DynamicPostObjectDraft("VIDEO", row.relativePath)
                android.util.Log.i("VideoJourney", "imported")
                val post = posts.publishNow(INFOSET_USER_ACTOR_ID, "合成作者", objects = listOf(memberDraft))
                assertArrayEquals(bytes, requireNotNull(files.storedMomentVideo(row.relativePath)).readBytes())
                // A valid audio-only MP4 must still be rejected as a video.
                source.writeBytes(Base64.decode("AAAAHGZ0eXBpc29tAAACAGlzb21pc28ybXA0MQAAAxZtb292AAAAbG12aGQAAAAAAAAAAAAAAAAAAAPoAAAAeAABAAABAAAAAAAAAAAAAAAAAQAAAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAACAAACQXRyYWsAAABcdGtoZAAAAAMAAAAAAAAAAAAAAAEAAAAAAAAAeAAAAAAAAAAAAAAAAQEAAAAAAQAAAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAACRlZHRzAAAAHGVsc3QAAAAAAAAAAQAAAHgAAAQAAAEAAAAAAbltZGlhAAAAIG1kaGQAAAAAAAAAAAAAAAAAAB9AAAAHwFXEAAAAAAAtaGRscgAAAAAAAAAAc291bgAAAAAAAAAAAAAAAFNvdW5kSGFuZGxlcgAAAAFkbWluZgAAABBzbWhkAAAAAAAAAAAAAAAkZGluZgAAABxkcmVmAAAAAAAAAAEAAAAMdXJsIAAAAAEAAAEoc3RibAAAAH5zdHNkAAAAAAAAAAEAAABubXA0YQAAAAAAAAABAAAAAAAAAAAAAQAQAAAAAB9AAAAAAAA2ZXNkcwAAAAADgICAJQABAASAgIAXQBUAAAAAALuAAAADJgWAgIAFFYhW5QAGgICAAQIAAAAUYnRydAAAAAAAALuAAAADJgAAACBzdHRzAAAAAAAAAAIAAAABAAAEAAAAAAEAAAPAAAAAHHN0c2MAAAAAAAAAAQAAAAEAAAACAAAAAQAAABxzdHN6AAAAAAAAAAAAAAACAAAAFQAAAAQAAAAUc3RjbwAAAAAAAAABAAADQgAAABpzZ3BkAQAAAHJvbGwAAAACAAAAAf//AAAAHHNiZ3AAAAAAcm9sbAAAAAEAAAACAAAAAQAAAGF1ZHRhAAAAWW1ldGEAAAAAAAAAIWhkbHIAAAAAAAAAAG1kaXJhcHBsAAAAAAAAAAAAAAAALGlsc3QAAAAkqXRvbwAAABxkYXRhAAAAAQAAAABMYXZmNjEuNy4xMDMAAAAIZnJlZQAAACFtZGF03gIATGF2YzYxLjE5LjEwMQACMEAOARggBw==", Base64.DEFAULT))
                assertTrue(runCatching { files.saveManagedFromUri(FileFolders.MOMENT_VIDEOS, uri) }.isFailure)
                assertEquals(listOf(row.id), files.list(FileFolders.MOMENT_VIDEOS).map { it.id })
                val member = posts.observeObjects(post.id).first().single()
                val edited = posts.editPublishedBody(post.id, INFOSET_USER_ACTOR_ID, "合成改文")
                assertEquals(post.publishedAt, edited.publishedAt)
                assertEquals(member, posts.observeObjects(post.id).first().single())
                assertNull(posts.publishedVideo(post.id, "other-member", files))
                val other = posts.publishNow("assistant:synthetic", "合成角色", objects = listOf(memberDraft))
                assertNull(posts.publishedVideo(other.id, posts.observeObjects(other.id).first().single().id, files))
                posts.archive(post.id, INFOSET_USER_ACTOR_ID)
                assertNull(posts.publishedVideo(post.id, member.id, files))
                posts.restoreArchive(post.id, INFOSET_USER_ACTOR_ID)
                val backup = BackupManager(context, db, GlobalContext.get().get<SettingsStore>(), JsonInstant)
                val selection = BackupSelection(categories = listOf(BackupCategory.APP_DATA, BackupCategory.FILES))
                val keys = BackupRecoveryKeyStore(context)
                keys.save(BackupRecoveryCode.generate())
                val archive = backup.createBackup(selection)
                ProtectedBackupArchive.read(archive, context.cacheDir, keys::read) { zip ->
                    assertArrayEquals(bytes, zip.getInputStream(zip.getEntry(row.relativePath)).use { it.readBytes() })
                }
                assertTrue(files.getFile(row).delete())
                assertNull(posts.publishedVideo(post.id, member.id, files))
                backup.stageRestore(archive, selection)
                db.close()
                assertTrue(BackupManager.applyPendingRestore(context, JsonInstant))
                db = AppDatabaseFactory.create(context)
                files = FilesManager(context, FilesRepository(db.managedFileDao()), scope)
                posts = DynamicPostRepository(db.dynamicPostDao())
                assertEquals(member, posts.observeObjects(post.id).first().single())
                android.util.Log.i("VideoJourney", "reopened")
                val restored = requireNotNull(posts.publishedVideo(post.id, member.id, files))
                assertArrayEquals(bytes, restored.readBytes())
                android.util.Log.i("VideoJourney", "verifying playback")
                assertPlayable(app, restored)
                posts.deletePost(post.id, INFOSET_USER_ACTOR_ID)
                assertNull(posts.publishedVideo(post.id, member.id, files))
                assertTrue(restored.exists())
            } finally {
                fixture.close()
            }
        }
    }

    private fun assertPlayable(context: Context, file: File) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ended = CountDownLatch(1)
        lateinit var player: ExoPlayer
        instrumentation.runOnMainSync {
            player = ExoPlayer.Builder(context).build()
            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED) ended.countDown()
                }
            })
            player.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file)))
            player.playWhenReady = true
            player.prepare()
        }
        try {
            assertTrue("Restored clip did not reach playback end", ended.await(20, TimeUnit.SECONDS))
        } finally {
            instrumentation.runOnMainSync { player.release() }
        }
    }
}
