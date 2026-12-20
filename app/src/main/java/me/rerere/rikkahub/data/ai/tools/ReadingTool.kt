package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.ReadingRepository

internal fun readingTool(repository:ReadingRepository,home:DaddyHomeRepository,actorId:String)=Tool(
    name="infoset_reading",
    description="共读书架同源工具。同步已迁入来源、浏览章节、读取指定章节、全文搜索、收藏、按 item_id 或 item_ids 批量归类、从自己的书架移除和还原、维护当前 actor 的分组与独立进度、稳定批注、多轮回复与永久连载系列。正文由 sourceRef/documentVersion 保存；同步、打开与搜索均为本地确定性操作，不调用模型。",
    needsApproval = { it.jsonObject["action"]?.jsonPrimitive?.content in setOf("remove_from_shelf", "delete_group") },
    parameters={
        InputSchema.Obj(properties=buildJsonObject{
            put("action", buildJsonObject {
                put("type", "string")
                put("enum", JsonArray(readingActions.map(::JsonPrimitive)))
            })
            put("item_ids", buildJsonObject {
                put("type", "array")
                put("items", buildJsonObject { put("type", "string") })
                put("minItems", 1)
                put("description", "For group and shelf edits, supply item_ids instead of item_id. Removing only hides items on your own shelf. Use list_removed and restore_to_shelf to undo.")
            })
            for(k in listOf("item_id","query","group_id","group_name","section_id","quote","note","annotation_id","body","series_id","series_title"))put(k,buildJsonObject{put("type","string")})
            for(k in listOf("document_version","anchor_offset","start_offset","end_offset","order_index"))put(k,buildJsonObject{put("type","integer")})
            put("progress",buildJsonObject{put("type","number")});put("favorite",buildJsonObject{put("type","boolean")})
        },required=listOf("action"))
    },
    execute={raw->withContext(Dispatchers.IO){
        home.requireCapability(DaddyCapability.TOOL_EXECUTE);val a=raw.jsonObject;val action=a.getValue("action").jsonPrimitive.content
        fun t(k: String) = a[k]?.jsonPrimitive?.content
        fun req(k: String) = requireNotNull(t(k)) { "$k is required" }
        fun int(k: String) = a[k]?.jsonPrimitive?.intOrNull

        val result=when(action){
            "list_items", "list_removed" -> {
                val removed = repository.observeRemovedIds(actorId).first()
                val rows = repository.allItems().filter { (it.readingItemId in removed) == (action == "list_removed") }
                buildJsonObject {
                    put("items", buildJsonArray {
                        rows.forEach { item ->
                            add(buildJsonObject {
                                put("item_id", item.readingItemId)
                                put("source_ref", item.sourceRef)
                                put("document_version", item.documentVersion)
                                put("title", item.title)
                                item.author?.let { put("author", it) }
                                item.seriesId?.let { put("series_id", it) }
                                put("favorite", item.favorite)
                            })
                        }
                    })
                }
            }
            "list_groups" -> {
                val groups = repository.observeGroups().first().filter { it.ownerActorId == actorId }
                buildJsonObject {
                    put("groups", buildJsonArray {
                        groups.forEach { group ->
                            add(buildJsonObject {
                                put("group_id", group.groupId)
                                put("name", group.name)
                            })
                        }
                    })
                }
            }
            "sync_imported_sources"->{val s=repository.syncImportedSources();buildJsonObject{put("imported",s.imported);put("updated",s.updated);put("skipped",s.skipped)}}
            "import_known_aire_memory"->{val s=repository.importKnownAireMemoryWorks();buildJsonObject{put("discovered",s.discovered);put("imported",s.imported);put("updated",s.updated);put("skipped",s.skipped);put("failed",s.failedPaths.size)}}
            "list_sections"->{val d=repository.openDocument(req("item_id"),int("document_version"),markOpened=false);buildJsonObject{put("item_id",d.item.readingItemId);put("document_version",d.documentVersion);put("sections",buildJsonArray{d.sections.forEach{s->add(buildJsonObject{put("section_id",s.id);s.title?.let{put("title",it)};put("char_count",s.text.length)})}})}}
            "read_section"->{val d=repository.openDocument(req("item_id"),int("document_version"),markOpened=false);val s=d.sections.firstOrNull{it.id==req("section_id")}?:error("Reading section not found");buildJsonObject{put("item_id",d.item.readingItemId);put("document_version",d.documentVersion);put("section_id",s.id);s.title?.let{put("title",it)};put("text",s.text)}}
            "search" -> {
                val removed = repository.observeRemovedIds(actorId).first()
                val hits = repository.search(req("query")).filterNot { it.item.readingItemId in removed }
                buildJsonObject {
                    put("hits", buildJsonArray {
                        hits.forEach { hit ->
                            add(buildJsonObject {
                                put("item_id", hit.item.readingItemId)
                                put("title", hit.item.title)
                                hit.sectionId?.let { put("section_id", it) }
                                hit.excerpt?.let { put("excerpt", it) }
                            })
                        }
                    })
                }
            }
            "set_favorite"->{repository.setFavorite(req("item_id"),a["favorite"]?.jsonPrimitive?.booleanOrNull?:error("favorite is required"));buildJsonObject{put("ok",true)}}
            "rename_group" -> {
                repository.renameGroup(actorId, req("group_id"), req("group_name"))
                buildJsonObject { put("renamed", req("group_id")) }
            }
            "delete_group" -> {
                repository.deleteGroup(actorId, req("group_id"))
                buildJsonObject { put("deleted", req("group_id")); put("books_retained", true) }
            }
            "create_group"->{val g=repository.createGroup(actorId,req("group_name"));buildJsonObject{put("group_id",g.groupId);put("name",g.name)}}
            "add_to_group", "remove_from_group", "remove_from_shelf", "restore_to_shelf" -> {
                val selection = a.readingSelection()
                val changed = when (action) {
                    "add_to_group", "remove_from_group" ->
                        repository.setGroupMembers(actorId, req("group_id"), selection, action == "add_to_group")
                    else -> repository.setShelfRemoved(actorId, selection, action == "remove_from_shelf")
                }
                buildJsonObject {
                    put("ok", true)
                    put("changed", changed)
                    put("item_ids", JsonArray(selection.map(::JsonPrimitive)))
                }
            }
            "set_progress"->{repository.saveProgress(actorId,req("item_id"),int("document_version")?:error("document_version is required"),req("section_id"),int("anchor_offset")?:0,a["progress"]?.jsonPrimitive?.floatOrNull?:error("progress is required"));buildJsonObject{put("ok",true)}}
            "add_annotation"->{val q=req("quote");val x=repository.addAnnotation(actorId,req("item_id"),int("document_version")?:error("document_version is required"),req("section_id"),int("start_offset")?:0,int("end_offset")?:q.length,q,t("note"));buildJsonObject{put("annotation_id",x.annotationId)}}
            "reply"->{val c=repository.reply(actorId,req("annotation_id"),req("body"));buildJsonObject{put("comment_id",c.commentId)}}
            "create_series"->{val s=repository.createSeries(actorId,req("series_title"),t("series_id")?:java.util.UUID.randomUUID().toString());buildJsonObject{put("series_id",s.seriesId);put("status",s.status)}}
            "add_to_series"->{repository.addToSeries(actorId,req("series_id"),req("item_id"),int("order_index"));buildJsonObject{put("ok",true)}}
            else->error("Unknown reading action: "+action)
        }
        if(action !in setOf("list_items","list_groups","list_removed","list_sections","read_section","search"))home.recordAudit(action="READING_"+action.uppercase(),capability=DaddyCapability.TOOL_EXECUTE,targetRef=t("item_id")?.let{"infoset.reading/item/"+it},result="SUCCEEDED",executionSource="CHAT_TOOL")
        listOf(UIMessagePart.Text(result.toString()))
    }}
)
