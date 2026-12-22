package me.rerere.rikkahub.ui.pages.mailbox

// Imported letters can use the file or import timestamp as writtenAt.
// Keep the stored value for compatibility, but never present it as an authored date.
internal fun hasLetterDate(source: String): Boolean = when (source) {
    "delayed_box", "import", "monthly_life_letters", "historical_letter" -> false
    else -> true
}
