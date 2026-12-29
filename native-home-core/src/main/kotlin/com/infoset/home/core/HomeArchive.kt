package com.infoset.home.core

import kotlinx.serialization.json.*
import java.io.*
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class HomeArchiveReceipt(val archiveId:String,val profile:HomeProfile,val logicalRoot:String,
    val bytes:Long,val sha256:String)
class VerifiedHomeArchive internal constructor(val snapshot:HomeSnapshot,val receipt:HomeArchiveReceipt)

/** Bounded native-only FULL foundation. MOVE and SCOPE are distinct profiles
 * reserved by the v1 contract: no old source proof or scoped archive can enter
 * full activation. Recovery key material never appears in a ZIP entry. */
object HomeArchive {
    private val required=listOf("full-generation-v1","native-record-v1","realm-isolation-v1","history-only-v1")
    private const val MAX_ARCHIVE=96L*1024*1024
    private const val MAX_ENTRY=HomeCodec.MAX_REALM+8192
    private const val MAGIC="infoset.home"
    private const val PUBLICATION_LOCK=".infoset-native-archive-publish.lock"
    private val publicationMutex=Any()
    private val uuid=Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    private val digest=Regex("[0-9a-f]{64}")
    private val slotPattern=Regex("s/[0-9]{8}\\.bin")

