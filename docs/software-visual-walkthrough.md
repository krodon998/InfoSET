# 从此间出发的视觉验收清单

以软件验收分支 `ad626724` 为改前版本。视觉依据为 [R1 / R2 / Atlas](claude-visual-brief/07-visual-design-atlas-a1.md) 和 [克的原生样张](claude-visual/shots)。同一功能从 InfoOS 打开时沿用对应呈现。系统文件选择器、键盘、权限授权框和外部网页由各自宿主绘制。

## 真人操作路径

| 起点与动作 | 继续操作及条件状态 | 对照位置 |
| --- | --- | --- |
| 此间 → 地平线 / 聊天轴 | 空聊天、历史翻页、加载失败后重试、引用定位、键盘开合、返回草稿 | R1 §7.1–2，地平线、时间河 |
| 叙说 → 点、长按、双击、左滑整条或分段消息 | 长按复制、收藏、重生、引用、回应、翻译、编辑、分支、隐藏 / 删除；回应面板、语言列表、二次永久删除确认、原文详情、附件与失效引用 | §7.2，纸上正文、轻玻璃、档案详情 |
| 叙说 → 分支把手 / 时间线按钮 | 换线并返回；选中分支、保留草稿、原文搜索；展开推理、工具调用、错误及重试；选项卡填写及发送 | §5、§7.2，方向转场、过程装配线 |
| 叙说 → 输入栏 | 点模型、长按选思考、发送键上滑、展开编辑、附件与表情包长按、排队编辑或撤销 | §7.2，地平线输入与仪器控件 |
| 叙说 → 聊天设置 | 消息搜索、收藏、仪表盘、助手配置；空结果、恢复到原消息、模型未配置 | §7.2、档案面 |
| 此间 → 此刻 / 最近动态 | 写动态、草稿、定时、媒体预览、发布、评论与回复、引用原帖、管理与删除；移除源照片或视频、无内容、返回原位 | R2 §7.3，日期轴、共享照片、印刷正文 |
| 此间 → 记忆之宇 | 文档、星图、选择记忆、来源、文件详情、Recall Inspector；空星系、过滤无结果 | §7.4，观察与档案 |
| 此间 → 信箱 | 收信 / 寄信、搜索、空收件箱、写信、收件人、未来信、到期拆封、信件详情、信箱设置 | §7.10–11，封蜡、信纸 |
| 此间 → 栖所 | 剖面房间、活动记录与单条详情、设置、维护与确认 | §8，建筑剖面 |
| 此间 → 星核 | 权限扇区、账号、仓库、任务、用量、审计、待确认、恢复、Private Vault 入口及权限不足 | §7.6，观察面，能力拓扑 |
| 此间 → 万象 | 环与分解清单、搜索、无结果、从结果进详情再返回；宽屏侧轴 | §7.9，零件目录 |
| 此间 → 设置 | 搜索、最近搜索、无结果；进入下表各页后检查选择器、开关、展开表单、警示、错误与取消 | §6、§10，纸面分组与仪器背板 |
| 设置 → Provider / 模型 / 工具 | 新增、编辑、导入、验证失败、模型列表、能力详情、切换与删除确认。仅使用验收数据 | §7，控制与观察 |
| 设置 → 备份、存储与工作区 | 导出导入选择、冲突、恢复码、删除确认、空列表、终端及文件编辑器 | 档案面、表单、系统交接 |

## 设置目录的真实入口

搜索命中后沿现有 destination 打开。相同页面的不同通知对象保留各自一行。以下为源码核对项。

