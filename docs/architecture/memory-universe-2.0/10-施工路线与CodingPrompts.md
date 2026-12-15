# 10 · 施工路线与 Coding Prompts（P0–P6）

P7–P13 在 [11-CodingPrompts-P7-P13.md](11-CodingPrompts-P7-P13.md)。

## 1. 路线总览

```
P0 安全网 ──► P1 Schema v53 ──► P2 GalaxyService ──┬─► P3 同步 v2
                    │                             │
                    └─► P4 Recall 观测 ───────────┼─► P5 分析器与提议（需 P2 + P4）─┐
                                                  └─► P6 事件层（需 P2 + P4）───────┤
P0 ──► P7 渲染引擎（开关后）──► P8 总览 ──► P9 单星系与详情 ──► P10 档案            │
                                 P2 + P5 + P8 + P10 ──► P11 共治 UI 与检查器 ◄──┘
                                       P6 + P8 + P9 ──► P12 天象呈现
                                       全部 ──► P13 验收、默认开启
```

- P1–P6 是数据与服务，几乎不改界面，可以先合。
- P7 起的界面工作全部在 `Settings.memoryUniverseV2` 开关后面，关掉就是现在的星图。
- P7 可以与 P2–P6 并行（只依赖 P0 的基准和开关）。
- 依赖调整（2026-12-07 拍板后）：P4 从"可选"变为 P5 的硬前置，因为决定 2 要求分析器与事件层都不能吃到检查器的测试数据；P4 只依赖 P1，可与 P2 并行。

**六项已拍板决定在各阶段的落点**

| 决定 | 阶段 |
| --- | --- |
| 1 Seed 可改名、可归档、不可物理删除，`seed_key` 保留身份 | P1（`seed_key` 识别）、P2（改名 / 归档 / 无删除 / 引导规则 / 角色解析）、P3（同步）、P11（界面与"恢复默认星系"） |
| 2 测试召回纯模拟 | P4（实现）、P5 / P6（排除历史检查器 trace） |
| 3 核心程度而非年龄 | P9 |
| 4 历史星系进入 REVIEW | P1（迁移）、P2（只读规则与 User 专属操作）、P8（不进主星图）、P10（档案分组）、P11（整理页） |
| 5 长期只提议 | P5（只有 OFF / SUGGEST，无自动执行路径）、P11（设置只显示两档与校准期）、P13（不开放自动档） |
| 6 黑洞后置 | 全阶段：不新增任何归档层字段与视觉 |

## 2. 阶段总表

| 阶段 | 前置依赖 | 核心产物 | 测试 | 可否独立提交 |
| --- | --- | --- | --- | --- |
| P0 安全网与基线 | 无 | 设计文档入库；`MemoryGalaxyDAOTest` 进 CI；星系-召回不变性测试；功能开关；渲染健康回退；旧星图基准与夹具 | D6、R1、R2、U13、F1 | 可以（建议 3 个提交） |
| P1 Schema v53 与迁移 | P0 | 新列与 5 张新表、`Migration_52_53`、53.json、Seed 改用 `seed_key` 识别、非 Seed 星系转 REVIEW、迁移前副本、备份清单 | D1–D5、D17、D20（迁移部分）、R1 | 可以 |
| P2 MemoryGalaxyService | P1 | 唯一写入口、change 记录、撤销、锁、重定向、Seed 改名 / 归档 / 无删除、REVIEW 只读与 User 专属操作、CONFIRM 转提议、Tool 与 UI 改走 Service、修复 Seed 被重建缺陷 | D7–D16、D19、D20（Service 部分）、T1–T5、T7、R1、R2 | 可以 |
| P3 同步 v2 | P2 | GitHub 星系 v2 目录（含 status / seed_key）、changes 只追加、冲突待核对、确定性 id | D18 | 可以 |
| P4 Recall 观测补齐 | P1 | 候选行写 `state_at_selection` / `relation_score`；检查器测试召回纯模拟（已拍板） | R4–R6、R1 | 可以 |
| P5 分析器与提议 | P2、**P4** | UniverseAnalyzer、提议表读写、只有 OFF / SUGGEST 的策略、校准期、调度、`memory_universe_proposals` Tool、dry-run | R3、R8、R9、D20（分析器部分）、D21、T6、F5、分析器 JVM 测试 | 可以 |
| P6 事件层 | P2、P4 | EventProjector（排除检查器 trace）、事件表读写、水位、重建 | R9、事件派生 JVM 测试 | 可以 |
| P7 渲染引擎 | P0 | ViewModel 快照、SceneBuilder、绘制阶段相机、点批绘制、命中网格、标签静止布局、降级；视觉与现状等价 | F2–F4、F7、U2 | 可以（开关后） |
| P8 多星系总览 2.0 | P7、P2 | 稳定布局缓存、形态、深度分层、潮汐桥、漂流星、标签规则、搜索飞行、Reduced Motion、语义列表 | U1、U8、U10–U12 | 可以（开关后） |
| P9 单星系与原子详情 2.0 | P8 | 字段映射、按核心程度的隆起区与半径、伴星、双星、星系卡（只读部分）、整屏编辑、删除确认、"为什么在这里" | U1、U4、U5、U14 | 可以（开关后） |
| P10 档案 2.0 | P7、P2 | 搜索筛选、多归属显示、"历史 / 待整理星系"与"已归档星系"分组、多选批量、"在星图中定位" | U3、U9 | 可以（开关后） |
| P11 共治 UI 与变化检查器 | P2、P5、P8、P10 | 星系管理、REVIEW 整理页、恢复默认星系、提议收件箱、检查器、撤销预览、校准小结、Tool 扩展收尾 | U6、U7、U15、T6 | 可以（开关后） |
| P12 天象呈现 | P6、P8、P9 | EventDirector、各现象绘制、限流、降级 | U11、现象截图 | 可以（开关后） |
| P13 验收与默认开启 | 全部 | vivo 实测、用校准期数据调整分析器默认值、文档更新、开关默认开；自动整理档位保持"只提议" | F6、D21、全量回归 | 可以 |

## 3. 公共约束（每个 Prompt 都包含这一段，复制时一并复制）

