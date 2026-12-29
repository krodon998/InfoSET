package com.infoset.home.core

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Local store tests inject JCA AES-GCM only as a test seam; archive suite is separate. */
class NativeHomeStoreTest {
    private class FixtureCrypto : HomeCrypto {
        override val suite="fixture-aes-gcm"
        private val random=SecureRandom()
        override fun randomKey()=ByteArray(32).also(random::nextBytes)
        override fun seal(key:ByteArray,aad:ByteArray,plaintext:ByteArray):ByteArray {
            val iv=ByteArray(12).also(random::nextBytes)
            val cipher=Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE,SecretKeySpec(key,"AES"),GCMParameterSpec(128,iv))
            cipher.updateAAD(aad);return iv+cipher.doFinal(plaintext)
        }
        override fun open(key:ByteArray,aad:ByteArray,ciphertext:ByteArray):ByteArray {
            require(ciphertext.size>=28)
            val cipher=Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE,SecretKeySpec(key,"AES"),GCMParameterSpec(128,ciphertext.copyOfRange(0,12)))
            cipher.updateAAD(aad);return cipher.doFinal(ciphertext.copyOfRange(12,ciphertext.size))
        }
    }
    private fun fields(vararg pairs:Pair<String,String?>)=JsonObject(pairs.associate{(k,v)->k to (v?.let(::JsonPrimitive)?:JsonNull)})
    private val letter=HomeKey("mailbox","Letter","source-mailbox:box/007:x")
    private val document=HomeKey("library","Document","book/007:x")
    private val mark=HomeKey("library","Mark","note-1")
    private val evidence=HomeKey("MEM","Evidence","dead")
    private val grant=HomeKey("library","GrantDecision","grant-1")
    private fun snapshot()=HomeSnapshot("home-fixture","lineage-fixture",1,null,1,9,100,"UTC",listOf(
        HomeRecord("sealed-mail","MAIL","Letter",key=letter,revision="l1",seq=1,op=HomeOp.LIVE,data=fields("sender" to "user","recipient" to "aire","unlockAtMs" to "200","openedAtMs" to null,"body" to "SECRET_LETTER_FIXTURE")),
        HomeRecord("shared","DOC","Document",key=document,revision="r1",seq=2,op=HomeOp.HISTORY,data=fields("owner" to "user","parentRevision" to null,"body" to "old chapter")),
        HomeRecord("shared","DOC","Document",key=document,revision="r2",seq=3,op=HomeOp.LIVE,data=fields("owner" to "user","parentRevision" to "r1","body" to "new chapter")),
        HomeRecord("shared","READ","Mark",key=mark,revision="m1",seq=4,op=HomeOp.LIVE,data=fields("owner" to "user","documentScope" to "library","documentId" to document.id,"documentRevision" to "r1","unit" to "utf16","start" to "0","end" to "3","anchor" to "old")),
        HomeRecord("user-private","MEM","Evidence",key=evidence,revision="gone",seq=5,op=HomeOp.PURGED,data=fields("reason" to "user deletion")),
        HomeRecord("shared","MODEL","ProviderCatalog",key=HomeKey("p1","ProviderCatalog","id1"),revision="v1",seq=6,op=HomeOp.LIVE,data=fields("owner" to "user","providerId" to "p1","modelId" to "id1","name" to "same name")),
        HomeRecord("shared","MODEL","ProviderCatalog",key=HomeKey("p2","ProviderCatalog","id1"),revision="v1",seq=7,op=HomeOp.LIVE,data=fields("owner" to "user","providerId" to "p2","modelId" to "id1","name" to "same name")),
        HomeRecord("shared","COST","UsageFact",key=HomeKey("billing","UsageFact","pending"),revision="v1",seq=8,op=HomeOp.LIVE,data=fields("owner" to "user","amount" to null,"currency" to "USD")),
        HomeRecord("shared","IAM","GrantDecision",key=grant,revision="g1",seq=9,op=HomeOp.LIVE,data=fields("owner" to "user","viewer" to "aire","targetScope" to document.scope,"targetKind" to document.kind,"targetId" to document.id,"expiresAtMs" to "500"))
    ))
    private fun fixture(block:(File,HomeCrypto,HomeSecrets,NativeHomeStore)->Unit) {
        val root=Files.createTempDirectory("native-home-store-test").toFile()
        val crypto=FixtureCrypto()
        val secrets=HomeSecrets(crypto.randomKey(),listOf("shared","sealed-mail","user-private").associateWith{crypto.randomKey()})
        try{block(root,crypto,secrets,NativeHomeStore(root,crypto,secrets))}finally{root.deleteRecursively()}
    }
    private fun fails(block:()->Unit){assertTrue(runCatching(block).isFailure)}
    @Test fun nativeWriteSealOpenPinRevokePurgeAndIndependentRestore()=fixture { root,crypto,secrets,store ->
        val first=snapshot();val r1=store.commit(first,null)
        assertNull(store.readRecord("aire",letter,null,200))
        assertNull(store.openLetter("aire",letter,199,r1))
        assertNull(store.openLetter("secretary",letter,201,r1))
        assertEquals("SECRET_LETTER_FIXTURE",store.readRecord("user",letter,null,100)?.data?.get("body")?.jsonPrimitive?.content)
        assertEquals("old chapter",store.readRecord("aire",document,"r1",150)?.data?.get("body")?.jsonPrimitive?.content)
        assertNull(store.readRecord("aire",document,null,500))
        assertNull(store.readRecord("user",evidence,null,150))
        assertTrue(root.walkTopDown().filter{it.isFile}.none{it.readBytes().toString(Charsets.ISO_8859_1).contains("SECRET_LETTER_FIXTURE")})
        val opened=store.openLetter("aire",letter,201,r1)!!
        assertEquals("201",opened.data.getValue("openedAtMs").jsonPrimitive.content)
        val after=store.readSnapshot()!!;val parent=HomeCodec.logicalRoot(after)
        assertEquals(opened,store.openLetter("aire",letter,202,parent))
        val oldGrant=after.records.single{it.key==grant}
        val rev3=after.records.single{it.key==document && it.revision=="r2"}.copy(
            revision="r3",seq=after.sequence+1,data=fields("owner" to "user","parentRevision" to "r2","body" to "third chapter"))
        val revoke=oldGrant.copy(revision="g2",seq=after.sequence+2,op=HomeOp.REVOKED)
        val next=after.copy(generation=after.generation+1,parent=parent,sequence=after.sequence+2,authorityEpoch=after.authorityEpoch+1,utcMs=202,records=after.records.map{if((it.key==document && it.revision=="r2") || it.key==grant) it.copy(op=HomeOp.HISTORY) else it}+rev3+revoke)
        fails{store.commit(next.copy(records=after.records+rev3+revoke),parent)}
        val root2=store.commit(next,parent)
        assertNull(store.readRecord("aire",document,"r1",203))
        assertEquals("old chapter",store.readRecord("user",document,"r1",203)?.data?.get("body")?.jsonPrimitive?.content)
        assertEquals("r1",store.readRecord("user",mark,null,203)?.data?.get("documentRevision")?.jsonPrimitive?.content)
        val other=File(root,"other-device")
        val target=NativeHomeStore(other,crypto,secrets)
        assertEquals(root2,target.restore(store.readSnapshot()!!,null))
        assertEquals(root2,HomeCodec.logicalRoot(target.readSnapshot()!!))
        val restored=target.readSnapshot()!!
        assertEquals(2,restored.records.filter{it.type=="ProviderCatalog"}.map{it.key}.distinct().size)
        assertEquals(JsonNull,restored.records.single{it.type=="UsageFact"}.data["amount"])
        assertNull(target.readRecord("aire",document,"r1",203))
        fails {store.restore(first,root2)}
        val revived=first.records.single{it.key==evidence}.copy(revision="revived",seq=next.sequence+1,op=HomeOp.LIVE,data=fields("owner" to "user","body" to "resurrected"))
        fails{store.commit(next.copy(generation=next.generation+1,parent=root2,sequence=next.sequence+1,records=next.records.filterNot{it.key==evidence}+revived),root2)}
    }
    @Test fun wrongKeyRaceAndInterruptedPointerCannotChangeActiveGeneration()=fixture { root,crypto,secrets,store ->
        val s=snapshot();val r=store.commit(s,null)
        val wrong=HomeSecrets(secrets.directoryKey,secrets.realmKeys+("sealed-mail" to crypto.randomKey()))
        fails{NativeHomeStore(root,crypto,wrong).readSnapshot()}
        fails{store.commit(s.copy(generation=2,parent="f".repeat(64),sequence=10), "f".repeat(64))}
        val new=s.copy(generation=2,parent=r,sequence=10,utcMs=101)
        // Add genuinely new record because metadata alone does not change logical root.
        val receipt=HomeRecord("shared","RUN","FrozenHistory",key=HomeKey("RUN","FrozenHistory","old-task"),revision="t1",seq=10,op=HomeOp.HISTORY,
            data=JsonObject(fields("owner" to "user","state" to "interrupted")+("historyOnly" to JsonPrimitive(true))))
        fails{store.commit(new.copy(records=s.records+receipt.copy(op=HomeOp.LIVE)),r)}
        fails{store.commit(new.copy(records=s.records+receipt),r){throw IOException("fixture pre-pointer failure")}}
        assertEquals(r,HomeCodec.logicalRoot(store.readSnapshot()!!))
        // Mutate an actual staged ciphertext after the sink is closed and
        // before the final generation verification. The old pointer remains.
        val predecessorDirs=root.listFiles()!!.filter{it.isDirectory}.toSet()
        fails{store.commit(new.copy(records=s.records+receipt),r){
            val staged=root.listFiles()!!.filter{it.isDirectory && it !in predecessorDirs}.single()
            val part=staged.listFiles()!!.first{it.name.startsWith("part-")}
            part.appendBytes(byteArrayOf(1))
        }}
        assertEquals(r,HomeCodec.logicalRoot(store.readSnapshot()!!))
        val committed=store.commit(new.copy(records=s.records+receipt),r)
        assertNotEquals(r,committed)
        assertTrue(predecessorDirs.all{it.isDirectory})
        assertEquals(JsonPrimitive(true),store.readRecord("user",receipt.key,null,102)?.data?.get("historyOnly"))
    }
}
