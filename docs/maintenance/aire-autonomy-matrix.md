# Aire 全系统自主操作能力矩阵 v2

基线：InfoSET PR #106 `195bc0ddcf062eedbb73098d8b731606c6c0fb53`；独立分支 `feature/aire-autonomy-v2`。
产品权威：Aire-memory 全产品功能实现总表 blob `e5f20a22c00da46e6a5d642fd62689512659765e`，P1–P268、Q1–Q44。
本文件与 [逐功能 ID 索引](aire-autonomy-feature-index.csv) 配套。索引保留原表 560 行，补登 24 项历史功能并新增 WEB-001，共 585 个不同 ID，是逐项审核入口，不能把索引登记视为功能验收。产品表后续变化时同步更新索引。已有证据另见 [原验收矩阵](aire-tool-service-acceptance.md)；历史验收不得升级为本轮通过。

## 1. 新增与复审过的真实业务链
| 功能 ID / 领域 | Tool / 可执行操作 | 共享事实源 / 权限 | 证据与余项 |
|---|---|---|---|
| READ-001/011/013 · MEM-005/007/011/012/014/015/025/029 · RUN-021 · SYS-053 · MIG-005 | 共读、上下文工作台、记忆整理、叙说与星图。本次不新增工具 | 书架与 infoset_reading 继续共用 ReadingRepository；系列收藏按现有事务和稳定 ID，保留审批与来源。预设另存不覆盖旧控制；记忆整理仅分类已知失败，无原始请求泄露；召回短指代仍走权限及预算；摘要超限不覆盖原文。无 Schema 迁移 | [试玩 458–465](software-1239.md) · 新增本地回归及 Room/Compose 用例，完整 CI 未运行。完整缓存和跨批证据体系待后续验证。 |
| READ-001 · 共读书架与永久连载 | infoset_reading · new_book / write_chapter / create_series / add_to_series / reorder_chapters / remove_chapter / restore_chapter / search / list_items | ReadingRepository 与 ReadingSeriesStore 在 Room 事务内同步本地系列、成员和书架投影，保留来源与文档版本。沿用 TOOL_EXECUTE 和移除审批，编辑与移除仅限本人创作。失败返回错误码，书架和目录订阅数据库。 | ReadingRepositoryTest、MixedShelfTest 覆盖合成数据、回滚、搜索和重开，真机数据待验。 |
| SYS-053 · MEM-012 | 桌面和关于页采用记忆之宇静态星空、分层金环。叙说压缩保留斜光带，恢复蓝色光晕、星点和细轨道 | 仅改绘制。背景取自固定种子，与个人记忆数据无关。压缩沿用原有触发、取消、回执和归档，无新增工具或业务写入 | [试玩 450–453](software-1237.md) · LauncherIconTest、DiskProjectionTest、DiskRibbonTest。真机显示待验 |
| MEM-003/010/011/013/015/018/021/023 · DADDY-018/019/020/036 · CHAT-028/034 · DIARY-002 | 直接选窗口、查看星系进度与账本。memory_review 支持 status、ledger 和 decide，可由获准整理的心跳或轻拍使用 | 与设置共用 MemoryConsolidationScheduler。按当前助手和库复查执行及记忆读权限，写入需记忆写权限与审批，单星系和整库授权分开。同步沿用当前库设置。译文、黑洞和日记为界面变化，无新数据表 | [试玩 441–449](software-1236.md) · MemoryStepsTest、AtomEvidenceTest、ReviewProgressTest、WakeBudgetTest、ScopedGrantTest、DiskRibbonTest、MessageInteractionTest、ToolResultProjectionTest。真机和线上同步待验 |
| CHAT-027/028/034 · DADDY-018/023/036 · MEM-010/011 · RUN-017 | 叙说、记忆提取与整理、消息详情、按日或按月用量。infoset_tool_directory 的 search、describe、execute 沿用原目标 | ToolResultProjection 仅在请求内引用入选的完整契约和指定只读结果，保留原消息、调用编号及授权。审批、版本变化、私密工具、MCP 和带附件结果沿用原流程。TaskContextPolicy 保留各任务独立会话，Responses 接收分域缓存键。OS、软件、游戏共用 RuntimeFactStore 和 UsageRecordDAO，无新增业务写入或迁移 | [试玩 434–440](software-1235.md) · ToolResultProjectionTest、MemoryPromptCacheTest、ResponseApiRequestMessageTest、CacheUsageTest。线上命中、实际费用和跨端显示待验 |
| CHAT-014/015/016 · MEM-002/005/007/011 | 主线、调用详情与召回检查器。手动查看旁支和主动查证保留 | ChatRequestFactory 停止注入归档旁支。ContextComposer 在预算前过滤，录入当轮原文。ArchiveRawRecallEngine、AtomicMemoryRepository 按当前意图、来源与范围筛选。按 traceId 和 atomId 记录或撤回反馈。个人判断由隐操作，Aire 无代填入口 | [项 271–274](software-87.md) · RecallIntentTest、ContextComposerTest。旧数据与审批恢复待设备验证 |
| TODO-001/004/013 · MAIL-001/021 | 待办与 infoset_tasks 的 create / read，共用 TaskRepository。信箱侧栏只改绘制和安全边距 | 新建可省 taskId，提供稳定 ID 可重试。按 actor 回读后返回，跨用户仍需 TASK_USER_MANAGE，缺项拒绝。Room 原任务表和提醒服务继续生效。信箱封存期不变 | [项 275–277](software-87.md) · TaskLifecycleTest。系统通知与亮暗色待真机 |
| MEM-003/009/010/013/015/018/025 | 记忆设置的做梦开关与撤回。轻拍可选 memory_dream_sweep，整理阶段使用 memory_dream_tidy | DreamMaintenance 按库、当前角色、原子版本与聊天来源复核。MEMORY_DREAM 仅本库有效，精确去重兼容全局记忆写授权。AtomMergeService 留加密快照，ActorAuditEvent 留回执。冲突保留现状，原件不动 | [项 278–279](software-87.md) · DreamRulesTest。Room 事务、撤回与真机任务待验 |
| DADDY-014/018/019/020/021/022/023/036 · CHAT-028/034 | 自主活动与工具目录。轻拍转入主时间线，当前授权和执行前复查，保留原工具确认 | WakeSession 按活动类别过滤，记录工具返回、失败与等待状态。原 ActivityJournal 关联助手，UsageRecordDAO 汇总模型用量。后台缓存键按角色、库、操作、窗口或星系、模型区分，重复读取只影响当次请求 | [项 280–282](software-87.md) · WakeBudgetTest、ContextComposerTest。实际费用与唤醒效果待验 |
| MEM-003/004/010/013/015/018/021/023 | 长按复核、星系进度、暂停续跑、整理记录与撤回。Aire 仍用 memory_atom_merge、memory_atom_receipt、memory_galaxy_assign 等工具 | 点击开始授权本轮稳定 ID，单轮 24 小时，继续时复核。WorkManager 按助手、库、星系排队。EncryptedSnapshotStore 只存进度、待确认和回执，原子由 AtomMergeService、MemoryGalaxyService、MemoryAtomEditService 写入。固定与作用域保护，过期暂停，原文修订和删除须选择。做梦查全局记忆写权限。现有工具可处理原子，尚无启动或暂停整轮的工具 | [软件 86 项 258–264](software-86.md) · ReviewProgressTest、WindowDigestTest、IdleMemorySliceTest。真实事务、失败重启和后台调度待验 |
| WEB-001 | 首页密码与配对，热点地址和 USB。仅设备本人启动，Aire 沿用当前 App 权限 | WebApiModule 身份验证、ForegroundProjection 租约、当前前台，断开即清理。画面与操作共用本机状态，未增加远控工具 | [项 269](software-86.md) · WebLanTest、ProjectionLeaseTest。手机与电脑联机待验 |
| DIARY-001/002/004/005/006/007/009/011/013 · CAL-005/016 · TODO-002/013 | 侧拉吊牌、附件、菜单、设置、日历和任务。infoset_diary、infoset_vault_append、infoset_agenda、infoset_tasks 共用原业务层 | DiaryStore 逐篇核对角色、开放期限、版本和来源，附件导出复查。CalendarProjection、TaskRepository 继续按原 ID 刷新。OS 和游戏无需复制记录或迁移表 | [项 266–268、270](software-86.md) · 同日多篇、授权和旧库待真机 |
| DADDY-018/019/020/022/036 · CHAT-028/032 | 轻拍主线轮换已允许的活动，日记申请只传入提示，工具目录精确命中和大参数复用 | AireNudgeRuntime、DiaryStore、infoset_tool_directory。继续校验当前角色、授权、审批和真实回执。版本变化仍需重取参数 | [项 265](software-86.md) · AireNudgeRuntimeTest、ToolDirectoryCacheTest 已补用例，待 CI。无服务商缓存命中承诺 |
| DIARY-001/002/004/005/006/007/009/011/013 | 天幕、同日纵拨、整页编辑、文字分享和逐篇删除。infoset_diary 新增 delete | 隐在系统分享面板选目标。Aire 共享篇删除须确认。DiaryStore 校验作者、ID、版本和来源，私密沿用原授权，迁入原件只读。列表随正本刷新，失败复查 | [软件 85 项 242–245、257](software-85.md) · LocalJournalTest、旧包和工具替身。OS 与游戏继续使用原 ID，待验视觉和真库 |
| CAL-005/016、TODO-002/013 | 日历、今天列表和两个任务入口，infoset_tasks / infoset_agenda 沿用原动作 | TaskEntity 在原时区计算区间，CalendarProjection 去重，编辑仍校验 owner 与权限。没有逐日副本。重开与完成随原任务刷新 | [项 246–247](software-85.md) · LifeDatesTest。跨入口、提醒待真机 |
| MEM-003/004/010/013/015/018/021/023 | 窗口与审阅手动或主线空闲触发。复核、归系、摘要沿用记忆和星系工具。最近天象限制显示范围 | AtomQueue 以窗口 ID 和锚点续读，核对来源与原句。MemoryConsolidationScheduler 按库串行，空闲只处理选中星，跳过受限与固定。保留已有结构提议、删除和合并边界，失败留状态 | [项 248–253](software-85.md) · IdleMemorySliceTest、MemoryOrganizationTest。合成 4000 颗轮换已测，真实模型用量、整理结果待验 |
| DADDY-018/019/020/022/036、CHAT-028/032 | 自主活动可选交给叙说，工具按 infoset_tool_directory 搜索、展开和执行。窗口提取优先会话模型 | AireNudgeRuntime 核对角色、主窗、活动权限和每日次数，ChatService 投递系统事件。执行仍须原工具授权，投递成功只记投递。目录按版本减少重复参数 | [项 254–255](software-85.md) · ToolDirectoryCacheTest。跨模式沿用活动记录和真实工具回执。心跳全链与缓存命中待验 |
| WEB-001 | 手机 Web 服务器与网页侧栏配对，显示前台应用和转发操作。仅设备本人开启，无 Agent 远程控制工具 | JWT、一次性码、前台租约。画面跟随本机角色与权限，原业务层处理写入。失焦暂停，退出、断线到期或结束后需重新配对。HTTP 限可信局域网 | [项 256](software-85.md) · ProjectionLeaseTest。OS 与游戏无需复制存储，弹窗在本机操作。浏览器联调待验 |
| DIARY-001/002/006/009/010/011/013 | 天幕、同日吊牌、眼睛、搜索和设置。infoset_diary 继续按页申请、处理和收回。倾斜开关由本人控制 | DiaryStore / LocalJournal 按角色、作者与版本复核。页 ID 和来源不变。设备变更、前台恢复、到期重新过滤，失败保持锁定 | [软件 84 项 230–234](software-84.md) · JournalMoveTest、LocalJournalTest，传感器和实际模型待验 |
| CAL-001–005/012/013/016/017 · TODO-001/004/010/011/013/015/016 | 周月预览与日程共用 CalendarProjection。infoset_agenda 的 color、set_notice、clear_notice 接受 task 或 event，complete、reopen 按日处理 event。任务生命周期走 infoset_tasks | AgendaActions、TaskRepository 和 RecoverySchedulerRepository 共用原表。工具默认当前角色，操作隐须 TASK_USER_MANAGE。原时区、类型、owner、ID 决定目标，日程删除需界面确认。Room 事务失败不改源，Flow 刷新，排程失败提示重试 | [软件 84 项 235–241](software-84.md) · LifeDatesTest、TaskLifecycleTest、HomeLifeRoomTest。Room 58 至 59 只加可空列。设备与多端刷新待验 |
| VAULT-004 / DIARY-011 / MIG-002 | 搬家中心按序号核对，旧日记只显示回执，申请与正文在日记里 | LocalJournal 同一 ID。JRN 按 Aire 私密迁入，HOF / INT 保留原分类。私密工具只处理 Aire 私密对象 | JournalMoveTest、PrivatePagesTest，旧库真机待验 |
| CAL-001 / CAL-005 / CAL-016 / TODO-001 | 合并展示两个作者的日程和待办，用原 owner 和 ID 操作 | CalendarProjection 只读，编辑仍经 saveEvent 和 TaskRepository，infoset_agenda 与 infoset_tasks 权限保持 | LifeDatesTest，真机动效待验 |
| VAULT-005～018 / MIG-001～005 | 本地读写、确认删除、分类，旧库一次性加密迁入，独立口令包 | LocalJournal / JournalMove / JournalPack；导入导出限定人手明确选择，模型无权批量搬运 | JournalMoveTest，真机迁入和换机待验 |
| DIARY-001～014 | 合页与 infoset_diary 共用 DiaryStore。list/read/inbox、append/edit、request/withdraw、deny/allow_hour/allow_always/revoke。私密新篇沿用 infoset_vault_append(kind=journal) 保护正文 | DiaryEntry 的 owner、visibility、UUID 与版本在当前角色目录核验。作者决策、到期撤销、权限事件、跨入口刷新。整屋仅共享文字，单独加密包保留四种日记和附件 | [软件 83](software-83.md) · LocalJournalTest、JournalMoveTest、HomeLifeRoomTest。模型真实使用及设备待验 |
| CAL-001～005 / 012～017 | infoset_agenda、infoset_tasks。改隐的日程须 TASK_USER_MANAGE，删除须确认 | Room 58、ObjectRef、RecoveryScheduler、Activity Journal、整屋/单域备份 | HomeLifeRoomTest，时区重启与恢复待验 |
| HOME-003～011 | 沿用 infoset_habitat_room，工作台、摆放、收纳、活动与任务 | 房间共用原数据和能力，保险箱仅开放管理 | 楼层恢复和视觉待验 |
| READ-020 | reading delete_annotation 限自己的批注，连同回复，要求确认 | ReadingRepository / DAO 事务 | 删除重复项及选区触摸待验 |
| MAIL-015/016、MIG-005 | 搬家中心与 historical_import_github、infoset_source_migration，类型发现、扫描、预检、导入回读和按操作号撤销 | 共用 HistoricalImportService、SourceMigrationRepository、Room 和消息回执。助手和绑定限定，执行时重验范围，拒绝版本变化。旧版、已打开或已修改内容受保护 | ce622ac8，MonthlyLetterGitHubTest、SourcePreflightTest，设备事务待验 |
| CHAT-024/028/032/034、RUN-020/021、DADDY-007/018/036 | 通知定位、目录缓存、授权、审批与插话。决定只归用户 | ChatService、RuntimeExecutionStore、ToolGrants、原会话与加密待发，按回合和调用认领。重验撤权，迟到结果仅审计，跨模式刷新同一分支 | ce622ac8、a87e0520，RuntimeToolDispatchTest、ChatRecoveryTest、ScopedGrantTest。进程强停及设备待验 |
| MEM-010/011/012/013、CHAT-029/037、NOW-010 | 做梦重试、原子打标、摘要阅读、单段恢复与状态历史 | 复用原子服务、记忆工具、上下文编排、消息、状态可见性和原审核流程。查看位置和审批动画不提供代用户操作 | a35376cc、a87e0520、612efa8f，[逐项核对](software-71-32-audit.md)，设备与跨模式待验 |
| MEM-002/003/009/010/019 | 记忆管理 → 窗口与审阅。目录 memory_atom_commit 的 commit / undo | 用户控制本地 WorkManager。工具检查执行、记忆写及提交时的归档读权限。AtomMergeService 使用原库、来源、版本、批次键与单一回执。跨模式观察原表 | [软件 63](software-63-complete.md) · Software63PolicyTest 和 MessageFtsManagerTest。设备回放待验 |
| MAIL-015/016 | GitHub 绑定选择清单，`historical_import_github` 的 discover、scan、import、verify、rollback | 与 ZIP 共用解析和 HistoricalImportService。按 actor、绑定、库、分支、版本、路径、blob、批次指纹复验。按来源、上海零点与内容散列查重，撤销只针对本次新增和仍可撤销的行 | 12a98b40。MonthlyLetterGitHubTest 与 MonthlyLetterTransactionTest。真实绑定、设备加密与 Room 待验 |
| CHAT-024/028/032、RUN-021 | 工具审批、定位、打断、消息待发与恢复 | 共用选中分支的会话、回合、调用与 part 身份。批准复用同一回合的投影，权限与原文可见性仍实时核对。审批动作不作为聊天消息。待发恢复后要本人点继续 | c3bbb7bf。ToolLifecycleTest、ApprovalContinuationTest、DeliveryRestartTest、PendingRequestsTest。Android 进程与跨模式待验 |
| NOW-012/027、CHAT-026 | 此刻分享至主叙说，引用点击回源 | 使用原动态 postId 和主会话，按发送时的权限临时投影。保留当前草稿，不代用户发送。已删或不可见时仅占位 | 4c3119b9。MomentShareTest，待真机跨页与撤权验证 |
| CHAT-028、DADDY-007/018/036 | 白名单按动作批准。本会话、始终允许、撤销及审计由用户操作 | ToolGrants 用助手、项目、记忆库、工具、动作与目标区分授权。目录委托同一目标审批。私密写入沿用独立规则 | Software63PolicyTest。真实授权和切换项目待验 |
| DADDY-009/012 | github_project_files 增加 create_branch、create_pr、merge_pr、delete_branch、undo_branch_step | 仓库绑定、能力检查和显式批准。提交流程复用 apply / rollback。校验版本与临时分支，回执存设备密文。撤销合并另开分支 | Software63PolicyTest。真实仓库联调待验 |
| MEM-011/012/013、NOW-011/012/020/023、SYS-048 | 窗口预算、助手设置、此刻状态和评论沿用现有业务。普通弹窗在软件模式统一切角 | ChatService、SettingsStore、SharedStateRepository、原动态 ID 和评论回调。助手默认预算可用原设置工具。单窗覆盖仅用户修改。其他模式共享数据、各自验收样式 | Software63PolicyTest、SoftwareMomentJourneyTest。键盘与实机交互待验 |
| VAULT-006/008/009/012/013/020、DADDY-018/036 | 叙说授权卡与星核权限页，共用 `infoset_tool_directory` 的 search、describe 和 execute。追加工具 `infoset_vault_append` 只接收 kind、use_authorized_record 和可选 requestId | DaddyHome 的全局追加与活动授权、独立私密模型、用户批准、Vault 短期凭证逐层检查。长期授权仅覆盖当前助手的 journal 且不引用记录。服务端保留加密记录，本机加密保存请求回执 | 软件63 [实现与复测](software-63-chat-vault.md)。VaultWriteEngineTest、ToolArgumentValidationTest、AgentLoopTest、VaultMessageBoundaryTest。真机回调与断网待验 |
| CHAT-001/004/024/027/037 | 叙说输入、排队、立即打断、回前台定位 | ConversationInbox、ChatService、AgentLoop 和 ConversationRepository 沿用原消息及分支 ID。打断以当前任务为准，迟到结果丢弃。OS 和软件共用。其他入口沿用同一会话，按各自界面补测 | ConversationInboxTest、ConversationMessagesTest、ChatTimelineJourneyTest。设备与跨模式切换待验 |
| DADDY-009/011/012/018/036；GitHub | `github_repository_bindings`；`github_project_files` branches/list/search/read/history/compare/duplicates/apply/rollback；绑定、分页、正文搜索、行范围、历史版本、树差异、原子 put/move/delete、受保护回滚 | GitHubHomeGateway → 已绑定仓库 Git commit/tree；TOOL_EXECUTE、仓库读写 capability、路径边界、apply/rollback 原确认；工具发现不授权 | 81da699e / 0fb9c2ed；GitHubSnapshotDiscoveryTest；本轮纯 Kotlin 6 项断言通过。树差异不等于文本 diff；超大二进制文件及外部账号枚举、部分旧版本恢复独立动作待补。 |
| MAIL-016/025；资料发现 | `discover_history_sources` contentQuery/branch/revision/path/blob/after；`github_project_files` search/read；`memory_import_github_archive`、`historical_import_github` scan/import | 已授权 binding，固定 revision，现有历史导入 adapter；任意目录，不写死新目录；结果带候选 Tool 与参数 | 90825739 / 0fb9c2ed；现有 MailboxDraftSourceDiscoveryTest；generic files 可查任意文本，跨领域内容识别仍由现有解析器/模型完成。 |
| MAIL-016/022/023/024/025/026/027 | `mailbox_draft` discover/import/bulk_import/list/read/create/update/archive/restore/send 等已有操作 + 分页、日期范围、批量归档/恢复 | MailboxDraftService → MailboxLetterDAO/Room；actor、归属、原确认策略，批次回执及回滚；MailboxSourceDescriptor 保留 externalId、repo、branch、路径、blob、revision、原始/导入时间、lastSyncedAt、sourceHistory | 90825739 / 8f935e24；MailboxSourceIdentityTest、MailboxDraftSourceParserTest、MailboxDraftServiceTest。唯一同 blob 的移动自动绑定；同内容独立副本不合并，歧义报冲突。跨仓库、同时移动并改写、所有 Domain 共享 Source Registry 待补。 |
| MAIL-002/003/004/006/007/008/010/011 | `mailbox_query` sent/inbox/upcoming/ready/opened/sent_upcoming/sent_ready/sent_opened、日期与 ID 搜索、已拆收信正文搜索；`mailbox_open_letter`、`mailbox_write_letter`、`mailbox_export_opened` | MailboxLetterDAO 真实封存状态、收寄身份，封存不查正文且不返回原写信时间；UI 同表观察；已寄正文不因来源重新导入而覆盖 | 8f935e24 / 0fb9c2ed；本轮 SQLite 合成查询 7 项断言通过，Room/设备仍待验证；已寄正文检索及全部历史信件格式迁移待补。 |
| TODO-002/003/004/005/006/007/010/013 | `infoset_tasks` list/read/create/edit/complete/reopen/archive/restore/delete + bulk complete/reopen/archive/restore/delete；支持子任务、计划和截止时间、历史 createdAt、稳定 ID | TaskRepository → TaskDAO → Room → TaskPage；默认仅当前 actor；管理隐的待办需单独 TASK_USER_MANAGE 授权，删除逐项确认；真实回读及审计 | 8f935e24；既有 TaskLifecycleTest/TaskListsTest 覆盖底层语义，新 Tool 执行链及跨模式刷新待设备验证；恢复归档、对象级批量管理及加密 owner-state receipt rollback 已补；提醒绑定与重复规则待补。 |
| DADDY-018/036 | `infoset_tool_directory` catalog/search/describe/execute | ChatToolFactory / ToolDirectoryTool / Runtime；目标 Tool 的原权限、approval、结果不改变；按需 Schema | 复用已有链与 ToolDirectoryToolTest；本轮多轮模型自动规划/中断恢复端到端待验。 |

