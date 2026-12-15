package me.rerere.rikkahub.data.memory.universe

enum class UniverseActorKind {
    USER,
    AIRE,
    AUTO,
    SYNC,
    MIGRATION,
    SYSTEM,
}

sealed interface UniverseActor {
    val kind: UniverseActorKind
    val id: String
    val executionSource: String

    object User : UniverseActor {
        override val kind = UniverseActorKind.USER
        override val id = "user:self"
        override val executionSource = "INFOSET_UI"
    }

    data class Aire(val assistantId: String) : UniverseActor {
        init {
            require(assistantId.isNotBlank()) { "assistantId must not be blank" }
        }

        override val kind = UniverseActorKind.AIRE
        override val id = assistantId
        override val executionSource = "CHAT_TOOL"
    }

    data class Auto(
        val assistantId: String?,
        val via: String,
    ) : UniverseActor {
        init {
            require(via.isNotBlank()) { "via must not be blank" }
        }

        override val kind = UniverseActorKind.AUTO
        override val id = assistantId?.takeIf { it.isNotBlank() } ?: "infoset:auto:" + via
        override val executionSource = "BACKGROUND_" + via.uppercase()
    }

    data class Sync(
        val remoteActorKind: UniverseActorKind,
        val remoteActorId: String,
    ) : UniverseActor {
        init {
            require(remoteActorId.isNotBlank()) { "remoteActorId must not be blank" }
        }

        override val kind = UniverseActorKind.SYNC
        override val id = remoteActorId
        override val executionSource = "MEMORY_SYNC"
    }

    object Migration : UniverseActor {
        override val kind = UniverseActorKind.MIGRATION
        override val id = "infoset:migration"
        override val executionSource = "MIGRATION"
    }

    data class System(val via: String) : UniverseActor {
        init {
            require(via.isNotBlank()) { "via must not be blank" }
        }

        override val kind = UniverseActorKind.SYSTEM
        override val id = "infoset:system:" + via
        override val executionSource = "INFOSET_SYSTEM"
    }
}
