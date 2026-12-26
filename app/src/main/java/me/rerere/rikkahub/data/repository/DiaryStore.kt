package me.rerere.rikkahub.data.repository

import android.content.Context
import java.io.File
import java.util.UUID
import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.dao.LifeDAO
import me.rerere.rikkahub.data.db.entity.DiarySegment
import me.rerere.rikkahub.data.vault.*

/** One book per pair. Room v58 is only the legacy input and shared-text backup projection. */
internal class DiaryStore(context: Context, private val actor: Uuid, private val dao: LifeDAO) {
    private val app = context.applicationContext
    private val binding = VaultBrainBinding(actor, Uuid.random(), "local", "device")
    private val book get() = DeviceJournal.open(app, binding)
    private val human = "diary/$actor/yin"
    private val aire = "diary/$actor/aire"

    companion object {
        private val serial = Mutex()
        private fun marker(context: Context, actor: Uuid) = File(context.noBackupFilesDir, "diary-request-$actor")
        suspend fun hasNotice(context: Context, actor: Uuid) = withContext(Dispatchers.IO) {
            marker(context, actor).exists()
        }
    }

    private fun signal(waiting: Boolean) {
        // A boolean hint only. Requests live in the encrypted page, never in an ordinary notification.
        val file = marker(app, actor)
        if (waiting) file.createNewFile() else file.delete()
    }

    // The encrypted page stays authoritative. Reopen repairs a crash between the two commits.
    private suspend fun syncRequest(page: DiaryPageView) {
        if (page.owner != DiaryOwner.AIRE || page.visibility != DiaryVisibility.PRIVATE) return
        val last = page.events.lastOrNull() ?: return
        val ref = "infoset.diary/segment/" + page.id
        if (page.access.pending) {
            val requested = page.events.lastOrNull { it.action == DiaryAction.REQUEST } ?: return
            dao.queueRequest(me.rerere.rikkahub.data.db.entity.AireInboxEventEntity(
                eventId = "request:" + page.id + ":" + requested.at, sourceApp = "diary",
                type = "diary.access.requested", actorRef = INFOSET_USER_ACTOR_ID, recipientRef = actor.toString(),
                objectRef = ref, occurredAt = requested.at, revision = page.version,
            ))
        } else {
            val status = if (last.action == DiaryAction.WITHDRAW) "RETRACTED" else "ACTED"
            dao.resolveDiaryEvent(actor.toString(), ref, status, "diary:" + page.version, last.at)
        }
    }

    private suspend fun project(page: DiaryPageView, editing: Boolean = false) {
        if (page.visibility != DiaryVisibility.SHARED) return
        val row = DiarySegment(page.id.toString(), if (page.owner == DiaryOwner.YIN) human else aire,
            page.day, page.created, page.edited, checkNotNull(page.content).body)
        val previous = dao.segment(row.id)
        if (previous == row) return
        if (previous != null) {
            check(matchesAuthor(previous.author, page.owner) && previous.created == row.created && previous.day == row.day)
            if (!editing) check(previous.edited < row.edited || previous.edited == row.edited && previous.body == row.body)
        }
        dao.backupSharedSegment(row)
        check(dao.segment(row.id) == row)
    }

    private fun matchesAuthor(author: String, writer: DiaryOwner) = when (writer) {
        DiaryOwner.YIN -> author == human || author == INFOSET_USER_ACTOR_ID
        DiaryOwner.AIRE -> author == aire || author == actor.toString()
    }

    private fun checkProjection(row: DiarySegment, entry: DiaryEntry) {
        check(!entry.privatePage && matchesAuthor(row.author, entry.owner))
        check(row.day == entry.day && row.created == entry.created)
        check(row.edited < entry.edited || row.edited == entry.edited && row.body == entry.row.field("body"))
    }

    private suspend fun withdrawProjection(journal: LocalJournal, id: UUID) {
        val row = dao.segment(id.toString()) ?: return
        val entry = DiaryEntry(journal.load(id))
        check(entry.trashed)
        checkProjection(row, entry)
        check(dao.removeSharedSegment(row.id, row.author, row.edited) == 1)
        check(dao.segment(row.id) == null)
    }

    private suspend fun projections() = dao.journal(listOf(human, aire, INFOSET_USER_ACTOR_ID, actor.toString())).first()