    private fun b64(b:ByteArray)=Base64.getEncoder().encodeToString(b)
    private fun unb64(s:String):ByteArray {
        require(s.length<=MAX_ENTRY*2)
        return Base64.getDecoder().decode(s).also{require(b64(it)==s)}
    }
    private fun aad(id:String,purpose:String,handle:String="",slot:String="") =
        HomeCodec.canonical(JsonArray(listOf("infoset.home/1",id,purpose,handle,slot).map(::JsonPrimitive)))
    private fun handle(id:String,realm:String,key:ByteArray):String =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key,"HmacSHA256")); doFinal(aad(id,"recovery-handle",realm)).joinToString(""){"%02x".format(it)}
        }
    private fun sha(file:File):String {
        val md=MessageDigest.getInstance("SHA-256")
        file.inputStream().use{input-> val b=ByteArray(128*1024); while(true){val n=input.read(b);if(n<0)break;md.update(b,0,n)}}
        return md.digest().joinToString(""){"%02x".format(it)}
    }
    private fun checkFull(profile:HomeProfile) {
        require(profile==HomeProfile.FULL) { "PROFILE_NOT_IMPLEMENTED_OR_NOT_ACTIVATABLE" }
    }
    private fun zipEntry(output:ZipOutputStream,name:String,bytes:ByteArray) {
        val entry=ZipEntry(name);entry.method=ZipEntry.STORED;entry.size=bytes.size.toLong();entry.compressedSize=entry.size
        entry.crc=CRC32().apply{update(bytes)}.value
        // fixed DOS-compatible date, no file/actor names, directory entries or extra paths.
        entry.time=java.time.LocalDateTime.of(2000,1,1,0,0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        output.putNextEntry(entry);output.write(bytes);output.closeEntry()
    }
    private fun domainIndex(records:List<HomeRecord>):JsonArray = buildJsonArray {
        for((domain,rs) in records.groupBy{it.domain}.toSortedMap()) add(buildJsonObject {
            put("domain",domain);put("version",1);put("required",true);put("logicalRoot",HomeCodec.realmRoot(rs))
            fun count(op:HomeOp)=rs.count{it.op==op}.toString()
            put("counts",buildJsonObject {
                put("live",count(HomeOp.LIVE));put("history",(rs.count{it.op==HomeOp.HISTORY||it.op==HomeOp.REVOKED}).toString())
                put("trash",count(HomeOp.TRASH));put("purged",count(HomeOp.PURGED));put("unrestored",count(HomeOp.UNRESTORED))
                put("conflict","0");put("edges",rs.count{it.type=="Mark"||it.type=="GrantDecision"}.toString());put("assets","0")
            })
        })
    }
    private fun partitionHeader(s:HomeSnapshot,archiveId:String,realm:String,handle:String,rs:List<HomeRecord>,records:ByteArray) =
        buildJsonObject {
            put("homeId",s.homeId);put("archiveId",archiveId);put("generation",s.generation.toString());put("handle",handle)
            put("realm",realm);put("IAM",realm);put("policyRev",s.authorityEpoch.toString())
            put("domains",domainIndex(rs));put("requiredFeatures",JsonArray(required.map(::JsonPrimitive)))
            put("streams",buildJsonArray {add(buildJsonObject{
                put("id","records");put("type","RECORDS");put("length",records.size.toString());put("sha256",HomeCodec.hash(records))
            })})
            put("logicalRoot",HomeCodec.realmRoot(rs))
        }
    private fun packPartition(s:HomeSnapshot,id:String,realm:String,handle:String,rs:List<HomeRecord>):ByteArray {
        val records=HomeCodec.realmBytes(realm,rs);val meta=HomeCodec.canonical(partitionHeader(s,id,realm,handle,rs,records))
        try {
            require(meta.size.toLong()+records.size+4<=HomeCodec.MAX_REALM)
            return ByteArrayOutputStream().also{b->DataOutputStream(b).use{it.writeInt(meta.size);it.write(meta);it.write(records)}}.toByteArray()
        } finally {records.fill(0);meta.fill(0)}
    }
    private fun unpackPartition(s:HomeSnapshot,archiveId:String,realm:String,handle:String,bytes:ByteArray):List<HomeRecord> {
        val input=DataInputStream(bytes.inputStream());val len=input.readInt();require(len in 1..HomeCodec.MAX_RECORD && len<=input.available())
        val meta=ByteArray(len).also(input::readFully);val records=input.readBytes()
        try {
            val rs=HomeCodec.decodeRealm(records,realm)
            // Recompute the full encrypted partition header, including counts,
            // stream hashes and policy epoch. No missing/extra fields tolerated.
            val expected=HomeCodec.canonical(partitionHeader(s,archiveId,realm,handle,rs,records))
            require(expected.contentEquals(meta)) { "PARTITION_INVARIANTS" }
            return rs
        } finally {meta.fill(0);records.fill(0)}
    }
    fun write(snapshot:HomeSnapshot,profile:HomeProfile,recovery:HomeSecrets,output:File,crypto:HomeCrypto=JcaHomeCrypto):HomeArchiveReceipt {
        checkFull(profile);HomeDomainRules.validate(snapshot); require(!output.exists() && output.parentFile?.isDirectory==true)
        val root=HomeCodec.logicalRoot(snapshot)
        val grouped=snapshot.records.groupBy{it.realm}
        val keys=recovery.realmKeys; val directory=recovery.directoryKey
        require(grouped.keys==keys.keys)
        val archiveId=UUID.randomUUID().toString()
        val dataKey=crypto.randomKey()
        val slots=mutableListOf<Pair<String,ByteArray>>()
        val entries=mutableListOf<JsonObject>()
        var totalBytes=0L
        val temp=File.createTempFile("home-archive-", ".partial",output.parentFile)
        try {
            val wrap=crypto.seal(directory,aad(archiveId,"manifest-key-wrap"),dataKey)
            val header=HomeCodec.canonical(buildJsonObject{
                put("format",MAGIC);put("major",1);put("minor",0);put("archiveId",archiveId);put("suite",crypto.suite)
                put("manifestKeyWrap",b64(wrap))
            })
            val ordered=keys.keys.map{it to handle(archiveId,it,keys.getValue(it))}.sortedBy{it.second}
            require(ordered.map{it.second}.distinct().size==ordered.size)
            for((index,pair) in ordered.withIndex()) {
                val (realm,h)=pair;val slot="s/%08d.bin".format(index+1)
                val realmKey=crypto.randomKey();val clear=packPartition(snapshot,archiveId,realm,h,grouped.getValue(realm))
                val ciphertext:ByteArray;val keyWrap:ByteArray
                try {
                    ciphertext=crypto.seal(realmKey,aad(archiveId,"partition",h,slot),clear)
                    keyWrap=crypto.seal(keys.getValue(realm),aad(archiveId,"partition-key-wrap",h,slot),realmKey)
                } finally {realmKey.fill(0);clear.fill(0)}
                require(ciphertext.size<=MAX_ENTRY)
                totalBytes=Math.addExact(totalBytes,ciphertext.size.toLong());require(totalBytes<=MAX_ARCHIVE)
                slots += slot to ciphertext
                entries += buildJsonObject {
                    put("handle",h);put("codec",crypto.suite);put("required",true);put("keyWrap",b64(keyWrap))
                    put("chunks",buildJsonArray{add(buildJsonObject{put("slot",slot);put("size",ciphertext.size.toString());put("sha256",HomeCodec.hash(ciphertext))})})
                }
            }
            val manifest=HomeCodec.canonical(buildJsonObject {
                put("format",MAGIC);put("major",1);put("minor",0);put("archiveId",archiveId);put("homeId",snapshot.homeId)
                put("profile",profile.name);put("generation",snapshot.generation.toString());put("parent",snapshot.parent?.let(::JsonPrimitive)?:JsonNull)
                put("lineage",snapshot.lineage);put("cutoff",buildJsonObject{put("sequence",snapshot.sequence.toString());put("utcMs",snapshot.utcMs.toString());put("zone",snapshot.zone);put("authorityEpoch",snapshot.authorityEpoch.toString())})
                put("requiredFeatures",JsonArray(required.map(::JsonPrimitive)));put("partitions",JsonArray(entries))
                put("operations","HISTORY_ONLY");put("inputProof",JsonNull)
            })
            val sealedManifest=try{crypto.seal(dataKey,header,manifest)}finally{manifest.fill(0)}
            FileOutputStream(temp).use{raw ->
                ZipOutputStream(BufferedOutputStream(raw)).use { zip ->
                    zipEntry(zip,"format.json",header);zipEntry(zip,"manifest.bin",sealedManifest)
                    for((name,bytes) in slots)zipEntry(zip,name,bytes)
                }
            }
            RandomAccessFile(temp,"rw").use{it.fd.sync()};require(temp.length()<=MAX_ARCHIVE)
            // Re-read and fully authenticate the actual staged archive before publication.
            val verified=read(temp,recovery,crypto);require(verified.receipt.logicalRoot==root && verified.snapshot==snapshot.copy(records=HomeCodec.sorted(snapshot.records)))
            publishVerified(temp,output,verified.receipt)
            return verified.receipt
        } finally { dataKey.fill(0);directory.fill(0);keys.values.forEach{it.fill(0)};temp.delete() }
    }

    /** All publishers cooperate in a private, caller-owned directory. Android
     * SELinux can deny hard links; use same-directory atomic rename instead.
     * Java ATOMIC_MOVE may overwrite a destination, so a stable cross-process
     * lock plus an absence check immediately before rename are mandatory.
     * Never use this protocol in a shared/untrusted SAF or external directory.
     * If a post-publication sync fails, leave the complete file for explicit
     * readback (commit uncertain), rather than deleting a possible success. */
    internal fun publishVerified(staged:File, output:File, receipt:HomeArchiveReceipt) {
        synchronized(publicationMutex) {
            val parent=requireNotNull(output.parentFile).canonicalFile
            require(parent.isDirectory && !Files.isSymbolicLink(output.parentFile.toPath()))
            require(staged.parentFile?.canonicalFile==parent && staged.name!=output.name &&
                output.name!=PUBLICATION_LOCK && staged.name!=PUBLICATION_LOCK)
            val source=File(parent,staged.name).toPath()
            val dest=File(parent,output.name).toPath()
            val lock=File(parent,PUBLICATION_LOCK).toPath()
            val noFollow=java.nio.file.LinkOption.NOFOLLOW_LINKS
            // Keep this lock inode for the lifetime of the private namespace.
            // Deleting/recreating it could split concurrent processes' locks.
            java.nio.channels.FileChannel.open(lock,java.nio.file.StandardOpenOption.CREATE,
                java.nio.file.StandardOpenOption.WRITE,noFollow).use { channel ->
                channel.lock().use {
                    require(Files.isRegularFile(source,noFollow) &&
                        Files.notExists(dest,noFollow)) { "ARCHIVE_DESTINATION_OCCUPIED" }
                    val tempFile=source.toFile()
                    require(tempFile.length()==receipt.bytes && sha(tempFile)==receipt.sha256) { "ARCHIVE_STAGE_CHANGED" }
                    // The lock spans the final check, move, directory sync and
                    // readback. No copy/move fallback may expose a partial ZIP.
                    require(Files.notExists(dest,noFollow)) { "ARCHIVE_DESTINATION_OCCUPIED" }
                    Files.move(source,dest,java.nio.file.StandardCopyOption.ATOMIC_MOVE)
                    java.nio.channels.FileChannel.open(parent.toPath(),java.nio.file.StandardOpenOption.READ).use { it.force(true) }
                    val committed=dest.toFile()
                    require(Files.isRegularFile(dest,noFollow) &&
                        committed.length()==receipt.bytes && sha(committed)==receipt.sha256) { "ARCHIVE_COMMIT_UNCERTAIN" }
                }
            }
        }
    }

    private fun readZip(input:File, expectedSha:String):Map<String,ByteArray> {
        require(input.isFile && input.length() in 1..MAX_ARCHIVE)
        val entries=linkedMapOf<String,ByteArray>();var total=0L
        val metadata=mutableListOf<Triple<String,Long,Long>>()
        fun acceptable(name:String)=name=="format.json"||name=="manifest.bin"||slotPattern.matches(name)
        ZipFile(input).use { zip ->
            val enumeration=zip.entries()
            while(enumeration.hasMoreElements()) {
                val e=enumeration.nextElement();require(acceptable(e.name)&&!entries.containsKey(e.name)&&!e.isDirectory&&e.method==ZipEntry.STORED)
                require(e.size in 1..MAX_ENTRY.toLong() && e.size==e.compressedSize && entries.size<34)
                total=Math.addExact(total,e.size);require(total<=MAX_ARCHIVE)
                val b=zip.getInputStream(e).use{stream->val data=ByteArray(e.size.toInt());DataInputStream(stream).readFully(data);require(stream.read()==-1);data}
                require(CRC32().apply{update(b)}.value==e.crc)
                entries[e.name]=b;metadata+=Triple(e.name,e.size,e.crc)
            }
        }
        // Independently inspect local headers/order/lengths; archive is never extracted.
        ZipInputStream(input.inputStream().buffered()).use { zip ->
            for((name,size,crc) in metadata) {
                val e=requireNotNull(zip.nextEntry);require(e.name==name&&e.method==ZipEntry.STORED&&e.size==size&&e.crc==crc)
                val b=ByteArray(size.toInt());DataInputStream(zip).readFully(b);require(zip.read()==-1&&b.contentEquals(entries.getValue(name)));zip.closeEntry()
            }
            require(zip.nextEntry==null)
        }
        require(entries.keys.take(2)==listOf("format.json","manifest.bin"))
        require(entries.keys.drop(2)==(1 until entries.size-1).map{"s/%08d.bin".format(it)})
        // The foundation defines an exact canonical STORE container. Rebuild
        // normalized structure to a hashing sink: extra/local/central fields,
        // ZIP comments, hostile attributes, trailing bytes and ambiguous headers
        // cannot survive the equality check. Nothing is extracted.
        val md=MessageDigest.getInstance("SHA-256")
        val sink=object:OutputStream(){override fun write(b:Int){};override fun write(b:ByteArray,off:Int,len:Int){}}
        ZipOutputStream(java.security.DigestOutputStream(sink,md)).use { out ->
            entries.forEach{(name,bytes)->zipEntry(out,name,bytes)}
        }
        require(md.digest().joinToString(""){"%02x".format(it)}==expectedSha){"NON_CANONICAL_ZIP"}
        return entries
    }
    fun read(input:File,recovery:HomeSecrets,crypto:HomeCrypto=JcaHomeCrypto):VerifiedHomeArchive {
        require(input.isFile && !Files.isSymbolicLink(input.toPath()) && input.length() in 1..MAX_ARCHIVE)
        val initialSha=sha(input);val initialBytes=input.length();val zip=readZip(input,initialSha)
        val headerBytes=zip.getValue("format.json");val header=HomeCodec.parseCanonical(headerBytes).jsonObject
        HomeCodec.fields(header,"format","major","minor","archiveId","suite","manifestKeyWrap")
        require(HomeCodec.string(header,"format")==MAGIC&&HomeCodec.int(header,"major")==1&&HomeCodec.int(header,"minor")==0&&HomeCodec.string(header,"suite")==crypto.suite)
        val id=HomeCodec.string(header,"archiveId");require(uuid.matches(id))
        val directory=recovery.directoryKey;val keys=recovery.realmKeys
        try {
            val dk=crypto.open(directory,aad(id,"manifest-key-wrap"),unb64(HomeCodec.string(header,"manifestKeyWrap")));require(dk.size==32)
            val clear=try{crypto.open(dk,headerBytes,zip.getValue("manifest.bin"))}finally{dk.fill(0)}
            try {
                val m=HomeCodec.parseCanonical(clear).jsonObject
                HomeCodec.fields(m,"format","major","minor","archiveId","homeId","profile","generation","parent","lineage","cutoff","requiredFeatures","partitions","operations","inputProof")
                require(HomeCodec.string(m,"format")==MAGIC&&HomeCodec.int(m,"major")==1&&HomeCodec.int(m,"minor")==0&&HomeCodec.string(m,"archiveId")==id)
                val profile=HomeProfile.valueOf(HomeCodec.string(m,"profile"));checkFull(profile)
                require(m["requiredFeatures"]==JsonArray(required.map(::JsonPrimitive)) && m["inputProof"]==JsonNull && HomeCodec.string(m,"operations")=="HISTORY_ONLY")
                val cutoff=m.getValue("cutoff").jsonObject;HomeCodec.fields(cutoff,"sequence","utcMs","zone","authorityEpoch")
                val s=HomeSnapshot(HomeCodec.string(m,"homeId"),HomeCodec.string(m,"lineage"),HomeCodec.number(m,"generation"),HomeCodec.nullable(m,"parent"),
                    HomeCodec.number(cutoff,"authorityEpoch"),HomeCodec.number(cutoff,"sequence"),HomeCodec.number(cutoff,"utcMs"),HomeCodec.string(cutoff,"zone"),emptyList())
                val keyed=keys.keys.associateBy{handle(id,it,keys.getValue(it))};require(keyed.size==keys.size)
                val partitions=m.getValue("partitions").jsonArray;require(partitions.size==keys.size&&partitions.size==zip.size-2)
                val seen=mutableSetOf<String>();val all=mutableListOf<HomeRecord>()
                for((index,v) in partitions.withIndex()) {
                    val p=v.jsonObject;HomeCodec.fields(p,"handle","codec","required","chunks","keyWrap")
                    val h=HomeCodec.string(p,"handle");require(digest.matches(h)&&seen.add(h)&&HomeCodec.string(p,"codec")==crypto.suite&&p["required"]==JsonPrimitive(true))
                    val realm=requireNotNull(keyed[h]){"MISSING_RECOVERY_AUTHORITY"}
                    val chunk=p.getValue("chunks").jsonArray.single().jsonObject;HomeCodec.fields(chunk,"slot","size","sha256")
                    val slot=HomeCodec.string(chunk,"slot");require(slot=="s/%08d.bin".format(index+1))
                    val bytes=zip.getValue(slot);require(bytes.size.toLong()==HomeCodec.number(chunk,"size")&&HomeCodec.hash(bytes)==HomeCodec.string(chunk,"sha256"))
                    val rk=crypto.open(keys.getValue(realm),aad(id,"partition-key-wrap",h,slot),unb64(HomeCodec.string(p,"keyWrap")))
                    require(rk.size==32);val body=try{crypto.open(rk,aad(id,"partition",h,slot),bytes)}finally{rk.fill(0)}
                    try{all+=unpackPartition(s,id,realm,h,body);require(all.size<=HomeCodec.MAX_RECORDS)}finally{body.fill(0)}
                }
                require(seen==keyed.keys)
                val result=s.copy(records=HomeCodec.sorted(all));HomeDomainRules.validate(result)
                require(input.length()==initialBytes&&sha(input)==initialSha){"ARCHIVE_CHANGED"}
                return VerifiedHomeArchive(result,HomeArchiveReceipt(id,profile,HomeCodec.logicalRoot(result),initialBytes,initialSha))
            } finally {clear.fill(0)}
        } finally {directory.fill(0);keys.values.forEach{it.fill(0)}}
    }
}