> **【公共约束】**
> 仓库 `krodon998/InfoSET`。开工先 `git fetch`。基线：若 PR #106（`feature/memory-sync-and-bubble-editor`，设计审计时 head 为 `244d6550`）已合入 `main`，从 `main` 开分支；否则从 PR #106 最新 head 开分支。分支名 `feat/memory-universe-2.0-pN-<slug>`。
> 必读：仓库根 `AGENTS.md`；`docs/architecture/memory-universe-2.0/` 下的 `00-README.md`、`01-源码审计清单.md`、`02-系统分层与字段归属.md`，以及本阶段列出的章节（P0 负责把这些文档放入仓库；如果目录不存在，向用户索取 `/workspace/memory-universe-2.0/`）。
> 路径缩写：`app/…/rikkahub/` = `app/src/main/java/me/rerere/rikkahub/`；`软件/…/software/` = `软件/src/main/kotlin/me/rerere/rikkahub/ui/pages/software/`（它是 app 模块的源目录，不是独立模块）。
> 规则：
> 1. 不改 `AtomicMemoryRecallEngine` 的打分与过滤，不改 `ContextComposer`，除非本阶段明确要求。
> 1a. 已拍板的六项决定（`00-README.md`）是硬约束：Seed 不可物理删除；测试召回不落库；单星系核心区不按年龄；REVIEW 星系不进主星图、只由隐处理；不实现任何自动执行提议的路径；不做黑洞 / 深层归档。
> 2. P2 之后，星系、归属、别名、谱系、变化记录只能经 `MemoryGalaxyService` 写入。
> 3. 不做本阶段以外的重构或功能；发现的问题写进交付说明。
> 4. `APP_DATABASE_VERSION` 若与本文假设（审计时 52，P1 后 53）不同，按实际顺延版本号，迁移内容不变，并在说明里写清。
> 5. 不推 `main`、不合并 PR、不删分支、不删 `noBackupFilesDir` 下的现有快照、不对用户真实记忆库运行测试或夹具（夹具库 `memoryId` 一律以 `bench:` 或 `test:` 开头）。
> 6. 交付前运行：`./gradlew :app:testGithubDebugUnitTest`（或 `./gradlew test`）、`./gradlew spotlessCheck`、`./gradlew :app:lintGithubDebug`；涉及 androidTest 的，运行 `connectedGithubDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=me.rerere.rikkahub.data.memory.MemoryDataInstrumentationSuite`，本地无设备时说明并以 CI 结果为准。
> 7. 交付说明包含：分支、提交列表、改动文件、测试命令与结果摘要、UI 阶段的截图或录屏、未完成与风险。

---

## P0 · 安全网与基线

**阶段目标**
在不改变任何用户可见行为的前提下，建立后续所有阶段依赖的回归网：星系操作不改变召回的测试、星系 DAO 测试进 CI、功能开关、星图渲染失败时的自动回退、旧星图的性能基线。

**前置依赖**：无。

**开始前必须读的文件**
- 公共约束中的文档；本阶段另读 `07-渲染与性能.md §6`、`08-迁移方案.md §6`、`09-测试矩阵.md`
- `app/src/androidTest/java/me/rerere/rikkahub/data/memory/MemoryInstrumentationSuite.kt`
- `app/src/androidTest/java/me/rerere/rikkahub/data/db/dao/MemoryGalaxyDAOTest.kt`
- `app/src/test/java/me/rerere/rikkahub/data/ai/AtomicMemoryRecallEngineTest.kt`
- `app/…/rikkahub/data/repository/AtomicMemoryRepository.kt`（`passiveSurface`、`activeRecall`、`access`）
- `app/…/rikkahub/data/repository/MemoryGalaxyRepository.kt`、`GalaxyTransferService.kt`
- `软件/…/software/MemoryStarMap.kt`、`app/…/rikkahub/ui/pages/assistant/detail/AssistantMemoryPage.kt`
- `app/…/rikkahub/data/datastore/Settings.kt`
- `app/baselineprofile/build.gradle.kts` 及其源码；`app/build.gradle.kts` 的 buildTypes；`.github/workflows/build.yml` 中记忆套件一段（约第 320–335 行）

**当前源码基线**
- `MemoryGalaxyDAOTest` 存在，但不在 `MemoryDataInstrumentationSuite` 的 `@Suite.SuiteClasses` 里，CI 不跑。
- 没有任何测试保证"星系变化不影响召回"。
- 没有功能开关；星图渲染出错时没有回退。
- 星图没有性能测试；`app/baselineprofile` 已接入 macrobenchmark。

**要新增的文件**
1. `docs/architecture/memory-universe-2.0/`：00–11 全部设计文档（原样复制）。
2. `app/src/androidTest/java/me/rerere/rikkahub/data/memory/GalaxyRecallInvarianceTest.kt`
3. `软件/…/software/SkyRenderHealth.kt`（渲染健康标志的读写，SharedPreferences 文件名 `memory_universe_render_health`）
4. 夹具生成器 `MemoryUniverseFixtures.kt`：确定性种子生成 n 条原子（含 6 个 Seed 归属、多归属、关系、tags、people、若干 tombstone、跨 180 天的时间分布、若干 trace 与 candidate）。放在只有 debug 与基准构建可用的位置：先读 `app/build.gradle.kts` 的 buildTypes 与 baselineprofile 配置，选择一种机制（例如 `src/debug` 源集 + 基准构建可见的入口，或 `BuildConfig` 字段门控的隐藏 Intent 入口）。要求：`github` 正式构建里不可触发；只写 `memoryId = "bench:<n>"` 的库。
5. `app/baselineprofile/src/main/java/…/MemoryUniverseBenchmark.kt`：`FrameTimingMetric`，场景见 `07 §6`，参数化 100 / 1000 / 5000。

**要修改的文件**
- `MemoryInstrumentationSuite.kt`：加入 `MemoryGalaxyDAOTest`、`GalaxyRecallInvarianceTest`。
- `Settings.kt`：新增 `memoryUniverseV2: Boolean = false`、`memoryUniverseSafeView: Boolean = false`（确认 Settings 的序列化与迁移方式，按现有字段的写法加）。
- `MemoryStarMap.kt`：进入 SKY 模式时调用 `SkyRenderHealth.markPending()`，第一帧 Canvas 绘制完成后 `markRendered()`（用 `LaunchedEffect + withFrameNanos` 或在 Canvas 绘制中置一个一次性标志后由 effect 清除）；不改任何绘制代码。
- `AssistantMemoryPage.kt` / `MemoryStarMap.kt`：若 `memoryUniverseSafeView` 为真或 `SkyRenderHealth` 连续未完成次数 ≥ 2，初始模式设为 ARCHIVE，并在顶部显示一行可关闭的提示"星图上次没能正常打开，先用档案查看"；提示里提供"重试星图"（清零计数并切到星图）。

**数据模型 / DAO / Repository / Service / Tool**：无改动。

**UI**：只有上面的安全视图提示；开关默认关闭时用户看不到任何变化。

**Migration**：无。

