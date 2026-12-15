package me.rerere.rikkahub.data.model

import java.util.UUID
import kotlin.uuid.Uuid

/** Stable writable host for software-mode Narration. Imported/ordinary source windows only project into its timeline. */
fun softwarePrimaryConversationId(owner: Uuid): Uuid = Uuid.parse(
    UUID.nameUUIDFromBytes(
        "infoset:software-primary:$owner".toByteArray(Charsets.UTF_8)
    ).toString()
)
