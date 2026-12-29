package me.rerere.rikkahub.data.ai

import kotlinx.coroutines.runBlocking
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.*
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.*
import org.junit.Test

class LedgerTemperatureAndConfigurationTest {
    @Test fun legacyNeedsCompleteOrderedIndexAndWholePageNotJustWinners() = runBlocking {
        val a = LedgerFact("a".repeat(32),"one","context","A/live")
        val b = LedgerFact("b".repeat(32),"two","context","B/live")
        val old = listOf(a.copy(sourceProof="A/cold"),b.copy(sourceProof="B/warm"))
        val live = listOf(a,b)
        fun material(f: LedgerFact) = f.ref+f.context+"\u0000"+f.sourceProof
        fun basis(xs:List<LedgerFact>) = memoryStamp(xs.joinToString("\n",transform=::material))
        val page = LedgerPage(basis(old),listOf(a.ref))
        val keys = old.map { memoryStamp(material(it)) }
        val variants = mapOf(a.ref to setOf("A/live","A/cold"),b.ref to setOf("B/live","B/warm"))
        assertEquals(listOf(a),migrateLedgerTemperatures(page,live,keys,::basis) { variants })
        assertNull(migrateLedgerTemperatures(page,live,keys.reversed(),::basis) { variants })
        assertNull(migrateLedgerTemperatures(page,live,keys.take(1),::basis) { variants })
        assertNull(migrateLedgerTemperatures(page.copy(basis="changed"),live,keys,::basis) { variants })
        assertNull(migrateLedgerTemperatures(page,live,keys,::basis) { variants - b.ref })
        assertNull(migrateLedgerTemperatures(page,listOf(a,b.copy(context="actually changed")),keys,::basis) { variants })
        assertNull(migrateLedgerTemperatures(page.copy(configuration="current"),live,keys,::basis) { variants })
    }

    @Test fun onlyEffectiveStageAndModelConfigurationCount() {
        val owner=Assistant()
        val m=Model(modelId="synthetic-a")
        val p=ProviderSetting.OpenAI(models=listOf(m),apiKey="fixture")
        val init=Settings(assistants=listOf(owner),providers=listOf(p),memoryModelId=m.id)
        fun sig(s: Settings, final: Boolean) = s.ledgerSelectionConfiguration(owner.id,final)
        val base=sig(init,false)
        assertEquals(base,sig(init.copy(providers=listOf(p.copy(apiKey="rotated fixture",name="display only"))),false))
        assertNotEquals(base,sig(init.copy(providers=listOf(p.copy(models=listOf(m.copy(modelId="synthetic-b"))))),false))
        assertNotEquals(base,sig(init.copy(providers=listOf(p.copy(baseUrl="https://offline.invalid/v1"))),false))
        val next=init.withTaskModelProfile(owner.id,TaskModelKey.MEMORY_DECISION,TaskModelProfile(maxOutputTokens=2048))
        assertEquals(base,sig(next,false)); assertNotEquals(sig(init,true),sig(next,true))
        assertEquals(base,sig(init.withTaskModelProfile(owner.id,TaskModelKey.DREAM,TaskModelProfile(contextTokens=8000)),false))
    }
}