**测试**
- D6：套件加入后 `MemoryGalaxyDAOTest` 通过。
- R1 `GalaxyRecallInvarianceTest`：在内存 Room 库中写入 200 条确定性原子，定义 30 个 query（中文、英文、混合、人名、只命中 tags、只命中关系、DORMANT 强 cue、DORMANT 弱 cue）。对每个 query 先调用 `AtomicMemoryRecallEngine.recall(getAtoms(...))`，记录 `(atomId, rank, totalScore, lexicalScore, filteredReason, injected)` 列表与 `content`。然后依次：新建星系并加入成员、`GalaxyTransferService.transfer` 合并、拆分、`undo`、`setAtomMemberships` 改为空、删除一个非 Seed 星系。每一步后重新计算，断言完全相等。用固定 `now`，避免 dateScore 漂移。
- R2：同样流程用 `AtomicMemoryRepository.passiveSurface`，每次用不同 `traceKey`，比较候选列表与 `injectedContent`（注意 passiveSurface 会改 surfaceCount，比较前对两次调用使用两个独立但相同的库副本，或者只比较第一次调用：在"操作前库"和"操作后库"各调一次）。
- U13：Compose 测试模拟 `markPending` 两次未清除，进入页面断言档案列表 `memory.archive.list` 显示。
- F1：在模拟器上跑出旧星图的基准报告（若有真机，同时跑 V2507A），报告存 `docs/architecture/memory-universe-2.0/benchmarks/p0-baseline.md`，记录设备 SoC、刷新率、Android 版本。

**验收标准**
- 套件在 CI 跑通，新增两个测试类出现在报告中。
- 开关全部默认关闭时，记忆之宇所有页面截图与改动前一致。
- 基准报告包含 100 / 1000 / 5000 三档的 P50 / P90 / P99 帧耗。

**不允许破坏的现有行为**：所有记忆功能；`ConverterJourneyTest`、`SoftwareRestartJourneyTest` 中记忆之宇相关断言。

**禁止顺手重构范围**：`MemoryStarMap` 的绘制、投影、手势代码；任何 Repository。

**完成后的证据**：CI 链接或本地测试输出；基准报告文件；开关关闭时的前后截图。

**是否适合独立 commit**：是。建议拆为：① 文档入库；② 测试与套件；③ 开关与健康回退；④ 夹具与基准。

---

## P1 · Schema v53 与迁移

**阶段目标**
把 v53 的列与表落进 Room，写出可重复验证的 `Migration_52_53`，Seed 改用 `seed_key` 识别，迁移时把全部非 Seed 星系转为 REVIEW（决定 4）。用户可见行为不变：Seed 改名、归档等新能力在 P2 通过 Service 开放，本阶段不对外暴露。

**前置依赖**：P0。

**开始前必须读的文件**
- `00-README.md` 的已拍板决定、`02-系统分层与字段归属.md §3`、`03-动态星系系统.md §1–2（含 §2.1 Seed 规则、§2.2 REVIEW 规则）`、`08-迁移方案.md` 全文、`09-测试矩阵.md §1`
- `app/…/rikkahub/data/db/AppDatabase.kt`、`AppDatabaseFactory.kt`、`data/db/migrations/Migration_51_52.kt`
- `app/…/rikkahub/data/db/entity/MemoryGalaxyEntity.kt`、`MemoryAtomEntity.kt`
- `app/…/rikkahub/data/db/dao/MemoryGalaxyDAO.kt`、`MemoryAtomDAO.kt`
- `app/…/rikkahub/data/repository/MemoryGalaxyRepository.kt`
- `app/…/rikkahub/data/sync/BackupScope.kt`、`BackupManager.kt`（`snapshotSchemaVersion`、`exportWholeDatabase` 一带）、`SelectiveDatabaseRestore`
- `app/…/rikkahub/service/MemorySyncWorker.kt`（`encoded(galaxy)`）
- `app/…/rikkahub/ui/activity/SafeModeActivity.kt`
- `app/src/androidTest/…/migrations/Migration_50_51_Test.kt`、`Migration_51_52_Test.kt`

**当前源码基线**
- `APP_DATABASE_VERSION = 52`；星系两表来自 `AutoMigration(50, 51)`。
- Seed 身份 = 名字（`isPrimaryMemoryGalaxyName`、`findByName`）。
- `MemoryGalaxy` 数据类被 GitHub 同步直接序列化。

**要新增的文件**
- `app/…/rikkahub/data/db/entity/MemoryUniverseEntities.kt`：`MemoryGalaxyAliasEntity`、`MemoryGalaxyLineageEntity`、`MemoryGalaxyChangeEntity`、`MemoryGalaxyProposalEntity`、`MemoryUniverseEventEntity`（列与索引见 02 §3.3）。
- `app/…/rikkahub/data/db/dao/MemoryUniverseDAO.kt`：别名增查、谱系增查、change 插入/分页查询/按 id 查/标记撤销、proposal upsert（按 `(memory_id, kind, fingerprint)`）/按状态查/改状态、event `INSERT OR IGNORE`/按库时间分页/标记已读/清空。
- `app/…/rikkahub/data/db/migrations/Migration_52_53.kt`（SQL 见 08 §2 阶段 1；新表 DDL 从导出的 53.json 复制）。
- `app/schemas/me.rerere.rikkahub.data.db.AppDatabase/53.json`（构建导出）。
- `app/…/rikkahub/data/db/PreMigrationBackup.kt`（08 §2 阶段 0）。
- `app/src/androidTest/…/migrations/Migration_52_53_Test.kt`
- `app/src/androidTest/…/data/db/dao/MemoryGalaxyV53DAOTest.kt`

**要修改的文件**
- `MemoryGalaxyEntity.kt`：`MemoryGalaxyEntity` 增加 02 §3.1 的列，`@ColumnInfo(defaultValue = …)` 与迁移 SQL 的默认值逐字一致；索引加入 `(memory_id, status)` 与唯一 `(memory_id, seed_key)`。`MemoryGalaxyMembershipEntity` 增加 02 §3.2 的列与 `(atom_id, role)` 索引。
- `MemoryAtomEntity.kt`：`MemoryRecallCandidateEntity` 增加 `stateAtSelection: String? = null`、`relationScore: Double? = null`（本阶段不写入）。
- `AppDatabase.kt`：entities 加入 5 个新 Entity；`APP_DATABASE_VERSION = 53`；新增 `abstract fun memoryUniverseDao(): MemoryUniverseDAO`。
- `AppDatabaseFactory.kt`：注册 `Migration_52_53`；在 `Room.databaseBuilder(...).build()` 之前调用 `PreMigrationBackup.copyIfNeeded(context, dbName, targetVersion = 53)`。
- `MemoryGalaxyDAO.kt`：新增 `findBySeedKey(memoryId, seedKey)`、`getGalaxies(memoryId)`；`observeGalaxies` 的 SELECT 带出新列（`MemoryGalaxyRow` 用 `@Embedded` 会自动带出）。
- `MemoryGalaxyRepository.kt`：
  - `MemoryPrimaryGalaxySpec` 增加 `seedKey`；`PRIMARY_MEMORY_GALAXIES` 填入 6 个键。
  - `MemoryGalaxy` 增加 `@kotlinx.serialization.Transient val seedKey: String? = null`、`@Transient val status: String = "ACTIVE"`、`@Transient val lockLevel: String = "OPEN"`、`@Transient val revision: Int = 0`（带 `@Transient` 是为了让 GitHub v1 同步的 JSON 与现在逐字相同）。
  - `primaryMemoryGalaxies` 改为按 `seedKey != null && status == "ACTIVE"` 过滤，按 6 个键的固定顺序排序。`isPrimaryMemoryGalaxyName` 保留但标注 deprecated，`update / delete` 的 Seed 保护改为按 `seedKey` 判断（本阶段 Seed 仍不可改名、不可删，行为与现在相同；P2 起改名、归档经 Service 开放，物理删除永不开放）。
  - `ensurePrimaryGalaxies` 改为按 `seedKey` 查找（`findBySeedKey`），**任何 status 的记录都视为已存在**；只有该 `seed_key` 从未存在时，才按原规则 `UUID.nameUUIDFromBytes("infoset-primary-galaxy:$memoryId:$name")` 创建并写入 `seed_key`、`origin = SEED`、`lock_level = CONFIRM`。
  - `observe(memoryId)` 本阶段行为不变（返回全部行）；星图只用 `primaryMemoryGalaxies`，因此 REVIEW 星系仍不显示，与迁移前一致。Aire 的 `memory_galaxy_manage list` 本阶段仍能看到它们（与现在一致），P2 起标出 status。