## 2. 全域复审入口（继承原验收矩阵，逐 ID 核验尚未完成）
下表 Tool 名来自原工程验收表及现有入口；列出真实既有业务落点供继续逐项核对，非本轮完整执行证明。
| 功能域（完整 ID 见 CSV） | 既有 Tool / 业务操作 | 共享业务层/事实源与权限边界 | 本轮余项 |
|---|---|---|---|
| CHAT | archive_bulk_insert / archive_bulk_patch / archive_relocate / archive_batch_rollback / archive_purge / window_remove / window_timeline_visibility / conversation_read / conversation_message_manage | ChatService / ConversationSession / Archive Repository；assistant/window/message ID、原文与版本 | 分支/引用/附件的全部 UI 对应写操作和逐项设备验收 |
| MEM | memory_atom_find/read/write/revision/split/merge/batch/exchange/provenance；memory_segment / memory_regenerate_segment；memory_galaxy_manage/assign；memory_universe_proposals list/accept/reject/analyze；memory_graph_edge/projection | AtomicMemoryRepository / MemoryGalaxyService / UniverseAnalysisRunner / Room proposal persistence / graph；memoryId、atomId、galaxyId、proposalId、revision；分析器与 Worker 只生成 Proposal，Aire 仅聊天 Tool 可接受，CONFIRM 返回 needs_user | P5 已接 BIRTH/CAPTURE/FOLLOW_ATOM_ID 人工接受、dry-run 与 Proposal 生命周期；设备 D20/D21/T6 接入 Memory instrumentation，R3/R8/R9/F5 留本阶段后半验收 |
| MEM / SYS context | memory_recall / memory_recall_trace / memory_recall_settings / memory_vector_recall / infoset_context_workbench / configuration_transfer | Recall trace / Context Composer / Settings；授权范围、预算与 revision | 请求实际注入、重载及时生效 |
| NOW | `infoset_now_post` / `infoset_now_interact` / `infoset_now_manage` / `infoset_shared_state` / `historical_import` | DynamicPostRepository / DynamicPostDAO / Shared State Repository；actor、正文、评论、历史时间 | 自有动态已补 read/list/search 与原子 bulk archive/restore/delete；批量生命周期保存加密 before/after receipt，rollback 冲突检查后恢复帖子、对象与互动；历史导入/去重/导入批次 rollback 复用 HistoricalImportService；同 externalId 文件搬家或来源类型切换会迁移 canonical sourceRef，保留 locationHistory + sourceHistory；sourceType/sourceUri/repository/branch/contentHash/metadata 均为 provenance，迁移本身也纳入 import receipt rollback。 |
| HOME | infoset_favorites / infoset_habitat_room / infoset_habitat_maintenance / activity_journal | FavoriteRepository / Habitat / Activity Journal；当前 actor、ref 与 receipt | 全部物件/收藏/活动操作逐项回读 |
| CAL / TODO | `infoset_tasks`；`calendar_query/read/create/update/delete`；`infoset_recovery_schedule` | TaskRepository / TaskDAO / Room；Android CalendarContract；durable scheduler；时区、actor、checkpoint、系统日历权限 | 系统 Calendar Event 已补完整 CRUD；纪念日/纪事与 Reminder/Task 关联待审。 |
| READ | 书架、分类、书籍、批注、进度、导入、导出需逐项核对真实 Reading 业务 | 不将 SetMemoryLibrary 的记忆选择器或文档解析器视作阅读业务事实源 | 未验证完整 Reading Service 与 Tool，不声称补齐；保留 memory-library 冻结验收 |
| DADDY / workspace | project_context / workspace_list_files / workspace_search_files / workspace_inventory / workspace_read_file / workspace_write_file / workspace_edit_file / workspace_move_file / workspace_delete_file / workspace_text_batch / workspace_historical_import | ChatService.replaceProjectContext / WorkspaceRepository；工作区绑定、路径隔离、快照、回执 | 跨窗口项目和工作区全操作逐项验收 |
| RUN | `task_runtime_profile` read/set/export/import/restore/rollback；`model_routing` / `memory_stage_models` / `configuration_transfer` | Runtime / 模型候选池 / Provider 授权实时门；任务与 attempt/usage/cost；profile mutation receipt 绑定 history tail | 临时任务档位可按 receipt 恢复上一档并拒绝覆盖后续修改；完整多轮自治、权限变化与错误恢复端到端仍待验。 |
| SYS / XAPP | infoset_settings / domain_snapshot / domain_transfer / infoset_backup_scope / infoset_object_reference / infoset_cross_app_operation / infoset_navigation_path | Settings / Domain snapshots / ObjectRef / Recovery；安全字段与凭据隔离，事务回滚 | 所有可编辑 UI 安全字段、批次恢复与交叉引用核验 |
| VAULT-005～016 · 早 A | 本机 JRN / HOF / INT，沿用原 Tool 与 capability、按 actor 分隔，单条读、整理和删除，普通面只见安全结果 | DeviceJournal / LocalJournal，noBackupFilesDir 内逐条 AES-GCM，普通导出不带走，搬运包待 C | JVM 4 项；Keystore、跨用户、普通导出与撤权待 CI。下行 OAuth 是旧库历史，不作为日常依赖 |
| VAULT 历史 | infoset_vault_search/recall/read/append/organize/delete/sources | 原独立 OAuth scopes、opaque ref、记录级权限；不经普通导出泄露 | 保持既有独立授权；本轮不读取或操作真实私密数据 |
| DIARY / PHOTO / WAL / MUSIC / PHONE / HEALTH / DEVICE | 按 CSV 原 ID 继续核对 | 现有业务才补能力；Later 不提前开发 | 逐项源码和测试未完成 |
| FUT | 按最新产品裁决核实 Later；不提前实现 | OS/软件/Game 共用业务能力 | FUT-006 已有实际 Directory，旧 Later 标签需按最新裁决核对 |

