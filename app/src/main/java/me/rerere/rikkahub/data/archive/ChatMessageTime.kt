package me.rerere.rikkahub.data.archive

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.ui.UIMessage

/** The source's statement about when this message was sent. Only exact instants and dates identify a day. */
data class ChatMessageTime(val precision: String, val original: String?, val epochMillis: Long?) {
    fun day(zone: ZoneId = ZoneId.systemDefault()): LocalDate? = when (precision) {
        "exact" -> epochMillis?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        "date" -> original?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        else -> null
    }

    fun evidence() = buildJsonObject {
        put("precision", precision)
        original?.let { put("source_time", it) }
        if (precision == "exact") epochMillis?.let { put("sent_at_ms", it) }
        day()?.let { put("date", it.toString()) }
    }
}

fun UIMessage.sourceClock(): ChatMessageTime {
    val provenance = archiveProvenance("")
    return ChatMessageTime(provenance.timePrecision.name.lowercase(), provenance.sourceTime,
        provenance.messageTimeEpochMillis)
}