- `BackupScope.kt`：MEMORY 域加入 `memory_galaxy_alias`、`memory_galaxy_lineage`、`memory_galaxy_change`、`memory_galaxy_proposal`（不加 `memory_universe_event`）。
- `SafeModeActivity.kt`：若存在迁移前副本，增加"导出迁移前数据库"操作（沿用该页现有的文件导出方式）。

**数据模型 / DAO**：如上。

**Repository / Service / Tool / UI**：除 Repository 的 Seed 识别方式外无改动。

**Migration**：`Migration_52_53`，写法约束见 08 §2（无窗口函数）。

**测试**
- D1：构造 v52 夹具（`MigrationTestHelper.createDatabase(…, 52)` 直接 INSERT）：6 个 Seed（确定性 id）、1 个同名重复的"我们"（更晚创建）、2 个 `created_by_actor_id = <助手 id>` 的星系、1 个 `"关于隐 · 工作"` 星系、原子若干（含 tombstone）、归属（user:self 加入的、助手加入的、多归属、只在非 Seed 中的、tombstone 原子的）。迁移后断言：Seed 键只落在最早那一行；重复"我们"origin = LEGACY_TOOL、seed_key 为空、**status = REVIEW**；两个助手建的星系与"关于隐 · 工作"**status = REVIEW**；六个 Seed status = ACTIVE、lock = CONFIRM；origin / locked 正确；有 Seed 归属的原子恰好一个 ANCHOR 且与旧 `memoryPrimaryGalaxyByAtom` 规则一致；**只在 REVIEW 星系中的原子没有 ANCHOR**；`memory_atom`、`object_reference` 全表逐行与迁移前相同；候选表新列为 NULL。
- D20（迁移部分）：迁移后旧星图（开关关闭）截图与迁移前一致，REVIEW 星系的成员仍以游离星显示。
- D2：对同一夹具重新建库再迁移，结果相同。
- D3：从现有 v47 / v50 夹具一路迁到 53（复用 `Migration_47_48_Test`、`Migration_50_51_Test` 的建库代码）。
- D4：见 09。
- D5：新 DAO 的增查；唯一索引拒绝同库重复 seed_key，允许多个 NULL。
- D17：整屋备份 → 恢复；以及 v52 快照的选择性恢复 MEMORY 域，新表为空且应用正常进入记忆之宇（读 `BackupManagerTest.kt` 的写法）。
- 同步兼容：对同一个 `MemoryGalaxy` 实例，序列化结果与改动前逐字相同（JVM 测试）。
- R1、R2 重跑。

**验收标准**：上述测试全绿；在装有 v52 数据的模拟器上覆盖安装后，记忆之宇与改动前截图一致；`noBackupFilesDir/pre-migration/v52/manifest.json` 存在且 SHA-256 与源文件一致。

**不允许破坏的现有行为**：六个 Seed 的显示、颜色、顺序；多归属的金色细线；GitHub 同步内容（v1 编码包含 ACTIVE 与 REVIEW，08 §4）；备份恢复；聊天与召回。

**禁止顺手重构范围**：不要拆 `MemoryAtomEntity`；不要改 relations 存储；不要改 `GalaxyTransferService`（P2 处理）。

**完成后的证据**：53.json；迁移测试输出；同步 JSON 前后对比；覆盖安装截图。

**是否适合独立 commit**：是（Entity + 迁移 + 测试一个提交；Repository 的 Seed 识别一个提交；备份与 SafeMode 一个提交）。

---

## P2 · MemoryGalaxyService（唯一写入口）

**阶段目标**
建立 `MemoryGalaxyService`，让隐的界面、Aire 的 Tool、后台整理、同步都通过它修改星系；写入时记录 change，支持撤销、锁定、重定向与别名；开放 Seed 的改名与归档、永不提供物理删除（决定 1）；实现 REVIEW 星系的只读规则与只由隐执行的"保留 / 合并 / 归档"（决定 4）；修复"合并 Seed 后被按名字重建空壳"的缺陷。

**前置依赖**：P1。

**开始前必须读的文件**
- `00-README.md` 的已拍板决定、`03-动态星系系统.md` 全文（重点 §2.1、§2.2、§7）、`06-共治与变化检查器.md §1–4`、`09-测试矩阵.md §1、§5`
- `app/…/rikkahub/data/repository/MemoryGalaxyRepository.kt`、`GalaxyTransferService.kt`、`AtomMergeService.kt`、`AtomRevision.kt`
- `app/…/rikkahub/data/ai/tools/MemoryGalaxyTools.kt`、`GalaxyTransferTool.kt`、`GraphProjectionTool.kt`、`ChatToolFactory.kt`（约 96–190 行）
- `app/…/rikkahub/data/ai/MemoryConsolidator.kt`（约 300–360 行）、`data/ai/prompts/MemoryPrompts.kt`（约 120–180 行）
- `app/…/rikkahub/data/repository/DaddyHomeRepository.kt`（`recordAudit`、`requireCapability`）、`data/db/dao/DaddyHomeDAO.kt`（回执查询）
- `软件/…/software/MemoryGalaxyControls.kt`、`MemoryStarMap.kt`（`ensurePrimaryGalaxies` 调用处）、`app/…/ui/pages/assistant/detail/AssistantMemoryPage.kt`
- `app/…/rikkahub/service/MemorySyncWorker.kt`（`applyDownload` 的星系分支）
- `app/…/rikkahub/di/RepositoryModule.kt`