## 3. 本轮证据
- 纯 Kotlin：从 GitHub 精确取 GitHubSnapshotDiscovery.kt（blob 7be76452ba900b87262eff7b0ebccbaf13b72d1d），校验 git hash-object，Kotlin 1.9 / JDK 21 编译运行，204 路径分页、空结果、唯一移动、相同内容歧义、内容变化、不变树 6 项全部通过。
- SQLite：复制当前 MailboxLetterDAO.queryActorMailboxStatus SQL，使用 8 封合成记录；身份隔离、封存投影、封存正文不参与搜索、已拆搜索、寄出身份、拆阅状态、日期与游标 7 项全部通过。此验证不是 Room/KSP 或 Android 设备测试。
- 基线 #757：android / memory instrumentation / mailbox / memory-library / github-mcp 成功；video-ui 失败，日志 adb pull 目标目录不存在。原分支由并行窗口处理。本轮未修改冻结测试、未发布 APK、未执行真实资料迁移。
- 本轮新增 JVM/设备测试源码需独立 CI 验证；完整业务链、模型多步规划和 UI 刷新不能以纯函数/SQL 验证替代。

## 4. 永久维护规则
每次新增、修改、移动、重构业务功能，在同一提交/PR 同步更新对应产品功能 ID 的矩阵记录：UI 入口、Tool 与 action、Service/Repository、事实源、actor/capability/approval、稳定 ID/来源、真实结果与错误、持久化/各模式刷新、测试文件及 run/commit。记录不适用的具体理由；未执行的标待验，缺失的标缺口。Tool Directory 按需发现，禁止重复实现业务或绕过敏感/不可逆确认。已授权可逆普通操作无需重新请求授权；现有高风险策略保持。来源路径是可变定位符，指纹不能单独替代对象身份。OS/软件/Game 共用业务层。

