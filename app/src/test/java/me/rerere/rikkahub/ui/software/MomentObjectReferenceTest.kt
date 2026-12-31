package me.rerere.rikkahub.ui.software

import me.rerere.rikkahub.ui.pages.software.parseMomentObjectRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MomentObjectReferenceTest {
    @Test
    fun stableCrossAppReferenceRoundTrips() {
        val ref = parseMomentObjectRef("infoset.mailbox/letter/1234")
        requireNotNull(ref)
        assertEquals("infoset.mailbox", ref.sourceAppId)
        assertEquals("letter", ref.objectType)
        assertEquals("1234", ref.objectId)
        assertEquals("infoset.mailbox/letter/1234", ref.stableKey)
    }

    @Test
    fun malformedReferenceIsRejected() {
        assertNull(parseMomentObjectRef("mailbox-only"))
        assertNull(parseMomentObjectRef("/letter/1234"))
        assertNull(parseMomentObjectRef("infoset.mailbox//1234"))
    }
}
