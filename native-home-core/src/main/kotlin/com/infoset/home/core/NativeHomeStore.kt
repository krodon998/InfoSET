package com.infoset.home.core

import kotlinx.serialization.json.*
import java.io.*
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.READ
import java.security.MessageDigest
import java.util.UUID

/**
 * Bounded native object store, independent of the old APK, Room and converter.
 * Caller is responsible for authenticating an actor before invoking business APIs.
 * The full snapshot path is a privileged recovery operation, not a reader API.
 * A local atomic pointer is not a hardware-backed anti-rollback counter.
 */
class NativeHomeStore(
    private val root: File,
    private val crypto: HomeCrypto,
    private val secrets: HomeSecrets,
) {
    companion object {
        private const val MAX = 16 * 1024 * 1024
        private val pointerAad = "infoset.home/local-pointer/1".toByteArray()
        private val processLock = Any()
    }
    private val active = File(root, "active.bin")
    private fun checkDirectory(dir: File) {
        require(!Files.isSymbolicLink(dir.toPath()))
        require(dir.isDirectory || dir.mkdirs())
    }
    private fun bytes(file: File): ByteArray {
        require(file.isFile && !Files.isSymbolicLink(file.toPath()) && file.length() in 1..(MAX + 65536).toLong())
        return file.readBytes().also { require(it.size <= MAX + 65536) }
    }
    private fun syncDir(dir: File) {
        FileChannel.open(dir.toPath(), READ).use { it.force(true) }
    }
    private fun syncedWrite(file: File, data: ByteArray) {
        require(!file.exists() && !Files.isSymbolicLink(file.toPath()))
        FileOutputStream(file).use { out -> out.write(data); out.fd.sync() }
    }
    private fun sha(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun framed(write: DataOutputStream.() -> Unit): ByteArray =
        ByteArrayOutputStream().let { buffer -> DataOutputStream(buffer).use(write); buffer.toByteArray().also { require(it.size <= MAX) } }
    private fun DataOutputStream.field(bytes: ByteArray) { require(bytes.size <= MAX); writeInt(bytes.size); write(bytes) }
    private fun DataInputStream.field(): ByteArray {
        val size = readInt(); require(size in 0..MAX && size <= available())
        return ByteArray(size).also(::readFully)
    }
    private fun DataOutputStream.text(value:String) = field(value.toByteArray(Charsets.UTF_8))
    private fun DataInputStream.text(): String = field().toString(Charsets.UTF_8)
    private fun <T> locked(action:()->T): T = synchronized(processLock) {
        checkDirectory(root)
        val lock = File(root, "writer.lock")
        require(!Files.isSymbolicLink(lock.toPath()))
        RandomAccessFile(lock, "rw").use { f -> f.channel.lock().use { action() } }
    }
    private fun <T> withKey(key:ByteArray, action:(ByteArray)->T):T =
        try { action(key) } finally { key.fill(0) }
    private fun <T> withDirectory(action:(ByteArray)->T):T = withKey(secrets.directoryKey,action)
    private fun <T> withRealm(realm:String,action:(ByteArray)->T):T =
        withKey(secrets.realmKey(realm),action)
    private fun decodePointer(file:File):Index {
        val plaintext=withDirectory {key->crypto.open(key,pointerAad,bytes(file))}
        return try {decodeIndex(plaintext)} finally {plaintext.fill(0)}
    }

    private data class Entry(val realm:String,val slot:String,val digest:String)
    private data class Index(val name:String,val root:String,val metadata:ByteArray,val entries:List<Entry>)
    private fun aad(name:String, root:String, realm:String, slot:String): ByteArray = framed {
        text("infoset.home/local-realm/1"); text(name); text(root); text(realm); text(slot)
    }
    private fun encodeIndex(index:Index):ByteArray = framed {
        text(index.name); text(index.root); field(index.metadata); writeInt(index.entries.size)
        index.entries.forEach { text(it.realm);text(it.slot);text(it.digest) }
    }
    private fun decodeIndex(raw:ByteArray):Index = DataInputStream(raw.inputStream()).use {
        val name=it.text();require(UUID.fromString(name).toString()==name)
        val root=it.text();require(root.matches(Regex("[0-9a-f]{64}")))
        val metadata=it.field(); val size=it.readInt();require(size in 1..256)
        val entries=List(size){ i ->
            Entry(it.text(),it.text(),it.text()).also { e ->
                require(e.slot == "part-${i+1}.bin" && e.digest.matches(Regex("[0-9a-f]{64}")))
            }
        }
        require(entries.map{e->e.realm}.toSet().size==size && it.available()==0)
        Index(name,root,metadata,entries)
    }
    private fun readUnlocked():HomeSnapshot? {
        if (!active.exists()) { require(!Files.isSymbolicLink(active.toPath())); return null }
        return verifyGeneration(decodePointer(active))
    }
    private fun verifyGeneration(index:Index):HomeSnapshot {
        val dir=File(root,index.name);require(dir.isDirectory && !Files.isSymbolicLink(dir.toPath()))
        val records=index.entries.flatMap { e ->
            val ciphertext=bytes(File(dir,e.slot));require(sha(ciphertext)==e.digest)
            val clear=withRealm(e.realm){key->crypto.open(key,aad(index.name,index.root,e.realm,e.slot),ciphertext)}
            try { DataInputStream(clear.inputStream()).use { input ->
                val count=input.readInt();require(count in 1..100000)
                List(count){HomeCodec.decodeRecord(input.field()).also { r->require(r.realm==e.realm)}}.also { require(input.available()==0) }
            }} finally { clear.fill(0) }
        }
        return HomeCodec.decodeSnapshotMetadata(index.metadata,HomeCodec.sorted(records)).also {
            validate(it); require(HomeCodec.logicalRoot(it)==index.root)
        }
    }

    /** Recovery/backup privilege requires every independently held realm key. */
    fun readSnapshot():HomeSnapshot? = locked { readUnlocked() }
    fun commit(snapshot:HomeSnapshot,expectedRoot:String?,beforePointer:()->Unit={}):String =
        locked { commitUnlocked(snapshot,expectedRoot,beforePointer) }
    fun restore(snapshot:HomeSnapshot,expectedRoot:String?,beforePointer:()->Unit={}):String =
        locked { commitUnlocked(snapshot,expectedRoot,beforePointer) }
    private fun commitUnlocked(next:HomeSnapshot,expectedRoot:String?,beforePointer:()->Unit):String {
        validate(next); val previous=readUnlocked()
        val oldRoot=previous?.let(HomeCodec::logicalRoot)
        require(oldRoot==expectedRoot) { "FORK" }
        val nextRoot=HomeCodec.logicalRoot(next)
        if(oldRoot==nextRoot) { require(previous!=null && previous.homeId==next.homeId && previous.lineage==next.lineage); return nextRoot }
        if(previous!=null) validateTransition(previous,next,oldRoot!!)
        val name=UUID.randomUUID().toString()
        val dir=File(root,name); require(dir.mkdir())
        val temp=File(root,"pointer-${UUID.randomUUID()}.tmp")
        var pointerMoved=false
        try {
            val entries=next.records.groupBy{it.realm}.toSortedMap().entries.mapIndexed { i,e->
                val slot="part-${i+1}.bin"
                val clear=framed { writeInt(e.value.size); HomeCodec.sorted(e.value).forEach { field(HomeCodec.recordBytes(it)) } }
                val ciphertext=try { withRealm(e.key){key->crypto.seal(key,aad(name,nextRoot,e.key,slot),clear)} } finally { clear.fill(0) }
                syncedWrite(File(dir,slot),ciphertext)
                Entry(e.key,slot,sha(ciphertext))
            }
            syncDir(dir); syncDir(root)
            val index=encodeIndex(Index(name,nextRoot,HomeCodec.snapshotMetadata(next),entries))
            val cipher=try {withDirectory{key->crypto.seal(key,pointerAad,index)}}finally{index.fill(0)}
            syncedWrite(temp,cipher)
            // Verify actual staged pointer bytes, every encrypted realm, metadata,
            // and the domain invariants before publishing the generation.
            beforePointer()
            val verified=verifyGeneration(decodePointer(temp))
            require(verified==next.copy(records=HomeCodec.sorted(next.records)))
            Files.move(temp.toPath(),active.toPath(),ATOMIC_MOVE,REPLACE_EXISTING)
            pointerMoved=true
            syncDir(root)
            require(HomeCodec.logicalRoot(requireNotNull(readUnlocked()))==nextRoot)
            // Retain encrypted predecessor until explicit verified cleanup.
            // The sole active pointer is authoritative; no fallback/scan
            // selection may resurrect an old candidate. Physical erasure
            // and hardware-backed anti-rollback require later platform policy.
            return nextRoot
        } finally {
            temp.delete()
            if(!pointerMoved) dir.deleteRecursively()
        }
    }
    private fun obj(r:HomeRecord,name:String):JsonElement = requireNotNull(r.data[name]) {"INVALID_RECORD"}
    private fun string(r:HomeRecord,name:String):String = obj(r,name).jsonPrimitive.also{require(it.isString)}.content
    private fun optional(r:HomeRecord,name:String):String? = obj(r,name).let{if(it==JsonNull)null else it.jsonPrimitive.also{p->require(p.isString)}.content}
    private fun time(value:String):Long = value.toLong().also{require(it>=0 && it.toString()==value)}
    private fun latest(snapshot:HomeSnapshot,key:HomeKey):HomeRecord? =
        snapshot.records.filter{it.key==key}.maxByOrNull{it.seq}
    private fun available(r:HomeRecord):Boolean = r.op==HomeOp.LIVE || r.op==HomeOp.HISTORY
    private fun validate(snapshot:HomeSnapshot)=HomeDomainRules.validate(snapshot)
    private fun validateTransition(old:HomeSnapshot,new:HomeSnapshot,root:String) {
        require(new.homeId==old.homeId && new.lineage==old.lineage && new.parent==root &&
            new.generation>old.generation && new.sequence>old.sequence &&
            new.authorityEpoch>=old.authorityEpoch && new.utcMs>=old.utcMs){"FORK"}
        val newByKey=new.records.groupBy{it.key}
        old.records.groupBy{it.key}.forEach { (key,versions)->
            val successor=requireNotNull(newByKey[key]){"MISSING_RECORD"}
            val current=versions.maxBy{it.seq}
            require(versions.count{it.op==HomeOp.LIVE}<=1 && versions.none{it.op==HomeOp.LIVE && it!=current}); val head=successor.maxBy{it.seq}
            require(head.realm==current.realm && head.type==current.type && head.domain==current.domain)
            if(current.op in setOf(HomeOp.PURGED,HomeOp.REVOKED)) {
                require(head==current){"POLICY_LOSS"}
            }
            if(head.op==HomeOp.PURGED && current.op!=HomeOp.PURGED) {
                require(head.seq>old.sequence && new.authorityEpoch>old.authorityEpoch)
            } else {
                versions.forEach{ existing-> require(successor.any{it==existing || it==existing.copy(op=HomeOp.HISTORY) && existing.op==HomeOp.LIVE}){"POLICY_LOSS"} }
            }
            if(head.op==HomeOp.REVOKED && head!=current)require(new.authorityEpoch>old.authorityEpoch && head.seq>old.sequence)
        }
        new.records.filter{ n->old.records.none{it.key==n.key && it.revision==n.revision} }.forEach{require(it.seq>old.sequence)}
    }
    private fun readable(snapshot:HomeSnapshot,actor:String,key:HomeKey,revision:String?,now:Long):HomeRecord? {
        val head=latest(snapshot,key)?:return null
        if(!available(head))return null
        val r=if(revision==null)head else snapshot.records.singleOrNull{it.key==key && it.revision==revision}?:return null
        if(!available(r)) return null
        if(r.type=="Letter") {
            // Sender may see sent copies; recipient only after an explicit open.
            // Historic revision must obey *current* recipient/seal and its own contents.
            if(actor==string(head,"sender") && actor==string(r,"sender"))return r
            if(actor!=string(head,"recipient") || actor!=string(r,"recipient") ||
                now<time(string(head,"unlockAtMs")) || optional(head,"openedAtMs")==null ||
                now<time(requireNotNull(optional(head,"openedAtMs"))))return null
            return r
        }
        // A pinned mark is not a substitute for entitlement to its target.
        if(r.type=="Mark") {
            val target=HomeKey(string(r,"documentScope"),"Document",string(r,"documentId"))
            if(readable(snapshot,actor,target,string(r,"documentRevision"),now)==null)return null
        }
        if(actor==string(head,"owner") && actor==string(r,"owner"))return r
        if(r.type=="GrantDecision")return null
        val grants=snapshot.records.filter{it.type=="GrantDecision" && it.op!=HomeOp.PURGED}
            .groupBy{it.key}.values.map{it.maxBy{g->g.seq}}
            .filter{string(it,"viewer")==actor && string(it,"owner")==string(head,"owner") &&
                string(it,"targetScope")==key.scope && string(it,"targetKind")==key.kind && string(it,"targetId")==key.id}
        if(grants.any{it.op==HomeOp.REVOKED})return null
        return r.takeIf{grants.any{g->g.op==HomeOp.LIVE && (optional(g,"expiresAtMs")?.let{now<time(it)}?:true)}}
    }
    fun readRecord(actor:String,key:HomeKey,revision:String?,now:Long):HomeRecord? = locked {
        readUnlocked()?.let{readable(it,actor,key,revision,now)}
    }
    fun openLetter(actor:String,key:HomeKey,now:Long,expectedRoot:String?):HomeRecord? = locked {
        val old=readUnlocked()?:return@locked null
        require(HomeCodec.logicalRoot(old)==expectedRoot)
        val head=latest(old,key)?:return@locked null
        if(head.type!="Letter" || !available(head) || actor!=string(head,"recipient") || now<time(string(head,"unlockAtMs")))return@locked null
        if(optional(head,"openedAtMs")!=null)return@locked readable(old,actor,key,null,now)
        require(now>=old.utcMs)
        val sequence=Math.addExact(old.sequence,1)
        val opened=head.copy(revision=UUID.randomUUID().toString(),seq=sequence,op=HomeOp.LIVE,
            data=JsonObject(head.data+("openedAtMs" to JsonPrimitive(now.toString()))))
        val next=old.copy(generation=Math.addExact(old.generation,1),parent=expectedRoot,sequence=sequence,utcMs=now,
            records=old.records.map{if(it==head)it.copy(op=HomeOp.HISTORY)else it}+opened)
        commitUnlocked(next,expectedRoot,{})
        opened
    }
}