## 软件 77 · PR #109 共享能力复核

| 功能 | App 与工具 | 数据边界、刷新及验证 |
|---|---|---|
| MIG-003/004/005、MAIL-015 | 搬家中心、离线 ZIP、infoset_life_import 的发现、预检、续传和提交共享日期与章节解析。 | 仓库先核对读取权限，再按绑定、版本、路径及 blob 读取同目录清单。锁定日有冲突时取较晚值。核对失败不解锁。原始版本和回执保留。未分类改落点和删除只在用户界面开放，沿用来源库与 Room 流。LifeClassificationTest、LifeZipTest、ReadingRepositoryTest。 |
| READ-013/034/043 | 书架聚合及阅读设置复用 ReadingRepository 和既有书籍身份。 | 旧数据修复只处理已知目录及可读快照。彻底删除只在本人已移除列表确认，涉及其他读者保留。助手没有新增删除授权。系统与软件共用阅读数据库。 |
| CHAT-012/013/038 | 普通新分支与归档续聊延迟到首发，复用 ChatService、消息队列、分支元数据和窗口移除回执。 | 锚点保留原消息、分段及来源窗口。直接编辑后回复维持独立流程。OS 和软件均使用同一导航键，回收批次需本人确认。ConversationForkTest、ChatTimelineJourneyTest。 |
| MEM-003/013/016 | 手动通读使用 MEMORY_EXTRACT，无工具权限。memory_atom_commit 保留原有独立验证。 | 加密进度按助手、记忆库及窗口隔离，原文与角色复检，新增原子和归类进入同一次可撤销操作，沿用星系锁和手动移除规则。旧自动请求不再消费。WindowDigestTest 和批次撤销模拟器用例。 |
| MAIL-017/023、VAULT-008 | 信件回收站和令牌输入保留用户侧操作。 | 草稿删除核对作者。已投递记录保留，原文与未拆信权限不变。手机原生授权仍校验 PKCE、state、资源与范围，空白说明可截屏。VaultFormTest。 |

本轮跨模式核对重点为旧分支入口、可见位置、键盘草稿、记忆批次及授权回调。构建与测试证据见本提交所在 PR 的后续 ARM64 发布运行。真机和服务端验收独立记录。

## 软件 80 · 长期账本与天象台

| 功能 | 用户与 Aire | 共用事实源和权限 | 验证 |
| --- | --- | --- | --- |
| MEM-003/010/013/016 | 忆脉的记忆模型与同步接入、刷新或查看原文。目录 memory_ledger 分 status 和 refresh，首次连接由本人发起。 | AireLedger 通过 GitHubHomeGateway 锁定已绑定仓库、main 提交和指定路径。按记忆库做本地版本检查，MemoryRepository、原子和 MemoryGalaxyService 在同一 Room 事务写入。按内容标识保留未变原子，文件版本只作来源。工具按操作区分授权，检查执行、记忆读写及仓库读权限。只回传版本和计数。 | LedgerIndexTest、Software63PolicyTest、MemoryGalaxyServiceTest。离线与撤权时旧版本保留，设备授权待验。 |
| MEM-003/010 | 窗口提取与待判断保留独立证据。memory_atom_commit 不接受伪造的账本来源或时间。 | 本机按库核对，精确重复跳过，账本差异优先使用该窗口共用的 5% 复核名额。超额留在原聊天，不自动写入。批准后 AtomMergeService 复核账本和聊天来源，另存原话和日期。OS、软件和游戏读同一库。 | LedgerIndexTest、WindowDigestTest。跨模式与真机审阅待验。 |
| SYS-047、MEM-012 | 最近十次与收藏分开，天象台和已有抽奖入口共用 LifeRandomRepository。压缩光弧只改绘制。 | 首次进台与抽取时清理过期的未收藏快照。抽取和清理同一事务，回看不生成新记录。原版本、奖池成员及 infoset_add_prize 权限保持。 | LifeRandomRepositoryTest、DiskProjectionTest。设备上的视觉接缝与历史滚动待验。 |

测试入口和跨模式复测步骤随 [软件 80](software-80.md) 一起提交，运行证据见本分支的 Release InfoSET。

## 12 月 22 日晚 · 共读连载的章末与返回

READ-001、READ-016、READ-017、READ-024、READ-043。书架打开详情后，返回栈只保存章节 ID、系列 ID 和书架样式。退出正文时按当前书卡恢复，原封面章节已移除则寻找同系列的可见章节，整本已移除才回到书架。批注保留指定版本和原文锚点，普通阅读跟随当前版本。分页与滚读到章末显示下一章，最后一章可打开目录。

Aire 仍从目录查找并描述 `infoset_reading`，通过原作者权限执行 new_book、write_chapter、edit_chapter、reorder_chapters、remove_chapter、restore_chapter、remove_book、restore_book。ReadingRepository 的版本、作者和写后核验保持原样。ReadingDAO 在同一条查询内按系列取章节，优先使用成员顺序，兼容旧序号，排除共享已移除。书籍详情和正文订阅同一查询。正文按稳定 ID 订阅版本，原始快照与批注按版本读取。打开失败可返回。其他模式继续读同一仓库，无新增数据库、工具权限或迁移。

ReaderAnchorTest 覆盖换章、换封面和两组迁入系列，BookLiftTest 覆盖恢复后再次返回。ReadingRepositoryTest 在内存库中边读边写、改版、换序、移除、恢复。局部 JVM 13 项及临时 SQLite 39 项断言通过。Android 构建、Room 设备测试、vivo 分页和滚读返回手势待验。另行处理书卡信息、书名检索和工具端共享已移除清单。

