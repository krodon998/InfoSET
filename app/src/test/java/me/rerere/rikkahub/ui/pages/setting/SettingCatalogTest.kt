package me.rerere.rikkahub.ui.pages.setting

import me.rerere.rikkahub.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingCatalogTest {
    @Test fun dataManagementSearchFollowsTheNewHierarchy() {
        assertEquals(SettingDestination.MOVE_CENTER, SettingCatalog.search("搬家") { "" }.first().destination)
        assertEquals(null, SettingCatalog.recentEntry("support.quick_start"))
        assertEquals(R.string.infoset_data_management, SettingCatalog.recentEntry("backup.page")?.breadcrumbRes?.last())
    }

    @Test
    fun bubbleMaterialAndReplySegmentationHaveDistinctSettings() {
        for (word in listOf("液态玻璃", "玻璃气泡", "bubble material")) {
            val hit = SettingCatalog.search(word) { "" }.first()
            assertEquals("interface.bubble_material", hit.id)
            assertEquals(SettingDestination.INTERFACE, hit.destination)
            assertEquals(R.string.setting_chat_appearance, hit.breadcrumbRes.last())
        }
        assertEquals("interface.split_bubble", SettingCatalog.search("前端自动") { "" }.first().id)
    }

    @Test
    fun repeatedKeystrokesReuseLabelsAndStillRankTheExactTitleFirst() {
        var calls = 0
        val index = SettingCatalog.SearchIndex { id ->
            calls++
            if (id == R.string.infoos_settings_font) "Font sample" else ""
        }
        val compiled = calls
        assertTrue(compiled > 0)
        assertTrue(index.search(" / — ").isEmpty())
        assertTrue(index.search("Fo").isNotEmpty())
        assertEquals(R.string.infoos_settings_font, index.search("FONT › sample").first().titleRes)
        assertEquals("interface.font_size", index.search("字号").first().id)
        assertEquals(compiled, calls)
    }

    @Test
    fun fontControlsAndLegacyShortcutsLeadToFontSettings() {
        val font = listOf(R.string.settings, R.string.infoos_settings_display_brightness, R.string.infoos_settings_font)
        for (word in listOf("字体大小", "文字大小", "字号", "聊天字体", "导入字体", "TTF", "text size")) {
            val hit = SettingCatalog.search(word) { "" }.first()
            assertEquals(SettingDestination.FONT, hit.destination)
            assertEquals(font, hit.breadcrumbRes)
        }
        assertEquals("interface.font_size", SettingCatalog.recentEntry("infoos.text_size")?.id)
        assertEquals("interface.custom_font", SettingCatalog.recentEntry("infoos.custom_font")?.id)
        for (word in listOf("上下文压缩", "压缩阈值", "token阈值")) {
            assertEquals(SettingDestination.MEMORY, SettingCatalog.search(word) { "" }.first().destination)
        }
    }

    @Test fun recallItemsAreDiscoverableAndReopenAtTheirOwnControl() {
        val index = SettingCatalog.SearchIndex { "" }
        assertEquals("memory.recall", index.search("召回").first().id)
        assertTrue(index.search("召回").size >= 5)
        for ((q, route) in mapOf(
            "召回星系账本条目" to "recall/ledgers",
            "星系账本召回" to "recall/ledgers",
            "galaxy ledger recall" to "recall/ledgers",
            "星系账本" to "galaxies",
            "原子记忆最低匹配分" to "recall/score",
            "原子与账本最低匹配分" to "recall/score",
            "最低匹配分" to "recall/score",
            "召回条数" to "recall/count",
            "召回预算上限" to "recall/limit",
            "召回默认预算" to "recall/budget",
            "请求上下文总预算" to "recall/request",
            "回滚批次" to "windows",
            "历史压缩" to "compression",
            "同步目录" to "sync",
            "原子打标" to "organize",
        )) {
            val entry = index.search(q).first()
            assertEquals(q, route, entry.memoryRoute)
            assertEquals(route, SettingCatalog.recentEntry(entry.id)?.memoryRoute)
            assertEquals(R.string.memory_settings_title, entry.breadcrumbRes[2])
        }
    }

    @Test fun recallSearchOpensAireMemoryGroup() {
        for (q in listOf("召回", "召回条数", "最低匹配分")) {
            val hit = SettingCatalog.search(q) { "" }.first()
            assertEquals("recall", hit.memorySection)
            assertEquals(R.string.infoos_settings_aire_intelligence, hit.breadcrumbRes[1])
        }
    }

    @Test fun obsoleteSyntheticRecallIsNotASettingsDestination() {
        assertEquals(null, SettingCatalog.recentEntry("memory.recall.inspector"))
        assertTrue(SettingCatalog.entries.none { it.memoryRoute == "recall/inspector" })
        assertTrue(SettingCatalog.search("recall inspector") { "" }.none { it.memoryRoute == "recall/inspector" })
    }

    @Test
    fun everyEntryHasUniqueStableIdentityAndDestination() {
        val entries = SettingCatalog.entries

        assertTrue(entries.size >= 140)
        assertEquals(entries.size, entries.map { it.id }.distinct().size)
        assertTrue(entries.all { it.id.isNotBlank() })
        assertTrue(entries.all { it.breadcrumbRes.isNotEmpty() })
    }

    @Test
    fun everyVisibleTitleCanBeFound() {
        SettingCatalog.entries.forEach { expected ->
            val results = SettingCatalog.search("needle") { resourceId ->
                if (resourceId == expected.titleRes) "needle" else ""
            }

            assertTrue("Missing ${expected.id}", expected in results)
        }
    }

    @Test
    fun nestedAndAliasSearchesReachTheirOwningPages() {
        val emptyResolver: (Int) -> String = { "" }

        assertEquals(
            SettingDestination.INTERFACE,
            SettingCatalog.search("latex", emptyResolver).first().destination,
        )
        assertEquals(
            SettingDestination.NETWORK,
            SettingCatalog.search("socks5", emptyResolver).first().destination,
        )
        assertEquals(
            SettingDestination.BACKUP,
            SettingCatalog.search("整屋备份", emptyResolver).first().destination,
        )
        assertEquals(
            SettingDestination.EXTENSIONS,
            SettingCatalog.search("工作区", emptyResolver).first().destination,
        )
        assertEquals(
            SettingDestination.AIRE_INTELLIGENCE,
            SettingCatalog.search("Aire 与智能", emptyResolver).first().destination,
        )
        assertEquals(
            SettingDestination.AUTONOMOUS_ACTIVITY,
            SettingCatalog.search("heartbeat", emptyResolver).first().destination,
        )
        assertEquals(
            SettingDestination.APPS_SERVICES,
            SettingCatalog.search("App 与服务", emptyResolver).first().destination,
        )
        assertEquals(
            SettingDestination.FONT,
            SettingCatalog.search("TTF", emptyResolver).first().destination,
        )
        assertEquals(
            SettingDestination.PROVIDERS,
            SettingCatalog.search("Codex 订阅额度", emptyResolver).first().destination,
        )
        assertEquals(
            SettingDestination.CROSS_APP_OPERATIONS,
            SettingCatalog.search("维修队列", emptyResolver).first().destination,
        )
    }

    @Test
    fun modeSearchBreadcrumbsFollowVisibleMenus() {
        val settings = R.string.settings
        val display = R.string.infoos_settings_display_brightness
        val aire = R.string.infoos_settings_aire_intelligence
        val routes = mapOf(
            "search.page" to listOf(settings, aire, R.string.setting_page_providers),
            "models.page" to listOf(settings, aire, R.string.setting_page_assistant,
                R.string.assistant_page_tab_prompt, R.string.setting_model_routing_title),
            "aire.context_workbench" to listOf(settings, aire, R.string.setting_page_assistant,
                R.string.assistant_page_tab_prompt),
            "infoos.autonomous_activity" to listOf(settings, aire, R.string.setting_page_assistant),
            "aire.daddy_home" to listOf(settings, aire, R.string.infoset_desktop_habitat),
            "infoos.appearance" to listOf(settings, display),
            "theme.amoled" to listOf(settings, display, R.string.setting_page_preferences_theme),
            "interface.background_effect" to listOf(settings, display, R.string.setting_page_preferences_ui),
            "interface.background_effect_type" to listOf(settings, display, R.string.setting_page_preferences_ui),
            "general.voice_listen" to
                listOf(settings, R.string.infoos_settings_general, R.string.setting_page_preferences_general),
            "extensions.mode_injections" to listOf(
                settings,
                R.string.infoos_settings_apps_services,
                R.string.setting_page_extensions,
                R.string.extensions_page_prompts
            ),
        )
        val entries = SettingCatalog.entries.associateBy { it.id }
        routes.forEach { (id, path) -> assertEquals(id, path, entries.getValue(id).breadcrumbRes) }
        assertEquals("infoos.appearance", SettingCatalog.search("颜色模式") { "" }.single().id)
    }

    @Test
    fun multipleTokensMustMatchTheSameSettingEntry() {
        val results = SettingCatalog.search("导入 备份") { "" }

        assertTrue(results.any { it.id == "backup.local_import" })
        assertTrue(results.none { it.id == "backup.local_export" })
    }

    @Test fun recallAndPermissionSearchFindBothWordOrdersAndReturnToAire() {
        val index = SettingCatalog.SearchIndex { id -> when (id) {
            R.string.infoos_settings_aire_intelligence -> "Aire"
            R.string.memory_settings_title -> "记忆设置"
            R.string.memory_group_recall -> "召回与上下文预算"
            else -> ""
        } }
        for ((query, route) in mapOf(
            "召回" to "recall",
            "召回记忆" to "recall",
            "记忆召回设置" to "recall",
            "Aire 召回记忆设置" to "recall",
            "召回阈值" to "recall/score",
            "召回数量" to "recall/count",
            "召回权重" to "recall/time",
            "召回原文" to "recall/messages",
            "默认召回预算" to "recall/budget",
            "记忆召回预算上限" to "recall/limit",
            "召回保留轮次" to "recall/turns",
            "撤销工具授权" to "grants",
            "持久授权" to "grants",
        )) {
            val hit = index.search(query).first()
            assertEquals(query, route, hit.memoryRoute)
            assertEquals(R.string.infoos_settings_aire_intelligence, hit.breadcrumbRes[1])
        }
    }
}
