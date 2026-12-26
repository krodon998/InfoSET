package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest
import me.rerere.rikkahub.data.db.dao.SharedStateDAO
import me.rerere.rikkahub.data.db.entity.SharedStateEventEntity
import me.rerere.rikkahub.data.db.entity.SharedStateKinds
import kotlin.time.Clock
import kotlin.uuid.Uuid

const val INFOSET_USER_ACTOR_ID = "user:self"

data class SharedStateSnapshot(
    val mood: SharedStateEventEntity?,
    val moment: SharedStateEventEntity?,
    val defaultDurationMs: Long?,
)

class SharedStateRepository(
    private val dao: SharedStateDAO,
    private val boundAssistant: suspend () -> String? = { null },
) {
    suspend fun snapshot(
        actorId: String,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ): SharedStateSnapshot {
        dao.expireDue(actorId, now)
        return SharedStateSnapshot(
            mood = dao.getActive(actorId, SharedStateKinds.MOOD, now),
            moment = dao.getActive(actorId, SharedStateKinds.MOMENT, now),
            defaultDurationMs = dao.getLastDurationMs(actorId),
        )
    }

    fun observeHistory(actorId: String, limit: Int = 100): Flow<List<SharedStateEventEntity>> =
        dao.observeHistory(actorId, limit)

    fun observeNotices(recipient: String) = dao.observeNotices(recipient)

    /** Observe current values independently of how many history rows are displayed. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun observeCurrent(actorId: String, partner: Boolean): Flow<SharedStateSnapshot> =
        dao.observeHistory(actorId, 1).transformLatest {
            while (true) {
                val now = Clock.System.now().toEpochMilliseconds()
                fun visible(row: SharedStateEventEntity?) = row?.takeIf { !partner || it.visibleToPartner }
                val mood = visible(dao.getActive(actorId, SharedStateKinds.MOOD, now))
                val moment = visible(dao.getActive(actorId, SharedStateKinds.MOMENT, now))
                emit(SharedStateSnapshot(mood, moment, null))
                val end = listOfNotNull(mood?.expectedEndAt, moment?.expectedEndAt).minOrNull() ?: break
                delay((end - Clock.System.now().toEpochMilliseconds()).coerceAtLeast(1L))
            }
        }.distinctUntilChanged()

    suspend fun deleteHistory(actorId: String, id: String): Boolean {
        require(actorId.isNotBlank() && id.isNotBlank())
        requireNotNull(dao.getOwned(actorId, id)) { "Shared-state history row not found" }
        return dao.removeState(actorId, id, Clock.System.now().toEpochMilliseconds()) == 1
    }

    /**
     * Update one or both values with one shared duration.
     *
     * Omitted values are preserved when currently active and only have their expiry retimed.
     * The first ever edit must provide durationMs; later edits may reuse the actor's last duration.
     */
    suspend fun update(
        actorId: String,
        actorLabel: String,
        mood: String? = null,
        moodPresetKey: String? = null,
        moodIntensity: Double? = null,
        moodEmoji: String? = null,
        moment: String? = null,
        durationMs: Long? = null,
        visibleToPartner: Boolean = true,
        affectsContext: Boolean = true,
        source: String,
        sourceRef: String? = null,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ): SharedStateSnapshot {
        require(actorId.isNotBlank()) { "actorId must not be blank" }
        require(actorLabel.isNotBlank()) { "actorLabel must not be blank" }
        val normalizedMood = mood?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedMoment = moment?.trim()?.takeIf { it.isNotEmpty() }
        require(normalizedMood != null || normalizedMoment != null) {
            "At least one of mood or moment must be provided"
        }

        dao.expireDue(actorId, now)
        val effectiveDuration = durationMs ?: dao.getLastDurationMs(actorId)
            ?: error("durationMs is required for the first shared-state edit")
        require(effectiveDuration > 0) { "durationMs must be positive" }
        val expectedEndAt = now + effectiveDuration

        val changes = mutableListOf<SharedStateEventEntity>()
        normalizedMood?.let {
            changes.add(
                SharedStateEventEntity(
                    id = Uuid.random().toString(),
                    actorId = actorId,
                    actorLabel = actorLabel,
                    kind = SharedStateKinds.MOOD,
                    value = it,
                    presetKey = moodPresetKey?.trim()?.takeIf(String::isNotEmpty),
                    intensity = moodIntensity,
                    emoji = moodEmoji?.trim()?.takeIf(String::isNotEmpty),
                    startedAt = now,
                    durationMs = effectiveDuration,
                    expectedEndAt = expectedEndAt,
                    visibleToPartner = visibleToPartner,
                    affectsContext = affectsContext,
                    source = source,
                    sourceRef = sourceRef,
                    createdAt = now,
                    updatedAt = now,
                )
            )
        }

        normalizedMoment?.let {
            changes.add(
                SharedStateEventEntity(
                    id = Uuid.random().toString(),
                    actorId = actorId,
                    actorLabel = actorLabel,
                    kind = SharedStateKinds.MOMENT,
                    value = it,
                    startedAt = now,
                    durationMs = effectiveDuration,
                    expectedEndAt = expectedEndAt,
                    visibleToPartner = visibleToPartner,
                    affectsContext = affectsContext,
                    source = source,
                    sourceRef = sourceRef,
                    createdAt = now,
                    updatedAt = now,
                )
            )
        }

        // Pin the viewer at publication. An unbound publication cannot be adopted by another assistant.
        val recipient = if (actorId == INFOSET_USER_ACTOR_ID) boundAssistant().orEmpty() else null
        dao.applyEdits(changes, recipient)
        return snapshot(actorId, now)
    }

    suspend fun end(
        actorId: String,
        kind: String? = null,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ): Int {
        require(kind == null || kind in SharedStateKinds.ALL) { "Unknown shared state kind: $kind" }
        return dao.finish(actorId, kind, now)
    }

    internal suspend fun forAssistant(
        assistant: String,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ): PartnerState {
        require(assistant.isNotBlank() && assistant != INFOSET_USER_ACTOR_ID)
        val partner = INFOSET_USER_ACTOR_ID.takeIf { boundAssistant() == assistant }
        val rows = dao.currentFor(assistant, partner, now)
        if (partner == null) return PartnerState(assistant, rows)
        val rules = dao.eventRules(assistant)
        val notices = dao.waitingEvents(assistant).map { row ->
            dao.liveNotice(row, rules.modeFor(row) == "SUMMARY")
        }
        val count = if (notices.size == 100) dao.waitingEventCount(assistant) else notices.size
        return PartnerState(assistant, rows, notices, rules, count)
    }

    internal suspend fun delivered(batch: StateDelivery, now: Long = Clock.System.now().toEpochMilliseconds()) {
        if (boundAssistant() == batch.recipient) {
            dao.delivered(batch.recipient, batch.ids, batch.batchId, now)
        }
    }

    internal suspend fun acknowledge(
        batch: StateDelivery,
        receipt: String,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ) {
        require(receipt.isNotBlank())
        if (boundAssistant() != batch.recipient) return
        dao.acknowledge(batch.recipient, batch.batchId, receipt, now)
    }
}