**当前源码基线**
- UI 直接调用 `MemoryGalaxyRepository` 写方法；Tool 调 Repository 并另记 audit；`GalaxyTransferService` 直接用 DAO 且在 `ChatToolFactory` 中手工构造；撤销快照在 `noBackupFilesDir/galaxy-transfers`。
- `GalaxyTransferService.transfer` 删除源星系不检查 Seed。
- 后台整理的 assign 只能加 Seed。

**要新增的文件**（目录 `app/…/rikkahub/data/memory/universe/`）
- `UniverseActor.kt`：06 §2。
- `GalaxyLockPolicy.kt`：纯函数 `fun check(actor, op, galaxy, membership?): LockDecision`，实现 03 §7 的整张表。
- `GalaxyChangeCodec.kt`：before/after 快照的 kotlinx 序列化（星系行 + 归属行，不含原子正文），以及"当前状态是否等于 after"的比较（比较语义字段与 revision，忽略 `updated_at` 中的毫秒漂移时须明确规则）。
- `GalaxyResolver.kt`：03 §2 的 `resolveGalaxy`。
- `MemoryGalaxyService.kt`：06 §3 的全部方法与 `ensureUniverseBootstrap(library)`（08 §2 阶段 2，本阶段只做第 1、2 步；策略写入在 P5）。每个写方法：`db.withTransaction { 解析 → 同库校验 → 锁校验 → expectedRevision 校验 → 写 → 写 change → 写 actor_audit_event（action 前缀 MEMORY_GALAXY_） }`，返回 `ChangeReceipt`。具体要求：
  - **没有任何删除星系的方法**；`rename` 对 Seed 可用（旧名写别名表）；`archive / restore` 对 Seed 可用；`restoreDefaultSeeds` 只恢复 ARCHIVED 的 Seed。
  - `seedRole(library, seedKey)`：`seed_key → 记录 → resolve`，返回当前承担者或空（03 §2.1）。
  - REVIEW：`reviewKeep`、以 REVIEW 星系为源的 `merge`、对 REVIEW 星系的 `archive` 只接受 `UniverseActor.User`；其他写操作（assign、rename 等）对 REVIEW 星系一律拒绝，返回 `ReviewRequiresUser`。`reviewKeep` 后成员中没有 ANCHOR 的原子把它设为锚定。
  - CONFIRM：Aire 对 CONFIRM 星系调用 `merge / split / archive` 时，不执行，写一条 `memory_galaxy_proposal`（kind 对应操作，basis 中记录 `requestedBy = aire` 与 reason），返回 `NeedsUserConfirmation(proposalId)`。
  - `acceptProposal / rejectProposal` 本阶段实现通用部分（应用 MERGE / SPLIT / ARCHIVE 载荷、STALE 判定、actor 校验：只有 User 与 Aire，涉及 CONFIRM 星系只有 User；**Auto 一律拒绝**）；BIRTH / CAPTURE / FOLLOW_ATOM_ID 在 P5 补。隐接受提议的界面在 P11，在此之前提议保持 PENDING。
- `ChangeReceipt.kt`、`GalaxyServiceErrors.kt`（`StaleRevision`、`LockedByUser`、`NeedsUserConfirmation(proposalId)`、`ReviewRequiresUser`、`UndoConflict(laterChanges)`、`NotFound`、`CrossLibrary`、`ActorNotAllowed`）。

**要修改的文件**
- `RepositoryModule.kt`：注册 `MemoryGalaxyService` 单例；把 `GalaxyTransferService`、`AtomMergeService` 改为在 DI 中构造（目录参数与 `ChatToolFactory` 现在使用的 `noBackupFilesDir` 子目录完全相同），`ChatToolFactory` 改为注入。
- `MemoryGalaxyRepository.kt`：写方法（`create / update / delete / setAtomMemberships / addAtomToGalaxy / removeAtomFromGalaxy`）改为 `internal` 并标 `@Deprecated("use MemoryGalaxyService")`，内部委托 Service（`delete` 委托为 `archive`）；`observe` 只返回 ACTIVE（新增 `observeReview`、`observeAll` 给档案与检查器）；`ensurePrimaryGalaxies` 委托 `ensureUniverseBootstrap`；`deleteAll(memoryId)` 保留（清空整个记忆库的既有路径），加注释说明它是唯一的物理删除。
- `MemoryGalaxyTools.kt`：全部改调 Service；新增动作与字段见 06 §4（`delete` → 归档并在输出说明"不会被物理删除"；`update` 可改 Seed 名；`restore / lock / unlock / resolve`；`list` 增加 `include_review / include_archived`；`create` 支持 `atom_ids / reason`；assign 支持 `mode / atom_ids / anchor_galaxy_id`）；对 REVIEW 星系的写动作返回 `review_requires_user`；CONFIRM 转提议时返回 `{"status":"needs_user","proposal_id":…}`。`organizeOnly` 时 actor = `Auto(assistantId, "consolidation")`，`list` 返回全部 ACTIVE 星系（不含 REVIEW / ARCHIVED），只允许添加归属。
- `GalaxyTransferTool.kt`：`merge / split` 改调 Service；`plan / recluster` 返回 `{"status":"retired","hint":"use memory_universe_proposals after it is available"}`；`rollback`：先按新 changeId 查，查不到再走 `GalaxyTransferService.undo` 旧路径（只读保留）。merge / split 保留 `needsApproval = true`，其他动作不需要。
- `GalaxyTransferService.kt`：删除 `transfer / plan / recluster` 的写逻辑，只保留旧回执的 `undo`（加注释说明保留原因）。
- `AtomMergeService.kt`：merge、split、undo 中直接写归属的位置改为调用 Service 的 `internal suspend fun moveMembershipsForAtomOperation(library, operations, actor, atomOperationId)`：复制归属时若目标原子已有 ANCHOR，新复制的一律为 MEMBER；写一条 `FOLLOW_ATOM_ID` change，`basis_json` 带原子操作的 audit id。必须仍在同一个 `database.withTransaction` 内。
- `MemoryConsolidator.kt`：构建 `buildMemoryGalaxyTools` 时传入 actor 信息。
- `MemoryPrompts.kt` 第 174–175 行：改为"列出现有星系并为原子添加有依据的归属；一个原子可属于多个星系；不确定的保持漂流；不要新建星系（新星系由分析器提议）"。删除"不要用项目名建星系"的限制。
- `MemoryGalaxyControls.kt`：`MemoryGalaxyHeader` 的保存与 `MemoryGalaxyMembershipEditor` 的保存改调 Service（Actor.User，带 `expectedRevision`）。
- `MemoryStarMap.kt`、`MemoryGalaxyControls.kt`、`AssistantMemoryPage.kt`：`ensurePrimaryGalaxies` 调用改为 `ensureUniverseBootstrap`，每个库在一次进程生命周期内只执行一次（Service 内用 `Mutex + Set` 记忆）。
- `MemorySyncWorker.kt`：v1 编码包含 ACTIVE 与 REVIEW 星系（08 §4），跳过 ARCHIVED / MERGED / SPLIT；`applyDownload` 的星系分支改调 Service 的 `internal applySyncedGalaxyV1(...)`（Actor.Sync），保持现有冲突判断；本地不存在的星系以 REVIEW 写入。

