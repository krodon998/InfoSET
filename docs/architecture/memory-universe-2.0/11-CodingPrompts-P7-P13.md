# 11 · Coding Prompts（P7–P13）

每个 Prompt 开头的【公共约束】与 [10 §3](10-施工路线与CodingPrompts.md#3-公共约束每个-prompt-都包含这一段复制时一并复制) 相同（含 1a 条：六项已拍板决定是硬约束），复制时一并带上。P7–P12 的界面改动全部在 `Settings.memoryUniverseV2 == true` 时生效；开关关闭时必须走现有 `MemoryStarMap`，行为不变。

---

## P7 · 渲染引擎（开关后，视觉与现状等价）

**阶段目标**
把星图从"每帧组合期重算"改为"数据变化时后台构建 Scene、每帧只在绘制阶段投影"。本阶段**画面与现状一致**（同样的星系布局、旋臂、星尘、星、关系线、标签内容），只换引擎。同时建立两种视图共用的 ViewModel 快照。

**前置依赖**：P0（开关、基准、夹具）。可与 P2–P6 并行；若 P2 已合入，快照读取 ANCHOR，否则沿用 `memoryPrimaryGalaxyByAtom`。

**开始前必须读的文件**
- `05-视觉与交互.md §0、§5.1`、`07-渲染与性能.md` 全文、`09-测试矩阵.md §4`
- `软件/…/software/MemoryStarMap.kt` 全文（重点：`:172` 投影、`:381/:391` 手势、Canvas 绘制、`projectMemoryAtom`、`projectGalaxyPoint`、`galaxyLocalToWorld`、`memoryStarRadius`、标签避让、`MemoryArchiveView`）
- `软件/…/software/SoftwareVisualHost.kt`、`visual/Tokens.kt`（`InfosetEnv`）、`visual/Motion.kt`
- `app/…/ui/pages/assistant/detail/AssistantMemoryPage.kt`、`AssistantDetailVM.kt`（`memoryAtoms`）
- `app/src/test/…/ui/pages/software/MemoryStarMapHierarchyTest.kt`
- `app/…/di/ViewModelModule.kt`

**当前源码基线**：见 01 §29 的问题表。

**要新增的文件**
- `app/…/rikkahub/ui/pages/memory/universe/MemoryUniverseViewModel.kt`：`StateFlow<UniverseSnapshot>`，`combine(atoms, galaxies, memberships, [events], [proposals]) .debounce(150) .mapLatest { build } .flowOn(Dispatchers.Default)`；快照为 `@Immutable`。
- `…/universe/UniverseSnapshot.kt`：原子（非 tombstone）、ACTIVE 星系（Seed 顺序 + 其余按 createdAt）、每星系成员 id、每原子归属与锚定、漂流星（无 ACTIVE 归属者，含只在 REVIEW / ARCHIVED 中的）、搜索索引（小写文本）；REVIEW 与 ARCHIVED 星系单独成列表，只给档案和检查器用，Scene 不读取。若 P2 尚未合入，REVIEW 判断退化为"非 Seed"。
- `软件/…/software/universe/Scene.kt`：SoA 数组（02、07 §3）。
- `软件/…/software/universe/SceneBuilder.kt`：纯函数 `build(snapshot, viewport, mode, focusedGalaxyId): Scene`，复用现有投影数学（把 `projectMemoryAtom` 等函数改造成写数组的版本；原函数保留供旧星图使用）。
- `软件/…/software/universe/UniverseCamera.kt`：`mutableFloatStateOf` 的 yaw / pitch / zoom / target；手势函数调用现有 `memoryYawAfterHorizontalDrag`、`memoryPitchAfterVerticalDrag`、`memoryGalaxyDragComponent`。
- `软件/…/software/universe/UniverseRenderer.kt`：`DrawScope` 扩展；投影到复用数组；剔除；分桶 `drawPoints`；光晕精灵；星系核与旋臂用 `drawWithCache`；关系线只在相机静止时画。
- `软件/…/software/universe/StarSprites.kt`、`HitIndex.kt`（48dp 屏幕网格）、`LabelLayout.kt`（纯函数贪心放置，05 §2.4 的规则 1、3、4；内容与现状相同）、`RenderBudget.kt`（07 §4.1 与 §5 的档位，读 `InfosetEnv`、省电广播、`getCurrentThermalStatus` 与监听、JankStats）。
- `软件/…/software/universe/MemoryUniverseScreen.kt`：新入口，组合 Canvas + 标签层 + 现有 `AtomDetails` / `MemoryArchiveView`（本阶段直接复用旧组件）。
- `app/src/test/…/software/universe/SceneBuilderTest.kt`、`LabelLayoutTest.kt`、`HitIndexTest.kt`。

**要修改的文件**
- `AssistantMemoryPage.kt`：`memoryUniverseV2` 为真时渲染 `MemoryUniverseScreen`，否则 `MemoryStarMap`。
- `SoftwareVisualHost.kt`：省电状态改为监听广播（`lowGpu` 随之更新），旧星图也受益；不改其他行为。
- `ViewModelModule.kt`：注册 ViewModel（以 memoryId 为参数）。
- `app/baselineprofile/…/MemoryUniverseBenchmark.kt`：增加开关开启的场景。

**数据模型 / DAO / Repository / Service / Tool / Migration**：无。

**测试**
- `SceneBuilderTest`：同一快照两次构建数组逐项相等；与旧 `projectMemoryAtom` 在 10 个随机相机下屏幕坐标误差 < 0.5px（证明视觉等价）。
- `LabelLayoutTest`（U10 的前半）：静止布局矩形两两不相交；同输入同输出。
- `HitIndexTest`：命中最近点、命中半径与现有 `maxOf(18f, radius * 2.2f)` 一致。
- U2：现有手势测试通过。
- F3：用 `Recomposer` 或自定义计数验证拖动 2 秒重组次数为 0。
- F4：绘制循环零分配（`AllocationTracker` 或在 debug 构建中统计）。
- F2、F7：基准对比报告 `benchmarks/p7-engine.md`（P0 基线 vs P7），模拟器 + V2507A。
- 截图对比：开关开 / 关在同一夹具、同一相机下截图，差异只允许来自抗锯齿与光晕精灵近似。

**验收标准**：F2 门槛（09 §4）在 V2507A 上达到，或如实记录未达到的档位与原因；开关关闭时旧星图不受影响。

**不允许破坏的现有行为**：点星系进入、点星打开详情、返回顺序、手势方向、档案切换、设置齿轮的命中（`memory.galaxy.settings`）、`ConverterJourneyTest` 与 `SoftwareRestartJourneyTest`。

**禁止顺手重构范围**：不改视觉设计（形态、颜色规则、布局）——那是 P8、P9；不删旧 `MemoryStarMap`。

**完成后的证据**：基准报告、截图对比、测试输出。

**是否适合独立 commit**：是（ViewModel 与快照；Scene 与 Renderer；预算与降级；基准）。

---

## P8 · 多星系总览 2.0

**阶段目标**
实现 05 §1–2、§6、§7：主星图只画 ACTIVE 星系（决定 4）、稳定布局、形态、深度分层、潮汐桥、漂流星分布、标签规则、相机飞行、双指平移、长按星系卡入口、搜索飞行、Reduced Motion 与 TalkBack 语义列表。

**前置依赖**：P7、P2（ANCHOR 与星系状态）。P5 的星云和 P6 的事件在本阶段只预留绘制层接口。

**开始前必须读的文件**
- `00-README.md` 的已拍板决定、`05-视觉与交互.md` 全文、`04-天文现象系统.md §3`（状态型现象中的漂流天体、潮汐桥、星系沉寂、环状星系）、`03-动态星系系统.md §2.1`（Seed 角色解析）
- `claude-old-reference` 不在仓库中；参考图以 `docs/architecture/memory-universe-2.0/` 内描述为准。现有实现中保留的 R1 元素：黄金角、倾角、四角测绘角标、底部读数行
- P7 产物；`软件/…/software/visual/Tokens.kt`（颜色）、`visual/Motion.kt`（时长 token）

**要新增的文件**
- `软件/…/software/universe/GalaxyLayoutCache.kt`：位置缓存（`filesDir/memory-universe/layout-<memoryId>.json`，可删除），首次放置与谱系就近规则（05 §2.1），耦合拉近每次 ≤ 5%。
- `软件/…/software/universe/GalaxyMorphology.kt`：形态判定（05 §2.2），纯函数。
- `软件/…/software/universe/Coupling.kt`：潮汐桥强度（跨星系关系 + 共享原子，按规模归一）。
- `软件/…/software/universe/CameraFlight.kt`：900ms 飞行，可中断；Reduced Motion 下瞬切。
- `软件/…/software/universe/UniverseSearch.kt`：快照内搜索 + 结果下拉。
- `软件/…/software/universe/UniverseSemantics.kt`：不可见语义列表（05 §7）。
- 测试：`GalaxyLayoutCacheTest`、`GalaxyMorphologyTest`、`CouplingTest`。

**要修改的文件**：P7 的 `SceneBuilder`（形态、深度层、漂流星亲和位置、桥；近场位置通过 `MemoryGalaxyService.seedRole(library, "current_focus")` 取得当前承担者，Seed 改名不影响）、`UniverseRenderer`（桥、沉寂、环状、深度大气透视；只属于 REVIEW 星系的漂流星加细标记；不画任何暗洞 / 归档区形象，决定 6）、`LabelLayout`（05 §2.4 的 2、5、6 条与"+n 个星系"）、`MemoryUniverseScreen`（交互表；底部读数行有 REVIEW 星系时显示"待整理 n"，点击切到档案对应分组）。

**测试**：U1（总览部分）、U8、U10、U11、U12；D20 的界面部分：REVIEW 星系不出现在 Scene 中，其成员按漂流星绘制；布局稳定性：新增一个星系后，原有星系世界坐标变化 ≤ 5%；删掉缓存后重建得到与首次相同的位置。

**验收标准**：12 个星系 + 300 漂流星夹具在 360dp 宽屏静止时标签无重叠；从搜索选中一条记忆能飞到它并打开详情；Reduced Motion 下无帧循环；TalkBack 能完成进入星系。

**不允许破坏的现有行为**：手势方向；返回顺序；多归属金色细线；只有真实关系画线；装饰不可点击。

**禁止顺手重构范围**：不改单星系与详情（P9）；不画事件动画（P12）。

**完成后的证据**：夹具截图（100 / 1000 / 5000，日 / 夜，Reduced Motion，200% 字号）；录屏一段飞行与搜索；测试输出。

**是否适合独立 commit**：是。

---

## P9 · 单星系与原子详情 2.0

**阶段目标**
实现 05 §3、§4：字段到视觉的三组映射（位置、分量、活跃）；**单星系的半径与核心隆起区按核心程度 coreScore 决定，不再按年龄**（已拍板，决定 3）；白矮星、吸积盘、双星、伴星、冷却光变；星系卡的只读部分；整屏原子详情与编辑、删除确认、"来历"与"为什么在这里"。

**前置依赖**：P8。

**开始前必须读的文件**
- `00-README.md` 决定 3、`05-视觉与交互.md §3–4`（§3.1 的 coreScore 公式与 radialKey）、`04-天文现象系统.md §3`
- `软件/…/software/MemoryStarMap.kt` 的 `projectMemoryAtom`（现行时间半径与 `coreId = members.first()`，本阶段在新引擎中替换，旧函数保留给开关关闭的旧星图）
- `软件/…/software/MemoryStarMap.kt` 的 `AtomDetails`、编辑 `AlertDialog`（`:288`）
- `软件/…/software/MemoryGalaxyControls.kt`（归属编辑器）
- `app/…/ui/pages/assistant/detail/AssistantDetailVM.kt`（`updateMemoryAtom / deleteMemoryAtom`）
- `app/…/data/ai/tools/AtomicMemoryTools.kt`（Tool 的乐观并发与快照写法）
- `软件/…/software/visual/Components.kt`（`RoundBack`、`QuietAction`、图标按钮现有样式）

**要新增的文件**
- `软件/…/software/universe/StarAppearance.kt`：温度公式、色温、大小、锐度、形状、白矮星与吸积盘判定，纯函数；**同时输出说明句子**（供"为什么在这里"使用，保证说法与画面一致）。不读取 activation。
- `软件/…/software/universe/CoreScore.kt`：05 §3.1 的 coreScore（pinned、importance、stability、星系内关系中心性、证据积累），纯函数；权重做成一个 `CoreScoreWeights` 常量对象，便于目测校准；同时输出"为什么在核心"的句子成分（不得包含以年龄为理由的说法）。
- `软件/…/software/universe/GalaxyDiskLayout.kt`：`radialKey = 0.8·(1 − coreScore) + 0.2·timeRank` 的百分位半径、核心隆起区（coreScore ≥ 0.6，最多 24 颗）、核星选择（coreScore 最高）、时间的旋臂相位偏移（±0.24 rad）、双星质心约束、伴星位置。
- DAO：在 `ObjectReferenceDAO` 增加按库批量统计每个原子来源边数的查询（供 evidence 使用，不逐原子查询）。
- `软件/…/software/universe/AtomDetailScreen.kt`：05 §4 的布局；`AtomEditScreen.kt`：整屏编辑。
- `软件/…/software/universe/GalaxyCardSheet.kt`：只读信息 + 最近 5 条 change（P11 再加管理操作）。
- `软件/…/software/universe/WhyHereSection.kt`。
- `app/…/rikkahub/data/memory/MemoryAtomEditService.kt`：UI 的原子编辑与删除入口，复用 Tool 的乐观并发检查（`expected_updated_at`）、`AtomSnapshotStore` 快照与 audit 写法（actor `user:self`，execution_source `MEMORY_UNIVERSE_UI`），**不改变主来源**（与 Tool 的 update 不同：UI 编辑不是来自某条聊天消息）。
- 测试：`StarAppearanceTest`、`GalaxyDiskLayoutTest`。

**要修改的文件**
- `AssistantDetailVM.kt`：`updateMemoryAtom / deleteMemoryAtom` 改调 `MemoryAtomEditService`（开关关闭时也用新服务，行为对用户一致，多了审计与冲突检查）。
- `MemoryUniverseScreen.kt`：接入新详情与星系卡。

**测试**：U1、U4、U5、U14；`StarAppearanceTest` 覆盖 activation 不被读取（构造 activation 不同但其他相同的两颗星，外观相同）；`CoreScoreTest`：各分量边界、null 默认值、最大加权度为 0 的星系；`GalaxyDiskLayoutTest`：最早但不核心的原子不进隆起区、新建的 pinned + 高重要原子进隆起区、只改 occurredAt 不改变是否在隆起区、同输入同输出；说明句子快照。

**验收标准**：在夹具星系中，核心区里的星都能用"置顶 / 重要 / 稳定 / 关系多 / 证据多"之一解释，"为什么在这里"中没有"因为最早"；1 万字记忆在 360dp × 640dp、200% 字号下滚到底，顶栏与底栏始终可见；编辑保存后档案与星图同步；并发修改时出现两份内容的冲突界面。

**不允许破坏的现有行为**：Markdown 原子只读、"在文档中编辑"跳转；来源消息跳转（`openChatSurface`）；来源聊天不存在时的 Toast。

**禁止顺手重构范围**：不改 Tool 的原子写入；不改 Markdown 同步。

**完成后的证据**：截图（核心、新、沉睡、白矮星、吸积盘、双星、多归属）；长正文录屏；测试输出。

**是否适合独立 commit**：是（外观与布局；详情与编辑；编辑服务）。

---

## P10 · 档案 2.0

**阶段目标**
实现 05 §5.2：搜索、筛选、按星系分组中多归属原子在每个所属星系下出现、"历史 / 待整理星系"分组（决定 4，本阶段只读：显示来源、成员与重叠度，整理动作在 P11）、"已归档星系"分组（含归档的 Seed，"恢复"按钮调 Service）、多选批量操作、"在星图中定位"。

**前置依赖**：P7（快照）、P2（Service）。

**开始前必须读的文件**
- `05-视觉与交互.md §5–6`
- `软件/…/software/MemoryStarMap.kt` 的 `MemoryArchiveView`、`MemoryArchiveRow`
- `app/…/rikkahub/data/repository/AtomMergeService.kt`（`editSelection`）
- `app/…/rikkahub/data/ai/tools/AtomicMemoryTools.kt`（`atomBatchTool`，看批量编辑如何组织）

**要新增的文件**
- `软件/…/software/universe/ArchiveScreen.kt`、`ArchiveFilters.kt`（筛选与分组在 ViewModel 中预计算，列表只渲染）、`ArchiveSelectionBar.kt`。
- `app/…/ui/pages/memory/universe/ArchiveActions.kt`：批量归属调 `MemoryGalaxyService`（Actor.User，一次调用一条 change）；批量置顶、删除调 `AtomMergeService.editSelection`（一次撤销）。

**要修改的文件**：`MemoryUniverseViewModel`（筛选状态、分组结果）；`MemoryUniverseScreen`（档案改用新组件，旧 `MemoryArchiveView` 仅供开关关闭时使用）。

**测试**：U3、U9；批量加入 200 颗星后 change 表只有一条，撤销一次全部恢复；批量"加入星系"的目标列表不含 REVIEW / ARCHIVED 星系。

**验收标准**：5000 条夹具中搜索输入到结果出现 < 150ms（真机记录实测）；滚动无明显卡顿（基准记录）。

**不允许破坏的现有行为**：`memory.archive.list`、`memory.archive.atom/<id>` 测试标签；点行打开详情。

**禁止顺手重构范围**：不改星图。

**完成后的证据**：截图、录屏、测试输出、实测时间。

**是否适合独立 commit**：是。

---

## P11 · 共治界面与变化检查器

**阶段目标**
实现 06 §5 与星系管理：星系卡的管理操作（新建、改名、说明、颜色/形态、锁定、归档/恢复、合并、拆分；**没有删除**，决定 1）、REVIEW 整理页（保留 / 合并到… / 归档，只有隐可操作，决定 4）、设置中的"恢复默认星系"、提议收件箱（含 Aire 对 CONFIRM 星系发起、等待隐确认的请求）、变化检查器（列表、详情、撤销预览、连锁撤销、原子"为什么在这里"入口、同步待核对、校准小结）、设置中的策略档位（只有"关闭 / 只提议"，决定 5）。补完 Aire Tool：`memory_universe_history`。

**前置依赖**：P2、P5、P8、P10（P10 提供 REVIEW 分组入口；P3 提供同步冲突数据，没有时该分组为空）。

**开始前必须读的文件**
- `00-README.md` 的已拍板决定、`06-共治与变化检查器.md` 全文、`03-动态星系系统.md §2.1、§2.2、§6–8`
- `app/…/ui/pages/assistant/detail/AssistantMemoryPage.kt`（`MemorySettingsTab`、`CardGroup` 用法）
- `AGENTS.md` 中关于 `CardGroup` 的设置页约定
- P2 的 Service 与错误类型、P5 的提议表

**要新增的文件**
- `软件/…/software/universe/manage/`：`GalaxyManageSheet.kt`、`GalaxyMergeFlow.kt`（选择接收方、预览影响数）、`GalaxySplitFlow.kt`（在单星系中框选或从档案多选；选择 SPIN_OFF / SPLIT）、`GalaxyLockDialog.kt`、`ReviewGalaxyScreen.kt`（03 §2.2：来源、成员、与各 ACTIVE 星系的重叠度、三个动作）。
- `软件/…/software/universe/inspector/`：`ChangeListScreen.kt`、`ChangeDetailScreen.kt`、`UndoPreview.kt`、`ProposalInbox.kt`、`SyncConflictScreen.kt`。
- `app/…/rikkahub/data/memory/universe/ChangeNarrator.kt`：change → 人话句子（模板 + 数字来自 before/after/basis），纯函数，**不调用模型**。
- `app/…/rikkahub/data/ai/tools/MemoryUniverseHistoryTool.kt`。
- 测试：`ChangeNarratorTest`（每种 kind × actor 的快照）。

**要修改的文件**
- `GalaxyCardSheet.kt`：加入管理入口。
- `AssistantMemoryPage.kt` 的设置页：新增"星系整理"分组（CardGroup）：整理方式（只有"关闭 / 只提议"两项；校准期内显示"校准期至 X 月 X 日"，到期后显示"查看校准小结"；**不出现任何"自动执行"选项**）、恢复默认星系、待整理星系数量入口、星系变化记录入口、提议数量、重建天象记录（调用 P6 rebuild）。
- 校准小结：检查器在 `now > calibrationUntil` 后第一次打开时，从提议表统计（提议数、接受 / 拒绝 / 过期、按种类分布）生成一张卡片；用 DataStore 标记已读；不改变任何档位。
- `MemoryGalaxyTools.kt` / `GalaxyTransferTool.kt`：`needsApproval` 调整为 merge / split 需要、其他不需要（06 §4）。
- `ChatToolFactory.kt`：注册 history Tool。

**测试**：U6、U7、U15、T6；撤销预览三种情况各一个 UI 测试；Aire 撤销隐的改动返回需要确认；星系卡与 Tool 中都找不到删除入口；Seed 改名后搜索旧名仍能找到；"恢复默认星系"只恢复已归档的 Seed；设置页只有两个整理档位。

**验收标准**：隐可以在不离开记忆之宇的情况下完成全部共治操作，包括逐个处理全部待整理星系；每个操作在检查器里有一句话说明并能撤销（或说明为何不能）；检查器里看不到 id 与 JSON（"技术信息"折叠除外）。

**不允许破坏的现有行为**：设置页现有项目与顺序；召回检查器入口。

**禁止顺手重构范围**：不改设置页其他分组。

**完成后的证据**：每种操作的截图；撤销前后截图；测试输出。

**是否适合独立 commit**：是（管理；检查器；设置与 Tool）。

---

## P12 · 天象呈现

**阶段目标**
实现 04 §5.2 的 EventDirector 与 04 §3–4 中各现象的绘制、限流、Reduced Motion 与降级版本，以及星云（读 P5 的分析结果）。

**前置依赖**：P6、P8、P9（P5 提供星云）。

**开始前必须读的文件**：`04-天文现象系统.md` 全文、`07-渲染与性能.md §2–5`、P6 事件表与 P7 渲染器。

**要新增的文件**
- `软件/…/software/universe/events/EventDirector.kt`：队列、优先级、并发 1、每次打开最多 3、7 天过期规则、只播可见主体、播完写 `seen_at`。
- `…/events/PhenomenaRenderer.kt`：每种事件的绘制函数，输入 0..1 进度，输出到 DrawScope；每种都有 `staticMarker()` 版本。
- `…/events/RecentPhenomenaSheet.kt`："最近天象"列表，点项进入检查器。
- `…/NebulaLayer.kt`：星云（有 shader 用 AGSL 噪声；无 shader 用缓存渐变；lowGpu 用虚线轮廓）。
- 如需新增 AGSL，在 `SoftwareVisualHost.kt` 的 `AgslShaders` 中注册新的 `ShaderKind`（例如 `Nebula`），保持 `factoryOrNull` 的回退机制。

**要修改的文件**：`MemoryUniverseScreen`（接入 Director 与标记点击）、`UniverseRenderer`（事件层位置）、`RenderBudget`（事件动画计入预算）。

**测试**：U11；Director 的 JVM 测试（排队、限流、过期、只播可见）；每种现象的截图测试（静态终态与静态标记）。

**验收标准**：夹具中同时有 20 个未读事件时，进入只播 3 个，其余在"最近天象"里；关闭 `eventsEnabled` 后只有列表；Reduced Motion 下没有任何事件动画；每个标记点开都能看到"为什么发生"。

**不允许破坏的现有行为**：静止时零帧；P7 的帧率门槛。REVIEW / ARCHIVED 星系与检查器测试召回不产生任何动画（决定 2、4）；不加入黑洞或归档区类视觉（决定 6）。

**禁止顺手重构范围**：不新增 04 未列出的现象。

**完成后的证据**：每种现象一段录屏（含 Reduced Motion 版本截图）；基准报告更新。

**是否适合独立 commit**：是（Director；每 3–4 种现象一个提交）。

---

## P13 · 验收、校准与默认开启

**阶段目标**
在 vivo V2507A 上完成全量验收与性能实测，用 14 天校准期的真实数据调整分析器参数默认值，更新文档，把 `memoryUniverseV2` 默认打开。**自动整理档位保持"只提议"**（决定 5）；是否允许某些动作自动执行，作为单独的产品决定，不在本阶段处理。

**前置依赖**：P0–P12。

**开始前必须读的文件**：本套设计文档全部；`Aire-memory` 仓库中的 `待办项/Infoset前端/共通/工程状态与工作分支.md`（发版与复测约定：APK 发到 GitHub Releases，vivo 用 arm64-v8a，随包附累计清单）；`docs/architecture/memory-universe.md`。

**工作内容**
1. 全量回归：09 中全部测试；`MemoryDataInstrumentationSuite`；旅程测试。
2. 真机：F2、F6、F7 在 V2507A 上实测，更新 `benchmarks/p13-device.md`；未达标的档位写清现象和采取的降级。
3. 校准：用校准期内的提议接受率、拒绝原因与 dry-run，调整 `AnalyzerParams` 默认值；只改默认值和文档，不改算法，不改档位。
4. 文档：更新仓库内 `docs/architecture/memory-universe.md`（把 v37 描述更新为 v53 现状，链接 2.0 目录）；为 Aire-memory 功能总表给出建议文本（由隐或维护窗口写入，Agent 不直接改 Aire-memory 仓库）：MEM-014 把"最早记忆落核心、越新越向外"改为"核心区表达核心程度，时间决定旋臂相位"；MEM-015 写明 Seed 可改名可归档不可删除、历史星系进入待整理；MEM-021 写明测试召回不产生天象；MEM-022 标注"后置，不在 2.0"；MEM-023 写明自动整理长期只提议。
5. 开关：`memoryUniverseV2` 默认 true；保留设置项可关闭；安全视图仍可用。
6. 发版：按工程状态文档的约定准备累计清单（每项：改动、入口、操作、预期效果）。

**测试**：全部；F6；D21 再跑一次，确认发布构建中没有自动执行路径。

**验收标准**：隐在 vivo 上逐项确认清单；所有"待真机复测"项目有结论；没有未解释的性能退化。

**不允许破坏的现有行为**：全部。

**禁止顺手重构范围**：只修验收中发现的问题，每个问题单独提交并写清原因。

**完成后的证据**：真机报告、清单、Release 链接（由有权限的人发布）。

**是否适合独立 commit**：是（每个修复一个提交，文档一个提交，开关一个提交）。
