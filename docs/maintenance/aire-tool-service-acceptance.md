# Aire 自维护验收记录

## 2026-12-06｜记忆之宇二次重做与万象此刻伴星清理

- 真机反馈：万象「此刻」节点旁的小球看起来像贴图黏连；该球来自此前人为添加的 companion 装饰，并非业务对象。`55795277` 已删除。
- 真机反馈：记忆之宇横向操作在 `932bf6eb` 后仍与用户手感相反。`01d1ee8d` 直接把现有 yaw 增量整体取反，单测同步锁定新符号。
- 交互层级：保留“多星系总览 → 单星系 → 原子详情”，但改成点星系本体/星系命中区后从原位置放大进入单星系；不再要求先命中某颗原子星才能进入星系。`7b4f2cf1`。
- 多星系视觉：按 Claude R1 参考恢复黄金角布局、不同星系倾角/旋向、核/双旋臂/星尘与星系旁测绘标注；全局不再堆一排星系筛选按钮。`ac20aaa7`、`8a8e0701`。
- 单星系视觉：按既定 galaxy-tutorial 参考使用薄盘双旋臂、最早记忆核心、越新越向外、淡金时间外圈、重要度决定真实原子星大小/亮度；增加大量非节点星尘表达银河密度，星尘不可点击、不进入 MemoryAtom。`ac20aaa7`、`fb699d49`。
- 多归属：底层 many-to-many membership 与 MemoryConsolidator 自动归系原本已存在。本批把全局视觉改为同一 atom 只保留一个稳定主星位，其余所属星系以金色联系指向对应星系核心；进入任一所属单星系仍显示同一 atomId。`5151ad8c`、`3cd2f8b3`。
- 关系线：继续只读取真实 MemoryAtom.relations / GraphEdgeStyle，不按空间邻近或 domain 生成业务关系。
- 原子详情：改成低存在感底部渐隐浮层，减少厚重设置卡遮挡星空。`8a8e0701`。
- 统一 CI 待新 HEAD 触发；旧 #672 仅覆盖此前 ChatGPT ZIP/时间线批次，不作为本视觉批验收结论。


## 2026-12-06｜ChatGPT 最新编号分片导出兼容

- 真机反馈：ChatGPT 官方最新 ZIP 导入报 `ChatGPT export does not contain conversations.json`；DeepSeek 与 RikkaHub 同批真机导入正常。
- 根因：现有 `ChatGptExportImporter` 只识别单个 `conversations.json`；OpenAI 当前大账号导出会拆成 `conversations-000.json`、`conversations-001.json` 等编号文件。
- 实现：保留旧单文件兼容；当单文件不存在时，识别严格编号的 `conversations-<数字>.json` / `conversations_<数字>.json`，按数字顺序逐片流式解析；`shared_conversations.json`、`sectioned_conversations.json` 等旁支 JSON 不进入正文解析。
- 防重：若异常 ZIP 同时含单文件与编号分片，优先单个 canonical `conversations.json`，避免整批对话重复导入。
- 测试：新增编号文件乱序写入、数字顺序读取、旁支 JSON 隔离、双窗口合并扫描；旧 `conversations.json` 用例继续保留。
- 源码提交：`91d24781`、`d68a71c5`、`4ebe59de`、`828796f2`。统一 CI 待跑。


## 2026-12-06｜记忆之宇横向观察、窗口全选切换与聊天设置清理

- 记忆之宇：纵向仍为下拖看顶面、上拖看底面；横向现固定为右拖看左面、左拖看右面。实现提取 `memoryYawAfterHorizontalDrag`，并补正负方向单测；语义文案同步描述四向观察。
- 所有窗口：多选工具栏在所有可见窗口已全部选中时，把“全选”切换为“取消全选”；再次点击清空全部选择。`windowSelectionIsAllSelected/windowSelectionToggleAll` 为单一判断/切换逻辑，history-management 旅程补状态断言。
- 聊天设置：删除旧 `DiaryToolConnection` 以及“连接日记工具”按钮。私库/日记能力继续由统一 Tool Directory、capability 与 VaultToolAccess 路径按需授权，不再要求用户在聊天设置手动连接。
- 源码提交：交互 `932bf6eb`；聊天设置清理 `18384f95`。统一 CI 待跑。


## 2026-12-05｜万象同族球体与记忆之宇多星系层级美化

- 用户明确保留此间首页现有球体为定稿基线；本批不修改 HomeHero / HomeOrbitMesh / HomeOrbitPlane / HomeOrbitLabels。
- 万象：只改 ArmillaryInstrument。四层结构、展开/合拢、搜索、节点目标与导航不变；轨道增加前后层次、抛光高光与主/次刻度，节点球改为与此间同族的偏心高光、Fresnel 边、矿物细缝和局部 halo，并保留叙说/记忆之宇/此刻/栖所/星核的轻量差异。
- 记忆之宇层级：产品规则锁定为“多星系总览 → 单星系二级观察 → 原子详情”；即使当前只有一个真实星系，也先从总览点击进入星系，再点击星星，不从首页直接选中原子。
- 记忆之宇视觉：多星系总览增加观察环、每个真实星系的核辉光/双旋臂/确定性装饰星尘；装饰星尘没有数据对象、不可点击、不会被当成 MemoryAtom。单星系层增强真实原子星材质、relation 线和局部辉光，使两级观察密度明确分开。
- 关系语义保持：MemoryRelation 才绘制关系线；同一 atom 的多星系成员位置继续用金色 tie 区分 membership，不伪造 relation。
- 针对性测试：新增 MemoryStarMapHierarchyTest，锁死“总览命中星系先进入 galaxy，已在 galaxy 内才允许选星”。
- 源码提交：`fdd79678`。此前 #663 的 DeepSeek 选择性导入编译失败已在 `23871520` 修复，#664 正在对该修复 HEAD 单独复验；本视觉批次统一 CI 待触发。
- 2026-12-06 手势补充：MemoryStarMap 纵向拖动语义固定为“下拖看顶面、上拖经侧面翻向底面”，左右拖动继续负责旋转，双指继续缩放；实现提取为 `memoryPitchAfterVerticalDrag`，并补方向与上下限单测。
- #665 attempt 2 的唯一红点实际为 `ConverterJourneyTest.memoryAxisSwitchesOwnersAndDropsOpenFileOnGlobalToggle` 第 308 行仍等待旧 accessibility 文案“共1颗星”；新总览语义已改成“1颗原子星”，`8cc1b611` 同步更新旅程断言。其他 android / memory instrumentation / wanxiang / axis / vivo-long 等 jobs 均通过。

## 2026-12-05｜DeepSeek / RikkaHub ZIP 窗口选择与原始时间导入

来源：#662 前一批已在精确 HEAD `0befc59fcad1e9cd95204d781cb30c44480d4201` 整轮 SUCCESS；本批从该绿基线继续补历史搬家入口，不改已通过的聊天气泡边界实现。

- DeepSeek 官方 v3 ZIP：导入流程改为“选择 ZIP → 扫描窗口 → 默认全选 → 单选/多选/全选 → 确认导入”。只导入勾选窗口的当前分支，继续保留消息 `inserted_at`、思考过程、附件与现有去重语义；备份页和快速入门共用同一窗口选择器。
- RikkaHub 完整备份 ZIP：新增只读聊天导入器，仅抽取备份中的独立聊天数据库 `rikka_hub.db`；`settings.json` 不解析、不恢复，Provider、模型、助手与 InfoSET 设置均不受导入影响。导入前同样扫描窗口并默认全选，可单选/多选/全选。
- RikkaHub 时间：从数据库 `message_node.messages` 中反序列化当前选中的 `UIMessage`，使用消息真实 `createdAt` 作为 EXACT 原始时间；旧 schema 仍可从 `ConversationEntity.nodes` 回退读取。
- 旧 Markdown 衔接：RikkaHub ZIP 的 Archive 窗口身份沿用旧无时间 Markdown 的稳定身份算法，目标是让已用旧 Markdown 导入、时间为 UNKNOWN 的同一窗口在后续 ZIP 导入时合并并升级为 EXACT，而不是再造一份窗口。
- 附件：RikkaHub ZIP 中可定位的附件按 Archive attachment key 恢复；重复导入优先复用已恢复附件，缺失附件计数保留。源 RikkaHub conversation/node/message ID 写入 provenance metadata。
- 针对性测试源码：`DeepSeekImporterTest` 新增“扫描两窗口、只导入所选窗口”；`RikkaHubBackupImporterTest` 用合成 ZIP/SQLite 验证窗口选择、真实消息时间、忽略 settings 内容以及旧 Markdown 稳定窗口身份。
- 本批源码提交：`00d3c87b`、`77db7cbf`、`7de32567`、`d52de318`。本批统一 CI 待触发。