**数据模型 / DAO**：用 P1 的表；`MemoryGalaxyDAO` 补需要的条件更新（`updateGalaxyIfRevision`）。

**UI**：只替换调用路径，界面不变。

**Migration**：无。

**测试**：D7–D16、D19、D20（Service 部分）、T1–T5、T7（详见 09），R1、R2 改用 Service 执行星系操作后重跑；现有 `MemoryGalaxyDAOTest` 中 transfer 的用例改为通过 Service 实现同样的断言（保留原测试意图：删除星系不删原子、跨库拒绝、撤销恢复）；`MessageFtsManagerTest` 第 941 行起的合并恢复用例保持通过。

**验收标准**
- 全仓库 `grep` 不到对 `MemoryGalaxyDAO` 写方法（`upsertGalaxy / insertMembership / deleteMembership / deleteMembershipsForAtom / replaceAtomMemberships / deleteGalaxy`）的调用，除 `MemoryGalaxyService` 与测试外。
- D14 通过：Seed 被合并后不再出现空壳。
- D19 通过：Seed 改名、归档、恢复走通；仓库内没有删除单个星系的调用路径（`deleteGalaxy` 只出现在 `deleteAll` 中）。
- D20 通过：Aire 与后台整理都无法改动 REVIEW 星系。
- 每一种写操作在 `memory_galaxy_change` 中都有记录，actor 正确。

**不允许破坏的现有行为**：Tool 旧参数（`memory_galaxy_manage` 的 list/create/update/delete，`memory_galaxy_assign` 的 atom_id + galaxy_ids，`memory_galaxy_transfer` 的 merge/split/rollback）全部仍可调用；整理后台仍能给 Seed 加归属；星图显示不变。

**禁止顺手重构范围**：不改原子写入路径（`AtomicMemoryTools`、`AssistantDetailVM.updateMemoryAtom`）；不改 `memory_graph_edge`；不做任何 UI 新功能。

**完成后的证据**：测试输出；`grep` 结果；一次 Tool 调用与一次 UI 操作后 change 表内容截图（调试数据库查看器或测试打印）。

**是否适合独立 commit**：是。建议：① Service 与策略纯函数 + JVM 测试；② DI 与 Tool 改造；③ UI、整理、同步、AtomMergeService 接入；④ 设备测试。

---

## P3 · GitHub 同步 v2（星系）

**阶段目标**
让星系的状态、锁、谱系、变化记录在多设备间同步，且不被旧版客户端覆盖。

**前置依赖**：P2。

**开始前必须读的文件**
- `03-动态星系系统.md §9`、`08-迁移方案.md §4`
- `app/…/rikkahub/service/MemorySyncWorker.kt` 全文、`data/datastore/MemorySyncPolicy.kt`
- `app/…/rikkahub/data/repository/GitHubHomeGateway`（`listSyncFiles / readTextFile / writeTextFile`）
- `app/…/rikkahub/utils/JsonInstant`（是否 `ignoreUnknownKeys`）

**当前源码基线**：v1 每星系一个 `<id>.json`，冲突跳过；P2 后只同步 ACTIVE。

**要新增的文件**
- `app/…/rikkahub/data/memory/universe/sync/GalaxySyncV2Codec.kt`：`GalaxySyncFileV2(schemaVersion = 2, galaxy 全字段（含 status、seed_key、lock、redirect_to_id）, memberships: List<role, origin, locked, confidence, atomId, addedBy, createdAt, updatedAt>, aliases)`、`GalaxyChangeSyncFileV2`。拉取时不允许远端把本地已有的 `seed_key` 清空或改值（Seed 身份不可变，决定 1），遇到此类内容按冲突处理。
- `app/src/test/…/GalaxySyncV2CodecTest.kt`

**要修改的文件**
- `MemorySyncWorker.kt`：
  - GALAXIES 类别根目录改为 `…/星系与归属.v2/`，其中 `galaxies/<id>.json` 与 `changes/<changeId>.json`。
  - v1 目录停止写入；首次运行时若本地有 v1 检查点而 v2 目录为空，全部推送 v2。
  - 拉取 change 文件：写入本地 change 表（保留远端 actor，另在 basis 中记 `syncedFrom`），已存在的 id 跳过。
  - 冲突：沿用 `memorySyncAction`；冲突项写入一张轻量的"待核对"记录（复用 `memory_galaxy_proposal`，kind = `SYNC_CONFLICT`，payload 含本地与远端两份内容），检查器 P11 读取。
  - 同步写入一律经 Service（Actor.Sync）。
- `MemoryGalaxyService.kt`：`create` 接受 BIRTH 时的确定性 id 规则（03 §9 第 5 条）供 P5 使用；`resolveSyncConflict(proposalId, choice: KEEP_LOCAL / TAKE_REMOTE / UNION_MEMBERSHIPS)`。
- `MemoryUniversePolicy`（若 P5 尚未建立，则在 Service 中硬编码"有未处理冲突的星系不接受自动操作"的检查，P5 时迁入策略）。

**测试**：D18；另加：v1 目录在 v2 运行后内容不变；两台"设备"（两个内存库）各自接受同一 BIRTH 提议后同步，结果只有一个星系。

**验收标准**：两个模拟器绑定同一测试仓库，A 合并、B 改名不同星系，同步后两端一致；A、B 同时改同一星系，两端都出现待核对。

**不允许破坏的现有行为**：长期账本与原子的同步；同步时段与授权；v1 数据保持可读。

**禁止顺手重构范围**：不改 LEDGER、ATOMS 两个类别的格式。

**完成后的证据**：测试输出；测试仓库中的目录结构截图。

**是否适合独立 commit**：是。

---

## P4 · Recall 观测补齐

**阶段目标**
让召回记录能支撑"沉睡后被唤醒"和"间接联想"的判断，并把召回检查器的测试召回改为不落库、不改任何真实状态的纯模拟。

**前置依赖**：P1。（P5、P6 硬依赖本阶段。）

> **已拍板（决定 2）**：检查器的测试召回改为纯模拟。不写 trace、不写 candidate，不改 recallCount / surfaceCount / lastRecalledAt / lastSurfacedAt / activation / 反馈计数 / state（含 DORMANT→COOLING 与 `refreshDormancy` 落盘），不触发任何天文事件。

