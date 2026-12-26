package me.rerere.rikkahub.data.repository

/** Only a final state for a night which really started work can surface. The date is
 * the logical evening, including the post-midnight part of an overnight window. */
internal enum class NightOutcome { COMPLETED, FAILED }

internal fun shouldNotifyNight(workEvening: String?, evening: String, sent: String?, result: NightOutcome): Boolean =
    workEvening == evening && sent != "$evening/${result.name}"
