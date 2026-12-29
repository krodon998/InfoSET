package com.infoset.home.core

import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

data class HomeKey(val scope: String, val kind: String, val id: String)
enum class HomeOp { LIVE, HISTORY, TRASH, PURGED, UNRESTORED, REVOKED }
enum class HomeProfile { MOVE, FULL, SCOPE }
data class HomeRecord(
    val realm: String, val domain: String, val type: String, val schema: Int = 1,
    val key: HomeKey, val revision: String, val seq: Long, val op: HomeOp,
    val data: JsonObject, val ext: JsonObject = JsonObject(emptyMap()),
)
data class HomeSnapshot(
    val homeId: String, val lineage: String, val generation: Long, val parent: String?,
    val authorityEpoch: Long, val sequence: Long, val utcMs: Long, val zone: String,
    val records: List<HomeRecord>,
)

/** Independent, high entropy recovery secrets. Directory key cannot decrypt any realm. */
class HomeSecrets(directoryKey: ByteArray, realmKeys: Map<String, ByteArray>) : AutoCloseable {
    private val directory = directoryKey.copyOf()
    private val realms = realmKeys.mapValues { it.value.copyOf() }
    private var closed = false
    init {
        require(directory.size == 32 && realms.isNotEmpty() && realms.size <= 32)
        val all = listOf(directory) + realms.values
        require(all.all { it.size == 32 } && all.indices.all { i -> (0 until i).none { j -> MessageDigest.isEqual(all[i], all[j]) } })
        realms.keys.forEach(HomeCodec::identity)
    }
    val directoryKey: ByteArray get() { check(!closed); return directory.copyOf() }
    val realmKeys: Map<String, ByteArray> get() { check(!closed); return realms.mapValues { it.value.copyOf() } }
    val realmNames: Set<String> get() { check(!closed); return realms.keys.toSet() }
    fun realmKey(realm:String):ByteArray { check(!closed); return requireNotNull(realms[realm]) { "REAUTH_REQUIRED" }.copyOf() }
    override fun close() { directory.fill(0); realms.values.forEach { it.fill(0) }; closed = true }
}

/** Frozen canonical JSON subset: RFC 8785 string/order; no floats or unsafe JSON numbers.
 * Exact large numbers, monetary amounts and dates are strings. Decode ONLY canonical
 * UTF-8 bytes: duplicate keys, invalid Unicode, noncanonical bytes, unknown fields fail.
 * Strict depth and byte budgets precede parser invocation. */
