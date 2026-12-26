package me.rerere.rikkahub.ui.pages.setting

import androidx.annotation.StringRes
import me.rerere.rikkahub.R
import java.util.Locale

enum class SettingDestination {
    ROOT,
    ACCOUNT,
    PERSONAL_INFO,
    LOGIN_SECURITY,
    INFOOS_GENERAL,
    SOFTWARE_UPDATE,
    AIRE_INTELLIGENCE,
    DADDY_HOME,
    ACTIVITY_JOURNAL,
    AUTONOMOUS_ACTIVITY,
    CONTEXT_WORKBENCH,
    APPS_SERVICES,
    DISPLAY_BRIGHTNESS,
    OPENING_SCENE,
    FONT,
    HOME_DOCK,
    DESKTOP_FOLDERS,
    WALLPAPER,
    INFOOS_NOTIFICATIONS,
    CHAT_NOTIFICATIONS,
    MAILBOX_NOTIFICATIONS,
    MAILBOX_SETTINGS,
    SETTINGS_NOTIFICATIONS,
    THEME,
    NOTIFICATIONS,
    GENERAL,
    INTERFACE,
    MEMORY,
    NETWORK,
    ASSISTANTS,
    EXTENSIONS,
    MODE_INJECTIONS,
    MODELS,
    MODEL_ROUTING,
    PROVIDERS,
    SEARCH_SERVICE,
    SPEECH,
    MEDIA,
    MCP,
    WEB_SERVER,
    CROSS_APP_OPERATIONS,
    BACKUP,
    STORAGE,
    ABOUT,
    DATA_MANAGEMENT,
    REFERENCES,
    MOVE_CENTER,
    REQUEST_LOGS,
}

data class SettingSearchEntry(
    val id: String,
    @StringRes val titleRes: Int,
    val destination: SettingDestination,
    val breadcrumbRes: List<Int>,
    val aliases: Set<String> = emptySet(),
) {
    val osOnly: Boolean get() = destination == SettingDestination.HOME_DOCK ||
        destination == SettingDestination.DESKTOP_FOLDERS || destination == SettingDestination.WALLPAPER
}

object SettingCatalog {
    private val display = R.string.infoos_settings_display_brightness
    private val general = R.string.infoos_settings_general
    private val apps = R.string.infoos_settings_apps_services
    private val aire = R.string.infoos_settings_aire_intelligence
    private val notifications = R.string.infoos_settings_notifications

    private fun entry(
        id: String,
        @StringRes title: Int,
        destination: SettingDestination,
        @StringRes group: Int,
        vararg parents: Int,
        aliases: Set<String> = emptySet(),
    ) = SettingSearchEntry(
        id = id,
        titleRes = title,
        destination = destination,
        breadcrumbRes = listOf(R.string.settings, group) + parents.toList(),
        aliases = aliases,
    )

