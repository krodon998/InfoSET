package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.dao.MailboxLetterDAO
import me.rerere.rikkahub.data.db.entity.MailboxLetterEntity

class MailboxRepository(
    private val dao: MailboxLetterDAO,
) {
    fun observeDrafts(
        authorId: String,
        recipientId: String? = null,
        includeArchived: Boolean = false,
    ): Flow<List<MailboxLetterEntity>> {
        require(authorId.isNotBlank())
        return dao.observeDrafts(authorId, recipientId, includeArchived)
    }

    suspend fun listDrafts(authorId: String, includeArchived: Boolean = false): List<MailboxLetterEntity> {
        require(authorId.isNotBlank())
        return dao.listDrafts(authorId, includeArchived)
    }

    suspend fun getOwnedDraft(id: String, authorId: String): MailboxLetterEntity? {
        require(id.isNotBlank() && authorId.isNotBlank())
        return dao.getDraftOwned(id, authorId)
    }

    internal suspend fun listOwnedSourceRefs(actor: String): List<String> {
        require(actor.isNotBlank())
        return dao.listOwnedSourceRefs(actor)
    }

    suspend fun getLetter(id: String): MailboxLetterEntity? =
        dao.getLetter(id)

    suspend fun insert(letter: MailboxLetterEntity) =
        dao.insert(letter)

    suspend fun update(letter: MailboxLetterEntity) {
        check(dao.update(letter) == 1) { "Mailbox letter changed before it could be saved" }
    }
}