**开始前必须读的文件**
- `01-源码审计清单.md §6–12`、`04-天文现象系统.md §4.5、§4.7`
- `app/…/rikkahub/data/ai/AtomicMemoryRecallEngine.kt`、`data/model/AtomicMemory.kt`
- `app/…/rikkahub/data/repository/AtomicMemoryRepository.kt`（`access`）、`data/db/dao/MemoryAtomDAO.kt`（`recordAccess`）
- `app/…/rikkahub/ui/pages/memory/MemoryRecallInspectorVM.kt`、`MemoryRecallInspectorPage.kt`
- `app/src/test/…/data/ai/AtomicMemoryRecallEngineTest.kt`

**当前源码基线**：候选行无状态与关系分；检查器 `simulate` 用 `activeRecall`。

**要修改的文件**
1. `AtomicMemory.kt`：`MemoryRecallCandidate` 增加 `relationScore: Double = 0.0`、`stateAtSelection: MemoryAtomState? = null`；`MemoryAccessMode` 增加 `SIMULATION`（只用于内存结果，永不写库）。
2. `AtomicMemoryRecallEngine.kt`：把已有的 `Scored.relation` 填进候选的 `relationScore`，`stateAtSelection = atom.state`。**不改任何打分、排序、过滤逻辑。**
3. `AtomicMemoryRepository.kt`：
   - `access` 写候选时带上两列。
   - 从 `refreshDormancy` 中抽出纯函数 `deriveDormancy(atom, now): MemoryAtomState`（阈值不变），`refreshDormancy` 改为调用它后照旧落盘。
   - 新增 `suspend fun simulate(memoryId, query, tokenBudget, filters, topK, threshold, weights, scopeKeys): MemoryRecallResult`：读原子 → 对每个原子在内存中用 `deriveDormancy` 得到状态副本（不写库）→ 应用与 `access` 相同的范围与过滤 → 调 `AtomicMemoryRecallEngine.recall` → 返回 `mode = SIMULATION`、`traceId = "simulation:" + UUID` 的结果。**不调用任何 DAO 写方法。**
4. `MemoryAtomDAO.kt`：`recordAccess` 开头加防御：`require(trace.mode != MemoryAccessMode.SIMULATION.name)`。
5. `MemoryRecallInspectorVM.kt` / `MemoryRecallInspectorPage.kt`：`simulate` 改调 `repository.simulate`，结果只放在 ViewModel 状态里；结果卡标注"模拟，不计入统计"；**模拟结果不显示反馈按钮**（反馈会改计数）。最近 trace 列表中 `destination = 'RECALL_INSPECTOR'` 的历史记录标注"旧版测试召回（当时计入了统计）"，仍可查看。
6. 不回滚历史检查器 trace 当时造成的计数（无法区分），在交付说明里写明；P5、P6 会排除这些 trace。

**数据模型**：P1 已建列。

**测试**：R4、R5、R6；`deriveDormancy` 与旧 `refreshDormancy` 在 45 / 120 天边界、pinned、tombstone 上结果相同（JVM）；`AtomicMemoryRecallEngineTest` 全部原样通过（证明打分未变）；R1。

**验收标准**：真实聊天一轮后候选行有 `state_at_selection`；检查器连续测试 10 次（含一次让 DORMANT 原子被强 cue 选中），trace / candidate 行数与全部原子行逐列不变（R5）。

**不允许破坏的现有行为**：召回结果、注入内容、trace 去重、反馈计数。

**禁止顺手重构范围**：不改 `refreshDormancy` 阈值；不减少候选写入量。

**完成后的证据**：测试输出；检查器截图。

**是否适合独立 commit**：是（引擎与仓库一个提交，检查器一个提交）。

---

## P5 · 星系分析器与提议

**阶段目标**
实现 03 §3–8：确定性分析器、提议的生成与生命周期、策略（只有 OFF / SUGGEST）、14 天校准期、调度、Aire 的提议 Tool、dry-run 回放。**分析器长期只提议；本阶段不实现任何自动执行提议的代码路径**（决定 5）。

**前置依赖**：P2、P4（硬依赖：共召回信号必须在检查器测试已不落库的前提下计算，并排除历史检查器 trace）。

**开始前必须读的文件**
- `00-README.md` 的已拍板决定、`03-动态星系系统.md` 全文、`06-共治与变化检查器.md §3–4`、`09-测试矩阵.md`（R3、R8、R9、D20、D21、T6、F5）
- `app/…/rikkahub/data/memory/universe/MemoryGalaxyService.kt`（P2 产物）
- `app/…/rikkahub/data/ai/MemoryConsolidator.kt`、`MemoryConsolidationScheduler.kt`
- `app/…/rikkahub/data/runtime/RuntimeModelExecutor`（`executeSingleStep`、`ModelOperation.MEMORY_ORGANIZE / MEMORY_EMBED`）
- `app/…/rikkahub/data/ai/tools/MemoryProcessingTools.kt`（`MemoryVectorRecall` 的 embed 调用方式）
- `app/…/rikkahub/data/datastore/Settings.kt`、`data/ai/tools/` 中 `infosetSettingsTool`

**要新增的文件**（`app/…/rikkahub/data/memory/universe/analyzer/`）
- `AnalyzerParams.kt`（03 §3.4，全部有默认值，可序列化）
- `AffinityGraph.kt`：输入为原子、ACTIVE 星系的归属、关系、`graphEdgeStyles`、近 180 天注入共现计数（SQL 层过滤 `destination != 'RECALL_INSPECTOR'`）、来源边；IDF 计算；每原子保留前 12 邻居。REVIEW / ARCHIVED 星系不进入输入（决定 4）。
- `ClusterDetector.kt`：先验粘滞的确定性标签传播（03 §3.2）。
- `UniverseAnalyzer.kt`：`fun analyze(input, previousProposals, recentChanges, policy, now): AnalysisResult(proposals, nebulae, metrics)`，纯函数。
- `ProposalPlanner.kt`：BIRTH / CAPTURE / MERGE / SPLIT / ARCHIVE / FOLLOW_ATOM_ID 的判定、指纹、滞回、冷却、反转保护、拒绝压制（03 §4–6）。
- `UniverseAnalysisRunner.kt`：读库 → analyze → 写 proposal（新增、更新 `runs_observed / last_seen_at`、过期 EXPIRED、现状变化 STALE）。档位 OFF 时直接返回；SUGGEST 时只写提议。**Runner 不持有、不调用 `acceptProposal`**（通过构造函数只注入只读 DAO 与提议写入接口来保证）。
- `UniverseAnalysisWorker.kt`：WorkManager 每日，约束空闲 + 充电。
- `GalaxyNamer.kt`：BIRTH 命名（有 MEMORY_ORGANIZE 候选时调用模型，否则 IDF 回退）。
- Tool：`app/…/rikkahub/data/ai/tools/MemoryUniverseProposalTools.kt`（`memory_universe_proposals`：list / accept / reject / analyze）。

