package me.rerere.rikkahub.ui.pages.mailbox

import me.rerere.rikkahub.ui.pages.software.visual.EnvelopeUi

/** Only an opened projection or the sender's own card can enter this list. */
internal fun favoriteLetters(
    marks: Map<String, Long>,
    hidden: Set<String>,
    opened: List<EnvelopeUi>,
    sent: List<EnvelopeUi>,
): List<EnvelopeUi> = (opened.asSequence() + sent.asSequence())
    .filter { it.id in marks && it.id !in hidden }
    .distinctBy { it.id }
    .sortedWith(compareByDescending<EnvelopeUi> { marks.getValue(it.id) }.thenBy { it.id })
    .toList()