## 12 月 22 日晚 · 共读书卡和检索

READ-001、READ-013、READ-037、READ-038、READ-043、READ-044。书架和搜索结果按非空系列 ID 合并。单篇与系列使用独立的显示标识，章节原 ID、标题和收藏不改。详情保留完整目录，匹配正文的行可按当前版本的段落和 UTF-16 偏移打开。平铺、列表、书脊及详情显示全书可见章节数和最新正文版本日期，按单个命中筛选也保留全书统计。多选移除按书卡展开并提示范围，已移除视图仍按单项还原。

ReadingRepository.search 使用现有 reading_series、reading_item 和源版本。新建、改名和改稿无需重建索引，搜索不写阅读进度。Aire 从工具目录查找、描述并执行 infoset_reading.search，应用原有工具权限，排除本人和共享已移除项。回执保留逐章 item_id，并附系列 ID、书名、版本、顺序和命中位置，供 list_sections 与 read_section 继续读。其他模式共用仓库，无新表或备份格式。

ReaderAnchorTest 覆盖两本旧系列、临时书、独立条目、同名 ID、改名和 Unicode 定位。局部 JVM 17 项及新统计查询的临时 SQLite 34 项断言通过。ReadingRepositoryTest 新增边写边搜和日期、章数验证，Android、Room 和 vivo 待验。

## 12 月 22 日晚 · 共读共享已移除

READ-012、READ-013、READ-037、READ-043。在书架的「视图与排序」打开「共享已移除」，按章显示书名。点选并恢复时默认只处理所选项。同一系列可以切换为整本恢复，确认前显示包含搜索结果之外的已移除章节数。永久删除仍只处理明确选中的条目。

Aire 通过工具目录搜索、描述并执行 `infoset_reading.list_shared_removed`，无需预知 ID。默认每页 30 项，按 next_offset 翻页。结果包含书名、章名、系列和条目 ID、顺序、版本、收藏、共享移除状态和本人创作标记。清单变动后从头查。原 list_removed 与 restore_to_shelf 仍处理本人书架。工具身份取自绑定，保留 TOOL_EXECUTE、原移除审批和写入审计。restore_chapter 和 restore_book 复核作者和来源，回执附原 ID、变动数量和共享状态。目录残缺时拒绝整本写入，缺少条目或来源时显示原因并回滚。

ShelfGallery 和 ReadingTool 通过 ReadingRepository 读写同一组 reading_group_membership，ReadingDAO 关联阅读条目、系列、顺序与来源。其他模式沿用原订阅和写入路径，不增加表、权限或备份项。ReadingShelfActionsTest、ReaderAnchorTest 覆盖分页、回执和恢复范围。ReadingRepositoryTest 增加临时两章书、单章与全书恢复、二次执行、收藏、换序、越权和错误回滚的 Room 用例。局部 JVM 23 项（Room 注解替身）与临时 SQLite 63 项共享清单和目录断言通过，另复跑 73 项统计与排序断言。Android 构建、Room 设备执行与 vivo 手势复验待确认。

## 12 月 22 日晚 · 共读长正文与版本读回

READ-018、READ-037、READ-043、READ-044。书架详情和阅读页的编辑器锁定打开草稿时的版本。Aire 通过工具目录查找、描述和执行 infoset_reading。new_book、write_chapter、edit_chapter 及界面保存都经 ReadingRepository 写到既有 source_document_version。非空正文使用严格 UTF-8 编码。沿用工具写章单次 200,000 个 UTF-16 代码单元的上限，超限、非法字符、错误类型、过期版本均返回原因。写入与重试核对持久化条目及正文，校验失败时事务回滚。工具身份、作者来源、TOOL_EXECUTE 与既有写审计保持原样。

新增只读 read_original。只接受书架 item_id 对应的 Markdown 或 TXT 版本。首段可省略 document_version，后续使用同版本和 next_offset，依次拼接 text。每次默认 4,096 个 UTF-16 代码单元，max_chars 可设 2 到 16,384。响应带总长度、原字节数及 SHA-256，分页避开代理对与 CRLF。读取不改阅读进度。目录、搜索、正文和 read_section 对创作章节保留原始字符，旧导入仍按既有方式处理文件说明。旧批注按引文核对换行和缩进造成的偏移，仅调整显示位置。OS、软件、游戏继续共用原条目和版本，无新增表或迁移。

ReadingTextTest 覆盖长度边界、Unicode、首尾空白、混合换行、重复标题、分页回执和旧批注。局部 JVM 共 30 项通过（Room 注解替身）。另用 2,500 组合成样本核对创作原文重组和旧导入输出，临时 SQLite 运行来源版本查询、重开及字节核对 50 项，全部通过。ReadingRepositoryTest 新增长文写入、重试、中途改稿后按原版本续读及错误回滚场景。Android 构建、Room 设备执行和 vivo 长章翻页待验。

## 12 月 22 日晚 · 叙说手动长度与自动压缩

MEM-011、MEM-012、MEM-013。工具间隙和一轮回复结束时，ChatService 优先使用当前窗口手动长度，其次使用助手手动长度。两处均为自动时，继续使用模型窗口比例和新增对话估算量。无限制模式停用自动压缩。请求、聊天用量显示和手动设置下的自动压缩阈值共用扣除回复预留的模型上限计算。若可用空间小于设定值，聊天用量同时显示两者。原有任务限额保留。

手动长度优先看最近检查点之后的本轮用量回执，缺少有效用量才估算新增对话。保留短对话防重复压缩、排队、工具审批、暂停和原文归档规则。各模式共用现有设置与对话数据，无新增工具、权限或迁移。HistoryPressureTest 覆盖 200K 设置下实际占用 100K、199999 和 200000，另测 128K 模型预留 8K、未知窗口、无回执、跟随助手和自动设置。

同时修复上轮构建报错。MEM-016 在缺少信息时明确要求列出现有星系，保留已有清单直接归类的路径。READ-044 将书架 Markdown 正文解析函数单独命名，避免与生活模块同包函数重名。局部 JVM 记忆和压缩 27 项、阅读 30 项（Room 注解替身）及 2500 组正文对照通过。Android 构建和 vivo 长聊实测待验。

## 12 月 22 日晚 · 双人日记按篇授权与收回

DIARY-007、DIARY-011。隐从日记的私密页点眼睛申请。Aire 在工具目录查找、描述并执行 infoset_diary。inbox 只列隐向 Aire 提交的待处理申请，最近申请在前。list 和 inbox 支持按日期或 segmentId 筛选，返回 items、total、offset、has_more，有下一页时提供 next_offset。每页 24 项，处理申请后重新从头查询。私密页的正文、标题、标签、附件和来源均不进入这些回执。

以 segmentId 和 version 执行 allow_hour 或 revoke。DiaryStore 和 LocalJournal 核对当前助手的日记、作者、私密范围和版本。权限事件落盘后读回核对。版本过期时返回 STALE_VERSION，先用 access 读取该篇当前状态再决定。access 不取正文，yin_readable 和 aire_readable 分别表示双方对该篇的阅读权限，原 readable 仍指 Aire。授权一小时从授权事件计时，到期即锁。仅逐篇收回本人分享且参数完整时免除通用 revoke 二次弹窗，不新增常驻授权。工具执行、活动账本、开放所需的私库能力、作者决定和删除确认保留。私密 read 仍走受保护阅读通道。

日记页在收到变更或回前台时保留所选篇，先锁住他人私密正文再读取。OS、软件与游戏沿用同一正本和事件，无新表或迁移。局部 JVM 41 项通过，含同日两篇、25 份申请分页、已有请求编号漏传 kind、授权整点到期、旧版本收回失败、重新打开与检索。工具目录测试使用本地 Android、Room 和系统服务替身。DiaryToolAccessTest 已接入迁移回归脚本，用随机测试角色、内存 Room 和临时页核对申请提示、工具查找、授权后重开、收回后重开与普通表隔离。Android 模拟器和 vivo 真机待验，未操作真实测试页。

## 12 月 22 日晚 · 正式待办与私密意图

TODO-004、TODO-013、VAULT-005、VAULT-007、VAULT-009。待办页显示归属、状态和已完成子项数。TaskRepository 和 Room 保存正式事项及完成状态。页面与 infoset_tasks 使用同一份进度算法，先按本人完整层级统计未归档且未删除的末级子项，再筛选、搜索或分页。原 status 保留，另返回 executionState、completedSteps 和 totalSteps。无子项时按事项本身计数。

Aire 在工具目录依次 search、describe、execute 调用 infoset_vault_intent。以私库搜索或写入返回的 intent ref 执行 status，取得当前 version。link 另带本人已有的正式 taskId，变更均须带版本。关联只写入加密 INT，校验作者、记录类型、来源、任务创建时间和重复任务所属期次。handoff 只供短期接续。complete 和 reopen 复核所选行并沿用正式待办的父子联动，status 重新读取正式进度。unlink 保留两边原件，改绑前先解除旧关联。删除、归档、找不到原件和重复期次变更分别返回受限状态，旧版本、跨作者和越权操作拒绝执行。