    private suspend fun prepare(rows: List<DiarySegment>): LocalJournal {
        val journal = book
        val existing = journal.storedIds(Int.MAX_VALUE).toHashSet()
        rows.forEach { row ->
            val id = UUID.fromString(row.id)
            if (id !in existing || row.author == INFOSET_USER_ACTOR_ID || row.author == actor.toString()) {
                if (id in existing && DiaryEntry(journal.load(id)).trashed) {
                    withdrawProjection(journal, id)
                    return@forEach
                }
                val writer = if (row.author == human || row.author == INFOSET_USER_ACTOR_ID) DiaryOwner.YIN else DiaryOwner.AIRE
                journal.importShared(newDiary(writer, DiaryVisibility.SHARED, row.body, emptyList(), emptyList(),
                    id, row.created, row.day, row.edited, "room"))
                project(journal.page(id, writer))
            }
        }
        return journal
    }

    private suspend fun prepare() = prepare(projections())

    // Repair a crash between the encrypted write and the ordinary backup update. Only
    // missing/mismatched projections require extra I/O when opening the timeline.
    private suspend fun snapshot(viewer: DiaryOwner, hidePrivate: Boolean): List<DiaryPageView> {
        val rows = projections()
        val journal = prepare(rows)
        val pages = journal.pages(viewer, hidePrivate = hidePrivate)
        val pending = rows.associateBy { UUID.fromString(it.id) }.toMutableMap()
        val unresolved = dao.openDiaryRequests(actor.toString()).toHashSet()
        for (page in pages) {
            if (page.access.pending || "infoset.diary/segment/" + page.id in unresolved) syncRequest(page)
            if (page.visibility != DiaryVisibility.SHARED) continue
            val previous = pending.remove(page.id)
            if (previous == null || previous.body != page.content?.body || previous.edited != page.edited) project(page)
        }
        for (id in pending.keys) withdrawProjection(journal, id)
        signal(pages.any { it.owner == DiaryOwner.AIRE && it.access.pending })
        return pages
    }

    suspend fun pages(viewer: DiaryOwner, hidePrivate: Boolean = false) = withContext(Dispatchers.IO) {
        serial.withLock { snapshot(viewer, hidePrivate) }
    }

    suspend fun access(id: UUID) = withContext(Dispatchers.IO) {
        serial.withLock { prepare().access(id) }
    }

    suspend fun page(id: UUID, viewer: DiaryOwner) = withContext(Dispatchers.IO) {
        serial.withLock { prepare().page(id, viewer) }
    }

    suspend fun write(
        author: DiaryOwner, visibility: DiaryVisibility, body: String, tags: List<String>, files: List<DiaryFile>,
        id: UUID? = null, version: Long? = null,
    ) = withContext(Dispatchers.IO) {
        serial.withLock {
            val journal = prepare()
            if (id != null && visibility == DiaryVisibility.SHARED) {
                dao.segment(id.toString())?.let { checkProjection(it, DiaryEntry(journal.load(id))) }
            }
            val key = journal.writePage(author, visibility, diaryText(body), tags, files, id, version)
            DeviceJournal.changed()
            project(journal.page(key, author), editing = id != null)
            key
        }
    }

    suspend fun trash(writer: DiaryOwner) = withContext(Dispatchers.IO) {
        serial.withLock {
            val rows = projections()
            val journal = prepare(rows)
            val items = journal.trash(writer)
            val projected = rows.mapTo(hashSetOf()) { UUID.fromString(it.id) }
            for (item in items) if (item.record.id in projected) withdrawProjection(journal, item.record.id)
            items
        }
    }

    suspend fun trashShared(id: UUID, version: Long, writer: DiaryOwner) =
        checkNotNull(changeDeletion(id, version, writer))

    suspend fun restoreShared(id: UUID, version: Long, writer: DiaryOwner, receipt: UUID) =
        checkNotNull(changeDeletion(id, version, writer, restoring = receipt))

    suspend fun purgeShared(record: DiaryReceipt, writer: DiaryOwner) = withContext(Dispatchers.IO) {
        serial.withLock {
            val journal = prepare()
            check(record.owner == writer && record.trashed)
            if (DiaryEntry(journal.load(record.id)).recycle != record) throw DiaryReceiptMismatch()
            withdrawProjection(journal, record.id)
            journal.purgeRecycled(record, writer)
            DeviceJournal.changed()
        }
    }