## 2026-12-05｜GitHub Archive 导入消息视觉边界对齐

来源：vivo #661 真机截图。用户反馈的是导入消息在「叙说」里的视觉边界/气泡外观错位，不是消息所属窗口的数据边界。

- 根因：`ChatList` 的 imported archive 分支直接渲染 `ChatMessage`，而实时消息统一经过 `ChatBranchFrame`。因此 Archive 消息缺少实时消息的 16dp 横向框架与统一节点外壳，视觉上会比正常气泡向两侧撑开；Archive 消息之间也缺少实时时间线的 12dp 节点间距。
- 修复：imported archive 消息现在同样经过 `ChatBranchFrame(nodeId, role, bubbleOpacity, showControl=false)`，并补齐 12dp 节点间距；保持 readOnly，原文、窗口归属、时间、ArchiveOrigin/provenance 均不改。
- 针对性验收：`ChatTimelineJourneyTest.readPagedWindowAndDeleteSelectedWindows` 新增断言，恢复到统一时间线的 imported message 必须出现在 `chat.node.<nodeId>` 实时框架下，防止以后重新裸画 Archive 气泡。
- 本批提交：`ead59ca6`、`94ac184d`。统一 CI 待触发。

## 2026-12-05｜模式切换统一入口与开屏联动

来源：vivo #657 真机反馈——在「此间」首页返回会露出 OS 锁屏，随后可解锁进入 OS，形成非预期的跨模式切换。

- `Settings.InfoOsSettings.enabledModes` 新增三模式唯一事实源：伪操作系统 / 软件 / 游戏。旧安装默认三项全选；取消勾选时至少保留一个模式。
- 「主屏幕与 Dock」最上方新增“模式切换”，三项均为勾选制。若关闭当前 `opening.directMode` 对应模式，直达目标自动迁移到仍启用的模式。
- 软件模式根页返回不再弹出底层 OS 锁屏；在 `SoftwareHome` 根位置返回会结束当前 Activity，模式切换不再借导航栈副作用完成。
- 开屏联动：点＝OS、线＝软件、面＝游戏。未启用的模式会同时从转换器手势、提示光效、无障碍动作与「直达模式」候选中消失；开屏 WebView 与原生 RouteActivity 共用同一 `enabledModes`。
- OS 锁屏中的“打开 Infoset 软件”快捷入口也遵循软件模式开关；软件未启用时不显示。
- 针对性测试：`InfoOsSettingsTest` 覆盖默认全选、至少一项、关闭直达目标后的迁移；`ConverterJourneyTest` 改为验证 software-only / OS-only / 全模式三组实际入口，并锁死“软件根返回→Activity 结束而非 OS 锁屏”的新语义。
- 本批提交：`114a76de`、`9c0cbee2`、`81d6629d`、`1f172a4c`、`5a3d0fec`、`9c0122d3`、`8ea9b5a6`、`a0d68b36`、`13d244fd`、`5164abc7`。统一 CI #660（HEAD `c152d4601265e23d354a58e99b459bbaaabace26`）attempt 2 整轮 success；发行分支 Build #661 同一精确 HEAD attempt 2 整轮 success，signed arm64 Preview 已产出。


## 2026-12-05｜Preview #657 真机聊天导入与自动压缩反馈

来源：vivo V2507A / Android 16 覆盖安装 #657 后的聊天时间线截图与现场导入反馈。

- DeepSeek C 端精选原文：GitHub 档案中的每条正文使用 Markdown `>` 作为归档容器。旧实现把容器字符也写进消息，导致整个气泡被 Markdown 渲染为 blockquote，左侧出现贯穿全文的竖线。现改为只剥归档容器的一层 `>`；原文真实嵌套引用 `> >` 保留为 `>`。新导入直接规范化，旧已导入消息在 UI 与 Provider model history 投影时也即时规范化，无需删除重导；Archive provenance / 原始来源文件不改。
- 旧版 RikkaHub Markdown：兼容 `*Exported on …*` + `**User**:` / `**Assistant**:` + `---` 的无消息时间格式。导出时间不冒充消息时间，消息以 `UNKNOWN` 时间精度导入；角色、顺序、正文与 `**Tool**` 块保持结构化。新版带 `· *timestamp*:` 的格式继续走 EXACT 时间。
- 自动压缩：压缩指令明确禁止调用 Tool，因此 COMPRESSION 路由不再把 Tool ability 当候选硬门槛。若所有候选本轮失败并进入 `WAITING_MODEL / all_candidates_exhausted`，自动/中途压缩只跳过本轮并把该辅助 Runtime task 结束为可重新尝试状态，不再把 Runtime 内部等待异常写成聊天红色“自动压缩失败”卡；手动压缩仍保留明确失败反馈。
- 针对性测试：`GitHubMemoryArchiveTest` 覆盖 C 端容器剥离/真实引用保留、旧 RikkaHub 无时间表头与 Tool 块；现有 4 条 `ModelRoutingEngineAcceptanceTest` 内追加“候选耗尽→结束辅助任务→同 checkpoint 新 epoch 可重试”断言，不增加 runtime acceptance 计数。
- 本批功能提交：`459e5c85`、`dadc0088`、`5d0e99ee`、`41bf3000`、`faa71992`、`2253217b`、`b3f61e51`、`8e415f97`、`c866acd3`、`f0bd6d38`。统一 CI #658：android 主 job、memory instrumentation，以及除 `model-picker` 外的 SET journeys 均成功；`model-picker` 在后续分支更新时被取消，整轮因此显示 cancelled，没有对应功能失败。该批与后续模式切换改动合并进入下一轮统一验收。


## 2026-12-05｜vivo Preview #647 即时 UI 反馈批次

来源：vivo V2507A / Android 16 覆盖安装 Preview #647 后的《改.docx》逐页反馈。当前批次只改现有 Surface 与既有生命周期呈现，不新增第二套 Domain / Service / Repository；Room 继续 v52。

- 此刻全屏 composer：正文空态改为与真实输入同一 BasicTextField decoration，聚焦时不再把占位文字和光标叠在一起；附件区收成单个「+」入口，点后用弹层选择待办、跨 App ObjectRef、图片、视频等既有附件类型，主页面不再铺大框。
- 草稿／排程：主 composer 只保留同一行的「草稿箱 / 定时发布」两个管理入口；保存当前草稿、保存排程修改和新建排程仍复用既有 VM/Repository，只移入各自管理弹层；重复的底部「定时发布」入口已移除。
- 此刻状态：双人状态弹层移除冗余「状态与历史」标题，Mood / Moment 改为紧凑输入；固定时长收为「30 分钟 / 1 小时 / 自填时间」同一行，自填继续写回 SharedStateRepository 的 durationMs。
- 信箱寄信：寄信侧默认先显示「已寄出」，再显示「待寄出」；侧栏直接提供这两个入口，不再新增一层「寄信」菜单。新写未来信编辑页不常驻「保存草稿 / 现在寄出」，完成装信封后才弹出同等优先级的「存草稿 / 现在寄出」，低一级「继续编辑」独立居中；正式发送继续复用 MailboxDraftService，同一 mailbox_letters 正本与 stable letterId 语义不变。
- 写信标题/正文空态同样改为聚焦时隐藏占位，消除空字段光标与占位叠放造成的错位观感。
- 针对性 Android journey 已同步调整：验证附件「+」入口、草稿箱/定时发布同排、写信编辑阶段无提前发送/存草稿按钮、装封后决策弹层及已寄出路径。源码提交：`c8649acc`、`4f899d72`、`45087168`、`4293ed05`。统一验收最终以 #656 / `2692ea3c9162121a93df6003b15f940e46f0a87c` 为准：android 主 job 成功，Room schema 成功，memory instrumentation 110/110，runtime routing acceptance 4/4，22 个 SET API 35 journeys 全部成功。此前 #650/#652 的 `video-ui` 旧旅程未按“+ → 添加附件 → 视频”新交互进入；#654/#655 又暴露发布成功后 composer 退出与旅程点击之间的竞态，以及一次 branch-os 单轮时序抖动。最终只补测试等待/点击语义，功能代码未因这些 CI 红灯再改；#656 中 `video-ui`、`moment-photo`、`branch-os` 均转绿。