工具执行、活动账本和私库读取均须有效，关联和解除另需整理权限。沿用既有授权和审计规则。私密操作不接收标题、说明、正文或代理作者。仅经字段校验的引用、版本、任务标识、状态和进度可进入下一步实时请求。普通记录、导出及工具详情隐藏关联与私密内容。OS、软件和游戏共用 Room 观察结果与私库变更通知，无新表或迁移。

TODO-002、CAL-005。明确安排在截止日之后的计划日也进入当天列表和日历。保留原截止日，间隔日期不补排，提前完成会取消后面的投影。

本地 JVM 39 项及使用 Android、Room 和系统服务替身的工具与协议测试 21 项通过。IntentTaskRoomTest 已接入迁移回归脚本，以临时角色和内存库验证最简和完整创建、关联、手动完成部分子项、反向读取、解除、撤权与私密隔离。AgentLoopTest、VaultMessageBoundaryTest 增补实时回执与导出边界用例。完整 Android 构建、模拟器及 vivo 真机待验。私密意图的全量管理和转正式任务留在下一项。

## 12 月 22 日晚 · 私密待办管理与转正式任务

TODO-010、TODO-013、TODO-014、VAULT-005、VAULT-006、VAULT-007、VAULT-009、VAULT-015。隐在待办页查看、编辑、完成或重开正式任务。Aire 用工具目录 search、describe、execute 调用 infoset_vault_intent。创建仍走 infoset_vault_append，kind 为 intent，同一请求沿用 requestId。新旧记录沿用加密 INT 原有 UUID，旧记录未设置计划时默认 PENDING、NORMAL、MANUAL。日记和交接不进入列表。旧记录导入时忽略外部提供的本机关联、计划、撤销记录和临时预约，重复导入保留已整理的本机版本。

list 默认含归档，按稳定 ref 排序，每页最多 20 条，下一页以 next 传给 after。支持按状态、优先级、触发条件、截止时间、object_ref、是否关联、归档及重复筛选。wakeAt 传唤醒时刻，返回下次唤醒及已到触发时刻的未完意图，跳过归档、失效关联和未完成的转换。对象变化用 OBJECT_CHANGED 和 object_ref 定位。此处提供筛选能力，调度仍由现有唤醒系统负责。

status 分开返回 intentState 和正式 state。update 支持 PENDING、IN_PROGRESS、DONE、DISMISSED、SUPERSEDED，优先级 LOW、NORMAL、HIGH、URGENT。时间用毫秒，0 清空，object_ref 用现有应用、类型、对象编号组成的稳定键，空字符串清空。关联后完成和重开通过正式任务执行，解除时保留当时进度状态。archive、restore 只整理私密记录。deduplicate 需明确 keepRef，本机比对正文相同后才把重复项标为已取代。batch 每次最多 20 项，传各自的 ref 和 version 进行修改、归档、恢复或撤销，逐项读回并返回结果。过期项返回 STALE_VERSION，重试相同变更读回原回执。

promote 只接收另写的公开标题。先在加密 INT 内保留随机任务编号，再通过 TaskRepository 写入本人正式任务并读回核对，最后确认关联。中断时可用原版本续办。undo 按版本撤销最近一次私库修改，撤销转换只归档未改动、无子项的正式任务。已编辑时返回 CONFLICT，显式 unlink 可保留公开工作。恢复和撤销沿用单次审批，批量操作同样检查。查询需工具执行、活动账本和私库读取，写入私密计划另需整理授权。普通聊天、导出和审计不记录意图内容。只有逐字段校验过的控制数据进入下一步实时请求。

infoset_tasks.create 沿用只填标题即可创建的入口，可提供 requestId 或 taskId 防止重试重复。按作者核对标题、计划、到期、提醒和子任务关系，冲突返回 REQUEST_CONFLICT 和可核查的编号，错误时间和提醒等给出字段。正式任务读回带自身 object_ref。各模式沿用 Room 观察和 DeviceJournal 通知，无新表或迁移。

本地 JVM 49 项和使用 Android、Room、系统服务替身的工具与协议检查 25 项通过。IntentTaskLifecycleTest 覆盖 43 条记录跨页、五态、触发时刻、去重、批次部分过期、四次并发转任务、提交前后中断与撤销。VaultIntentToolLifecycleTest 核对列表和批次回执，拒绝夹带正文、错序、错误游标与回显标题。IntentTaskRoomTest 通过工具目录验证读回、审批、重试和私密隔离。Android 构建、真实 Room 和 vivo 设备仍待验。

## 12 月 22 日晚追加 · 长按管理上下文编排预设

MEM-011、DADDY-036。上下文编排页短按切换预设，长按打开重命名、导出 Markdown、删除菜单。基础「当前配置」保留。按稳定 preset_id 定位，长按不改变选中项。重命名和删除只提交目标预设，其他插槽的未保存修改留在草稿。确认删除当前预设后回到基础配置，历史可恢复。保存时配置版本不符会拒绝操作。

导出在选择位置前固定所按预设的内容。系统文件选择器创建 UTF-8 的 .md 文件，包含预设名称、编号、插槽顺序、开关、预算、单项上限、作用范围和插槽编号。处理 Markdown 表格转义和特殊文件名。保留失效插槽的引用，不写入共享提示词正文、聊天、记忆、运行时内容或历史。取消选择不写文件，写入失败显示提示。

Aire 在目录 search、describe、execute 调用 infoset_context_workbench，先 list 取编号和 version。rename_preset 和 delete_preset 复用 SettingsStore、ContextConfiguration 版本与历史，需 CONTEXT_TUNE、SETTINGS_WRITE，删除另需确认。export_preset_md 需调节权限和确认，返回同一份 Markdown 与建议文件名。另存时使用当前预览中的开关、顺序、预算与作用范围。各模式共用设置观察和下一轮编排，无新增数据表或迁移。

本地 ContextSlotsTest 13 项及工具目录联测 3 项通过，后者以设置存储和权限替身验证写后读回、旧版本拒绝、权限、导出和另存。ContextPresetGestureTest 已接入模拟器回归，覆盖同名、短按、长按、空白名称、取消与确认删除。Android 系统选址、手势和 vivo 设备待验。

## 12 月 22 日晚 · 共享日记回收与恢复

DIARY-005、DIARY-007、DIARY-008、DIARY-010、DIARY-012、DIARY-013、DIARY-014。隐在自己的共享页菜单点删除，确认后可在 8 秒内撤销，也可从「日记设置 → 回收站」按原日期、正文预览、附件数和移入时间选中一篇，确认恢复并回到原页。无定时清理。私密页仍沿用已有删除规则，确认文案说明后果。迁入的私密原件及旧库数据保持原样。

Aire 通过目录 search、describe、execute 调用 infoset_diary。要求 TOOL_EXECUTE 与 ACTIVITY_JOURNAL_WRITE。delete 传自己共享页的 segmentId 和 version，返回 trashed、该次 receipt、删除时间、新版本及 can_restore。trash 只查本人删除回执，支持 day、segmentId 和 offset，每页 24 条，按 next_offset 续查。restore 传同次回执的 segmentId、version、receipt，返回 restored 和恢复时间。回执不含正文、标签或附件名。删除和恢复逐次确认，缺少回执在确认前返回 INVALID_ARGUMENT。版本冲突为 STALE_VERSION，旧回执为 RECEIPT_MISMATCH。恢复冲突从 trash 重查。相同请求在对应状态下重试读回同一回执。

隐和 Aire 共用 DiaryStore、LocalJournal 及原编号的加密 JRN。保留作者、原日期、创建与编辑时间、来源、标签、正文和附件。每次删除分配独立回执，恢复核对作者、共享范围、删除版本与回执。已回收页使用 diarySchema 3，旧读取器会拒绝。双方时间线、搜索、权限查询、直接读取和编辑均排除回收页，跨应用引用解析返回 DELETED。DeviceJournal 变更通知刷新界面，各模式复用同一数据源。

普通 Room 备份只保留可见的共享正文。删除前核对已有副本，写入加密状态后撤回普通副本并读回确认。恢复时按原编号重建。若两次写入之间中断，重新打开日记会根据加密记录核对副本。日记包和整库加密包包含回收状态，导入后仍在回收站。数据库结构不变。

LocalJournalTest 覆盖两位作者隔离、重启重试、过期版本、旧回执、分页、附件及加密迁移。DiaryToolAccessTest 通过工具目录和授权层验证逐次确认、缺参拦截、冲突保护、普通副本修复及双方恢复，沿用迁移回归脚本。Android 真机、Room 与 vivo 上的撤销、回收站返回和恢复定位待验。

## 12 月 22 日晚 · CHAT-046 叙说 Intelligent UI