| 搜索目标 | 页面或分区 |
| --- | --- |
| ROOT | `Screen.Setting` |
| ACCOUNT | `Screen.InfoOsSetting(InfoOsSettingSection.ACCOUNT.name)` |
| PERSONAL_INFO | `Screen.InfoOsSetting(InfoOsSettingSection.PERSONAL_INFO.name)` |
| LOGIN_SECURITY | `Screen.InfoOsSetting(InfoOsSettingSection.LOGIN_SECURITY.name)` |
| INFOOS_GENERAL | `Screen.InfoOsSetting(InfoOsSettingSection.GENERAL.name)` |
| SOFTWARE_UPDATE | `Screen.InfoOsSetting(InfoOsSettingSection.SOFTWARE_UPDATE.name)` |
| AIRE_INTELLIGENCE | `Screen.InfoOsSetting(InfoOsSettingSection.AIRE_INTELLIGENCE.name)` |
| AUTONOMOUS_ACTIVITY | `Screen.AutonomousActivity` |
| APPS_SERVICES | `Screen.InfoOsSetting(InfoOsSettingSection.APPS_SERVICES.name)` |
| DISPLAY_BRIGHTNESS | `Screen.InfoOsSetting(InfoOsSettingSection.DISPLAY_BRIGHTNESS.name)` |
| OPENING_SCENE | `Screen.InfoOsSetting(InfoOsSettingSection.OPENING_SCENE.name)` |
| FONT | `Screen.InfoOsSetting(InfoOsSettingSection.FONT.name)` |
| HOME_DOCK | `Screen.InfoOsSetting(InfoOsSettingSection.HOME_DOCK.name)` |
| DESKTOP_FOLDERS | `Screen.InfoOsSetting(InfoOsSettingSection.DESKTOP_FOLDERS.name)` |
| WALLPAPER | `Screen.InfoOsSetting(InfoOsSettingSection.WALLPAPER.name)` |
| INFOOS_NOTIFICATIONS | `Screen.InfoOsSetting(InfoOsSettingSection.NOTIFICATIONS.name)` |
| CHAT_NOTIFICATIONS | `Screen.InfoOsSetting(InfoOsSettingSection.APP_NOTIFICATION.name, "chat")` |
| MAILBOX_NOTIFICATIONS | `Screen.InfoOsSetting(InfoOsSettingSection.APP_NOTIFICATION.name, "mailbox")` |
| MAILBOX_SETTINGS | `Screen.MailboxSettings()` |
| SETTINGS_NOTIFICATIONS | `Screen.InfoOsSetting(InfoOsSettingSection.APP_NOTIFICATION.name, "settings")` |
| PREFERENCES | `Screen.InfoOsSetting(InfoOsSettingSection.DISPLAY_BRIGHTNESS.name)` |
| THEME | `Screen.SettingPreferencesTheme` |
| NOTIFICATIONS | `Screen.SettingPreferencesNotification` |
| GENERAL | `Screen.SettingPreferencesGeneral` |
| INTERFACE | `Screen.SettingPreferencesUI` |
| NETWORK | `Screen.SettingPreferencesNetwork` |
| ASSISTANTS | `Screen.Assistant` |
| EXTENSIONS | `Screen.Extensions` |
| MODELS | `Screen.SettingModels` |
| MODEL_ROUTING | `Screen.SettingModelRouting` |
| PROVIDERS | `Screen.SettingProvider` |
| SEARCH_SERVICE | `Screen.SettingSearch` |
| SPEECH | `Screen.SettingSpeech` |
| MEDIA | `Screen.SettingMedia` |
| MCP | `Screen.SettingMcp` |
| WEB_SERVER | `Screen.SettingWeb` |
| CROSS_APP_OPERATIONS | `Screen.CrossAppOperations` |
| BACKUP | `Screen.Backup` |
| STORAGE | `Screen.SettingFiles` |
| ABOUT | `Screen.SettingAbout` |
| QUICK_START | `Screen.QuickStart` |
| REQUEST_LOGS | `Screen.Log` |

## 深层路由及来源

从注册表核对后，再沿表中调用方验证实际入口。自动跳转、外部 Intent、系统锁屏另列，不作为软件内可点页面。表中的定位是源码线索，设备验收记录见末节。

