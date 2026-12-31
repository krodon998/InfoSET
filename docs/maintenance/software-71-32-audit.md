# 软件 71 · 第 32 份反馈逐项核对

2026-12-16 · [PR #109](https://github.com/krodon998/InfoSET/pull/109) 接续 [#108](https://github.com/krodon998/InfoSET/pull/108)。本次对照 218 个 Word 段落位置（含空行）与 15 张插图。段号从 0 起，图号按文档嵌入顺序。保留原 [63 项试玩编号](software-71-rc31-feedback.md)，下表按新反馈合并相同场景。数字是离线回归记录。整包、模拟器、签名和真机各看实际结果。

## 对照表

| 文档位置 | 行为及改动 | 证据和仍需观察的地方 |
| --- | --- | --- |
| 1–6、189–190，图 1 | 此刻详情从浮栏下方滚过，末项留足空间。写一条接管画面和手势。分享回主叙说，保留草稿与引用，不代发。回复只指向原评论。 | MomentShareNavigation、MomentShareTest、SoftwareMomentJourneyTest。桌面 36 个检查点。真机复测键盘和附件返回。 |
| 9 | 发送按 partId 接续输入位置，首段飞向气泡。回复由三点接第一段，后续段错开进入。流式增长、排队、编辑和历史重入不重播。 | BubbleMotion、BubbleMotionTest。真机看长回复和连续短句。 |
| 12–14、114，图 2 | 设置 → Aire 与智能 → 记忆设置，八个一级分组。补全召回同义检索。中文资源搜“召回”得到 11 项，组入口排首位，十个具体控件各自全名排首位。 | SettingCatalog、SettingCatalogTest。真机复测命中后滚到滑块与返回。 |
| 17–23，图 3 | 近 24 小时双栏，标题右侧保存。切角面板点外关闭，月历和单日内部逐级返回。修复重进位置与两栏高度不一致时分隔线缺口。 | MomentSharedState。两组宽度字号，四张末屏的中线合计 3260 行连续。真机点外与系统返回待验。 |
| 26 | 真实指令层级保留，系统、developer、项目规则与证据分开。修复历史 SYSTEM 越权、临时状态污染稳定前缀、Google 与 Grok 落点误标。 | ChatRequestFactory、ContextProviderAdapter、GoogleProvider。ContextTransportTest 覆盖相同原文、模式、状态、历史和接口降级。逐供应商在线请求与缓存命中待验。 |
| 29–32、169、175 | 书架平铺、书脊切换、跟手反拖与详情封面连续。天象时间轮、反拖、喷出与揭晓保留现有设计。按末次确认冻结 SP、WH。 | ShelfGallery、SpineShelf、BookLift、ShakeLifeSurface、Observatory。BookLiftTest、SkyMotionTest 已复跑。实体翻阅和手感沿用上轮验收。 |
| 35–55、97、199–201，图 4、6、15 | 单一发送键默认插话，也可排队。队列按消息编辑、丢弃、发送。浅色、深色与纯黑检查对比度。旧流中断保留已显示文本，参数不全终止，未知写入须核验，恢复由用户发起。 | MessageQueuePanelTest、TurnControlTest、AgentLoopTest、ChatInputStateTest。未确认写入不显示成功。强停复测见下。 |
| 58、92–94、159–160、172，图 5 | 回到叙说恢复阅读锚点。末条同数量变高也跟底，手动回看保持原位。测量期只请求下一次布局。快划按实际消费距离判断，深色适配。失焦后返回不主动取焦。 | ChatViewport、ChatList、TimelineCompass、ChatPage。桌面 48 行，末条 64 增至 1820 dp，回看第 12 条偏移 17，退出重入连续 6 次通过。真机 IME 待验。 |
| 61–89 | 旧包报错在 markToolStarted。恢复先补有效任务。开始和结束都核对会话、任务和当次调用凭据，避免已结束任务被重启、迟到结果清掉下个同名调用、启动核对误接管新任务。 | RuntimeExecutionStore、ModelRoutingEngine、RuntimeToolDispatchTest。12 个抢占者只有一个获权。旧 JSON 与重开文件已验。 |
| 101，图 7 | Astra 拒绝 none 的最终请求参数规则保留。修复旧失败用尽候选后重试仍跳过模型、扫描错误失去反馈及空跑仍显示旧错。 | MemoryConsolidator、MemoryConsolidationRetry、MemoryConsolidationScheduler、AstraEffortTest。线上模型待验。 |
| 105–114，图 8–9 | 窗口列表、审阅全屏，暂停和历史等动作保留图标。处理完的窗口可直达整理与打标，原窗口优先，标签行内编辑，星系与标签可折叠。已启用原子队列的会话不再由做梦重复提取。 | AtomQueueSettings、AssistantMemoryPage、MemoryOrganization。320/390 dp 深浅色四组桌面触控，Android 用 MemoryOrganizationJourneyTest。 |
| 117–120、130、154–156，图 13 | 可批量决定，白名单操作支持本次、会话、持久与撤销。审批不进消息，复用同轮投影，授权后不单独压缩。阈值按检查点后的有效历史估算，稳定前缀和短工具回合不应反复触发。 | GrantPolicy、ToolGrants、ApprovalContinuation、HistoryPressure。更换模型、权限、历史或进程后允许安全重建。真实百千 token 长聊性能待测。 |
| 123–126，图 10–11 | 输入栏五组星与伴星沿边缘走。同一触点移动不重启计时，贴边向内收。 | ReasoningOrbit、ChatInputHoldTargetTest。真机边缘、键盘与大字待验。 |
| 133–143，图 12 | OR 长按起点为预览球。滑选松手后其余泡消散，所选动作接着演出，移回空处取消。分支使用图标及短名。单泡隐藏兼容旧索引和持久 partId，用户分段也能独立恢复。 | OrbitMenu、OrbitalTheatre、BubbleVisibilityKey、BubbleVisibilityTest。桌面拖选三条路径，设备触觉待验。 |
| 146–151、178–186，图 14 | 按末次补充移除加号里的压缩入口，保留顶栏手动入口。GR 悬浮，重量随上下文，吸入可见目标文字，落库后才释放。自动压缩走同一套缩小动效，落在真实检查点。点小黑洞飞至顶部，长摘要独立滚动，再点收回。 | CompressionStage、GravitySky、CheckpointOrbit、CompressionSignal、CompressionTimelineTest。已测深浅色、失败与反向。折叠摘要不滚动原会话。 |
| 163、166、193–196 | 万象移除同名球，左上中文标题切换，无按钮遮罩。原英文艺术字与其他页面字体保留。紧凑工具栏、浮层与层次按各场景复核。 | ArmillaryMotionTest、SoftwareVisualSettingsTest。四组万象手势已验。全产品其他页面的主观观感、低端机帧率和大字仍需逐屏验收。 |
| 204–217 | 工具审批、定位、发送、迁移和成本专项。 | 见以下根因、测试与测量。 |

## 两条阻断路径

1. 旧桥把不含 collection 的清单交给通用动态解析。12a98b40 已按 source 或 kind 提前分派。本轮 ce622ac8 将带类型的发现、预检和事务回读接起来。GitHubHistoricalImportTool 按绑定和仓库定位，MonthlyLetterGitHub 校验账号、作用域、revision、路径、清单 blob 与包含 12 份正文的 scanHash。分支移动或扫描凭据不符须重扫。多来源不自动选择。仅缓存有 Git 对象哈希可验证的不可变快照，限一次、两分钟、1 MiB。到期重新读取并核对。
2. GitHub 与 ZIP 共用 MonthlyLifeLettersArchiveParser。相对正文取实际清单目录。严格解码 UTF-8，正文保留 BOM 和换行。落款日期按原规则读取，缺落款时 ZIP 回退文件时间，GitHub 无文件时间时沿用导入时间。解锁固定上海零点。按来源、解锁日与原字节哈希认版本，路径只追溯来源。HistoricalImportService 在同一事务查重、写入、核对已有和新增正文与回执。验证和撤销使用 operationId，撤销仅命中仍符合原始回执的本批新增。扫描和工具回执不传标题、摘要或正文。普通文档另有 preflight_document 与 import_document，遇到生活信会交还封存流程。
3. 工具不可用曾退回待审，通知结束路径也把等待或取消当成完成，旧跳转还会丢失参数。ToolLifecycle、PendingRequests、ApprovalAddress、LocatePendingReply、ChatNotificationManager 与 Web 共用有效审批判定。会话、轮次、调用、节点、消息与分段一起定位，消失则清通知并提示，网页旧决定返回 409。单次调用分开结算，同轮有副作用的执行保持有序。取消请求退出可审批集合，外部结果未知仍记未知。
4. 丢消息涉及内存输入、异步写入、暂停队列和错误恢复接管。ChatService、ConversationSession、ConversationInbox、DeliveryJournal 先持久化已接收输入，再提交会话，之后调模型。重启按请求去重，未发送的恢复项暂停。旧流不可续写新回合，缺参数记 interrupted_before_dispatch。恢复只保留仍可操作的审批。调用已派发而缺少回执时不自动重放写入。
5. 审批时旧会话可能被回收，重新编译及短目录回合过早触发压缩。现在同轮保留 ChatTurnContext 和变换前投影，按历史与配置匹配复用，临发重验授权。DirectorySchemas 按会话、助手、项目、库、工作区、模型与契约版本缓存。执行权与描述缓存隔离。消息调用详情分列首个响应、发现、审批、编译与复用、执行和其中的 GitHub/MCP 网络耗时，重叠耗时不可相加。

## 离线证据

基线 038d547d。局部 Kotlin、Compose 与 SQLite 运行含 Android 服务、界面宿主、图标、数据库类型或提供方替身。各组有重复覆盖，不合计为整包测试数。

| 测试组 | 结果 |
| --- | --- |
| AgentLoop、TurnControl、流式解码、生命周期、计时与投影 | 97 项通过。包含不完整参数、并发回合重用调用 ID、取消、同批失败、迟到成功与重复批次。 |
| 发送、会话与恢复 | 61 项通过。另有 25 次派发恢复及 30 次冷启动、并列决策和授权保存失败模拟。Runtime 文件与互斥 6 项。 |
| 通知、导航、输入与网页 | 46 项通过，另有 Web 4 项和独立回调检查。完整 pnpm 离线安装缺依赖，Web 构建交 Android 工作流。 |
| 授权、目录与普通文档 | 精确授权与撤销 11 项，目录与参数 18 项，文档预检 4 项，SQL 回读和破坏回滚 5 项。 |
| 生活信 | GitHub 10 项、ZIP 9 项、SQLite 5 项。首次新增 12，再次新增 0、已有 12，单封新版本新增 1。缺项、重复路径、错误日期、缺正文、读回失败整批 0。版本漂移拒绝，撤销保留原件，未解锁内容保持封存。另以真实清单结构配合成字节核对 12 项，未读取真实信件正文或操作真实信箱。 |
| 其他反馈 | 书架、天象、气泡收发及历史压力 32 项。长按、滚动与单泡恢复 31 项。GR 13 项、待发 4 项、打标 3 项。此刻、分享、万象与日期 27 项。设置检索 11 项，角色与上下文 35 项，整理与 Astra 31 项。 |

## 同条件成本比较

| 样本 | 原先 | 本轮 |
| --- | ---: | ---: |
| 工具目录交互次数 / 构造 schema 次数 | 5 / 10 | 3 / 1 |
| 目录提示、结构、请求和结果 UTF-8 字节 | 4,227 | 2,837 |
| ContextComposer 估算 token | 1,085 | 713 |
| 目录本机中位 / P95，微秒 | 49.63 / 152.07 | 23.37 / 74.90 |
| 独立生活信桥调用次数 | 4 | 3 |
| 独立桥参数和结果 UTF-8 字节 | 3,127 | 2,157 |
| 模拟 GitHub 网关方法调用次数 | 34 | 命中 22，未命中 34 |
| 独立桥本机中位，毫秒 | 11.84 | 命中 11.41，未命中 12.13 |
| 异常样本传回模型的字节 | 10,578 | 33 |

目录样本固定三段合成回执，比较先搜索再取详情和直接使用已知契约。预热 1,000 次，采样 3,000 次。ToolDirectoryFlowCostTest 保留调用和字节预算。独立桥使用 52 个 JSON、两份清单、一个匹配批次、12 份合成正文与本地 SQLite。三组交错，每组预热 5、采样 31。比较单独 verify 和事务内自动核验。异常样本在模拟 Provider 触发含 256 个虚拟路径的异常。三种测量不能相加。模型选择、实际 token 账单、真实网络、人工审批等待和设备耗时均未实测。

## Android 和手机复测

- 工作区 Gradle Wrapper 下载 9.6.0 时网络不可达。前序 [#108 构建](https://github.com/krodon998/InfoSET/actions/runs/49591362864) 遇 Maven HTTP 429。新版只对依赖限流有限重试。验证任务覆盖模块单测、两种 Debug APK、Android 15 测试库、Keystore 和进程重启。发布另核对签名、上一版覆盖升级与三份下载。此文记录提交时的状态。
- 使用隔离测试库。先让同轮出现两项审批，点“回到消息”，批一项、取消另一项，马上插话。强停重开，检查消息只保留一份，标记与通知消失。再批准一轮，核对详情的上下文复用与压缩次数。
- 绑定合成信件仓库，一次请求发现、扫描、导入并核验。看 12、0、1，撤销最后一批，旧版保留。使用独立空库测异常批次。全程按统计核验，无需打开封存信件。
- 试压缩落点与摘要滚动，切首页、附件再返回，检查原阅读位置和键盘。再搜召回，从完成窗口直接打标，检查状态日历。
