package me.rerere.rikkahub.service

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.uuid.Uuid
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** The test runner can execute write and read in different app processes. No production
 * conversation, delivery record or network client is involved. */
@RunWith(AndroidJUnit4::class)
class DeliveryRestartTest {
    @Test fun acceptedInputSurvivesForceStop() {
        val registry=InstrumentationRegistry.getInstrumentation()
        val phase=InstrumentationRegistry.getArguments().getString("deliveryPhase") ?: "both"
        val root=File(registry.targetContext.noBackupFilesDir,"instrumentation-delivery")
        val owner=Uuid.parse("5607dd07-c0da-4cf5-99a0-844f7537898e")
        val sent=QueuedMessage(id=Uuid.parse("4ddb41c8-042f-48aa-8369-2dde7ce22cac"),parts=listOf(UIMessagePart.Text("kept-through-restart")))
        if(phase!="read"){
            val journal=DeliveryJournal(root)
            journal.discard(owner)
            val state=journal.update(owner){it.add(sent)}
            assertEquals(sent.id.toString(),state.pending.single().requestId)
            assertFalse(root.walk().filter {it.isFile}.any {it.readBytes().decodeToString().contains("kept-through-restart")})
        }
        if(phase=="write") return
        val restored=DeliveryJournal(root)
        try {
            val record = restored.update(owner){it.reconcile(emptySet())}
            val inbox=ConversationInbox()
            inbox.restore(record.pending.map {it.recover()})
            assertTrue(inbox.state.value.paused)
            assertNull(inbox.takeNext())
            inbox.resume(confirmed=true)
            val next=(inbox.takeNext() as InboxTurn.Message).message
            assertEquals(sent.id,next.id)
            assertEquals(sent.parts,next.parts)
            assertNull(inbox.takeNext())
            // Simulate death after the history transaction and before retiring the entry.
            val reconciled=DeliveryJournal(root).update(owner){it.reconcile(setOf(sent.id.toString()))}
            assertTrue(reconciled.pending.isEmpty())
        } finally { restored.discard(owner) }
    }
}