Aire 可在正常回复中选择原生界面，多处穿插正文并按行显示。具备工具能力的模型通过目录 search、describe、execute 按需读取 infoset_ui_guide。该工具只返回协议说明，不访问用户数据或设备。纯文本模型按请求选择短提示或组件说明。详细协议、参考版本及许可见[消息生成链路](../references/chat-generation-pipeline.md#chat-046--叙说中的原生交互界面)。

叙说气泡内的滑块、开关、表格、图形、计算、绘画和本地按钮操作共用 UiSurface、UiDraft 和 ChatService.interact。本地状态写回原会话中选中的 UIMessage，只进入对应消息的持久化及备份。所有模式沿用同一条聊天链路，接入其他宿主时传递原窗口与节点，保留分支和 partId。收到过期修改、删除或来源冲突时拒绝覆盖。关闭界面不会向模型另发消息。

只有 event 按钮经用户核对并确认才把 send 字段交给现有发件队列，取消不发送。Aire 的回复可继续文字说明，也可携带令牌向原面板请求更新已声明的 receive 变量。回写跟随所选回复，换分支时重新计算。恢复手段是控件复位、画板撤销、重新选择原应答或重新生成。已发送的消息依照正常消息生命周期处理。

开发验证使用合成数据。本地运行 IntelligentUiTest、InlineUiStreamTest 和旧消息兼容用例共 11 项，通过流式文字和多界面、带状态的函数图、即时计算、SVG 电路与动画时间采样、交互小游戏、笔迹、控件联动、字段回传、分支恢复和异常输入。另 23 项目录及授权回归通过，包含协议发现与按需展开。使用仓库的 Responses、Chat Completions 解码器及消息片段实现，宿主消息、会话和 Android 服务有本地替身。InlineAnswerTest 已接入模拟器脚本。真实 Android 触摸和渲染、整屋备份迁移、vivo 与线上模型及子代理的端到端交付待验。

## 12 月 22 日晚 · 此刻的伴侣状态提醒

NOW-002、004、006、009、010 和 MEM-011。隐在“此刻”顶部保存心情或此刻，沿用默认可见和进入上下文的设置。在自己的状态历史里可查看待送达、已送达或已失效。Aire 仍用原来的 read、history、set、end、delete_history 管理自己，隐从此刻和叙说顶部查看允许展示的 Aire 状态。

本轮接入事件收件箱的心情、此刻两类来源。Room 59 升 60，SharedStateDAO 将同次编辑和收件记录一起提交。状态 UUID 对应唯一事件和对象引用，收件表只存引用、接收者、次数和回执。发布时按有效的当前助手绑定，同类两分钟内连续修改只送最新值和累计次数。旧版数据只在升级后首次合法读取仍有效的值时绑定，历史不补发。结束、撤回权限、到期和删除会阻止继续提供。切换助手不会转交已绑定的记录。

ChatRequestFactory 每次模型请求重读。在用户消息之前投递低权限、无缓存的结构化数据。请求失败、上下文关闭、超预算丢弃或未提交时保留重试机会。成功响应进入 DELIVERED，运行时提交成功后以消息 ID 确认 ACKNOWLEDGED。旧批次不能确认新值。历史和压缩投影清除旧读取结果，原始对话不改。普通状态更新不单独启动模型。

目录 search 伴侣心情，describe infoset_shared_state，execute 只传 action=read_partner。沿用 TOOL_EXECUTE，额外参数返回 INVALID_ARGUMENT。每次只读取绑定伴侣当前有效且同时允许伴侣可见和进入上下文的值，返回原文、发布时间、持续时间及实际到期时间，无可见值返回空数组。OS、软件及游戏的共用聊天路径复用同一仓库与请求构造器。其他生活事件和跨应用收件设置另项接入。

SharedStateDAOTest 已加入模拟器回归清单。开发机使用 Kotlin 与 SQLite 运行生产查询、状态仓库、目录和工具校验，另以请求编排及提供方投影检查提醒顺序、权限、预算和旧结果清理，合计 18 项通过。宿主使用 Android 接口替身，Room 真机升级、重启、端到端回复与 vivo 验收待验。

## 12 月 22 日晚 · 叙说多选导出与整条复制

CHAT-005、010、037。多选确认后，在导出页选择 Markdown 或图像，可以保存文件，也可以直接复制。Markdown 复制保留消息正文、原段落和代码块，不带对话标题、角色时间和附件编码。图像复制用 FileProvider 提供 PNG 内容 URI。保存仍走系统另存为。思维过程、工具调用各自开关，默认均关，图像可另选是否展开思维。空内容和复制失败保留选择。

ChatList 按时间线顺序选取当前版本。自动分泡只影响显示，主动分隔符按原解析器处理。ChatExportContent 对两种操作和两种格式共用 forOrdinaryExport、生命周期、气泡隐藏和工具筛选。私库和未来信只保留安全回执。选中工具时仍遵守思维开关。此操作不修改消息、版本、模型上下文、权限和跨窗口来源。

OS、软件及游戏共用叙说的选择页。剪贴板由用户点按触发，Aire 既有 clipboard_tool 仍只按显式授权读写文本，目录 search、describe、execute 权限和审批不变。本项不为模型开放读取选择、复制图像或外发的权限。

开发机通过 7 项 Kotlin 测试，含分泡、选项组合、私密回执、跨窗口顺序和附件。ChatExportSheetTest 已登记到模拟器脚本，检查复制按钮、剪贴板文本和 PNG 内容 URI。Android 构建、设备粘贴及 vivo 验收待验。

## 12 月 22 日晚 · 叙说长按气泡边角

CHAT-010、042、044。软件叙说长按消息时，预览和原气泡使用同一份形状、布局方向与密度。头像旁的 6 dp 尾角保留，其余圆角跟随按压及松手动画。轮廓按整泡的绘制区域生成，再裁到实际可见范围，避开头像留白。长文从屏幕边缘截断时不在截面补圆角，无框文本、表格和代码块保持无框。普通与液态玻璃材质共用这条路径。菜单打开后，消息尺寸变化可以更新预览，手指选中的动作仍沿用打开时的位置和身份。

只改显示层。OS 与游戏沿用共用气泡绘制，未接入软件长按菜单的页面无需修改。消息来源、手势选择、持久化、Aire 工具目录、权限与审批均沿用原路径，按住或松手不额外调用模型。开发机用 Compose Desktop 对照 3 种密度、双方角色、双向布局、按下、松手、超长裁切及无框内容，48 组通过。OrbitBubbleOutlineTest 已加入模拟器回归。Android 与 vivo 上的实际触控、壁纸和玻璃材质待验。

同轮处理 [构建 51078245591](https://github.com/krodon998/InfoSET/actions/runs/51078245591) 的 BackupManagerTest 编译错误。恢复带 ExportOptions 的四参数 Markdown 保存入口。保存与复制均在输出前执行一次共用的可见性和隐私过滤。备份测试同时验证工具调用开关两种状态，私库与未来信正文不进入导出文件。开发机使用 Android 接口替身运行实际 Kotlin 写入逻辑及导出回归共 9 项通过，完整数据库与 Web 备份测试待 Android 验证。

## 12 月 22 日晚 · 叙说备用模型提示

CHAT-033，P266。叙说时间线收到切换提示时，28 dp 加载图标和两行状态按内容宽度一起居中，间隔 8 dp。文字换行后，图标对齐整个文字块的垂直中心。重试提示复用此行。普通等待回复的头像、三点动画和首段到达后的状态清除沿用原逻辑。

共用 ChatList 的页面同步生效。ChatService 仍从实际选中的服务商和模型生成状态。本项只改显示，不改候选顺序、会话数据、Aire 工具目录或审批权限。无需新增工具或跨模式同步。

Compose Desktop 已通过 48 组布局对比，覆盖明暗、双向布局、三组屏宽与字号及双行、长名称、重试、无文字四种状态。ChatProcessingIndicatorTest 在桌面通过并已登记模拟器回归，Android 构建和 vivo 双账号实际切换待验。

## 12 月 22 日晚 · 叙说长回复分泡与透明底

CHAT-005、029、042。界面偏好选「前端自动」时，顶层自然段持续分到末尾。取消后半短段打包及第 12 泡吸收余文的旧规则。即使中间没有空行，顶层代码围栏也和引言、下文分开。嵌在列表或引用中的示例跟随外层结构。软件模式只有独立代码块或表格使用自身边框，混排正文按气泡设置显示底色。关闭、Aire 主动及其段数选项保持原有语义。

原始消息、部件 ID、窗口与文字偏移沿用同一数据源。按旧版合并范围隐藏过的气泡，核对原消息、部件、首尾和内容校验值后，子段沿用原来的恢复键。连续隐藏范围只显示一次恢复入口。多选导出与界面共用这一判断。无需改写历史记录或跨模式迁移。OS、软件和游戏共用派生分段。未新增 Aire 工具，模型请求、分段指令、权限与审批不变。

开发机用 Kotlin 运行分泡、隐藏与导出测试 35 项通过，消息宿主使用替身。按反馈长文重建的样例在两种换行下均从 12 段变为 44 段，逐段核对复制目标、引用、隐藏和旧范围恢复，5,000 个流式前缀的已完成段保持稳定。Android 与 vivo 长消息滚动、玻璃底色和触控待验。

## 12 月 22 日晚 · 搜索消息、收藏、长文与译文

CHAT-002、010、042。搜索的全文、日期和附件等分类长按可复制、收藏或多选，普通点击仍定位历史原文。按窗口、节点和消息版本回查正文，重复命中的附件合并，整条隐藏、已删或失效版本无法复制、收藏。批量复制按结果顺序排，沿用聊天导出的隐藏气泡与工具过滤。一个节点保留一条收藏，多版同时入选时收藏列表顺序里的第一版并提示。收藏和待办共用 SwipeActionRow，手指向左滑出右侧动作，再点击复制或取消收藏，撤销恢复同一引用。

收藏由 ConversationRepository 定位、FavoriteRepository 和原 favorites 表保存、ChatService 刷新已载入的窗口。NodeFavoriteRef 的可选 messageId 固定版本，旧引用沿用当前版本。OS、软件和游戏共用数据，不增加数据库表。Aire 的 infoset_favorites 支持在 add 指定同节点的可见版本，list 和 search 返回固定版本，import 复核版本归属。继续核对当前助手、TOOL_EXECUTE、ARCHIVE_READ、FAVORITES_WRITE，保留删除、导入和回退的审批与加密回执。剪贴板、滑动、多选、正文折叠和切换译文都是本地展示操作，未新增设备权限。

正文和代码超过 10 行或 480 个字符默认折叠，显示设置用新键 collapseLongText，旧版曾序列化的关闭值不再沿用。图片导出强制完整渲染。译文按钮仅替换当前消息的正文，保留附件、工具和原消息身份。隐藏任一段时停用全文译文，以免越过隐藏范围。

开发机 Kotlin 44 项通过，含 MessageHitActionsTest、Release32UiTest、历史引用兼容和可见范围。Compose Desktop 的 MessageInteractionTest 4 项通过，使用替代的 Android 宿主、图标与主题。SQLite 样例核对跨窗隔离、取消收藏、撤销及原消息保留。Android 构建、真机长按动画、译文流式切换和工具往返仍待验。

## 12 月 23 日 · 上下文编排卡片拖动排序

MEM-011。设置里的「上下文编排」和「所有窗口」共用长按拖动手势。拖动时只预览，松手按插槽 ID 写入当前草稿的基础顺序或所选预设的顺序覆盖。用户保存时经 SettingVM 校验配置版本，由 SettingsStore 保存 ContextConfiguration，记录 user、context_workbench、预设 ID 和历史。写入冲突提示用户核对，恢复上一版仍走同一份历史。

Aire 通过工具目录查找并查看 infoset_context_workbench。已有 list、update（slot_id 与 order）调整基础配置，保留 CONTEXT_TUNE、SETTINGS_WRITE、锁定检查、操作者与来源记录。update 不改当前预设覆盖，也不操作界面草稿。预设导出、删除和导入沿用原审批。OS、软件和游戏继续共享已保存配置，下一轮读取。

[试玩 403–408](software-1230.md)。ContextSlotOrderTest 核对落点、预设隔离及回滚，ContextSlotDragTest 核对点击、撤销和边缘滚动。预设覆盖的单独工具编辑与跨模式设备验收仍待核对。

## 12 月 23 日 · 叙说译文切换图标

CHAT-047。气泡旁的翻译图标和回转箭头只切换本机已有译文的显示。保留消息 ID、可用状态、等待时的禁用行为和读屏动作名。切换不请求模型、不修改原文或历史、不触发工具。语言选择和翻译请求仍由原入口处理，OS、软件与游戏沿用共享控件及各自布局。

[试玩 409–412](software-1231.md)。MessageInteractionTest 检查无文字按钮、原位返回、双侧窄屏及大字号等待状态，ReaderOrbitTest 检查译文续传和消息版本。普通与减弱动效下各 4 项桌面测试通过，Android 与真机另验。

## 12 月 23 日 · 日记内页时间线

DIARY-001、DIARY-002、DIARY-009。软件日记从拉链进入任一作者，最新一篇靠下，点日期定位到该作者当天最后一篇。仅在内页重排 DiaryStore.pages 返回的可见记录，按日期、创建时间和稳定 ID 定位。搜索保留原顺序。界面滚动不写回日记。

Aire 的 infoset_diary 和各模式继续读取同一批原件，沿用作者、来源、开放审批、私密封存与错误处理。没有新增工具或存储。查看卡片不改变授权。其他模式无需迁移。

[试玩 413–418](software-1232.md)。DiaryGestureTest、DiaryLeavesTest 和桌面补测覆盖时间顺序、点选、延迟加载、换焦点、重开及私密遮挡，Android 和真机待验。

## 12 月 23 日 · 记忆处理与原文定位

MEM-003、MEM-004、MEM-009、MEM-010、MEM-013、MEM-015、MEM-018、MEM-023。记忆设置中的选中整理、归类漂流星和统合整理从 AssistantDetailVM 经 MemoryConsolidationScheduler 传递发起助手 ID。MemoryConsolidator 用该助手选择模型、背景、缓存、用量、星系工具、主动整理与后续决策。记忆库仍用同一组原子、来源与版本。关停或切库时不借用同库其他助手。

Aire 查看 memory_regenerate_segment 后按来源 ID 和文件版本重写片段，保留 TOOL_EXECUTE、MEMORY_READ、MEMORY_WRITE 和指定模型时的 MODEL_SWITCH。命名与重写由 MemoryStageReader 校验来源和助手，跨库、专属、已归档、已删除或变动时停止使用旧结果。星系命名失败沿用本地候选，片段写入保留原回执与撤销。memory_dream_tidy、memory_galaxy_assign 保留本轮选择和独立删除开关，固定项、原文与审批规则不变。OS、软件和游戏共用业务层，无新增存储或全局授权。

[试玩 419–425](software-1233.md)。AtomEvidenceTest、MemoryPromptTest、MemoryDecisionPolicyTest 和 MemoryConsolidationSchedulerTest 覆盖提取、分批与权限范围。本地模拟另验两条模型路径。线上模型、设备与 GitHub 跨端待验。

## 12 月 23 日 · 自主唤醒与行动

DADDY-014/018/019/020/021/022/036、CHAT-028、MEM-009。栖所和设置进入同一自主活动页。定时心跳和轻拍沿用 AireNudgeRuntime、主线 Notice 与 WakeSession。每轮把活动类型、助手和窗口与目录取交集。查找和描述不授予权限。按主线的会话配置核对 MCP，派发时复查所选助手、服务与工具，保留原有审批和停用逻辑。

叙说可留言。此刻、双人日记、信箱、小说、奖池、游戏、GitHub、日历、待办、收藏室与记忆沿用各自的工具和业务库。整理可用 memory_recall、memory_atom_commit、memory_segment 与 memory_regenerate_segment 核对来源、操作编号及版本。私密内容仍在专用通道。OS、软件和游戏继续观察同一业务对象，无数据库迁移。Activity Journal 用原活动 ID 计数，另记每次工具返回，分开记录失败、部分未完成、步数耗尽和手动打断。

[试玩 426–433](software-1234.md)。AireNudgeRuntimeTest、WakeBudgetTest、ToolDirectoryToolTest、ConversationConfigTest 覆盖路由、权限与回执。本地模拟核对 12 步与 10 次调用、撤权、取消和审批接续。真机定时调度、外部服务和跨模式刷新待验。

## 1240 · 信件引用、自主活动与记忆证据

- CHAT / MAIL 沿用叙说对象引用和原信定位，UI 与模型都保留稳定 ID；原读信路径决定权限，打开引用不写入信件、不自动拆封。MomentShareTest、DeliveryJournalTest、ChatInputStateTest；设备待验。
- DADDY-018/019/020/021/022/036、CHAT-028、MEM-009：WakePlan 与 HeartbeatAgenda 修复既有游戏类别和独立只读方向，九种议程动作与真实实现对齐。沿用原发起人、能力、授权、回执、预算、调度及跨模式仓库；无新增权限或外部执行。WakeBudgetTest、AireNudgeRuntimeTest。
- MEM：SegmentEvidenceVersions 服从原子范围和版本，旧片段失效不修改原文；重写沿用原版本校验，显式读取保留原授权。SegmentEvidenceVersionsTest、MessageFtsManagerTest。完整 CI 与真机待验。

### 1241 · 连续性、证据与共享服务（源码待 CI）

- CHAT-027/034：压缩走 ChatService → ChatRequestFactory → RuntimeModelExecutor（保留授权模型池），后台与交互槽分开，前缀版本/权限与持久化 checkpoint 为事实；现有手动压缩仍同一服务，无新增主动权限。HistoryPressureTest、ConversationSessionTest、ModelRoutingEngineAcceptanceTest。
- MEM-003/009/010/011/012/019：多证据使用 AtomicMemoryRepository，移动由 MemoryGalaxyService 原事务及 ReviewChange 撤回共享；原文读取仅 memory_recall 指定可见来源/版本，原子原档不替换；账本写入前复核实际归属和事实。Room 数据与跨模式刷新不另造库。MemoryGalaxyServiceTest、MemoryUniverseP6Test、MessageFtsManagerTest、RecallIntentTest、ArchivePreviewBudgetTest。
- DADDY-018/019/020/021/022/036：WakeSession 与 AireNudgeRuntime 共用既有活动日志和预算配置，独立机会计数不替换记录作者或真实工具回执；保留原有工具发现、许可、审批、失败及隐私边界。WakeBudgetTest。
- MEM-014/017、SET：银河标题重命名走现有 MemoryGalaxyService.rename，已有模型工具与人工界面共用稳定 ID 和版本，未增加扩权入口；星图浏览不触发整理。GalaxyRecordTest、SettingCatalogTest、GlassMotionTest。其余独立秘书/预算/全量回归未完成，见 1241 发行稿。
