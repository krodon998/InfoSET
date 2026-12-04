package me.rerere.rikkahub.ui.pages.software

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.db.entity.DynamicPostStatuses
import me.rerere.rikkahub.data.repository.DynamicPostObjectDraft
import me.rerere.rikkahub.data.repository.DynamicPostRepository
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.ObjectAvailability
import me.rerere.rikkahub.data.repository.ObjectReferenceRepository

class SoftwareHomeVM(
    private val posts: DynamicPostRepository,
    private val state: SavedStateHandle,
    private val taskReferences: me.rerere.rikkahub.data.repository.MomentTaskReferences? = null,
    private val objectReferences: ObjectReferenceRepository? = null,
) : ViewModel() {
    var timelineFailed by mutableStateOf(false)
        private set

    val timeline = posts.observePublishedRows()
        .onEach { timelineFailed = false }
        .catch { error ->
            if (error is CancellationException) throw error
            timelineFailed = true
            emit(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val drafts = posts.observeDrafts(INFOSET_USER_ACTOR_ID)
    val scheduled = posts.observeScheduled(INFOSET_USER_ACTOR_ID)
    val editingDraftId = state.getStateFlow<String?>("editingDraftId", null)
    val editingScheduledAt = state.getStateFlow<Long?>("editingScheduledAt", null)
    val taskId = state.getStateFlow<String?>("taskId", null)
    val objectRefs = state.getStateFlow("objectRefs", arrayListOf<String>())

    fun toggleObjectRef(key: String) {
        if (publishing || importingVideo) return
        val current = objectRefs.value
        state["objectRefs"] = ArrayList(if (key in current) current - key else current + key)
    }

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

    var draftBusy by mutableStateOf(false)
        private set
    var draftFailed by mutableStateOf(false)
        private set

    fun saveDraft(authorLabel: String, files: me.rerere.rikkahub.data.files.FilesManager? = null) {
        if (publishing || importingVideo || draftBusy) return
        draftBusy = true
        draftFailed = false
        viewModelScope.launch {
            try {
                val objects = composerObjects(files)
                val text = draft.value.trim()
                require(text.isNotEmpty() || objects.isNotEmpty())
                val id = editingDraftId.value
                if (id == null) {
                    posts.createDraft(INFOSET_USER_ACTOR_ID, authorLabel, body = text, objects = objects)
                } else {
                    posts.updatePending(
                        postId = id,
                        actorId = INFOSET_USER_ACTOR_ID,
                        body = text,
                        objects = objects,
                        scheduledAt = null,
                    )
                }
                clearComposer()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                draftFailed = true
            } finally {
                draftBusy = false
            }
        }
    }

    fun loadDraft(id: String) {
        if (publishing || importingVideo || draftBusy) return
        draftBusy = true
        draftFailed = false
        viewModelScope.launch {
            try {
                val post = requireNotNull(posts.getPost(id))
                require(post.authorId == INFOSET_USER_ACTOR_ID && post.status == DynamicPostStatuses.DRAFT && post.deletedAt == null)
                val objects = posts.observeObjects(id).first()
                state["draft"] = post.body.orEmpty()
                state["photo"] = objects.firstOrNull { it.kind == "PHOTO" }?.ref
                state["video"] = objects.firstOrNull { it.kind == "VIDEO" }?.ref
                state["taskId"] = objects.firstOrNull { it.kind == "TASK" }?.ref
                state["objectRefs"] = ArrayList(objects.filter { it.kind == MOMENT_OBJECT_REF_KIND }.map { it.ref })
                state["editingDraftId"] = id
                state.set<Long?>("editingScheduledAt", null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                draftFailed = true
            } finally {
                draftBusy = false
            }
        }
    }

    fun publishDraft(id: String) {
        if (publishing || draftBusy) return
        draftBusy = true
        draftFailed = false
        viewModelScope.launch {
            try {
                posts.publishPending(id, INFOSET_USER_ACTOR_ID)
                if (editingDraftId.value == id) clearComposer()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                draftFailed = true
            } finally {
                draftBusy = false
            }
        }
    }

    fun deleteDraft(id: String) {
        if (publishing || draftBusy) return
        draftBusy = true
        draftFailed = false
        viewModelScope.launch {
            try {
                val post = requireNotNull(posts.getPost(id))
                require(post.authorId == INFOSET_USER_ACTOR_ID && post.status == DynamicPostStatuses.DRAFT)
                posts.deletePost(id, INFOSET_USER_ACTOR_ID)
                if (editingDraftId.value == id) clearComposer()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                draftFailed = true
            } finally {
                draftBusy = false
            }
        }
    }

    var scheduleBusy by mutableStateOf(false)
        private set
    var scheduleFailed by mutableStateOf(false)
        private set

    fun scheduleCurrent(
        authorLabel: String,
        scheduledAt: Long,
        files: me.rerere.rikkahub.data.files.FilesManager? = null,
    ) {
        if (publishing || importingVideo || draftBusy || scheduleBusy) return
        scheduleBusy = true
        scheduleFailed = false
        viewModelScope.launch {
            try {
                val objects = composerObjects(files)
                val text = draft.value.trim()
                require(text.isNotEmpty() || objects.isNotEmpty())
                val editing = editingDraftId.value
                if (editing == null) {
                    posts.schedule(
                        authorId = INFOSET_USER_ACTOR_ID,
                        authorLabel = authorLabel,
                        scheduledAt = scheduledAt,
                        body = text,
                        objects = objects,
                    )
                } else {
                    posts.updatePending(
                        postId = editing,
                        actorId = INFOSET_USER_ACTOR_ID,
                        body = text,
                        objects = objects,
                        scheduledAt = scheduledAt,
                    )
                }
                clearComposer()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                scheduleFailed = true
            } finally {
                scheduleBusy = false
            }
        }
    }

    fun loadScheduled(id: String) {
        if (publishing || importingVideo || draftBusy || scheduleBusy) return
        scheduleBusy = true
        scheduleFailed = false
        viewModelScope.launch {
            try {
                val post = requireNotNull(posts.getPost(id))
                require(post.authorId == INFOSET_USER_ACTOR_ID && post.status == DynamicPostStatuses.SCHEDULED && post.deletedAt == null)
                val objects = posts.observeObjects(id).first()
                state["draft"] = post.body.orEmpty()
                state["photo"] = objects.firstOrNull { it.kind == "PHOTO" }?.ref
                state["video"] = objects.firstOrNull { it.kind == "VIDEO" }?.ref
                state["taskId"] = objects.firstOrNull { it.kind == "TASK" }?.ref
                state["objectRefs"] = ArrayList(objects.filter { it.kind == MOMENT_OBJECT_REF_KIND }.map { it.ref })
                state["editingDraftId"] = id
                state["editingScheduledAt"] = post.scheduledAt
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                scheduleFailed = true
            } finally {
                scheduleBusy = false
            }
        }
    }

    fun saveScheduledChanges(files: me.rerere.rikkahub.data.files.FilesManager? = null) {
        if (publishing || importingVideo || draftBusy || scheduleBusy) return
        val id = editingDraftId.value ?: return
        val scheduledAt = editingScheduledAt.value ?: return
        scheduleBusy = true
        scheduleFailed = false
        viewModelScope.launch {
            try {
                val post = requireNotNull(posts.getPost(id))
                require(post.authorId == INFOSET_USER_ACTOR_ID && post.status == DynamicPostStatuses.SCHEDULED && post.deletedAt == null)
                val objects = composerObjects(files)
                val text = draft.value.trim()
                require(text.isNotEmpty() || objects.isNotEmpty())
                posts.updatePending(
                    postId = id,
                    actorId = INFOSET_USER_ACTOR_ID,
                    body = text,
                    objects = objects,
                    scheduledAt = scheduledAt,
                    timeZoneId = post.originalTimeZoneId,
                )
                clearComposer()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                scheduleFailed = true
            } finally {
                scheduleBusy = false
            }
        }
    }

    fun reschedule(id: String, scheduledAt: Long) {
        if (publishing || draftBusy || scheduleBusy) return
        scheduleBusy = true
        scheduleFailed = false
        viewModelScope.launch {
            try {
                val post = requireNotNull(posts.getPost(id))
                require(post.authorId == INFOSET_USER_ACTOR_ID && post.status == DynamicPostStatuses.SCHEDULED && post.deletedAt == null)
                posts.updatePending(
                    postId = id,
                    actorId = INFOSET_USER_ACTOR_ID,
                    body = post.body,
                    objects = null,
                    scheduledAt = scheduledAt,
                    timeZoneId = post.originalTimeZoneId,
                )
                if (editingDraftId.value == id) state["editingScheduledAt"] = scheduledAt
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                scheduleFailed = true
            } finally {
                scheduleBusy = false
            }
        }
    }

    fun cancelScheduleToDraft(id: String, continueEditing: Boolean) {
        if (publishing || draftBusy || scheduleBusy) return
        scheduleBusy = true
        scheduleFailed = false
        viewModelScope.launch {
            try {
                val post = requireNotNull(posts.getPost(id))
                require(post.authorId == INFOSET_USER_ACTOR_ID && post.status == DynamicPostStatuses.SCHEDULED && post.deletedAt == null)
                val objects = if (continueEditing) posts.observeObjects(id).first() else emptyList()
                posts.updatePending(
                    postId = id,
                    actorId = INFOSET_USER_ACTOR_ID,
                    body = post.body,
                    objects = null,
                    scheduledAt = null,
                )
                if (continueEditing) {
                    state["draft"] = post.body.orEmpty()
                    state["photo"] = objects.firstOrNull { it.kind == "PHOTO" }?.ref
                    state["video"] = objects.firstOrNull { it.kind == "VIDEO" }?.ref
                    state["taskId"] = objects.firstOrNull { it.kind == "TASK" }?.ref
                    state["objectRefs"] = ArrayList(objects.filter { it.kind == MOMENT_OBJECT_REF_KIND }.map { it.ref })
                    state["editingDraftId"] = id
                    state.set<Long?>("editingScheduledAt", null)
                } else if (editingDraftId.value == id) {
                    clearComposer()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                scheduleFailed = true
            } finally {
                scheduleBusy = false
            }
        }
    }

    fun publishScheduledNow(id: String) {
        if (publishing || draftBusy || scheduleBusy) return
        scheduleBusy = true
        scheduleFailed = false
        viewModelScope.launch {
            try {
                val post = requireNotNull(posts.getPost(id))
                require(post.authorId == INFOSET_USER_ACTOR_ID && post.status == DynamicPostStatuses.SCHEDULED && post.deletedAt == null)
                posts.publishPending(id, INFOSET_USER_ACTOR_ID)
                if (editingDraftId.value == id) clearComposer()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                scheduleFailed = true
            } finally {
                scheduleBusy = false
            }
        }
    }

    fun deleteScheduled(id: String) {
        if (publishing || draftBusy || scheduleBusy) return
        scheduleBusy = true
        scheduleFailed = false
        viewModelScope.launch {
            try {
                val post = requireNotNull(posts.getPost(id))
                require(post.authorId == INFOSET_USER_ACTOR_ID && post.status == DynamicPostStatuses.SCHEDULED)
                posts.deletePost(id, INFOSET_USER_ACTOR_ID)
                if (editingDraftId.value == id) clearComposer()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                scheduleFailed = true
            } finally {
                scheduleBusy = false
            }
        }
    }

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
        if (publishing || importingVideo || draftBusy) return
        publishing = true
        publishFailed = false
        viewModelScope.launch {
            try {
                val objects = composerObjects(files)
                require(text.isNotEmpty() || objects.isNotEmpty())
                val editing = editingDraftId.value
                if (editing == null) {
                    posts.publishNow(INFOSET_USER_ACTOR_ID, authorLabel, body = text, objects = objects)
                } else {
                    posts.updatePending(
                        postId = editing,
                        actorId = INFOSET_USER_ACTOR_ID,
                        body = text,
                        objects = objects,
                        scheduledAt = null,
                    )
                    posts.publishPending(editing, INFOSET_USER_ACTOR_ID)
                }
                clearComposer()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                publishFailed = true
            } finally {
                publishing = false
            }
        }
    }

    private suspend fun composerObjects(
        files: me.rerere.rikkahub.data.files.FilesManager?,
    ): List<DynamicPostObjectDraft> {
        val selectedTask = taskId.value
        val path = photo.value
        val videoPath = video.value
        val photos = path?.let {
            val source = requireNotNull(files?.getByRelativePath(it))
            require(source.isMomentPhoto())
            val readable = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                requireNotNull(files).readableMomentImage(source) != null
            }
            check(readable)
            listOf(DynamicPostObjectDraft("PHOTO", source.relativePath))
        }.orEmpty()
        val videos = videoPath?.let {
            check(files?.storedMomentVideo(it) != null)
            listOf(DynamicPostObjectDraft("VIDEO", it))
        }.orEmpty()
        val tasks = listOfNotNull(selectedTask?.let { requireNotNull(taskReferences).member(it) })
        val references = objectRefs.value.map { key ->
            val ref = requireNotNull(parseMomentObjectRef(key)) { "Invalid object reference" }
            val resolution = requireNotNull(objectReferences).resolve(ref, INFOSET_USER_ACTOR_ID)
            require(resolution.availability == ObjectAvailability.AVAILABLE) { "Object reference is unavailable" }
            DynamicPostObjectDraft(
                kind = MOMENT_OBJECT_REF_KIND,
                ref = key,
                label = resolution.title,
            )
        }
        return photos + videos + tasks + references
    }

    private fun clearComposer() {
        state.set<String?>("editingDraftId", null)
        state.set<Long?>("editingScheduledAt", null)
        state.set<String?>("taskId", null)
        state["objectRefs"] = arrayListOf<String>()
        state.set<String?>("video", null)
        state.set<String?>("photo", null)
        state["draft"] = ""
    }
}
