package com.infoset.home.core

import kotlinx.serialization.json.*

/** Shared strict native record policy used for both wire verification and local commit. */
internal object HomeDomainRules {
    private fun obj(r:HomeRecord,name:String):JsonElement = requireNotNull(r.data[name]) {"INVALID_RECORD"}
    private fun string(r:HomeRecord,name:String):String = obj(r,name).jsonPrimitive.also{require(it.isString)}.content
    private fun optional(r:HomeRecord,name:String):String? = obj(r,name).let{if(it==JsonNull)null else it.jsonPrimitive.also{p->require(p.isString)}.content}
    private fun time(value:String):Long = value.toLong().also{require(it>=0 && it.toString()==value)}
    private fun exactly(r:HomeRecord,vararg fields:String) { require(r.data.keys==fields.toSet()){"INVALID_RECORD"} }
    private fun available(r:HomeRecord):Boolean = r.op==HomeOp.LIVE || r.op==HomeOp.HISTORY
    fun validate(snapshot:HomeSnapshot) {
        HomeCodec.validate(snapshot)
        require(snapshot.records.isNotEmpty())
        val grouped=snapshot.records.groupBy{it.key}
        grouped.values.forEach { versions ->
            require(versions.map{it.realm}.distinct().size==1 && versions.map{it.revision}.distinct().size==versions.size)
            val current=versions.maxBy{it.seq}
            require(versions.count{it.op==HomeOp.LIVE}<=1 && versions.none{it.op==HomeOp.LIVE && it!=current})
            require(versions.map{it.domain to it.type}.distinct().size==1)
            val liveFacts=versions.filter{it.op!=HomeOp.PURGED && it.op!=HomeOp.UNRESTORED}
            if(current.type=="Letter") {
                require(liveFacts.map{string(it,"sender") to string(it,"recipient")}.distinct().size<=1)
                require(liveFacts.map{string(it,"unlockAtMs")}.distinct().size<=1)
                val opened=liveFacts.sortedBy{it.seq}.map{optional(it,"openedAtMs")}
                require(opened.filterNotNull().distinct().size<=1)
                require(opened.dropWhile{it==null}.none{it==null})
            } else if(liveFacts.isNotEmpty()) {
                require(liveFacts.map{string(it,"owner")}.distinct().size==1)
            }
            if(current.op==HomeOp.PURGED || current.op==HomeOp.UNRESTORED) require(versions.size==1)
            require(versions.none{it.op==HomeOp.PURGED} || current.op==HomeOp.PURGED)
        }
        snapshot.records.forEach { r ->
            require(r.key.kind==r.type)
            require((r.domain to r.type) in setOf("MAIL" to "Letter","DOC" to "Document","READ" to "Mark",
                "MEM" to "Evidence","MODEL" to "ProviderCatalog","COST" to "UsageFact","RUN" to "FrozenHistory","IAM" to "GrantDecision")) {
                "UNSUPPORTED_REQUIRED"
            }
            if(r.op==HomeOp.PURGED || r.op==HomeOp.UNRESTORED) {
                exactly(r,"reason"); string(r,"reason"); return@forEach
            }
            when(r.domain to r.type) {
                "MAIL" to "Letter" -> {
                    exactly(r,"sender","recipient","unlockAtMs","openedAtMs","body")
                    require(string(r,"sender")!=string(r,"recipient"))
                    val unlock=time(string(r,"unlockAtMs")); optional(r,"openedAtMs")?.let { require(time(it)>=unlock && time(it)<=snapshot.utcMs) }
                    string(r,"body")
                    require(r.realm!="public")
                }
                "DOC" to "Document" -> {
                    exactly(r,"owner","parentRevision","body"); string(r,"owner"); string(r,"body")
                    optional(r,"parentRevision")?.let { prior ->
                        require(grouped.getValue(r.key).any{it.revision==prior && it.seq<r.seq})
                    }
                }
                "READ" to "Mark" -> {
                    exactly(r,"owner","documentScope","documentId","documentRevision","unit","start","end","anchor")
                    string(r,"owner"); require(string(r,"unit")=="utf16")
                    val start=time(string(r,"start")); val end=time(string(r,"end"))
                    require(start<end && end<=Int.MAX_VALUE)
                    val target=HomeKey(string(r,"documentScope"),"Document",string(r,"documentId"))
                    val pinned=grouped[target]?.singleOrNull{it.revision==string(r,"documentRevision") && it.realm==r.realm && available(it)}
                    if (pinned==null) require(grouped[target]?.singleOrNull()?.let{it.op==HomeOp.PURGED && it.realm==r.realm}==true)
                    else {
                        val body=string(pinned,"body")
                        require(end<=body.length && !(start>0 && body[start.toInt()].isLowSurrogate()) &&
                            !(end<body.length && body[end.toInt()].isLowSurrogate()))
                        require(body.substring(start.toInt(),end.toInt())==string(r,"anchor")) {"WRONG_REVISION_ANCHOR"}
                    }
                }
                "MEM" to "Evidence" -> {exactly(r,"owner","body");string(r,"owner");string(r,"body")}
                "MODEL" to "ProviderCatalog" -> {
                    exactly(r,"owner","providerId","modelId","name")
                    require(r.key.scope==string(r,"providerId") && r.key.id==string(r,"modelId"))
                    string(r,"owner");string(r,"name")
                }
                "COST" to "UsageFact" -> {
                    exactly(r,"owner","amount","currency");string(r,"owner"); string(r,"currency")
                    optional(r,"amount")?.let{ require(it.matches(Regex("(0|[1-9][0-9]{0,30})(\\.[0-9]{1,18})?"))) }
                }
                "RUN" to "FrozenHistory" -> {
                    exactly(r,"owner","state","historyOnly"); string(r,"owner"); string(r,"state")
                    require(r.op==HomeOp.HISTORY && obj(r,"historyOnly")==JsonPrimitive(true))
                }
                "IAM" to "GrantDecision" -> {
                    exactly(r,"owner","viewer","targetScope","targetKind","targetId","expiresAtMs")
                    string(r,"owner");string(r,"viewer");optional(r,"expiresAtMs")?.let(::time)
                    val target=HomeKey(string(r,"targetScope"),string(r,"targetKind"),string(r,"targetId"))
                    val t=requireNotNull(grouped[target]?.maxByOrNull{it.seq})
                    if(available(t))require(t.realm==r.realm && t.type!="Letter" && t.type!="GrantDecision" && string(t,"owner")==string(r,"owner"))
                    require(r.op in setOf(HomeOp.LIVE,HomeOp.HISTORY,HomeOp.REVOKED))
                }
                else -> error("UNSUPPORTED_REQUIRED")
            }
        }
    }
}
