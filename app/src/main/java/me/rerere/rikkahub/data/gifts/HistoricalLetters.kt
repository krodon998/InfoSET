package me.rerere.rikkahub.data.gifts

import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.rikkahub.data.db.entity.MailboxLetterEntity

@Serializable
internal data class HistoricalLetters(val collection: String, val letters: List<Letter>) {
    @Serializable
    data class Letter(val externalId: String, val sourceRef: String, val author: String,
        val title: String, val body: String, val writtenAt: Long, val unlockAt: Long,
        val summary: String? = null, val salutation: String? = null, val signature: String? = null)

    fun toLetters(): List<MailboxLetterEntity> {
        require(collection.isNotBlank() && letters.distinctBy { it.externalId }.size == letters.size)
        return letters.map { letter ->
            require(listOf(letter.externalId, letter.sourceRef, letter.author, letter.body).all(String::isNotBlank))
            val key = listOf(collection, letter.externalId).joinToString("") { "${it.length}:$it" }
            val id = UUID.nameUUIDFromBytes(key.toByteArray(Charsets.UTF_8))
            MailboxLetterEntity("historical-letter-$id", letter.title, letter.summary, letter.salutation,
                letter.body, letter.signature, letter.unlockAt, letter.writtenAt, null, "historical_letter",
                buildJsonObject {
                    put("collection", collection)
                    put("externalId", letter.externalId)
                    put("author", letter.author)
                    put("location", letter.sourceRef)
                }.toString())
        }
    }
}
