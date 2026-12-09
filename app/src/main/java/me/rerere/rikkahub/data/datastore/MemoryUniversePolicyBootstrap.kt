package me.rerere.rikkahub.data.datastore

private const val UNIVERSE_CALIBRATION_MS = 14L * 24 * 60 * 60 * 1000

fun Settings.ensureMemoryUniversePolicy(
    memoryId: String,
    now: Long,
): Settings {
    require(memoryId.isNotBlank()) { "memoryId must not be blank" }
    if (memoryId in memoryUniversePolicies) return this
    return copy(
        memoryUniversePolicies =
            memoryUniversePolicies +
                (memoryId to MemoryUniversePolicy(calibrationUntil = now + UNIVERSE_CALIBRATION_MS))
    )
}
