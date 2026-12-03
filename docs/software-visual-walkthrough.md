# 从此间出发的视觉验收清单

以软件验收分支 `ad626724` 为改前版本。视觉依据为 [R1 / R2 / Atlas](claude-visual-brief/07-visual-design-atlas-a1.md) 和 [克的原生样张](claude-visual/shots)。同一功能从 InfoOS 打开时沿用对应呈现。系统文件选择器、键盘、权限授权框和外部网页由各自宿主绘制。

## 真人操作路径

| 起点与动作 | 继续操作及条件状态 | 对照位置 |
| --- | --- | --- |
| 手机状态栏 → 此间 → 星核 → 此间 | 浅色页面看时间、信号和电量是否为黑色；进入深色星核时变白，返回浅色首页后变黑。原地切换浅色、深色和跟随系统，并检查冷启动。 | 上一试用版反馈，随下一批 APK 真机验收 |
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

### 第一轮 Android 前后对照

以下截图由两个 APK 在相同显示参数下实拍。左图是 `ad626724`，右图是 `33fb45c`。样本会话与动态的标识随测试创建。截图来自 [API 35 第 337 次构建](https://github.com/krodon998/InfoSET/actions/runs/46794765648)。

| 组 | 已走过的操作 | 对照图与核对结果 |
| --- | --- | --- |
| 此间、设置、记忆之宇、星核 | 软件解锁、切轴，进入设置，强停后再进 | [四组实拍](software-visual-checks/anchors.webp)；保留首页星盘，设置搜索与表单改为纸面线框，记忆页签改下划线，星核顶栏、仪表与下方权限表共用夜色 |
| 此刻、动态原帖、信箱、栖所 | 从动态列表进入原帖，进信箱空态与栖所，再从各入口返回 | [四组实拍](software-visual-checks/life.webp)；保留 R2 的日期轴、信封和剖面图构图 |
| 聊天和长按操作 | 进入缺少模型的会话、长按助手气泡、点隐藏 / 删除、再次点永久删除，取消回到原气泡 | [四组实拍](software-visual-checks/chat.webp)；无模型提示收为纸面，浮层增加分隔线，危险操作在两层确认中保留 |
| 分支，软件与 InfoOS | 点起点虚线气泡、双向飞出与入场、返回原线、核对草稿及键盘开闭后的输入栏位置 | 四帧各有改前、改后原图，见上述运行的 `visual-before/after-branch-set` 与 `visual-before/after-branch-os` |

### 需要数据或再操作一次才出现的界面

同一页内的独立浮层和表单各自保留入口。此表列出源码核对到的触发条件，截图通过项见设备记录。

| 从哪儿打开 | 再做什么 | 出现的界面与条件状态 |
| --- | --- | --- |
| 叙说 → 输入栏 | 点附件、贴纸、文件；长按已选附件 | 文件面板、文档/图像预览、贴纸选择和管理，队列编辑与撤回 |
| 叙说 → 输入栏设置 | 选模型、推理、搜索、MCP，再进入各自设置 | 模型列表与空结果、思考级别、搜索方式、工具服务与加载反馈 |
| 叙说 → 顶栏 | 点钥匙、共享状态或活动任务 | 受保护阅读、授权不足、授权操作、任务面板；详情返回聊天 |
| 历史 / 收藏 / 消息搜索 | 搜不存在的文本，打开命中、选中多条、打开项菜单 | 空结果、来源消息、导出选择、对话删除确认及取消 |
| 助手 → 列表及详情 | 新增、更多、复制或删除；从详情逐项点开 | 新建底部单、基本资料/头像/背景、提示词、扩展、记忆、MCP、本地工具、请求参数 |
| 记忆 → 管理 / 设置 | 点编辑、更多、模型；有来源的条目再点来源 | 选模型、文档及原子编辑、删除确认、回到原消息、无可用来源 |
| 个人信息 / 登录与安全 | 点昵称、设置密码、要求密码 | 编辑昵称、六位密码表单、密码等待时间、设备不支持指纹的说明 |
| 软件更新 / 显示与亮度 | 点自动更新、外观计划 | 网络更新条件选择、按时间外观、选择后返回原分组 |
| 桌面与 Dock / 文件夹 | 点桌面布局、新应用位置，开启 Dock 再点材质；新建文件夹后编辑 | 网格、应用位置、材质选择、新文件夹、封面尺寸与展开网格 |
| 开屏场景 / 主题 | 打开场景选择；在主题列表点新增、导入、更多 | 场景挑选与确认、自定义主题、导入内容、删除确认，原选择仍可恢复 |
| Provider → 更多 → 导入 | 选二维码、图片或文本 | 相机权限、二维码未识别、解析失败、导入完成；进入供应商后可测连接或查看失败 |
| 模型 / 模型路由 | 选模型、模型池、编辑条目或提示词 | 模型选择表、池的增删、空模型列表、基本/高级/工具属性和提示词编辑 |
| 搜索 / 语音 / 媒体 | 新增服务、点已有服务、点更多 | 服务类型、配置、验证失败及删除确认；语音区分朗读和识别，媒体有存储配置与连接测试 |
| MCP | 新增、导入 JSON、点已有服务及工具 | 空服务、无有效配置、解析失败、工具列表、验证及删除确认 |
| 通知 / 网络 / 请求日志 | 点通知选项、编辑网络配置、点一条请求 | 通知授权说明、配置表单、请求头与响应详情、空日志 |
| 备份 → 导入导出 / WebDAV / S3 | 选择备份、查看列表、恢复或设置恢复控制 | 文件列表、覆盖确认、恢复码、空列表、连接失败；系统文件选择器后回到原页 |
| 存储 → 应用文件 / 贴纸 | 预览、清理、删除或管理贴纸 | 清理范围底部单、预览、删除确认、贴纸库对话框、无文件状态 |
| 扩展 → 快捷消息 / 提示词 | 新增、点更多、编辑、导入导出 | 快捷消息编辑、模式注入、正则、世界书、删除确认、空集合 |
| 扩展 → 技能 | 搜索、导入、打开一项、添加或编辑文件 | 空搜索、导入表单、格式校验、技能详情、文件编辑与删除目录确认 |
| 扩展 → 工作区 | 新建本地或 SSH、打开工作区，再进文件或终端 | 类型选择、重名校验、主机密钥确认、挂载、镜像安装、图像预览、终端关闭确认 |
| 栖所 / 星核 | 选择一条活动、任务、跨应用请求或来源 | 单条记录、用量、审核、确认与恢复；账号、授权和活动状态决定内容 |

## 消息详情 · 第 341 次构建

| 从「此间」开始的操作 | 已核对的结果 |
| --- | --- |
| 进入叙说，双击已有消息气泡 | 打开消息详情，顶栏保留关闭、复制和编辑，原始内容与调用详情在同一阅读页。 |
| 点原始结构旁的「展开」，再点「收起」 | JSON 在按钮下方原位展开，使用等宽字；收起后回到原始结构这一行。 |
| 关闭详情，长按同一气泡 | 回到原对话，仍能打开原有的长按菜单。 |

在 Android 15 模拟器上启用系统动画，改前、改后分别安装对应 APK 并走完上述操作。两次测试均通过。[查看折叠与展开的四张模拟器截图](software-visual-checks/message-reader.webp) · [查看构建与测试记录](https://github.com/krodon998/InfoSET/actions/runs/46800477937)

## 此刻动态详情 · 打开与返回

从「此间」或「此刻」的时间线点开同一条带照片的动态。核对卡片向整页展开、照片先移到大图位置、正文随后显现；返回时检查照片收回原卡，滚动位置保持。再试打开途中立即返回、回程途中重进、纯文字动态和系统「移除动画」。

本次对照克的 R2 §3–4。此刻列表与详情现在共用同一来源标记，整页和照片使用 R2 的临界阻尼弹簧；正文透明度随进度 0.50–0.96 变化，位移从 14 dp 收至 0 dp。本批 APK 需在 Android 手机上核对手势中断与返回手感。

[同一条带图动态的改前、改后五帧](software-visual-checks/moment-detail-motion.webp)。两版都用实际页面的 Compose 代码和相同的数据、尺寸、时钟渲染。另跑了中途反向与减少动态，Android 源码编译通过。

## 此间首页 · R2 星轨与入场

| 核对项 | 本轮结果 |
| --- | --- |
| 首页首屏与昼夜 | 同样的日期、入口和示例活动下，用共享 Compose 页面导出改前和改后。标题与日期分栏，星核放大，六个入口贴近各自的轨道点。见 [昼夜改前改后](software-visual-checks/home-r2-comparison.webp)。 |
| 活动与入口 | 星核下方显示最新活动的标题和时间。没有活动记录时显示「AIRE · 此间」。主页入场独立于动态列表的加载。 |
| 进入、按住与松开 | 从原星核位置展开，入口依次落位。星核按下时缩小，松开沿原回调打开叙说。Compose 预览逐帧核对入场与按压，逐个点中六个入口、星核和地平线聊天入口。 |
| 大字号与减少动态 | 360 dp 宽、1.6 倍字号预览中入口改为星图下方的文字列表。减少动态时直接显示终态，预览相隔两秒的静止帧一致。 |
| 设备验收 | Android 调试 Kotlin 编译通过。真机上的系统栏、入场衔接、触感与帧率随下一批 APK 复核。 |

### 首页星轨 · 栖所与地下机房

| 核对项 | 本轮结果 |
| --- | --- |
| 轨道层次 | 从内向外依次为叙说、记忆之宇、此刻、信箱、栖所。五圈的公转周期依次为 66、88、112、144、180 秒。栖所和 Daddy Home 沿外圈金色弧段同速移动；后者沿用原来的机房直达入口。 |
| 读与点 | 名字随星移动，标签相遇时避让并用细线关联到对应星体。手指落在星图上时冻结位置，释放后从该处继续。大字号保留固定文字入口，减少动态时星轨静止。 |
| 复核 | 用共享 Compose 页面在 0、16、53、144、300 秒五个位置分别按住六个星体并释放，30 次均打开对应回调；核对静止、恢复与减少动态。见[同尺寸昼夜对照](software-visual-checks/home-orbit-comparison.webp)。Android 调试编译通过，真机帧率和点按手感留到下一批 APK。 |

### 此间立体星轨 · Daddy Home 归入栖所

本次取代上一版的六个并列导航星。首页由五颗星组成，五个轨道平面各有半径、倾角和朝向。星体、轨迹与点击位置使用同一个正交投影。近侧弧更清楚，背面的弧与星体先绘制，中央星核能遮住从后方经过的小球。栖所独用金球和淡金轨道。首页星图、下方入口清单、大字号布局及转换器交接帧均移除了独立机房入口。

| 核对项 | 本轮结果 |
| --- | --- |
| 昼夜和公转 | 相同尺寸和示例数据下核对[昼夜改前改后](software-visual-checks/home-spatial-orbits.webp)。逐帧查看公转，同步检查按住暂停、松开与减少动态。 |
| 打开机房 | 此间 → 栖所 → 滚到机房 →「推开门 · Daddy Home」。在 Compose 预览中滚动至机房并点门，验证回调触发；Android 的该回调指向已有 Daddy Home 页面。 |
| 构建与设备 | Android 调试 Kotlin 编译通过，转换器脚本通过语法检查。真机上的交接、帧率与手感留到下一批 APK。 |

### 此间星体 · 名称与近景

星图和大字号入口直接显示星名。「此刻」的真实未读徽标仍跟在名称后面。叙说为钴蓝圈点，记忆之宇为带斜环的灰紫星，此刻为青色双星，信箱有银蓝色的月牙亮边，栖所保留金色球体和外轨。文字引线从星体轮廓外开始，远近缩放和前后遮挡继续使用同一组空间坐标。

核对[昼夜改前改后](software-visual-checks/home-satellite-details.webp)、大字号、七个公转位置的五个星体、按住暂停和减少动态。Android 调试 Kotlin 编译通过，真机手感继续随下一批 APK 验收。

### 此间 · 轨道与星体的三维网格

五条轨道使用有厚度的圆环网格。卫星球面和小环共用透视相机，按三角面深度绘制。摄影机轻微摆动，各轨道缓慢进动，球面的纹路随自转改变朝向。记忆星的斜环穿过球的前后，此刻伴星绕主星运动。栖所沿金轨公转，中央星核的外弧缓慢回旋。

同一时钟控制公转、自转、进动和镜头；按住或获得键盘焦点时暂停，减少动态时直接呈现静态构图。星名、引线和点击位置使用同一投影，低性能模式减少网格分段。页面预览验证五颗星在七个时刻的点按、释放恢复、减少动态、低精度动画与栖所机房入口。见[同一时刻的昼夜改前改后](software-visual-checks/home-orrery.webp)。Android 调试编译通过；设备帧率与 GPU 呈现随下一批 APK 核对。