object HomeCodec {
    const val MAX_RECORD = 4 * 1024 * 1024
    const val MAX_REALM = 16 * 1024 * 1024
    const val MAX_RECORDS = 100_000
    private val hex = Regex("[0-9a-f]{64}")
    private val decimal = Regex("0|[1-9][0-9]{0,18}")
    private val integer = Regex("0|-?[1-9][0-9]{0,15}")
    private fun checkUnicode(s: String) {
        var i = 0
        while (i < s.length) {
            val c = s[i++]
            if (c.isHighSurrogate()) require(i < s.length && s[i++].isLowSurrogate())
            else require(!c.isLowSurrogate())
        }
    }
    fun identity(s: String) { require(s.isNotBlank() && s.length <= 1024 && s.none { it.code < 32 }); checkUnicode(s) }
    fun hash(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    fun canonical(element: JsonElement): ByteArray {
        val out = StringBuilder()
        fun quote(s: String) {
            checkUnicode(s)
            out.append('"')
            for (c in s) when(c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\b' -> out.append("\\b")
                '\t' -> out.append("\\t")
                '\n' -> out.append("\\n")
                '\u000c' -> out.append("\\f")
                '\r' -> out.append("\\r")
                else -> if(c.code < 32) out.append("\\u").append(c.code.toString(16).padStart(4,'0')) else out.append(c)
            }
            out.append('"')
        }
        fun encode(e: JsonElement, depth: Int) {
            require(depth <= 64 && out.length <= MAX_REALM)
            when(e) {
                is JsonObject -> { out.append('{'); e.keys.sorted().forEachIndexed { i,k -> if(i!=0) out.append(','); quote(k); out.append(':'); encode(e.getValue(k),depth+1) }; out.append('}') }
                is JsonArray -> { out.append('['); e.forEachIndexed { i,v -> if(i!=0) out.append(','); encode(v,depth+1) }; out.append(']') }
                JsonNull -> out.append("null")
                is JsonPrimitive -> {
                    if(e.isString) quote(e.content)
                    else {
                        require(e.content == "true" || e.content == "false" ||
                            (integer.matches(e.content) && e.content.toLongOrNull()?.let { it in -9007199254740991L..9007199254740991L } == true))
                        out.append(e.content)
                    }
                }
            }
        }
        encode(element,0)
        return out.toString().toByteArray(Charsets.UTF_8).also { require(it.size <= MAX_REALM) }
    }
    fun parseCanonical(bytes: ByteArray, max: Int = MAX_RECORD): JsonElement {
        require(bytes.size in 1..max && max <= MAX_REALM)
        val string = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        // Bound recursion before parser traverses malicious nested input.
        var level = 0; var quoted = false; var escape = false
        for(c in string) {
            if(quoted) { if(escape) escape=false else if(c=='\\') escape=true else if(c=='"') quoted=false }
            else when(c) { '"' -> quoted=true; '{','[' -> { level++; require(level <= 64) }; '}',']' -> { level--; require(level >= 0) } }
        }
        require(level == 0 && !quoted && !escape)
        val parsed = Json.parseToJsonElement(string)
        require(canonical(parsed).contentEquals(bytes)) { "NON_CANONICAL_OR_DUPLICATE" }
        return parsed
    }
    fun fields(o: JsonObject, vararg names: String) { require(o.keys == names.toSet()) { "UNKNOWN_OR_MISSING_FIELD" } }
    fun string(o: JsonObject, k: String): String = o.getValue(k).jsonPrimitive.let { require(it.isString); it.content }
    fun number(o: JsonObject, k:String): Long = string(o,k).let { require(decimal.matches(it)); requireNotNull(it.toLongOrNull()) }
    fun int(o:JsonObject,k:String):Int = o.getValue(k).jsonPrimitive.let { require(!it.isString); it.int }
    fun nullable(o:JsonObject,k:String):String? = if(o.getValue(k)==JsonNull) null else string(o,k)
    private fun keyJson(key: HomeKey) = buildJsonObject { put("scope",key.scope); put("kind",key.kind); put("id",key.id) }
    fun recordBytes(record: HomeRecord):ByteArray {
        validateRecord(record)
        return canonical(buildJsonObject {
            put("realm",record.realm)
            put("record",buildJsonObject {
                put("domain",record.domain); put("type",record.type); put("schema",record.schema); put("key",keyJson(record.key))
                put("revision",record.revision); put("seq",record.seq.toString()); put("op",record.op.name)
                put("data",record.data); put("ext",record.ext)
            })
        }).also { require(it.size <= MAX_RECORD) }
    }
    fun decodeRecord(bytes:ByteArray):HomeRecord {
        val wrap=parseCanonical(bytes).jsonObject; fields(wrap,"realm","record")
        val obj=wrap.getValue("record").jsonObject; fields(obj,"domain","type","schema","key","revision","seq","op","data","ext")
        val key=obj.getValue("key").jsonObject; fields(key,"scope","kind","id")
        return HomeRecord(string(wrap,"realm"),string(obj,"domain"),string(obj,"type"),int(obj,"schema"),
            HomeKey(string(key,"scope"),string(key,"kind"),string(key,"id")),string(obj,"revision"),number(obj,"seq"),
            HomeOp.valueOf(string(obj,"op")),obj.getValue("data").jsonObject,obj.getValue("ext").jsonObject).also(::validateRecord)
    }
    private fun validateRecord(r:HomeRecord) {
        listOf(r.realm,r.domain,r.type,r.key.scope,r.key.kind,r.key.id,r.revision).forEach(::identity)
        require(r.schema == 1 && r.seq >= 0 && r.key.kind == r.type)
        // Future required semantics or unsupported extensions must never activate by default.
        require(r.ext.isEmpty()) { "UNSUPPORTED_EXTENSION" }
        if(r.op==HomeOp.PURGED || r.op==HomeOp.UNRESTORED) {
            fields(r.data,"reason"); identity(string(r.data,"reason"))
        }
    }
    fun validate(snapshot:HomeSnapshot) {
        listOf(snapshot.homeId,snapshot.lineage,snapshot.zone).forEach(::identity)
        require(snapshot.generation >= 0 && snapshot.authorityEpoch >= 0 && snapshot.sequence >= 0 && snapshot.utcMs >= 0)
        require(snapshot.parent == null || hex.matches(snapshot.parent))
        require(snapshot.records.size in 1..MAX_RECORDS)
        val revisions=HashSet<Pair<HomeKey,String>>()
        val sequences=HashSet<Long>()
        val realmByKey=mutableMapOf<HomeKey,String>()
        for(r in snapshot.records) {
            validateRecord(r); require(r.seq <= snapshot.sequence && sequences.add(r.seq))
            require(revisions.add(r.key to r.revision)) { "DUPLICATE_REVISION" }
            require(realmByKey.putIfAbsent(r.key,r.realm).let { it == null || it==r.realm }) { "REALM_COLLISION" }
        }
    }
    private fun utf8Compare(a:String,b:String):Int {
        val x=a.toByteArray(Charsets.UTF_8); val y=b.toByteArray(Charsets.UTF_8)
        for(i in 0 until minOf(x.size,y.size)) { val v=(x[i].toInt() and 255)-(y[i].toInt() and 255); if(v!=0)return v }
        return x.size-y.size
    }
    private val ordering=Comparator<HomeRecord> { a,b ->
        val x=listOf(a.realm,a.domain,a.type,a.key.scope,a.key.kind,a.key.id)
        val y=listOf(b.realm,b.domain,b.type,b.key.scope,b.key.kind,b.key.id)
        var c=0; for(i in x.indices) { c=utf8Compare(x[i],y[i]); if(c!=0)break }
        if(c==0)c=a.seq.compareTo(b.seq)
        if(c==0)c=utf8Compare(a.revision,b.revision)
        c
    }
    fun sorted(records:List<HomeRecord>):List<HomeRecord> = records.sortedWith(ordering)
    fun realmRoot(records:List<HomeRecord>):String {
        val out=ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            d.write("InfoSET/realm-root/1\u0000".toByteArray())
            for(r in sorted(records)) { val b=recordBytes(r); require(out.size().toLong()+b.size+4 <= MAX_REALM); d.writeInt(b.size); d.write(b) }
        }
        return hash(out.toByteArray())
    }
    fun logicalRoot(snapshot:HomeSnapshot):String {
        validate(snapshot)
        return hash(canonical(buildJsonObject {
            put("format","infoset.home.logical-root/1"); put("homeId",snapshot.homeId); put("lineage",snapshot.lineage)
            put("authorityEpoch",snapshot.authorityEpoch.toString())
            put("realms",JsonObject(snapshot.records.groupBy{it.realm}.mapValues{JsonPrimitive(realmRoot(it.value))}))
        }))
    }
    fun snapshotMetadata(s:HomeSnapshot):ByteArray = canonical(buildJsonObject {
        put("homeId",s.homeId);put("lineage",s.lineage);put("generation",s.generation.toString());put("parent",s.parent?.let(::JsonPrimitive)?:JsonNull)
        put("authorityEpoch",s.authorityEpoch.toString());put("sequence",s.sequence.toString());put("utcMs",s.utcMs.toString());put("zone",s.zone)
    })
    fun decodeSnapshotMetadata(bytes:ByteArray,records:List<HomeRecord>):HomeSnapshot {
        val o=parseCanonical(bytes).jsonObject; fields(o,"homeId","lineage","generation","parent","authorityEpoch","sequence","utcMs","zone")
        return HomeSnapshot(string(o,"homeId"),string(o,"lineage"),number(o,"generation"),nullable(o,"parent"),
            number(o,"authorityEpoch"),number(o,"sequence"),number(o,"utcMs"),string(o,"zone"),records).also(::validate)
    }
    fun realmBytes(realm:String, records:List<HomeRecord>):ByteArray {
        identity(realm);require(records.isNotEmpty() && records.all{it.realm==realm})
        val out=ByteArrayOutputStream()
        DataOutputStream(out).use{d-> d.writeInt(records.size); for(r in sorted(records)){val b=recordBytes(r);require(out.size().toLong()+b.size+4<=MAX_REALM);d.writeInt(b.size);d.write(b)} }
        return out.toByteArray()
    }
    fun decodeRealm(bytes:ByteArray,realm:String):List<HomeRecord> {
        require(bytes.size in 4..MAX_REALM)
        val input=java.io.DataInputStream(bytes.inputStream());val count=input.readInt();require(count in 1..MAX_RECORDS)
        val result=List(count) { val size=input.readInt();require(size in 1..MAX_RECORD && size <= input.available()); decodeRecord(ByteArray(size).also(input::readFully)).also{require(it.realm==realm)} }
        require(input.read()==-1 && result==sorted(result)); return result
    }
}
