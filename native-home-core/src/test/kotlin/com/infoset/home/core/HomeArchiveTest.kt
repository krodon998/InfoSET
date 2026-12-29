package com.infoset.home.core

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class HomeArchiveTest {
    private val crypto=JcaHomeCrypto
    private fun secrets()=HomeSecrets(crypto.randomKey(),mapOf("a" to crypto.randomKey(),"b" to crypto.randomKey()))
    private val r1=HomeRecord("a","DOC","Document",key=HomeKey("scope","Document","same"),revision="r1",seq=1,op=HomeOp.LIVE,
        data=buildJsonObject{put("owner","u");put("parentRevision",JsonNull);put("body","SYNTHETIC-PRIVATE-A")})
    private val r2=HomeRecord("b","MEM","Evidence",key=HomeKey("scope","Evidence","same"),revision="r1",seq=2,op=HomeOp.LIVE,
        data=buildJsonObject{put("owner","a");put("body","SYNTHETIC-PRIVATE-B")})
    private fun snapshot()=HomeSnapshot("home-gold","lineage-gold",1,null,1,2,1,"UTC",listOf(r2,r1))
    @Test fun canonicalGoldAndStrictRejection() {
        val bytes=requireNotNull(javaClass.getResourceAsStream("/gold/record-v1.json")).readBytes()
        val digest=requireNotNull(javaClass.getResourceAsStream("/gold/record-v1.sha256")).bufferedReader().readText().trim()
        assertEquals(digest,HomeCodec.hash(bytes));assertArrayEquals(bytes,HomeCodec.recordBytes(HomeCodec.decodeRecord(bytes)))
        for(b in listOf("""{"a":1,"a":1}""".toByteArray(),"""{"a":1.0}""".toByteArray(),
            """{"a":1e1}""".toByteArray(),"""{"a":-0}""".toByteArray(),"""{"a":9007199254740992}""".toByteArray(),
            """{"b":1,"a":2}""".toByteArray(),"""{"a":"\ud800"}""".toByteArray(),byteArrayOf(0xc0.toByte(),0x80.toByte()))) {
            assertTrue(runCatching{HomeCodec.parseCanonical(b)}.isFailure)
        }
        assertEquals(HomeCodec.logicalRoot(snapshot()),HomeCodec.logicalRoot(snapshot().copy(records=listOf(r1,r2),utcMs=55)))
        assertNotEquals(HomeCodec.logicalRoot(snapshot()),HomeCodec.logicalRoot(snapshot().copy(authorityEpoch=2)))
        assertTrue(runCatching{HomeCodec.validate(snapshot().copy(records=listOf(r1,r2,r1.copy(seq=3))))}.isFailure)
    }

    @Test fun privatePublicationNeverOverwritesConcurrentWinnerAndRejectsChangedStaging() {
        val root=Files.createTempDirectory("home-archive-publish").toFile()
        try { secrets().use { rec ->
            val target=File(root,"same.zip")
            val start=java.util.concurrent.CountDownLatch(2)
            val gate=java.util.concurrent.CountDownLatch(1)
            val pool=java.util.concurrent.Executors.newFixedThreadPool(2)
            try {
                val results=List(2) {
                    pool.submit<Result<HomeArchiveReceipt>> {
                        start.countDown()
                        check(gate.await(10,java.util.concurrent.TimeUnit.SECONDS))
                        runCatching { HomeArchive.write(snapshot(),HomeProfile.FULL,rec,target) }
                    }
                }
                assertTrue(start.await(10,java.util.concurrent.TimeUnit.SECONDS));gate.countDown()
                val completed=results.map { it.get(30,java.util.concurrent.TimeUnit.SECONDS) }
                assertEquals(1,completed.count{it.isSuccess})
                val winner=completed.single{it.isSuccess}.getOrThrow()
                assertEquals(winner,HomeArchive.read(target,rec).receipt)
                val unchanged=target.readBytes()
                assertTrue(runCatching{HomeArchive.write(snapshot(),HomeProfile.FULL,rec,target)}.isFailure)
                assertArrayEquals(unchanged,target.readBytes())
                assertFalse(root.listFiles().orEmpty().any{it.name.startsWith("home-archive-") && it.name.endsWith(".partial")})

                val altered=File(root,"tampered.partial").apply { writeBytes(unchanged+byteArrayOf(1)) }
                val absent=File(root,"absent.zip")
                assertTrue(runCatching{HomeArchive.publishVerified(altered,absent,winner)}.isFailure)
                assertFalse(absent.exists())
                assertArrayEquals(unchanged,target.readBytes())
                altered.delete()
            } finally { pool.shutdownNow() }
        } } finally {root.deleteRecursively()}
    }

    @Test fun fullTwiceIndependentCiphertextsWithIdenticalLogicalRootAndNoAuthorityLeak() {
        val root=Files.createTempDirectory("home-archive-test").toFile()
        try { secrets().use { rec ->
            val a=File(root,"a.zip");val b=File(root,"b.zip")
            val s=snapshot()
            val first=HomeArchive.write(s,HomeProfile.FULL,rec,a)
            val second=HomeArchive.write(s,HomeProfile.FULL,rec,b)
            assertEquals(first.logicalRoot,second.logicalRoot);assertNotEquals(first.sha256,second.sha256);assertNotEquals(first.archiveId,second.archiveId)
            assertEquals(HomeCodec.sorted(s.records),HomeArchive.read(a,rec).snapshot.records)
            assertFalse(a.readBytes().toString(Charsets.ISO_8859_1).contains("SYNTHETIC-PRIVATE"))
            for (profile in listOf(HomeProfile.MOVE,HomeProfile.SCOPE)) {
                val rejected=File(root,profile.name+".zip")
                assertTrue(runCatching{HomeArchive.write(s,profile,rec,rejected)}.isFailure)
                assertFalse(rejected.exists())
            }
            val original=a.readBytes()
            assertTrue(runCatching{HomeArchive.write(s,HomeProfile.FULL,rec,a)}.isFailure)
            assertArrayEquals(original,a.readBytes())
            HomeSecrets(rec.directoryKey,mapOf("a" to rec.realmKey("a"), "b" to crypto.randomKey())).use{ wrong ->
                assertTrue(runCatching{HomeArchive.read(a,wrong)}.isFailure)
            }
            HomeSecrets(rec.directoryKey,mapOf("a" to rec.realmKey("a"))).use{missing->
                assertTrue(runCatching{HomeArchive.read(a,missing)}.isFailure)
            }
            val altered=File(root,"tampered.zip")
            altered.writeBytes(original.copyOf().also{it[it.size/2]=(it[it.size/2].toInt() xor 1).toByte()})
            assertTrue(runCatching{HomeArchive.read(altered,rec)}.isFailure)
            altered.writeBytes(original+byteArrayOf(0))
            assertTrue(runCatching{HomeArchive.read(altered,rec)}.isFailure)
            altered.writeBytes(original.copyOf(original.size-1))
            assertTrue(runCatching{HomeArchive.read(altered,rec)}.isFailure)
        } } finally {root.deleteRecursively()}
    }
}
