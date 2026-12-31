package me.rerere.rikkahub.data.db

import androidx.sqlite.db.SupportSQLiteDatabase

/** Triggers share the domain transaction, including rollbacks. Never snapshot user text here. */
internal fun installAireEvents(db: SupportSQLiteDatabase) {
    val recipient = "(SELECT mode FROM aire_event_rule WHERE recipient='' AND scope='bound')"
    val stamp = "CAST((julianday('now') - 2440587.5) * 86400000 AS INTEGER)"
    fun trigger(key: String, on: String, predicate: String, sql: String) {
        // Reinstall definitions on already-opened v61 databases as well as new installations.
        db.execSQL("DROP TRIGGER IF EXISTS aire_61_$key")
        db.execSQL("CREATE TRIGGER aire_61_$key AFTER $on WHEN $predicate BEGIN $sql; END")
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

    // A reversible hide keeps the batch and acknowledgement evidence. A restore must neither
    // redeliver confirmed events nor revive individually deleted reactions/comments.
    fun restore(key: String, on: String, whenTrue: String, where: String) =
        trigger(key, on, whenTrue, """UPDATE aire_event_inbox SET status=CASE
            WHEN acknowledged_at IS NOT NULL THEN 'ACKNOWLEDGED'
            WHEN delivered_at IS NOT NULL THEN 'DELIVERED' ELSE 'PENDING' END
            WHERE status='RETRACTED' AND ($where)""")

    fun visiblePost(id: String) = """EXISTS(SELECT 1 FROM dynamic_post p
        WHERE p.id=$id AND p.status='PUBLISHED' AND p.deleted_at IS NULL
          AND NOT EXISTS(SELECT 1 FROM object_source_state m WHERE m.source_app_id='infoset.now'
              AND m.source_object_type='post' AND m.source_object_id=p.id))"""
    fun restorablePost(id: String) = """object_ref='infoset.now/post/'||$id AND (
        event_id='post:'||$id OR EXISTS(SELECT 1 FROM dynamic_post_interaction i
            WHERE i.post_id=$id AND i.actor_id='user:self' AND i.deleted_at IS NULL
              AND 'interaction:'||i.id=aire_event_inbox.event_id))"""

    val post = "NEW.author_id='user:self' AND NEW.source_kind='NATIVE' AND " + visiblePost("NEW.id")
    for ((op, extra) in listOf("INSERT" to "1", "UPDATE" to "OLD.status IN ('DRAFT','SCHEDULED')")) {
        queue("post_$op", "$op ON dynamic_post", "$post AND $extra", "now",
            "CASE WHEN instr(lower(NEW.body),'@aire')>0 THEN 'now.post.mentioned' ELSE 'now.post.published' END",
            "'post:'||NEW.id", "'infoset.now/post/'||NEW.id", "coalesce(NEW.published_at,NEW.updated_at)",
            revision = "NEW.updated_at")
    }
    val published = visiblePost("NEW.post_id")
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
    retract("post_remove", "UPDATE ON dynamic_post", "OLD.status='PUBLISHED' AND (NEW.status!='PUBLISHED' OR NEW.deleted_at IS NOT NULL)",
        "object_ref='infoset.now/post/'||OLD.id")
    retract("post_purge", "DELETE ON dynamic_post", "1", "object_ref='infoset.now/post/'||OLD.id")
    restore("post_restore", "UPDATE ON dynamic_post",
        "(OLD.status IN ('ARCHIVED','DELETED') OR OLD.deleted_at IS NOT NULL) AND " + visiblePost("NEW.id"),
        restorablePost("NEW.id"))
    restore("interaction_restore", "UPDATE OF deleted_at ON dynamic_post_interaction",
        "OLD.deleted_at IS NOT NULL AND $interaction AND $published", "event_id='interaction:'||NEW.id")
    // deletePostContent removes all rows. A receipt restores the post first and then inserts its
    // original interactions; the post trigger alone cannot see those rows yet.
    restore("interaction_reinsert", "INSERT ON dynamic_post_interaction", "$interaction AND $published",
        "event_id='interaction:'||NEW.id AND object_ref='infoset.now/post/'||NEW.post_id AND occurred_at=NEW.created_at")

    val hidesPost = "NEW.source_app_id='infoset.now' AND NEW.source_object_type='post'"
    for (op in listOf("INSERT","UPDATE")) {
        retract("post_hidden_$op", "$op ON object_source_state", hidesPost,
            "object_ref='infoset.now/post/'||NEW.source_object_id")
    }
    restore("post_visible", "DELETE ON object_source_state",
        "OLD.source_app_id='infoset.now' AND OLD.source_object_type='post' AND " + visiblePost("OLD.source_object_id"),
        restorablePost("OLD.source_object_id"))

    for ((key, op, condition) in listOf(
        Triple("reply_acted", "INSERT", "1"),
        Triple("reply_restored", "UPDATE OF deleted_at", "OLD.deleted_at IS NOT NULL"),
    )) {
        trigger(key, "$op ON dynamic_post_interaction", "NEW.type='REPLY' AND NEW.deleted_at IS NULL AND $condition AND $published",
            """UPDATE aire_event_inbox SET status='ACTED',receipt_id='reply:'||NEW.id,acknowledged_at=NEW.created_at
               WHERE event_id='interaction:'||NEW.parent_interaction_id AND recipient_ref=NEW.actor_id
                 AND object_ref='infoset.now/post/'||NEW.post_id AND status!='RETRACTED'""")
    }

    val otherReply = """(SELECT r.id FROM dynamic_post_interaction r WHERE r.type='REPLY'
        AND r.parent_interaction_id=OLD.parent_interaction_id AND r.actor_id=OLD.actor_id
        AND r.post_id=OLD.post_id AND r.deleted_at IS NULL AND r.id!=OLD.id
        ORDER BY r.created_at DESC,r.id DESC LIMIT 1)"""
    for ((op, condition) in listOf("DELETE" to "1", "UPDATE" to "NEW.deleted_at IS NOT NULL")) {
        trigger("reply_undone_$op", "$op ON dynamic_post_interaction", "OLD.type='REPLY' AND $condition",
            """UPDATE aire_event_inbox SET status=CASE WHEN $otherReply IS NULL THEN 'ACKNOWLEDGED' ELSE 'ACTED' END,
                   receipt_id=coalesce('reply:'||$otherReply,'reply-undone:'||OLD.id)
               WHERE event_id='interaction:'||OLD.parent_interaction_id AND recipient_ref=OLD.actor_id
                 AND status='ACTED' AND receipt_id='reply:'||OLD.id
                 AND EXISTS(SELECT 1 FROM dynamic_post_interaction i JOIN dynamic_post p ON p.id=i.post_id
                     WHERE i.id=OLD.parent_interaction_id AND i.deleted_at IS NULL AND p.status='PUBLISHED')""")
    }
    retract("removed_book", "INSERT ON reading_group_membership",
        "NEW.group_id='infoset:reading:removed:user:self'", "object_ref='infoset.reading/item/'||NEW.reading_item_id")
    restore("restored_book", "DELETE ON reading_group_membership",
        "OLD.group_id='infoset:reading:removed:user:self'",
        """object_ref='infoset.reading/item/'||OLD.reading_item_id AND EXISTS(
            SELECT 1 FROM reading_annotation a WHERE a.reading_item_id=OLD.reading_item_id
              AND interaction_ref='annotation/'||a.annotation_id AND (
                event_id='note:'||a.annotation_id OR EXISTS(SELECT 1 FROM reading_comment c
                    WHERE c.annotation_id=a.annotation_id AND event_id='reading-comment:'||c.comment_id)))""")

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
    queue("book_comment", "INSERT ON reading_comment", """NEW.actor_id='user:self' AND EXISTS(
            SELECT 1 FROM reading_annotation WHERE annotation_id=NEW.annotation_id AND actor_id IN ('user:self',$recipient))""",
        "reading", "'reading.comment.created'", "'reading-comment:'||NEW.comment_id",
        "'infoset.reading/item/'||(SELECT reading_item_id FROM reading_annotation WHERE annotation_id=NEW.annotation_id)",
        "NEW.created_at", "'annotation/'||NEW.annotation_id",
        "(SELECT document_version FROM reading_annotation WHERE annotation_id=NEW.annotation_id)")
    retract("note_remove", "DELETE ON reading_annotation", "1", "source_app='reading' AND interaction_ref='annotation/'||OLD.annotation_id")
    retract("book_comment_remove", "DELETE ON reading_comment", "1", "event_id='reading-comment:'||OLD.comment_id")
    queue("draw", "INSERT ON life_random_draw", "1", "lottery", "'lottery.draw.created'", "'draw:'||NEW.draw_id",
        "'infoset.lottery/draw/'||NEW.draw_id", "NEW.drawn_at", "'source/'||NEW.source_object_id", "NEW.document_version")
    queue("calendar", "INSERT ON calendar_event", "NEW.owner='user:self'", "calendar", "'calendar.event.created'",
        "'calendar:'||NEW.id", "'infoset.calendar/event/'||NEW.id", stamp)
    retract("calendar_trash", "UPDATE OF removedAt ON calendar_event", "OLD.removedAt IS NULL AND NEW.removedAt IS NOT NULL",
        "event_id='calendar:'||OLD.id")
    restore("calendar_restore", "UPDATE OF removedAt ON calendar_event", "OLD.removedAt IS NOT NULL AND NEW.removedAt IS NULL",
        "event_id='calendar:'||NEW.id")
    retract("calendar_remove", "DELETE ON calendar_event", "1", "event_id='calendar:'||OLD.id")
}