| 路由 | 可进入的路径或实际调用界面 |
| --- | --- |
| `SoftwareHome` | 解锁软件 → 此间 |
| `TaskSource` | 此刻 → 引用待办的原帖 → 待办来源 |
| `SetMoments` | ChatPage、SetAxis |
| `SoftwareMoment` | 此间 / 此刻 → 单条动态，或叙说 → 动态引用 |
| `SetArmillary` | 此间 → 万象轴，点圆环或切分解态 |
| `Habitat` | CrossAppNavigation、DaddyHomePage、SetAxis |
| `HabitatSettings` | 栖所 → 设置 |
| `HabitatMaintenance` | 栖所 → 维护 |
| `Mailbox` | CrossAppNavigation、MailboxSettingsPage、SetAxis |
| `MailboxLetter` | 信箱 → 单封信，或此间 → 最近信件 |
| `MailboxSettings` | InfoOsSettingsPage、MailboxSettingsPage |
| `Chat` | 此间 → 地平线 / 叙说轴，或记忆详情 → 来源聊天 |
| `ChatSettings` | 叙说 → 右上聊天设置 |
| `History` | 记忆之宇 → 总览 → 聊天归档 |
| `Favorite` | 叙说 → 聊天设置 → 收藏 |
| `Assistant` | 设置 → 助手列表 |
| `AssistantDetail` | 助手列表 → 助手行 |
| `AssistantBasic` | 助手详情 → 基本设置 |
| `AssistantPrompt` | 助手详情 → 提示词 |
| `AssistantMemory` | 此间 → 忆脉轴，或助手详情 → 记忆 |
| `MemoryFile` | 忆脉 → 文档 → 单篇或新增 |
| `MemoryRecallInspector` | 忆脉 → 召回检查 |
| `AssistantRequest` | 助手详情 → 模型请求参数 |
| `AssistantMcp` | 助手详情 → MCP |
| `AssistantLocalTool` | 助手详情 → 本地工具 |
| `AssistantInjections` | 助手详情 → 注入内容 |
| `Setting` | 此间 → 设置，或万象 → 搜索 Runtime |
| `DaddyHome` | ProtectedVaultReader、SetAxis |
| `AutonomousActivity` | 星核 / 栖所设置 → 自主活动 |
| `ActivityJournal` | 栖所或设置 → 活动记录 |
| `ActivityDetail` | 此间 → 最近活动，或星核 / 栖所 → 活动详情 |
| `RuntimeTaskCost` | 星核 → 有用量的任务，或用量统计 → 任务 |
| `InfoOsSetting` | 设置 → 对应分区（展开见上表） |
| `ObjectReferences` | CrossAppNavigation、InfoOsSettingsPage、InfoSetObjectToolUIs |
| `CrossAppRoute` | CrossAppNavigation、NavContext |
| `CrossAppOperations` | 此间 → 待本人确认，或星核 → 跨应用操作 |
| `RecoveryScheduler` | 星核 → 调度恢复 |
| `Backup` | HabitatSettingsPage、InfoOsSettingsPage、MailboxSettingsPage、SetAxis |
| `WebView` | 叙说 → 支持预览的代码 / 图表 → 查看预览 |
| `SettingTheme` | SettingPreferencesThemePage |
| `SettingPreferences` | 设置首页 → 偏好设置 |
| `SettingPreferencesTheme` | InfoOsSettingsPage、SettingPreferencesPage |
| `SettingPreferencesNotification` | AssistantLocalToolPage、InfoOsSettingsPage、SetAxis、SettingPreferencesPage |
| `SettingPreferencesGeneral` | InfoOsSettingsPage、SettingPreferencesPage |
| `SettingPreferencesUI` | InfoOsSettingsPage、SettingPreferencesPage |
| `SettingPreferencesNetwork` | InfoOsSettingsPage |
| `SettingProvider` | InfoOsSettingsPage、QuickStartDeepSeekTab、QuickStartGeneralTab、SetAxis |
| `SettingProviderDetail` | 设置 → Aire 与智能 → Provider → 单个 Provider；分配置 / 模型 / 高级，模型下还有模型表单 |
| `SettingModels` | ErrorCard、InfoOsSettingsPage、QuickStartGeneralTab、SetAxis |
| `SettingModelRouting` | DaddyHomePage、InfoOsSettingsPage |
| `SettingAbout` | InfoOsSettingsPage |
| `SettingSearch` | InfoOsSettingsPage、QuickStartGeneralTab、SearchPicker、SetAxis |
| `SettingSearchDetail` | 搜索服务 → 选已有服务 |
| `SettingSpeech` | InfoOsSettingsPage、QuickStartGeneralTab |
| `SettingMedia` | InfoOsSettingsPage、MediaCreationPage |
| `SettingMediaProviderDetail` | 媒体生成 → 单个供应商 |
| `SettingMcp` | AssistantMcpPage、InfoOsSettingsPage |
| `SettingMcpDetail` | MCP → 选已有服务 |
| `QuickStart` | InfoOsSettingsPage、QuickStartCard |
| `SettingFiles` | InfoOsSettingsPage |
| `SettingWeb` | InfoOsSettingsPage |
| `Debug` | 设置 → 关于 → 长按版本行 |
| `Log` | InfoOsSettingsPage、SetAxis |
| `Extensions` | InfoOsSettingsPage |
| `QuickMessages` | AssistantExtensionsPage、ExtensionsPage、FilesPicker |
| `Prompts` | AssistantExtensionsPage、ExtensionsPage、FilesPicker |
| `Skills` | AssistantExtensionsPage、ExtensionsPage、FilesPicker |
| `Workspaces` | ExtensionsPage、FilesPicker |
| `WorkspaceDetail` | 扩展 → 工作区 → 选择工作区 |
| `WorkspaceTerminal` | 工作区详情 → 终端 |
| `WorkspaceSshEditor` | 工作区 → 新增或编辑 SSH 配置 |
| `WorkspaceFileEditor` | 工作区详情 → 文件 → 打开编辑 |
| `SkillDetail` | 扩展 → 技能 → 单项详情 |
| `MessageSearch` | ChatSettingsPage、HistoryPage |
| `Stats` | ChatSettingsPage、DaddyHomePage |

