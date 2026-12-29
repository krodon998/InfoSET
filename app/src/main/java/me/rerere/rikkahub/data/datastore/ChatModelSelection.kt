package me.rerere.rikkahub.data.datastore

import me.rerere.ai.provider.Model
import kotlin.uuid.Uuid

/** Use the same assistant/task projection as ModelRoutingEngine, without changing fallback priority. */
internal fun Settings.chatPickerCandidates(ownerId: Uuid): Set<ModelCandidateRef> =
    routingForTaskProfile(ownerId, ModelOperation.CHAT, memoryStage = null, taskId = "")
        .enabledModelCandidates(ModelOperation.CHAT)
        .mapTo(linkedSetOf()) { it.ref }

internal fun Settings.chatPickerRef(model: Model): ModelCandidateRef? =
    model.findProvider(providers, checkOverwrite = false)?.let { ModelCandidateRef(it.id, model.id) }
