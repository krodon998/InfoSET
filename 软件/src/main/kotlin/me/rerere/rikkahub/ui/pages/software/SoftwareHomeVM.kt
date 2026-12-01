package me.rerere.rikkahub.ui.pages.software

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.repository.DynamicPostRepository
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID

class SoftwareHomeVM(
    private val posts: DynamicPostRepository,
    private val state: SavedStateHandle,
    private val taskReferences: me.rerere.rikkahub.data.repository.MomentTaskReferences? = null,
) : ViewModel() {
    val timeline = posts.observePublishedRows()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val taskId = state.getStateFlow<String?>("taskId", null)

    fun selectTask(id: String?) {
        if (!publishing) state["taskId"] = id
    }

    val photo = state.getStateFlow<String?>("photo", null)

    val video = state.getStateFlow<String?>("video", null)

    var importingVideo by mutableStateOf(false)
        private set
    var videoImportFailed by mutableStateOf(false)
        private set

    fun importVideo(uri: android.net.Uri?, files: me.rerere.rikkahub.data.files.FilesManager) {
        if (uri == null || publishing || importingVideo) return
        importingVideo = true
        videoImportFailed = false
        viewModelScope.launch {
            try {
                val row = files.saveManagedFromUri(me.rerere.rikkahub.data.files.FileFolders.MOMENT_VIDEOS, uri)
                state["video"] = row.relativePath
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                videoImportFailed = true
            } finally {
                importingVideo = false
            }
        }
    }

    fun selectVideo(path: String?) {
        if (!publishing) state["video"] = path
    }

    fun selectPhoto(path: String?) {
        if (!publishing) state["photo"] = path
    }

    val archived = posts.observeArchived(INFOSET_USER_ACTOR_ID)
    var restoring by mutableStateOf(false)
        private set
    var restoreFailed by mutableStateOf(false)
        private set

    fun restore(id: String) {
        if (restoring) return
        restoring = true
        restoreFailed = false
        viewModelScope.launch {
            try {
                posts.restoreArchive(id, INFOSET_USER_ACTOR_ID)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                restoreFailed = true
            } finally {
                restoring = false
            }
        }
    }

    val draft = state.getStateFlow("draft", "")
    var publishing by mutableStateOf(false)
        private set
    var publishFailed by mutableStateOf(false)
        private set

    fun edit(text: String) {
        if (publishing) return
        state["draft"] = text
        publishFailed = false
    }

    fun publish(authorLabel: String, files: me.rerere.rikkahub.data.files.FilesManager? = null) {
        val text = draft.value.trim()
        val selectedTask = taskId.value
        val path = photo.value
        val videoPath = video.value
        if (publishing || importingVideo || (text.isEmpty() && path == null && videoPath == null && selectedTask == null)) return
        publishing = true
        publishFailed = false
        viewModelScope.launch {
            try {
                val objects = path?.let {
                    val source = requireNotNull(files?.getByRelativePath(it))
                    require(source.isMomentPhoto())
                    val readable = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        requireNotNull(files).readableMomentImage(source) != null
                    }
                    check(readable)
                    listOf(me.rerere.rikkahub.data.repository.DynamicPostObjectDraft("PHOTO", source.relativePath))
                }.orEmpty()
                val videos = videoPath?.let {
                    check(files?.storedMomentVideo(it) != null)
                    listOf(me.rerere.rikkahub.data.repository.DynamicPostObjectDraft("VIDEO", it))
                }.orEmpty()
                posts.publishNow(INFOSET_USER_ACTOR_ID, authorLabel, body = text, objects = objects + videos + listOfNotNull(selectedTask?.let { requireNotNull(taskReferences).member(it) }))
                state.set<String?>("taskId", null)
                state.set<String?>("video", null)
                state.set<String?>("photo", null)
                state["draft"] = ""
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                publishFailed = true
            } finally {
                publishing = false
            }
        }
    }
}