**注册表中的额外项。** 独立 Todo 和旧 Donate 只查到路由注册；待办的实际入口为动态的待办来源。旧聊天抽屉在软件模式无调用方，里面的独立翻译、图像生成和媒体创作会话也未计入此间可点路径；外部 Intent 仍保留。

## 截图记录

改前与改后使用相同 API 35、720 × 1560 和 280 dpi。源码覆盖、成功跳转、截图肉眼核对分开记录。

### 隐确认的聊天换线分镜

《精益求精美化册》§03.8 v3 用于软件模式和 InfoOS。从分叉起点点屏幕边缘露出的一截同色虚线气泡，两颗气泡之间留空。当前分支名贴在正式气泡上方，字色 80% 不透明。旧线路上可见的所有消息先按说话人退出（Aire 向左、用户向右），目标路线的消息再从各自一侧进来。顶栏、键盘和输入栏留在原位，回程还原各自草稿。滚过起点后没有第二个把手。软件常规回复用克的纸上正文；在实际分叉处保留可对齐的气泡轮廓。原有 Archive 搜索与定位继续使用。

§04.6 拆信及 §06.1 星图为参考稿，软件保留 R2 的外壳、入口、返回路径。拆信核对先开封后显示正文、减少动态与已拆重入；星图核对先对焦后读、退出回到原视角。


### 二级操作逐项核对

| 页面 | 必须实际触发的动作 | 观察位置 |
| --- | --- | --- |
| 消息详情 | 双击正文，展开原始结构，再收起、返回 | 原始文本、调用详情、等宽 JSON、可选中复制 |
| 长按助手气泡 | 点回应、选或取消表情；隐藏 / 删除，再点永久删除，取消退出 | 浮层边线、危险动作与普通操作区分、返回原文 |
| 长时间线 | 模拟旧页读取失败，点重试，再点跨页引用 | 错误行和触发区；原阅读锚点 |
| 输入栏 | 模型短按、长按思考、长按发送上滑、键盘开合、草稿换线往返 | 字体、可见高度、指针命中和动效 |
| 设置搜索 | 无结果、清空、最近记录、搜同名项目后按完整路径选择 | 行距、辅助文字、窄屏与滚动 |
| 关于 | 长按版本号后返回 | 隐藏的 Debug 页和原版本行 |
| Provider | 配置、模型空态、添加模型 → 基本 / 高级 / 工具、取消、回到 Provider 高级 | 从页签进入底部表单及返回 |
| 扩展 / 工作区 | 空集合、服务详情、更多、长按选文件、编辑器、终端 | 文件内容、终端和代码保留专用字体 |
| 信箱 | 已到期、未到期、寄出、搜索收件人、拆封、重入已拆信 | 封面、正文、安全边距 |
| 星图 | 空星系、点实际记忆、多归属投影、返回原视角 | 星体位置、焦点、来源、编辑入口 |