**要修改的文件**
- `Settings.kt`：`MemoryUniversePolicy`、`memoryUniversePolicies`（02 §3.4）；`UniverseAutoMode` 只有 `OFF / SUGGEST`，未知值反序列化回落 `SUGGEST`；`calibrationUntil`。
- `MemoryGalaxyService.kt`：`acceptProposal` 补 BIRTH / CAPTURE / FOLLOW_ATOM_ID 的载荷应用（结果 origin = 接受者，03 §4）；`ensureUniverseBootstrap` 第 3 步（写默认策略，`calibrationUntil = now + 14 天`）。
- `MemoryConsolidator.kt`：`consolidateStore` 成功结束后调用 `UniverseAnalysisRunner.run(library)`（失败不影响整理结果，只记诊断）。**不**把提议交给整理模型，整理模型的 Tool 集合中不加入 `memory_universe_proposals`。
- `ChatToolFactory.kt`：只在聊天 Tool 集合中注册 `memory_universe_proposals`（actor = Aire）。
- 应用启动处（查找 `observeMemorySyncSchedule` 的调用位置）：同样方式注册分析 Worker。

**测试**
- JVM（`UniverseAnalyzerTest`，合成数据）：一次性聊天（同一会话、同一天的 10 条）不产生 BIRTH；跨 4 个会话、11 天的 8 条相关原子在第 3 次运行（跨 ≥ 7 天）后产生 BIRTH；"隐""Aire"出现在全部原子 people 中时不贡献亲和；同输入两次分析输出完全相同（排序、指纹）；合并与拆分阈值滞回；被隐拒绝的指纹不再出现，成员变化 > 50% 后再出现；人工拆分后 30 天内不提合并，30 天后需 2 倍持续次数；FOLLOW_ATOM_ID 识别同路径改写。
- 设备：Runner 写提议、过期、STALE；D21（无自动执行路径、校准期到期不改档位、整理模型拿不到提议 Tool）；D20（分析器忽略 REVIEW）；R9（历史检查器 trace 不计入共召回）；R3（接受 BIRTH 后召回不变）；R8；T6。
- F5：5000 夹具上记录分析耗时。

**验收标准**：提议只出现在提议表中，库中没有任何以 AUTO 身份执行的结构 change；在用户同意的前提下，用真实库的副本（导出后导入测试设备，`memoryId` 改为 `test:` 前缀）跑 `analyze` dry-run，产出报告 `docs/architecture/memory-universe-2.0/calibration/p5-dryrun.md`（只写数量与指标分布，**不写任何记忆正文**）。

**不允许破坏的现有行为**：后台整理的原子提取与写入、给 ACTIVE 星系添加归属；整理失败的诊断；聊天请求耗时（分析器不在请求路径上）。

**禁止顺手重构范围**：不改整理模型路由；不引入持久向量索引；不加任何"自动执行"档位或开关（将来另行决定）。

**完成后的证据**：JVM 测试输出；dry-run 报告；5000 夹具耗时。

**是否适合独立 commit**：是（分析器纯函数 + 测试；Runner 与 Worker；Tool 与整理接入）。

---

## P6 · 天文事件层

**阶段目标**
实现 04 §5.1 的 EventProjector：把 trace、candidate、change、audit、原子创建转成去重的事件记录，可整表重建。

**前置依赖**：P2、P4。

**开始前必须读的文件**
- `04-天文现象系统.md` 全文
- `app/…/rikkahub/data/db/dao/MemoryUniverseDAO.kt`（P1）、`MemoryAtomDAO.kt`
- `app/…/rikkahub/data/repository/AtomMergeService.kt`（audit action 名）、`data/db/dao/DaddyHomeDAO.kt`
- `app/…/rikkahub/data/ai/tools/AtomicMemoryTools.kt`（`buildMemoryConsolidationAtomTools`）

**要新增的文件**（`app/…/rikkahub/data/memory/universe/events/`）
- `UniverseEventKind.kt`：IGNITE、STARBURST、GALAXY_BORN、CAPTURE、COMET、FLARE、LENS、GALAXY_MERGE、GALAXY_SPLIT、ATOM_SPLIT、ATOM_MERGE、ANNIVERSARY、以及撤销对应的 GALAXY_UNMERGE / GALAXY_UNSPLIT。
- `EventProjector.kt`：纯函数，输入一批源记录与必要的原子快照，输出事件列表；每种的条件、确定性 id、去重窗口严格按 04 §4。trace 源在 SQL 层排除 `destination = 'RECALL_INSPECTOR'`，Projector 内再断言一次（决定 2）；REVIEW / ARCHIVED 相关 change 与 `REVIEW_KEEP / RESTORE` 不产生动画事件。
- `EventRunner.kt`：水位读取（DataStore `memoryUniverseEventWatermarks: Map<String, Long>`）、分批读取源记录、`INSERT OR IGNORE`、推进水位；`rebuild(library)`（04 §5.1）。
- 触发：进入记忆之宇时（ViewModel 初始化后在 Default 调度器运行）与后台整理结束后。

**要修改的文件**
- `AtomicMemoryTools.kt`：`memory_atom_consolidate` 创建与更新原子时写一条轻量 audit（action `memory_atom_consolidate_create / _update`，actor 为 assistant，execution_source `BACKGROUND_CONSOLIDATION`），供"点燃"说明创建者。与现有 Tool 的 audit 写法保持一致。
- `MemoryAtomDAO.kt`：新增按时间窗读取注入候选（`trace_id, atom_id, injected, lexical_score, relation_score, state_at_selection, trace.mode, trace.created_at`）的查询，带分页。
- `Settings.kt`：水位字段。

**测试**（JVM `EventProjectorTest` 为主）
- R9：历史检查器 trace 不产生 COMET / LENS / FLARE。
- 每种事件的正例与反例：COMET 只在 `state_at_selection = DORMANT` 且来自真实浮现或主动召回；FLARE 的 72 小时与基线；LENS 需 `relation_score > 0` 且 lexical = 0；STARBURST 合并 IGNITE；ANNIVERSARY 闰日（2 月 29 日只在闰年触发）；撤销后的反向事件。
- 去重：同一输入跑两次，事件 id 集合相同。
- 设备：`rebuild` 后全部 `seen_at` 非空；事件表清空不影响任何其他表。

**验收标准**：夹具库运行后事件数量与手算一致；在真实聊天中触发一次 DORMANT 强 cue，产生一条 COMET。

**不允许破坏的现有行为**：召回路径耗时（Runner 不在请求路径中）；audit 现有回执查询。

**禁止顺手重构范围**：不改 trace / candidate 的写入方式。

**完成后的证据**：测试输出；夹具事件统计。

**是否适合独立 commit**：是。
