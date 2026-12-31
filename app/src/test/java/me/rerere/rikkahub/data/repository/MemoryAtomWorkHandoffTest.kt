package me.rerere.rikkahub.data.repository

import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.*
import org.junit.Test

class MemoryAtomWorkHandoffTest {
    private val actor = Assistant(name="A", enableMemory=true, atomizationEnabled=true, atomizationModelEnabled=true)
    private val raw = "这是一份已经完成的真实批次交接摘要。".repeat(12)
    private val cursor = AtomCursor(position=2, anchor="second", digest=raw, paused=true, batchNumber=1)
    private fun line(id:String, text:String, speaker:String? = null):EvidenceLine {
        val src="window#$id"
        return EvidenceLine(src,text,speaker,atomDigest("$src/${if(speaker==null) "USER" else "ASSISTANT"}/$text"))
    }
    private fun result(rows:Map<Int,EvidenceLine>) = WindowDigest(raw,rows.mapValues { listOf(it.value.text) })
    @Test fun scopeAndRevisionsRecheckedAndOnlyCurrentWirePriorMayShrink() {
        val rows = mapOf(0 to line("first","我们约在周一去植物园。"),1 to line("second","下午另带一把遮阳伞。","A"))
        val k = listOf("first","second","next")
        val h = requireNotNull(buildAtomHandoff(actor,"window",cursor,0,rows,result(rows)))
        assertFalse(h.selected)
        fun get(a:Assistant=actor,c:AtomCursor=cursor,w:String="window",keys:List<String> = k) =
            resolveAtomHandoff(a,w,c,h,keys) { rows[it] }
        val compressed = requireNotNull(get())
        assertTrue(compressed.indexOf("周一") < compressed.indexOf("遮阳伞"))
        assertTrue(compressed.length < raw.length)
        assertEquals("", atomHandoffPrior(h,compressed))
        assertEquals("", atomHandoffPrior(null,null))
        assertEquals(compressed,atomExtractionInput("",atomHandoffPrior(h.copy(selected=true),compressed),
            buildJsonArray {}).getValue("previous").jsonPrimitive.content)
        assertNull(get(actor.copy(isSecretary=true)))
        assertNull(get(Assistant(enableMemory=true,atomizationEnabled=true,atomizationModelEnabled=true)))
        assertNull(get(w="elsewhere"))
        assertNull(get(c=cursor.copy(inputEpoch="reset")))
        assertNull(get(c=cursor.copy(digest=raw+"!")))
        assertNull(get(keys=listOf("edited","second","next")))
        assertEquals("",atomHandoffPrior(h.copy(selected=true),null))
    }

    @Test fun clippedRevokedSensitiveAmbiguousOrNotActuallySelectedNeverCreateACompactRecord() {
        val l=line("first","我们约在周一去植物园。")
        for (l2 in listOf(l.copy(text="周一去植物园"),line("first","验证码为 123456"),
                line("first","我喜欢这个"),line("first","我正在写一份很长的说明。".repeat(25)))) {
            val rows=mapOf(0 to l2)
            assertNull(buildAtomHandoff(actor,"window",cursor,0,rows,result(rows)))
        }
        val rows=mapOf(0 to l)
        assertNull(buildAtomHandoff(actor,"window",cursor,0,rows,WindowDigest(raw,emptyMap())))
        assertNull(buildAtomHandoff(actor,"window",cursor,0,rows,WindowDigest(raw,mapOf(0 to listOf(l.text)),localOnly=true)))
        assertNull(buildAtomHandoff(actor,"window",cursor.copy(digest="很短"),0,rows,result(rows)))
    }
}
