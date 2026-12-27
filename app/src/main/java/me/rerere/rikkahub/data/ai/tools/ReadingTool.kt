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
import me.rerere.rikkahub.data.repository.DEFAULT_ORIGINAL_PAGE
import me.rerere.rikkahub.data.repository.MAX_CHAPTER_UNITS
import me.rerere.rikkahub.data.repository.MAX_ORIGINAL_PAGE
import me.rerere.rikkahub.data.repository.ReadingRepository
import me.rerere.rikkahub.data.repository.shelfBookKeys
import me.rerere.rikkahub.data.repository.shelfKey

internal fun readingTool(repository:ReadingRepository,home:DaddyHomeRepository,actorId:String)=Tool(
    name="infoset_reading",
    description="共读书架同源工具。list_items 默认只返回真实个人分组、连载目录及未分组书籍数量，不展开章节；来源文件夹是另一种只读结构，list_items scope=source 查看真实来源根（继续翻页需保留 scope=source），传 query（来源目录名称/完整路径）查找目录 ID，source_folder_id 展开下级目录与直接章节；搜索结果中的 source_folder_id 可直接打开。个人 group_id 只表示可编辑书架分组，不能用于来源路径，不要为已有来源文件夹创建同名个人分组。传 group_id、series_id 或 item_id 查看指定范围，scope=loose 仅未分组书籍，scope=all 显式查看全部分页，scope=directory 分页查看目录。固定筛选，沿用 next_offset；旧调用传 limit/offset 仍分页列条目。列表只返回元数据，正文用 read_original。同步已迁入来源、浏览章节、读取指定章节、按书名/章名/正文搜索、收藏、按 item_id 或 item_ids 批量归类、从自己的书架移除和还原、维护当前 actor 的分组与独立进度、稳定批注、多轮回复与永久连载系列。创建小说用 new_book，传 series_title、title（第一章）、body、request_id（稳定英文数字短键，重试沿用）。续写用 write_chapter，传 series_id、title、body、request_id。编辑 edit_chapter 传 series_id、item_id、document_version 及新 title 或完整 body。单次写章上限 $MAX_CHAPTER_UNITS 个 UTF-16 代码单元。用 read_original 传 item_id 无损读回 Markdown/TXT，续读沿用 document_version 和 next_offset 作为 offset，按顺序直接拼接 text，勿加分隔符。reorder_chapters 给 series_id 和全书有序 item_ids。remove_book / restore_book 操作整本，remove_chapter / restore_chapter 另传 item_id，均须 series_id，单章仅操作自己的创作，混合书不能整本移除，移除后进共享已移除。用 list_shared_removed 直接查共享已移除，按 next_offset 继续，authored_by_me 为真的条目可用上述恢复动作。list_removed 只查个人移除，用 restore_to_shelf 恢复。给导入连载续写沿用原 series_id。add_to_series 传目标 series_id 和已有 item_id，可将自己的单章书无损改挂，默认追加，勿重写或先删书。create_series 新建需 series_title 和 item_id 或 item_ids；更名传原 series_id 和 series_title。shared_progress 只查两位共读者的当前版本进度和批注计数；shared_annotations 分页查看同一共享作品的实际批注，传 item_id、document_version、可选 section_id、offset、limit。",
    needsApproval = { it.jsonObject["action"]?.jsonPrimitive?.content in setOf("delete_annotation","remove_from_shelf", "delete_group", "remove_chapter", "remove_book") },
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
            for(k in listOf("title","author","request_id","item_id","query","group_id","group_name","source_folder_id","section_id","quote","note","annotation_id","body","series_id","series_title"))put(k,buildJsonObject{put("type","string")})
            for(k in listOf("document_version","anchor_offset","start_offset","end_offset","order_index"))put(k,buildJsonObject{put("type","integer")})
            put("scope", buildJsonObject { put("type", "string"); put("enum", JsonArray(listOf("directory","all","loose","source").map(::JsonPrimitive))) })
            put("offset", buildJsonObject {
                put("type", "integer")
                put("description", "默认 0。read_original 用返回的 UTF-16 next_offset，list_shared_removed 用条目位置。")
                put("minimum", 0)
            })
            put("max_chars", buildJsonObject {
                put("type", "integer")
                put("description", "read_original 每次最多读取的 UTF-16 代码单元数，默认 $DEFAULT_ORIGINAL_PAGE。")
                put("minimum", 2)
                put("maximum", MAX_ORIGINAL_PAGE)
            })
            put("limit", buildJsonObject {
                put("type", "integer")
                put("description", "列表一般每页默认 12，最多 20；共享已移除同样受限。")
                put("minimum", 1)
                put("maximum", 100)
            })
            put("progress",buildJsonObject{put("type","number")});put("favorite",buildJsonObject{put("type","boolean")})
        },required=listOf("action"))
    },
    execute = { raw -> readingResult {
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val a = raw.jsonObject
        val action = requireNotNull(a["action"]?.jsonPrimitive?.contentOrNull) { "请提供 action" }
        fun t(k: String) = a[k]?.jsonPrimitive?.contentOrNull
        fun req(k: String) = requireNotNull(t(k)) { "缺少必填参数 $k" }
        fun int(k: String) = a[k]?.jsonPrimitive?.intOrNull
        fun pageValue(key: String): Int? = if (key !in a) null else requireNotNull(int(key)) { "$key 应为整数" }

        require("actor_id" !in a && "owner_actor_id" !in a)
        require("source_folder_id" !in a || action in setOf("list_items", "list_removed")) { "只读来源路径不可作为个人分组操作参数" }
        suspend fun sharedItem(): me.rerere.rikkahub.data.db.entity.ReadingItemEntity {
            val id = req("item_id")
            val item = requireNotNull(repository.getItem(id)) { "找不到共读作品" }
            check(id !in repository.observeRemovedIds(actorId).first() &&
                id !in repository.observeRemovedIds(me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID).first()) {
                "共读作品已移除"
            }
            check(item.documentVersion == requireNotNull(int("document_version"))) { "章节版本已变化" }
            return item
        }
        fun receipt(row: me.rerere.rikkahub.data.db.entity.ReadingItemEntity) = buildJsonObject {
            put("series_id", row.seriesId)
            put("item_id", row.readingItemId)
            put("document_version", row.documentVersion)
            put("order_index", row.seriesOrder)
            put("title", row.title)
        }
        val result=when(action){
            "new_book", "write_chapter" -> receipt(repository.writeChapter(actorId, req("request_id"),
                if (action == "new_book") null else req("series_id"),
                if (action == "new_book") req("series_title") else null,
                req("title"), requireNotNull(a.chapterBody()) { "请提供完整的正文 body" }, t("author") ?: "Aire"))
            "edit_chapter" -> receipt(repository.reviseChapter(actorId, req("series_id"), req("item_id"),
                requireNotNull(int("document_version")) { "编辑章节需要 document_version" }, t("title"), a.chapterBody()))
            "reorder_chapters" -> {
                val order = a.readingSelection()
                require(order.size == (a["item_ids"] as? JsonArray)?.size) { "请提供不重复的完整 item_ids" }
                repository.arrangeChapters(actorId, req("series_id"), order)
                buildJsonObject { put("series_id", req("series_id")); put("item_ids", JsonArray(order.map(::JsonPrimitive))) }
            }
            "remove_chapter", "restore_chapter", "remove_book", "restore_book" -> {
                val removed = action.startsWith("remove_")
                val series = req("series_id")
                val item = if (action.endsWith("_book")) null else req("item_id")
                val count = repository.shelveWriting(actorId, series, item, removed)
                buildJsonObject {
                    put("changed", count)
                    put("shared_trash", removed)
                    put("series_id", series)
                    item?.let { put("item_id", it) }
                }
            }
            "list_shared_removed" -> {
                repository.listSharedRemoved(actorId, pageValue("offset") ?: 0, (pageValue("limit") ?: 12).coerceIn(1, 20))
                    .toReadingReceipt()
            }
            "list_items", "list_removed" -> {
                val removed = repository.observeRemovedIds(actorId).first()
                val trash = repository.observeRemovedIds(me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID).first()
                val (titles, items) = repository.shelfSnapshot()
                val rows = items.filter {
                    (it.readingItemId in removed) == (action == "list_removed") &&
                        (action == "list_removed" || it.readingItemId !in trash)
                }.sortedWith(compareBy({ it.seriesId }, { it.seriesOrder }, { it.readingItemId }))
                val groups = repository.observeGroups().first().filter { it.ownerActorId == actorId }
                    .sortedWith(compareBy({ it.sortIndex }, { it.groupId }))
                val groupId = t("group_id")
                require(groupId == null || groups.any { it.groupId == groupId }) { "分组不可用" }
                val membership = groups.associate { it.groupId to repository.observeGroupItemIds(it.groupId).first() }
                val groupBooks = membership.mapValues { (_, ids) -> shelfBookKeys(rows, ids) }
                val grouped = groupBooks.values.flatten().toSet()
                val requestedScope = t("scope")
                require(requestedScope == null || requestedScope in setOf("directory", "all", "loose", "source"))
                val itemId = t("item_id")
                val seriesId = t("series_id")
                val folderId = t("source_folder_id")
                val scope = requestedScope ?: if (folderId != null) "source" else if (groupId != null || seriesId != null || itemId != null || "offset" in a || "limit" in a)
                    "all" else "directory"
                require(scope != "directory" || (seriesId == null && itemId == null))
                require(folderId == null || scope == "source")
                require(scope != "source" || (groupId == null && seriesId == null && itemId == null)) { "来源文件夹与个人分组/连载筛选应分别使用" }
                require(scope != "loose" || (seriesId == null && groupId == null))
                val scoped = rows.filter {
                    (groupId == null || it.shelfKey in groupBooks[groupId].orEmpty()) &&
                        (seriesId == null || it.seriesId == seriesId) &&
                        (itemId == null || it.readingItemId == itemId)
                }
                suspend fun itemRows(selected: List<me.rerere.rikkahub.data.db.entity.ReadingItemEntity>, locations: Map<String, me.rerere.rikkahub.data.repository.ReadingSourceLocation>) = selected.map { item -> buildJsonObject {
                    put("item_id", item.readingItemId); put("source_ref", item.sourceRef); readingOrigin(locations[item.readingItemId]); put("document_version", item.documentVersion)
                    put("title", item.title.nowPreview(120)); item.author?.let { put("author", it.nowPreview(100)) }
                    item.seriesId?.let { put("series_id", it); titles[it]?.let { title -> put("series_title", title.nowPreview(120)) }; put("order_index", item.seriesOrder) }
                    put("shared_trash", item.readingItemId in trash); put("favorite", item.favorite)
                } }
                if (scope == "source") {
                    val locations = repository.sourceLocations(scoped)
                    readingSourcePage(locations, folderId, t("query"), itemRows(scoped, locations).associateBy { it.getValue("item_id").jsonPrimitive.content }, pageValue("offset"), pageValue("limit"))
                } else if (scope == "directory") {
                    val folders = buildList {
                        if (groupId == null) groups.forEach { group ->
                            add(buildJsonObject {
                                put("kind", "group"); put("group_id", group.groupId); put("group_type", "personal_group"); put("name", group.name.nowPreview(120)); put("read_only", false)
                                val groupRows = scoped.filter { it.shelfKey in groupBooks[group.groupId].orEmpty() }
                                put("count", groupRows.size); put("book_count", groupRows.distinctBy { it.shelfKey }.size)
                            })
                        }
                        scoped.filter { !it.seriesId.isNullOrBlank() }.groupBy { requireNotNull(it.seriesId) }
                            .forEach { (id, chapters) -> add(buildJsonObject {
                                put("kind", "series"); put("series_id", id); groupId?.let { put("group_id", it) }
                                titles[id]?.let { put("name", it.nowPreview(120)) }; put("count", chapters.size)
                            }) }
                        val looseRows = scoped.filter { it.shelfKey !in grouped }
                        val loose = looseRows.size
                        if (groupId == null && loose > 0) add(buildJsonObject {
                            put("kind", "loose"); put("scope", "loose"); put("name", "未分组"); put("count", loose); put("book_count", looseRows.distinctBy { it.shelfKey }.size)
                        })
                    }
                    boundedToolPage("folders", folders, pageValue("offset"), pageValue("limit")) {
                        put("scope", "directory")
                        put("item_total", scoped.size)
                        put("source_directory", "list_items scope=source")
                        put("hint", "个人分组与连载可重叠。指定 group_id / series_id 展开；来源路径另用 scope=source（只读，不创建同名个人分组）。未分组书籍用 scope=loose；继续目录须保留 scope=directory。")
                    }
                } else {
                    val itemsInScope = if (scope == "loose") scoped.filter {
                        it.shelfKey !in grouped
                    } else scoped
                    boundedToolPage("items", itemRows(itemsInScope, repository.sourceLocations(itemsInScope)), pageValue("offset"), pageValue("limit")) { put("scope", scope) }
                }
            }
            "list_groups" -> {
                val groups = repository.observeGroups().first().filter { it.ownerActorId == actorId }
                    .sortedWith(compareBy({ it.sortIndex }, { it.groupId }))
                boundedToolPage("groups", groups.map { group -> buildJsonObject {
                    put("group_id", group.groupId); put("name", group.name.nowPreview(120)); put("kind", "personal_group"); put("read_only", false)
                } }, pageValue("offset"), pageValue("limit")) {
                    put("scope", "personal_groups"); put("hint", "只列当前读者可编辑的个人分组。查已迁入来源目录用 list_items scope=source，可附 query 查名称。")
                }
            }
            "sync_imported_sources"->{val s=repository.syncImportedSources();buildJsonObject{put("imported",s.imported);put("updated",s.updated);put("skipped",s.skipped)}}
            "import_known_aire_memory"->{val s=repository.importKnownAireMemoryWorks();buildJsonObject{put("discovered",s.discovered);put("imported",s.imported);put("updated",s.updated);put("skipped",s.skipped);put("failed",s.failedPaths.size)}}
            "read_original" -> repository.readOriginal(
                req("item_id"), pageValue("document_version"), pageValue("offset") ?: 0,
                pageValue("max_chars") ?: DEFAULT_ORIGINAL_PAGE,
            ).toReadingReceipt()
            "list_sections"->{val d=repository.openDocument(req("item_id"),int("document_version"),markOpened=false);buildJsonObject{put("item_id",d.item.readingItemId);put("document_version",d.documentVersion);val page=boundedToolPage("sections",d.sections.map{s->buildJsonObject{put("section_id",s.id);s.title?.let{put("title",it.nowPreview(120))};put("char_count",s.text.length)}},pageValue("offset"),pageValue("limit"));page.forEach{(key,value)->put(key,value)}}}
            "read_section"->{val d=repository.openDocument(req("item_id"),int("document_version"),markOpened=false);val s=d.sections.firstOrNull{it.id==req("section_id")}?:error("Reading section not found");buildJsonObject{put("item_id",d.item.readingItemId);put("document_version",d.documentVersion);put("section_id",s.id);s.title?.let{put("title",it)};put("text",s.text)}}
            "search" -> {
                val removed = repository.observeRemovedIds(actorId).first()
                val shared = repository.observeRemovedIds(me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID).first()
                val hits = repository.search(req("query")).filterNot {
                    it.item.readingItemId in removed || it.item.readingItemId in shared
                }.sortedWith(compareBy({ it.item.seriesId }, { it.item.seriesOrder }, { it.item.readingItemId }, { it.anchorOffset }))
                val locations = repository.sourceLocations(hits.map { it.item }.distinctBy { it.readingItemId })
                boundedToolPage("hits", hits.map { hit -> buildJsonObject {
                                readingOrigin(locations[hit.item.readingItemId])
                                put("item_id", hit.item.readingItemId)
                                put("title", hit.item.title.nowPreview(120))
                                put("document_version", hit.item.documentVersion)
                                hit.item.seriesId?.takeIf { it.isNotBlank() }?.let { put("series_id", it) }
                                hit.seriesTitle?.let { put("series_title", it.nowPreview(120)) }
                                hit.item.seriesOrder?.let { put("order_index", it) }
                                hit.sectionId?.let { put("section_id", it) }
                                hit.anchorOffset?.let { put("anchor_offset", it) }
                                hit.excerpt?.let { put("excerpt", it.nowPreview(160)) }
                    } }, pageValue("offset"), pageValue("limit")) {
                    put("hint", "source_folder_id 只读来源，使用 list_items 展开；来源文件夹名称搜索用 list_items scope=source query。")
                }
            }
            "shared_progress", "shared_annotations" -> {
                val item = sharedItem()
                val id = item.readingItemId
                val version = item.documentVersion
                val user = me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
                val marks = repository.observeAnnotations(id, version).first().filter { it.actorId == user || it.actorId == actorId }
                val section = t("section_id")
                val matching = marks.filter { section == null || it.sectionId == section }
                val ownerProgress = repository.exactProgress(actorId, id, version)
                val sharedProgress = repository.exactProgress(user, id, version)
                val start = pageValue("offset") ?: 0
                val limit = (pageValue("limit") ?: 4).coerceIn(1, 10)
                require(start >= 0)
                buildJsonObject {
                    put("item_id", id); put("document_version", version); put("title", item.title)
                    if (action == "shared_progress") {
                        put("progress", buildJsonArray {
                            for ((who, row) in listOf("delegator" to ownerProgress, "user" to sharedProgress)) {
                                add(buildJsonObject {
                                    put("actor", who)
                                    if (row != null) {
                                        put("section_id", row.sectionId); put("anchor_offset", row.anchorOffset)
                                        put("fraction", row.progress); put("updated_at", row.updatedAt)
                                        put("annotations_in_section", marks.count { it.sectionId == row.sectionId })
                                    } else put("status", "no_current_version_progress")
                                })
                            }
                        })
                        put("annotation_count", marks.size)
                    } else {
                        val page = matching.sortedWith(compareBy({ it.sectionId }, { it.startOffset }, { it.annotationId })).drop(start).take(limit)
                        put("annotations", buildJsonArray {
                            page.forEach { mark -> add(buildJsonObject {
                                put("annotation_id", mark.annotationId); put("section_id", mark.sectionId)
                                put("actor", if (mark.actorId == user) "user" else "delegator")
                                put("start_offset", mark.startOffset); put("end_offset", mark.endOffset)
                                put("quote", mark.quote.take(240)); mark.note?.let { put("note", it.take(160)) }
                            }) }
                        })
                        if (start + page.size < matching.size) put("next_offset", start + page.size)
                    }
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
            "delete_annotation" -> {
                repository.removeAnnotation(actorId,req("annotation_id"))
                buildJsonObject {put("deleted",req("annotation_id"))}
            }
            "add_annotation"->{val q=req("quote");val x=repository.addAnnotation(actorId,req("item_id"),int("document_version")?:error("document_version is required"),req("section_id"),int("start_offset")?:0,int("end_offset")?:q.length,q,t("note"));buildJsonObject{put("annotation_id",x.annotationId)}}
            "reply"->{val c=repository.reply(actorId,req("annotation_id"),req("body"));buildJsonObject{put("comment_id",c.commentId)}}
            "create_series" -> {
                val ids = if ("item_id" in a || "item_ids" in a) a.readingSelection() else emptyList()
                val sid = t("series_id") ?: java.util.UUID.nameUUIDFromBytes(
                    "reading-series:$actorId:${t("request_id") ?: ids.joinToString()}".toByteArray()
                ).toString()
                val book = repository.createSeries(actorId, req("series_title"), sid, itemIds = ids)
                buildJsonObject {
                    put("series_id", book.seriesId)
                    put("status", book.status)
                    put("item_ids", JsonArray(repository.seriesMembers(book.seriesId).map { JsonPrimitive(it.readingItemId) }))
                }
            }
            "add_to_series" -> {
                val row = repository.addToSeries(actorId, req("series_id"), req("item_id"), pageValue("order_index"))
                buildJsonObject { put("ok", true); receipt(row).forEach { (key, value) -> put(key, value) } }
            }
            else -> throw IllegalArgumentException("不支持的共读动作，请核对 action")
        }
        if(action !in setOf("list_items","list_groups","list_removed","list_shared_removed","list_sections","read_section","read_original","search","shared_progress","shared_annotations"))home.recordAudit(action="READING_"+action.uppercase(),capability=DaddyCapability.TOOL_EXECUTE,targetRef=(t("item_id") ?: result["item_id"]?.jsonPrimitive?.content)?.let{"infoset.reading/item/"+it} ?: t("series_id"),result="SUCCEEDED",executionSource="CHAT_TOOL")
        result
    }}
)

private suspend fun readingResult(action: suspend () -> JsonObject): List<UIMessagePart> {
    val receipt = try {
        withContext(Dispatchers.IO) { action() }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        readingFailure(e)
    }
    return listOf(UIMessagePart.Text(receipt.toString()))
}

internal fun prizeTool(life: me.rerere.rikkahub.data.repository.LifeRandomRepository,
    home: DaddyHomeRepository, actor: String) = Tool(
    name = "infoset_add_prize",
    description = "写入一份新奖品或小纸条。pool 选 lottery 抽奖、reward 小奖励或 note 纸条。request_id 为稳定英文数字短键，重试沿用。不会触发抽取。",
    parameters = {
        InputSchema.Obj(properties = buildJsonObject {
            put("pool", buildJsonObject {
                put("type", "string")
                put("enum", JsonArray(listOf("lottery", "reward", "note").map(::JsonPrimitive)))
            })
            for (field in listOf("request_id", "title", "body")) put(field, buildJsonObject { put("type", "string") })
        }, required = listOf("request_id", "pool", "title", "body"))
    },
    execute = { raw -> withContext(Dispatchers.IO) {
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val args = raw.jsonObject
        require(args.keys == setOf("request_id", "pool", "title", "body"))
        fun value(key: String) = args.getValue(key).jsonPrimitive.also { require(it.isString) }.content
        val id = life.addPrize(actor, value("request_id"), value("pool"), value("title"), value("body"))
        home.recordAudit(action = "ADD_PRIZE", capability = DaddyCapability.TOOL_EXECUTE,
            targetRef = id, result = "SUCCEEDED", executionSource = "CHAT_TOOL")
        listOf(UIMessagePart.Text(buildJsonObject {
            put("source_object_id", id)
            put("pool", value("pool"))
        }.toString()))
    } },
)