对应完整需求的 40 项。Android 证据来自 [5352e5d 的 memory instrumentation](https://github.com/krodon998/InfoSET/actions/runs/47157277642/job/144442185443)，92 项通过。测试使用生成的历史消息。Archive 1000 条批量写入由真实 Tool.execute 验证。2026-12-04 本轮将 Provider 可见 Tool 收成按需 Directory：loopback Provider 只直接看到 `infoset_tool_directory` 与少量即时交互 Tool，再实际执行 catalog/search → describe → execute，隐藏的 Context、Routing、Project、Runtime、窗口与消息 Tool 不再直接注入 Provider schema。外部付费 Provider 不用于这组验收；本轮新增源码和测试源码尚未跑新 CI。

批次隐藏／恢复已通过 [#435 的设备测试](https://github.com/krodon998/InfoSET/actions/runs/47164675052/job/144467720255)。新批次将其新增节点的 SHA-256 指纹和条数与导入结果一起提交。回执里的 rollbackInputState 区分内容变化、零新增和旧批次缺少基线。

[#437 设备日志](https://github.com/krodon998/InfoSET/actions/runs/47179606322/job/144521527799)记录 93/93 通过，包括真实 Tool.execute 写入 1000 条合成消息、重试去重、读写授权、窗口时间锚点。该轮 model-picker、github-mcp 两组失败。当前 archive_batch_rollback 接入叙说，操作回执和 FTS 随 Room 事务提交。恢复使用本机加密批次快照，窗口布局变化时报告冲突。[#438 设备验证](https://github.com/krodon998/InfoSET/actions/runs/47194252608/job/144573149427)已通过批次回滚、重复执行、数据库重开、恢复和 FTS 断言。

本批新增 archive_bulk_patch。按导入回执与来源消息 ID 批量纠正文本、来源、时间、顺序及来源元数据，写入前保存本机加密快照。可凭修改回执撤销；后续编辑或窗口顺序冲突时保留现状。[#439 设备日志](https://github.com/krodon998/InfoSET/actions/runs/47206901040/job/144618278238) 记录 93/93 通过。跨窗口重组由 archive_relocate 完成：选择部分 sourceMessageId 即从源批次拆出并合入目标窗口，选择整批则整体合并；目标窗可再用 maintenanceGroup 重分组，relocation 整步可撤销。

新增 archive_rebuild_search：凭原导入回执从该助手的窗口原文重建全文索引，复用 MessageFtsManager，审计与索引同事务。合成数据 Tool.execute 用例新增拒绝越权、索引恢复、原文不变、回执查询与 rowid 表一致性断言，[#440](https://github.com/krodon998/InfoSET/actions/runs/47216622222) 在下载 Gradle 依赖时遇到 Maven HTTP 429，设备用例未执行，随下一提交验证。

批量修订新增 maintenanceGroup，可将同一窗口内不同导入批次的指定行重新分组。批次可见性支持操作命名组，原始导入回执继续用于追溯和撤销。新增合成数据设备断言覆盖重开、分组隐藏恢复、撤销两次修订和原节点相等。[#441 设备日志](https://github.com/krodon998/InfoSET/actions/runs/47227648901/job/144689837006) 记录 93/93 通过，包括本组及上一批全文索引恢复断言。同一组下各次原始导入回执独立保存。

新增 archive_relocate。通过来源及目标导入回执，在同一助手的两个已关闭窗口间移动整批或选中的单消息节点，保留消息 ID 和来源。移动、索引更新、回执在同一事务中提交；撤销读取已验证的本机加密快照。拒绝带收藏或依赖引用的节点。SQLite 合成数据验证跨窗口 ID 查询在移动后识别已导入行、事务回滚后恢复。[#442 设备日志](https://github.com/krodon998/InfoSET/actions/runs/47230489155/job/144700060069) 共执行 94 项，失败、错误和跳过均为零，包含跨窗迁移后重开、检索位置、重复导入和重复撤销。报告校验仍要求旧的 93 项，导致整轮失败。本批将校验同步到 94，并要求迁移用例按名出现。用合成 XML 实测：完整报告通过，93 项报告和缺少迁移用例的报告均被拒绝。

archive_batch_visibility 新增按本地消息 ID、整窗归档消息、窗口内来源隐藏与恢复。新增断言覆盖普通消息保留、局部恢复、来源筛选和先前隐藏状态保留。[#443 设备日志](https://github.com/krodon998/InfoSET/actions/runs/47242308794/job/144741055843) 记录 94/94 通过，整轮 CI 成功。

archive_source_visibility 按当前助手及来源跨窗口隐藏或恢复。使用独立隐藏标记、已关闭窗口的有序锁、本机加密快照及 Room 事务。SQLite 合成数据已验证候选窗口查询隔离助手；设备断言新增目标集变化时整批拒绝、重开数据库后恢复及其他助手消息保留，待本批 CI。

archive_purge 使用独立 ARCHIVE_PURGE 权限和叙说工具审批。可按本地消息 ID、导入批次或整窗归档原文清除；写入前验证本机加密快照，原文和全文索引同事务更新。回执可撤销；已收藏或被外部引用的消息触发冲突保护。跨窗口整来源清除由 archive_source_purge 完成。新增 finalize：只有明确放弃恢复后才丢弃加密回滚快照，并回收全库已无引用、且位于 InfoSET managed UPLOAD 目录中的附件；外部 file:// 不会删除。

archive_source_purge 现在可对一个助手的精确来源跨窗口清除并整体撤销。与单窗口清除共用删除、依赖检查及加密快照；回执绑定助手、来源及各窗口快照，重复撤销返回首次撤销回执。新增 finalizeOperationId：验证跨窗 purge 仍是当前状态后丢弃全部回滚快照，并只回收全库无引用的 managed attachments。合成测试新增 finalize 后不可恢复断言。

Atom 编辑现在保留本机加密的编辑前后版本和来源集合。memory_atom_revision 支持查询和撤销；若原文已失效或 Atom 已删除，拒绝读取历史正文。撤销前校验最新 Atom 及其来源，撤销后恢复原先来源，重复撤销复用回执。SQLite 已测试 7 条回执筛选条件。Android 双来源编辑、重开、撤销、删除后历史不可读用例随提交运行。

memory_atom_merge 通过存活 Atom 合并所选来源、标签、人物、固定状态、Atom 关系和星系归属；保留输入 ID 血缘和加密快照。撤销核对整个写集，恢复原始关系及手动归属的操作人、时间。新增独立设备用例覆盖拒绝越权、双来源继承、关联重定向、重开、重复撤销及 Archive 原文不变。memory_atom_split 使首条保留原 ID，其余结果继承来源、关系和星系归属，回执记录子 ID。拆分后新建依赖会阻止撤销。设备用例扩展到拆分后重开、撤销及来源一致性。

[Build #432](https://github.com/krodon998/InfoSET/actions/runs/47152803626) 的 assistant-edit、memory-library 与记忆设备测试通过，axis 和 wanxiang 失败。[Build #453](https://github.com/krodon998/InfoSET/actions/runs/47265807687) 的记忆设备套件通过（含段落检索翻页），万象首次执行超时，已申请单独重跑。

本批给 memory_segment 增加 revision。凭编辑回执检查修改前的正文、版本和来源。当前段落已删除时不返回旧正文；读取时复核来源与库权限。新快照保存编辑前的更新时间，旧快照省略该字段。设备断言使用测试原文，包含重开后授权、历史版本、删除后不可读，结果待本提交 CI。

| 项 | 验收目标 | 证据与缺口 |
|---|---|---|
| 1 | Aire Tool 一次批量插入 1000 条历史消息 | Android Tool.execute 已通过，一次新增 1000 条。模型自动选工具待验。 |
| 2 | 指定 2025 年时间，消息正确出现在历史位置 | Room 回读保留 2025 时间；待跨窗口时间线位置断言。 |
| 3 | 无精确时间的窗口仍保持原顺序 | 1000 条 Room 回读验证 UNKNOWN 保留 sequence；Tool.execute 另覆盖 WINDOW_ANCHOR，以及 UNKNOWN + RANGE 混合窗口，未知时间不伪造 epoch、RANGE 保留 sourceTime 与锚点。 |
| 4 | 同一批再次导入不会重复 | Android Tool.execute 第二次发送同样的 1000 条，新增 0、已存在 1000。 |
| 5 | 可按 batch 回滚 | 已实现按新增节点指纹校验并移除整批的逆操作。Room 用例覆盖其他批次保留、编辑冲突、数据库重开及 FTS。叙说可执行回滚和恢复，已保存的引用触发冲突保护；回滚与恢复的 Repository 设备用例已通过。 |
| 6 | Aire 可新增 / 编辑 / 合并 Atom | 叙说新增、编辑复用 AtomicMemoryRepository；新增授权、可选修订时间校验、休眠和激活值控制。合并与 lineage 已接入工具，合成设备用例等待 CI。 |
| 7 | Atom 修改不影响 Archive 原文 | 新增 chatAtomReceiptsAndEditsPreserveArchiveAcrossRestart，执行聊天工具新增、编辑、休眠与删除，核对合成原文和全文索引，等待设备结果。 |
| 8 | Aire 可创建 / 编辑 / 重生成 Segment | memory_segment 已支持人工创建、编辑、删除、读回、回执与撤销，并支持 merge / split / group undo；memory_regenerate_segment 可从指定 Atom、可选模型池候选真实生成并写回同一 Segment Service。 |
| 9 | Segment 可追溯 Atom / Archive source | change_sources 已支持按版本增删来源 Atom，同一事务重新计算来源并支持回执撤销。兼容字段 sourceArchiveRefs 继续保存 CHAT 原文；新增 sourceRefs 投影 Atom 的全部 provenance（CHAT / MARKDOWN / 历史来源）。Markdown 原子通过 sourceRef=file.path + sourceExcerpt=原段落回到历史账本段落。合成用例验证 CHAT → MARKDOWN 来源切换及撤销。 |
| 10 | Aire 可直接主动 recall | memory_recall 复用 activeRecall；纯 Atom 和含 Archive 分开授权，回执关联原召回 trace，新设备用例待跑。 |
| 11 | Aire 可调整召回参数 | memory_recall_settings 已支持持久 topK、threshold、tokenBudget、Archive/Atom/Segment 开关、evidencePreference 与 RecallWeights，带 revision、export/import、undo；实际选择和过滤原因进入 trace。memory_segment search 支持正文、标题、路径、游标翻页和来源校验。 |
| 12 | Aire 可修改 Context slot 顺序 | 待本轮逐项实测。 |
| 13 | reload 后下一请求立即生效 | 待本轮逐项实测。 |
| 14 | Aire 可修改模型 routing / fallback | 待本轮逐项实测。 |
| 15 | 修改后无需重启 / 重装 APK | 待本轮逐项实测。 |
| 16 | Aire 可修改 Project mapping | 待本轮逐项实测。 |
| 17 | Aire 可调整 Graph relation | 待本轮逐项实测。 |
| 18 | 批量高风险操作前有 snapshot | 待本轮逐项实测。 |
| 19 | rollback 后数据一致 | 待校验批次撤销后的原文、索引、引用及重启一致性。 |
| 20 | UI 与 Tool 调用最终进入同一套 Service | 窗口删除 UI/Tool 共用 ChatService.deleteSelectedWindows；窗口隐藏共用 WindowTimelineVisibility；普通消息 UI/Tool 共用 ChatService；收藏 UI/Tool 共用 FavoriteRepository；Project 写入共用 ChatService.replaceProjectContext；Workspace Tool 统一走 WorkspaceRepository。 |
| 21 | Tool 操作有 operationId / actor / audit | 导入、Archive 修订/迁移/清除、窗口、消息、Project、Workspace batch、GitHub binding、Activity policy、Favorites、Recall trace 等 mutation 均有 receipt / actor 或 audit；新增 infoset_operation_audit 可按 action/capability/source/target/result 查询高层审计。 |
| 22 | 所有能力均能从「叙说」聊天工具调用链触发 | ChatToolFactory 仍构建完整本机授权 Registry；Provider 默认只暴露 `infoset_tool_directory` 与少量即时 Tool。WindowPromptFixture 已改为真实 catalog/search→describe→execute 链，并断言 Context/Project/Archive/消息等隐藏 Tool 名不出现在 Provider schema；待本轮 CI/设备执行。 |
| 23 | Daily Profile 下使用较小 context | 待本轮逐项实测。 |
| 24 | 用户发起全仓库大型任务后，Aire 可自动建立 Work Override | 待本轮逐项实测。 |
| 25 | Work Override 可临时扩大 context | 待本轮逐项实测。 |
| 26 | 实际 context 不超过当前模型真实 capability | 待本轮逐项实测。 |
| 27 | Context 扩大后不会机械填满无关内容，仍由 Context Composer 按任务选择实际注入内容 | 待本轮逐项实测。 |
| 28 | Aire 可在任务中途根据实际需要继续扩大 / 缩小 context | 待本轮逐项实测。 |
| 29 | Aire 可在任务中途切换模型、reasoning、Recall budget、Tool budget | 待本轮逐项实测。 |
| 30 | 所有 Runtime 临时修改均记录真实 trace | 待本轮逐项实测。 |
| 31 | Work Override 完成后自动恢复进入任务前的 Daily 状态 | 待本轮逐项实测。 |
| 32 | 任务失败 / 用户取消 / App 重启后仍能识别并恢复未关闭 override | 待本轮逐项实测。 |
| 33 | 用户说“这次别开工作模式”时不会自动进入 Work | 待本轮逐项实测。 |
| 34 | 用户说“别烧太多钱”时 Aire 能自行降低当前任务成本配置 | 待本轮逐项实测。 |
| 35 | 用户说“这次用最强的脑子”时 Aire 能从当前真实可用模型池选择，不依赖硬编码模型名 | 待本轮逐项实测。 |
| 36 | 用户说“上下文拉长一点”时，无需进入 Settings，Aire 可直接调整本任务 Runtime | 待本轮逐项实测。 |
| 37 | Provider / Model 不支持请求的 context 时，Runtime 使用真实合法上限并记录原因 | 待本轮逐项实测。 |
| 38 | Settings 中的用户硬限制始终高于 Aire 自动调节 | 待本轮逐项实测。 |
| 39 | 任务完成后可以查询本次临时使用过的 model / reasoning / context / recall / tools / cost / overrides | 待本轮逐项实测。 |
| 40 | 所有 Runtime 调节无需重新安装 APK | 待本轮逐项实测。 |

### Tool Directory / 按需能力发现

- 新增 `ToolDirectoryTool.kt`。完整授权 Tool Registry 仍由 `ChatToolFactory` 在本机建立，Provider 只直接接收 `infoset_tool_directory` 与当前助手启用的少量即时交互 Tool。
- Directory 支持 `catalog / search / describe / execute`：search 只返回紧凑候选名、类别与摘要；describe 才返回单个目标 Tool 的完整 schema；execute 在本机调用原 Tool。
- execute 的 `needsApproval` 直接转发目标 Tool，因此搜索/查看 schema 不弹业务确认，目标永久删除/敏感修改仍按原 Tool 风险策略审批。目标 Tool 原有 capability、audit、snapshot、rollback、ToolUnavailable 恢复逻辑继续执行。
- MCP、Workspace、Archive、Memory、GitHub、Vault、Settings、Runtime 等大量 Tool 不再作为一整组 Provider-visible schema 注入；Context Composer 的 Tool Contract 只处理 Directory 和少量直接 Tool。
- Vault 经 Directory 执行时仍使用 `protectVaultToolProtocol` 对嵌套目标做持久化脱敏；私库异常在 Directory 内 fail-closed，不把堆栈/私密参数写回普通聊天。
- `ToolDirectoryToolTest` 覆盖中文能力搜索、describe schema、execute、category catalog 与目标 approval forwarding；`WindowPromptFixture` 覆盖 Provider 只看 Directory、隐藏 Tool 不泄露以及真实多步执行；`VaultActorSessionTest` 覆盖 Directory 包装的私库 recall ref 脱敏。以上为本轮新增测试源码，尚未执行新 CI。

## 2026-12-04 Chat 续补

叙说历史聊天读取不再受 `enableRecentChatsReference` 开关控制。聊天工具始终提供 `recent_chats`、`conversation_search` 与分页 `conversation_read`；read 返回稳定 `message_id`，供后续维护动作定位。新增 `conversation_message_manage`，通过与 UI 相同的 `ChatService` 执行消息检查、文本 part 订正、批量隐藏／恢复和批量永久删除；对应使用 ARCHIVE_READ / ARCHIVE_EDIT_VERSIONED / ARCHIVE_TOMBSTONE / ARCHIVE_PURGE 权限并写审计。

Workspace 文件能力新增结构化 `workspace_list_files`、`workspace_move_file`、`workspace_delete_file`。移动／改名已从 `WorkspaceBackend` 统一到底层本机与 SSH 实现，再经 `WorkspaceRepository` 暴露；删除沿既有 Repository 路径，不再要求 Aire 通过 shell 模拟。GitHub 文件整理继续使用既有 `github_project_files` 的 list/read/blob 查重、批量 put/delete/move 与 revision rollback。


Shared State 新增按 actor + 精确 id 删除历史行，叙说通过 `infoset_shared_state(delete_history)` 调用并写审计；跨 actor 删除会被 Repository 拒绝。Activity Journal 新增 `delete`，只允许删除当前助手通过活动工具写入、且 `related_kind=assistant / related_ref=<assistantId>` 的记录。两项均新增 Android Room 所有权隔离测试。

现有 WindowPromptFixture 合成 Provider 链已扩为：Context Workbench read → Model Routing read → Project Context read → Task Runtime Profile read → 窗口搜索 → 分页原文读取 → 消息检查 → 时间线隐藏，用真实 Tool.execute 路径覆盖叙说工具注册与执行，不只检查函数名。

Project 批量维护现已支持跨同一助手的多个历史窗口：`project_context(batch)` 在写入前保存整批 before/after 快照，逐窗通过 `ChatService.replaceProjectContext` 写入；失败时回滚已应用窗口，`batch_rollback` 接受同一 receipt 并对后续变更做冲突检查。现有合成 Provider 旅程会真实执行 batch patch 与 batch rollback。\n\nPrivate Vault 远端函数当前为 `aire-private-vault v12`：新增独立 native/delete resource 与 delete OAuth scope，只授权单条记录；删除事务先清该 entry 的 metadata revisions，再清 ciphertext entry。metadata organize 新增 rollback，按 expected revision 复制上一版已加密 title envelope 与 category 形成新 revision。Android 新增 PRIVATE_VAULT_DELETE、DeleteGrant 与 `infoset_vault_delete`，普通聊天只收到固定状态，不接触正文或私密 metadata。\n\nArchive / Window 删除现已区分“可恢复删除”和“最终清理”：普通 purge / window_remove 继续保留本机加密快照；`archive_purge(scope=finalize)`、`archive_source_purge(finalizeOperationId=...)`、`window_remove(action=finalize)` 才丢快照并回收无引用 managed attachments。Android 合成测试覆盖 finalize 后 snapshot 不可再恢复。\n\nGitHub 绑定映射新增 `github_repository_bindings`：当前登录账号可 list / inspect / export / bind / update / remove / import / rollback；导出不含 credential，mutation 保存加密 before/after 快照，rollback 检查映射未被后续修改。Activity Journal 的自主活动 policy 现有 update_policy / rollback_policy receipt，并在合成 Provider 旅程中真实执行修改与恢复。Recall policy 的整份迁移复用 configuration_transfer(RECALL)。\n\n收藏现已通过 `infoset_favorites` 给 Aire 留手：list/search/add/remove/export/import/rollback 全部复用 FavoriteRepository；跨助手 ref 会拒绝，mutation 保存加密 before/after 快照。Android 合成测试覆盖跨助手拒绝、export→remove→import→rollback→remove rollback。另新增 `infoset_operation_audit` 供 Aire 查询无凭据/无 Vault 正文的高层审计。\n\nFavorites 已有完整 Tool.execute 验收：add/remove/export/import/rollback 均走 FavoriteRepository，并验证助手所有权隔离。本轮补齐缺失的 FAVORITES_WRITE capability，使既有 infoset_favorites 注册链可实际编译并执行。

通用设置新增 `infoset_settings`：search/read/catalog/export/update/import/rollback 只覆盖显式安全白名单；Provider API key、OAuth、Vault、WebDAV/S3、custom headers/bodies 永不进入 Tool。合成 Provider 旅程真实执行安全设置 update → rollback。\n\nWorkspace 新增 `workspace_inventory`：递归 SHA-256 派生索引支持 rebuild、inspect、compare、resolve by hash、duplicates，并可用 previousIndexId 输出 added/removed/changed/movedOrRenamed change set。Backup 的单 App selective export/import 原本已由 BackupSelection + domain_snapshot/domain_transfer 提供；本轮新增 domain_snapshot(compare)，使用解密后的单 App 数据库内容指纹预览 restore change set，不读取业务正文。\n\nVault 远端 v12 新增独立 native/list OAuth scope；`infoset_vault_search` 将 title/category 只送入独立 privateBrain 做 metadata 匹配，普通叙说只拿 opaque record ref 与 journal/handoff/intent 粗类型。Archive bulk patch 新增 parentId/clearParent/childIds/branchIds/selectedBranch，合成用例验证 source graph 修复后整批 undo 恢复原映射。\n\n此刻与信箱日常 Tool 现均进入受控 TOOL_EXECUTE 链并写高层审计：Now publish/draft/schedule/edit/archive/restore/delete/interact；Mailbox write/open/query/selective export。Activity Journal 新增 start/finish 当前活动，并以 assistant relatedRef 做所有权隔离。Vault search → recall 形成 metadata 搜索后单条私密召回闭环。\n\n关系与恢复层也完成受控入口：infoset_object_reference、infoset_cross_app_operation、infoset_recovery_schedule、infoset_navigation_path 均在聊天入口先过 TOOL_EXECUTE；scheduler mutation 另需 BACKGROUND_WAKE，mutation 写高层 audit。\n\n## 2026-12-04 附件核对

表中写明当前入口能操作的对象。「快照」指通过 domain_snapshot 生成、校验及恢复一份单应用数据快照。「待验」表示尚无对应场景的完整验收记录。单应用快照中的多条记录不能作为逐条可编辑的交换格式。

| Domain | Read | Create | Update | Delete | Historical | Bulk | Import | Export | Rollback | Aire Tool | UI |
|---|---|---|---|---|---|---|---|---|---|---|---|
| Conversation Archive | 按窗口、来源与消息查找；分页读取稳定 message_id | 追加原文并指定 role / sourceMessageId / parent / branch / historical time | 批量修订内容、来源、时间、顺序、parent/children/branch/selectedBranch、迁窗；普通消息文本 part 订正、隐藏恢复 | 批次、来源、窗口、选定普通消息 | 原时间、精度、角色、序号、source graph | 导入、清理、时间线隐藏、普通消息批量隐藏恢复 | GitHub 索引、Markdown、附件、绑定工作区、已配置 WebDAV | 聊天快照 | 批次、source graph 修订、迁窗、清理可撤销 | archive_bulk_insert、archive_bulk_patch、archive_relocate、archive_batch_rollback、archive_purge、archive_source_purge、window_remove、window_timeline_visibility、conversation_read、conversation_message_manage | 叙说、所有窗口、时间线 |
| DynamicPost | 此刻与来源扫描 | 草稿、发布、预约 | 编辑、归档、恢复 | 删除动态、评论 | 作者、原文、对象引用、原发布时间 | 历史导入 | 附件、GitHub、工作区或结构化数据 | 此刻快照 | 历史导入批次、应用快照 | infoset_now_post、infoset_now_interact、historical_import、historical_import_github | 此刻 |
| Mailbox | 按身份查收件箱、可拆、已拆及已寄；到期按收件人拆信 | 写信、历史信 | 按回执修复历史日期、标题和可识别来源的作者与位置 | 按导入回执撤销 | 原作者、writtenAt、unlockAt、来源 | 历史导入 | ZIP、JSON、GitHub、工作区 | 信箱快照；按 ID 导出本人已拆信件 | 历史批次、应用快照 | mailbox_write_letter、mailbox_open_letter、mailbox_query、mailbox_export_opened、historical_import、archive_import_attachment | 信箱 |
| MemoryAtom | 搜索、来源、历史修订 | 写入、拆分 | 标签、发生时间、休眠、来源、原文解绑、项目与窗口召回范围 | delete / purge 清除正文与来源并保留 tombstone identity | 发生时间与原文来源 | 拆分、合并、按版本批量修订 | 选择性 JSON、重复导入核对来源与版本 | 选择性 JSON 附件或应用快照 | 修订、拆分、合并、批量编辑和导入 | memory_atom_find、memory_atom_read、memory_atom_write、memory_atom_revision、memory_atom_split、memory_atom_merge、memory_atom_batch、memory_atom_exchange、memory_atom_provenance | 管理记忆 |
| MemorySegment | 搜索、原子来源、原文引用 | 新建、模型生成 | 编辑、指定模型重生成、改来源、拆并 | 段落删除 | 来源与修订可追溯 | 拆并 | 记忆快照（memory_file） | 记忆快照（memory_file） | 操作回执 | memory_segment、memory_regenerate_segment | 管理记忆 |
| Recall | 主动召回、候选、分数与独立 trace 检查 | 执行召回 | 策略、权重、阈值、预算 | 按 memoryId + traceId 删除独立轨迹及候选 | 部分时间筛选 | configuration_transfer 可导出/检查/按 revision 导入整份 Recall policy | 召回参数 JSON | 轨迹随记忆快照 | 按当前修订撤销 | memory_recall、memory_recall_trace、memory_recall_settings、memory_vector_recall、configuration_transfer | 忆脉、管理记忆 |
| Graph | 星系、原子关系与归属 | 创建星系与关系 | 名称、原子关系、成员归属、连线权重及置顶 | 删除星系或关联 | 与首页共用同一计算函数重建节点、成员、关联与时间顺序，可按节点查看来源 | 已有成员可拆分、合并并按回执撤销；可预览按主题重聚类并撤销 | 记忆快照 | 记忆快照 | 应用快照 | memory_galaxy_manage、memory_galaxy_assign、memory_graph_edge、memory_galaxy_transfer、memory_graph_projection、memory_atom_write | 首页星图 |
| Context Slot | 插槽配置、已记录请求的选择与丢弃原因 | 新建、预设 | 开关、顺序、范围、激活、预算 | 自定义插槽 | 配置版本 | 切换预设、选择多条自定义插槽 | 选中插槽配置 | 选中插槽配置 | 配置历史 | infoset_context_workbench、configuration_transfer | 上下文设置 |
| Runtime Profile | 本任务配置、候选池、尝试记录 | 任务覆盖 | 上下文、输出、召回、工具预算、模型、推理及按配置单价估算的任务费用上限 | 恢复继承 | 按任务回看 | 单任务 | 任务配置 JSON 附件 | 任务配置 JSON 附件 | 恢复原配置 | task_runtime_profile、configuration_transfer | 叙说；默认值在设置 |
| Model Routing | 候选模型、能力、授权池与优先级；忆脉步骤授权与实时 Provider 可用性分离 | 建池；忆脉处理页可勾选/移除步骤候选 | model_routing.set 用 order 修改完整授权池与主/备用顺序；memory_stage_models.priority 只重排已授权候选 | 恢复继承 | 配置修订 | 整池排序 | model_routing.import 通过 importPool 导入候选池 | read/export 返回 configuredPool 只读快照 | 按回执恢复 | model_routing、memory_stage_models | 模型路由设置、忆脉处理 |
| Tool Directory | 本机 catalog/search 隐藏能力 | 注册新 Tool 后自动进入本机 Registry | describe 单个 schema；execute 转发真实 Tool | Registry 生命周期随当前 ChatTurn 重建，不保存业务副本 | 不保存业务正文；仅工具定义与类别 | Provider 只见少量直接 Tool + Directory | 无业务导入 | 无业务导出 | execute 继承目标 Tool 的 approval/audit/snapshot/rollback | infoset_tool_directory | 叙说共通入口，OS/软件/游戏复用同一 Domain 能力 |
| Settings | 安全白名单搜索、读取、提示词注入/世界书目录 | 由专项页面创建对象；本 Tool 不创建凭据型对象 | 当前助手与常用 App 设置；选择 modeInjectionIds / lorebookIds | 通过显式空值清除 nullable 安全项 | 当前 Settings 状态 | patch / import 整份安全设置文档 | infoset-safe-settings-v1 | infoset-safe-settings-v1；不含 Provider/OAuth/Vault/WebDAV/S3 凭据 | update/import 保存加密 before/after receipt，rollback 校验后续未变更 | infoset_settings + 各专项 Settings Tool | 设置、助手设置、扩展管理 |
| Project | 当前或指定同助手窗口的项目、文档、检索范围 | 建立映射 | 更新指令、文档引用、任务和状态 | 清除指定窗口映射 | 单窗与批量修订快照 | batch 可跨多个同助手窗口 patch / clear / import | 按窗口或批量导入映射 | 按窗口导出映射 | 单窗回执与整批回执恢复 | project_context | 叙说 |
| Workspace Files | 结构化浏览、跨本地/SSH 路径与正文搜索、读取；workspace_inventory inspect | 写文件 | 编辑、结构化移动／改名、Shell 整理 | 结构化删除；Shell 操作 | inventory 保留 builtAt / path / size / hash | workspace_text_batch 支持文本 write/edit/move/delete；inventory 支持 compare / duplicates / movedOrRenamed change set | Markdown、动态和信件 JSON | 工作区绑定快照；inventory 为派生索引 | workspace_text_batch 加密 before/after rollback；inventory 可随时 rebuild | workspace_list_files、workspace_search_files、workspace_inventory、workspace_read_file、workspace_write_file、workspace_edit_file、workspace_move_file、workspace_delete_file、workspace_text_batch、workspace_shell、workspace_historical_import | 工作区 |
| GitHub | 当前账号绑定、目录、固定提交、blob 与候选内容 | 建立仓库绑定；按授权提交文本文件 | 更新绑定路径/工作区/分支策略；按固定提交改写、移动、按 blob 查重 | 解除绑定；单一提交删除选定文件 | 固定 revision | 绑定映射整组 import；文件按集合变更 | 聊天索引、单文件、历史动态和信件 | github_repository_bindings 导出无凭据映射文档 | 绑定修改使用加密 before/after receipt；文件分支版本一致时按回执创建还原提交 | github_repository_bindings、github_project_files、memory_import_github_archive、historical_import_github | GitHub 绑定、叙说 |
| Favorites | 当前助手收藏列表与搜索 | 收藏可见消息节点 | 重新导入/恢复收藏快照 | 移除当前助手收藏 | ref 指向原聊天节点 | merge / replace 导入 | infoset-favorites-v1 JSON | infoset-favorites-v1 JSON | add/remove/import 使用加密 before/after receipt，可 rollback | infoset_favorites | 收藏页、聊天气泡 |
| Shared State | 当前与历史心情、此刻 | 写状态 | 更新、延长和结束 | 按 actor + id 删除自己的历史行 | 可查原始起止时间 | 单项 | 此刻快照 | 此刻快照 | 此刻快照 | infoset_shared_state | 此刻、共享状态 |
| Activity Journal | 指定日期范围与当前 RUNNING 活动 | start 当前活动、record 即时完成活动 | finish 当前活动；自主活动设置；update_policy 返回加密回执 | 删除当前助手自己写入的活动行 | 活动日期范围 | 应用快照 | 活动日志快照 | 活动日志快照 | rollback_policy 校验 after-state 后恢复修改前 policy | activity_journal | 活动账本、自主活动设置 |
| Habitat | 房间对象、维护事件 | 添加对象 | 移动、显示隐藏、关联、诊断 | 移除对象及链接 | 维护事件 | 应用快照 | 栖所快照 | 栖所快照 | 应用快照 | infoset_habitat_room、infoset_habitat_maintenance | 栖所、房间 |
| Object References | 按 actor 列出/解析稳定跨 App 引用 | link | move_reference 跨 App 原子迁移 | unlink | durable origin / stable ref | 跨 App operation ledger | 引用随对应 Domain 数据导入 | 引用随对应 Domain 快照 | CrossApp operation 自动失败回滚与维护事故 | infoset_object_reference、infoset_cross_app_operation | 各 App 对象入口 |
| Recovery / Navigation | reminders、checkpoints、navigation path | 一次性/周期提醒 | 编辑本地时间、依赖、完成导航路径 | 取消提醒、移除依赖 | 原时区、checkpoint、origin path | durable scheduler / operation ledger | 随应用备份恢复 | 随应用快照 | scheduler reconcile + maintenance recovery | infoset_recovery_schedule、infoset_navigation_path | 通知/导航/恢复入口 |
| Private Vault | OAuth list scope 跨记录 metadata 搜索只返回 opaque ref；opaque ref 可再走单条 OAuth private recall | 私密追加 | 私密标题、分类；上一版 metadata rollback | 独立单条 delete OAuth scope 后永久删除当前授权记录 | list grant 只含 metadata；正文每次单条授权 | metadata 搜索可跨记录，正文召回/维护逐条授权 | 在单条授权内关联及解除聊天来源 | 普通导出隔离正文 | metadata revisions 保留历史并可回退上一版；正文删除为明确高风险操作 | infoset_vault_search、infoset_vault_recall、infoset_vault_read、infoset_vault_append、infoset_vault_organize、infoset_vault_delete、infoset_vault_sources | 受保护阅读页 |
| Backup / Restore | 范围、清单、校验摘要；compare 当前单 App 数据与快照内容指纹 | 创建单应用快照 | 暂存待恢复数据 | 按摘要移入回收区，支持恢复 | 创建时间和摘要 | 单应用选择性整批 | 单 App receive + restore；各 Domain 另有对象级 selective import | 单 App 加密附件；各 Domain 另有对象级 selective export | 恢复前另存当前应用数据；Domain mutation 各自 receipt rollback | domain_snapshot、domain_transfer、infoset_backup_scope + Domain 专项 Tool | 备份与恢复 |

打开的信件只可按收件人授权选择导出。旧信缺少可核实的寄件人映射时无法列在某个助手名下。B 包括将仍由界面单独处理的选择性导出接入共享服务。C 包括跨来源关系与供应商费用核对。E 包括跨项目批量变更集、部分领域的对象级导入导出与撤销。D、F、G 须按实际底层数据和适配器逐条验证。

本次运行配置只对当前任务生效。设置费用预算后，下一次请求用模型配置的单价和本任务已记录的费用估算可用输出。已有调用费用未知或新模型缺价时停止；真实供应商账单金额仍待核对。文件改名和挪动时，已支持的来源可在应用内重新发现与导入。增加一种尚无解析器的文件格式或一种新的系统权限仍需更新应用。

历史证据：第 473 轮编译、单元测试、记忆设备套件与全部 22 组 Android 15 操作旅程通过；第 475 轮编译和单元测试通过。以上只证明对应历史提交。本轮 Chat 续补新增了消息维护、Workspace inventory/batch、Project batch、Settings、Activity lifecycle、Vault v12 search/recall/delete/metadata rollback、Archive source graph/finalize、GitHub bindings、Backup compare 等代码与针对性测试源码；按本轮约束尚未启动新的整套 CI、设备套件、APK 构建或签名，因此这些新增提交仍等待后续验收窗执行。


## 2026-12-04 出 APK 前功能冻结总审计

本轮从 PR #106 `b83d626dd8e5bff77aa56cc4c8f12384b202e1ab` 开始，只做已有功能代码审计、真实缺陷修复和针对性测试补强；未新增业务功能、页面、UI/动效，未构建或签名 APK，未执行真实历史数据搬家。功能代码审计后的候选 HEAD 为 `678050b7a9790970b481f26b5d0593524b1cb9b8`，本节文档提交只记录证据。

本轮发现并修复的真实问题：

- Tool Directory 的包装层原先没有把隐藏目标 Tool 的 `runtimeKey` 与安全自动重试策略完整传给 Runtime；现由 `ToolExecutionPolicy` 原样解析目标策略，审批型或不安全写操作不会因 Directory 包装而被自动重放。并保持旧 `Tool(..., execute)` 位置参数源码兼容。
- Directory 包装的 Private Vault 调用原先存在普通导出识别不足和 opaque ref 持久化风险；现 Vault 搜索 ref 只保存在当前 AgentLoop 内存并仅传给下一次 live Provider step，持久化消息、普通导出、Inspector/Checkpoint 只保留固定安全状态。异常与 ToolUnavailable 继续 fail-closed。
- Archive 跨窗口 relocation 原先只检查被移动节点的 parent，可能留下 source graph 跨窗口断边；现同时验证移动集与留存集的 parent/children 闭包，rollback 仍保存完整原 MessageNode/source graph。
- 单 App Snapshot 的 compare 原先比较 SQLite 文件物理字节；现比较排序后的业务表/字段/值确定性内容指纹，排除 SQLite header/page layout、FTS 与 sequence 的物理差异。
- 现行 `message_node` 已保存带 reactions 的 PersistedMessageNodePayload，聊天选择性导出仍按旧 `List<UIMessage>` 解码；现兼容旧数组与新 payload，并保留 message id、selectIndex 和 reactions。
- Archive finalize 的附件回收计数曾按候选 URL 计数；现只统计实际成功删除的 InfoSET managed UPLOAD 文件，外部 `file://`、目录、无效 URI 均不会删除或计数。
- 整库 Backup 原先直接打包数据库快照，未走选择性 Chat 导出的 Vault/未来信脱敏投影；现只在独立快照上统一投影普通聊天边界并丢弃派生 FTS，恢复后由 canonical message nodes 重建索引，live DB 不被改写。
- Mailbox 长期 Domain Tools 因复用 LocalTools 曾继续直接进入 Provider schema；现 `mailbox_*` 统一隐藏到 Tool Directory，Provider 默认只直接看到 Directory 与即时交互工具。
- Workspace 搜索/Inventory 曾吞掉 coroutine cancellation；Inventory 还会把目录读取失败当成空目录，形成“完整”假指纹。现 cancellation 原样传播，Inventory 的目录读取失败直接失败；普通文本搜索仅对不可读文件保持 best-effort。
- Workspace text batch 捕获修改前状态时曾把 `listFiles` 失败当成“文件不存在”，可能使 rollback 删除原本存在的文件；现 pre-state 读取失败即拒绝施工。
- `infoset_settings` 的部分 bool/int/float/string 错误类型曾静默退化成旧值并返回成功；现安全白名单内字段也严格校验 JSON primitive 类型。显式 null 继续可清 temperature/topP/maxTokens/context override。
- Habitat maintenance Tool 原先读取并处理全局 Cross-App incident；现 list/diagnose/verify 均按当前 assistant actor 隔离。
- Activity Journal 的 start/finish/delete 已按 assistant ownership 隔离，list 原先仍读取 Daddy 总账；现 list 只返回 `relatedKind=assistant && relatedRef=<current assistant>` 的记录。

本轮静态核验结论：

- Tool Directory：本机完整 Registry 仍存在；Provider 可见集合已收窄。catalog/search/describe 无业务副作用，execute 调原 Tool；目标 capability、approval、audit、snapshot/rollback、ToolUnavailable/Runtime 恢复策略不由 Directory 复制。AgentRequest 持有可执行 Directory，StepRequest 只声明 Context Composer 选中的 Provider-visible Tool，不存在“Provider 能调用但执行器找不到 Directory”的断层。
- Tool collision：Directory 对同名隐藏 Tool 分组，歧义名不进入可执行 byName，并在 catalog 报告；本轮 PR diff 的静态重复名只来自生产代码与测试 fixture 的同名样例，未发现新增生产 Tool 名冲突。PR 新增代码未留下 TODO/FIXME/XXX。
- Private Vault：Supabase project `dqlwhpuiyuabghyzkvoz` 的 `aire-private-vault` 已只读核验为 ACTIVE v12。list/read/organize/delete 使用独立授权资源；organize/delete 绑定单条 entry id；list 只取 metadata；recall 逐条重新授权；普通 audit/export 不保存正文。远端函数本轮未修改。
- Archive/import：稳定 sourceMessageId/node/message/part、parent/children/branch、时间精度、sourceTime、去重、FTS、relocation/rollback/purge/finalize 路径均继续使用 canonical Conversation Archive。GitHub source 可按 blob 重定位，Workspace 可按 SHA-256 重定位，source path 不作为唯一对象 identity。
- Workspace/GitHub：Local/SSH 均走 WorkspaceBackend/WorkspaceRepository；GitHub binding 的 SETTINGS_WRITE 与仓库 GITHUB_REPOSITORY_READ/WRITE 分离，配置绑定不会因尚未授权仓库访问而死锁；credential 只在 Gateway 构造 Authorization header 时读取，不进入 binding export。
- Memory/Recall/Graph：Atom revision/merge/split/bulk/provenance、Segment sourceAtomIds/sourceArchiveRefs/sourceRefs/revision/group undo、Recall settings/trace、Galaxy membership/transfer/recluster、Graph edge snapshot/rollback 均继续落到共用 Repository/Service；Archive 原文不被 Atom/Segment 修改。
- Runtime/Provider：ModelOperation 覆盖 CHAT/MEMORY/MEMORY_EXTRACT/MEMORY_ORGANIZE/MEMORY_EMBED/TOOL_REASONING/BACKGROUND/TRANSLATION/COMPRESSION/OCR/TITLE/SUGGESTION；Runtime Profile 覆盖 daily/work/deep_work/creative/cheap/minimal/debug/custom；context/output/recall/tool/cost/reasoning/model override 均进入实际请求或路由状态，terminal task 不再保留 active override。
- Room：当前 schema v52。1→52 的 auto/manual migration 链连续，51→52 Habitat 手工迁移及测试源码存在；AppDatabaseFactory 未启用 destructive migration。
- Backup/Restore：single-app snapshot、selective export/restore、receive/inspect/compare、restore 前 current snapshot、staging/Room validation 均保留；compare 已改为业务内容指纹；Settings projection 排除 API/OAuth/Vault/WebDAV/S3 credential、敏感 headers/bodies。

本轮新增/补强的针对性测试源码包括：

- `ToolDirectoryToolTest`：目标 runtime/retry/approval forwarding 与 fail-closed。
- `AgentLoopTest`、`VaultActorSessionTest`、`VaultMessageBoundaryTest`：Directory 包装 Vault、临时 opaque ref、普通导出脱敏、异常固定状态。
- `ArchiveRelocationBoundaryTest`：source graph parent/child relocation 闭包。
- `BackupManagerTest`：逻辑业务指纹、新 message-node payload/reactions、整库 Vault 脱敏/FTS 丢弃/live DB 不改。
- `CrossAppOperationDAOTest`：Habitat maintenance actor 隔离。
- `DaddyHomeDAOTest`：Activity Journal list ownership。

这些冻结审计提交全部使用 `[skip ci]`，因此上述新增测试源码在本轮尚未实际执行。此前 Archive/Room/设备合成证据（#438～#443 等）继续有效；下一阶段“最终合成数据验收”应执行当前 HEAD 的 JVM targeted tests、Android instrumentation、loopback Provider 全链以及 v51→v52 migration/backup round-trip，再决定 release APK。该阶段只验证现有功能，不继续新增功能。

**冻结判断：功能施工层可在当前代码状态停止新增并进入最终合成数据验收；当前状态尚未作为 release APK 验收结论。**

## 2026-12-05｜Mailbox 待寄出 Draft 与 Aire 自主历史导入

- Mailbox Draft 与正式 FutureLetter 共用 `mailbox_letters` 正本；Draft 使用显式 `MailboxLetterLifecycle.DRAFT` 元数据，发送时同一 stable letterId 原地转为 SENT，不以 `unlockAt == null` 猜状态，也不复制第二封信。
- 本轮保持 Room v52：Draft lifecycle / author / recipient / updatedAt / sentAt / source descriptor 使用版本化 `sourceRef.mailboxEnvelope`；旧正式信无 envelope 时按 SENT 投影，原 id / unlockAt / openedAt / source / sourceRef 不改写。
- `MailboxDraftService` 统一提供 create / read / update / archive / restore / send now / send later / generic historical import / receipt / rollback；UI 与 Aire Tool 共用该 Service。
- 新增隐藏工具 `mailbox_draft`，受 Mailbox local-tool 开关与 TOOL_EXECUTE 授权约束，并通过 Tool Directory 按需发现。支持 list/read/create/update/inspect_source/import/bulk_import/send_now/send_later/archive/delete/restore/receipt/rollback。
- Source Discovery 新增 `domain=mailbox_draft`。GitHub 可按 blob 重新发现移动文件；Workspace / attachment / WebDAV adapter 将来源解析成同一 `MailboxSourceDescriptor` 后交给 Draft Service。路径只作 provenance，stable identity 使用 externalId/contentHash。
- 历史批量导入返回 discovered / accepted / inserted / updated / skipped_duplicate / conflicted / failed / stable_ids；同 snapshot 重导新增 0，来源变化且本地已有编辑时拒绝静默覆盖，批次 rollback 只撤该批实际写入且仍未变化的 Draft。
- 未寄 Draft 在 SQL 查询层排除出收信 Ready/Upcoming/Archive、通知调度与普通信箱全文搜索；Draft actor scope 只允许 author 读取与修改。
- 普通聊天、Tool detail 与普通导出继续复用未来信封存边界：直接 `mailbox_draft` 和 Directory 包裹调用都投影为“未来信 · 请前往信箱查看”，不持久化/展示 Draft 正文参数与结果正文。
- UI 在“寄信”内部新增“待寄出 / 已寄出”；写信页可保存草稿或立即寄出，Draft 编辑页可保存、立即寄出、设置未来开启时间、可恢复删除（归档）。
- 针对性测试源码新增：`MailboxDraftServiceTest`、`MailboxDraftToolIntegrationTest`、`MailboxDraftSourceParserTest`、`MailboxDraftSourceDiscoveryTest`，并扩展 Vault boundary、Message FTS、Tool Directory、Mailbox selective backup 测试；既有 `MonthlyLifeLettersImporterTest` / `DelayedBoxImporterTest` 保持原 importer 与既有日期语义。本轮按任务约束未启动整套 CI，设备执行交给后续 Work 窗。


## 2026-12-05｜此刻首页 / 状态 / 全屏发布 UI 收口

本批按《待改.docx》第 1、2、5～7 页反馈继续施工，仍在 PR #106 / `feature/memory-sync-and-bubble-editor`。源码提交为 `7da95685`、`c7cface4`、`e80394d0`、`95344272`、`db499c73`、`ed6c9ba9`、`0337ad8e`；均使用 `[skip ci]`，未启动整套 CI、模拟器、release 构建、签名或真实数据搬家。

- 设置首页主序列现为：通用 → Aire → App 与服务 → 显示与亮度 → 通知 → 主屏幕与 Dock → 壁纸 → 密码与指纹；账号块继续独立保留。
- 「万象」标题旁增加脚本体英文 `Cosmos`；「此刻」标题旁增加脚本体 `Moment`。此刻标题区上移，写动态入口使用 Pen glyph。
- 此刻首页不再放独立“此刻通知”按钮；通知继续由设置中的统一通知体系负责。
- 此刻顶部共享状态改成「你 / 我」双栏，并以中线、底线分隔。点击整个状态区打开同一“状态与历史”弹层：本人可编辑 Mood / Moment 与持续时间，并在同一弹层并排查看双方状态历史、起止时间段；Aire 历史仍按 `visibleToPartner` 过滤，actor guard 未改变。
- 状态编辑重新读取 `SharedStateRepository.snapshot(...).defaultDurationMs`，沿用上次持续时间；只改持续时间时也会沿 Repository 既有“省略项保留并同步重计时”语义更新活动状态；保存不建立第二份状态数据。
- “写一条”不再在时间线内撑开小输入框，而是进入覆盖式全屏编辑面：统一返回键、正文大编辑区、可选附件区、右上“记下此刻”、底部固定“定时发布”。顶部返回和 Android 系统返回都会先退出编辑层。原照片、视频、待办、草稿箱与排程管理继续复用 `SoftwareHomeVM` / `DynamicPostRepository`。
- 新增通用跨 App 动态附件槽 `OBJECT_REF`。当前选择器会直接纳入已打开的信箱信件，以及已有 ObjectReference 源；发布前通过 `ObjectReferenceRepository.resolve` 校验可用性，动态只保存 stable ref，不复制来源正文。来源后续删除、未恢复或受限时详情只显示“附件暂不可用”，不回显缓存标题/摘要。未来共读书、抽奖物件等只需接入同一 ObjectRef resolver / reference source，无需再改 DynamicPost schema。
- Draft / Scheduled 编辑载入、取消排程转草稿、SavedState 恢复均携带 `OBJECT_REF` 列表；发布、存草稿、排程时与照片/视频/任务一起进入同一 objects membership。Room 仍为 v52，无 schema migration。
- 针对性测试源码：`SoftwareMomentJourneyTest` 增加全屏 composer 路径与“记下此刻”发布检查；新增 `MomentObjectReferenceTest` 锁定 stable cross-app key 解析与畸形 ref 拒绝。本批仅完成源码与静态结构核对，设备级行为留给最终 Work 验收。


## 2026-12-05｜消息隐藏统一语义与 #641 验收修正

- 明确产品语义：单条气泡“隐藏”与“所有窗口”中的窗口隐藏都属于 timeline visibility；区别仅在作用范围。窗口隐藏一次作用于整窗，消息隐藏一次作用于选定消息；两者都保留 Archive、引用关系和模型历史，均与永久删除分离。
- 聊天消息多选现在与单条操作对齐：多选面板保留导出，并新增“删除所选消息”分流；删除弹层提供“隐藏 / 永久删除”。批量隐藏调用 `ChatService.setMessagesHidden(..., true)`，永久删除继续调用 `deleteMessages`。
- `Aire-memory` 全产品功能总表同步更新 CHAT-029、CHAT-030，并新增 CHAT-038 记录窗口级隐藏/恢复；同时新增共通规则：以后每批功能/交互/缺陷修复/验收结论都必须回写总功能表，作为软件 / OS / Game 三模式共用能力底账。
- Actions #641：android 主构建成功；memory instrumentation 实际 110/0/0/0，旧 workflow 仍硬编码 109 导致假红，已改为 110。Runtime routing 4/4 继续全绿。
- #641 journeys 中确定性测试漂移已修：Mailbox 新 UI 寄出后先进入“已寄出”页签再读卡片；Moment 全屏 composer 测试不再对固定顶部控件调用 `performScrollTo`；Video UI 发布按钮改为“记下此刻”。
- #641 的 converter 卡住与 assistant-edit Navigation3 scene-key 异常未伴随业务断言失败，前一轮基线同旅程曾绿；本轮不据一次偶发结果改业务代码，下一次完整 CI 复跑确认。


## 2026-12-07｜Aire 自主操作复审 v2

独立分支 `feature/aire-autonomy-v2`，从 #106 `195bc0dd` 起步。永久规则和本轮证据见 [Aire 自主操作能力矩阵](aire-autonomy-matrix.md)，逐功能 ID 索引见 [CSV](aire-autonomy-feature-index.csv)。先保留原验收语义；本轮补 GitHub 固定版本搜索、比较、分支与历史，草稿来源身份与迁移、状态查询、Task Tool。6 项纯 Kotlin 断言与 7 项合成 SQLite 断言通过；Android 编译、Room 及完整模型/界面链路待独立验收。严禁将此条视为全系统已验收。
