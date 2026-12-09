package me.rerere.rikkahub.data.memory.universe

sealed class GalaxyServiceException(message: String) : IllegalStateException(message)

class StaleRevision(
    val galaxyId: String,
    val expectedRevision: Int,
    val currentRevision: Int,
) : GalaxyServiceException(
    "stale galaxy revision for " + galaxyId + ": expected " + expectedRevision + ", current " + currentRevision
)

class LockedByUser(val galaxyId: String) :
    GalaxyServiceException("galaxy is locked by user: " + galaxyId)

class NeedsUserConfirmation(val proposalId: String) :
    GalaxyServiceException("galaxy operation needs user confirmation: " + proposalId)

class ReviewRequiresUser(val galaxyId: String) :
    GalaxyServiceException("review galaxy requires user action: " + galaxyId)

class UndoConflict(val laterChanges: List<String>) :
    GalaxyServiceException("undo conflicts with later changes: " + laterChanges.joinToString(","))

class NotFound(val galaxyId: String) :
    GalaxyServiceException("galaxy not found: " + galaxyId)

class CrossLibrary(
    val galaxyId: String,
    val expectedLibrary: String,
    val actualLibrary: String,
) : GalaxyServiceException(
    "galaxy " + galaxyId + " belongs to " + actualLibrary + ", expected " + expectedLibrary
)

class ActorNotAllowed(
    val actorKind: UniverseActorKind,
    val operation: GalaxyOperation,
) : GalaxyServiceException(
    "actor " + actorKind.name + " cannot perform " + operation.name
)

class ResolutionCycle(val path: List<String>) :
    GalaxyServiceException("galaxy redirect cycle: " + path.joinToString(" -> "))

class ResolutionDepthExceeded(val path: List<String>) :
    GalaxyServiceException("galaxy redirect exceeds maximum depth: " + path.joinToString(" -> "))

class SplitResolutionRequiresSelection(
    val galaxyId: String,
    val childIds: List<String>,
) : GalaxyServiceException(
    "split galaxy requires child selection: " + galaxyId + " -> " + childIds.joinToString(",")
)

class AmbiguousGalaxyName(val name: String, val candidateIds: List<String>) :
    GalaxyServiceException("ambiguous galaxy name: " + name)

class InvalidGalaxyState(val galaxyId: String, val status: String) :
    GalaxyServiceException("invalid galaxy state: " + galaxyId + " (" + status + ")")


class SyncConflictPending(val galaxyId: String) :
    GalaxyServiceException("galaxy has a pending sync conflict: " + galaxyId)
