package me.rerere.rikkahub.data.db

import androidx.sqlite.db.SupportSQLiteDatabase

/** Triggers share the domain transaction, including rollbacks. Never snapshot user text here. */
internal fun installAireEvents(db: SupportSQLiteDatabase) {
    val recipient = "(SELECT mode FROM aire_event_rule WHERE recipient='' AND scope='bound')"
    val stamp = "CAST((julianday('now') - 2440587.5) * 86400000 AS INTEGER)"
    fun trigger(key: String, on: String, predicate: String, sql: String) {
        db.execSQL("CREATE TRIGGER IF NOT EXISTS aire_61_$key AFTER $on WHEN $predicate BEGIN $sql; END")
    }
    fun queue(key: String, on: String, predicate: String, app: String, kind: String, id: String,
              target: String, time: String, related: String = "NULL", revision: String = "1",
              receiver: String = recipient) {
        trigger(key, on, "($predicate) AND coalesce($receiver,'') != ''", """
            INSERT OR IGNORE INTO aire_event_inbox
            (event_id,source_app,type,actor_ref,recipient_ref,object_ref,occurred_at,status,change_count,interaction_ref,revision)
            SELECT $id,'$app',$kind,'user:self',$receiver,$target,$time,'PENDING',1,$related,$revision
            WHERE NOT EXISTS(SELECT 1 FROM aire_event_inbox WHERE event_id = $id)
        """.trimIndent())
    }
    fun retract(key: String, on: String, whenTrue: String, where: String) =
        trigger(key, on, whenTrue, "UPDATE aire_event_inbox SET status='RETRACTED' WHERE ($where) AND status!='ACTED'")

    val post = "NEW.author_id='user:self' AND NEW.source_kind='NATIVE' AND NEW.status='PUBLISHED'"
    for ((op, extra) in listOf("INSERT" to "1", "UPDATE" to "OLD.status IN ('DRAFT','SCHEDULED')")) {
        queue("post_$op", "$op ON dynamic_post", "$post AND $extra", "now", "'now.post.published'",
            "'post:'||NEW.id", "'infoset.now/post/'||NEW.id", "coalesce(NEW.published_at,NEW.updated_at)",
            revision = "NEW.updated_at")
    }
    val published = "EXISTS(SELECT 1 FROM dynamic_post p WHERE p.id=NEW.post_id AND p.status='PUBLISHED')"
    val interaction = "NEW.actor_id='user:self' AND NEW.source='NATIVE' AND NEW.deleted_at IS NULL"
    queue("interaction", "INSERT ON dynamic_post_interaction",
        "$interaction AND NEW.type IN ('REACTION','COMMENT','REPLY') AND $published", "now",
        """CASE WHEN NEW.type='REACTION' THEN 'now.reaction.created'
             WHEN instr(lower(NEW.value),'@aire')>0 THEN 'now.mention.created'
             WHEN NEW.type='REPLY' THEN 'now.reply.created' ELSE 'now.comment.created' END""",
        "'interaction:'||NEW.id", "'infoset.now/post/'||NEW.post_id", "NEW.created_at",
        "'interaction/'||NEW.id", "NEW.updated_at")
    retract("interaction_remove", "DELETE ON dynamic_post_interaction", "OLD.actor_id='user:self'",
        "event_id='interaction:'||OLD.id")
    retract("interaction_edit", "UPDATE ON dynamic_post_interaction", "NEW.deleted_at IS NOT NULL",
        "event_id='interaction:'||OLD.id")
    retract("post_remove", "UPDATE ON dynamic_post", "OLD.status='PUBLISHED' AND NEW.status!='PUBLISHED'",
        "object_ref='infoset.now/post/'||OLD.id")
    retract("post_purge", "DELETE ON dynamic_post", "1", "object_ref='infoset.now/post/'||OLD.id")
    trigger("reply_acted", "INSERT ON dynamic_post_interaction", "NEW.type='REPLY' AND NEW.deleted_at IS NULL",
        """UPDATE aire_event_inbox SET status='ACTED',receipt_id='reply:'||NEW.id,acknowledged_at=NEW.created_at
           WHERE event_id='interaction:'||NEW.parent_interaction_id AND recipient_ref=NEW.actor_id AND status!='RETRACTED'""")

    for ((op, condition) in listOf("DELETE" to "1", "UPDATE" to "NEW.deleted_at IS NOT NULL")) {
        trigger("reply_undone_$op", "$op ON dynamic_post_interaction", "OLD.type='REPLY' AND $condition",
            """UPDATE aire_event_inbox SET status='ACKNOWLEDGED',receipt_id='reply-undone:'||OLD.id
               WHERE event_id='interaction:'||OLD.parent_interaction_id AND recipient_ref=OLD.actor_id
                 AND status='ACTED' AND receipt_id='reply:'||OLD.id
                 AND EXISTS(SELECT 1 FROM dynamic_post_interaction i JOIN dynamic_post p ON p.id=i.post_id
                     WHERE i.id=OLD.parent_interaction_id AND i.deleted_at IS NULL AND p.status='PUBLISHED')""")
    }
    retract("removed_book", "INSERT ON reading_group_membership",
        "NEW.group_id='infoset:reading:removed:user:self'", "object_ref='infoset.reading/item/'||NEW.reading_item_id")

    queue("letter", "UPDATE OF opened_at ON mailbox_letters",
        "OLD.opened_at IS NULL AND NEW.opened_at IS NOT NULL AND NEW.source NOT IN ('user_sent','mailbox_draft')",
        "mailbox", "'mailbox.letter.opened'", "'opened:'||NEW.id", "'infoset.mailbox/letter/'||NEW.id", "NEW.opened_at",
        receiver = """CASE WHEN json_valid(NEW.source_ref) THEN coalesce(
            json_extract(NEW.source_ref,'$.mailboxEnvelope.authorId'),json_extract(NEW.source_ref,'$.senderId'),$recipient)
            ELSE $recipient END""")
    retract("letter_remove", "DELETE ON mailbox_letters", "1", "event_id='opened:'||OLD.id")

    queue("note", "INSERT ON reading_annotation", "NEW.actor_id='user:self'", "reading",
        "CASE WHEN length(trim(NEW.note))>0 THEN 'reading.note.created' ELSE 'reading.highlight.created' END",
        "'note:'||NEW.annotation_id", "'infoset.reading/item/'||NEW.reading_item_id", "NEW.created_at",
        "'annotation/'||NEW.annotation_id", "NEW.document_version")
    queue("book_comment", "INSERT ON reading_comment", "NEW.actor_id='user:self' AND EXISTS(SELECT 1 FROM reading_annotation WHERE annotation_id=NEW.annotation_id)",
        "reading", "'reading.comment.created'", "'reading-comment:'||NEW.comment_id",
        "'infoset.reading/item/'||(SELECT reading_item_id FROM reading_annotation WHERE annotation_id=NEW.annotation_id)",
        "NEW.created_at", "'annotation/'||NEW.annotation_id")
    retract("note_remove", "DELETE ON reading_annotation", "1", "source_app='reading' AND interaction_ref='annotation/'||OLD.annotation_id")
    retract("book_comment_remove", "DELETE ON reading_comment", "1", "event_id='reading-comment:'||OLD.comment_id")
    queue("draw", "INSERT ON life_random_draw", "1", "lottery", "'lottery.draw.created'", "'draw:'||NEW.draw_id",
        "'infoset.lottery/draw/'||NEW.draw_id", "NEW.drawn_at", "'source/'||NEW.source_object_id", "NEW.document_version")
    queue("calendar", "INSERT ON calendar_event", "NEW.owner='user:self'", "calendar", "'calendar.event.created'",
        "'calendar:'||NEW.id", "'infoset.calendar/event/'||NEW.id", stamp)
    retract("calendar_remove", "DELETE ON calendar_event", "1", "event_id='calendar:'||OLD.id")
}
