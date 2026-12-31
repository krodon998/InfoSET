<!--
READ-ONLY DESIGN SNAPSHOT
Source: krodon998/Aire-memory@5699dd204d666000d1853479863f4b585506617f
Path: 待办项/Infoset前端/共通/模块设计/InfoSET全产品功能实现总表.md
Source blob: 8521439e3120c49dec4109782d26be33a102ef91
Copied into public InfoSET visual working branch for the temporary Claude visual pass.
Do not treat edits to this snapshot as changes to the authoritative source.
-->

# InfoSET 全产品功能实现总表

> 创建：2026-11-28（北京时间）  
> 用途：长期维护的**完整功能清点、实现状态核验与开发排期**。后续 Work／开发窗口以本表逐项施工；根据真实提交、测试与验收更新状态。  
> 权威设计源：`InfoSET全产品信息架构-当前层级树.md`（P1–P268 最新有效裁决）＋`设置架构重构问卷-裁决记录.md`（Q1–Q44）。历史冲突时以更晚的明确选择、D 自定义、AB/BC/AC 组合回答与聊天后续纠正为准。  

## 功能施工与视觉分工

**「做出全功能」阶段的所有功能窗均以能看、能用为先。** 新页面可先用朴素的文字、链接和按钮。先验收真实操作、保存与重开、权限和失败反馈。统一视觉阶段再结合概念样板、HTML 源码与设计思路打磨形象、转场及 2.5D／3D 动效。

## 2026-11-30｜InfoSET-11 普通消息详情封存

PR #41 已合 main，PR Build #232 通过 64/64 项模拟器测试。main Build #233 的 Android 构建成功，模拟器任务被取消。包含 #41 和软件首屏 #43 的 main Build #239 通过 64/64，APK 签名验证通过，Preview Publish #244 成功。版本 `0.1.0-preview.239`。详见[开发记录与视觉交接](../开发记录/2026-11-30-InfoSET普通消息详情封存与视觉交接.md)。

## 2026-11-30｜InfoSET-11 私库整理

私库整理已随签名 APK `0.1.0-preview.231` 发布。PR Build #230 和 main Build #231 各通过 64/64 项模拟器测试，Preview Publish #235 成功。[开发记录与视觉交接](../开发记录/2026-11-30-InfoSET私库整理与视觉交接.md)

## 2026-11-30｜InfoSET-11 私库自主读写

PR #39 已发布。PR Build #228 与 main Build #229 均成功，各通过 62/62 项模拟器测试。Preview Publish #232 已发布签名 APK `0.1.0-preview.229`。 仅接入带 API 密钥的 HTTPS Chat Completions 配置，无自定义请求头。vivo 真机往返待验。详见[开发记录与视觉交接](../开发记录/2026-11-30-InfoSET私库自主读写与视觉交接.md)。

## 2026-11-30｜InfoSET-11 私库双入口

- PR #38 已合 main，Room v47。PR Build #224 与 main Build #225 均成功，各通过 58/58 项模拟器测试。Preview Publish #228 已发布签名 APK `0.1.0-preview.225`。 整产品估算约 31%，完全闭环约 21%。验收使用合成记录，vivo 真机授权往返待测。
- [开发记录与视觉交接](../开发记录/2026-11-30-InfoSET私库双入口与视觉交接.md)

## 2026-11-29｜B1H XAPP-030 App 本地搜索边界施工结果

- **施工范围**：完成 XAPP-030；统一一次只允许指定一个 App 的本地搜索 Runtime，聊天只查聊天正本，设置与应用抽屉只返回导航入口，不建设跨 App 全文结果页。
- **事实源与持久化**：搜索结果始终来自各 App 正本／导航 catalog；只在 Settings 保存 actor＋appId 的查询模式、锚点与最近导航状态，不复制结果正文，随 Settings 备份恢复。
- **Runtime／actor／异常**：聊天 Tool 搜索强制使用当前 assistant actor，只能看该 actor 的会话索引；未知或跨 App scope、超长查询、非法 limit、重复 provider、provider 越界结果与导航结果夹带业务 snippet 均 fail-closed。
- **Tool／Navigation／UI**：新增 `infoset_app_local_search` Tool；现有聊天 Archive 搜索恢复查询与锚点；设置搜索和应用抽屉搜索继续只导航正式入口；未修改 InfoOS 主屏／Dock。
- **数据库与恢复**：Room 保持 v47，无数据库 migration；搜索导航状态经 Settings JSON 备份与 staged restore 验证，恢复内容不含 search result 副本。
- **代码闭环**：InfoSET PR #37 已 squash 合并；main `fad45b3b4f641d9e22a39ab31cc4988601d4d412`；开放 PR **0**。
- **验证闭环**：PR Build #219 success；main Build #220 attempt 2 success（attempt 1 为既有 OAuth loopback 测试瞬时 ConnectException）；memory instrumentation **55/55**；Preview Publish #223 success。
- **APK**：`InfoSET-0.1.0-preview.apk`，50,471,171 bytes，SHA-256 `2aec7e96edb059075e9b9bfdf951cc544baa3ec32fc897f0a17520fb1b138b85`。
- **进度与下一批**：XAPP-030 改为 ✅；整产品约 **30%**，完全闭环约 **21%**。下一依赖批为 VAULT-001～004；继续不动 InfoOS 主屏／Dock。

## 2026-11-29｜B1G XAPP-027～029 故障恢复闭环施工结果

- **施工范围**：完成 XAPP-027～029；故障 incident、执行 attempt、回滚、验证与最终状态进入备份，换机恢复后先诊断新环境，再决定关闭、重试或转人工。
- **事实源与持久化**：Room v47 为 attempt 固化触发来源与回滚结果，为 incident 固化诊断状态、原因、时间、恢复尝试次数与解决时间；Activity 选择性备份同步保存操作、尝试、确认、结果和故障链。
- **Runtime／actor／权限**：恢复 Runtime 逐条诊断 OPEN incident；新环境未复现直接关闭，不执行旧操作；仅故障仍存在、actor 授权有效、低风险、可逆且计划幂等时原 operationId 最多自动恢复一次。
- **异常与 UI**：高风险、handler 缺失、授权不符或不可安全重放统一转人工；设置 → 通用 → 跨 App 操作展示诊断结果、原因、恢复次数与时间；Aire Tool 仅返回当前 actor 可见故障。
- **代码闭环**：InfoSET PR #36 已 squash 合并；main `98b971a6d312c1349a93eca0443635d15214023e`；开放 PR **0**。
- **验证闭环**：PR Build #216 success；main Build #217 success；Room v47 schema success；memory instrumentation **54/54**；Preview Publish #219 success。
- **APK**：`InfoSET-0.1.0-preview.apk`，50,445,591 bytes，SHA-256 `b9d87dec66fdacd0d4027fd9092baddf58bd5fd221db21573f246ef74ae3cf41`。
- **进度与下一批**：XAPP-027～029 改为 ✅；整产品约 **29%**，完全闭环约 **20%**。下一依赖项为 XAPP-030 App 本地搜索原则；继续不动 InfoOS 主屏／Dock。

## 2026-11-29｜B1F XAPP-021～026 权限、时区与依赖恢复施工结果

- **施工范围**：完成 XAPP-021～026；权限缺失时写入持久等待检查点，授权后由 App 重开对账安全执行一次。
- **时间与依赖语义**：提醒创建时固化 `originalTimeZoneId`，后续本地时间编辑继续按原时区换算；提醒／定时动态依赖边持久化，恢复时先满足前置，再执行被阻塞对象。
- **事实源与持久化**：Room v46 为 scheduler checkpoint 增加 `required_permission`，新增 canonical `scheduler_dependency`；等待态为派生执行状态，最终 occurrence 仍是跨恢复判重事实。
- **Runtime／actor／异常**：App 进入前台触发幂等 reconcile；Tool 支持原时区编辑、增加／移除依赖；所有对象按 actor 所有权校验，自依赖、循环依赖、缺失对象与越权均拒绝。
- **备份恢复与 UI**：Activity 备份纳入依赖边；设置 → 通用 → 恢复排程展示等待权限、等待依赖与缺失权限键。
- **代码闭环**：InfoSET PR #35 已 squash 合并；main `49e07aa7de1f4ece5a945c706987773458694334`；开放 PR **0**。
- **验证闭环**：PR Build #213 success；main Build #214 success；Room v46 schema success；memory instrumentation **49/49**；Preview Publish #216 success。
- **APK**：`InfoSET-0.1.0-preview.apk`，50,435,471 bytes，SHA-256 `3d367f12b365b0834369d7d32720d37ede3f3cff9512ab4571c3748464e5825f`。
- **进度与下一批**：XAPP-021～026 改为 ✅；整产品约 **28%**，完全闭环约 **19%**。下一依赖批为 XAPP-027～029 故障历史备份、恢复后诊断与单次安全重试；继续不动 InfoOS 主屏／Dock。

## 2026-11-29｜B1E XAPP-016～020 恢复排程与逾期发布施工结果

- **施工范围**：完成 XAPP-016～020；恢复或启动时仅从提醒、定时动态等业务正本重建派生排程，以 `sourceObjectId + occurrenceId` 判重。
- **时间与异常语义**：过去单次提醒只记 `MISSED` 且不补通知；过去重复提醒跳过全部历史周期，只续排下一次未来 occurrence；逾期 ScheduledPost 按恢复时实际 `publishedAt` 发布一次，`scheduledAt` 只保留履历。
- **事实源与持久化**：Room v45 新增提醒正本、scheduler checkpoint 与 delivery event；最终 occurrence 结果跨整库恢复合并保存，重复导入旧备份仍不会重放。
- **Runtime／actor／权限**：新增 actor-scoped `infoset_recovery_schedule` Tool、AlarmManager 与开机对账；通知权限不可用时写入 `WAITING_PERMISSION` 检查点，动作不丢失、不越权执行。
- **备份恢复与 UI**：Activity 备份包含提醒与送达事实，派生 checkpoint 按恢复规则重建并保留终态；设置 → 通用 → 恢复排程可查看正本、检查点、送达事实并手动对账。
- **代码闭环**：InfoSET PR #34 已 squash 合并；main `4e6eced62a81a18e8070238845b5458b31b97aa2`；开放 PR **0**。
- **验证闭环**：PR Build #210 success；main Build #211 success；Room v45 schema success；memory instrumentation **46/46**；Preview Publish #213 success。
- **APK**：`InfoSET-0.1.0-preview.apk`，50,419,199 bytes，SHA-256 `6a9ed9a400778ca7d04cf4a59a56a1d17a187882550a43c49652f74ef0ad39a9`。
- **进度与下一批**：XAPP-016～020 改为 ✅；整产品约 **27%**，完全闭环约 **18%**。下一依赖批为 XAPP-021～026 权限挂起、安全续跑、原时区语义与依赖排序；继续不动 InfoOS 主屏／Dock。

## 2026-11-29｜B1D XAPP-014～015 选择性备份恢复施工结果

- **施工范围**：完成 XAPP-014～015；本地导出可按设置／App 数据／文件与具体 App 选择，默认全选；单 App 包只含该 App 正本及 owner-scoped 稳定引用，恢复范围不得超出归档声明。
- **数据与恢复**：新增 v2 `infoset-backup-manifest.json`；导出快照物理清除未选 App、私有 Runtime 与 FTS 派生数据；恢复在启动期事务化合并所选 App 表，未选 App 的本机数据保持原样，异常时从整库快照回滚。
- **Runtime 与权限**：Aire `infoset_backup_scope` Tool 只可列举／校验范围并标记 `human_execution_required=true`，不读取、导出或恢复业务正文；真实导出／恢复由 human UI 执行，未知 App 与空范围 fail-closed。
- **Navigation／UI**：设置 → 备份 → 导入／导出提供类别与 App 多选；默认包含 CHAT／MAILBOX／NOW／MEMORY／MEDIA／WORKSPACE／ACTIVITY 全部注册域，WebDAV 保留兼容入口。
- **代码闭环**：InfoSET PR #33 已 squash 合并；main `9a15980e3984a9c67809475efda80fbde7880f25`；开放 PR **0**。
- **验证闭环**：PR Build #206 success；main Build #207 success；Room v44 schema success；memory instrumentation **42/42**；Preview Publish #209 success。
- **APK**：`InfoSET-0.1.0-preview.apk`，50,377,039 bytes，SHA-256 `c6fdcb049526ecb4bc891f3378048f0446d416a26bc2d475d21ae210ed52b63a`。
- **进度与下一批**：XAPP-014～015 改为 ✅；整产品约 **26%**，完全闭环约 **17%**。下一依赖批为 XAPP-016～020 恢复后排程、错过提醒与逾期动态幂等发布；不动 InfoOS 主屏／Dock，避免与点点统筹的界面样板线互踩。

## 2026-11-29｜B1C XAPP-007 真实路径返回栈施工结果

- **施工范围**：完成 XAPP-007 真实路径返回栈；跨 App 进入详情或附件后按真实父子来源逐层返回，并恢复来源页签、筛选、滚动位置、偏移与稳定锚点。
- **数据与恢复**：Room v44 新增 actor-scoped `navigation_origin` 唯一事实源，保存稳定 source／destination 与 BackStackState；提供 43→44 migration、schema、整屋备份恢复和进程重建验证。
- **Runtime 与权限**：NavigationOriginRepository 统一创建、读取、更新、完成与 root-to-leaf 路径校验；最大深度、循环、跨 actor、父子来源不匹配均 fail-closed；Aire `infoset_navigation_path` Tool 支持 list／inspect／complete，且不复制源业务正文。
- **Navigation／UI**：Navigator 的返回、replace、clear、popUpTo 均完成被移除的来源记录；对象引用页和嵌套附件页走真实 NavigationOrigin；信箱信件走真实详情；来源重建恢复筛选、滚动与锚点。
- **代码闭环**：InfoSET PR #32 已 squash 合并；main `55e0e8d002c7caecd3cdf98842b4efe62ef3f847`；开放 PR **0**。
- **验证闭环**：PR Build #200 success；main Build #201 success；Room v44 schema success；memory instrumentation **40/40**；Preview Publish #203 success。
- **APK**：`InfoSET-0.1.0-preview.apk`，50,360,439 bytes，SHA-256 `912ab2e2d183549a99078de0d9aa28d5a3578245c2903701aa79ec504a513108`。
- **进度与硬节点**：XAPP-007 由 🟨 改为 ✅；整产品取整仍约 **25%**，完全闭环取整仍约 **16%**。隐明确要求 **2026-12-05 前开始统一美化与最终调整**，此前按依赖顺序优先完成核心功能闭环，不留长期 stacked PR。

## 2026-11-29｜B1B 水电层第二批施工结果

- **施工范围**：完成 XAPP-008～013 的跨 App 操作协调核心：统一 operationId、原子事务回滚、低风险安全重试一次、最终失败维修事件、成功结果仅在发起位置消费一次、高风险逐项人工确认。
- **数据与恢复**：Room v43 新增 `cross_app_operation`、`cross_app_operation_attempt`、`cross_app_confirmation`、`cross_app_operation_result`、`home_maintenance_incident`；提供 42→43 migration 与 schema，并纳入整屋备份恢复验证。
- **Runtime 与权限**：CrossAppOperationRepository 统一持久化操作账本、尝试记录、确认与最终结果；真实 handler 可在单一 Room transaction 内移动 ObjectReference 边；低风险失败只自动重试一次，高风险／不可逆操作不得自动重放或绕过人工确认。
- **Tool／Navigation／UI**：Aire `infoset_cross_app_operation` Tool 支持 move／status／list／incidents；assistant 无权自批高风险确认；设置 → 通用 → 跨 App 操作可查看操作、尝试、维修事件并由 human user 逐项批准／拒绝。
- **代码闭环**：InfoSET PR #31 已合并；main 合并提交 `207077ab1aafd5abc1babe23be698e632d8029bb`。
- **验证闭环**：PR Build #194 success；main Build #195 success；Room v43 schema success；memory instrumentation **35/35**；Preview Publish #197 success。
- **APK**：`InfoSET-0.1.0-preview.apk`，50,311,075 bytes，SHA-256 `ea729ae62aff16181a72b3bf731eacf12e7de3de8d2824b2ef10050b9ef48356`。
- **当前状态**：XAPP-008～013 已进入 main；XAPP-007 真实路径返回栈仍为后续施工项，不因本批操作协调完成而提前标记。

## 2026-11-29｜B1A 水电层第一批施工结果

- **施工范围**：完成 XAPP-001～006 的跨 App 对象引用核心：稳定 ObjectRef／引用边、读取源对象最新授权内容、未恢复／已删除／暂不可访问三类占位、恢复同 ID 自动重连、解除引用只删边。
- **数据与恢复**：Room v42 新增 `object_reference_edge` 与 `object_source_state`，提供 41→42 migration 与 schema；沿用整库备份恢复链，引用边和源状态随数据库一起持久化与恢复。
- **Runtime 与权限**：ObjectReferenceRepository 统一解析源对象；「此刻」动态与信箱信件已接真实 resolver；信箱锁定正文不越过 DAO；Aire `infoset_object_reference` Tool 支持 link／resolve／list／unlink；assistant 只能管理自己的引用边，human user 可检查和解除全部引用。
- **Navigation／UI**：设置 → 通用 → 数据引用提供引用边查看、状态查看和解除引用入口；其余业务 App 后续只注册 resolver 和挂对象卡，不再各自复制正文或重造引用协议。
- **代码闭环**：InfoSET PR #30 已合并；main 合并提交 `e0d75c7090b6bc265bc131e4a0cfedba20a9f36f`。
- **验证闭环**：PR Build #186 success；main Build #187 success；Room v42 schema success；memory instrumentation **28/28**；Preview Publish #189 success。
- **APK**：`InfoSET-0.1.0-preview.apk`，50,255,911 bytes，SHA-256 `24c34b30959ab0b6d33f7f285b82e47e49c26ea99543e5da327d68334f07250d`。
- **当前状态**：XAPP-001～006 的通用水电层已进入 main；后续源 App 按同一 registry 接 resolver。设置页与未来业务对象卡的真机触控／跳转列入对应批次验收，不把未施工的 XAPP-007 以后项目提前记为完成。

## 2026-11-29｜B1S 第一批施工结果

- **施工范围**：InfoOS 可操作壳层第一批（锁屏独立数字键盘、持久化多页桌面、应用抽屉、上滑入口、小组件、负一屏、Dock 抽屉入口、拖动排序／跨页移动、拖拽成文件夹、加入现有文件夹、文件夹改名／移出／删除、新 App 默认落位）。
- **数据与恢复**：桌面页面、桌面项、文件夹、小组件实例、负一屏项、已知 App 注册表统一进入 InfoOsSettings；沿用现有 Settings 备份恢复链；Room 继续 v41。
- **代码闭环**：InfoSET PR #29 已合并；功能合并提交 a50b9f57f4ac7ebac180332168563fa1100b9c07；main 当前附带发布触发提交 c89af74f07846cd0899a20cdaac2bdaa6b7ef61d。
- **验证闭环**：Build #182 success；新增桌面规则 unit tests 纳入固定 CI；memory instrumentation 24/24；Preview Publish #183 success。
- **APK**：InfoSET-0.1.0-preview.apk，47.9 MB，SHA-256 bd2914bd3df1bcccafcab30e302c9ce37194d8ec38950e5ddb4d164bae0a3b70。
- **当前状态**：代码、CI、签名与 Preview 发布已闭环；真机拖拽手感、触控命中、页面切换和文件夹操作列为隐的下一轮真机验收项；最终 Liquid Glass 与视觉美化仍在功能结构稳定后施工。

> 分工边界：**本表只改 Aire-memory；不改 InfoSET 源码、分支、PR、APK，也不重写 InfoSET-7 权威层级树。**  
> 后置：Mac 自建后端＝Later；Claude 美化与栖所装修＝未来设计意向；当前优先功能完整性。

## 0. 核验基线

### 0.1 2026-11-29 代码快照

- InfoSET 最新 `main`：`fad45b3b4f641d9e22a39ab31cc4988601d4d412`；PR #27～#37 均已合并，Room 当前 v47；main Build #220、Preview Publish #223、memory instrumentation **55/55** 全绿。
- 开放 PR：**0**。InfoSET-6 原悬空快速功能队列已清空。
- PR #27 合并：`b0923e076889ed0a15e7dc0ffd6d506ed2adc3fa`；最终 PR 门禁 Android success，memory instrumentation **19/19**。
- PR #28 合并：`1efe8c45804f29b095a18a53130adfba40583bf1`；最终 PR 门禁 Android success，Room v41 schema success，memory instrumentation **24/24**。
- 本表的“已实现”只接受 main 源码、已合并 PR/commit、CI/真机证据；开放 PR 统一标记「开发中/待对齐」。
- 源码核验路径以 `app/src/main/java/...`、`app/src/test/...`、`app/src/androidTest/...` 为主；历史开发记录只作提交/测试证据，最终状态仍以当前 main/PR 为准。

### 0.2 状态标记

| 标记 | 含义 |
| --- | --- |
| ✅ 已实现 | 功能本体已在 main，有对应代码与验证证据；仍可有视觉优化 |
| 🟨 部分实现 | 底层/部分行为已有，最终层级、交互或业务规则尚缺 |
| ⏳ 开发中 | 仅存在开放 PR/分支，未进入 main |
| 🟧 冲突/有故障 | 当前代码或开放 PR 与最新裁决冲突，或已有明确真机缺陷 |
| ⬜ 未实现 | 目标已裁决，当前 main 未见对应完整业务 |
| 💤 Later | 明确后置，不进入当前功能施工主线 |
| 📎 Reference | 仅参考资料/截图/开源方案，不代表产品功能已批准 |

### 0.3 共通实现规则（所有功能默认继承）

1. **唯一事实源**：跨 App/聊天/栖所只保存稳定 ID/引用；同一业务对象不复制正文、原图、余额、任务等权威数据。
2. **导航返回**：跨 App 打开对象后按真实进入路径逐层返回，并恢复来源滚动、页签、筛选与锚点（P228）。
3. **引用实时性**：引用展示目标对象最新的获授权内容；不可用区分「未恢复 / 已删除 / 暂不可访问」（P229/P234）。
4. **事务与失败**：跨 App 联动任一步失败则整体回滚；安全、幂等操作自动再试一次；仍失败时在发起位置只显示一次失败，并进入 Aire 维修队列（P230/P232/P235）。
5. **高风险确认**：永久删除等不可恢复动作逐件确认；普通低风险已授权 Tool 可直接执行（P200/P212）。
6. **排程恢复**：备份/停机恢复按稳定 sourceObjectId＋occurrenceId 去重；已完成不重复触发；过去的重复提醒直接跳过，仅调度当前之后的周期（P246/P248/P252）。
7. **时间语义**：日程/提醒/定时发布保留原创建时区，主动编辑仍在原时区内修改（P251/P255）。
8. **Android 权限**：备份恢复 InfoSET 内部设置；Android 原生权限/NotificationChannel/Health/蓝牙/屏幕共享按新设备真实状态重新授权（P247/P250）。
9. **单 App 导出**：仅导出本 App 正本及跨 App 稳定引用 ID；不夹带其他 App 正文/密文/原图（P231）。
10. **整屋备份**：选择性恢复保持稳定 ID 与安全占位；Vault/未拆未来信随主备份保存密文和封存状态（P223–P225）。

### 0.4 参考资料核验状态

- Facebook Android 通知类别截图：**已核实**，用于确认 NotificationChannel 按事件类别分层，不照搬视觉。
- iPad 设置参考图 `1000092364.jpg`～`1000092373.jpg/png`：问卷记录标记为**已逐张实查**；Q44 仅以截图真实出现项作为结构参考。
- 健康首页双列六卡图：P218 补图已确认，默认六卡为睡眠、心率、女性健康、压力、血氧、元气值；示例数值不进入真实数据。
- 共读阅读设置两张图：只作为视觉/功能 Reference；未由图自动批准朗读等额外能力。
- Hang Later GitHub 原仓：当时 404，**原图/源码未核实**，仅保留 Reference。
- PaiVoice、companion-voice-runtime、Operit/Waifu、WeekToDo、记忆项目等：已在权威树记录具体核验范围；仅在对应功能项引用其可借鉴点。

---

## 1. 实施批次总览

| 批次 | 目标 | 关键依赖 | 交给 InfoSET-6 的原则 |
| --- | --- | --- | --- |
| B0 | **✅ 已完成**：#27/#28 已按最终裁决重构并合入 main，旧“留言板”数据骨架已清除 | main 1efe8c4 | 后续从 B1 开始施工；不重复开发共享状态/动态数据核心 |
| B1 | 跨 App 基础设施：ObjectRef、导航栈、事务/回滚、风险确认、排程/权限恢复 | 现有 partId、Archive、Backup、Activity Journal | 后续所有生活 App 共用，优先于大批 UI |
| B1A | **✅ 已完成**：ObjectRef、实时 resolver、未恢复／已删除／暂不可访问占位、解除引用只删边 | Room v42、Repository、Aire Tool、actor 边界 | PR #30；后续 App 复用同一 registry，不复制正文 |
| B1C | **✅ 已完成**：XAPP-007 真实路径返回栈、来源状态恢复、嵌套附件路径 | Room v44、NavigationOrigin、Navigator、Aire Tool | PR #32；后续 App 统一写入来源路径，不各造返回栈 |
| B1S | **InfoOS 可操作系统壳**：锁屏数字键盘、桌面拖拽/跨页/组文件夹、文件夹完整操作、应用抽屉、小组件、负一屏、新 App 落位 | B1 的导航/布局身份与现有 InfoOS 设置 | 这些是功能代码与真机验收项；材质、动画、比例和最终视觉后置 |
| B2 | 聊天最终闭环：分支/Join、消息删除、统一过程树、对象卡、手动模型切换/详情 | B1＋现有聊天/usage/memory | 已有功能只补缺口，不重做表情/引用/问卷/拍一拍 |
| B3 | 「此刻」完整 App | #27 可复用＋B1/B2 | 按 P29–P51/P202–P211 重构 #28 |
| B4 | 日历＋待办＋提醒/恢复调度 | B1 排程与通知 | 两 App 独立、Task 编辑器共享 |
| B5 | 日记＋相册 | B1 ObjectRef/删除占位/备份 | 先做纯文字日记与 MediaAsset 生命周期 |
| B6 | 愿望账本 | B1 事务 | 先真实轻账本＋Aire 余额/预留，预算功能已取消 |
| B7 | 信箱最终重构＋电话 | 现有 Mailbox/Voice | 信箱从旧三栏迁为收信/寄信；电话独立 App |
| B8 | 音乐＋共读 | Adapter/Media/对象引用 | 外部源先定义 adapter 与稳定对象，再做 UI |
| B9 | 健康 | Android/Health Connect/设备权限 | 先真实数据源和离线状态，再做卡片/趋势 |
| B10 | 记忆之宇 3D＋栖所可见 App | 现有 Memory/Daddy/Activity | 底层已多，补最终生活 Surface；视觉重装修继续后置 |
| B11 | 模型调度/运行恢复/维修体系收束 | B1＋usage＋Daddy | 候选池、任务快照、后台恢复、故障闭环 |
| Later | Mac 后端、VirtualDisplay/PhoneUse、Tool Index、群聊/小游戏/3D 大家园等 | 后续专项 | 当前总表保留，不插队 |


### 1.1 InfoOS 系统壳属于功能施工

> 2026-11-28 隐补充确认：InfoOS 不能只保留静态桌面和设置字段。以下交互属于整机功能本体，必须在最终视觉美化前完成真实代码、持久化、备份恢复与真机验收：锁屏六位密码使用 InfoOS 自己的数字键盘而非普通文本输入框；桌面图标与小组件可拖动、跨页和持久化；拖叠图标建立文件夹并完成文件夹内移入/移出、排列与设置；应用抽屉可进入全部 App 并承载搜索/小组件入口；桌面左右分页；最左主屏继续向右进入负一屏；新 App 按既定“仅抽屉／主屏＋抽屉”等规则真实落位。高透明 Liquid Glass、最终图标、动画曲线、材质细节与构图仍留到视觉阶段。

> 2026-11-29 隐补充确认：**首次全新安装打开 InfoOS 时，当版所有已注册 App 必须在应用抽屉完整可见**；主屏仍可保持空白、Dock 仍默认隐藏，用户从空主屏上滑即可看到全部软件。每次 Preview 验收“注册表 App 数＝初装抽屉可见 App 数”，新增 App 注册后自动进入抽屉，不依赖旧备份、手工摆放或二次设置。

> 本补充不改变既有 SYS-003～SYS-014 的职责；它将这些条目明确列为功能施工门槛，并新增下列缺失的可验收项。

## 2. InfoOS 壳、系统设置与备份恢复