    suspend fun delete(id: UUID, version: Long, writer: DiaryOwner) =
        changeDeletion(id, version, writer, allowPrivate = true)

    private suspend fun changeDeletion(
        id: UUID, version: Long, writer: DiaryOwner, restoring: UUID? = null, allowPrivate: Boolean = false,
    ): DiaryReceipt? = withContext(Dispatchers.IO) {
        serial.withLock {
            val journal = prepare()
            // Refuse an ordinary backup conflict before altering the encrypted original.
            dao.segment(id.toString())?.let { checkProjection(it, DiaryEntry(journal.load(id))) }
            val record = if (allowPrivate) journal.deletePage(id, version, writer)
                else journal.recyclePage(id, version, writer, restoring)
            try {
                if (record == null) {
                    if (writer == DiaryOwner.AIRE) {
                        dao.resolveDiaryEvent(actor.toString(), "infoset.diary/segment/$id", "RETRACTED",
                            "removed:$version", System.currentTimeMillis())
                        signal(journal.pages(writer, hidePrivate = true).any { it.owner == writer && it.access.pending })
                    }
                } else if (record.trashed) {
                    withdrawProjection(journal, id)
                } else {
                    project(journal.page(id, writer))
                }
                record
            } finally {
                DeviceJournal.changed()
            }
        }
    }

    suspend fun change(id: UUID, version: Long, viewer: DiaryOwner, action: DiaryAction) = withContext(Dispatchers.IO) {
        serial.withLock {
            val journal = prepare()
            val page = journal.share(id, version, viewer, action)
            syncRequest(page)
            DeviceJournal.changed()
            if (page.owner == DiaryOwner.AIRE) {
                signal(page.access.pending || journal.pages(DiaryOwner.YIN, hidePrivate = true).any { it.owner == DiaryOwner.AIRE && it.access.pending })
            }
            page
        }
    }

    suspend fun export(pass: CharArray, target: java.io.OutputStream, diaryOnly: Boolean) = withContext(Dispatchers.IO) {
        serial.withLock { JournalPack.write(prepare(), pass, target, diaryOnly) }
    }

    suspend fun restore(pass: CharArray, source: java.io.InputStream, diaryOnly: Boolean) = withContext(Dispatchers.IO) {
        serial.withLock {
            val journal = prepare()
            val count = JournalPack.restore(journal, pass, source, diaryOnly)
            DeviceJournal.changed()
            snapshot(DiaryOwner.YIN, hidePrivate = true)
            count
        }
    }
}

internal class DiaryResolver(private val context: Context, private val dao: LifeDAO, private val settings: SettingsStore) : ObjectSourceResolver {
    override val sourceAppId = "infoset.diary"
    override val objectType = "segment"
    override suspend fun resolve(ref: ObjectRef, requestingActorId: String): ObjectResolution? {
        val actor = settings.awaitLoaded().assistantId
        val viewer = when (requestingActorId) {
            INFOSET_USER_ACTOR_ID -> DiaryOwner.YIN
            actor.toString() -> DiaryOwner.AIRE
            else -> return null
        }
        val id = runCatching { UUID.fromString(ref.objectId) }.getOrNull() ?: return null
        val row = try {
            DiaryStore(context, actor, dao).page(id, viewer)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: DiaryPageRecycled) {
            return ObjectResolution(ref, ObjectAvailability.DELETED, "日记已移入回收站")
        } catch (_: Exception) {
            return null
        }
        // Cross-app summaries may be persisted. A temporary diary grant never authorizes a copy.
        if (row.visibility == DiaryVisibility.PRIVATE) return ObjectResolution(ref, ObjectAvailability.RESTRICTED, "私密日记")
        return ObjectResolution(ref, ObjectAvailability.AVAILABLE, row.day + " · 日记", row.content?.body?.take(64), row.edited)
    }
}

internal class EventResolver(private val dao: LifeDAO) : ObjectSourceResolver {
    override val sourceAppId = "infoset.calendar"
    override val objectType = "event"
    override suspend fun resolve(ref: ObjectRef, requestingActorId: String): ObjectResolution? {
        val row = dao.event(ref.objectId) ?: return null
        if (row.owner != requestingActorId && requestingActorId != INFOSET_USER_ACTOR_ID) return null
        return ObjectResolution(ref,ObjectAvailability.AVAILABLE,row.title,row.details.take(64))
    }
}