    val entries: List<SettingSearchEntry> = listOf(
        entry(
            "infoos.account",
            R.string.infoos_settings_account,
            SettingDestination.ACCOUNT,
            R.string.infoos_settings_account,
            aliases = setOf("账号", "account")
        ),
        entry(
            "aire.context_workbench",
            R.string.context_workbench_title,
            SettingDestination.CONTEXT_WORKBENCH,
            aire,
            R.string.setting_page_assistant,
            R.string.assistant_page_tab_prompt,
            aliases = setOf("上下文编排", "prompt slots", "context layers", "最小上下文", "提示词插槽"),
        ),
        entry(
            "infoos.personal_info",
            R.string.infoos_settings_personal_info,
            SettingDestination.PERSONAL_INFO,
            R.string.infoos_settings_account,
            aliases = setOf("个人信息", "personal information")
        ),
        entry(
            "infoos.display_name",
            R.string.infoos_settings_display_name,
            SettingDestination.PERSONAL_INFO,
            R.string.infoos_settings_account,
            R.string.infoos_settings_personal_info,
            aliases = setOf("昵称", "display name")
        ),
        entry(
            "infoos.avatar",
            R.string.infoos_settings_decorative_avatar,
            SettingDestination.PERSONAL_INFO,
            R.string.infoos_settings_account,
            R.string.infoos_settings_personal_info,
            aliases = setOf("头像", "avatar")
        ),
        entry(
            "infoos.login_security",
            R.string.infoos_settings_login_security,
            SettingDestination.LOGIN_SECURITY,
            R.string.infoos_settings_account,
            aliases = setOf("密码", "指纹", "security")
        ),
        entry(
            "infoos.passcode",
            R.string.infoos_settings_set_password,
            SettingDestination.LOGIN_SECURITY,
            R.string.infoos_settings_account,
            R.string.infoos_settings_login_security,
            aliases = setOf("6位密码", "passcode")
        ),
        entry(
            "infoos.fingerprint",
            R.string.infoos_settings_fingerprint,
            SettingDestination.LOGIN_SECURITY,
            R.string.infoos_settings_account,
            R.string.infoos_settings_login_security,
            aliases = setOf("指纹验证", "fingerprint", "biometric")
        ),
        entry(
            "infoos.require_passcode",
            R.string.infoos_settings_require_password,
            SettingDestination.LOGIN_SECURITY,
            R.string.infoos_settings_account,
            R.string.infoos_settings_login_security
        ),
        entry(
            "infoos.require_passcode_minutes",
            R.string.infoos_settings_minutes,
            SettingDestination.LOGIN_SECURITY,
            R.string.infoos_settings_account,
            R.string.infoos_settings_login_security,
            aliases = setOf("等待时间", "密码分钟数")
        ),
        entry(
            "infoos.account_backup",
            R.string.infoos_settings_backup,
            SettingDestination.BACKUP,
            R.string.infoos_settings_account,
            aliases = setOf("立即备份", "backup")
        ),
        entry(
            "infoos.sign_out",
            R.string.infoos_settings_sign_out,
            SettingDestination.ACCOUNT,
            R.string.infoos_settings_account,
            aliases = setOf("退出账号", "sign out")
        ),

        entry(
            "infoos.general",
            R.string.infoos_settings_general,
            SettingDestination.INFOOS_GENERAL,
            R.string.infoos_settings_general,
            aliases = setOf("通用", "general")
        ),
        entry(
            "infoos.software_update",
            R.string.infoos_settings_software_update,
            SettingDestination.SOFTWARE_UPDATE,
            R.string.infoos_settings_general,
            aliases = setOf("版本更新", "software update")
        ),
        entry(
            "infoos.automatic_updates",
            R.string.infoos_settings_automatic_updates,
            SettingDestination.SOFTWARE_UPDATE,
            R.string.infoos_settings_general,
            R.string.infoos_settings_software_update,
            aliases = setOf("wifi下载", "自动下载", "automatic updates")
        ),
        entry(
            "infoos.update_now",
            R.string.infoos_settings_update_now,
            SettingDestination.SOFTWARE_UPDATE,
            R.string.infoos_settings_general,
            R.string.infoos_settings_software_update
        ),

        entry(
            "infoos.aire_intelligence",
            R.string.infoos_settings_aire_intelligence,
            SettingDestination.AIRE_INTELLIGENCE,
            R.string.infoos_settings_aire_intelligence,
            aliases = setOf("Agent与智能", "Agent 与智能", "Aire 与智能", "助手", "模型", "Provider", "智能")
        ),
        entry(
            "aire.daddy_home",
            R.string.aire_daddy_home,
            SettingDestination.DADDY_HOME,
            R.string.infoos_settings_aire_intelligence,
            R.string.infoset_desktop_habitat,
            aliases = setOf("Daddy Home", "星核", "能力授权")
        ),
        entry(
            "aire.activity_journal",
            R.string.infoset_desktop_habitat,
            SettingDestination.ACTIVITY_JOURNAL,
            R.string.infoos_settings_aire_intelligence,
            aliases = setOf("活动记录", "Daddy 的活动", "Activity Journal")
        ),
        entry(
            "infoos.autonomous_activity",
            R.string.infoos_settings_autonomous_activity,
            SettingDestination.AUTONOMOUS_ACTIVITY,
            R.string.infoos_settings_aire_intelligence,
            R.string.setting_page_assistant,
            aliases = setOf("自主活动", "heartbeat", "活跃时段", "暂停", "每日额度", "后台活动")
        ),
        entry(
            "infoos.apps_services",
            R.string.infoos_settings_apps_services,
            SettingDestination.APPS_SERVICES,
            R.string.infoos_settings_apps_services,
            aliases = setOf("App 与服务", "扩展", "MCP", "网页服务", "apps")
        ),
        entry(
            "mailbox.settings",
            R.string.infoos_settings_mailbox,
            SettingDestination.MAILBOX_SETTINGS,
            R.string.infoos_settings_apps_services,
            aliases = setOf("信箱", "未来信", "信箱设置", "信箱数据管理", "信件生命周期", "到期提醒", "mailbox")
        ),
        entry(
            "mailbox.data",
            R.string.infoos_settings_mailbox,
            SettingDestination.MAILBOX_SETTINGS,
            R.string.infoos_settings_apps_services,
            aliases = setOf("信箱数据管理", "单 App 导出", "信箱导出", "历史信件导入", "存储维护")
        ),
        entry(
            "mailbox.notifications",
            R.string.infoos_settings_mailbox,
            SettingDestination.MAILBOX_NOTIFICATIONS,
            R.string.infoos_settings_notifications,
            aliases = setOf("信箱通知", "未来信到期", "内部提醒", "Android 信箱通知")
        ),

        entry(
            "infoos.display",
            R.string.infoos_settings_display_brightness,
            SettingDestination.DISPLAY_BRIGHTNESS,
            R.string.infoos_settings_display_brightness,
            aliases = setOf("显示", "亮度", "display")
        ),
        entry(
            "infoos.appearance",
            R.string.infoos_settings_appearance,
            SettingDestination.DISPLAY_BRIGHTNESS,
            R.string.infoos_settings_display_brightness,
            aliases = setOf("浅色", "深色", "自动模式", "颜色模式", "跟随系统", "color mode", "system theme", "light", "dark", "appearance")
        ),
        entry(
            "infoos.appearance_auto",
            R.string.infoos_settings_appearance_auto,
            SettingDestination.DISPLAY_BRIGHTNESS,
            R.string.infoos_settings_display_brightness,
            aliases = setOf("定时外观", "自动深色")
        ),
        entry(
            "infoos.appearance_schedule",
            R.string.infoos_settings_appearance_schedule,
            SettingDestination.DISPLAY_BRIGHTNESS,
            R.string.infoos_settings_display_brightness,
            aliases = setOf("浅色时间", "深色时间", "schedule")
        ),
        entry(
            "infoos.opening",
            R.string.setting_opening_scene,
            SettingDestination.OPENING_SCENE,
            R.string.infoos_settings_display_brightness,
            aliases = setOf("开屏", "开屏礼", "场景", "天气", "时段", "转换器")
        ),
        entry(
            "infoos.font",
            R.string.infoos_settings_font,
            SettingDestination.FONT,
            R.string.infoos_settings_display_brightness,
            aliases = setOf("字体", "font")
        ),
        entry(
            "infoos.bold_text",
            R.string.infoos_settings_bold_text,
            SettingDestination.FONT,
            R.string.infoos_settings_display_brightness,
            R.string.infoos_settings_font,
            aliases = setOf("粗体", "bold text")
        ),

        entry(
            "infoos.home_dock",
            R.string.infoos_settings_home_dock,
            SettingDestination.HOME_DOCK,
            R.string.infoos_settings_home_dock,
            aliases = setOf("桌面", "主屏", "dock")
        ),
        entry(
            "infoos.desktop_layout",
            R.string.infoos_settings_desktop_layout,
            SettingDestination.HOME_DOCK,
            R.string.infoos_settings_home_dock,
            aliases = setOf("4x6", "4x7", "5x9", "桌面网格")
        ),
        entry(
            "infoos.lock_layout",
            R.string.infoos_settings_lock_layout,
            SettingDestination.HOME_DOCK,
            R.string.infoos_settings_home_dock
        ),
        entry(
            "infoos.folders",
            R.string.infoos_settings_desktop_folders,
            SettingDestination.DESKTOP_FOLDERS,
            R.string.infoos_settings_home_dock,
            aliases = setOf("文件夹网格", "folder")
        ),
        entry(
            "infoos.folder_cover",
            R.string.infoos_settings_folder_cover_size,
            SettingDestination.DESKTOP_FOLDERS,
            R.string.infoos_settings_home_dock,
            R.string.infoos_settings_desktop_folders,
            aliases = setOf("1x1", "2x2", "文件夹封面")
        ),
        entry(
            "infoos.folder_grid",
            R.string.infoos_settings_folder_expanded_grid,
            SettingDestination.DESKTOP_FOLDERS,
            R.string.infoos_settings_home_dock,
            R.string.infoos_settings_desktop_folders,
            aliases = setOf("3x3", "3x4", "4x4", "文件夹展开")
        ),
        entry(
            "infoos.folder_new",
            R.string.infoos_settings_new_folder,
            SettingDestination.DESKTOP_FOLDERS,
            R.string.infoos_settings_home_dock,
            R.string.infoos_settings_desktop_folders,
            aliases = setOf("创建文件夹", "folder name")
        ),
        entry(
            "infoos.large_icons",
            R.string.infoos_settings_large_icons,
            SettingDestination.HOME_DOCK,
            R.string.infoos_settings_home_dock
        ),
        entry(
            "infoos.new_apps",
            R.string.infoos_settings_new_apps,
            SettingDestination.HOME_DOCK,
            R.string.infoos_settings_home_dock,
            aliases = setOf("仅抽屉", "主屏抽屉")
        ),
        entry(
            "infoos.show_dock",
            R.string.infoos_settings_show_dock,
            SettingDestination.HOME_DOCK,
            R.string.infoos_settings_home_dock
        ),
        entry(
            "infoos.drawer_entry",
            R.string.infoos_settings_drawer_entry,
            SettingDestination.HOME_DOCK,
            R.string.infoos_settings_home_dock
        ),
        entry(
            "infoos.suggestions",
            R.string.infoos_settings_suggestions,
            SettingDestination.HOME_DOCK,
            R.string.infoos_settings_home_dock
        ),
        entry(
            "infoos.dock_scale",
            R.string.infoos_settings_dock_scale,
            SettingDestination.HOME_DOCK,
            R.string.infoos_settings_home_dock
        ),
        entry(
            "infoos.home_badges",
            R.string.infoos_settings_home_badges,
            SettingDestination.HOME_DOCK,
            R.string.infoos_settings_home_dock
        ),
        entry(
            "infoos.dock_badges",
            R.string.infoos_settings_dock_badges,
            SettingDestination.HOME_DOCK,
            R.string.infoos_settings_home_dock
        ),
        entry(
            "infoos.dock_material",
            R.string.infoos_settings_material,
            SettingDestination.HOME_DOCK,
            R.string.infoos_settings_home_dock,
            aliases = setOf("毛玻璃", "liquid glass")
        ),
        entry(
            "infoos.dock_transparency",
            R.string.infoos_settings_transparency,
            SettingDestination.HOME_DOCK,
            R.string.infoos_settings_home_dock
        ),
        entry(
            "infoos.dock_effect",
            R.string.infoos_settings_effect_strength,
            SettingDestination.HOME_DOCK,
            R.string.infoos_settings_home_dock
        ),

        entry(
            "infoos.wallpaper",
            R.string.infoos_settings_wallpaper,
            SettingDestination.WALLPAPER,
            R.string.infoos_settings_wallpaper,
            aliases = setOf("锁屏壁纸", "桌面壁纸", "wallpaper")
        ),
        entry(
            "infoos.add_wallpaper",
            R.string.infoos_settings_add_wallpaper,
            SettingDestination.WALLPAPER,
            R.string.infoos_settings_wallpaper
        ),
        entry(
            "infoos.lock_wallpaper",
            R.string.infoos_settings_lock_wallpaper,
            SettingDestination.WALLPAPER,
            R.string.infoos_settings_wallpaper
        ),
        entry(
            "infoos.home_wallpaper",
            R.string.infoos_settings_home_wallpaper,
            SettingDestination.WALLPAPER,
            R.string.infoos_settings_wallpaper
        ),
        entry(
            "infoos.wallpaper_customize",
            R.string.infoos_settings_customize,
            SettingDestination.WALLPAPER,
            R.string.infoos_settings_wallpaper,
            aliases = setOf("壁纸缩放", "壁纸位置", "裁切")
        ),

        entry(
            "infoos.notifications",
            R.string.infoos_settings_notifications,
            SettingDestination.INFOOS_NOTIFICATIONS,
            R.string.infoos_settings_notifications,
            aliases = setOf("通知设置", "notifications")
        ),
        entry(
            "infoos.chat_notifications",
            R.string.infoos_settings_chat,
            SettingDestination.CHAT_NOTIFICATIONS,
            R.string.infoos_settings_notifications,
            aliases = setOf("聊天通知")
        ),
        entry(
            "infoos.mailbox_notifications",
            R.string.infoos_settings_mailbox,
            SettingDestination.MAILBOX_NOTIFICATIONS,
            R.string.infoos_settings_notifications,
            aliases = setOf("信箱通知")
        ),
        entry(
            "infoos.settings_notifications",
            R.string.infoos_settings_settings_app,
            SettingDestination.SETTINGS_NOTIFICATIONS,
            R.string.infoos_settings_notifications,
            aliases = setOf("设置通知", "更新提醒")
        ),
        entry(
            "infoos.allow_notifications",
            R.string.infoos_settings_allow_notifications,
            SettingDestination.CHAT_NOTIFICATIONS,
            R.string.infoos_settings_notifications,
            R.string.infoos_settings_chat
        ),
        entry(
            "infoos.notification_lock",
            R.string.infoos_settings_lock_screen,
            SettingDestination.CHAT_NOTIFICATIONS,
            R.string.infoos_settings_notifications,
            R.string.infoos_settings_chat
        ),
        entry(
            "infoos.notification_floating",
            R.string.infoos_settings_floating,
            SettingDestination.CHAT_NOTIFICATIONS,
            R.string.infoos_settings_notifications,
            R.string.infoos_settings_chat
        ),
        entry(
            "infoos.notification_badge",
            R.string.infoos_settings_badge,
            SettingDestination.CHAT_NOTIFICATIONS,
            R.string.infoos_settings_notifications,
            R.string.infoos_settings_chat
        ),
        entry(
            "infoos.notification_details",
            R.string.infoos_settings_show_details,
            SettingDestination.CHAT_NOTIFICATIONS,
            R.string.infoos_settings_notifications,
            R.string.infoos_settings_chat
        ),

        entry(
            "theme.page",
            R.string.setting_page_preferences_theme,
            SettingDestination.THEME,
            display,
            aliases = setOf("外观", "配色", "theme")
        ),
        entry(
            "theme.dynamic_color",
            R.string.setting_page_dynamic_color,
            SettingDestination.THEME,
            display,
            R.string.setting_page_preferences_theme,
            aliases = setOf("取色", "壁纸配色", "material you", "dynamic color")
        ),
        entry(
            "theme.theme_setting",
            R.string.setting_page_theme_setting,
            SettingDestination.THEME,
            display,
            R.string.setting_page_preferences_theme,
            aliases = setOf("主题预设", "自定义主题", "theme preset")
        ),
        entry(
            "theme.amoled",
            R.string.setting_display_page_amoled_dark_mode_title,
            SettingDestination.THEME,
            display,
            R.string.setting_page_preferences_theme,
            aliases = setOf("纯黑", "oled", "amoled")
        ),

        entry(
            "notifications.page",
            R.string.setting_page_preferences_notification,
            SettingDestination.NOTIFICATIONS,
            notifications,
            aliases = setOf("消息提醒", "notification")
        ),
        entry(
            "notifications.update",
            R.string.setting_display_page_show_updates_title,
            SettingDestination.NOTIFICATIONS,
            notifications,
            R.string.setting_page_preferences_notification,
            aliases = setOf("版本更新", "更新提醒", "update reminder")
        ),
        entry(
            "notifications.generated",
            R.string.setting_display_page_notification_message_generated,
            SettingDestination.NOTIFICATIONS,
            notifications,
            R.string.setting_page_preferences_notification,
            aliases = setOf("回复完成", "生成完成", "message generated")
        ),
        entry(
            "notifications.live_update",
            R.string.setting_display_page_live_update_notification,
            SettingDestination.NOTIFICATIONS,
            notifications,
            R.string.setting_page_preferences_notification,
            aliases = setOf("实时进度", "live update")
        ),
        entry(
            "notifications.floating",
            R.string.setting_page_preferences_notification_floating_window,
            SettingDestination.NOTIFICATIONS,
            notifications,
            R.string.setting_page_preferences_notification,
            aliases = setOf("悬浮球", "浮窗", "floating window")
        ),
        entry(
            "notifications.overlay_permission",
            R.string.setting_page_preferences_notification_overlay_permission,
            SettingDestination.NOTIFICATIONS,
            notifications,
            R.string.setting_page_preferences_notification,
            aliases = setOf("悬浮窗权限", "overlay permission")
        ),
        entry(
            "notifications.battery",
            R.string.setting_page_preferences_notification_battery_optimization,
            SettingDestination.NOTIFICATIONS,
            notifications,
            R.string.setting_page_preferences_notification,
            aliases = setOf("后台运行", "省电", "battery optimization")
        ),

        entry(
            "general.page",
            R.string.setting_page_preferences_general,
            SettingDestination.GENERAL,
            general,
            aliases = setOf("常规设置", "general")
        ),
        entry(
            "general.new_chat",
            R.string.setting_display_page_create_new_conversation_on_start_title,
            SettingDestination.GENERAL,
            general,
            R.string.setting_page_preferences_general
        ),
        entry(
            "general.send_enter",
            R.string.setting_display_page_send_on_enter_title,
            SettingDestination.GENERAL,
            general,
            R.string.setting_page_preferences_general,
            aliases = setOf("回车发送", "enter to send")
        ),
        entry(
            "memory.page",
            R.string.memory_settings_title,
            SettingDestination.MEMORY,
            aire,
            aliases = setOf("记忆设置", "记忆管理", "Aire记忆", "记忆之宇", "忆脉", "memory")
        ),
        entry("memory.base", R.string.memory_group_base, SettingDestination.MEMORY, aire,
            R.string.memory_settings_title, aliases = setOf("基础与共享", "记忆开关", "全局记忆", "共享记忆", "引用最近聊天", "自动整理待处理记忆", "近期聊天", "参考历史聊天记录")),
        entry("memory.atoms", R.string.memory_group_atoms, SettingDestination.MEMORY, aire,
            R.string.memory_settings_title, aliases = setOf("窗口提取与审阅", "主时间线", "空闲做梦", "自动做梦", "做梦", "记忆提取", "从窗口提取记忆", "原子化", "触发时机", "自动范围", "自动保存", "置信度", "记忆模型辅助提取")),
        entry("memory.windows", R.string.memory_windows_title, SettingDestination.MEMORY, aire,
            R.string.memory_settings_title, R.string.memory_group_atoms,
            aliases = setOf("最近窗口", "窗口与审阅", "每批原文条数", "分批提取", "场外总结", "多段原话", "窗口记忆", "暂停", "提取新消息", "待审", "提交记录", "冲突", "回滚批次")),
        entry("memory.grants", R.string.memory_group_grants, SettingDestination.MEMORY, aire,
            R.string.memory_settings_title, aliases = setOf("工具授权与记录", "永久批准", "永久授权", "持久授权", "会话授权", "撤销工具授权", "始终允许", "批量授权", "撤销授权", "工具权限")),
        entry("memory.recall", R.string.memory_group_recall, SettingDestination.MEMORY, aire,
            R.string.memory_settings_title, aliases = setOf("召回与上下文预算", "召回", "记忆召回", "召回记忆", "召回设置", "记忆召回设置", "召回记忆设置", "memory recall", "撤销上次召回设置", "recall")),
        entry("memory.recall.request", R.string.memory_recall_request_control, SettingDestination.MEMORY, aire,
            R.string.memory_settings_title, R.string.memory_group_recall,
            aliases = setOf("请求上下文总预算", "请求上下文", "上下文总预算")),
        entry("memory.recall.atoms", R.string.memory_recall_atoms_control, SettingDestination.MEMORY, aire,
            R.string.memory_settings_title, R.string.memory_group_recall,
            aliases = setOf("召回原子记忆", "原子召回", "召回原子", "原子记忆召回")),
        entry("memory.recall.ledgers", R.string.memory_recall_ledgers_control, SettingDestination.MEMORY, aire,
            R.string.memory_settings_title, R.string.memory_group_recall,
            aliases = setOf("召回星系账本条目", "召回星系账本", "星系账本召回", "账本条目召回", "召回账本", "galaxy ledger recall")),
        entry("memory.recall.messages", R.string.memory_recall_messages_control, SettingDestination.MEMORY, aire,
            R.string.memory_settings_title, R.string.memory_group_recall,
            aliases = setOf("召回聊天原文", "原文召回", "聊天召回", "召回原文", "历史消息召回")),
        entry("memory.recall.count", R.string.memory_recall_count_control, SettingDestination.MEMORY, aire,
            R.string.memory_settings_title, R.string.memory_group_recall,
            aliases = setOf("召回条数", "召回数量", "召回条数上限", "topk", "top k")),
        entry("memory.recall.time", R.string.memory_recall_time_control, SettingDestination.MEMORY, aire,
            R.string.memory_settings_title, R.string.memory_group_recall,
            aliases = setOf("事件时间对排序的影响", "时间排序", "事件时间", "召回时间", "召回权重", "时间权重", "近期的事", "更早的往事")),
        entry("memory.recall.score", R.string.memory_recall_score_control, SettingDestination.MEMORY, aire,
            R.string.memory_settings_title, R.string.memory_group_recall,
            aliases = setOf("原子与账本最低匹配分", "账本最低匹配分", "原子记忆最低匹配分", "最低匹配分", "匹配度", "召回分数", "召回阈值", "记忆召回阈值", "最低召回分数")),
        entry("memory.recall.budget", R.string.memory_recall_budget_control, SettingDestination.MEMORY, aire,
            R.string.memory_settings_title, R.string.memory_group_recall,
            aliases = setOf("召回默认预算", "默认预算", "默认召回预算", "记忆召回预算")),
        entry("memory.recall.limit", R.string.memory_recall_limit_control, SettingDestination.MEMORY, aire,
            R.string.memory_settings_title, R.string.memory_group_recall,
            aliases = setOf("召回预算上限", "预算上限", "记忆召回预算上限", "主动召回")),
        entry("memory.recall.turns", R.string.memory_recall_turns_control, SettingDestination.MEMORY, aire,
            R.string.memory_settings_title, R.string.memory_group_recall,
            aliases = setOf("至少保留最近轮次", "最近轮次", "保留轮次", "保留最近轮次", "召回保留轮次")),
        entry("memory.recall.inspector", R.string.memory_recall_inspector, SettingDestination.MEMORY, aire,
            R.string.memory_settings_title, R.string.memory_group_recall,
            aliases = setOf("召回检查器", "检查器", "recall inspector")),
        entry("memory.organize", R.string.memory_group_organize, SettingDestination.MEMORY, aire,
            R.string.memory_settings_title, aliases = setOf("整理与打标", "记忆整理", "立即整理记忆", "原子打标", "标签", "归属", "提案", "变更", "冲突", "重试")),
        entry("memory.galaxies", R.string.memory_group_galaxies, SettingDestination.MEMORY, aire,
            R.string.memory_settings_title, aliases = setOf("星系", "星系账本", "更新账本", "星系复核", "合并星系")),
        entry("memory.decisions", R.string.memory_group_decisions, SettingDestination.MEMORY, aire,
            R.string.memory_settings_title, aliases = setOf("记忆决策", "汇总账本", "更新决策", "统合整理", "归类漂流星", "上下文注入内容", "整理记录与撤回")),
        entry("memory.sync", R.string.memory_group_sync, SettingDestination.MEMORY, aire,
            R.string.memory_settings_title, aliases = setOf("记忆模型与同步", "忆脉处理", "同步时刻", "记忆模型", "提取模型", "整理模型", "记忆同步", "GitHub同步", "同步目录", "空闲同步", "多端同步", "向量模型", "共用记忆池", "同步设置")),
        entry("memory.clock", R.string.memory_group_clock, SettingDestination.MEMORY, aire,
            R.string.memory_settings_title, aliases = setOf("时间提醒", "时间提醒间隔", "时间间隔", "提醒间隔")),
        entry(
            "general.auto_compress",
            R.string.memory_setting_compression,
            SettingDestination.MEMORY,
            aire,
            R.string.memory_settings_title,
            aliases = setOf("历史压缩", "上下文压缩", "自动压缩", "auto compress")
        ),
        entry(
            "general.compress_threshold",
            R.string.memory_setting_context_threshold,
            SettingDestination.MEMORY,
            aire,
            R.string.memory_settings_title,
            aliases = setOf("压缩阈值", "上下文阈值")
        ),
        entry(
            "memory.token_threshold",
            R.string.memory_setting_token_threshold,
            SettingDestination.MEMORY,
            aire,
            R.string.memory_settings_title,
            aliases = setOf("token阈值", "token threshold")
        ),
        entry(
            "general.message_jumper",
            R.string.setting_display_page_show_message_jumper_title,
            SettingDestination.GENERAL,
            general,
            R.string.setting_page_preferences_general,
            aliases = setOf("消息跳转", "jumper")
        ),
        entry(
            "general.jumper_position",
            R.string.setting_display_page_message_jumper_position_title,
            SettingDestination.GENERAL,
            general,
            R.string.setting_page_preferences_general
        ),
        entry(
            "general.auto_scroll",
            R.string.setting_display_page_enable_auto_scroll_title,
            SettingDestination.GENERAL,
            general,
            R.string.setting_page_preferences_general,
            aliases = setOf("自动滚动", "auto scroll")
        ),
        entry(
            "general.haptic",
            R.string.setting_display_page_enable_message_generation_haptic_effect_title,
            SettingDestination.GENERAL,
            general,
            R.string.setting_page_preferences_general,
            aliases = setOf("震动", "触觉", "haptic")
        ),
        entry(
            "general.skip_crop",
            R.string.setting_display_page_skip_crop_image_title,
            SettingDestination.GENERAL,
            general,
            R.string.setting_page_preferences_general,
            aliases = setOf("图片裁剪", "crop image")
        ),
        entry(
            "general.long_text_file",
            R.string.setting_display_page_paste_long_text_as_file_title,
            SettingDestination.GENERAL,
            general,
            R.string.setting_page_preferences_general,
            aliases = setOf("长文本文件", "paste long text")
        ),
        entry(
            "general.long_text_threshold",
            R.string.setting_display_page_paste_long_text_threshold_title,
            SettingDestination.GENERAL,
            general,
            R.string.setting_page_preferences_general
        ),
        entry(
            "general.volume_scroll",
            R.string.setting_display_page_volume_key_scroll_title,
            SettingDestination.GENERAL,
            general,
            R.string.setting_page_preferences_general,
            aliases = setOf("音量键滚动", "volume key scroll")
        ),
        entry(
            "general.volume_ratio",
            R.string.setting_display_page_volume_key_scroll_ratio,
            SettingDestination.GENERAL,
            general,
            R.string.setting_page_preferences_general
        ),
        entry(
            "general.tts_speed",
            R.string.setting_tts_page_default_playback_speed,
            SettingDestination.GENERAL,
            general,
            R.string.setting_page_preferences_general,
            aliases = setOf("朗读速度", "语速", "playback speed")
        ),
        entry(
            "general.tts_quote",
            R.string.setting_display_page_tts_only_read_quoted_title,
            SettingDestination.GENERAL,
            general,
            R.string.setting_page_preferences_general
        ),
        entry(
            "general.tts_brackets",
            R.string.setting_display_page_tts_read_outside_brackets_title,
            SettingDestination.GENERAL,
            general,
            R.string.setting_page_preferences_general
        ),
        entry(
            "general.tts_auto_play",
            R.string.setting_display_page_auto_play_tts_title,
            SettingDestination.GENERAL,
            general,
            R.string.setting_page_preferences_general,
            aliases = setOf("自动朗读", "auto play tts")
        ),
        entry(
            "general.voice_listen",
            R.string.setting_display_page_voice_listen_while_replying_title,
            SettingDestination.GENERAL,
            general,
            R.string.setting_page_preferences_general
        ),

        entry(
            "interface.page",
            R.string.setting_page_preferences_ui,
            SettingDestination.INTERFACE,
            display,
            aliases = setOf("显示", "界面", "interface", "ui", "陀螺仪", "星图随手机轻移", "视差", "gyroscope")
        ),
        entry(
            "interface.user_avatar",
            R.string.setting_display_page_show_user_avatar_title,
            SettingDestination.INTERFACE,
            display,
            R.string.setting_page_preferences_ui,
            aliases = setOf("用户头像", "avatar")
        ),
        entry(
            "interface.assistant_bubble",
            R.string.setting_display_page_show_assistant_bubble_title,
            SettingDestination.INTERFACE,
            display,
            R.string.setting_page_preferences_ui,
            aliases = setOf("助手气泡", "assistant bubble")
        ),
        entry(
            "interface.bubble_material",
            R.string.setting_chat_bubble_material,
            SettingDestination.INTERFACE,
            display,
            R.string.setting_page_preferences_ui,
            R.string.setting_chat_appearance,
            aliases = setOf(
                "玻璃气泡", "聊天气泡", "液态玻璃", "普通气泡", "glass bubbles", "bubble material",
                "玻璃实验室", "折射", "模糊", "滑动透镜", "气泡材质", "liquid glass", "glass lab"
            ),
        ),
        entry(
            "interface.split_bubble",
            R.string.setting_reply_bubbles_title,
            SettingDestination.INTERFACE,
            display,
            R.string.setting_page_preferences_ui,
            aliases = setOf("前端自动", "Aire 主动", "按段落拆分气泡", "模型主动分气泡")
        ),
        entry(
            "interface.bubble_opacity",
            R.string.setting_display_page_bubble_opacity_title,
            SettingDestination.INTERFACE,
            display,
            R.string.setting_page_preferences_ui,
            aliases = setOf("气泡透明度", "bubble opacity")
        ),
        entry(
            "interface.background_effect",
            R.string.setting_display_page_background_effect_title,
            SettingDestination.INTERFACE,
            display,
            R.string.setting_page_preferences_ui
        ),
        entry(
            "interface.background_effect_type",
            R.string.setting_display_page_background_effect_type,
            SettingDestination.INTERFACE,
            display,
            R.string.setting_page_preferences_ui
        ),
        entry(
            "interface.model_icon",
            R.string.setting_display_page_chat_list_model_icon_title,
            SettingDestination.INTERFACE,
            display,
            R.string.setting_page_preferences_ui
        ),
        entry(
            "interface.model_name",
            R.string.setting_display_page_show_model_name_title,
            SettingDestination.INTERFACE,
            display,
            R.string.setting_page_preferences_ui
        ),
        entry(
            "interface.datetime",
            R.string.setting_display_page_show_datetime_in_message_title,
            SettingDestination.INTERFACE,
            display,
            R.string.setting_page_preferences_ui,
            aliases = setOf("消息时间", "日期时间", "datetime")
        ),
        entry(
            "interface.token_usage",
            R.string.setting_display_page_show_token_usage_title,
            SettingDestination.INTERFACE,
            display,
            R.string.setting_page_preferences_ui,
            aliases = setOf("token 消耗", "令牌用量", "token usage")
        ),
        entry(
            "interface.hide_reasoning",
            R.string.interface_hide_reasoning,
            SettingDestination.INTERFACE,
            display,
            R.string.setting_page_preferences_ui,
            aliases = setOf("隐藏思考", "hide reasoning")
        ),
        entry(
            "interface.thinking",
            R.string.interface_omit_reasoning,
            SettingDestination.INTERFACE,
            display,
            R.string.setting_page_preferences_ui,
            aliases = setOf("思考内容", "thinking")
        ),
        entry(
            "interface.collapse_thinking",
            R.string.setting_display_page_auto_collapse_thinking_title,
            SettingDestination.INTERFACE,
            display,
            R.string.setting_page_preferences_ui
        ),
        entry(
            "interface.latex",
            R.string.setting_display_page_enable_latex_rendering_title,
            SettingDestination.INTERFACE,
            display,
            R.string.setting_page_preferences_ui,
            aliases = setOf("公式", "数学公式", "latex")
        ),
        entry(
            "interface.quote",
            R.string.setting_display_page_enable_quote_highlight_title,
            SettingDestination.INTERFACE,
            display,
            R.string.setting_page_preferences_ui,
            aliases = setOf("引用高亮", "quote highlight")
        ),
        entry(
            "interface.font_family",
            R.string.setting_display_page_chat_font_family_title,
            SettingDestination.FONT,
            display,
            R.string.infoos_settings_font,
            aliases = setOf("聊天字体", "字体系列", "font family")
        ),
        entry(
            "interface.custom_font",
            R.string.setting_display_page_custom_font_title,
            SettingDestination.FONT,
            display,
            R.string.infoos_settings_font,
            aliases = setOf("导入字体", "自定义字体", "ttf", "custom font")
        ),
        entry(
            "interface.font_size",
            R.string.setting_display_page_font_size_title,
            SettingDestination.FONT,
            display,
            R.string.infoos_settings_font,
            aliases = setOf("字体大小", "文字大小", "字号", "font size", "text size")
        ),
        entry(
            "interface.code_wrap",
            R.string.setting_display_page_code_block_auto_wrap_title,
            SettingDestination.INTERFACE,
            display,
            R.string.setting_page_preferences_ui
        ),
        entry(
            "interface.code_collapse",
            R.string.setting_display_page_code_block_auto_collapse_title,
            SettingDestination.INTERFACE,
            display,
            R.string.setting_page_preferences_ui
        ),
        entry(
            "interface.line_numbers",
            R.string.setting_display_page_show_line_numbers_title,
            SettingDestination.INTERFACE,
            display,
            R.string.setting_page_preferences_ui,
            aliases = setOf("代码行号", "line numbers")
        ),

        entry(
            "assistants.page",
            R.string.setting_page_assistant,
            SettingDestination.ASSISTANTS,
            aire,
            aliases = setOf("智能体", "角色", "上下文token预算", "Context Composer", "Current Shared State", "当前共同状态", "最近原文", "assistant", "agent")
        ),
        entry(
            "extensions.page",
            R.string.setting_page_extensions,
            SettingDestination.EXTENSIONS,
            apps,
            aliases = setOf("提示词", "技能", "工作区", "extensions", "skills", "prompts", "workspace")
        ),
        entry(
            "extensions.quick_messages",
            R.string.assistant_page_quick_messages,
            SettingDestination.EXTENSIONS,
            apps,
            R.string.setting_page_extensions,
            aliases = setOf("快捷消息", "quick messages")
        ),
        entry(
            "extensions.prompts",
            R.string.extensions_page_prompts,
            SettingDestination.MODE_INJECTIONS,
            apps,
            R.string.setting_page_extensions,
            aliases = setOf("提示词", "prompts")
        ),
        entry(
            "extensions.mode_injections",
            R.string.prompt_page_mode_injection_tab,
            SettingDestination.MODE_INJECTIONS,
            apps,
            R.string.setting_page_extensions,
            R.string.extensions_page_prompts,
            aliases = setOf("模式注入", "模式注入规则", "mode injection", "prompt injection")
        ),
        entry(
            "extensions.skills",
            R.string.extensions_page_agent_skills,
            SettingDestination.EXTENSIONS,
            apps,
            R.string.setting_page_extensions,
            aliases = setOf("技能", "skills")
        ),
        entry(
            "extensions.workspace",
            R.string.extensions_page_workspace,
            SettingDestination.EXTENSIONS,
            apps,
            R.string.setting_page_extensions,
            aliases = setOf("工作区", "workspace")
        ),
        entry(
            "models.page",
            R.string.setting_page_default_model,
            SettingDestination.MODELS,
            aire,
            R.string.setting_page_assistant,
            R.string.assistant_page_tab_prompt,
            R.string.setting_model_routing_title,
            aliases = setOf("默认模型", "提示词", "models")
        ),
        entry(
            "models.routing",
            R.string.setting_model_routing_title,
            SettingDestination.MODEL_ROUTING,
            aire,
            R.string.setting_page_assistant,
            R.string.assistant_page_tab_prompt,
            aliases = setOf("模型调度", "候选模型", "候选池", "candidate pool", "routing", "fallback", "runtime")
        ),
        entry(
            "models.chat",
            R.string.setting_model_page_chat_model,
            SettingDestination.MODELS,
            aire,
            R.string.setting_page_assistant,
            R.string.assistant_page_tab_prompt,
            R.string.setting_model_routing_title,
            R.string.setting_page_default_model,
            aliases = setOf("聊天模型", "chat model")
        ),
        entry(
            "models.fast",
            R.string.setting_model_page_fast_model,
            SettingDestination.MODELS,
            aire,
            R.string.setting_page_assistant,
            R.string.assistant_page_tab_prompt,
            R.string.setting_model_routing_title,
            R.string.setting_page_default_model,
            aliases = setOf("快速模型", "fast model")
        ),
        entry(
            "models.ocr",
            R.string.setting_model_page_ocr_model,
            SettingDestination.MODELS,
            aire,
            R.string.setting_page_assistant,
            R.string.assistant_page_tab_prompt,
            R.string.setting_model_routing_title,
            R.string.setting_page_default_model,
            aliases = setOf("识图", "ocr model")
        ),
        entry(
            "models.translate",
            R.string.setting_model_page_translate_model,
            SettingDestination.MODELS,
            aire,
            R.string.setting_page_assistant,
            R.string.assistant_page_tab_prompt,
            R.string.setting_model_routing_title,
            R.string.setting_page_default_model,
            aliases = setOf("翻译模型", "translate model")
        ),
        entry(
            "models.suggestion",
            R.string.setting_model_page_enable_suggestion,
            SettingDestination.MODELS,
            aire,
            R.string.setting_page_assistant,
            R.string.assistant_page_tab_prompt,
            R.string.setting_model_routing_title,
            R.string.setting_page_default_model,
            aliases = setOf("建议回复", "suggestion")
        ),
        entry(
            "providers.page",
            R.string.setting_page_providers,
            SettingDestination.PROVIDERS,
            aire,
            aliases = setOf("API", "密钥", "接口", "API价格", "缓存读取价格", "缓存写入价格", "费用估算", "provider")
        ),
        entry(
            "providers.add",
            R.string.setting_provider_page_add_provider,
            SettingDestination.PROVIDERS,
            aire,
            R.string.setting_page_providers,
            aliases = setOf("添加提供商", "add provider")
        ),
        entry(
            "providers.search",
            R.string.setting_provider_page_search_providers,
            SettingDestination.PROVIDERS,
            aire,
            R.string.setting_page_providers
        ),
        entry(
            "providers.scan",
            R.string.setting_provider_page_scan_qr_code,
            SettingDestination.PROVIDERS,
            aire,
            R.string.setting_page_providers,
            aliases = setOf("二维码导入", "scan qr code")
        ),
        entry(
            "providers.chatgpt_subscription",
            R.string.infoos_settings_chatgpt_subscription,
            SettingDestination.PROVIDERS,
            aire,
            R.string.setting_page_providers,
            aliases = setOf("Codex", "ChatGPT Pro", "订阅额度", "账号登录", "周限额", "OAuth")
        ),
        entry(
            "providers.grok_subscription",
            R.string.infoos_settings_grok_subscription,
            SettingDestination.PROVIDERS,
            aire,
            R.string.setting_page_providers,
            aliases = setOf("Grok", "订阅账号", "账号登录")
        ),
        entry(
            "search.page",
            R.string.setting_page_search_service,
            SettingDestination.SEARCH_SERVICE,
            aire,
            R.string.setting_page_providers,
            aliases = setOf("联网搜索", "web search", "search provider")
        ),
        entry(
            "search.result_size",
            R.string.setting_page_search_result_size,
            SettingDestination.SEARCH_SERVICE,
            aire,
            R.string.setting_page_providers,
            R.string.setting_page_search_service,
            aliases = setOf("搜索结果数", "result size")
        ),
        entry(
            "speech.page",
            R.string.setting_page_tts_service,
            SettingDestination.SPEECH,
            aire,
            R.string.setting_page_providers,
            aliases = setOf("语音识别", "语音合成", "tts", "asr", "speech")
        ),
        entry(
            "speech.tts",
            R.string.speech_tab_tts,
            SettingDestination.SPEECH,
            aire,
            R.string.setting_page_providers,
            R.string.setting_page_tts_service,
            aliases = setOf("文字转语音", "tts")
        ),
        entry(
            "speech.asr",
            R.string.speech_tab_asr,
            SettingDestination.SPEECH,
            aire,
            R.string.setting_page_providers,
            R.string.setting_page_tts_service,
            aliases = setOf("语音转文字", "asr")
        ),
        entry(
            "media.page",
            R.string.setting_page_media,
            SettingDestination.MEDIA,
            aire,
            R.string.setting_page_providers,
            aliases = setOf("图片生成", "视频生成", "image", "video", "media")
        ),
        entry(
            "media.providers",
            R.string.setting_media_page_providers,
            SettingDestination.MEDIA,
            aire,
            R.string.setting_page_providers,
            R.string.setting_page_media
        ),
        entry(
            "media.asset_storage",
            R.string.setting_media_page_asset_storage,
            SettingDestination.MEDIA,
            aire,
            R.string.setting_page_providers,
            R.string.setting_page_media,
            aliases = setOf("素材存储", "s3", "asset storage")
        ),

        entry(
            "network.page",
            R.string.setting_page_preferences_network,
            SettingDestination.NETWORK,
            general,
            aliases = setOf("网络请求", "network")
        ),
        entry(
            "network.auto_retry",
            R.string.setting_page_preferences_network_auto_retry,
            SettingDestination.NETWORK,
            general,
            R.string.setting_page_preferences_network,
            aliases = setOf("重试", "auto retry")
        ),
        entry(
            "network.user_agent",
            R.string.setting_page_preferences_network_user_agent,
            SettingDestination.NETWORK,
            general,
            R.string.setting_page_preferences_network,
            aliases = setOf("UA", "user agent")
        ),
        entry(
            "network.proxy",
            R.string.setting_page_preferences_network_proxy,
            SettingDestination.NETWORK,
            general,
            R.string.setting_page_preferences_network,
            aliases = setOf("HTTP代理", "SOCKS5", "proxy")
        ),
        entry(
            "mcp.page",
            R.string.setting_page_mcp,
            SettingDestination.MCP,
            apps,
            aliases = setOf("MCP服务器", "tools", "server")
        ),
        entry(
            "mcp.import",
            R.string.setting_mcp_page_import_title,
            SettingDestination.MCP,
            apps,
            R.string.setting_page_mcp,
            aliases = setOf("导入 MCP", "import mcp")
        ),
        entry(
            "web.page",
            R.string.setting_page_web_server,
            SettingDestination.WEB_SERVER,
            apps,
            aliases = setOf("网页访问", "局域网", "web server")
        ),
        entry(
            "web.port",
            R.string.setting_page_web_server_port,
            SettingDestination.WEB_SERVER,
            apps,
            R.string.setting_page_web_server,
            aliases = setOf("端口", "port")
        ),
        entry(
            "web.localhost",
            R.string.setting_page_web_server_localhost_only,
            SettingDestination.WEB_SERVER,
            apps,
            R.string.setting_page_web_server,
            aliases = setOf("本机访问", "localhost")
        ),
        entry(
            "web.auth",
            R.string.setting_page_web_server_jwt_enable,
            SettingDestination.WEB_SERVER,
            apps,
            R.string.setting_page_web_server,
            aliases = setOf("身份验证", "jwt", "authentication")
        ),
        entry(
            "web.password",
            R.string.setting_page_web_server_password,
            SettingDestination.WEB_SERVER,
            apps,
            R.string.setting_page_web_server,
            aliases = setOf("访问密码", "password")
        ),

        entry(
            "cross_app_operations.page",
            R.string.cross_app_operation_page_title,
            SettingDestination.CROSS_APP_OPERATIONS,
            general,
            aliases = setOf("跨 App 操作", "原子操作", "维修队列", "cross app operations")
        ),
        entry(
            "backup.page",
            R.string.setting_page_data_backup,
            SettingDestination.BACKUP,
            general,
            R.string.infoset_data_management,
            aliases = setOf("备份恢复", "整屋备份", "backup", "restore")
        ),
        entry(
            "backup.local_export",
            R.string.backup_page_local_backup_export,
            SettingDestination.BACKUP,
            general,
            R.string.infoset_data_management,
            R.string.setting_page_data_backup,
            aliases = setOf("导出备份", "本地导出", "export backup")
        ),
        entry(
            "backup.local_import",
            R.string.backup_page_local_backup_import,
            SettingDestination.BACKUP,
            general,
            R.string.infoset_data_management,
            R.string.setting_page_data_backup,
            aliases = setOf("导入备份", "本地导入", "import backup")
        ),
        entry(
            "backup.chatgpt_import",
            R.string.backup_page_import_from_chatgpt,
            SettingDestination.BACKUP,
            general,
            R.string.infoset_data_management,
            R.string.setting_page_data_backup,
            aliases = setOf("聊天记录", "数据管理", "ChatGPT ZIP", "conversations.json", "原文档案")
        ),
        entry(
            "backup.webdav",
            R.string.backup_page_webdav_backup,
            SettingDestination.BACKUP,
            general,
            R.string.infoset_data_management,
            R.string.setting_page_data_backup,
            aliases = setOf("WebDAV")
        ),
        entry(
            "backup.s3",
            R.string.backup_page_s3_backup,
            SettingDestination.BACKUP,
            general,
            R.string.infoset_data_management,
            R.string.setting_page_data_backup,
            aliases = setOf("S3")
        ),
        entry(
            "backup.reminder",
            R.string.backup_page_reminder,
            SettingDestination.BACKUP,
            general,
            R.string.infoset_data_management,
            R.string.setting_page_data_backup,
            aliases = setOf("备份提醒", "backup reminder")
        ),
        entry(
            "storage.page",
            R.string.setting_page_chat_storage,
            SettingDestination.STORAGE,
            general,
            R.string.infoset_data_management,
            aliases = setOf("文件管理", "缓存", "storage")
        ),
        entry(
            "storage.clean_all",
            R.string.setting_files_page_clean_all,
            SettingDestination.STORAGE,
            general,
            R.string.infoset_data_management,
            R.string.setting_page_chat_storage,
            aliases = setOf("清理全部", "clean all")
        ),
        entry(
            "storage.clean_older",
            R.string.setting_files_page_clean_title,
            SettingDestination.STORAGE,
            general,
            R.string.infoset_data_management,
            R.string.setting_page_chat_storage,
            aliases = setOf("清理旧文件", "older files")
        ),
        entry(
            "storage.avatars",
            R.string.setting_files_page_source_avatars,
            SettingDestination.STORAGE,
            general,
            R.string.infoset_data_management,
            R.string.setting_page_chat_storage,
            aliases = setOf("曾用头像", "avatar files")
        ),
        entry(
            "storage.wallpapers",
            R.string.setting_files_page_source_wallpapers,
            SettingDestination.STORAGE,
            general,
            R.string.infoset_data_management,
            R.string.setting_page_chat_storage,
            aliases = setOf("桌面壁纸", "锁屏壁纸")
        ),
        entry(
            "storage.uploads",
            R.string.setting_files_page_source_uploads,
            SettingDestination.STORAGE,
            general,
            R.string.infoset_data_management,
            R.string.setting_page_chat_storage,
            aliases = setOf("上传", "upload files")
        ),
        entry(
            "storage.machine_outputs",
            R.string.setting_files_page_source_machine_outputs,
            SettingDestination.STORAGE,
            general,
            R.string.infoset_data_management,
            R.string.setting_page_chat_storage,
            aliases = setOf("AI产出", "图片生成", "media creation")
        ),
        entry(
            "storage.stickers",
            R.string.setting_files_page_source_stickers,
            SettingDestination.STORAGE,
            general,
            R.string.infoset_data_management,
            R.string.setting_page_chat_storage,
            aliases = setOf("表情包", "sticker")
        ),

        entry(
            "about.page",
            R.string.setting_page_about,
            SettingDestination.ABOUT,
            general,
            aliases = setOf("版本", "InfoSET", "about")
        ),
        entry(
            "about.version",
            R.string.about_page_version,
            SettingDestination.ABOUT,
            general,
            R.string.setting_page_about,
            aliases = setOf("版本号", "version")
        ),
        entry(
            "about.github",
            R.string.about_page_github,
            SettingDestination.ABOUT,
            general,
            R.string.setting_page_about,
            aliases = setOf("源码", "github")
        ),
        entry(
            "about.license",
            R.string.about_page_license,
            SettingDestination.ABOUT,
            general,
            R.string.setting_page_about,
            aliases = setOf("开源许可", "license")
        ),
        entry(
            "about.system",
            R.string.about_page_system,
            SettingDestination.ABOUT,
            general,
            R.string.setting_page_about,
            aliases = setOf("系统信息", "system")
        ),
        entry("data.page", R.string.infoset_data_management, SettingDestination.DATA_MANAGEMENT, general,
            aliases = setOf("数据管理", "数据中心")),
        entry("data.references", R.string.object_reference_page_title, SettingDestination.REFERENCES, general,
            R.string.infoset_data_management, aliases = setOf("数据引用", "引用管理")),
        entry("data.migration", R.string.infoset_move_center, SettingDestination.MOVE_CENTER, general,
            R.string.infoset_data_management, aliases = setOf("搬家", "迁移", "生活内容迁入")),
        entry(
            "support.logs",
            R.string.setting_page_request_logs,
            SettingDestination.REQUEST_LOGS,
            general,
            aliases = setOf("请求日志", "调试日志", "logs")
        ),
    )