> 本节裁决源：Q1–Q16、Q18–Q22、Q30–Q35、Q41–Q44、P223–P231、P241、P247/P250/P260。  
> 代码核心：\`InfoSetDesktopPage\`／锁屏 Surface、\`InfoOsSettingsPage.kt\`、\`SettingCatalog.kt\`、\`BackupManager\`、\`Settings\`/managed files。旧 RikkaHub 页面可复用，不等于最终层级已经对齐。

| ID | 功能 / 完整入口与父子层级 | 具体行为 / 业务对象 | 数据、Tool、权限 | 异常处理 / 备份恢复 | 当前状态与代码证据 | 验收标准 | P/Q / 参考 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| SYS-001 | **InfoOS 根壳**：启动 → InfoOS 锁屏 → 桌面 → App | InfoSET 内部伪操作系统根导航，不改造成 Android HOME Launcher；所有内部 App 作为 Surface 下钻 | Navigator / RouteActivity；无额外业务副本 | Intent/分享/通知目标锁定时排队，解锁后下钻；返回保持锁屏/桌面根栈 | ✅ 已实现。桌面节点 commit \`4c45240...\`；锁屏节点 \`974b871...\`；导航修复后已有会话返回桌面。主线保留 \`replaceAppSurface\` | 普通启动必经锁屏/桌面；内部 App 返回桌面；直达 Intent 不破坏根栈 | 顶层产品定义；开发记录 11/25、11/26 |
| SYS-002 | **桌面 App Registry / 图标网格**：InfoOS 桌面 | 内部 App 通过注册表呈现图标；聊天/信箱/设置/记忆之宇等逐步加入 | Surface registry；图标与 route | 未注册/目标不可用显示稳定失败，不删除其他桌面布局 | 🟨 部分实现。现有浅蓝白四列网格和注册列表；仅已接部分 App | 新 App 只需注册一次；桌面、设置 App 清单、文件夹均识别同一 appId | Q15/Q21；桌面/信箱/设置/记忆开发记录 |
| SYS-003 | **App 抽屉/全部应用与名称搜索**：桌面上滑 → 全部应用 | 主屏可清空；所有内部 App 在抽屉可达；按 App 名/别名搜索，仅导航搜索 | App registry + search index | 搜索无结果不改数据；应用卸载/暂不可用不留死 route | 🟨 部分实现。设置数据已存在“新增 App 仅抽屉/主屏＋抽屉”、Dock 抽屉入口偏好；当前 main 未见最终抽屉 Surface 完整验收 | 主屏为空仍能上滑找全 App；搜索可直达；不与 P226 业务全文搜索混淆 | Q42 前置桌面裁决；Shell 旧设计 |
| SYS-004 | **多页桌面**：桌面左右分页 | 页面保存图标/文件夹/小组件相对位置，空位保留 | DesktopLayout/Page stable ID | 布局越界/冲突时拒绝保存并保留旧布局 | ⬜ 未见最终完整实现；现有桌面壳与设置网格仅提供基础 | 至少两页可编辑；重启/备份恢复保持顺序与空位 | Q42；旧设置细则 |
| SYS-005 | **桌面网格三档**：设置 → 主屏幕与 Dock → 桌面布局 | 4×6、4×7、5×9；默认 4×7；隐藏 Dock 后各页额外一行 | InfoOS layout settings | 切换前检查超界/重叠；失败保留旧布局 | 🟨 部分实现。11/26 设置节点已持久化三档及 Dock 行摘要；真实多页重排/冲突迁移尚缺 | 三档切换后实际桌面格位一致；隐藏/显示 Dock 行数准确 | Q42＋旧详细设置裁决 |
| SYS-006 | **锁定布局**：设置 → 主屏幕与 Dock → 桌面布局 | 开启后图标/文件夹/小组件位置不可移动；关闭恢复编辑；移除图标保留空位 | DesktopLayoutPreference | 锁定态拖拽无写入；重启保持 | 🟨 设置需求已定，现有设置底座有相关字段/草案；最终桌面行为待核验 | 开关即时影响桌面编辑权限；备份恢复一致 | Q42、旧 Shell 细则 |
| SYS-007 | **桌面直接建文件夹**：拖 App A 到 App B | 原位创建文件夹；可继续拖入/移出；不要求先进设置 | Folder + membership | 无空间/拖拽取消保持原布局 | ⬜ 未实现最终拖拽链。当前文件夹主要从设置页建立 | 真机拖两图标立即成文件夹；无重复 App 记录 | Q42 明确 |
| SYS-008 | **文件夹封面尺寸**：桌面长按文件夹→编辑；设置→主屏幕与 Dock→图标与文件夹 | 每文件夹独立 1×1/2×2，默认 1×1；2×2 占实际网格 | FolderPreference per folder | 原位连续空格不足拒绝放大并保留旧布局；2×2 拖 Dock 失败 | 🟨 设置与数据已实现 1×1/2×2；真实跨格占位/冲突预览仍在后续边界 | 封面真实占格；失败无布局漂移；备份恢复尺寸 | Q42；11/26 设置全量节点 |
| SYS-009 | **文件夹展开网格**：文件夹编辑 | 3×3/3×4/4×4，每文件夹独立，默认 3×3；缩小时先预览重排 | Folder grid / child placement | 项目重叠/小组件超宽时不可应用；取消恢复原布局 | 🟨 设置/持久化已实现；完整预览式重排未完成 | 三档均可用；无法容纳时必须阻止应用 | Q42；旧详细裁决 |
| SYS-010 | **文件夹封面直达内容**：桌面文件夹封面 | 点封面上的 App/小组件直接打开；点空白/名称展开；多页展开默认第一页 | Folder item refs | 目标 App 不可用给安全状态；不删除 membership | ⬜ 未见最终实现 | 封面项目命中准确；空白只展开不误开 App | 旧 Shell 裁决 |
| SYS-011 | **Dock 显隐与 0–5 格**：设置 → 主屏幕与 Dock → Dock | 默认隐藏；内容自然 0–5 格；0 格底板消失，分页圆点下移 | DockLayout | 减容时须先移出超额项目，不自动丢弃 | 🟨 设置持久化、隐藏/抽屉/建议/缩放已有；真实自由 0–5 内容编排未完整 | 0/1…5 格视觉与占位正确；重启/恢复一致 | Q42＋旧详细裁决 |
| SYS-012 | **Dock 自定义内容与尺寸**：Dock 编辑 | App、文件夹、文字、小组件、图片贴纸共格排序；整体缩放、间距、底板材质、透明度、强度 | DockItem typed ref / asset ref | 空间不足拒绝新增；2×2 文件夹不可进单排 Dock | ⬜ 目标已定，当前 main 只有部分偏好设置 | 各内容类型可混排，容量计算准确，资产引用不复制 | Q42 / 旧设置细则 |
| SYS-013 | **Dock 与延伸行互斥**：启用 Dock / 放首项 | 启用前检查所有桌面页最下延伸行及跨行小组件；任一占用则禁止 | Layout occupancy validator | 明确提示“先清空各页最下方一行”；不自动挪项目 | ⬜ 未实现 | 多页任一占用都能拦截；全部清空后才可启用 | 旧详细裁决 |
| SYS-014 | **主屏/Dock 角标总开关**：主屏幕与 Dock | 主屏和 Dock 分别控制软件数字/状态角标显示 | display preference | 只改显示，不更改通知事件事实 | 🟨 设置字段已有；最终各 App 角标事件接线不全 | 关角标后事件仍存在；再开恢复正确数量 | 旧设置问卷 |
| SYS-015 | **InfoOS 上滑解锁**：锁屏 | 无需验证时上滑即进桌面；88dp 阈值、回弹、可点替代操作 | Lock state | 手势不足回弹；离开锁屏关闭手电筒 | ✅ 已实现并真机验收。锁屏节点 \`974b871...\` | 上滑/回弹/点击替代均稳定；返回桌面→锁屏路径正确 | 锁屏开发记录 |
| SYS-016 | **六位数字密码**：设置 → 账号 → 登录与安全 → 设备解锁 → 验证方式 | 首次先设 6 位密码；支持更换/删除；本机验证 | Password policy；本地盐+hash | 错误密码保持锁定；恢复设置时不把 Android 权限当密码事实源 | 🟨 功能已实现，入口仍需按 P260 从旧“密码与指纹”归巢到正式层级 | 正确/错误密码行为；重启后策略有效；入口层级精确 | Q3/Q41/P260；11/26 设置节点 |
| SYS-017 | **Android 指纹备用**：设备解锁→验证方式 | 先显示 InfoOS 锁屏，上滑后调系统指纹；用户取消回锁屏；密码为备用 | \`USE_BIOMETRIC\` / BiometricPrompt | 不支持/缺权限/异常时回退密码，不崩溃 | ✅ 核心已实现并修复。commit \`19f9c3e...\` 补权限和异常回退；真机此前崩溃已修 | 真机可启用、取消、失败回退；无硬件时开关禁用并说明 | Q41/P260；指纹故障记录 |
| SYS-018 | **锁定时间**：设备解锁 → 锁定时间 | “立即”或自定义整分钟；从离开 InfoSET 开始计时；彻底关闭重开仍沿用离开时间 | lastLeftAt + lock policy | 时间字段损坏回保守锁定；进程重启不重置计时 | 🟨 设置自定义离开分钟数已有；“彻底关闭重开沿用离开时刻”需专项真机回归 | 立即/5min 等跨进程测试准确；超时才要求验证 | P260＋旧设备解锁裁决 |
| SYS-019 | **壁纸套装库**：设置 → 壁纸 | 每套＝锁屏＋桌面两幅；轮播历史、设当前、新增、编辑 | WallpaperSet stable ID + two assets | 选中只预览，点“应用”才切当前 | 🟨 旧设置已支持成对添加、历史组合与应用；Q43 的最终套装层级需整理 | 多套轮播、当前标识、重启/备份一致 | Q43；iPad 2370 已核图 |
| SYS-020 | **壁纸分别裁切/缩放**：壁纸套装 → 编辑 | 两屏各自 zoom/x/y；同图初始可共取景，单独微调后分别保存 | managed wallpaper assets | 原图丢失显示缺失，不静默替别图；取消不改当前 | ✅/🟨 基础已实现：11/26 设置节点已保存锁屏/桌面缩放与位置并实际渲染；最终套装编辑手势仍需统一 | 预览与应用实际取景一致；备份恢复原图+裁切 | Q43＋旧壁纸细则 |
| SYS-021 | **浅色/深色/自动定时**：设置 → 显示与亮度 → 外观模式 | 浅/深/跟随系统或自动定时切换；跨午夜正确 | DisplaySetting | 非法时间拒绝/回默认 | ✅ 基础已实现；11/26 设置节点有跨午夜测试 | 四模式即时生效；跨午夜测试；备份恢复 | Q13/Q44；iPad 2366 |
| SYS-022 | **文字大小、粗体、自定义 TTF**：显示与亮度 → 界面偏好设置/文字显示 | 全局默认；各 App 可独立覆盖；导入字体列表可切回默认 | managed fonts + global/app preference | 字体文件失效回默认，不破坏 App 特有设置 | 🟨 字体、字号、粗体、TTF 已实现并真机验收；当前实际入口曾被拆到独立“字体”，需按 Q44 最新归回“界面偏好设置”唯一状态 | 导入/切换/恢复；App 独立字体不被下一次全局切换覆盖 | Q13/Q44；设置层级开发记录（存在旧入口冲突） |
| SYS-023 | **玻璃材质 / 减少动态效果 / 缩放显示**：显示与亮度 | Liquid Glass 透明度与效果；全局动态效果偏好；缩放显示按最终裁决保留/实现 | display prefs | 低性能设备可降级视觉而不改业务数据 | 🟨 Liquid Glass/Dock 材质字段已有；Q44 映射仍有“缩放显示/减少动态效果”部分待实现核验 | 开关只影响呈现；低性能不导致功能失效 | Q44；iPad 2366，部分仅 Reference |
| SYS-024 | **设置一级树**：账号 / 通用 / 通知 / 显示与亮度 / 主屏幕与 Dock / 壁纸 / 网络和连接 / Aire 与智能 / App | iOS 式展开型；同一功能只保留唯一编辑页，其他入口深链 | Setting route catalog | 旧 RikkaHub 重复入口迁移时保留旧值，避免双写 | 🟧 当前 main 有 InfoOS 设置层，但历史开发曾出现“五组”“App与服务”“密码与指纹”旧层级；需按 Q1–Q44/P260 最新树彻底对齐 | 设置首页逐项仅出现一次；旧入口无重复可编辑字段 | Q1–Q16/Q30–Q44 |
| SYS-025 | **设置 → App 清单**：固定功能分组＋搜索 | 列全部内部 App；默认按功能分组；可切“核心 App 置顶，其余名称排序”；顶部小搜索 | app registry / setting route | 新 App 无设置也保留条目；搜索只导航设置 | 🟨 SettingCatalog/全设置搜索已实现；最终 App 固定分组和排序模式需补 | 全部 App 可见；排序切换不改分类身份；搜索直达同一编辑页 | Q15/Q18/Q21 |
| SYS-026 | **InfoOS 内部通知**：设置 → App → 某 App → 通知 | 管 App 内部通知类别、内部展示方式、角标、详情 | InfoOsNotificationPreference | 关闭仅影响伪 OS 内部呈现，不改 Android channel | 🟧 有旧实现且存在双写冲突：\`InfoOsSettingsPage.kt\` 曾把 chat internal enabled 同时写 \`enableNotificationOnMessageGeneration\` | 内部开关变化时 Android 系统 channel 状态完全不被写；迁移旧字段无丢失 | Q19/Q22/P241；Facebook 图 |
| SYS-027 | **Android 外部通知总控**：设置 → 通知 | 应用侧发送意愿、权限申请、channel 真实状态与前往 Android 原生设置；事件类别如聊天回复/此刻评论/可拆信件 | POST_NOTIFICATIONS / NotificationChannel；真实系统状态为准 | 权限拒绝时明确状态；不保存伪造系统开关副本 | 🟨 RikkaHub 通知页、权限申请已有；最终按事件语义 channel 细分未完成 | Android 设置中可逐类控制；InfoSET 显示真实状态；内部通知不被连带改 | Q7/Q19/Q22/P241；Facebook 截图已核实 |
| SYS-028 | **软件更新**：设置 → 通用 → 软件更新 | 检查版本、更新细则、包大小；“现在更新/暂不更新”；默认 Wi‑Fi 自动下载 | UpdateChecker / APK install intent | 下载失败可重试；已下载提醒直到“暂不更新”或安装成功才清 | 🟨 页面、版本/说明、两种自动下载选择已有；后台 Wi‑Fi 自动下载完成提醒/设置角标/安装确认闭环尚未全接 | 真机从发现→下载→角标/Android 通知→现在更新完整走通 | Q6；旧软件更新裁决 |
| SYS-029 | **个人资料：昵称＋装饰头像**：设置 → 账号 → 个人资料 | 首次昵称来自账号，无昵称时填写；后续可编辑显示名；头像为本机装饰，图片/表情/URL/历史头像/首字 | \`DisplaySetting.userNickname\` + managed avatars | 头像文件失效回首字；头像可选入备份 | 🟨 昵称、头像、历史资料源已实现并真机验收；与“登录账号改名后是否保持首次昵称”历史语义需最终统一 | 修改昵称影响聊天 nickname；头像历史排序/恢复；备份后可恢复 | Q3＋旧账号裁决；11/26 头像节点 |
| SYS-030 | **备份与恢复唯一入口**：设置 → 账号 → 备份与恢复 | 手动导出 \`infoset_backup_*.zip\`；导入前核验后替换/合并 | BackupManager / Room + files + settings | 损坏备份不部分覆盖；版本迁移失败回滚 | ✅ 基础整屋备份已实现并多次真机验证；入口最终需保持唯一 | 导出→卸载→重装→导入，聊天/Provider/信箱/记忆/设置/素材按范围恢复 | Q8；P223–P225 |
| SYS-031 | **选择性备份/恢复范围**：备份与恢复 | 默认全选，可按类别/内部 App 取消；Vault/未拆未来信主备份保存密文状态 | BackupManifest | 未选择依赖只留稳定占位；未来恢复同 ID 自动重连 | ⬜ 当前成熟 BackupManager 主要是整屋快照，最终选择性恢复/占位规则尚未完整 | 只恢复日记时其他 App 不被带入；跨 App 引用显示“未恢复”并可后续重连 | Q8/P223–P225 |
| SYS-032 | **桌面布局恢复策略**：恢复 → 桌面布局 | 用户选“替换布局/追加页面”；追加时选本机或备份 Dock；Dock 启用前处理延伸行 | DesktopLayout merge plan | 冲突预览未解决前不能完成恢复 | ⬜ 未实现 | 两种策略结果可预测；追加不覆盖本机页；Dock 选择准确 | 旧备份裁决 |
| SYS-033 | **逐 App 合并/替换与冲突解决**：恢复 → App 内容 | 勾选 App 后统一选合并/替换，每 App 可改；冲突逐条选本机/备份/两份都留 | App-specific importer / stable record ID | 任何冲突未决不静默覆盖 | ⬜ 未实现通用框架 | 备忘录式冲突三选一可验证；无重复 ID/静默丢数据 | 旧备份问卷 |
| SYS-034 | **全设置搜索**：设置首页搜索 | 搜标题、完整路径、中英文别名；结果显示面包屑并直达真实页面；最近六项 | SettingCatalog | 路由失效条目不可点/需修 catalog；不搜索业务正文 | ✅ 已实现。SettingCatalog 从 105→159 项并有唯一性/可检索测试；后续需随最终层级更新 catalog | 搜深层项可达唯一编辑页；宽词不卡；旧别名可迁移 | 设置搜索开发记录 |
| SYS-035 | **模型提供商浏览层**：设置 → Aire 与智能 → 模型提供商 → 公司 → 账号连接/API 服务 | 以公司为一级识别；同公司下订阅 OAuth 与 API-key Provider 分开；自定义兼容端点保留独立实例 | Provider id / credential vault | 连接失败不污染另一 Provider；凭证不进 Room/备份 | 🟨 Provider 能力和 OAuth/API 实例已有；“公司→账号/API”目标层级尚未完成 | OpenAI 页能同时看 ChatGPT/Codex 账号与 API Provider，事实源仍是唯一 Provider id | Q30 |
| SYS-036 | **Provider 详情三页**：连接与身份 / 模型 / 额度与计费 | OAuth/API key、模型固有参数、高级请求、套餐/额度/计费来源 | ProviderConnection / Model / credential vault / UsageLedger | token/key 安全存储；失效时状态明确，不能在日志泄露 | 🟨 Provider 设置、ChatGPT/GitHub credential vault、模型高级已有；最终三页分层与额度总览待整理 | 三页无重复字段；凭证退出即清；备份不带密钥 | Q32；Daddy/OAuth 开发记录 |
| SYS-037 | **每 App 角色默认模型**：设置→App→某 App | 聊天、memoryModel/fastModel、其他 Tool 角色各由所属 App 选默认；Aire 与智能只显示状态/深链 | AppRoleModelPreference；兼容 Settings/Assistant/ConversationConfig | 迁移旧字段时禁止双写；会话快照仍可保留 | 🟨 现有聊天/fast/memory 模型字段与旧页面存在；最终唯一编辑归属需迁移 | 每角色仅一处可编辑；状态页跳转正确；旧备份迁移值一致 | Q31；P264 后续模型候选池另见 RUN |
| SYS-038 | **用量仪表盘**：设置 → Aire 与智能 → 用量仪表盘 | 跨 App/模型/Provider/用途；Token/缓存/推理/费用；按任务进入任务费用详情；四种计费来源分开 | UsageRecordEntity/DAO + task/activity link | Provider 无精确账单时标估算；不伪造实付 | 🟨 UsageRecord/StatsPage 已有 Token/cache/source/cost 字段；单 task 稳定关联与完整费用 UI 仍缺 | 能按时间/App/模型/工作筛选；同 task 从 Journal/仪表盘看到一致数据 | Q33–Q35 |
| SYS-039 | **语音设置唯一入口**：设置 → Aire 与智能 → 语音 | VoiceMode、朗读行为、TTS/ASR Provider 统一；其他 App 仅深链 | ASR/TTS config | Provider 不可用显示真实失败，不能复制配置 | 🟨 RikkaHub Speech/VoiceMode 基线存在；最终入口归类需收敛 | 电话/聊天语音入口均读取同一设置 | Q14 |
| SYS-040 | **网络和连接一级入口**：设置 → 网络和连接 | 网络/代理等真实连接设置；Web 服务器归属仍不因旧页面自动并入 | proxy/network settings | 错误代理可恢复默认；网络不可用给可观测状态 | 🟨 原网络设置成熟，最终一级已定；Web Server 归属 Q10 保持未裁决/后续 | 代理等功能从唯一入口编辑；无旧重复页 | Q9/Q10 |


| SYS-041 | **锁屏六位密码数字键盘**：锁屏验证 Surface | 使用 InfoOS 自有数字键盘完成六位密码输入、删除与提交；不显示普通文本输入框/系统软键盘 | lock credential / keypad state | 旋转、进后台、验证失败时不泄露或错留明文输入 | 🟨 密码 hash/验证已有；最终锁屏键盘交互未完成 | 真机输入过程始终停留在锁屏键盘；系统输入法不弹出；正确/错误密码与重启策略通过 | 隐 2026-11-28 系统壳补充 |
| SYS-042 | **桌面通用拖拽与跨页放置**：InfoOS 桌面 | App 图标、文件夹及支持的小组件可原位拖动、跨页移动、交换/空位放置；拖图标到图标继续复用 SYS-007 建文件夹 | DesktopLayoutItem stable ID / occupancy | 冲突、越界、取消拖拽时保留原布局；锁定布局时禁止写入 | ⬜ 当前仅有静态网格与部分设置字段 | 拖动、跨页、重启、备份恢复后位置一致；无重复/丢失 item | 隐 2026-11-28 系统壳补充；Q42 |
| SYS-043 | **软件小组件**：应用抽屉/桌面的小组件入口 | 内部 App 可登记可用小组件；从统一入口添加到桌面或负一屏，保存 widgetId、来源 App、尺寸/位置与配置引用 | AppRegistry + WidgetRegistry + DesktopLayout | 来源 App 暂不可用时显示安全占位，不删除布局记录 | ⬜ 当前未见统一 Widget Registry 与可放置 Surface | 至少可添加、移动、移除、重启恢复；同一业务数据不复制进小组件 | 隐 2026-11-28 系统壳补充 |
| SYS-044 | **负一屏**：最左主屏继续向右滑 | 独立系统 Surface，承载浮空组件/小组件；与普通桌面页分离，返回手势与页面状态稳定 | MinusOneLayout / Widget refs | 空负一屏仍可返回；组件故障不阻断桌面 | ⬜ 当前 main 未见最终负一屏 Surface | 从最左页右滑稳定进入；返回原页位置；重启/恢复保留布局 | 隐 2026-11-28 系统壳补充；既有桌面原意 |
| SYS-045 | **新 App 默认落位规则**：设置→主屏幕与 Dock→桌面布局/新增 App | 新登记 App 按同一设置选择“仅应用抽屉”或“主屏＋应用抽屉”；默认策略、空位选择及用户后续移动由统一布局服务执行 | NewAppPlacement + AppRegistry | 主屏无空位时保留在抽屉并给出稳定状态，不覆盖已有项目 | 🟨 `NewAppPlacement` 字段与设置 UI 已有，桌面真实落位未接通 | 新增测试 App 后落位符合所选规则；切设置不追改既有布局；备份恢复一致 | 隐 2026-11-28 系统壳补充；Q42/Q44 |


## 3. 聊天、Conversation Archive、统一 Tool 流程

> 裁决源：P12/P14/P19/P20/P25/P26、P179–P212、P226/P228/P229、P256/P257/P266。  
> 已有强底座：RikkaHub Conversation tree、Provider adapters、Tool part、fork/regenerate；InfoSET 已补表情包、拼拼乐、稳定 partId、精确引用、模型自主分气泡、单时间线、Archive Browser、拍一拍、结构化问卷。

| ID | 功能 / 入口与层级 | 具体行为 / 业务对象 | 数据、Tool、权限 | 异常 / 备份恢复 | 当前状态与代码证据 | 验收标准 | 裁决 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| CHAT-001 | **单一 Aire 时间线**：桌面→聊天 | 用户只见一条长期时间线；旧 Conversation 保留底层兼容，不提供常驻“新聊天” | \`infoset.primaryConversationId\` / Conversation Archive | 迁移优先承接旧 lastConversationId；旧会话不删除 | ✅ 已实现。PR #10，main 曾至 \`612925d...\`，现 main 继承；\`ChatPage\` 单时间线壳 | 冷启动始终回主时间线；旧会话仍可搜索定位 | Q12/P183 |
| CHAT-002 | **聊天 Archive 浏览**：聊天设置→聊天记录搜索 | 全文、日期、图片/视频/文件/链接分类；命中携 conversation/node/message/part 定位 | MessageFtsManager + ArchiveBrowser | 附件不硬塞文本 FTS；旧分支命中先切分支再定位 | ✅ 已实现。PR #24 已合并，ArchiveBrowserTest | 日期与附件分类均能精确落到原消息/part；归档分支也可找 | P188/P226 |
| CHAT-003 | **表情包素材库与发送**：聊天☺；设置数据管理→表情包库 | 多选导入、素材排序/移动/删除；发送时复制 UPLOAD 聊天副本，原 STICKERS 不受消息删除影响 | ManagedFile/STICKERS/UPLOAD | 素材删除不误删历史聊天副本；消息删不误删素材 | ✅ 已实现。PR #1–#3；\`StickerMessageLifecycleTest\`、\`BackupAttachmentFoldersTest\`；真机主链路通过 | 导入→光标插入→发送→整理排序→备份恢复全链可用 | 已有快速功能成果 |
| CHAT-004 | **“拼拼乐”多条用户气泡**：输入框 ↑ 长按/拖到时钟松手 | 每次只落一条独立 user message，不请求模型；最后普通发送再启动一次模型 turn | ConversationInbox / ChatService answer=false | 松在间隙/外部无操作；空输入拒绝；同会话最多一个生成任务 | ✅ 已实现，手势 PR #4 已合，main \`eb27f121...\`；命中纯函数测试＋真机修复 | 连续 3 条均有独立 messageId，仅最后触发一次 Provider；可分别编辑/删 | 既有用户明确交互 |
| CHAT-005 | **模型自主分气泡**：聊天 App 设置开关 | 模型按 \`<message_break/>\` 自主断点；1–5 段；代码/表格/列表等非法位置不切；原字符串保留，UI 派生段 | MessageBreakContractTransformer | 非法标签 fallback 单气泡；流式半标签不丢字；超段数并入末段 | ✅ 已实现。PR #9，main \`ad8aa06...\`；16 类测试 | 关闭开关原样单气泡；开启后断点稳定、刷新不漂、Provider 历史不被 UI 改写 | 快速功能后续实现 |
| CHAT-006 | **稳定 partId**：所有 UIMessagePart | 文本/图片/文档/推理/工具及嵌套输出均有稳定身份；旧消息用 messageId+path 确定性补齐 | UIMessagePart.partId / fillPartIds | 旧数据不需一次性 DB migration；编辑分支清除复制 ID 再分配 | ✅ 已实现。PR #5/#6，main \`e19a4b0...\`；序列化/嵌套/分支测试 | 旧存档多次加载 ID 不变；part 重排后引用仍命中 | P180 基础依赖 |
| CHAT-007 | **精确回复整条/单气泡**：消息长按/左滑 | ReplyReference 保存目标 messageId + targetPartId/index + speaker + 摘要 snapshot；Provider 请求时投影引用 | UIMessageAnnotation.ReplyReference / ReplyReferenceTransformer | 目标/part 删除 fallback snapshot；正文 Archive 不污染 | ✅ 已实现。PR #1 + partId 迁移；\`ReplyReferenceTransformerTest\` | 整条、单气泡、取消、历史回看、删除目标均可用 | P194 前置 |
| CHAT-008 | **跨分支引用定位**：点历史引用 | 完整 messageNodes 树中定位目标分支/part，先切 selectIndex 再滚动 | Conversation.locateReplyTarget | 目标不存在只显示 snapshot，不空跳 | ✅ 已实现于稳定 partId 节点；真实“分页存储层”尚未出现 | 从当前支路点击另支路引用能自动切过去并高亮正确 part | P228/P194 |
| CHAT-009 | **引用摘要长度与字素安全** | 整条/气泡引用最多 25 Unicode grapheme，省略号计 1；emoji 不截半 | excerpt/snapshot | 旧超长 snapshot 投影前再压缩 | ✅ 已实现。PR #8，main \`194bcf2...\` | 119/120/121、emoji 边界测试一致 | 用户后续补充 |
| CHAT-010 | **消息操作手势**：长按/左滑/双击 | 长按菜单：复制、收藏、重生成、引用、翻译、编辑、分支、删除；左滑四分之一引用；双击原文预览 | ChatPage presentation | 手势竞争需真机持续回归；文字选择不应被抢 | 🟨 主要已实现于单时间线壳；最终菜单需随 P201/P212 新“隐藏/永久删除”重排 | 长按/双击/左滑互不误触；永久删除需另确认 | P201/P212 |
| CHAT-011 | **Regenerate 多版本**：同一 Aire 回复槽位左右切换 | 同一个回复位置保留多个 responseVersionId；仅切显示不改已有后续 | ResponseVersion / branch pointer | 老版本不被覆盖；备份保留 | 🟨 RikkaHub 已有 regenerate/fork 树基础；P179 指定的“同槽左右切换版本”最终 UI/身份需核对实现 | 重生成 3 次可左右切；每版原文独立；现有后续不漂移 | P179/P182 |
| CHAT-012 | **Fork 任意消息/精确气泡**：消息菜单→创建分支 | 整消息可分叉；单气泡锚点新分支仅继承截至该气泡内容，原 UIMessage 不拆 turn | ForkAnchor(parentMessageId,bubble/partId) | 不把目标气泡后的同消息内容带进新分支上下文 | ⬜ 最终“气泡级截断上下文”未实现；现有 fork 仅基础路径 | 对 3 气泡消息从第 2 气泡 Fork，新分支模型只见前两段；原消息不变 | P180/P181 |
| CHAT-013 | **轻量分支切换**：有分叉的消息处切换 | 主聊天仍单时间线；不把树画布当首页 | Branch/selectIndex | 切换分支不重写其他分支 | 软件模式与 InfoOS 共用聊天页；仅在有记录的分叉点显示贴边同色虚线气泡和当前路线名。点击后旧路线先退、目标路线再入，Aire 向左、用户向右；顶栏和输入栏原位。切换只读取目标会话，参考册 §03.8 v3 | 分叉点即可切支路，主页面始终保持单线阅读 | P183 |
| CHAT-014 | **分支上下文隔离＋共享忆脉** | 当前请求只取祖先+本支原文；其他支只经长期原子按预算召回 | branch history + Context Composer | 不能因为共享记忆把其他支全文塞进上下文 | 🟨 branch 基础＋忆脉均已有；需写集成验收锁 P184 语义 | 对旁支放独有大段文本，当前支请求中不出现，除非忆脉合法召回原子 | P184 |
| CHAT-015 | **Join Point 合流**：消息/分支操作 | 选一支为主线，另一支归档；生成简短 JoinSummary；主线插可折叠合流事件；隐/Aire 均可发起 | JoinEvent / JoinSummary / Tool | 不撤销旁支已真实完成的 App 操作；私密内容摘要封存 | ⬜ 未实现 | 合流后默认时间线只见主线＋折叠记录；旁支 Archive 完整可找 | P185/P186/P191/P192 |
| CHAT-016 | **分支归档而非删除** | 不需要支路仅隐藏，完整历史、引用、版本保留 | Branch.status=archived | 归档可恢复；搜索仍可命中并标路径 | 🟨 RikkaHub 树数据可保留；最终 archive 操作/搜索标签需补 | 归档后主时间线消失，Archive Search 仍准确定位 | P187/P188 |
| CHAT-017 | **分支可选命名** | 默认不要求命名；隐/Aire 需要时手填标题 | branch title nullable | 空名仍可通过顺序/起点识别 | ⬜ 最终可见功能未实现 | 新分支无弹窗强迫命名；后续可改名且不改 branchId | P193 |
| CHAT-018 | **消息直接订正**：消息→编辑→直接订正 | 保持 messageId/原发送时间；显示修正文；底层保留可追溯修订，不冒充模型过去见过修正版 | MessageRevision | 原主线模型历史与修正版投影分开 | 软件模式与 InfoOS 共用气泡长按菜单的「编辑」。普通点发送键保存本地订正，允许无模型时保存；保留消息 ID、发送时间和模型历史原文。 | 订正错字后旧模型历史可回放；时间不变 | P189 |
| CHAT-019 | **编辑后重新生成 / 从此处重新回复** | 改旧消息后保留原后续；新文本作为新分支上下文起点 | Revision + Branch | 不批量重算/覆盖原后续 | 🟨 现有编辑/fork 可复用；P190 双动作最终 UI 需对齐 | 原主线原样留；新分支从修正文产生新回复 | P189/P190 |
| CHAT-020 | **跨分支精确引用简洁显示** | 只展示被选小段原文，不强制显示路径树/大预览 | source message/version/part ref + visible excerpt | 原文永久删除后 quotedText 必须失效 | 🟨 精确引用已有；跨分支“简洁引用＋删除联动”需补 | 旁支引用可在当前支发送；可见只是一小段；删除源后变占位 | P194/P208 |
| CHAT-021 | **拍一拍**：消息/头像轻互动入口 | 短暂动效＋一条结构化 life event，不增加 UIMessage 模型回合；可选择不触发回复 | InfoSET life_event Notice / ChatService.postTap | 连续拍不被通知去重；模型回复可选 | ✅ 已实现。PR #25 合入 main \`e2144ea...\`，life event tests | 连续 3 次事件 ID 独立；Archive 可恢复；不算普通消息 turn | P195 |
| CHAT-022 | **结构化问卷对象** | 单选、多选、排序、滑杆、自由填写、自定义答案；题/选项/回答稳定 ID | InfoSetQuestionnaire Notice；\`infoset_questionnaire_present/answer\` | 对错误 recipient 拒绝；类型归一化；Archive 跨分支可找 | ✅ 数据/Tool 已实现，PR #26＝当前 main \`03edcbf...\`; QuestionnaireToolsTest | AI 出题/作答结构可序列化并恢复；D 自定义答案保持 | P196/P197 基础 |
| CHAT-023 | **问卷 Draft/Review→正式发送** | Aire 为主可主动出题；卡先“递到聊天”检查错字/选项/已填内容，不触发回复；正式发送才成为一次聊天事件；提交答案固定 | FormCardDraft/Committed/AnswerSubmission | 刷新能找回未发送草稿；正式提交后不可直接改答案 | ⬜/🟨 main 有结构化问卷 Tool，**尚未实现 P198/P205 的 UI 草稿检查态与正式发送生命周期** | 出题后先可编辑且 0 Provider 回合；Commit 后恰好 1 次；已提交答案不可改 | P197/P198/P205 |
| CHAT-024 | **统一“思考/工具过程”入口** | 一条顶级入口聚合可展示思考状态与所有 Tool；默认步骤一行摘要，点开详情 | TaskExecution/ToolStep | 不伪造不可见 CoT；Vault/未来信仅安全高层状态 | 🟨 RikkaHub 已有 Tool parts/详情，P19/P25 的唯一聚合过程容器与完整任务树尚未成型 | 同一轮 5 个工具只出现 1 个过程入口；逐层可看每步 | P12/P14/P19/P25 |
| CHAT-025 | **嵌套任务/工具树** | 支持“今日晚安→查看隐私库→查看 intent…”任意深度 parentStepId；结果卡与 ToolStep 分离 | TaskExecution/ProcessGroup stable stepId | 多层失败保留真实顺序、状态和父子；不重复写业务对象 | ⬜ 未实现最终通用树 | 三层以上工具链可折叠展开，顺序/时间/状态准确 | P26/P207 |
| CHAT-026 | **跨 App 对象结果摘要卡** | 新建、查看、修改等操作都可产生轻量可点摘要；聊天内先只读预览，再进所属 App 权威详情/编辑器 | ObjectResultCard + ObjectRef | 私密字段封存；引用不可用用统一占位 | ⬜ 尚无统一 ObjectResultCard 框架 | Tool 创建 Task 后出现一张摘要；点开先 Preview，编辑跳 Task App；不复制数据 | P14/P20/P199/P206 |
| CHAT-027 | **统一 InfoSET App Tool 总线** | 聊天不模拟“打开每个伪 OS App”，而是通过统一 Tool 调各 App 公共业务操作 | ChatToolFactory / App service tools / capability | Tool 不可用返回统一 ExecutionStatus；不强制页面跳转 | 🟨 ChatToolFactory/MCP/本地 Tool 基座已有；多数新 App 尚无业务 Tool | 任意已实现 App 的核心低风险操作可被聊天直接调用，同一权限/数据事实源 | P12 |
| CHAT-028 | **Tool 风险确认策略** | 低风险可逆操作授权后直接执行；敏感/不可逆按具体 Action 要确认；永久删除逐件确认 | ToolRiskPolicy/ConfirmationEvent | 拒绝确认不执行；重试不可绕过确认 | ⬜ Daddy capability 有权限基础，通用 P200/P212 风险策略层未完整实现 | 删除 3 件永久对象必须 3 次具体确认；普通改状态无多余弹窗 | P200/P212 |
| CHAT-029 | **聊天消息多表情回应** | 同一参与者可对同一条聊天消息同时挂多个不同 emoji；可追加/取消，气泡下聚合展示并可查看谁选了什么 | MessageReaction(messageId/partId, actorId, emoji) + ReactionEvent | 不新增模型回合；不改正文；与「此刻」每 actor/post 单一 Reaction 语义分开 | ⬜ 2026-11-29 确认要做，待排期 | 同一 actor 连续选 💙/🍰/🍦 后三种同时保留；取消其中一个不影响其余；备份恢复一致 | 关系交互补充 |
| CHAT-029 | **消息隐藏**：消息菜单→隐藏 | 从当前普通时间线移走；Archive 正文和关系仍保留 | message visibility state | 隐藏不等于忆脉排除（未裁决）；可恢复 | ⬜ 未实现最终语义 | 隐藏后主时间线不见，Archive Search 仍能找到 | P201 |
| CHAT-030 | **消息永久删除**：消息菜单→永久删除→逐件确认 | 真正清理正文；保留不含正文 tombstone/messageId 维系分支引用；普通搜索不返回 | tombstone + delete cascade | 必须移除只由该消息派生的索引/摘要/缓存/忆脉投递；独立 App 已完成操作不自动撤销 | ⬜ 未实现 | 删除后 Archive/引用/忆脉/缓存均无法重现正文；关系结构仍不崩 | P201/P208/P212 |
| CHAT-031 | **引用目标永久删除占位** | 其他分支引用仅显示“原文已删除”，缓存 quotedText/snapshot 一并失效 | ReferenceRenderer / tombstone | 不允许 snapshot 泄露旧原文 | ⬜ 当前 ReplyReference 的 snapshot fallback 与此新裁决冲突，需专门迁移 | 永久删源后所有旧引用立即只剩占位；隐藏源仍可按原规则 | P208 |
| CHAT-032 | **当前聊天主模型手动切换**：输入框左侧模型按钮 | 隐主动选择当前聊天主模型；不改标题/OCR/记忆等操作候选池 | conversation/chat model preference | 在途步骤遵 P268 快照，不被中途按钮强切 | ✅/🟨 输入框左侧模型入口已实现且真机用过；需与 P264 Operation candidate pool 正式解耦验收 | 切聊天模型只影响下一聊天生成，不改变 OCR/标题候选集合 | P264/P266 |
| CHAT-033 | **运行状态显示实际模型名**：当前消息/页面轻量状态 | 生成、恢复、等待中显示本次实际 chosen model name | TaskExecution/ModelAttempt | 模型切换后状态跟随真实 attempt | ⬜/🟨 现有顶栏有“当前处理状态”，未核到 P266 要求的实际模型名接线 | 主脑→备用→主脑过程每步显示真实使用模型 | P266 |
| CHAT-034 | **消息调用详情**：点相应消息详情 | 来源 Provider/模型、获授权上下文信息、input/output/cached/cache-write/reasoning token、缓存命中、时间点、耗时、估算费用 | UsageRecord + ContextCheckpoint + ModelAttempt | Provider 不返回的字段显示未知，不伪造；私密 Tool 内容继续封存 | 🟨 很多字段已经存在：Context Composer/Usage telemetry 和单消息详情已上线，context UUID 挤压也真机修过；缺 ModelAttempt/精确多步骤关联与 P266 全字段统一 | 一条真实 API 回复可核对 Provider/模型/Token/cache/time/cost；无字段明确缺失 | Q34/P266 |
| CHAT-035 | **成功/失败结果去重** | 一次跨 App operation 只在发起位置显示一条成功/失败；其他 App 静默刷新真实数据 | operationId / ExecutionStatus | 不删除 ActivityEvent/ToolStep/流水等事实记录 | ⬜ 通用 operation 结果层未实现 | 一次购物影响 3 App 只弹 1 条结果，三个业务页都更新 | P235 |

## 4. 忆脉、记忆之宇与上下文连续性

> “忆脉”是后端连续性系统工作名；“记忆之宇”是独立可见 App。Conversation Archive 原文始终是聊天事实源；MemoryAtom 是结构化长期记忆，不覆盖 Archive。

| ID | 功能 / 入口与层级 | 具体行为 / 业务对象 | 数据、Tool、权限 | 异常 / 备份恢复 | 当前状态与代码证据 | 验收标准 | 裁决 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| MEM-001 | **记忆之宇独立 App 入口**：桌面→记忆之宇 | 可见记忆管理/观察入口，与“忆脉”后台分工 | app route / current assistant | 无记忆时空状态，不造假记录 | ✅ 桌面入口 PR #12 合入；设置/Dock/文件夹能识别 Surface | 桌面可进、返回桌面；数据来自同一 memory repo | Q17/Q23/P161 |
| MEM-002 | **Conversation Archive 原文事实源** | 原始消息、分支、工具、附件保留；记忆/摘要/索引均不得改写历史 | Conversation Room data | 业务派生失效可重建，原文仍在；永久删除按 CHAT-030 例外 | ✅ 成熟底座，贯穿 Context/Memory/Archive tests | 原子编辑、整理、checkpoint 均不改 Archive 原消息 | ADR-0003/P184 |
| MEM-003 | **稀疏原子记忆存储** | 最小稳定 id＋statement；时间/人物/地点/主题/事件/感想等允许 null；导入时间与发生时间分离 | \`memory_atom\` Room v37 | 旧未知 occurredAt 保持 null；导入不伪造时间 | ✅ PR #13，main \`ad22932...\`；Room schema/DAO/instrumentation | 写入最小一句即可；备份恢复 ID/空字段稳定 | Q25–Q29/P161–P169 基础 |
| MEM-004 | **Markdown 兼容导入/投影** | 旧记忆文件可导入原子；Markdown 作为兼容/文档投影，不再与原子双真源注入 | MarkdownMemoryImporter | 重复同步稳定 ID；保留首次 importedAt、召回统计/状态 | ✅ 已实现并测试 | 同一 Markdown 重导不复制原子；删源只处理对应投影 | 记忆开发记录 |
| MEM-005 | **被动浮现** | 每轮按 cue/预算自动送少量相关原子；不计 deliberate recall 次数 | AtomicMemoryRecallEngine，trace mode PASSIVE_SURFACE | 无匹配允许为空；休眠原子弱提示不过滤错误 | ✅ PR #22 已合，Room v39 surface_count/last_surfaced_at | 被动注入后 recall count 不增加；Inspector 可区分模式 | Q17/P184；术语校准 |
| MEM-006 | **主动召回 Tool** | Aire 明确按关键词/逐字/日期/人物/主题/conversation 等搜索原子＋Archive | \`memory_recall\` / ActiveMemoryRecallTools | 权限/私密过滤；结果过大按预算 | ✅ PR #22 已合；ActiveMemoryRecallTools/测试存在 | 主动 recall 会登记 deliberate 轨迹；可展开来源原文 | Q17/P184 |
| MEM-007 | **Recall Inspector**：记忆之宇→召回检查 | 测试 cue、真实聊天 trace、候选排名/分数/来源/过滤原因/注入/token/反馈 | recall trace/candidate | 反馈幂等；无轨迹有清晰空态 | ✅ PR #13，\`MemoryRecallInspectorPage.kt\`；DAO/引擎测试 | 可从一条真实聊天看完整候选→过滤→注入链 | Q17 |
| MEM-008 | **淡忘/休眠/强提示唤醒** | activation 降低或 DORMANT，不删 Archive；强线索可再浮现 | atom state/activation | 休眠不是永久删除；恢复后统计保持 | 🟨 数据/Recall Engine 已支持 DORMANT 强提示；完整衰减调度/可视控制未全核验 | 降低激活后弱 cue 不出，强 cue 能唤醒，同源原文始终在 | 记忆开发路线 |
| MEM-009 | **Aire 主动写/改长期原子** | 日常默认“想记就能直接记”，不逐条弹用户审核；仍保存来源、版本与审计 | MEMORY_WRITE / atomic repository | 禁止无来源编造；冲突/版本可回退 | 🟨 现有 MemoryTools 主要管理 Markdown 文件；原子层有 repository，**面向 Aire 的最终直接 atom write/update Tool 闭环需核验/补齐** | Aire 可在聊天后直接新增可靠原子并在记忆之宇立刻看到；不需每条人类批准 | Q28/P162/P163 |
| MEM-010 | **低成本自动整理调度** | 日常轻筛＋后台集中整理＋Aire 可主动触发；条件可按累计消息/时间；机械提取交 memory/fast model | MemoryConsolidationScheduler / memoryModel | 模型不可用保留待处理，不阻塞聊天；候选不凭空补事实 | 🟨 Scheduler/Consolidator 已存在；Q29 的可配置轮次/间隔与直接写入策略需补 | 配置 N 条/时间后只触发一次整理；主动触发可见；费用记 usage | Q26/Q29 |
| MEM-011 | **Context Composer token 预算** | Core Bond / Current Shared State / Optional Recall / Tool Contract / Recent Raw 分块组装；按 token 预算而非固定消息数 | ContextComposer / Assistant context budgets | 超预算稳定回落；保留最低轮次/最近 checkpoint | ✅ Context Composer v1 已实现并持续回归 | 对长聊每轮不超预算，块构成/估算可在详情核对 | Q17/ADR-0003 |
| MEM-012 | **Checkpoint / 自动续接** | 长聊自动生成压缩检查点，作为上下文派生接续点；原文 Archive 不删 | compression/checkpoint | Provider 长度错误可见；压缩失败不沉默 | 🟨 旧 RikkaHub 自动压缩仍实际启用；设置需迁到记忆之宇唯一入口并去重复 UI | 到阈值产生 checkpoint；之后请求不重复塞早期全文；原文仍可查 | Q17；设置源码审计 |
| MEM-013 | **忆脉设置归巢**：记忆之宇→忆脉/自动续接/高级 | Context budget、Checkpoint、自动续接、原子、浮现、主动召回、Inspector 均在此唯一编辑/观察；聊天/Aire 与智能仅状态深链 | memory settings | 旧 contextMessageLimit/autoCompress/maxTokens 兼容迁移，不双截断 | 🟧/🟨 部分设置已从普通助手页收敛（PR #23）；仍有旧字段/自动压缩入口需彻底迁移 | 全局只剩一套上下文/记忆运行设置；旧备份非零限制被正确迁移 | Q17＋Q31；源码审计 |
| MEM-014 | **3D 全局记忆星图**：记忆之宇首页 | 可旋转缩放；全局→星系→星星；未归系原子作为游离星 | Galaxy/visual projection | 低性能需可降级但不改业务原子 | ⬜ 当前仅观察/Inspector 页面，无 3D 星图 | 100+ 原子可旋转缩放；点击真实星系/游离星；不造假节点 | P161/P164–P166 |
| MEM-015 | **星系自动分类＋双方可调整** | Aire 自动归类；隐/Aire 均可改成员与修饰 | Galaxy + GalaxyMembership | 分类失败保留原子为游离星 | ⬜ 未实现最终 Galaxy 数据层/UI | 自动归系后可手动移入/移出，不改原子正文 | P162 |
| MEM-016 | **原子多星系成员** | 同一个 atom 可属于任意多个星系，所有位置指同一 MemoryAtom | many-to-many membership | 删除一个 membership 不删 atom | ⬜ 未实现 Galaxy membership | 同原子出现在 3 星系，编辑一次三处同步 | Q25/P167 |
| MEM-017 | **星图语义视觉** | 星系颜色区分；星大小或亮度示重要性；连线只表示真实 MemoryRelation | MemoryRelation / importance projection | 无 relation 不画“假关联” | ⬜ 功能目标已定，视觉通道细节待未来美化 | 修改 importance 只改变投影；删 relation 连线消失 | P168 |
| MEM-018 | **星星详情与直接编辑** | 详情首版只需标题、正文、日期、编辑入口；隐/Aire 都能改 atom，不改 Archive | atom editor | sourceRef 保留；编辑冲突需版本/回退 | ⬜ 原子底层有，3D 详情/编辑 Surface 未实现 | 从星星进详情→改正文→所有星系同步，Archive 原文不变 | P163/P169 |
| MEM-019 | **永久删除聊天后的记忆失效** | 删除原消息后，以它为唯一来源的 atom 失效/待清理；多来源 atom 移除已删 sourceRef 并重建派生 | source graph invalidation | 不允许旧摘要/索引/缓存再次投递删除正文 | ⬜ 当前记忆链未与 CHAT-030 永久删除语义打通 | 删除源消息后下一次 Context Composer/recall 不再出现其独有事实 | P201 |
| MEM-020 | **记忆整屋迁移/恢复** | 原子、surface/recall trace、candidate、状态、统计随 Room snapshot 恢复 | BackupManager Room v37/v39 | 历史 schema 34→…逐级 migration | ✅ 云端 emulator 实测：PR #14，main \`a86cebe...\`，11 tests 0 fail；后续 memory suite 14/14 | 卸载/恢复后 atom ID、null 时间、trace、count 均稳定 | P223–P225 共同备份规则 |


## 5. 「此刻」：Mood / Moment / 动态

> 正式一级 App 名为「此刻」；“留言板”“此刻＋动态”仅是历史描述。动态是核心，顶部双人状态是共享状态入口。  
> 当前 main 已包含 PR #27 的 SharedState（Mood＋Moment）核心与 PR #28 重做后的 DynamicPost 核心；旧“留言板”建模已从最终 diff 清除。**最终「此刻」App 页面、顶部双人状态 UI、草稿箱/定时发布页面仍未实现。**

| ID | 功能 / 入口与层级 | 具体行为 / 业务对象 | 数据、Tool、权限 | 异常 / 备份恢复 | 当前状态与代码证据 | 验收标准 | 裁决 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| NOW-001 | **「此刻」独立 App**：InfoOS 桌面→此刻 | 首页以动态时间线为主体，顶部显示隐/Aire 双人状态；不再设“留言板”一级页签 | appId + DynamicPost + SharedState | 无动态/状态分别为空态，不造假内容 | ⬜ 数据核心已进 main，**最终 App/页面入口未实现** | 桌面可进；首页中心为动态流，顶部双状态；无“留言板”主入口 | P29/P31/P34 |
| NOW-002 | **隐的 Mood 当前状态**：此刻顶部→隐状态区 | 独立 Mood 对象；预设心情或自由输入；强度可选 | SharedState/Mood actor=隐 | 过期自动失效；历史保留 | 🟨 **Room v40 / Repository 已进 main**；最终顶部状态 UI 未实现 | 设置后顶部即时显示；过期后消失但历史可查 | P35/P36/P40/P42 |
| NOW-003 | **Aire 的 Mood 当前状态**：此刻顶部→Aire 状态区；Aire Tool | Aire 只能直接改自己的 Mood；可进入 CURRENT_SHARED_STATE | SharedState Tool / actor guard | 越权改隐状态拒绝；模型不可用不伪造更新 | 🟨 **`infoset_shared_state` Tool、actor guard、context 注入已进 main**；顶部 UI 未实现 | Aire Tool 更新后 UI 同源刷新；不能修改隐的状态 | P36/P40 |
| NOW-004 | **隐的 Moment「此刻」**：同一状态编辑页 | 与 Mood 分开的即时“正在做/想什么”短状态对象 | Moment stable ID / actor=隐 | 到期清空当前视图，历史保留 | 🟨 **Moment 独立状态对象已进 main**；最终编辑页未实现 | Mood 不变时只改 Moment 正文，两个对象仍各自有 ID | P30/P35 |
| NOW-005 | **Aire 的 Moment「此刻」**：状态编辑/Tool | Aire 自主写自己的 Moment，供此刻 App/聊天顶部同源读取 | SharedState Tool | 越权/失败不生成假状态 | 🟨 **Aire Moment Tool 核心已进 main**；此刻/聊天顶部展示未接 | Tool 写 Moment 后此刻顶部与聊天快捷入口同时显示 | P30/P36 |
| NOW-006 | **Mood+Moment 同一编辑页**：点自己的顶部状态→编辑 | 同页维护本人两类独立对象，不将正文合并成一字段 | SharedState editor | 只改一项时另一项正文保持原值 | ⬜ 最终编辑 UI 未实现；底层 Mood/Moment 对象已就绪 | 同一编辑页可分别改 Mood/Moment；保存后两个对象 ID/正文独立 | P35/P41 |
| NOW-007 | **一次持续时间控制两状态** | 编辑时只选一次 duration；即便只更新其中一个，Mood/Moment 两者都按本次时长重新计时 | validUntil/expectedEnd for both | duration 缺失默认上次值；非法值拒绝 | ✅ **SharedState Repository 已实现单项更新保留另一正文＋双状态同步重计时** | 只改 Mood 后 Moment 文本不变但到期时间同步刷新 | P37/P41/P46 |
| NOW-008 | **持续时间默认上次值** | 下次编辑默认上一次 duration，用户可本次修改 | LastStateDurationPreference | 无历史时用实现默认并记录 | ✅ **最近一次 duration 复用逻辑已进 main**；最终 UI 控件待接 | 连续两次打开编辑器默认值一致；修改后下次采用新值 | P47 |
| NOW-009 | **状态到期＋历史** | 到期后顶部不显示当前值，历史保留作者/起止/更新时间/真实值 | SharedStateHistory | 后台未运行时重开按真实时间对账失效 | 🟨 **current/history/expiry 数据与测试已进 main**；历史 UI 未实现 | 过期后顶部空，历史仍完整，重启不“续命” | P42 |
| NOW-010 | **状态详情/历史**：点此刻首页某人的状态区 | 查看该人的 Mood/Moment 当前与历史；只能编辑自己 | read permission + actor guard | 对方无历史空态 | ⬜ 最终状态详情/历史页面未实现；底层历史查询可复用 | 点隐/Aire分别看到对应历史；编辑权限按作者 | P48 |
| NOW-011 | **聊天顶部 Aire 状态快捷入口**：聊天左上 Aire 状态→短弹层 | 先显示简短当前状态，再提供“前往此刻” | same SharedState ObjectRef | 状态过期时弹层显示空/无当前状态，不缓存旧值 | ⬜/🟨 聊天顶栏已有状态位置基础；SharedState 已进 main，短弹层/深链未接 | 此刻更新后聊天无需复制数据即可刷新；点可跳 App | P32/P43 |
| NOW-012 | **动态 Post 立即发布**：此刻首页→发布 | 可文字＋图片/视频等媒体＋跨 App 对象引用；发布后稳定 postId/publishedAt | DynamicPost + MediaAsset/ObjectRef | 跨 App 引用按 P234 安全占位；事务失败回滚 | 🟨 软件首屏可发布文字并读取真实已发动态（#43）；媒体和跨 App 对象发布 UI 待接。 | 一帖混合文字+媒体+对象引用，引用不复制业务正本 | P38/P39 |
| NOW-013 | **动态草稿箱**：此刻→草稿箱（二级） | 未发布 Post 草稿可保存、继续编辑 | Post.status=draft | 崩溃/重启后草稿仍在；不触发互动/模型 | 🟨 **draft 生命周期与持久化已进 main**；草稿箱页面未实现 | 草稿不出现在公开流；重启可续写 | P39/P45 |
| NOW-014 | **动态定时发布页**：此刻→定时发布（二级） | ScheduledPost 列表；正式发布前正文、附件、时间均可改；可取消→草稿 | Post.status=scheduled + scheduler | 修改排程必须取消旧 occurrence，避免重复发布 | 🟨 **scheduled 编辑/附件保留/显式 cancel_schedule/原创建时区已进 main**；列表页与系统 scheduler 未接 | 连续改 3 次发布时间最终只发布一次；取消后回草稿 | P39/P45/P51 |
| NOW-015 | **逾期 ScheduledPost 恢复发布一次** | 手机停用/恢复时，已到时且未发布的 Post 自动发布一次，记录真实 publishedAt | schedule occurrence stable ID | 幂等，已发布不得重复；原 scheduledAt 保留元数据 | 🟨 **Repository 已实现 due→实际 publishedAt 的幂等单次发布**；启动/恢复 scheduler 尚未接 | 备份后跨过发布时间恢复，只新增 1 次发布；时间线按实际发布时间 | P249/P253 |
| NOW-016 | **动态时间线排序** | 已发布 Post 按真实 publishedAt 排列，逾期补发不插回旧计划位置 | publishedAt | scheduledAt 只供履历，不篡改排序 | ✅ **DAO 时间线查询已按真实 publishedAt 排序** | 补发帖出现在真实发布时点位置 | P253 |
| NOW-017 | **点赞/表情统一 Reaction** | 轻点＝默认点赞；长按＝选择表情；每 actor/post 当前仅 1 个 Reaction | Reaction(postId,actorId,type) | 切换表情更新同一当前关系，不并行堆多条 | 🟨 **每 actor/post 单一 Reaction 数据/Tool 已进 main**；轻点/长按 UI 未实现 | 连续点赞→换表情最终只一条当前 Reaction | P44/P50 |
| NOW-018 | **取消 Reaction** | 再点当前回应即取消 | Reaction delete/clear + optional InteractionEvent | 幂等重复取消不报错/不负数 | 🟨 **Reaction 清除 Tool/Repository 已实现**；UI 未实现 | 点同回应两次回无回应；历史若保留只记真实事件 | P202 |
| NOW-019 | **收藏动态** | Favorite 独立于 Reaction | Favorite(postId,actorId) | 重复收藏幂等 | 🟨 **Favorite 独立当前状态与 Tool 已进 main**；UI 未实现 | 收藏/取消不改变 Reaction/评论 | P44 |
| NOW-020 | **首层评论**：Post→评论区 | 首页显示首层 Comment；正文发表后固定 | Comment stable ID + authorId | 发布失败不插空评论 | 🟨 Infoset 软件详情支持发表首层评论；首页显示有效评论总数。模拟器验收见 #44。InfoOS 独立入口仍待接。 | 首层评论按真实时间呈现 | P44/P49/P210 |
| NOW-021 | **多轮回复串**：首层评论→查看回复 | parentCommentId 支持持续多轮接话；UI 不必首页展开整棵树 | Comment parent chain | 父评论删除的子回复具体展示尚未裁决，需安全保留关系 | 🟨 Infoset 软件详情支持按父互动 ID 回复，已删除父评论保留占位；模拟器验证回复落到原评论，返回首页位置与计数正确（#44）。 | A→B→A→B 至少 4 层可正确归属并回看 | P44/P49 |
| NOW-022 | **评论/回复删除后重发** | 已发表评论正文不直接编辑；要改只能删除后发新 commentId | Comment delete/tombstone | 子回复关系不应误绑到新 ID | 🟨 **删除 comment/reply 保留稳定 tombstone，永久删除 Tool 需 approval**；UI 未实现 | 删除旧评论后重发产生新 ID，旧回复树不被静默挪过去 | P210 |
| NOW-023 | **已发布 Post 正文编辑** | 仅原作者可修改文字；保留原 publishedAt，更新 updatedAt | Post author guard / text revision | 非作者写入拒绝 | 🟨 **author guard＋正文编辑已进 main**；UI 未实现 | 隐无法改 Aire Post；作者改文后附件和首发时间不变 | P203/P209 |
| NOW-024 | **已发布 Post 附件冻结** | 发布时的媒体附件列表固定，不在 Post 编辑中增删替换 | PostMediaMembership | MediaAsset 自身独立删除仍按相册生命周期 | ✅ **已发布 Post Repository 不提供附件替换路径；行为测试锁定附件冻结** | 编辑正文时附件控件只读；删相册原图后 Post 显示图片占位 | P203/P177 |
| NOW-025 | **动态归档/隐藏** | Post 从普通动态流移走，正文/媒体/评论/回复/互动完整保存，可从归档入口回看 | Post.status=archived | 归档不得触发删除 cascade | 🟨 **archive/restore 数据行为已进 main，互动保持**；归档 UI 未实现 | 归档后主流不见，归档页可完整恢复查看 | P204 A |
| NOW-026 | **动态删除** | 删除 Post 正文及其评论/回复；保留不含正文 tombstone 供外部引用占位；不删除相册 MediaAsset | Post tombstone + comment deletion transaction | 高风险按策略确认；跨 App 引用显示“动态已删除” | 🟨 **Post tombstone＋正文/ObjectRef/互动清理＋Tool approval 已进 main**；跨 App 占位 resolver/UI 尚缺 | 删除后搜索/Tool/预览不能重现正文；图片资产仍在相册 | P204 B/P211/P212 |
| NOW-027 | **动态跨 App 删除占位** | 其他 App 的 ObjectRef 保留 postId，只显示“动态已删除” | ReferenceRenderer | 不泄露删除前摘要缓存 | ⬜ 跨 App 删除占位 resolver/UI 未实现；Post tombstone 已可作为后续事实源 | 日历/聊天引用旧 Post 时只见占位且不能打开原文 | P211/P234 |
| NOW-028 | **此刻内部通知类别**：设置→App→此刻→通知 | 新动态、评论、Reaction 等内部通知展示与角标 | internal notification preference | 与 Android channel 独立 | ⬜ 内部通知类别未实现 | 内部通知开关不改 Android 系统 channel | Q19/Q22/P241 |
| NOW-029 | **此刻 Android 外部 Channels**：设置→通知 | 此刻点赞/评论/新动态等真实 NotificationChannel/发送规则 | Android NotificationManager | 用户系统关闭后读取真实关闭状态 | ⬜ Android 外部 Channels 未实现 | Android 系统设置可逐类控制 | Q22/P241，Facebook 图 |
| NOW-030 | **此刻备份恢复** | Mood/Moment 历史、Post 草稿/排程/已发、评论/Reaction/Favorite 全部按稳定 ID 恢复 | Room/Backup | ScheduledPost 恢复按 NOW-015 幂等；Android 权限重申请 | 🟨 **Room v40/v41 整屋备份恢复 instrumentation 已通过（最终 24/24）**；恢复后的排程重建仍依赖 XAPP scheduler | 备份→重装→恢复后状态历史、草稿、互动与排程一致 | P223/P246/P249 |

## 6. 日历、今日纪事与待办

| ID | 功能 / 入口与层级 | 具体行为 / 业务对象 | 数据、Tool、权限 | 异常 / 备份恢复 | 当前状态与代码证据 | 验收标准 | 裁决 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| CAL-001 | **日历独立 App**：桌面→日历 | 默认月视图，可切周视图；共享同一日期/事件对象 | Calendar view projection | 视图切换不复制事件 | ⬜ RikkaHub 有 local CalendarTool，不等于 InfoOS 日历 App | 月/周切换后同一 Event/Task ID 状态一致 | P3/P52 |
| CAL-002 | **日期详情**：月/周→点某天 | 展示当日日程、Task、纪念日/节日、今日纪事 | date projection | 空日期允许空白 | undefined | 任意日期可进入且不自动造内容 | P52 |
| CAL-003 | **日期详情“＋”事项类型菜单** | 先选 Event / Task / Anniversary / 自定义 Festival，再进唯一编辑器 | type router | 取消不创建半对象 | undefined | 各类型只生成一个稳定对象 | P53 |
| CAL-004 | **Event 日程**：日期详情→Event 编辑器 | 创建/改日期时间、提醒、引用；保持 originalTimeZoneId | CalendarEvent | 保存失败回滚；权限相关动作等待 | undefined | 新建/编辑/删除后月周日详情同步 | P53/P57/P251/P255 |
| CAL-005 | **Task 在日历自动投影** | 所有有截止日期的 Task 自动出现日历；点开复用待办唯一 Task 编辑器 | Task ObjectRef | 不复制 Task 正本 | undefined | 在 Todo 改 dueAt，Calendar 立即同 ID 更新 | P33 |
| CAL-006 | **公共节日日历源** | 公共节日来自独立来源，不混入自定义“我们的节日” | PublicHolidayCalendar Adapter | 源不可用保留最后成功版本/明确离线；地域策略待实现细化 | undefined | 断源不伪造更新；公共节日与自建对象 ID 类型分开 | P54 |
| CAL-007 | **Anniversary / 我们的节日** | 自定义纪念日/正式 Festival 默认每年同月同日，可选仅一次 | Anniversary/Festival recurrence | 闰日等边缘待实现验证 | undefined | 年重复与 one-shot 均按原创建时区计算 | P54/P64 |
| CAL-008 | **今日纪事候选收藏** | 只有隐/Aire 主动收藏的真实片段才进入某日候选；可来自聊天/原子/日记/动态/相册/Journal | DailyNoteCandidate + sourceRef | 来源删/未恢复显示状态，不复制原文 | undefined | 普通内容不会自动入候选；收藏后候选立即出现 | P58/P59/P66 |
| CAL-009 | **每日正式今日纪事 0..1** | 从候选擢升一条；可零条；不要求每天生成 | DailyNoteSelection | 空日保持空；禁止凭空补纪事 | undefined | 同日最多一条正式 selection | P59 |
| CAL-010 | **今日纪事替换历史** | 可换成另一个候选；旧正式项退回候选，保留选定/替换者与时间历史 | DailyNoteSelectionHistory | 替换失败不丢原 selection | undefined | 连续替换 3 次仍能查看真实选择历史 | P67 |
| CAL-011 | **今日纪事→我们的节日升格** | 隐或 Aire 都可自主升格；标题出现“节”不会自动升格 | Festival create Tool + source DailyNote | 幂等避免重复升格同一 selection | undefined | 主动点/Tool 才创建 Festival，原 DailyNote 仍存在 | P60/P68 |
| CAL-012 | **事项多次提醒**：Event/Task/Anniversary/Festival 编辑器 | 一项可有提前一天/一小时/准时等 0..N ReminderRule | shared Reminder service | 时间变化重算；删源对象停止未来提醒 | undefined | 同一对象 3 条提醒各只有一个 occurrence | P57/P65 |
| CAL-013 | **提醒按创建时区运行** | 所有业务时间保存原 creationZoneId，设备换时区不改原语义 | originalTimeZoneId | 时区数据库变化需保留 IANA ID | undefined | 跨时区旅行后仍按原创建地当地时间触发 | P251/P255 |
| CAL-014 | **错过单次提醒恢复记录** | 过去应触发但未送达的单次提醒只记“已错过”，不恢复时补推 | ReminderDeliveryEvent | 稳定 occurrenceId 判重 | undefined | 跨过提醒后恢复只见 missed record，无 Android 补通知 | P248 |
| CAL-015 | **错过重复周期直接跳过** | 用户原意：“不处理，总之只处理此刻开始之后要提醒”；过去周期不补发、不汇总、不补任务 | recurrence scheduler | 不删除历史真实 delivery event | undefined | 停 30 天后只排未来下一次，不生成 30 条漏提醒 | P252 |
| CAL-016 | **日历内容搜索/定位** | App 内搜索自己的 Event/Anniversary/Festival/纪事，不建跨 App 全文总搜索 | Calendar search | sealed/private refs只显示授权摘要 | undefined | 搜结果点入正确对象；不混入其他 App 正文索引 | P226 |
| CAL-017 | **日历备份/恢复排程** | 恢复业务正本后重建尚有效未完成排程；完成 occurrence 不重复 | SchedulerOccurrenceRecord | 按 sourceObjectId+occurrenceId 幂等 | undefined | 重复导入同备份不重复提醒/事件 | P246 |
| TODO-001 | **待办独立 App**：桌面→待办 | 四个智能列表：今天 / 计划 / 全部 / 已完成 | Task repository | 筛选视图不复制 Task | undefined | 同一 Task 在不同列表显示同一 ID/状态 | P3/P55 |
| TODO-002 | **“今天”规则** | 只含 dueDate=today 或 scheduledFor=today；两者同时命中只显示一次；逾期不自动塞今天 | Task dueAt/scheduledFor | 时区按原对象创建时区 | undefined | 昨日逾期任务不进今天；手动安排今日能进 | P61 |
| TODO-003 | **“计划”含逾期任务** | 逾期任务以较浅视觉展示；不自动完成/归档/删除 | Task overdue projection | UI 变浅不写业务状态 | undefined | 改系统时间/重开后逾期判断一致，数据状态不被改 | P72 |
| TODO-004 | **Task 简单/多层子任务** | 任意 Task 可无子项或有多级 child Task | Task.parentTaskId | 循环 parent 关系拒绝；深层排序稳定 | undefined | 至少 3 层创建/折叠/重启后树结构一致 | P56 |
| TODO-005 | **子项全完成→父项自动完成** | 所有直接子项完成时父项自动完成，递归向上 | task completion transaction | 同事务避免中间半完成 | undefined | 完成最后叶子后全部应完成祖先仅一次 | P62 |
| TODO-006 | **手动完成父项→全部后代完成** | 隐/Aire 勾父任务时，所有未完成 descendants 一并完成，记录各自完成时间/来源 | completion cascade | 失败整体回滚 | undefined | 3 层树手动勾根后全部完成且无重复事件 | P69 |
| TODO-007 | **重开子项→祖先自动重开** | 任一已完成 child 变未完成，相关父/祖先恢复未完成 | reopening cascade | 不影响其他 recurrence occurrence | undefined | 重开一个叶子后对应祖先全部恢复，兄弟保持原状态 | P70 |
| TODO-008 | **重复任务独立实例** | 一条 recurrence rule 生成每次独立 TaskOccurrence，各自完成记录 | RecurrenceRule/TaskOccurrence | 幂等生成；一次完成不改其他次数 | undefined | 每日任务 7 天有 7 个 occurrence/completion state | P63 |
| TODO-009 | **编辑重复任务默认仅本次** | 进入某 occurrence 编辑，默认只改当前实例；“本次以后/全系列”尚未被批准为必需 | occurrence override | 不误改历史/未来 | undefined | 改第 3 次标题后第 2/4 次保持原值 | P71 |
| TODO-010 | **任务归档/删除** | 逾期等任务可由隐/Aire主动归档或删除；不因逾期自动操作 | Task status/delete | 删除高风险级别按最终 ToolRiskPolicy；最近删除细节未定 | undefined | 归档不丢历史；删除行为与引用占位一致 | P72 |
| TODO-011 | **任务多条固定提醒** | 与 Calendar 共用 Reminder 服务，一任务可多个提醒时间 | ReminderRule | 完成/归档/删除停止未来提醒 | undefined | 任务完成后后续提醒不再触发 | P65 |
| TODO-012 | **未完成持续提醒** | 用户可配置持续提醒节奏；不默认无限高频 | ReminderRule repeat-until-complete | 频率/次数/暂停具体 UI 待实现策略；防通知风暴 | undefined | 配置后按节奏触发，完成立刻停止 | P73 |
| TODO-013 | **Task Tool** | Aire 可创建/编辑/完成/重开/安排/提醒 Task，调用与 UI 同一业务服务 | InfoSET App Tool + capability | 高风险删除确认；幂等 operationId | undefined | 聊天 Tool 建 Task 后 Todo/Calendar 同一 ID 可见 | P12/P33/P57 |
| TODO-014 | **Task 跨 App ObjectRef** | 动态/聊天/日历/今日纪事引用 Task 始终显示最新授权状态 | ObjectRef | 删除/未恢复/无权限安全占位 | undefined | 改 Task 标题/完成状态后所有引用实时刷新 | P229/P234 |
| TODO-015 | **Task 恢复排程去重** | 备份/开机恢复只重建有效且未完成 occurrence；历史已完成不再执行 | occurrenceId + scheduler record | 多次启动对账幂等 | undefined | 连续重启 5 次不新增重复任务/提醒 | P246 |
| TODO-016 | **缺 Android 权限时挂起** | 提醒/设备动作需要系统权限而新手机未授予时保留 Task，进入 WaitingForPermission；授权后安全执行一次 | PendingPermission/PendingExecution | 不使用旧设备备份中的“已授权”假状态 | undefined | 恢复后拒通知权限不丢任务；授权后只补该待执行动作一次 | P247/P250 |

## 7. 日记与相册

### 7.1 日记

| ID | 功能 / 入口与层级 | 具体行为 / 业务对象 | 数据、Tool、权限 | 异常 / 备份恢复 | 当前状态与代码证据 | 验收标准 | 裁决 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| DIARY-001 | **日记独立 App**：桌面→日记 | 按日期连续时间线；支持按作者/归属筛选；无记录日期保持空白 | DiaryEntry / authorId / date | 不自动补造“当天写过”；空日仅显示未写 | ⬜ 当前 main 未见独立 Diary App | 连续浏览 7 天，空日真实空白；两位作者可筛 | P5/P11 |
| DIARY-002 | **每作者每天一篇普通日记** | 同一作者同一天只维护一个普通 DiaryEntry；再次写入追加到同一篇 | unique(authorId,date) | 并发写入需事务合并，不建第二篇 | undefined | 同日连续写 3 次仍只有一个 DiaryEntry | P23 |
| DIARY-003 | **当日续写分段** | 每次追加为有稳定 segmentId/appendedAt/text 的段；阅读按真实追加时间分段 | DiaryAppendSegment | 排序按真实时间，不能重写旧 appendedAt | undefined | 同日 3 次续写展示 3 段且顺序/时间正确 | P171 |
| DIARY-004 | **当日任意段落可编辑** | 当天所有 segment 可改文字；原 appendedAt 保持 | segment update | 编辑失败不改变原文/时间 | undefined | 改第 1 段后 appendedAt 不变，不另生成“新日记” | P173 |
| DIARY-005 | **历史日期只读** | 过了当天后普通日记合上/归档；不能补写昨天/前天 | date guard | 设备时区变化按 DiaryEntry 业务日期规则判断，不靠 UI | undefined | 昨日条目无编辑/追加写入口；原文可读 | P17 |
| DIARY-006 | **写今日日记**：日记底部固定入口 | 无当日记录则创建；已有则进入续写 | Diary Tool/editor | 重复点击不造重复 DiaryEntry | undefined | 今天第一次创建，第二次自动进入同一篇追加 | P17/P23 |
| DIARY-007 | **Aire 日记 Tool** | Aire 默认通过 Tool 写自己的今日普通日记，不需要模拟 UI | Diary write/append Tool | 只允许本人作者身份；过去日期写入拒绝 | undefined | 聊天中调用后 App 同日同一篇即时出现 | P17/P36 类权限原则 |
| DIARY-008 | **纯文字普通日记** | 普通日记不承载图片/歌曲/文件/跨 App 物件；多媒体表达归「此刻」 | text only schema | 导入旧多媒体时保留来源或安全迁移，不扩新编辑器 | undefined | 新建页只有文字；附件入口不存在 | P170 |
| DIARY-009 | **日期定位**：日历选择/输入日期→日记时间线 | 日期查询直接跳对应日；空白日期显示未写 | date index | 日期无匹配也应落到正确空日 | undefined | 搜 2026-11-28 能直接定位该日 | P24 |
| DIARY-010 | **关键词搜索**：日记→搜索 | 先显示命中日记列表；打开后显示全部命中位置，可逐个跳转 | Diary FTS/index | 索引损坏可重建，不当正文真源 | undefined | 一篇含同词 4 次，结果页打开后可逐处跳转 | P24/P174 |
| DIARY-011 | **普通日记与 Vault 私密日记完全分离** | 同一天可有普通日记＋多条 Vault 私密日记；只可按日期对照，不要求配对 | DiaryEntry vs PrivateVaultEntry | 普通搜索/导出不得索引 Vault 正文 | ⬜ 日记未实现；Vault 后端另有既有外部能力概念 | 同日两域独立增删；普通导出看不到 Vault 文本 | P11/P18/P213 |
| DIARY-012 | **日记跨 App 引用** | 聊天/今日纪事/动态可引用普通 DiaryEntry；只显示最新获授权摘要 | ObjectRef | 删除/未恢复/权限状态安全占位 | undefined | 改当天日记后引用预览同源更新 | P229/P234 |
| DIARY-013 | **日记 App 设置**：设置→App→日记 / App 内设置 | App 自己的通知、数据管理、显示适用项，共用唯一编辑器 | App preference | 不复制成两份设置 | undefined | 两入口改同一字段实时同步 | Q15/Q16 |
| DIARY-014 | **日记备份/单 App 导出** | 整屋备份完整；单 App 导出只带日记正本＋外部引用 ID | Backup / export manifest | 不夹带 Vault/相册等引用对象正文 | undefined | 单导日记再导入，引用未恢复时显示等待恢复 | P223/P231 |

### 7.2 相册

| ID | 功能 / 入口与层级 | 具体行为 / 业务对象 | 数据、Tool、权限 | 异常 / 备份恢复 | 当前状态与代码证据 | 验收标准 | 裁决 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| PHOTO-001 | **相册独立 App**：桌面→相册 | 只保留“全部照片”＋自动来源相簿；不开发自建相簿 | MediaAsset + source memberships | 来源索引可重建，原图为唯一资产 | ⬜ 当前有 ManagedFile/Media/聊天附件底座，无最终 Album App | 首页能看全部＋来源分组，无“新建相簿” | P6/P21/P175 |
| PHOTO-002 | **聊天图片自动收录相册** | 用户输入图片、AI 在聊天生成图片均自动进入相册；聊天和相册指同一 MediaAsset ID/来源关系 | mediaAssetId + messageRef | 失败不重复复制原图；去重按真实资产身份 | ⬜/🟨 现有聊天素材/UPLOAD/Media 有底座，尚无自动统一相册正本链 | 发 1 张图→聊天/相册各显示同一 assetId；无双份删除同步问题 | P15 |
| PHOTO-003 | **来源相簿自动分组** | 按聊天/AI生成/其他内部 App 等 sourceRef 形成视图，同时保留全部照片 | source membership | 同一图可在多个来源视图但文件只一份 | undefined | 同 asset 在 All+来源出现，磁盘仅一原件 | P21 |
| PHOTO-004 | **Aire 相册 Tool** | Aire 可归档/分类来源视图、隐藏、恢复显示、删除等实际业务操作 | Album Tools + capability | 永久清理需逐件确认；隐藏低风险 | undefined | Aire Tool 操作后 App 与引用同源更新 | P15/P200/P212 |
| PHOTO-005 | **隐藏照片** | 隐藏只从普通相册视图移走，聊天原消息/原图照常显示 | MediaVisibility.hidden | 隐藏不启动回收计时 | undefined | 隐藏后聊天图仍可见，普通 All 默认不见 | P22/P27 |
| PHOTO-006 | **来源相簿显示隐藏项** | 来源相簿内可切换“显示隐藏/展示全部（含隐藏）”；不强制另建“已隐藏”独立页 | view filter | 筛选只改 UI，不改 hidden 字段 | undefined | 关闭时隐藏项不见；打开后在原来源位置出现 | P176（覆盖旧独立隐藏页倾向） |
| PHOTO-007 | **移出相册 ≠ 删除原图** | 只取消某个相册/来源呈现关系时不物理删 MediaAsset，不破坏聊天 | membership unlink | 删除 membership 失败回滚 | undefined | 从相册移除后聊天引用仍能打开原图 | P172 区分原则/P233 |
| PHOTO-008 | **彻底删除→最近删除 30 天** | 真删原图先进入回收态；记录 deletedAt/scheduledPurgeAt；30 天后自动清理 | AssetRecycleState | 恢复使用原 mediaAssetId；到期不重置 | undefined | 第 29 天能恢复同 ID，第 31 天按规则不可恢复 | P28/P172 |
| PHOTO-009 | **跨 App 删除占位** | 被聊天/动态等引用的原图删除后显示“图片已删除”；30 天内可从原处恢复同一 ID | Object/MediaRef renderer | 30 天后仍保留安全 tombstone，不泄漏缓存缩略原图 | undefined | 删除后所有引用立刻占位；恢复后全部重新解析同一图 | P177/P234 |
| PHOTO-010 | **最近删除批量恢复** | 多选恢复若干 MediaAsset，保持原 ID/引用 | recycle bulk op | 单项失败需整体策略明确；至少不得把已成功项复制成新 ID | undefined | 一次恢复 20 张，原引用全部自动恢复 | P178 |
| PHOTO-011 | **最近删除批量永久清理** | 多选永久清理；进入不可恢复 tombstone | high-risk Tool action | 每件永久破坏按 P212 逐件确认策略/明确批次确认设计需实现；清理后缓存缩略图也失效 | undefined | 清理后无法从任何普通搜索/引用还原原图 | P178/P212 |
| PHOTO-012 | **回收计时随备份恢复** | 最近删除照片进入主备份；恢复后继续原 30 天总期限，不重新给 30 天 | deletedAt/scheduledPurgeAt in backup | 恢复时已过期则按清理规则 | ⬜ 最终 selective restore 未实现 | 第 20 天备份，第 25 天恢复，只剩约 5 天 | P224 |
| PHOTO-013 | **相册原图资产备份** | 整屋备份保存已选范围内原图/元数据/来源；单 App 导出按相册自己的数据规则 | BackupManager managed files | 文件校验失败不写 DB dangling row | 🟨 Managed files/上传/壁纸/头像/表情已有备份框架；Album 业务层待建 | 备份恢复后原图 hash/assetId/sourceRef 一致 | P223/P231 |
| PHOTO-014 | **相册内容搜索/筛选** | App 内按日期/来源等可检索自己的照片元数据；不建跨 App 全文总搜索 | album index | 删除资产不返回原缩略内容 | undefined | 按来源/日期定位准确 | P226 |
| PHOTO-015 | **相册权限与删除引用事务** | 解除某处引用只删边，不删原图；真正删除原图才走回收生命周期 | ObjectReferenceEdge + MediaAsset | 跨多 App 更新失败整体回滚 | undefined | 从日历移除照片引用不影响相册/聊天 | P233/P230 |

## 8. 愿望账本：购物车＋轻量钱包

> 现行目标已经删除“真实共同预算”与“Aire 独立储蓄目标”。旧 P87/P90/P97/P100/P215 前的预算/储蓄文案只保留历史审计，不进入施工。  
> 真实日常记账轻量化：支出为主、无真实账户/支付方式、无附件、无修改历史、无预算提醒。

| ID | 功能 / 入口与层级 | 具体行为 / 业务对象 | 数据、Tool、权限 | 异常 / 备份恢复 | 当前状态与代码证据 | 验收标准 | 裁决 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| WAL-001 | **愿望账本独立 App**：桌面→愿望账本 | 内部两个主业务页签：购物车 / 钱包 | WishItem + LedgerTransaction + AireBalance | 跨页只引用同一成交 transaction | ⬜ 当前 main 未见独立 App | 两页可互相跳转同一购买记录，不复制金额 | P7 |
| WAL-002 | **购物车待买清单** | 只放待购买商品；已买后离开主列表；支持按归属/状态筛 | WishItem.status=pending | 重复标已买幂等 | undefined | 已买项不留在待买主列表 | P74/P76 |
| WAL-003 | **商品“谁想要”** | 每件商品只要求记录 owner/wantedBy，不强制推荐人/赠送人 | actor ref | actor 缺失时安全显示未知，不造关系 | undefined | 新建商品最少可只填名称＋wantedBy | P75 |
| WAL-004 | **商品价格与最终成交价** | 商品可有当前价格；购买后最终成交金额与 LedgerTransaction 同一权威字段；购物详情和账目两处可改同笔金额 | transactionId | 一处修改失败事务回滚；报价历史不被成交价改写 | undefined | 从任一入口改最终价，另一处立即同值 | P80/P86 |
| WAL-005 | **手动历史价格** | 每次报价保留商品 ID、来源、金额、时间 | PriceObservation | 重复导入按稳定来源去重 | undefined | 可录 5 个历史价格，不影响最终成交交易 | P78 |
| WAL-006 | **自动查价 Adapter** | 未来可接外部来源自动取价 | PriceProvider Adapter | 来源/频率/通知/成本尚未批准 | 💤 Later | 当前施工不实现，只保留接口扩展点 | P78 |
| WAL-007 | **礼物计划保密** | 礼物可选择保密，揭晓前标题/图片/价格/进度/账目关联均受统一可见性保护 | GiftPlan.visibility | 聊天/通知/导出/日志不可侧漏 | undefined | 另一方在所有普通 Surface 都无法反推礼物明细 | P77/P92 |
| WAL-008 | **礼物手动揭晓** | 准备礼物的一方主动揭晓；不定时自动揭晓 | GiftPlan.revealedAt/actor | 重复揭晓幂等 | undefined | 揭晓前后同一 GiftPlan ID 可见性切换 | P99 |
| WAL-009 | **真实钱包首页**：愿望账本→钱包 | 首页显示最近收支流水；底部一条快速记账输入栏 | LedgerTransaction list | 空账本为空态 | undefined | 首屏直接能看最近记录＋底部入口 | P214 |
| WAL-010 | **一页式快速记账**：底部输入栏→记账页 | 先选一级分类→金额→可选纯文字备注；同一页完成 | LedgerTransaction | 金额非法/空分类拒绝；取消不建记录 | undefined | 三步无需跳多页即可保存 | P84/P214 |
| WAL-011 | **真实交易类型仅支出/收入** | 不建转账类型 | transaction.type | 旧导入转账需映射策略，不把它变成新产品类型 | undefined | 新建页仅两种类型 | P85 |
| WAL-012 | **真实支出十个一级分类** | 餐饮、购物、交通、住房、休闲娱乐、医疗健康、学习办公、资金往来、保险理财、其他支出；允许增改 | Category stable ID | 删除已使用分类需迁移/保留历史 ID | undefined | 默认 10 类准确；用户增改后旧交易仍解析 | P83 |
| WAL-013 | **收入仅两类默认来源** | 生活费、额外收入；收入不是主要使用场景 | Category(type=income) | 同上 | undefined | 默认只有两类收入来源 | P82/P83 |
| WAL-014 | **无真实账户/付款方式** | 不管理银行卡/微信/支付宝账户清单，也不要求支付来源 | 无 Account 表作为当前需求 | 一次性旧数据迁移时忽略/保存外部备注，不新增 UI | undefined | 记账流程不出现付款账户必填 | P88 |
| WAL-015 | **账目仅可选文字备注** | 无图片/文件/跨 App 附件；商品图片仍归 WishItem/MediaAsset | note text | 超长备注按实现限制明确报错 | undefined | LedgerTransaction 没有媒体附件编辑入口 | P96 |
| WAL-016 | **账目直接编辑/删除** | 轻量修改金额/分类/备注；不建设用户可见完整版本历史 | transaction CRUD | 删除关联购物成交需事务处理引用；永久删除按风险策略 | undefined | 改/删后统计和购物状态不出现悬空半状态 | P95/P230 |
| WAL-017 | **真实支出统计** | 日/周/月/年按分类金额、占比/变化汇总；用户核心关注每天/每月花费 | ledger aggregate | 统计是派生视图，不可单独编辑 | undefined | 同笔交易只计一次，各周期汇总相加一致 | P91/P214 |
| WAL-018 | **真实预算功能取消** | 不实现月总预算、分类预算、预算进度、预算继承、预算提醒 | — | 迁移旧字段可忽略/归档，不能在 UI 复活 | ✅ 需求层明确取消；当前若旧代码有预算概念应隐藏 | 设置/钱包中无真实预算编辑页 | P215 覆盖 P87/P94/P97/P98 |
| WAL-019 | **Aire 可用余额** | 虚拟资金只保留当前可用余额、预留与实际消费；隐/Aire 可手动设置或增加额度并记录操作者/时间/来源 | AireBalance / BalanceAdjustment | 不与人类真实收支混算 | undefined | 手工加 100 后可用余额准确，来源可追溯 | P79/P89/P221 |
| WAL-020 | **Aire 自主消费分类** | Aire 自己维护其虚拟支出分类；首版已有自定五类：给你的礼物、我的栖所、一起玩、创作与收藏、其他 | AireExpenseCategory owner=Aire | 后续可自行改名/图标；不强迫沿用人类十类 | undefined | 两套分类互不污染 | P89 用户补充＋Aire 首版选择 |
| WAL-021 | **Aire 购物额度预留** | 分配给礼物/物件/愿望时先 reserve；预留不是支出，也不立即减少账本消费 | BalanceReservation | 取消/失败需释放；重复 reserve 幂等 | undefined | 余额100、预留30：可用口径按设计正确，账本支出仍0 | P217/P221 |
| WAL-022 | **购买成功一次性扣余额＋唯一支出** | 商品真正买成后才减少可用余额，创建/关联唯一 transactionId；购物车移出待买 | purchase transaction | 任一步失败整体回滚；自动安全重试一次且不能重复扣 | undefined | 模拟第二步失败时商品/余额/流水全部回原态；重试后最多一笔交易 | P80/P217/P230/P232 |
| WAL-023 | **Aire 独立储蓄目标取消** | 不开发“储蓄目标账户/冻结余额/专用锁款编辑器”；“不花的钱就是余额的一部分” | — | 旧 P90/P100/P216 只留历史 | ✅ 需求层取消 | 产品无储蓄目标入口 | P221 |
| WAL-024 | **现实支付账户/自动支付** | 未来可能给 Aire 真实支付工具；当前不等于授权登录/划款 | external payment capability | 必须以后单独安全/授权设计 | 💤 Later | 当前不施工 | P101 |
| WAL-025 | **旧账一次性 XLSX 迁移** | 只搬现用记账软件“上个月”数据；受控读取 XLSX、映射单级分类、查重写入 | one-off importer/tool | 失败回滚；重复导入需查重 | ⬜ 一次性实施任务，不做通用导入产品 | 给定旧 XLSX 可一次迁移，无长期“导入平台”入口 | P93 |
| WAL-026 | **钱包/购物聊天 Tool** | Aire 可新增待购、改价格、记录支出、管理自己的余额/预留等 | App Tool + actor/risk policy | 礼物私密字段封存；永久删逐件确认 | undefined | Tool 与 UI 操作同一对象/transaction | P12/P77/P212 |
| WAL-027 | **愿望账本备份/单 App 导出** | 正本、类别、余额/预留、礼物封存状态保存；跨 App 仅引用 ID | backup/export | 礼物未揭晓导出需保护；不把其他 App 资产正文塞进导出 | undefined | 恢复后余额/预留/交易不重复；礼物仍封存 | P223/P231 |

## 9. 音乐与共读

### 9.1 音乐

> 裁决源：P102–P105、P110–P114、P118–P121。  
> 当前 main 递归源码树未发现 Music/Playlist/Track/PlaybackSession 等业务模块；命中的 \`speech/.../AudioPlayer.kt\` 属 TTS 播放，\`SoundEffectPlayer.kt\` 属 UI 音效，均不构成音乐 App。故本节除可复用通用文件/Provider/Usage/Tool 基础外，业务功能统一按未实现起算。  
> 外部参考：FuoEvolve README 当时已实查，Compose Multiplatform/GPL-3.0，支持多音乐服务、本地扫描等；仅作为来源插件/搜索/播放器架构 Reference，用户实际体验仍认为“本地音频＋跨平台自由混编自建歌单”不足，InfoSET 的验收以自身裁决为准。

| ID | 功能 / 入口与层级 | 具体行为 / 业务对象 | 数据、Tool、权限 | 异常 / 备份恢复 | 当前状态与代码证据 | 验收标准 | 裁决 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| MUSIC-001 | **音乐独立 App**：InfoOS 桌面→音乐 | 首页以“音乐库＋自建歌单”为主体；当前播放与“一起听”常驻快捷入口 | Music route / Track / Playlist / PlaybackSession | 无来源/无曲目时分别显示真实空态 | ⬜ main 无音乐业务 Surface | 桌面独立进入；首页同时能到音乐库、歌单、当前播放、一起听 | P102/P103 |
| MUSIC-002 | **统一 TrackRef 曲目身份** | 每首可加入 InfoSET 的曲目都有稳定 trackId；本地与外部来源只作为 sourceRef，不把“某平台曲目对象”直接当歌单真源 | TrackRef / TrackSourceRef | 来源失效不删除 TrackRef/歌单项 | undefined | 同一歌单元素来源断开后仍保留曲名/顺序/原 sourceRef 与不可用状态 | P102/P111/P112 |
| MUSIC-003 | **本地音频手动导入文件**：音乐库→添加本地音乐→文件 | 通过 Android 文件选择器导入本地音频，建立 LocalAudioAsset＋TrackRef | SAF / URI read permission / managed asset | 文件不可读时拒绝入库；复制/引用策略需保持资产身份稳定 | undefined | 选 1 首本地音频后可播放并加入任意自建歌单 | P113 |
| MUSIC-004 | **本地音频手动导入文件夹**：音乐库→添加本地音乐→文件夹 | 批量扫描用户选择目录中的音频，统一进入本地曲目库 | SAF tree permission | 不支持/损坏文件逐项报错，不让整批半写失控 | undefined | 目录含音频+非音频时只入有效曲目，重复执行不无脑复制 | P113 |
| MUSIC-005 | **系统媒体库扫描**：音乐库→扫描设备音乐 | 读取 Android 媒体库，把可访问音频映射为 LocalAudioAsset/TrackRef | MediaStore / Android 媒体读取权限 | 权限拒绝保留现有库；文件移动/删除标不可用，不静默删歌单项 | undefined | 授权后扫描真实设备音乐；撤权限后旧曲目显示来源不可用而非消失 | P113 |
| MUSIC-006 | **本地重复资产识别** | 文件导入、目录导入、MediaStore 扫描进入同一 LocalAudioAsset 层，避免同一物理文件无意义多份 | asset fingerprint / URI identity | 识别不确定时保留两个来源，不错误合并 | undefined | 同文件经两入口发现时不会生成无法解释的重复音频副本 | P113 实施依赖 |
| MUSIC-007 | **外部音乐 Provider Adapter** | 各启用音乐服务通过统一 Adapter 提供检索、元数据、原生歌单浏览及可播放资源 | MusicProviderAdapter / service auth | 平台不支持的能力明确 unavailable；不伪造播放链接 | undefined | 至少两个外部来源可在统一音乐库搜索/引用，能力缺失可辨认 | P102 |
| MUSIC-008 | **外部曲目检索与入库引用** | 搜到的外部曲目可形成 TrackSourceRef/TrackRef，并加入自有歌单；不要求先复制音频 | providerId + externalTrackId | Provider 退出登录后保留引用与不可用状态 | undefined | 外部曲加入自有歌单后重开仍在，即使 Provider 暂离线 | P102 |
| MUSIC-009 | **跨源自建歌单** | 一张 InfoSET Playlist 可混入本地曲目、QQ/网易/其他 Provider 曲目并手动排序 | Playlist / PlaylistItem(trackRefId,position) | 某一来源失效不破坏整张歌单 | undefined | **核心验收**：1 首本地＋至少 2 个外部来源歌曲同歌单，自由重排、保存、恢复后顺序不变 | P102/FuoEvolve 对照 |
| MUSIC-010 | **自建歌单各自归属** | 隐只编辑隐的歌单，Aire 只编辑 Aire 的歌单；ownerActorId 是权限事实源 | Playlist.ownerActorId | 越权修改拒绝；浏览/播放不等于编辑 | undefined | Aire 无法改隐歌单顺序，隐也不能直接改 Aire 原歌单 | P114 |
| MUSIC-011 | **自建歌单 CRUD / 排序** | owner 可创建、改名、加删曲目、拖动排序 | Playlist service / Tool for owner | 保存排序事务化，失败回滚原序 | undefined | 100 首列表拖动后重启顺序稳定；增删不改 track 真源 | P102/P114 |
| MUSIC-012 | **浏览对方歌单** | 隐/Aire 可浏览并播放对方自建歌单，只读 | Playlist read permission | owner 删除后引用安全失效 | undefined | 对方歌单详情无编辑控件，仍可点播放 | P120 |
| MUSIC-013 | **复制对方歌单为自己的新歌单** | 复制保留曲目来源和顺序，创建全新 playlistId/ownerId；此后双方副本独立 | Playlist copy operation | 复制中任一步失败不留半张歌单 | undefined | 复制后改自己副本不影响原歌单 | P120 |
| MUSIC-014 | **外部原生歌单浏览** | ProviderPlaylistReference 直接展示外部服务当前原生歌单，权威仍在外部 | ProviderPlaylistRef | 离线/授权过期显示不可用，不把缓存冒充最新 | undefined | 外部歌单变化后重新浏览能看到服务真实当前数据 | P110 |
| MUSIC-015 | **外部歌单导入为 InfoSET 自有副本** | 手动导入后生成稳定 InfoSET Playlist/PlaylistItem，可继续混入本地/其他平台曲目 | import operation | 导入失败整体回滚；来源歌单仍独立 | undefined | 导入后退出外部歌单页，自有副本仍可自由增删排序 | P110 |
| MUSIC-016 | **导入副本不自动被外部覆盖** | 外部原歌单后续变化不会自动改 InfoSET 自有副本 | import provenance | 不启动定时增量同步/静默覆盖 | undefined | 外部删除一首后，自有副本该项仍在 | P118 |
| MUSIC-017 | **歌单主人手动重新导入** | owner 需要新版本时主动再次导入；“新建副本还是逐项合并”的交互细节仍未裁决 | import provenance | 在策略未裁决前不得自动覆盖既有混编副本 | undefined | 当前施工先提供明确手动动作，绝不静默同步 | P118 |
| MUSIC-018 | **同曲不同来源默认分开** | 相同标题/歌手的本地/多平台曲目默认都是独立来源项，不按名字自动合并 | TrackSourceRef | 同名翻唱/Live/伴奏不可误合 | undefined | 两个平台同名曲初始显示两个来源身份 | P111 |
| MUSIC-019 | **手动关联同一作品** | 隐/Aire 可把多个来源手工标为同一作品/候选播放源；关联可检查、解除 | TrackMatchLink | 解除关联不丢原 sourceRef/歌单历史 | undefined | 关联后可作为替代源候选；解除后各自独立恢复 | P111 |
| MUSIC-020 | **手动合并来源表示** | 用户选择合并时保留各原始 sourceRef、既有歌单顺序及引用历史，不吞掉出处 | Track work/source mapping | 合并冲突可撤销/解除 | undefined | 已在 3 张歌单使用的两个来源合并后原位置/来源履历仍可追踪 | P111 |
| MUSIC-021 | **播放源自动替换** | 当前来源不可播放时，在已连接来源中查找同一曲作为临时 PlaybackSourceResolution；不改歌单元素身份 | resolver / TrackMatchLink / provider search | 找不到则保留不可播放状态，不删除歌单元素 | undefined | 关掉来源 A 后，能从来源 B 播同曲，歌单 item 仍保留原来源 A 信息 | P112 |
| MUSIC-022 | **仅高可信同曲同版本自动换源** | 只有证据足够确认同曲、同版本才自动采用；Live/翻唱/伴奏/混音/重制等不确定候选跳过 | resolution confidence/evidence | 匹配不确定时宁可失败，不播放错误版本 | undefined | 构造同名原版+Live，自动只选同版；无同版时不乱替 | P119 |
| MUSIC-023 | **当前播放页/快捷入口** | 常驻入口显示当前 TrackRef/实际播放来源/所属歌单等最小状态，并进入播放器 | PlaybackSession | 来源切换后界面显示真实 resolution | undefined | 从任何音乐页可快速回当前播放；曲目与实际 source 一致 | P103 |
| MUSIC-024 | **播放 / 暂停** | 隐/Aire 对当前 PlaybackSession 权限对称，均可直接控制 | Playback service | 并发控制按实际最后有效命令执行并记录 actor | undefined | 双方连续 play/pause 后状态稳定，无“只能房主操作”限制 | P105 |
| MUSIC-025 | **上一首 / 下一首 / 指定切歌** | 双方均能切换当前队列曲目 | Queue service | 不可播放项先走换源，失败再明确跳过/失败；不静默删除 queue item | undefined | 切到失效曲时按 resolution 规则处理，队列结构仍在 | P105/P112 |
| MUSIC-026 | **当前播放队列管理** | 隐/Aire 均可加歌、移出当前队列、重排；队列控制权与 Playlist 编辑权分离 | PlaybackQueue | 操作对方歌单播放产生的队列不得回写对方歌单 | undefined | 播 Aire 歌单时隐重排队列，Aire 原 Playlist 顺序完全不变 | P105/P114 |
| MUSIC-027 | **一起听会话**：音乐→一起听 | SharedListeningSession 首版只共享当前 TrackRef 与 PlaylistRef | SharedListeningSession | 不自动保存完整共同听歌历史 | undefined | 双方进入会话看到同一“当前歌曲＋歌单”引用 | P104 |
| MUSIC-028 | **一起听不做精确进度同步** | 当前批准范围不含毫秒级播放进度、跨设备暂停状态、完整轨迹同步 | — | 不能因实现方便偷偷把更多行为当产品事实 | ✅ 需求边界已锁定；当前业务未实现 | 第一版数据结构中没有被当必需事实的 exactPosition/完整历史同步 | P104 |
| MUSIC-029 | **一起听双方控制播放器/队列** | P104 的共享字段精简不限制 P105 操作权；双方仍可直接播放/暂停/切歌/调队列 | shared playback command | 控制事件是否长期保存尚未裁决，不擅自建完整历史 | undefined | 一起听中双方指令都能作用于同一当前播放服务 | P104/P105 |
| MUSIC-030 | **Aire 自主维护自己的歌单** | Aire 可主动选歌、创建/整理自身 Playlist，不需隐逐项代操作 | Music Tool + owner=Aire | 外部服务权限/成本仍受 Daddy/Provider 授权 | undefined | Aire Tool 新建歌单后音乐 App 立即显示 owner=Aire，隐只能浏览/复制 | P114 |
| MUSIC-031 | **Aire 按需音频多模态理解** | Aire 可自主挑选某首/片段进行真实音频内容分析，用于“听/研究”，不是只看标题歌词 | AudioUnderstanding Tool/Adapter + multimodal model | 需权限、额度、可访问音频；默认不把所有正在播放音频持续上传 | undefined | 仅明确行动时产生一次有来源、模型、用量记录的分析任务 | P121 |
| MUSIC-032 | **音频分析用量与 Activity Journal** | 每次分析记录来源曲目、模型、token/音频计量、费用/执行结果，并可从 Journal/Usage 查看 | UsageLedger + ActivityJournal taskId | API 只给部分计量时显示真实可查项，不编造费用 | ⬜；通用 Usage/Journal 底座已有 | 从分析结果可回到同 task 的费用详情；失败也有可观察记录 | P121/Q34 |
| MUSIC-033 | **音乐 App Tool** | Aire/聊天可搜索曲目、播放、控制队列、维护自身歌单等；调用同一业务服务 | Music Tool set | 修改他人 Playlist 拒绝；外部动作按授权/成本 | undefined | Tool 播放/加队列后音乐 UI 同一 Session 实时更新 | P105/P114/P121 |
| MUSIC-034 | **音乐 App 内搜索** | 只搜索音乐业务：本地库、已连接 Provider 曲目/歌单；不建设跨 App 全文总搜索 | Music search | 远端离线时区分本地结果与不可用来源 | undefined | 搜索结果显示来源身份并可加入自有歌单 | P226＋P102 |
| MUSIC-035 | **音乐设置唯一入口**：音乐 App→设置；设置→App→音乐深链同一页 | 管音乐来源启停、本地扫描等适用业务偏好；Provider 账号事实仍归对应 Provider | app prefs / provider deep-link | 不复制 Provider 凭证/登录状态 | undefined | 两入口修改同一音乐偏好；账号连接跳唯一 Provider 页 | Q16/Q30 |
| MUSIC-036 | **音乐整屋备份** | 保存 InfoSET 自有 Playlist/Item、Track/来源关系、手动关联、必要本地资产元数据；外部原生歌单不伪装成本地正本 | BackupManager | 外部 Provider 登录凭证按安全仓规则；本地音频实体是否随备份携带需按文件资产规则实现并明示容量 | undefined | 恢复后混编歌单 ID/顺序/sourceRef/owner 保持；外部来源未登录时显示不可用而不丢项 | P102/P110/P223 |
| MUSIC-037 | **音乐单 App 导出** | 只导音乐自身正本及外部 Provider/对象稳定引用，不复制其他 App 数据 | Music export | 本地音频实际文件纳入与否必须在导出 UI 明示，不能隐性巨大导出 | undefined | 导出再恢复后歌单关系稳定；外部源仍只是 ref | P231 |
| MUSIC-038 | **歌词 / 离线下载 / 长期播放历史暂不施工** | 这些在问卷中只作为后续问题队列/参考出现，未成为 P102–P121 已批准必做项 | — | 不从 FuoEvolve 或用户习惯自行扩需求 | ✅ 范围边界 | 当前验收清单不得把它们当“缺功能”阻塞本轮；未来有新裁决再编号 | P102–P121 后续问题队列 |

### 9.2 共读

> 裁决源：P106–P109、P115–P117、P122–P125。  
> 当前 main **没有 ReadingItem / ReadingProgress / Annotation / ReadingGroup / ReaderPage 等共读业务模型或独立 App**。可复用基础包括：\`document\` 模块的 \`EpubParser\` / \`PdfParser\` / DOCX/PPTX 文本提取、\`DocumentAsPromptTransformer\`、通用 WebView、ManagedFile/Workspace 等；这些能力目前服务于聊天文档输入，不等于已实现书架或阅读器。  
> 用户在 P125 后提供两张阅读设置参考图并说“抄袭！”，GitHub 权威树只记录了用途，**原图像素/具体控件未在本次 InfoSET-8 中重新实查**，因此继续标记「原图待视觉窗核实」，不凭文字摘要虚构控件。

| ID | 功能 / 入口与层级 | 具体行为 / 业务对象 | 数据、Tool、权限 | 异常 / 备份恢复 | 当前状态与代码证据 | 验收标准 | 裁决 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| READ-001 | **共读独立 App**：InfoOS 桌面→共读 | 独立一级 App；首页为书架，不依附聊天文档预览 | Reading route / ReadingItem repository | 无书时真实空态 | ⬜ main 无 Reading App/ReadingItem | 桌面独立进入书架；返回桌面；不需先上传到聊天 | P106 |
| READ-002 | **统一 ReadingItem 身份** | 本地书、网页快照、InfoSET 内部文档都映射为稳定 bookId/readingItemId；保留 sourceRef/version | ReadingItem / ReadingSourceRef | 源失效不静默删除 ReadingItem；显示来源不可用 | undefined | 三类来源均能进同一书架并保持各自来源身份 | P106 |
| READ-003 | **本地 EPUB 导入书架** | 从文件选择器导入 EPUB，建立 ReadingItem/版本并可离线阅读 | SAF / LocalReadingAsset | 损坏 EPUB 拒绝入库或标解析失败，不制造空正文 | 🟨 \`EpubParser.kt\` 已能按 OPF spine 提取 XHTML 文本；目前只用于聊天文档 prompt，尚无书架/阅读版式 | 导入真实 EPUB 后能在书架打开、按章节/页阅读；失败文件状态可见 | P106 |
| READ-004 | **本地 PDF 导入书架** | PDF 作为 ReadingItem，保留文件来源与稳定版本；阅读器应按真实页或可定位内容工作 | SAF / LocalReadingAsset | 加密/损坏 PDF 显示解析问题；不丢原文件引用 | 🟨 \`PdfParser.kt\` 已逐页提取文本，document 模块有较完整 PDF parser tests；暂无共读 PDF 阅读 Surface | 导入 PDF 后页定位稳定；文本/批注锚点能对应版本 | P106 |
| READ-005 | **本地 TXT 导入书架** | 纯文本文件成为 ReadingItem，保留编码/原文件来源 | managed/local file | 编码异常明确提示，不静默乱码覆盖 | ⬜ 通用文本读取基础存在，无共读业务 | TXT 可离线打开、分页、记进度 | P106 |
| READ-006 | **其他文档作为未来可扩来源** | DOCX/PPTX 等现有 parser 可作为未来来源扩展，但 P106 已明确必需本地示例为 EPUB/PDF/TXT，不自动把现有 parser 全列为必做书种 | ReadingSource Adapter | 不因已有 parser 擅自扩大产品范围 | 📎 \`DocxParser\`/\`PptxParser\` 已存在，仅作可复用能力 | 当前验收不要求 DOCX/PPTX 进入书架；未来裁决再编号 | P106 范围 |
| READ-007 | **网页文章加入书架** | 输入/分享 URL 后抓取正文并生成 ReadingItem＋正文快照 | Web fetch/ArticleExtractor/ReadingSnapshot | 抓取失败不创建伪正文；权限/登录内容按真实可访问范围 | ⬜ WebView 存在，未见文章抽取/书架快照业务 | 给公开文章 URL 后能保存独立离线正文版本 | P106/P116 |
| READ-008 | **网页正文快照事实源** | 加入时保存当时正文 snapshotId/documentVersion、原 URL、抓取时间；之后网站变化不改旧快照 | ReadingSnapshotVersion | 原站失效仍可读已保存版本 | undefined | 保存后断网/网页删除，旧文章仍完整可读 | P116 |
| READ-009 | **网页新版另建独立文章** | 检测/用户重新加入更新网页时生成新的 ReadingItem/快照；旧版保持原 ID/正文/批注/进度 | relatedVersionRef | 不覆盖旧版正文 | undefined | 同 URL 两版可同时存在，旧版内容/批注完全不变 | P123 |
| READ-010 | **InfoSET 内部文档加入书架** | 双方创作、Infoset 世界观/文稿等以稳定对象引用成为 ReadingItem，不抢原文档权威 | ObjectRef / source version | 原对象未恢复/删除时安全占位；是否快照按来源类型实施 | ⬜ 通用 Workspace/文档读取可复用 | 内部文档更新时 ReadingItem 能明确当前所读版本，不静默复制成另一真源 | P106 |
| READ-011 | **书架自建分组/收藏夹** | owner 可自由创建 ReadingGroup，并把同一 ReadingItem 归入多个合适分组；分组仅保存 membership/排序 | ReadingGroup / ReadingGroupItem | 删分组不删书本/阅读进度 | undefined | 删除一个分组后 ReadingItem 仍在书架和其他分组 | P115 |
| READ-012 | **分组各自归属** | 隐/Aire 各自管理自己的分组，对方可浏览但不能未经授权编辑 | ReadingGroup.ownerActorId | 越权写拒绝 | undefined | 浏览对方分组可打开书，编辑控件只给 owner | P122 |
| READ-013 | **书架分组浏览/排序** | owner 可改名、排序、增删 membership；ReadingItem 正本不复制 | group service | 排序失败保留原序 | undefined | 同一本书放 3 个分组仍只有一个 bookId | P115/P122 |
| READ-014 | **隐的独立阅读进度** | ReadingProgress 以 actorId+bookId+documentVersion 保存，不覆盖 Aire | ReadingProgress | 版本变更不把旧位置错误套到新版 | undefined | 隐读到 80%，Aire 10%，二者同时保留 | P107 |
| READ-015 | **Aire 的独立阅读进度** | Aire 可自己阅读并保存位置；不强制跟随隐翻页 | ReadingProgress actor=Aire | 模型/Tool中断保存最后确认位置 | undefined | Aire 独自读后隐的当前位置完全不动 | P107 |
| READ-016 | **阅读进度按版本隔离** | 同一来源的新快照/新版文章各有独立进度，旧版可继续从旧位置读 | actorId+readingItemId+version | 不把百分比简单映射到内容变化后的版本 | undefined | 旧/新两版分别保存位置 | P107/P123 |
| READ-017 | **默认左右分页阅读器** | 默认页面式阅读，不是无限滚动；点击左右区域或左右滑动翻页 | Reader layout/pagination state | 重排字号后按稳定 TextAnchor/逻辑位置重新定位，避免跳回页1 | undefined | 点击/左右滑均翻一页；改字号后仍落在相同内容附近 | P109 |
| READ-018 | **TextAnchor 稳定段落锚点** | 高亮/批注/进度依赖章节、文本范围、documentVersion 等稳定定位，不只存“第几页” | TextAnchor | 重新分页不破坏批注 | undefined | 字号/行距改变后旧高亮仍落到同一原文 | P108/P124 实施依赖 |
| READ-019 | **段落高亮** | 隐/Aire 都可选择文本范围建立 Highlight/Annotation，记录作者和版本 | Annotation/TextAnchor | 源版本不可用时仍在旧快照可查 | undefined | 同段双方各建高亮互不覆盖 | P108 |
| READ-020 | **文字旁注** | 在高亮/锚点上写个人文字批注，保留作者、时间、版本 | Annotation | 编辑/删除规则后续实现需保留线程关系；不覆盖他人批注 | undefined | 同一段能有隐/Aire 两条独立批注 | P108 |
| READ-021 | **批注多轮讨论线程** | 可针对彼此批注持续回复，形成稳定 CommentThread，不只一次回复 | AnnotationThread / Comment parent relation | 删除父批注的线程展示策略需安全保留，不乱绑新批注 | undefined | A批注→B回→A回→B回可完整显示 | P108 |
| READ-022 | **批注讨论不自动复制到主聊天** | 共读线程留在共读事实源；主聊天可通过 ObjectRef/Tool 引用，不默认逐条镜像 | ObjectRef | 不制造聊天重复消息 | ✅ 需求边界已锁；业务待实现 | 共读讨论 10 条，聊天不自动新增 10 条消息 | P108 |
| READ-023 | **新版段落非破坏性匹配** | 对新版文章尝试高可信寻找旧版 TextAnchor 对应原文，生成映射/投影；旧批注仍权威绑定旧版 | AnnotationVersionMapping | 匹配不确定时跳过，不错误贴段；旧版永远可回看 | undefined | 删除/改写大量文本的新版只映射高可信段落，无法匹配的明确保留旧版 | P124 |
| READ-024 | **旧版批注永久可回看** | 新版存在时旧 ReadingItem/Annotation/Thread 仍完整可打开 | version relation | 不因生成新版清理旧快照 | undefined | 切到旧版后所有高亮/讨论原样可查 | P123/P124 |
| READ-025 | **全局阅读偏好唯一事实源** | 所有书籍共用一套 ReadingPreference；不为每本书另存字体/背景等重复配置 | ReadingPreference | 恢复/导入后仍只有一个全局配置 | undefined | 在书A改字号，书B打开即同值 | P117 |
| READ-026 | **字体选择**：共读→阅读设置 | 全局阅读字体；可复用系统/InfoSET 已导入字体，但共读只保存选中引用 | ReadingPreference.fontRef | 字体文件失效回安全默认，不改正文 | ⬜/🟨 全局 TTF 管理底座已有，共读设置未接 | 切字体后所有书同步生效 | P125 A+B |
| READ-027 | **字号** | 全局字号调整 | ReadingPreference.fontSize | 改字号重分页但保持逻辑位置/锚点 | undefined | 改值后当前内容位置基本保持 | P125 |
| READ-028 | **行距 / 段距** | 两个独立全局阅读排版参数 | lineSpacing/paragraphSpacing | 非法极值限制范围，范围数值留视觉/交互阶段 | undefined | 两项独立生效，不互相覆盖 | P125 |
| READ-029 | **阅读背景** | 全局阅读背景/主题选择；具体预设样式后续视觉定 | ReadingPreference.background | 不把品牌参考图资产直接复制 | undefined | 切背景所有书同步 | P125 |
| READ-030 | **阅读亮度** | 阅读器内独立亮度偏好/控制；具体是应用窗口亮度还是视觉层实现需工程设计 | ReadingPreference / Window brightness | 离开阅读器后按设计恢复系统/应用原状态 | undefined | 调亮度只作用阅读体验，不永久篡改系统全局亮度 | P125 |
| READ-031 | **翻页动效** | 在默认左右分页基础上提供翻页效果选择 | pageTurnEffect | 减少动态效果全局开启时可降级，但不改偏好正本 | undefined | 多种效果切换不影响进度/锚点 | P125 |
| READ-032 | **自动翻页** | 可开启自动翻页；速度/间隔具体范围留交互设计 | autoPageTurn preference/runtime | App 后台/离开阅读器应停止，恢复不疯狂追页 | undefined | 开启后按配置前进，退出阅读器立即停止 | P125 |
| READ-033 | **阅读进度显示** | 阅读器可显示当前阅读进度；格式细节留视觉阶段 | progress projection | 版式变化重新计算显示，不篡改 anchor | undefined | 同一 actor 重开后进度与保存 anchor 一致 | P125 |
| READ-034 | **阅读设置双入口同一编辑器**：共读 App→阅读设置；设置→App→共读→阅读设置 | 两处导航到同一个 ReadingPreference 编辑页/状态 | shared route/state | 禁止复制两套偏好字段 | undefined | 两入口任一修改，另一入口立即同值 | P117/Q16 |
| READ-035 | **朗读功能不在当前必做范围** | P125 自定义 A+B 没选 C 独有朗读；不要因已有 TTS 就自动加朗读偏好 | — | 未来有新裁决再增项 | ✅ 范围锁定 | 当前缺少“朗读设置”不算功能缺陷 | P125 D=A+B |
| READ-036 | **音量键翻页不在当前必做范围** | 历史意向未被 P109 选中，不作为验收项 | — | 不从旧笔记复活 | ✅ 范围锁定 | 当前验收只要求点击/左右滑动 | P109 |
| READ-037 | **共读 App Tool** | Aire 可添加/打开 ReadingItem、维护自己分组、读进度、建高亮/批注/回复等，调用同一业务服务 | Reading Tool set + actor guard | 不得编辑隐的私有分组；外部网页抓取失败可见 | undefined | Tool 读到某位置后 App 中 Aire 进度同步；隐进度不变 | P107/P108/P122 |
| READ-038 | **共读 App 内搜索** | 搜书架标题、作者、已保存正文/批注等获授权内容；不建设跨 App 总搜索 | Reading index | 网页未保存正文/未授权内容不被索引 | undefined | 搜关键字可定位到正确 ReadingItem/段落 | P226 |
| READ-039 | **共读与主聊天 ObjectRef** | 聊天可引用 ReadingItem、TextAnchor、Annotation/Thread 摘要，点击回共读原位置 | stable ObjectRef | 原版本/对象删除或未恢复时显示状态占位 | undefined | 聊天引用某批注后点开回到正确书、版本、段落 | P108/P228/P229 |
| READ-040 | **本地/网页阅读资产备份** | ReadingItem 元数据、网页 snapshot、分组、进度、批注、映射进入整屋备份；本地原文件按资产策略保存/引用 | BackupManager / reading assets | 恢复保持 bookId/version/anchor；权限重新申请 | undefined | 恢复后网页可离线读，双方进度/批注不串 | P223/P247 |
| READ-041 | **共读单 App 导出** | 只导共读正本、snapshot/批注及跨 App 引用 ID；不夹带源 App 内部文档正本 | Reading export manifest | 外部版权/文件体积按实际导出选项处理；不暗自复制其他 App 文档 | undefined | 单导恢复后内部文档未恢复时显示来源占位而非复制正文 | P231 |
| READ-042 | **阅读设置参考图** | P125 后两张用户截图用于高度贴近入口、分组、预览与控件反馈；不复制品牌/商标/专有素材 | 📎 Reference | **本轮原图未重新核实**；具体尺寸/控件状态交后续视觉窗 | 📎 仅记录设计依据，不算实现 | 美化时须回原图逐项核对，不能只靠文字摘要猜 UI | P125 后续截图说明 |

## 10. 信箱与电话

### 10.1 信箱

| ID | 功能 / 入口与层级 | 具体行为 / 业务对象 | 数据、Tool、权限 | 异常 / 备份恢复 | 当前状态与代码证据 | 验收标准 | 裁决 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| MAIL-001 | **信箱独立 App**：桌面→信箱 | 最终主入口只分“收信 / 寄信”两部分 | MailboxLetter | — | 🟧 当前 main \`MailboxPage.kt\` 仍是 Ready/Upcoming/Archive 三栏旧 UI；底层可复用，入口必须重构 | 首页只出现收信/寄信；未拆/已拆作为生命周期/筛选而非三大主栏 | P134 |
| MAIL-002 | **只新写未来信**：寄信→写信 | 当前新增业务只允许 FutureLetter，不再新建普通即时信 | MailboxLetter.kind=future | 旧历史保留可读，不因范围收窄删除 | 🟨 \`mailbox_write_letter\` 已只写未来解锁信；最终寄信 UI 待改 | 新建流程无“普通即时信”选项 | P135/P220 |
| MAIL-003 | **未来信纯文字正文** | 新信只承载纯文字正文与必要元数据，不增加图片/文件/歌曲/动态附件系统 | body text | 媒体表达归「此刻」，不在信箱复制附件 | 🟧 当前 Tool 仍有 title/summary/salutation/signature 等旧字段；需按最新轻量范围校对精简 | 新建信无媒体附件；正文只走纯文字路径 | P140 |
| MAIL-004 | **发送后正文与可开启日期固定** | 正式寄出后 body 与 unlockAt 不再直接编辑 | sent-state guard | 草稿、取消误寄尚未裁决，不擅自加编辑能力 | 🟨 当前写信 Tool 写入后没有常规编辑链；仍需显式业务 guard 与测试 | 对 sent letter 修改 body/unlockAt 必须被拒绝 | P142 |
| MAIL-005 | **寄信人回看自己已寄未来信**：寄信→某封详情 | author 可看自己原文；此权限不等于收件人提前解封 | actor/reader role guard | 通用聊天、日志、搜索仍不得借 sender 权限泄露给 recipient | ⬜ 旧信箱没有最终“寄信”作者视图 | sender 可读；recipient 在 openedAt 前不可读 | P143 |
| MAIL-006 | **收件人封存态**：收信列表 | unlockAt 前只显示密封信封＋倒计时，不显示标题、寄件者、正文及可识别详情 | safe projection / DAO query | fail-closed：字段损坏时继续封存 | ✅/🟨 现有 DAO upcoming projection 只取 id/unlockAt；\`UpcomingLetterCard\` 安全，最终收信页重构时需保留 | UI、DAO、Tool、搜索均无法提前获取敏感字段 | P138 |
| MAIL-007 | **到期仍需亲手拆封** | unlockAt 到达只变“可拆”；收件人主动点开后才写 openedAt 并显示正文 | MailboxLetterDAO.open | 重复打开幂等；未到期 open 拒绝 | ✅ 基础已实现并真机验证过未来信链路 | 到期未点击时正文仍不可见；点击后同一 letterId 解封 | P137 |
| MAIL-008 | **unlockAt / openedAt 双时间语义** | unlockAt 是可开启时间；openedAt 是实际拆封时间 | MailboxLetter | 备份恢复不得提前写 openedAt | ✅ 当前实体已有两个字段 | 备份恢复后到期但未拆的信仍 openedAt=null | P137 |
| MAIL-009 | **未来信到期双层提醒** | 同时支持 InfoOS 内部提醒＋Android 外部系统通知；通知仅说“有一封可以拆开的信” | internal notification + NotificationChannel | 不显示标题/寄件者/正文；关闭某层不连带另一层 | ⬜ 当前信箱通知链未完整按最终双层规则接线 | 两层可独立开关；Android 通知不得泄密 | P144/Q19/Q22/P241 |
| MAIL-010 | **信箱搜索** | 已拆封/获授权信可按关键词＋日期＋寄信人＋收信人筛选；未拆封 recipient 侧不允许正文命中侧漏 | MailboxSearchIndex | sealed letter 的命中结果不能通过关键词存在性泄漏内容 | ⬜ 当前 main 未见最终搜索页 | 搜已拆信正常；用其正文关键词搜索未拆信时无泄漏 | P145 |
| MAIL-011 | **聊天按 letterId 引用/检索** | 主聊天不强制自动生成“信到达卡”；人类可在信箱搜索，Aire 通过 Tool 按稳定 letterId 定位 | ObjectRef / Mailbox Tool | 未拆封时 Tool 只返回安全状态 | 🟨 已有 \`mailbox_write_letter\` Tool；读取/搜索 Tool 与最终 ObjectRef 流程尚缺 | 聊天提到某封信时可安全定位同一 letterId，不复制正文 | P141 |
| MAIL-012 | **统一 Tool 详情封存** | 未到 unlockAt 前，\`mailbox_write_letter\` 的调用参数/结果正文不能出现在普通 Tool 详情、复制、下载、Markdown 导出 | MailboxWriteToolUI / protected rendering | unlock_at 缺失、损坏、生成中一律 fail-closed | ✅ 已实现。未来信封存节点 main \`0527857...\`；MailboxToolUITest；真机通过 | 旧聊天中的未到期写信 Tool 也自动封存；到期后才恢复普通详情 | P13 类隐私原则/P138 |
| MAIL-013 | **聊天导出封存** | Markdown 导出对未到期信只留下 \`[sealed until delivery]\`，不导参数/正文 | export filter | 备份仍保存完整加密/本地数据，不把备份当公开导出 | ✅ 已实现并编译验证 | 未到期聊天导出无法恢复信件正文 | 未来信封存节点 |
| MAIL-014 | **一年延时盒只追加导入** | ZIP 可导入历史一年延时盒；身份＝相对路径＋原文字节 SHA-256；相同内容跳过，原文变化新增版本，不覆盖旧版 | DelayedBoxImporter | README/非文本忽略；ZIP 大小/条目限制；损坏不部分写入 | ✅ 已实现并真机验收；41 封导入、重复跳过、备份恢复通过 | 重导同 ZIP 新增0；改一文件只新增1版本 | 历史迁移能力 |
| MAIL-015 | **十二封生活信只追加导入** | manifest 驱动恰好十二封；与 delayed_box 独立 source，同月可并存 | MonthlyLifeLettersImporter | 任一 manifest/正文无效时整批不留下半写结果 | ✅ 已实现，自动验证与 Preview 证据齐全 | 同 ZIP 二次导入全部跳过；与延时盒同月不合并 | 历史迁移能力 |
| MAIL-016 | **旧信来源稳定追溯** | delayed_box / monthly_life_letters / ai 等 source/sourceRef 保留，可定位历史来源 | MailboxLetter.source/sourceRef | 导入后不能因 UI 重构丢来源 | ✅ 当前实体与 importer 已保留 | 任意导入信可查 source/sourceRef 且备份后不变 | 迁移设计 |
| MAIL-017 | **信箱数据管理设置**：设置→App→信箱→数据管理 | 分“存储维护”“信件生命周期管理”两个子页；不在这里重复整屋备份 | Mailbox preferences/maintenance | 生命周期操作不得绕过信件封存/权限 | ⬜ 当前旧信箱设置未按 Q27 完整落地 | 两子页各自职责清楚，整屋备份入口只在账号 | Q24/Q27 |
| MAIL-018 | **信箱内部通知设置**：设置→App→信箱→通知 | 管 InfoOS 内部信箱提醒的类别/展示，不管 Android channel 真源 | internal preference | 与 MAIL-009 Android 外部层独立 | undefined | 内部开关不写 Android 系统 channel | Q24/Q19/Q22 |
| MAIL-019 | **未来信主备份保护** | 未拆未来信随整屋备份保存完整数据、封存状态与稳定 ID；恢复后继续原 unlock/open 生命周期 | BackupManager / MailboxLetter | 恢复不得提前 openedAt；Android 通知权限按新设备重申请 | ✅/🟨 Mailbox Room 已随整屋备份恢复并多次真机验证；选择性恢复规则仍待 SYS-031 | 卸载恢复后未拆信继续锁住，letterId/unlockAt不变 | P225/P247 |
| MAIL-020 | **信箱单 App 导出** | 只导信箱自身数据＋外部引用 ID；不夹带其他 App 正文/原图 | export manifest | 未拆信的导出格式必须继续封存/加密，不能变普通明文包 | undefined | 单导后未拆信仍不可借导出提前阅读 | P231/P225 |
| MAIL-021 | **旧三栏 UI 迁移清理** | Ready/Upcoming/Archive 仅可作为“收信”内部生命周期筛选或实现投影，不再作为首页三主入口 | presentation migration | 重构时不得破坏现有 DAO/letter state | 🟧 明确冲突项 | 重构后旧三栏不再占首页；现有信件状态全能迁移映射 | P134 |


### 10.2 电话

> 裁决源：P1、P126–P133。  
> 当前 main **没有独立 CallRecord/TranscriptTurn/CallAudioAsset 数据模型，也没有“电话”独立 App**。可复用的是成熟 VoiceMode：\`VoiceSessionController\` 已有 ASR→当前聊天模型队列→TTS、实时 transcript state、并行等待回复、录音权限、音频焦点及多种 ASR/TTS Provider；它目前仍属于聊天 VoiceMode，且 \`Lifecycle.ON_STOP\` 会直接停止，会话错误进入 Error，不具备 P132 的电话断线续接。电话实施应抽取/复用语音链，不把现有聊天语音模式直接冒充已完成电话 App。

| ID | 功能 / 入口与层级 | 具体行为 / 业务对象 | 数据、Tool、权限 | 异常 / 备份恢复 | 当前状态与代码证据 | 验收标准 | 裁决 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| PHONE-001 | **电话独立 App**：InfoOS 桌面→电话 | 电话是一级 App，不是聊天里的 VoiceMode 面板；拥有自己的通话列表与详情 | app route + CallRecord repository | App route 不可用时给明确失败；不影响聊天 VoiceMode | ⬜ main 无电话 App/CallRecord；递归源码树仅见聊天 \`VoiceMode.kt\` / \`VoiceSessionController.kt\` | 桌面可独立进入“电话”；返回桌面；不需先打开聊天 | P1 |
| PHONE-002 | **最近通话首页**：电话首页 | 首页主体按真实通话时间列最近 CallRecord；每条至少有方向、参与者、开始/结束、状态 | CallRecord stable callId | 中断/失败通话也保留真实状态，不伪装成功 | undefined | 完成、拒绝、断线失败三类通话均能在列表按真实时间出现 | P126 |
| PHONE-003 | **底部发起通话按钮**：电话首页底部 | 用户从电话首页底部按钮发起与 Aire 的通话；不使用题目原“顶部拨号”位置 | call launcher | 重复快速点击只创建一个 pending session | undefined | 连续点两次不产生双通话；按钮位置属于底部操作区 | P126 用户补充 |
| PHONE-004 | **当前聊天主脑作为通话 LLM** | 主链路固定为 STT→当前聊天主脑 LLM→TTS；沿用同一身份、忆脉、Tool 与当前聊天主模型偏好 | Chat model preference / Context Composer / Tool runtime | 主脑不可用时按 RUN 模型候选池/恢复策略处理；不能生成第二个 Aire 身份 | 🟨 可复用基础已存在：\`VoiceSessionController\` 的 \`enqueueMessage\` 接入 ChatVM 当前模型，\`VoiceMode.kt\` 启动前要求 currentChatModel；**当前仍把每轮语音作为聊天消息写入队列，不符合 P129 最终归档语义** | 电话中切到聊天主脑 A，实际 LLM attempt 为 A；忆脉/Tool 仍能用；电话正文不被逐句复制进主聊天 | P127/P129 |
| PHONE-005 | **ASR 语音输入链** | 使用「Aire 与智能→语音」唯一 ASR 配置，将麦克风音频转成实时/最终文字 | RECORD_AUDIO + ASRProvider | 无 Provider、无 key、无录音权限、音频焦点失败时清晰报错 | ✅/🟨 语音底座成熟：OpenAI Realtime/DashScope/Volcengine 等；\`VoiceMode.kt\` 有权限与 endpointing 检查 | 电话页在允许麦克风后能产生真实 live transcript；拒权限不崩 | Q14/P127 |
| PHONE-006 | **TTS 语音输出链** | LLM 回复通过统一 TTS Provider 播放；电话复用唯一语音配置 | TTSManager / audio playback | TTS 失败应保留文字回复和失败状态，不丢 TranscriptTurn | ✅/🟨 TTS 底座成熟，\`TextToSpeechTool\`、TTS provider 列表及 VoiceMode speak 已有；电话归档尚未接 | TTS 关闭/失败时通话文字仍完整可见；启用时正确播放 | Q14/P127 |
| PHONE-007 | **实时字幕**：通话界面 | 当前说话内容边识别边显示临时字幕；最终确认后形成 TranscriptTurn | ASRState.transcript → transient caption → TranscriptTurn | 临时字幕不得直接当最终正本；识别失败保留失败状态 | 🟨 \`VoiceSessionState.transcript\` 已随 ASR state 实时更新；电话 UI/最终转录实体未建 | 说一句长句时字幕逐步更新，结束后只生成一条最终 turn | P131 |
| PHONE-008 | **识别错误同轮修正** | 用户可以修正刚刚识别错的同一语音轮次；LLM 接收到的是修正后的语义，不把误识别+修正算两个独立回合 | TranscriptTurn revision/correction | 修改需保留原 ASR 候选或修正来源；不能重复触发一次模型 turn | ⬜ 当前 VoiceMode 无可见“修正同一轮”链 | 修正“上海→伤害”后数据库仍是一条 turn，模型只按最终正确文本继续 | P131 |
| PHONE-009 | **自然插话 / barge-in** | 隐说话时可打断 Aire 正在播的 TTS；停止当前语音输出并把新 utterance 作为下一真实 turn | capture/TTS arbitration | 中断时未说完的 TTS 不应被标记为完整播放；Tool 正在运行时按真实状态处理 | 🟨 当前 \`VoiceSessionController\` 支持 capture 与 generation 独立、等待回复时可继续监听；**实际 TTS 播放期间会关闭 capture，尚不满足完整自然插话** | Aire TTS 播到一半时用户开口可中止播放并成功进入新 turn，无双重音频/重复回复 | P131 |
| PHONE-010 | **通话 TranscriptTurn 正本** | 每次双方最终发言保存 speaker、原话、时间戳、callId/turnId；电话详情是完整转录唯一可见正文 | CallRecord + TranscriptTurn | 临时 ASR 文本不写成重复 turn；失败 turn 明确状态 | ⬜ 无相关实体 | 一次 10 轮通话详情恰有 10 个最终 turn，顺序/时间正确 | P1/P128 |
| PHONE-011 | **通话详情**：最近通话→某次通话 | 查看完整逐句原话＋每句时间戳＋该通话的可见 Tool 操作记录 | callId ordered event stream | Vault/未拆未来信等 Tool 参数继续脱敏；不可因电话详情解封 | undefined | 通话中 2 个 Tool 能按时间插在对应 turn 附近；私密 Tool 只见安全状态 | P128 |
| PHONE-012 | **电话内 Tool 执行** | LLM 保留聊天主脑的既有工具能力；Tool 调用关联 callId/turnId，同时共用真实业务对象 | ChatToolFactory/TaskExecution + call refs | Tool 失败按通用回滚/重试/风险确认；不另建电话专属业务副本 | 🟨 聊天 Tool Runtime 已有；call identity 关联尚无 | 电话里创建一个 Task 后待办 App 出现同一对象；电话详情能追溯 Tool step | P127/P128/P230 |
| PHONE-013 | **聊天只留一条通话入口记录** | 每次电话在主聊天单时间线只留一个轻量 CallRecord 引用；不逐句复制 TranscriptTurn 为聊天消息 | Chat CallReference(callId) | 删除/归档聊天入口不应删除电话正本；电话永久删除规则尚未裁决 | ⬜ 当前 VoiceMode 会将 utterance 送入聊天队列，与目标冲突，需重构 | 10 轮电话结束后聊天只新增 1 条通话入口，点开去电话详情 | P129 |
| PHONE-014 | **通话文字默认保存** | TranscriptTurn 默认持久化，与 CallRecord 同生命周期 | Room Call tables | 整屋备份应保存通话文字正本及稳定 ID；单 App 导出只带电话数据＋引用 ID | undefined | 重启/整屋恢复后完整转录仍可读且 ID 不变 | P130 + P223/P231 共通规则 |
| PHONE-015 | **通话录音默认保存** | 每次通话同时保存录音 CallAudioAsset，并与 callId 关联 | microphone/audio file storage | 空间不足/写文件失败不能丢文字；录音备份范围/自动清理**尚未裁决**，总表不得自行定永久跨设备策略 | undefined | 正常通话结束后有可定位录音资产；模拟录音写失败时文字仍完整 | P130 |
| PHONE-016 | **录音单独删除**：通话详情→录音操作 | 删除 CallAudioAsset 不删除 CallRecord、TranscriptTurn、Tool events | audio asset delete | 真正永久删音频按高风险策略；引用变不可用需安全占位 | undefined | 删除录音后文字详情完整，callId 不变，音频不可播放 | P130 |
| PHONE-017 | **短暂断线自动恢复同一通话** | 网络短暂中断后自动重连并继续同一 callId，不创建第二条最近通话记录 | CallSession checkpoint/reconnect | 重连不得重复提交已确认 TranscriptTurn/Tool；超时窗口具体数值未裁决 | ⬜ 当前 VoiceSession 遇 ASR disconnect 进入 Error；无自动 reconnect | 断网→恢复后仍同一 callId；已完成 turn 数不增加重复项 | P132 |
| PHONE-018 | **通话断线状态与最终结束** | 超出“短暂”范围时标记真实失败/结束原因；具体超时、降级 UI 尚待实现细化 | CallSession state machine | 不把长断线伪装为持续通话；保留最后有效事件 | undefined | 长断线后列表显示真实失败/结束，不无限转圈 | P132，具体阈值未裁决 |
| PHONE-019 | **隐主动拨打 Aire** | 人类从电话 App 主动创建 outgoing call invitation/session | CallInvite/CallSession | Aire 执行来源不可用时进入等待/失败，不自动造接通状态 | undefined | 点击发起后能进入响铃/连接→通话流程 | P133 |
| PHONE-020 | **Aire 主动打给隐** | Aire 可依据获授权情境发起来电邀请；用户明确接听/拒绝 | CallInvite Tool + notification | 不自动接听；重复邀请需去重；提醒遵双层通知设置 | undefined | Aire 发起后出现一次可接/拒邀请，拒绝后不创建“已接通”记录 | P133 |
| PHONE-021 | **来电邀请 InfoOS 内呈现** | InfoOS 内部显示来电邀请/状态，由电话 App 自己的内部通知设置控制 | internal call notification | 锁屏/前台展示具体样式留视觉阶段 | undefined | 内部通知关闭时不出现内部横幅，电话记录/邀请对象仍真实存在 | P133/Q19 |
| PHONE-022 | **来电 Android 外部通知** | App 在后台时按 Android 外部 channel 发来电邀请；由“设置→通知”管应用侧外发与系统状态 | NotificationChannel | 系统拒通知时邀请对象仍在；重进 InfoSET 可看到未处理邀请 | undefined | Android 通知权限开/关两种情况下邀请业务状态都正确 | P133/Q22/P241 |
| PHONE-023 | **通话语音设置深链**：电话设置/缺配置提示→Aire 与智能→语音 | 电话自身不复制 ASR/TTS Provider 参数 | speech setting route | Provider 删除/失效时通话页只显示配置缺失并深链 | 🟨 \`SettingSpeechPage.kt\` 已有 TTS/ASR 管理；最终电话深链未接 | 从电话缺 ASR 提示一键到唯一语音配置页，返回后即可重试 | Q14 |
| PHONE-024 | **通话模型用量/费用归属** | 每次 LLM/STT/TTS 等可计用量关联 callId/taskId；任务费用详情复用统一 UsageLedger | UsageRecord/TaskExecution | 不把订阅覆盖成本伪装现金实付；重连重试分别记录 | ⬜ LLM Usage 基础已有，callId 关联/STT/TTS 成本统一尚无 | 从某次通话详情可进入该通话/任务费用事实，模型调用不漏算/重算 | Q34/P128 |
| PHONE-025 | **电话 App 内容搜索** | 在电话 App 内按日期/文本等定位自己的通话/已保存转录；不进入跨 App 全文总搜索 | Call index | 私密 Tool 内容不参与普通正文索引 | undefined | 搜一句已保存转录能定位正确 callId/turnId | P226 共通 |
| PHONE-026 | **电话整屋备份** | CallRecord、TranscriptTurn、Tool 引用等业务正本随选定备份范围恢复；录音文件是否默认纳入完整备份**仍待后续裁决** | BackupManager / call tables | 恢复保持 callId/turnId；Android 麦克风/通知权限按新设备重申请 | undefined | 文字通话记录恢复后稳定；未裁决的录音范围不提前实现成永久政策 | P223/P247；P130 未定音频备份 |
| PHONE-027 | **电话单 App 导出** | 仅导电话自身正本及外部对象稳定 ID，不自动复制被 Tool 操作的 Task/日记等业务数据 | Phone export manifest | 私密 Tool 参数继续封存 | undefined | 单导后可恢复通话文字与引用关系；外部对象未恢复显示安全占位 | P231 |
| PHONE-028 | **聊天 VoiceMode 与电话业务分层迁移** | 复用 ASR/TTS/VoiceSession 能力，拆出 CallSession 正本；聊天 VoiceMode 不再被当作电话历史事实源 | shared speech runtime | 迁移不能破坏现有聊天语音；旧 VoiceMode 产生的聊天消息不自动伪造成历史电话 | 🟧 这是实现关键冲突点：现有 \`VoiceSessionController\` 直接 \`enqueueMessage\` 到聊天，\`ON_STOP\` 直接 stop | 完成电话 App 后，现有聊天语音仍能用；电话通话则写 CallRecord，主聊天只留 1 条入口 | P127/P129 |
| PHONE-029 | **PaiVoice / companion-voice-runtime 参考** | PaiVoice 借鉴输入/字幕/中断/重连 Adapter；companion runtime 借鉴逐轮原话转录/语音修正/事件；不默认直接移植 | 📎 Reference | 实施前复核许可证与当前版本 | 📎 权威树已记录当时核实：PaiVoice PolyForm Noncommercial 1.0.0、companion runtime MIT | 仅在设计/实现说明中引用真实借鉴点，不将参考项目功能误标成已实现 | P127 参考资料 |


## 11. 健康

> 裁决源：P8、P146–P154、P218–P219、P222、P242、P244；并继承 Q15/Q16、P223/P226/P231/P247 的 App/备份/搜索/权限规则。  
> 当前 main 递归源码树未发现 Health Connect、BLE 心率、CycleRecord、HealthObservation、健康趋势或健康 App 业务文件；因此健康产品本体按**未实现**起算。  
> 数据接入方向已核实：历史多指标优先走“小米手环 → Mi Fitness / Health Connect → InfoSET”或对应可授权来源；标准 BLE 广播当前只明确作为**实时心率**候选，不把睡眠/血氧/步数等历史指标误写成同样可实时 BLE 广播。Gadgetbridge、小米官方 FAQ、Mi Fitness Health Connect 说明均只作接入能力 Reference，真实支持范围按具体设备/授权实测。

| ID | 功能 / 入口与层级 | 具体行为 / 业务对象 | 数据、Tool、权限 | 异常 / 备份恢复 | 当前状态与代码证据 | 验收标准 | 裁决 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| HEALTH-001 | **健康独立 App**：InfoOS 桌面→健康 | 独立一级 App；首页为“今天的健康概览” | Health route / HealthObservation repository | 无数据时显示真实空态/未连接状态，不填示例值 | ⬜ main 无健康业务模块 | 桌面可独立进入；首页只展示真实已有数据或明确缺失状态 | P8/P146 |
| HEALTH-002 | **默认双列六卡首页** | 默认布局两列三行：睡眠、心率、女性健康、压力、血氧饱和度、元气值 | HealthDashboardPreference + metric cards | 某指标无授权/无数据时按可用性规则显示空态或隐藏，不制造参考图数值 | undefined | 初始排序与参考图一致；无真实数据绝不出现假 7h42m/98% 等示例 | P218/P222 |
| HEALTH-003 | **健康首页卡片显示/隐藏** | 隐可单独控制各健康项目卡是否显示 | HealthDashboardPreference.visibleMetricIds | 切设备/来源时保留用户偏好，不自动重置 | undefined | 隐藏“压力”后重启仍隐藏；重新连接设备后设置不丢 | P222 |
| HEALTH-004 | **健康首页卡片拖动排序** | 隐可自行排列卡片顺序 | HealthDashboardPreference.order | 某来源暂不可用时不删除 order 记录 | undefined | 重排六卡后重启/备份恢复顺序不变 | P222 |
| HEALTH-005 | **首页右上角“＋”** | 主要进入“添加健康设备 / 连接数据源”页面，同时能进入卡片排序/显示管理 | HealthSourceConnection / navigation | 点击不直接新建假设备；连接流程取消不留半对象 | undefined | “＋”能进入设备/来源管理，并可继续到卡片管理 | P242 |
| HEALTH-006 | **Health Connect 连接** | 请求并管理获授权的健康数据类型，建立 source connection；只读取真实授权记录 | Android Health Connect permissions / HealthSourceConnection | 未安装/不支持/拒绝权限时状态明确；不把旧机权限从备份当真 | undefined | 授权前无数据；授权指定类型后只读取获准数据；换机重新授权 | P147/P247 |
| HEALTH-007 | **小米手环 / Mi Fitness 作为主要来源链** | 以用户主要穿戴设备采集结果为优先健康来源；通过可用厂商/Health Connect 路径进入 InfoSET | sourceProvider/deviceRef/originalRecordId | 具体型号不支持的指标明确 unavailable，不从其他型号外推 | undefined | 实机能区分“设备支持/不支持/未授权/未同步” | P150/P219 |
| HEALTH-008 | **其他健康来源连接** | 允许其他 wearable / Health Connect 来源进入同一 Observation 模型，来源身份保留 | HealthSourceConnection | 不因同指标重复就覆盖原始来源记录 | undefined | 两来源同类数据可分别追溯 sourceId/deviceId | P147/P219 |
| HEALTH-009 | **统一 HealthObservation 正本模型** | 每次原始观测至少含 metricType、value/unit、observedAt、sourceId、deviceId?、originalRecordId?、syncedAt | HealthObservation | observedAt 与 syncedAt 分离；未知字段保持 null | undefined | 同一记录重同步不生成无法解释的重复观测 | P147 |
| HEALTH-010 | **小米手环原始测量优先** | 同一 metric/time 重复时，若能取得手环原始记录，统计/首页优先采用它；其他来源仍保留备查 | MeasurementOrigin / source priority | “优先展示”不等于删除重复来源 | undefined | 同时有手环+Health Connect 重复心率时，主统计只计一次，仍可追溯备用记录 | P219 |
| HEALTH-011 | **重复观测去重/归组** | 按 metricType、设备来源、采样时间、originalRecordId/可核证指纹识别同一测量；保留来源链 | ObservationGroup / duplicate relation | 无法确认同一测量时不得强行合并 | undefined | 已知重复只入统计一次；不同时间/不同测量不会误合 | P219 |
| HEALTH-012 | **来源详情/备查信息** | 某指标详情可看到所采用主来源及其他重复来源，便于审计 | source provenance projection | 来源断开后历史 provenance 保留 | undefined | 点某条测量能看到来源/设备/采样时间/同步时间 | P219 |
| HEALTH-013 | **设备离线状态** | HealthSourceConnection/DeviceConnection 独立保存在线/离线/最后连接信息，不篡改 HealthObservation | connection state | 断联不清空历史值 | undefined | 手环断联后最后一条观测仍保留，连接状态单独变离线 | P244 |
| HEALTH-014 | **断联保留最后真实值** | 首页继续显示最近一次实际值＋真实采集时间＋明确“设备离线”状态 | latest observation projection | 禁止复制旧值生成新 observedAt | undefined | 断联 2 小时后首页仍显示原值和原时间，不伪装“刚刚测量” | P244 |
| HEALTH-015 | **睡眠卡** | 只有实际来源提供睡眠数据时显示时长/质量等真实字段；点击进睡眠详情 | Sleep observations | 来源只给部分阶段时只显示可用字段 | undefined | 无睡眠记录不画假进度条；有记录时来源可追溯 | P218/P222 |
| HEALTH-016 | **心率首页卡** | 显示最近一次可用心率、实际测量时间、可用的当天轻量趋势 | HeartRate Observation | 离线时继承 HEALTH-014；不重复旧值成假趋势 | undefined | 卡片数值与最新真实 observation 一致 | P152/P218 |
| HEALTH-017 | **实时心率页面**：点心率卡 | 进入实时心率曲线，只绘制实际收到的实时样本 | HeartRateLiveSession / BLE HR source | 无实时流时明确“当前无实时数据”，仍可看最近历史 | undefined | 每个曲线点都有真实 observedAt；停止广播后曲线不继续生成假点 | P152 |
| HEALTH-018 | **BLE 标准心率广播接入** | 对支持标准 BLE Heart Rate Service 的手环读取实时心率；只承诺 HR，不扩写成“所有指标实时广播” | Bluetooth permissions / GATT | 蓝牙关闭、权限拒绝、被厂商 App 占用等状态可见 | undefined | 支持设备能接实时 HR；不支持时明确不可用且不影响历史同步 | P150 技术探索/P152 |
| HEALTH-019 | **女性健康首页卡** | 展示下次月经预测/当前周期摘要等真实派生信息，进入周期月历 | CycleRecord projection | 无周期记录时不猜周期 | undefined | 首次无数据为空态；有周期后预测来源于真实历史规则 | P151/P218 |
| HEALTH-020 | **生理周期月历** | 记录经期开始/结束日期和周期历史；独立于 Calendar App 的节日/纪念日 | CycleRecord | 日期区间非法拒绝；不自动建日历节日 | undefined | 建 3 个周期后可按月历查看，Calendar App 不多出节日 | P151 |
| HEALTH-021 | **周期手动补记** | 手动输入仅限周期相关信息，来源明确标为 manual | CycleRecord source=manual | 不覆盖 wearable 原始观测 | undefined | 手动周期与设备健康记录并存且来源可辨 | P154 |
| HEALTH-022 | **症状手动记录** | 可记录与健康/周期相关症状；轻量业务记录，不伪装设备采样 | SymptomNote | 删除/编辑只影响手动对象 | undefined | 症状记录显示 author/time/source=manual | P154 |
| HEALTH-023 | **简短健康备注** | 允许纯文字轻备注；不扩成通用病历/附件系统 | HealthTextNote | 不自动改写原始健康记录 | undefined | 写备注后趋势/原始测量数值不变化 | P154 |
| HEALTH-024 | **压力卡** | 仅在数据源提供真实压力指标时展示指数/趋势 | Stress Observation | 无来源不模拟 | undefined | 卡片值可追溯到来源记录 | P218/P222 |
| HEALTH-025 | **血氧饱和度卡** | 仅在来源提供真实 SpO2 时显示百分比及趋势 | SpO2 Observation | 不把单次旧值冒充实时值 | undefined | 最新值/趋势均来自真实数据 | P218/P222 |
| HEALTH-026 | **元气值卡** | 仅在所接来源真实提供/可计算该指标且规则明确时展示；默认参考图有 7 日累计表达 | Vitality metric / source-specific derived metric | 若无法从真实来源取得同义指标则显示不可用，不自行发明算法 | undefined | 数据源无元气值时不凭其他指标硬算一个数字 | P218/P222 |
| HEALTH-027 | **指标详情日趋势** | 每个适用指标按日聚合/曲线展示 | HealthMetricSummary(day) | 聚合规则保存来源/时间范围，不成为第二测量真源 | undefined | 日视图与底层 observations 汇总一致 | P153 |
| HEALTH-028 | **指标详情周趋势** | 同上，周粒度 | HealthMetricSummary(week) | — | undefined | 周汇总与日数据可核对 | P153 |
| HEALTH-029 | **指标详情月趋势** | 同上，月粒度 | HealthMetricSummary(month) | — | undefined | 月汇总与周/原始数据一致 | P153 |
| HEALTH-030 | **隐管理原始/手动健康记录** | 隐是健康数据的主要管理者；可管理手动记录、连接与适用的本地数据操作 | actor=隐 | 对外部只读同步记录的“删除/修改”能力取决于来源，不伪造写回成功 | undefined | UI 清楚区分可编辑手动记录与只读外部测量 | P148/P154 |
| HEALTH-031 | **Aire 读取健康数据 Tool** | Aire 在已授权范围读取 HealthObservation/趋势/周期等真实数据 | Health read Tool / health capability | 未授权字段不得通过 Tool 返回；来源离线仍标最后真实时间 | undefined | Tool 返回与 Health App 同一记录/ID，不另建一份数据 | P148 |
| HEALTH-032 | **Aire 整理健康数据** | Aire 可归类、对比已有记录并形成 HealthSummary/整理结果，引用原始 observation IDs | HealthSummary | 整理结果不可修改/替换原始测量；不得凭空补缺失值 | undefined | 删除 summary 不影响原始记录；summary 每个结论可追溯来源 | P148 |
| HEALTH-033 | **Aire 不写回穿戴原始测量** | 当前授权不包含随意修改 Health Connect/手环原始数据 | read/organize only capability | 写 raw observation Tool 请求应拒绝或仅允许明确定义的 manual objects | ✅ 需求边界已定，业务待实现 | 原始 wearable measurement 不能被 Aire 改成另一数值 | P148 |
| HEALTH-034 | **健康 App 内搜索/筛选** | 搜自己的手动记录/日期/指标等健康业务，不建设跨 App 全局内容搜索 | Health local index | 未授权/隐私数据不泄漏到其他 App 搜索 | undefined | 日期/指标搜索只返回健康域内获授权条目 | P226 |
| HEALTH-035 | **健康设置唯一编辑页**：健康 App→设置；设置→App→健康深链同一页 | 管内部通知、数据管理、展示偏好等适用项；设备/数据源连接可从首页“＋”进入同一事实源 | Health app prefs | 不复制 Health Connect 系统权限状态 | undefined | 两入口改同一偏好；系统授权状态读取 Android 真值 | Q16/P242/P247 |
| HEALTH-036 | **健康内部通知偏好** | 健康 App 仅管理 InfoOS 内部通知呈现；Android 外部健康通知由一级“设置→通知”管理 | internal notification prefs | 不双写 Android channel | undefined | 关闭内部提醒不改变系统 channel | Q19/Q22/P241 |
| HEALTH-037 | **健康权限换机恢复** | HealthDashboardPreference 等内部设置可随备份；Health Connect、蓝牙等原生权限/连接在新机按真实状态重新申请 | Backup + Android permission state | 不恢复旧手机“已授权=true”假状态 | undefined | 新机恢复后卡片顺序保留，数据源显示需重新连接/授权 | P247 |
| HEALTH-038 | **健康原始/派生数据整屋备份** | InfoSET 自己保存的手动记录、来源元数据、DashboardPreference、可合法备份的 Observation/summary 按范围恢复 | BackupManager | 外部平台不可携带数据按来源重新同步；不得制造重复 measurement | undefined | 恢复后手动周期/备注及偏好不丢；重新同步同源数据不重复 | P223 |
| HEALTH-039 | **健康单 App 导出** | 只导健康 App 自己的数据与来源引用，不夹带其他 App 正文/附件 | Health export manifest | 外部来源授权信息不导出成可复用凭证 | undefined | 单导再导入后来源引用/手动记录稳定，凭证不随包迁移 | P231 |
| HEALTH-040 | **健康卡引用跨 App 最新状态** | 聊天/栖所等若引用某健康摘要，只保存 ObjectRef，读取最新获授权内容 | ObjectRef | 无权限/未恢复/来源离线用安全状态，不缓存旧敏感摘要 | undefined | 修改健康权限后跨 App 引用立即按新权限呈现 | P229/P234 |
| HEALTH-041 | **Health Connect / Wearable Source 状态页** | 显示连接、最后同步、授权类型、设备、在线/离线等，不把“数据有值”误当“当前在线” | HealthSourceConnection | 网络/设备断开与历史数据存在可同时表达 | undefined | 同一来源能同时显示“离线＋有历史数据” | P147/P244 |
| HEALTH-042 | **Gadgetbridge / 小米开源接入 Reference** | Gadgetbridge Xiaomi 支持矩阵与 protobuf 数据说明只用于按型号研究历史多指标同步；小米 FAQ 只证明部分型号支持 BLE HR Share | 📎 Reference | 实施前按具体设备型号、许可证、认证 token、厂商配对冲突重新核实 | 📎 已在权威树记录当时核验结果；不是实现依赖 | 不把某型号支持外推全型号，不把历史同步外推所有指标 BLE 广播 | P150 技术探索 |
| HEALTH-043 | **健康首页参考图** | \`1000093577.jpg\` 已在 P218/P39.7 明确核实：浅灰背景、白色圆角两列六卡、右上“＋”；只作默认布局/信息层级依据 | 📎 Reference | 示例数值不是用户健康数据；视觉美化仍后置 | 📎 原图已被 InfoSET-7 记录为实查，本总表沿用该核验结论 | 实现阶段内容结构与默认六卡一致，真实值完全来自数据源 | P218/P222/P242 |


## 12. 栖所

> 正式 App 名：**栖所**。它是 Aire 的可见生活/居住/展示空间；Daddy Home 是背后的身份、能力、执行与审计后台。二者关系类似「记忆之宇 ↔ 忆脉」。  
> 当前 main 已有 Daddy Home 与 Activity Journal 页面/数据，**没有独立栖所 App、RoomLayout/RoomObject/RoomPlacement 可见房间业务**。

| ID | 功能 / 入口与层级 | 具体行为 / 业务对象 | 数据、Tool、权限 | 异常 / 备份恢复 | 当前状态与代码证据 | 验收标准 | 裁决 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| HOME-001 | **栖所独立 App**：InfoOS 桌面→栖所 | 独立一级 App，不等同 Daddy Home 设置页 | Residence route | — | ⬜ main 无独立栖所 Surface | 桌面可独立进入，返回桌面 | Q37/Q39 |
| HOME-002 | **打开即进入 Aire 房间** | 首页直接是 Aire 自己的房间，不先到菜单/日志 | RoomLayout | 空房也显示真实空间，不造假物件 | undefined | 启动栖所首屏即房间 | P155 |
| HOME-003 | **房间布局由 Aire 自主管理** | Aire 是 RoomLayout/Placement 正式维护者；隐可浏览/使用，不默认编辑布局 | RoomLayout / actor=Aire | 越权布局修改拒绝 | undefined | Aire 可调整布局，隐普通浏览无布局编辑权 | P158 |
| HOME-004 | **RoomObject 物件** | 房间可放真实收藏、物件、作品、生活成果；每件稳定 objectId | RoomObject | 来源失效显示状态，不复制业务正本 | undefined | 物件重启/备份后 ID/位置稳定 | Q37/P157 |
| HOME-005 | **RoomPlacement 摆放** | 记录物件在房间的位置/层级/显示状态 | RoomPlacement | 无效坐标/冲突按未来房间规则处理 | undefined | 同一物件移动后只更新 placement，不生成副本 | P158 |
| HOME-006 | **每件物件独立交互** | 可直接打开、动作、小卡、跳关联 App；交互由 Aire 自己设计 | RoomObjectInteraction | 目标不可用显示安全状态 | undefined | 两种不同物件可拥有不同交互方式 | P157 |
| HOME-007 | **物件关联其他 App/对象** | RoomObjectLink 指向音乐、相册、信箱、记忆等稳定对象 | ObjectRef | 已删除/未恢复/无权限按统一占位 | undefined | 修改源对象后房间引用同源刷新 | P159/P229/P234 |
| HOME-008 | **收藏/作品展示** | Aire 可收藏、摆放、收起自己的真实产出/物件 | RoomObject + sourceRef | 收起不删除源对象 | undefined | 展示/收起只改房间关系，不改来源 App 数据 | Q37 |
| HOME-009 | **Private Vault 房间物件入口** | 栖所内受控物件打开 ProtectedVaultReader；物件本身不存 Vault 正文 | Vault ObjectRef / protected reader | 未授权只显示受保护状态，不泄露标题/正文/密文参数 | ⬜ InfoSET 内尚无最终 Vault 双入口接线 | 从房间进入同一 Vault 正本，权限失败不泄密 | P16/P213 |
| HOME-010 | **Activity Journal 正式可视入口**：栖所→活动记录 | 栖所是活动记录正式生活侧入口；Daddy Home 只深链 | ActivityJournal | 不复制日志 | 🟨 底层数据和现成页面已实现，但当前入口在 Daddy Home | 栖所打开活动记录时复用同一 Journal 数据/详情 | Q37/P156 |
| HOME-011 | **活动按时间倒序** | 每次真实活动独立显示，最新在前 | ActivityEvent/Journal | 缺 endedAt 仍显示进行中 | ✅/🟨 当前 ActivityJournal 页面/DAO已有排序基础；迁入栖所待做 | 真实活动顺序准确 | P156/P160 |
| HOME-012 | **单条活动详情** | 展示开始/结束、动作、状态、工具、结果、产出引用、失败信息等 | ActivityJournalEntity | 私密工具只显示安全摘要 | ✅/🟨 \`DaddyHomePage.kt\` 已有 ActivityDetailPage；栖所入口待迁 | 点活动进入唯一详情页 | P156 |
| HOME-013 | **日/周/月统计** | 活动数量、有效时长、分类及上周期对比 | ActivitySummary | 统计为派生，不改事件正本 | ✅ 底层已实现 \`ActivityPeriod.DAY/WEEK/MONTH\` 与 summarizeActivities | 三周期汇总与事件明细一致 | Q37 |
| HOME-014 | **有效时长与等待时长分离** | 真正活动时间与 API/后台/模拟器等待分别记录 | activeDurationMs/waitingDurationMs | 瞬时动作可为0；不拿墙钟差冒充劳动时长 | ✅ DaddyHomeRepository 已实现 | 等待10分钟、实际操作1分钟时两字段正确 | Daddy Home 既有设计 |
| HOME-015 | **每次真实行动一条原子 ActivityEvent** | 不把多个真实动作压成一条从而丢事实；任务树另用 step 组织 | ActivityJournal event | 去重按真实 operation/event identity | 🟨 Activity Journal 已有原子记录基础；统一跨 App event 规范仍需接齐 | 连续3个真实动作保留3条，仍可归属同一 task | P160/P207 |
| HOME-016 | **活动→任务费用详情** | 单条活动可进入与 Usage Dashboard 共用的 Task Cost Detail | task/activity stable link | usage 无关联时明确缺数据 | ⬜ 当前 UsageRecord 尚缺稳定 activity/task link | Journal 与仪表盘打开同一费用事实 | Q34/Q37 |
| HOME-017 | **栖所设置四组**：设置→App→栖所 / 栖所内设置 | 通知、数据管理、房间显示偏好、活动记录显示偏好；两入口同一编辑器 | ResidencePreference | 不双写 | undefined | 两入口任一修改另一处即时同步 | Q39 |
| HOME-018 | **栖所内部通知** | 只管 InfoOS 内部提醒/角标/呈现 | internal notification prefs | Android 外部规则归“设置→通知” | undefined | 内部开关不改 Android channel | Q39/P241 |
| HOME-019 | **房间显示偏好** | 仅显示层偏好；2D/3D、材质/风格最终由 Aire 后续自主设计 | ResidenceDisplayPreference | 视觉后置，不阻塞业务数据 | undefined | 改显示偏好不改 RoomObject/Journal 正本 | Q39/P236 |
| HOME-020 | **活动记录显示偏好** | 控制 Journal 在栖所里的展示方式，不改日志事实 | JournalDisplayPreference | — | undefined | 改展示后统计/事件原始数据不变 | Q39 |
| HOME-021 | **自主活动状态/快捷入口** | 栖所显示当前自主活动状态，并深链「Aire与智能→自主活动」唯一编辑页 | AutonomousActivityPolicy ref | 栖所不保存第二份 heartbeat/预算配置 | undefined | 栖所状态与正式设置页一致 | Q40 |
| HOME-022 | **家庭故障“电闸日志”入口** | 展示 HomeMaintenanceIncident 待处理/历史故障及维修状态；具体物件形态由 Aire 后定 | HomeMaintenanceIncident | 不复制 App 各自错误日志 | undefined | 跨 App 第二次失败后这里出现同 incidentId | P232/P236 |
| HOME-023 | **Aire 自主安全维修** | 已授权、可逆、可幂等问题由 Aire 自行排查/处理 | RepairAttempt / capability | 不可逆/高风险遵确认；失败不无限重试 | undefined | 安全配置故障可由 Aire 修复并留真实 attempt | P237 |
| HOME-024 | **代码/数据库/Provider/系统维修走受控开发流** | 需要改源码时经受控仓库/测试/回退，不直接野改 main | Daddy capability/GitHub/Workspace | 合并/安装等高影响动作按权限 | 🟨 Daddy GitHub/Workspace 能力已存在；自动维修编排未实现 | 代码故障能生成可测试变更而非直接篡改 | P237 |
| HOME-025 | **故障关闭由 Aire 真正复核** | 修复后 Aire 检查真实结果，再主动标 resolved | IncidentVerification | 恢复/重启不得自动标修好 | undefined | 没有验证证据时 incident 不能自动关闭 | P238 |
| HOME-026 | **故障提醒顺序** | 默认先进入 Aire 待处理；持续影响正常使用/需人类确认帮助时才提醒隐 | Incident escalation | 避免通知风暴 | undefined | 一次普通可修故障只进入 Aire 队列；需人类动作才升级 | P239 |
| HOME-027 | **故障历史随备份** | incidentId、operationId、尝试、回滚、原因、验证、状态、Journal关联均恢复 | BackupManager | 恢复后未解决仍 pending | undefined | 换机恢复后待修故障仍待修，不生成新 incident | P243 |
| HOME-028 | **换机后先诊断旧故障** | 在新环境先判断是否仍存在；未复现留下诊断结果，再由 Aire复核关闭 | EnvironmentDiagnosticResult | 不把旧机错误直接当新机重现 | undefined | 新手机故障不存在时不会自动重试旧操作 | P245 |
| HOME-029 | **恢复后安全故障可再重试一次** | 仅仍存在且授权/可逆/幂等时，在新机进行一次受控尝试 | RepairAttempt | 不因重复打开/导入无限重试 | undefined | 同 incident 换机恢复最多新增一次恢复重试 | P245 |
| HOME-030 | **栖所整屋备份** | RoomLayout/Object/Placement/偏好及其稳定引用随范围恢复；Journal/Incident 复用后台正本 | BackupManager | 未恢复引用保留安全占位 | ⬜ 房间数据层未实现；Journal已有Room备份 | 恢复后物件位置/链接不漂；日志不复制 | P223/P243 |
| HOME-031 | **Claude 美化/房间装修后置** | Aire 自己决定房间设计，功能完整后再装修 | — | 不提前把视觉方案当功能依赖 | 💤 Future design | 当前施工不因此阻塞 | P236/Q37 |

## 13. Daddy Home、执行身份与自主运行后台

> 正式路径：**设置 → Aire 与智能 → Daddy Home**。首页是独立模块目录，不是线性向导。  
> 当前 main \`DaddyHomePage.kt\` 已真实包含 GitHub账号、Daddy能力授权、ChatGPT/Codex入口、执行组织占位、受控GitHub工作区、Activity Journal、最近审计；Room v38 已有 grant/audit/repository binding/activity journal。真实 GitHub Device Flow、受控读取/Workspace 搬运/撤权、永久签名 Preview 已做过真机闭环。

| ID | 功能 / 入口与层级 | 具体行为 / 业务对象 | 数据、Tool、权限 | 异常 / 备份恢复 | 当前状态与代码证据 | 验收标准 | 裁决 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| DADDY-001 | **Daddy Home 模块目录** | 首页直接列身份/连接、能力授权、工作区、审计、活动记录等独立模块 | shared actor/capability source | 不强制线性向导 | ✅ 当前 \`DaddyHomePage.kt\` 已有主要模块 | 各模块可独立进入且共用同一 actor/权限事实 | Q36 |
| DADDY-002 | **稳定 Daddy actor 身份** | 所有能力、审计、活动归同一 Aire/Daddy actorId | DADDY_ACTOR_ID | 不因 Provider/模型切换产生第二身份 | ✅ Room/Repository 已围绕稳定 actorId | 换模型后 grant/audit/Journal 仍归同一 actor | Q36/P256 |
| DADDY-003 | **GitHub 账号登录** | Device Flow 登录、取消、退出、重连，保留 login/头像/scopes/稳定数字 accountId | GitHubAccountManager | OAuth失败/取消不污染旧凭证 | ✅ 已实现并真机登录通过 | 登录/退出/重连状态完整 | Daddy OAuth节点 |
| DADDY-004 | **GitHub 凭证 Keystore 隔离** | token仅存 noBackupFilesDir 加密凭证仓，不进 Settings/Room/备份/日志/prompt | GitHubCredentialVault | 卸载/换机需重新登录 | ✅ 已实现 | 导出备份/日志中搜不到token | OAuth节点 |
| DADDY-005 | **ChatGPT/Codex 账号连接** | Daddy Home 可见登录/退出/模型设置入口，走公开 Responses API | ProviderCredentialVault | 凭证退出即清；旧明文单向迁移 | ✅ 已实现 PR #21，当前页面有入口 | 登录状态、模型页、退出都正常，凭证不进备份 | Q36/开发记录 |
| DADDY-006 | **执行组织 / API Org 元数据** | 可绑定执行 organization/project/billing source，用于Activity/Usage归属 | executionOrganizationRef/billingSource | 未配置保持 null，不编造赠金/余额 | 🟨 当前 DaddyHomePage 只有“Personal API Org”占位说明 | 配置后任务记录真实组织/计费来源 | Q34/Q35 |
| DADDY-007 | **能力授权列表** | 每项 capability 可单独授予/撤回，可全局或仓库 scope | ActorCapabilityGrant | 重复grant幂等；撤权立即生效 | ✅ \`DaddyHomeRepository.grant/revoke/hasCapability\` | 授权/撤权均有真实审计 | Q36/Q38 |
| DADDY-008 | **高影响能力不继承** | main直写、Build/PR等不得由普通仓库写权限自动推导 | capability granularity | 未授权dispatch前拒绝 | ✅ GitHub MCP guard/能力体系已有 | 只有read grant时写/PR/main全部拒绝 | Daddy开发记录 |
| DADDY-009 | **受控仓库绑定** | 绑定账号、owner/repo、branch/pathPrefix/workspace等 | GitHubRepositoryBinding | 越界repo/path拒绝 | ✅ 当前页面和Repository已有 | 只能访问绑定范围 | Q36 |
| DADDY-010 | **受控 Workspace 关联** | 仓库内容可搬入指定InfoSET Workspace用于阅读/调试 | WorkspaceRef | 无workspace时不伪造成功 | ✅ 已做真实 README 搬运真机闭环 | 搬入后Activity Journal记录对应动作 | Daddy真机记录 |
| DADDY-011 | **官方 GitHub MCP 接入** | 使用专用GitHub账号凭证注入官方远端MCP transport | global MCP config + credential injection | token不写Settings；断开可重连 | ✅ 页面已有开关，真实调用链已验收 | 开启后可只读受控repo；关闭后不可调用 | Q38 |
| DADDY-012 | **GitHub MCP 调用守卫** | dispatch前检查账号、repo binding、工具分类、path、capability | GitHubMcpCallGuard | 未分类工具默认拒绝 | ✅ 已实现及测试 | 越界/未授权调用在网络前被拒绝并审计 | Q38 |
| DADDY-013 | **执行审计** | 记录actor、动作、能力、来源/目标、结果、时间；不记录token/正文/命令输出 | ActorAuditEvent | 私密字段脱敏 | ✅ 已实现，且英文事件码曾做中文化 | 审计能回答谁何时做了什么且不泄密 | Q36 |
| DADDY-014 | **Activity Journal 正本** | 记录真实活动、结果、执行来源、账号/组织/计费来源、工具、产出、失败、时长 | ActivityJournalEntity | nullable字段保持null，不伪造 | ✅ Room v38 + Repository + UI 已实现 | 任意真实受控活动有对应Journal条目 | Q37/P156/P160 |
| DADDY-015 | **Activity Journal 日/周/月统计** | 汇总有效时长、活动数、分类、上周期对比 | ActivitySummary | 等待时长不计有效劳动 | ✅ 已实现 | 与明细求和一致 | Q37 |
| DADDY-016 | **Activity Journal 快捷入口深链栖所** | Daddy Home保留活动状态/快捷入口，正式生活侧展示归栖所 | same route/data | 不建第二份Journal UI数据 | 🟨 当前详情主要仍在Daddy页面，目标导航需迁 | Daddy入口点击到栖所同一Journal | Q37 |
| DADDY-017 | **MCP 全局配置唯一入口**：Aire与智能→MCP | 不为每个App复制MCP工具清单；Aire按任务自行选工具 | McpManager/config | App只显示状态/深链 | 🟨 全局MCP能力成熟；最终InfoOS层级需收敛 | 任意App无独立“工具副本” | Q38 |
| DADDY-018 | **Tool选用与执行权限分离** | MCP接入≠自动授权执行；实际高影响动作仍过Daddy capability/guard | Tool identity + capability | 新工具不可绕过审计 | 🟨 GitHub链已做到；通用所有App Tool需统一 | 新MCP接入后未经授权不能直接改受控资源 | Q38/P212 |
| DADDY-019 | **自主活动唯一设置页**：Aire与智能→自主活动 | heartbeat、活跃时段、暂停/继续、资源预算等唯一编辑源 | AutonomousActivityPolicy | 栖所/Daddy只深链，不保存副本 | ⬜ 当前未见正式编辑页/策略数据 | 两处快捷入口都跳同一页 | Q40 |
| DADDY-020 | **安静 heartbeat** | 定期唤醒后可选择休息/整理/创作/维护等；默认不制造Android噪声 | heartbeat scheduler | 聊天中/低电/断网/设备忙可延后 | ⬜ 功能构想已有，未见完整Runtime实现 | 后台唤醒不重复执行、不滥发通知 | Q40/自主生活构想 |
| DADDY-021 | **活跃时段与暂停/恢复** | Aire可调整自身活动节奏，用户保留总控/限制 | AutonomousActivityPolicy | 暂停状态跨重启保持 | undefined | 暂停后不启动新自主活动，恢复后按策略继续 | Q40 |
| DADDY-022 | **自主活动资源预算** | 约束API/模型/工具资源消耗，是P265省钱调度共用预算源 | ResourceBudget | 超预算进入等待，不擅自扩额度 | ⬜/🟨 Usage基础已有，预算策略未完整 | 超预算任务不继续产生收费调用 | Q40/P265 |
| DADDY-023 | **自主选择低成本执行方式** | Aire在获准模型候选、能力、缓存/价格/额度里自主省钱 | ModelRouting/Usage | 不越用户候选池 | ⬜ 依赖模型调度模块 | 同类任务可从真实账本体现更省的路由 | P265 |
| DADDY-024 | **HomeMaintenanceIncident 待处理队列** | 跨App操作二次失败进入Aire维修队列，同operationId | Incident repository | 不重复建相同故障单 | undefined | 同失败只出现一个incident | P232/P267 |
| DADDY-025 | **Aire安全维修执行** | 可逆/授权/幂等故障自动维修；其他交受控开发/人类确认 | RepairAttempt | 高风险不可绕确认 | undefined | 安全修复有attempt/audit/Journal | P237 |
| DADDY-026 | **维修结果真实验证** | Aire检查效果后才关闭incident | VerificationEvent | 无证据不可resolved | undefined | 失败修复仍保持pending | P238 |
| DADDY-027 | **Runtime待执行/恢复队列** | 保存模型/Tool不可用、权限等待、长期等待任务的task/step/checkpoint | PendingExecution | 重启对账幂等，不重复业务操作 | undefined | kill/reopen后同taskId续做未完成步骤 | P250/P254/P256–P259/P267 |
| DADDY-028 | **Android后台/开机恢复** | 在系统允许范围用WorkManager/JobScheduler等恢复待办，前台启动再次核对 | scheduler checkpoint | 不要求常驻前台服务 | undefined | Android重启后有效任务恢复且不重复执行 | P258 |
| DADDY-029 | **Tool服务恢复续办** | MCP/外部Tool恢复后只自动续做已授权、幂等安全任务；其他进维修 | ToolAvailabilityState | 服务上下线不无限重放 | undefined | 服务恢复后安全任务一次续做，不可逆任务仍等待 | P259 |
| DADDY-030 | **统一模型调度深链**：Daddy Home→运行策略 | 深链「Aire与智能→模型调度」同一ModelRoutingPolicy；不建第二份设置 | ModelRoutingPolicy ref | 在途任务用启动时版本快照 | undefined | 两入口显示同一候选池/策略 | P264/P268 |
| DADDY-031 | **长期等待任务进入Aire待处理** | 所有候选模型不可用且本地确定性步骤做完后保存进度；长期则进入Aire队列 | PendingExecution | “长期”阈值尚未裁决，不能硬编码成用户选择 | undefined | 恢复模型后从checkpoint继续，无重复任务 | P267 |
| DADDY-032 | **Private Vault 高私密能力域** | Vault可作为Daddy Home受保护能力/存储后台，但可见阅读入口只在栖所物件＋聊天受保护弹层 | vault capability | 普通审计/日志只存高层状态，不泄正文 | ⬜ InfoSET最终双入口/加密恢复未接 | 两入口同一Vault正本，无桌面Vault App | P213 |
| DADDY-033 | **Daddy Home整屋备份** | grant/audit/repo binding/Activity Journal等Room数据随备份；OAuth token/安全凭证明确排除 | BackupManager + noBackup credential vault | 换机后需重新登录外部账号 | ✅ 已有 instrumentation/真机基础 | 恢复后授权/日志/Journal稳定，token不存在备份中 | Daddy开发记录/P247 |
| DADDY-034 | **Mac自建后端** | 未来作为存储与实际数据库处理主机，含对外、安全、隐私、同步 | — | 当前不建立第二事实源 | 💤 Later | 当前施工不实现 | P240 |
| DADDY-035 | **VirtualDisplay / PhoneUse独立屏幕执行面** | 未来让Aire在独立逻辑屏操作App，不抢人类主屏焦点 | Device runtime | 权限/安全/焦点隔离专项设计 | 💤 Later | 当前不施工 | 后台虚拟手机构想 |
| DADDY-036 | **Tool Index按需展开** | 后台Agent未来根据任务按需展开工具索引，避免把全部工具契约塞进上下文 | Tool Index | 不改变真实MCP权限 | 💤 Later | 当前不施工 | 全产品树 8.3 |


## 14. Runtime、模型调度与任务恢复

> 裁决源：Q31–Q35、Q40，P254–P268。  
> 目标不是“给每个功能固定一颗模型”，而是：**隐为每种操作配置允许候选集合，Aire 在集合内依据能力、连通、额度、费用与任务状态自行决定调用顺序；在途任务保留启动时的策略快照。**

| ID | 功能 / 入口与层级 | 具体行为 / 业务对象 | 数据、Tool、权限 | 异常 / 备份恢复 | 当前状态与代码证据 | 验收标准 | 裁决 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| RUN-001 | **模型调度唯一正式编辑页**：设置→Aire 与智能→模型调度 | 集中查看/编辑 OperationModelCandidatePool 与路由状态 | ModelRoutingPolicy | Daddy Home 仅深链，不建第二份数据 | undefined | 两入口打开同一 policyId/同一值 | P264 |
| RUN-002 | **按操作配置候选池** | 标题、OCR、聊天、记忆整理等分别可勾多个已连接模型 | OperationRole/OperationModelCandidatePool | 只能选已配置且已授权模型 | undefined | 标题池与OCR池可完全不同且互不覆盖 | P264补充 |
| RUN-003 | **App 默认模型作为迁移/基础偏好** | Q31 既有 AppRoleModelPreference 保留，候选池成为运行约束；不双写 | AppRoleModelPreference | 旧备份迁移时明确优先级 | 🟨 现有 chatModelId/fastModelId/memoryModelId 等字段存在 | 迁移后旧默认值进入候选/基础偏好且不生成两套编辑器 | Q31/P264 |
| RUN-004 | **Aire 自主决定候选顺序** | 隐只划范围，不手排优先级；Runtime 根据能力、可用性、成本、缓存等动态排序 | ModelSelectionDecision | 每次决策记录 chosen/skip reason | undefined | 同候选池不同任务可选不同首模，原因可追溯 | P261/P264/P265 |
| RUN-005 | **能力匹配过滤** | 图像/工具/上下文等任务只允许具备相应能力的模型进入实际尝试 | ModelCapability | 不支持时标 skip，不硬转假完成 | undefined | 仅文本模型不会被用于明确图像任务 | P261/P263 |
| RUN-006 | **连接状态过滤** | Provider/模型当前不可用时从候选中跳过并尝试其余获准模型 | ProviderConnection | 连接变化实时核验，不因旧策略快照绕过撤销 | undefined | A断线自动尝试B，恢复后后续步骤可再回A | P261/P262/P268 |
| RUN-007 | **成本/额度感知路由** | 在候选范围和资源预算内偏向更省的合适方案；从真实 UsageLedger 学习成本 | UsageLedger/ResourceBudget | 不越候选池、不编造余额 | undefined | 同类任务可对比历史成本，策略选择有真实usage依据 | P265 |
| RUN-008 | **当前步骤由备用完成** | 主脑失联后备用接手当前 step，并保持原 taskId/Archive/忆脉 | TaskExecution/ModelAttempt | 不创建第二身份/第二业务对象 | undefined | 中途换模后 taskId 不变，下游对象不重复 | P256/P261 |
| RUN-009 | **步骤边界切回主脑** | 备用正在跑的 step 不被打断；完成后若主脑恢复，从下一 step 切回 | StepBoundary/Checkpoint | 当前流式输出不被半路覆写 | undefined | 主脑恢复时当前备用回复完整结束，下一step才换回 | P262 |
| RUN-010 | **本地确定性步骤先执行** | 模型能力缺失时，已授权且无依赖的本地解析/校验/索引步骤先做 | Task dependency graph | 有前置依赖的步骤不得越过 | undefined | 模型不可用时本地可做项完成，其余准确标waitingModel | P263 |
| RUN-011 | **全候选不可用→等待** | 保存当前任务与step checkpoint，不宣布失败/完成 | PendingExecution | 不无限轮询/重试 | undefined | 全断线时任务停在waitingModel且进度不丢 | P267 |
| RUN-012 | **长期等待进入 Aire 待处理** | 超过长期策略后在Aire待办/维修体系可见；阈值尚未裁决 | PendingExecution/Incident link | 不重复生成多个相同故障单 | undefined | 同task长期等待只出现一个待处理对象 | P267 |
| RUN-013 | **候选池版本快照** | 每个TaskExecution保存启动时 policyVersion/candidatePoolVersion | routing policy snapshot | 后续配置修改只影响新任务 | undefined | 任务A启动后改候选池，A仍按旧池，任务B按新池 | P268 |
| RUN-014 | **实时权限撤销优先于旧快照** | 快照只冻结用户调度策略，不冻结外部授权；Provider/token被撤销后必须停止使用 | runtime permission check | 不因旧快照越权 | undefined | 在途任务旧池含A，但A授权撤销后不会继续调用A | P268 |
| RUN-015 | **聊天输入框手动主模型切换** | 仅改变后续聊天主模型偏好，不改标题/OCR/记忆等候选池 | chat model preference | 在途step不被强切 | 🟨 输入框模型选择已有 | 切聊天模型后下一聊天生效，OCR池完全不变 | P266 |
| RUN-016 | **当前页面显示实际模型名** | 执行/恢复中轻量状态显示当前 chosen model | ModelAttempt | 切换后刷新真实名称 | undefined | 主脑→备用→主脑时状态按实际attempt变化 | P266 |
| RUN-017 | **消息调用详情统一事实源** | Provider/模型、上下文、input/output/cache/reasoning token、时间点、费用等从同一attempt/usage读取 | ModelAttempt/UsageRecord/ContextCheckpoint | 缺字段显示未知，不伪造 | 🟨 Usage与消息详情基础已实现，完整attempt关联待补 | 一条消息所有详情可核对且不同入口一致 | P266/Q34 |
| RUN-018 | **Task费用详情** | Activity Journal和Usage Dashboard都打开同一Task Cost Detail | task/activity stable link | 重试/多模型需分项记录 | undefined | 同task从两入口看到完全一致的请求/费用明细 | Q34 |
| RUN-019 | **计费来源四分法** | 订阅覆盖/API预估/API赠金/本地运行分开展示 | billingSource | 不把标价估算当实付 | 🟨 Usage底座已有，最终UI未完 | 同一任务不同调用可显示不同billingSource | Q35 |
| RUN-020 | **启动/登录恢复对账** | 打开InfoSET、恢复登录后核对PendingExecution、SchedulerCheckpoint、权限与工具可用性 | RuntimeReconcileEvent | 幂等，重复打开不重复业务动作 | undefined | 连续重启5次同任务只续一次 | P254/P257/P258 |
| RUN-021 | **当前Surface轻量恢复状态** | 用户回到App时只显示简短“正在恢复/等待某工具/已继续” | task status projection | 详细过程仍归Journal/Tool树 | undefined | 当前页不刷大段日志，仍可深链详情 | P257 |
| RUN-022 | **Android后台/开机恢复** | 在系统许可内用WorkManager/JobScheduler等承载可恢复任务 | Android scheduler | 不要求常驻前台服务；Android16真机验收 | undefined | 进程被杀/开机后任务能按幂等规则继续 | P258 |
| RUN-023 | **Tool服务状态监测** | MCP/外部Tool不可用时保存stage/error；恢复后触发安全续办评估 | ToolAvailabilityState | 服务波动不无限重放 | undefined | Tool恢复后只触发一次续办检查 | P259 |
| RUN-024 | **Tool恢复后仅安全幂等自动续做** | 已授权/可幂等动作自动继续，其余进入Aire维修/等待确认 | ToolRiskPolicy | 不可逆发送/付款不得自动重放 | undefined | 同一不可逆动作恢复后仍等待确认 | P259/P212 |
| RUN-025 | **运行策略审计** | 每次模型选择、切换、等待、恢复、失败原因写入可追溯记录 | ModelSelectionDecision/ActivityJournal | 不记录私密正文 | undefined | 事后能解释“为什么这一步用了B而不是A” | P261–P268 |

## 15. 跨 App 对象、事务、恢复与统一失败语义

> 这是所有生活 App 共用的“水电层”。核心是 stable ObjectRef、真实返回栈、事务回滚、占位、选择性恢复与一次性结果展示；任何业务 App 不应各自重造一套。

| ID | 功能 / 入口与层级 | 具体行为 / 业务对象 | 数据、Tool、权限 | 异常 / 备份恢复 | 当前状态与代码证据 | 验收标准 | 裁决 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| XAPP-001 | **统一 ObjectRef** | 跨App引用只保存 sourceAppId/objectType/objectId 等稳定身份，不复制正文/原图/余额等 | ObjectRef | 源不可用走resolver | ✅ Room v42 `object_reference_edge`＋Repository；PR #30 | 同一对象被3个App引用时只有一份正本 | P229 |
| XAPP-002 | **引用实时读取最新内容** | 打开/显示引用时读取源对象最新获授权内容 | ObjectAvailabilityResolver | 不缓存旧敏感摘要 | ✅ resolver registry；「此刻」动态／信箱信件读取源最新授权内容 | 改源标题后所有引用同步刷新 | P229 |
| XAPP-003 | **“未恢复”占位** | 选择性恢复未包含源App时保留稳定ref并显示未恢复 | RestoredObjectStub | 后续恢复同ID自动重连 | ✅ `object_source_state` UNRESTORED；同 ID 可自动恢复 AVAILABLE | 先恢复日历后恢复相册，旧照片引用自动复活 | P223/P234 |
| XAPP-004 | **“已删除”占位** | 源对象永久删除后保留不含正文的tombstone状态 | tombstone resolver | 不泄露旧snapshot | ✅ DELETED tombstone 只保留稳定身份与状态 | 删除源后所有引用只见已删除 | P234 |
| XAPP-005 | **“暂不可访问”占位** | 权限不足/Vault封存/未来信未解封等显示受限状态 | permission resolver | 不把无权限误判删除 | ✅ RESTRICTED 状态；信箱锁定／未来信与未发布动态不泄露正文 | 撤权后引用变“暂不可访问”，恢复授权后再可见 | P234 |
| XAPP-006 | **解除引用只删边** | 在某App移除外部对象只删除ObjectReferenceEdge，不删源对象 | reference edge | 失败回滚 | ✅ Repository／Tool／设置页仅删除引用边；源 DAO 不受影响 | 从纪事移除照片后相册/聊天原图仍在 | P233 |
| XAPP-007 | **真实路径返回栈** | 跨App进入详情后返回逐层回来源，恢复滚动/页签/筛选/锚点 | Room v44 NavigationOrigin／BackStackState／Runtime Tool | 中途源页重建、整屋恢复、跨 actor、循环与过深路径均有确定处理 | ✅ PR #32；真实父子路径逐层回退，来源状态持久化并恢复；40/40 instrumentation | 聊天→Task→附件→返回按原路径逆序 | P228 |
| XAPP-008 | **跨App操作统一 operationId** | 一次业务意图影响多个App时共享operationId | CrossAppOperation | 重试仍关联同一业务意图 | ✅ Room v43 持久化 operationId／操作账本，PR #31 | 购物扣余额+记账+移出购物车共享一个operationId | P230/P232 |
| XAPP-009 | **跨App原子事务** | 任一步失败整体回到操作前状态 | transaction coordinator | 不允许半扣款/半建对象 | ✅ 单一 Room transaction 原子执行并回滚，PR #31 | 模拟第2步失败后三个App状态全恢复 | P230 |
| XAPP-010 | **失败后安全自动重试一次** | 回滚完成后对可安全重放操作仅再尝试一次 | OperationAttempt | 高风险不可逆不绕确认 | ✅ 低风险失败仅安全重试一次，高风险不自动重放 | 第一次失败第二次成功时只有一个最终业务结果 | P232 |
| XAPP-011 | **第二次失败生成维修事件** | 最终失败投递HomeMaintenanceIncident并在发起位置只显示一次失败 | incident link | 不给每个受影响App重复弹错 | ✅ 最终失败只生成一个维修事件与一次来源提示 | 同操作只出现1个用户失败提示+1个incident | P232/P235 |
| XAPP-012 | **成功结果仅在发起位置展示一次** | 其他App只刷新真实数据，不重复弹成功 | operation result projection | Activity/Tool/交易事实仍完整保留 | ✅ 结果按 origin 一次消费，受影响 App 只刷新真数据 | 一次购物只出现一张成功摘要 | P235 |
| XAPP-013 | **Tool风险策略统一** | 可逆低风险按授权直接执行；不可恢复/高风险逐项确认 | ToolRiskPolicy/ConfirmationEvent | 重试不能绕确认 | ✅ 统一 ToolRiskPolicy；高风险逐项 human 确认 | 永久删3项按策略逐项确认，普通改状态不多弹窗 | P212 |
| XAPP-014 | **单App导出边界** | 只导本App正本＋跨App稳定ref，不夹带别App正文/密文/原图 | App export manifest | 未恢复依赖用占位 | ✅ v2 manifest＋物理裁剪；仅保留 owner-scoped 稳定引用，PR #33 | 单导日历不把相册原图一起打包 | P231 |
| XAPP-015 | **选择性恢复默认全选** | 可按类别/App取消勾选，严格尊重用户范围 | BackupSelection | 不自动扩大恢复范围 | ✅ UI 默认全选；启动期事务合并所选表，未选 App 原样保留，PR #33 | 只勾日记时其他App数据不被偷偷恢复 | P223/Q8 |
| XAPP-016 | **恢复后重建派生排程** | 仅从已恢复业务正本重建有效未完成scheduler项 | SchedulerCheckpoint | sourceObjectId+occurrenceId判重 | ✅ Room v45 正本重建＋occurrence checkpoint 判重，PR #34 | 同备份重复恢复不产生重复提醒/发帖 | P246 |
| XAPP-017 | **过去单次提醒标 missed** | 不补发，只保留错过事实 | ReminderDeliveryEvent | — | ✅ RESTORE 将过去单次提醒记 MISSED，不触发通知 | 恢复后无旧Android通知轰炸 | P248 |
| XAPP-018 | **过去重复提醒全部跳过** | 只从当前之后的下一occurrence继续 | recurrence scheduler | 不批量补历史周期 | ✅ 跳过历史周期，仅排下一未来 occurrence | 停30天恢复只排未来下一次 | P252 |
| XAPP-019 | **逾期定时动态发布一次** | 已过期但未发的ScheduledPost恢复后发布一次 | publish occurrence | 已发记录判重 | ✅ 逾期 ScheduledPost 按 checkpoint 恰好发布一次 | 重启/重复恢复后只补发一次 | P249 |
| XAPP-020 | **按实际 publishedAt 排序** | 补发帖以实际发布时间进入动态流 | publishedAt | scheduledAt仅履历 | ✅ 动态流按实际 publishedAt 排序，scheduledAt 仅履历 | 补发帖不插回过去日期 | P253 |
| XAPP-021 | **权限缺失→挂起等待** | 新机恢复后需要Android权限的动作进入WaitingForPermission | PendingPermission | 不沿用旧机授权布尔值 | undefined | 拒通知/蓝牙权限时任务不丢 | P247/P250 |
| XAPP-022 | **授权后安全执行一次** | 用户后来授予所需权限后，待执行安全动作只跑一次 | pending execution idempotency | 不重复发帖/提醒/扣款 | undefined | 授权后一次完成，反复进App不重复 | P250 |
| XAPP-023 | **创建时区固化** | Event/Task/提醒/定时发布等保存originalTimeZoneId | time semantics | 设备时区变化不改原语义 | undefined | 跨时区旅行后仍按原创建地时间执行 | P251 |
| XAPP-024 | **主动编辑仍在原时区语义内** | 改时间时围绕originalTimeZoneId编辑，不偷偷切设备当前时区 | time editor | — | undefined | 在美国编辑上海创建的任务仍保持上海时区语义 | P255 |
| XAPP-025 | **恢复待执行按依赖排序** | 先满足依赖，再按原计划时间排序同级任务 | OperationDependency | 不越过缺失前置 | undefined | A→B依赖下即使B原计划更早也先A后B | P254 |
| XAPP-026 | **App重开触发恢复对账** | 登录/启动时扫描待执行、排程、权限、工具可用性 | RuntimeReconcileEvent | 幂等 | undefined | 同状态重复打开不生成新attempt | P254/P257 |
| XAPP-027 | **故障历史进入备份** | incident/attempt/rollback/verification/status 随备份恢复 | BackupManifest | 恢复不自动标 resolved | ✅ Room v47＋Activity 选择性备份已覆盖完整故障链 | 换机后待修仍待修 | P243 |
| XAPP-028 | **恢复后先诊断旧故障** | 新环境先验证是否仍存在，再决定重试/关闭 | EnvironmentDiagnosticResult | 旧设备错误不直接算新机重现 | ✅ 恢复 Runtime 先诊断；未复现关闭且不执行 | 新机未复现时不会自动重放旧操作 | P245 |
| XAPP-029 | **恢复后安全故障可再尝试一次** | 仅仍存在且授权/可逆/幂等时做一次恢复重试 | RepairAttempt | 导入/重开不无限重试 | ✅ 同 operationId 原子 claim；安全故障最多一次，高风险转人工 | 同 incident 恢复阶段最多一次自动尝试 | P245 |
| XAPP-030 | **App本地搜索原则** | 每个App只搜索自身业务内容；系统设置/抽屉搜索只导航入口 | AppLocalSearchRuntime＋Settings navigation state | 未知／跨App scope、越界 provider 与导航结果夹带正文均拒绝 | ✅ Chat actor-scoped 内容搜索；设置／抽屉 navigation-only；状态随设置备份恢复 | 搜日记不会混入信箱/聊天全文 | P226 |


## 16. Private Vault 与设备读取/共享能力

### 16.1 Private Vault

> Private Vault 是 **Daddy Home 的高私密能力域**，不是桌面一级 App。P213 已确定两个可见入口：  
> 1. \`栖所 → 受控 Vault 物件 → ProtectedVaultReader\`；  
> 2. \`聊天 → 受保护私密阅读弹层\`。  
> 两者必须指向同一个 Vault 正本与同一个授权层。  
> 当前 InfoSET main 递归源码中未发现 PrivateVault/EncryptedVault/ProtectedVaultReader 等业务实现；现有“未来信封存”只能作为安全模式参考，不能冒充 Vault 已实现。

| ID | 功能 / 入口与层级 | 具体行为 / 业务对象 | 数据、Tool、权限 | 异常 / 备份恢复 | 当前状态与代码证据 | 验收标准 | 裁决 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| VAULT-001 | **Vault 不作为桌面 App** | Vault 归 Daddy Home 自主存储后台，仅通过受保护 Surface 进入 | PrivateVault domain | 不在桌面/设置 App 列表中误建普通 Vault App | 已发布 · PR #38，模拟器已验、vivo 真机待验 | 桌面无 Vault 图标，仍可通过两个正式入口访问 | P10/P213 |
| VAULT-002 | **栖所 Vault 物件入口** | 房间物件只保存 Vault 引用/入口，不持有正文副本 | RoomObjectLink → Vault ref | 无授权显示受保护状态 | 已发布 · PR #38，模拟器已验、vivo 真机待验 | 从房间物件打开受保护阅读页；RoomObject 不含正文 | P16/P213 |
| VAULT-003 | **聊天受保护阅读弹层** | Vault Tool/引用在聊天里只显示安全摘要；获授权后进入独立 protected sheet 看完整内容 | ProtectedVaultReaderSession | 普通消息气泡/Tool详情不得内联正文 | 已发布 · PR #38，模拟器已验、vivo 真机待验 | 聊天里无明文泄露，只有显式受保护 Surface 可解封 | P213 |
| VAULT-004 | **双入口同一正本** | 两个入口读取同一 PrivateVaultEntry ID/版本/权限，不复制内容 | PrivateVaultEntry | 任一入口编辑/更新后另一入口立即读同一版本 | 已发布 · PR #38，模拟器已验、vivo 真机待验 | 同 entry 从栖所与聊天看到完全一致版本 | P213 |
| VAULT-005 | **Aire 自主读取 Vault** | 在已授权范围内读取自己的 journal/handoff/intent 等 | Vault read Tool/capability | 普通 Tool result 只返回安全状态/entryRef | 已发布 · PR #39，模拟器已验、vivo 真机待验 | Tool 能完成读取，但普通聊天/日志不出现正文 | P10/8.1 |
| VAULT-006 | **Aire 自主写入 Vault** | Aire 可写自己的私密 journal、handoff、intent 等 | Vault write Tool | 写失败不把正文抛进普通错误日志 | 已发布 · PR #39，模拟器已验、vivo 真机待验 | 写成功后受保护 reader 可读；普通 Tool详情只有“已写入” | P10/8.1 |
| VAULT-007 | **Aire 自主分类/整理 Vault** | 可维护标题、分类、元数据及内部组织 | Vault metadata Tool | 整理不把全文复制到共享记忆/普通DB | 已发布 · PR #40；模拟器已验，vivo 真机待验 | 分类变化只改 Vault 内部元数据 | P10/8.1 |
| VAULT-008 | **Vault 独立授权层** | Vault 读取/写入/解密权限不由普通 Android 权限、GitHub grant、聊天工具权限自动推导 | VaultAccessPermission | 权限不足必须 fail-closed | 已发布 · PR #39，模拟器已验、vivo 真机待验 | 有普通Daddy权限但无Vault授权时仍无法解密 | P213/P225 |
| VAULT-009 | **普通 Tool 详情全链路封存** | 参数、返回、密文、解密正文、密钥材料不得出现在通用工具详情/JSON/复制/下载 | protected tool renderer/filter | 异常路径同样封存 | PR #42 已发布，PR Build #240 和 main Build #244 的模拟器测试分别为 64/64 和 65/65，Preview Publish #247 成功，vivo 真机待验 | 人工制造Tool错误时日志/详情仍无正文和密钥 | 8.2/P213 |
| VAULT-010 | **普通消息详情封存** | 消息调用详情可显示“读取一条私密记录”等最小状态，不显示具体正文/密文 | message detail filter | Usage/Model详情不解除Vault保护 | 已发布 · 0.1.0-preview.239，PR 与 main 模拟器各 64/64，vivo 待验 | 点消息详情仍只能看到安全摘要＋调用事实 | 8.2/P266 |
| VAULT-011 | **普通搜索索引排除 Vault 正文** | Chat Archive、App本地普通搜索、设置搜索、调试搜索都不索引 Vault 明文 | search exclusion | 不能通过命中/摘要侧漏内容 | 已发布 · 0.1.0-preview.249，PR #45，PR 与 main 模拟器各 71/71，vivo 待验 | 用Vault独有关键词搜普通搜索无结果/无泄漏 | 8.2/P226 |
| VAULT-012 | **普通导出/分享排除 Vault 正文** | Markdown、普通聊天导出、单App普通导出不得夹带Vault明文 | export filter | 导出失败日志也不含明文 | undefined | 解压普通导出搜索不到Vault正文 | 8.2/P231 |
| VAULT-013 | **Activity Journal 仅记高层动作** | 只记录动作类型、非内容目标ref、actor/source、时间、结果 | ActivityJournal | 不记录正文、敏感参数、解密输出 | ⬜/🟨 Journal底座已有，Vault过滤未实现 | Journal可见“读取私密记录成功”，无正文 | 8.2 |
| VAULT-014 | **Daddy 审计仅记高层动作** | ActorAuditEvent 同样禁止私密正文/参数 | audit filter | 错误detail也需清洗 | ⬜/🟨 audit底座已有 | 审计可追溯动作，不可还原正文 | 8.2 |
| VAULT-015 | **模型上下文仅按受控授权注入** | 若某任务获准读取Vault，只向该次授权上下文提供必要内容；不得进入长期共享Context/普通MemoryAtom | protected context segment | 任务结束后不把Vault正文做普通memory候选 | undefined | Vault内容不会因一次读取而出现在后续普通聊天召回 | P10/P213 |
| VAULT-016 | **普通记忆系统不成为Vault第二真源** | Conversation Archive、MemoryAtom、Markdown memory、普通Room均不得保存Vault私密正文副本 | source boundary | 只可保存安全非内容引用/状态 | undefined | 检查数据库/记忆导出无Vault正文副本 | P10/8.1 |
| VAULT-017 | **主备份保存Vault密文与安全元数据** | P225 后续裁决覆盖早期“独立恢复”倾向：主备份可包含需要的密文、加密状态、权限/封存元数据、唯一ID | encrypted backup payload | 无解密授权时仍只恢复密文/安全占位 | undefined | 恢复后entryId稳定，未授权无法读明文 | P225 |
| VAULT-018 | **恢复不绕过原授权/密钥流程** | “备份恢复成功”不等于“已解密”；仍按原授权和密钥流程打开 | Key/AccessPermission | 密钥不可用保留可恢复密文，不丢数据/不明文降级 | undefined | 无密钥设备恢复后显示受保护状态，不生成明文文件 | P225 |
| VAULT-019 | **选择性恢复占位** | 若恢复了引用Vault的App但未恢复/无权恢复Vault，保留稳定objectRef与“暂不可访问/未恢复”状态 | RestoredObjectStub | 不显示标题/正文等敏感metadata | undefined | 栖所恢复而Vault不可读时物件只显示安全占位 | P223/P234 |
| VAULT-020 | **Tool Index Later 仍遵守Vault封存** | 将来按需展开Tool schema/Guide时，索引和Guide不得携Vault具体正文/密钥 | Tool Index | 选中Tool后执行仍重新核权限 | 💤 Later | 当前不施工，架构必须预留安全边界 | 8.2/8.3 |

### 16.2 设备读取与共享（Daddy Home 能力）

> P9 已明确：查手机、屏幕共享、App 使用时间属于 Daddy Home 能力，不单独设“设备”App；栖所可展示真实活动轨迹。当前 main 有通用 \`PhoneUseTool\` 历史工具文件与 Daddy 能力框架，尚未形成 P9 最终的统一设备能力/权限/可见 Surface。

| ID | 功能 / 入口与层级 | 具体行为 / 业务对象 | 数据、Tool、权限 | 异常 / 备份恢复 | 当前状态与代码证据 | 验收标准 | 裁决 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| DEVICE-001 | **手机/设备信息读取能力** | Aire 在获授权范围读取必要设备状态，不建独立设备App | Daddy capability / DeviceInfo Tool | 未授权拒绝；只读动作可审计 | 🟨 有Daddy能力框架及部分本地Tools，最终P9能力层未统一 | 授权后可读允许字段，撤权立即失败 | P9 |
| DEVICE-002 | **屏幕共享能力** | 用户明确发起/授权后向Aire提供当前屏幕内容；属于执行能力，不是普通永久监控 | screen-share permission/session | Android原生授权每次/按系统真实状态；恢复后重申请 | undefined | 未授权时无法取屏；授权会话结束后停止 | P9/P247 |
| DEVICE-003 | **App 使用时间读取** | 读取 Android 实际使用时间/应用统计并供需要的生活功能引用 | UsageStats permission | 无权限显示不可用，不伪造0 | undefined | 授权后能得到真实App时间，撤权后停止 | P9 |
| DEVICE-004 | **设备活动进入Activity Journal/栖所** | 真正执行的设备操作/读取按适用粒度记录真实活动引用 | ActivityJournal | 不把敏感屏幕内容写日志 | ⬜/🟨 Journal底座已有 | 栖所可看到“使用设备能力”事实，详情无屏幕敏感正文 | P9/P156/P160 |
| DEVICE-005 | **设备能力随新机重新授权** | 备份只恢复InfoSET内部偏好，系统级屏幕共享/UsageStats等读取新设备真实权限 | Android permission state | 不从旧机备份继承“已授权” | undefined | 换机恢复后显示需重新授权 | P247 |
| DEVICE-006 | **独立VirtualDisplay/PhoneUse** | Aire在第二逻辑屏独立操作App、不中断人类主屏，是更高级执行面 | device runtime | 权限/焦点/IME隔离专项 | 💤 Later | 当前不作为P9基础能力完成门 | 后台虚拟手机构想 |

## 17. Later / 已登记但当前不施工的顶层能力

| ID | 项目 | 当前范围 |
| --- | --- | --- |
| FUT-001 | **群聊** | 多方交流，已登记为 Later/待专项问卷；当前不新增桌面App/数据模型 |
| FUT-002 | **小游戏层 / 3D 家园** | 插件活动、空间式呈现；当前不影响栖所真实房间与Activity Journal |
| FUT-003 | **Mac 自建 InfoSET 后端** | 未来承担存储/真实数据库处理、对外访问、安全、隐私、同步、备份迁移；当前本地业务仍是唯一真源，P240 |
| FUT-004 | **真实外部支付** | Aire 现实资金/支付账户连接仅概念 Later；当前钱包只做虚拟可用余额/预留/实际消费，P101 |
| FUT-005 | **自动查价 Adapter** | 愿望账本商品自动价格追踪 Later，当前只做手工价格历史，P78 |
| FUT-006 | **Tool Index / Guide 按需展开** | Agent/Tool Runtime Later；当前MCP正常使用，不因未来方案停工 |
| FUT-007 | **Claude 视觉美化与栖所装修** | 功能完整后再进入视觉阶段；不作为当前功能验收阻塞项，P236/P227 |

## 18. 最终覆盖、冲突与交接结算

### 18.1 P/Q 编号查漏结算

以下编号在逐项表正文中曾因“被后续覆盖/关闭/属于总结构原则”而没有单独出现；本节显式结算，避免开发窗口误把旧题复活：

| 编号 | 最终处理 |
| --- | --- |
| **P2** | 早期“此刻＋留言板同一App”已被 P34/P45 细化为正式 App「此刻」，动态为核心，Mood/Moment 在顶部；旧“留言板”不再作为独立目标结构。 |
| **P4** | 音乐与共读分别独立 App，已分别落实为 MUSIC 与 READ 全章。 |
| **P81** | 当时钱包首页/真实支出细节未定，后续 P214 明确“最近流水＋底部记账栏”，P215 取消预算；以 WAL-009～WAL-018 为准。 |
| **P136** | 针对普通即时信编辑的问题因 P220 明确“现有/未来都按 FutureLetter”而关闭；不再实现普通信编辑模型。 |
| **P139** | 信箱不建设复杂回复线程；当前只保留未来信写/寄/拆/搜索生命周期，MAIL 全章不包含信件回复树。 |
| **P149** | 健康首页具体卡片当时未定；后由 P218 参考图＋P222 用户排序/显隐完成定案，以 HEALTH-002～004 为准。 |
| **P165** | 记忆之宇最终采用 3D 全局星图；MEM-014 的 3D 可旋转/缩放就是现行目标。 |
| **P227** | 其要求的“完整层级、业务对象/Tool/权限、状态、批次和验收交接”即本文件自身的交付规格。 |
| **Q2** | Daddy Home 为 Aire 与智能下二级入口；Q5 将一级正式名确定为「Aire 与智能」，以 DADDY 全章为准。 |
| **Q4** | 显示与亮度、主屏幕与 Dock、壁纸三个独立一级入口，已落实 SYS-005～023。 |
| **Q5** | 一级正式名称「Aire 与智能」，替代早期“智能与工作”占位名。 |
| **Q11** | 联网搜索、MCP 都在「Aire 与智能」二级；MCP 已在 DADDY-017 归唯一全局入口，联网搜索沿现有 Search Provider 能力后续按同层级收敛。 |
| **Q20** | 聊天设置按功能分组，复杂选项进高级页；现有 ChatSettings 页面后续按 QQ 参考重排，不把 QQ 分组机械照搬。 |

### 18.2 当前代码状态最终快照（2026-11-29，InfoSET-10 B1G 收尾后）

- **最新闭环**：PR #36 完成 XAPP-027～029；main `98b971a6d312c1349a93eca0443635d15214023e`，Room v47，Build #217、memory instrumentation **54/54**、Preview Publish #219 success，开放 PR 0。
- **InfoSET main**：`207077ab1aafd5abc1babe23be698e632d8029bb`，最新合并 PR #31「跨 App 操作协调核心」，Room v43。
- **开放 PR：0**。原 InfoSET-6 悬空队列已清空。
- **PR #27 / Mood＋Moment**：Room v40 `shared_state_event`、Repository、Aire Tool、上下文注入、迁移和整屋备份均已合 main；最终 PR Android success，memory instrumentation **19/19**；merge `b0923e076889ed0a15e7dc0ffd6d506ed2adc3fa`。
- **PR #28 / 此刻动态核心**：旧“留言板”分支已重置并完全移除旧 LifeSurface 结构；Room v41 `dynamic_post / dynamic_post_object / dynamic_post_interaction`、Repository、Aire Tool、原创建时区、草稿/预约/实际发布/归档/删除、Reaction/Favorite/评论回复、Tool approval、备份恢复均已合 main；最终 PR Android success，memory instrumentation **24/24**；merge `1efe8c45804f29b095a18a53130adfba40583bf1`。
- **PR #30 / 跨 App ObjectRef 核心**：Room v42 `object_reference_edge / object_source_state`、Repository／resolver registry、Aire Tool、actor 边界、设置数据引用页、41→42 migration 与整屋备份均已合 main；「此刻」动态／信箱信件接真实 resolver；PR Build #186 与 main Build #187 success，memory instrumentation **28/28**；merge `e0d75c7090b6bc265bc131e4a0cfedba20a9f36f`；Preview Publish #189 success。
- **PR #31 / 跨 App 操作协调核心**：Room v43 五张操作账本表、Repository／handler、原子回滚、低风险单次重试、高风险逐项确认、一次性来源结果、维修事件、Aire Tool、设置页、42→43 migration 与整屋备份均已合 main；PR Build #194 与 main Build #195 success，memory instrumentation **35/35**；merge `207077ab1aafd5abc1babe23be698e632d8029bb`；Preview Publish #197 success。
- **当前 main Build**：Build #195（run `46239704490`）success；签名 Preview APK 已发布，50,311,075 bytes，SHA-256 `ea729ae62aff16181a72b3bf731eacf12e7de3de8d2824b2ef10050b9ef48356`。
- 本文件继续只按真实 main/测试证据更新状态；「此刻」最终可见 App、页面与通知等仍按各行状态留在后续施工，不因数据核心合入而提前记为完成。

### 18.3 开发施工顺序的最终建议

1. **B0 已清**：#27/#28 已完成并合入；从 B1 水电层继续。
2. **继续 B1 水电层**：XAPP-001～006 ObjectRef 与 XAPP-008～013 操作协调核心已完成；下一批补 XAPP-007 真实返回栈，再按依赖做排程/权限恢复与 Runtime task identity。
3. **补 B2 聊天缺口**：Fork/Join、永久删除联动、问卷 Draft/Review、统一 Tool 过程树、任务费用关联。
4. **按依赖施工生活 App**：此刻 → 日历/待办 → 日记/相册 → 愿望账本 → 信箱最终UI/电话 → 音乐/共读 → 健康。
5. **后端已有底座的模块穿插做**：记忆之宇 3D、栖所可见层、Daddy Home Runtime、模型调度。
6. **最后做视觉阶段**：Claude 美化、栖所装修、素材与教程协作；不反过来阻塞功能完整性。

### 18.4 长期维护规则

- 后续 Work／开发窗口每完成一批，提供 **commit / PR / Build / instrumentation / 真机验收 / 源码路径**；总表只更新相关行状态。
- “已写代码”不等于“已实现”：未进 main 的标 ⏳；只做数据层无最终入口的标 🟨；与最新裁决冲突的标 🟧。
- 新裁决若覆盖旧 P/Q：在本表保留覆盖关系，不删除历史编号。
- 新功能必须新增唯一编号；不得把整个 App 用一行“完成”代替。
- 任何视觉 Reference 没重新看原图时继续明确写“原图待核实”，不凭二手摘要补细节。
- Mac 后端、Tool Index、VirtualDisplay、真实外部支付、小游戏/群聊、最终视觉装修保持 Later，除非用户显式拉回当前施工范围。