    fun recentEntry(id: String): SettingSearchEntry? {
        val canonical = when (id) {
            "infoos.text_size" -> "interface.font_size"
            "infoos.custom_font" -> "interface.custom_font"
            else -> id
        }
        return entries.find { it.id == canonical }
    }

    fun search(
        query: String,
        resolveString: (Int) -> String,
    ): List<SettingSearchEntry> {
        if (query.isBlank()) return emptyList()
        return SearchIndex(resolveString).search(query)
    }

    // Scoped to the visible settings page and its current locale. Do not retain the Activity.
    internal class SearchIndex(resolveString: (Int) -> String) {
        private data class Row(val entry: SettingSearchEntry, val title: String, val searchable: String)

        private val rows = entries.map { entry ->
            val title = normalize(resolveString(entry.titleRes))
            val breadcrumb = entry.breadcrumbRes.joinToString(" ") { normalize(resolveString(it)) }
            val aliases = normalize(entry.aliases.joinToString(" "))
            Row(entry, title, "$title $breadcrumb $aliases")
        }

        fun search(query: String): List<SettingSearchEntry> {
            val normalized = normalize(query)
            if (normalized.isBlank()) return emptyList()
            val tokens = normalized.split(' ')
            return rows.mapNotNull { (entry, title, searchable) ->
                if (tokens.all(searchable::contains)) {
                    val score = when {
                        title == normalized -> 0
                        title.startsWith(tokens.first()) -> 1
                        tokens.all(title::contains) -> 2
                        else -> 3
                    }
                    score to entry
                } else {
                    null
                }
            }.sortedWith(compareBy<Pair<Int, SettingSearchEntry>> { it.first }.thenBy { it.second.id })
                .map { it.second }
        }
    }

    private val separators = Regex("[\\s/›>·—–_-]+")

    private fun normalize(value: String): String = value
        .lowercase(Locale.ROOT)
        .replace(separators, " ")
        .trim()
}

internal val SettingSearchEntry.memorySection: String?
    get() = when (id) {
        "general.auto_compress", "general.compress_threshold", "memory.token_threshold" -> "compression"
        "memory.page" -> null
        else -> id.removePrefix("memory.").substringBefore('.').takeIf { destination == SettingDestination.MEMORY }
    }

// Persist the stable item ID in Recents. Route display labels can change with locale.
internal val SettingSearchEntry.memoryRoute: String?
    get() = when {
        id.startsWith("memory.recall.") -> "recall/" + id.substringAfterLast('.')
        else -> memorySection
    }
