<!--
READ-ONLY DESIGN SNAPSHOT
Source: krodon998/Aire-memory@5699dd204d666000d1853479863f4b585506617f
Path: 待办项/Infoset前端/文档地图与现行基线.md
Source blob: db4d8e8185b86458ea9f70519d3d695a481e7bc5
Copied into public InfoSET visual working branch for the temporary Claude visual pass.
Do not treat edits to this snapshot as changes to the authoritative source.
-->

# InfoSET 文档地图与现行基线

> 更新：2026-11-30  
> 用途：给主窗、开发窗、Work 和后续模型一个**不会被历史记录误导**的入口。  
> 原则：历史文件不删除；通过“权威／现行／参考／历史证据”分层来整理。

## 工作线入口

[OS](./OS/README.md) · [软件](./软件/README.md) · [游戏](./游戏/README.md) · [共通](./共通/README.md) · [各窗同步词](./共通/各窗同步词.md)。11 月 30 日起 OS 与软件并行开发，游戏预留。下方构建、进度和 PR 数字按记录时点解读。

旧交接常引用前端根目录下的 `模块设计/` 和 `开发记录/`。P1、Q1、功能总表现归 `共通/模块设计/`；Claude 原型、Atlas 与软件视觉母本归 `软件/`；桌面、锁屏、窗口资料归 `OS/`。原样核对旧路径可打开[整理前的固定快照](https://github.com/krodon998/Aire-memory/tree/2d8baf12cf08addf307e35f92c1b956878dd9b7e/待办项/Infoset前端)。

## 功能阶段的跨窗约定

**「做出全功能」阶段的所有功能窗均以能看、能用为先。** 新页面可先用朴素的文字、链接和按钮。先验收真实操作、保存与重开、权限和失败反馈。统一视觉阶段再结合概念样板、HTML 源码与设计思路打磨形象、转场及 2.5D／3D 动效。

## 一眼看现状

- 总产品名：**InfoSET**
- 三种呈现：InfoOS／Infoset／Infoset设定
- 交付工程：krodon998/InfoSET
- 技术路线：RikkaHub 固定底座上的原生 Kotlin／Jetpack Compose 增量演进
- 当前 main：23382534ad73eac1bd90fff0cdc86af64a108dc8
- 当前 open PR：1（#46）
- 已合并：PR #27～#28 既有核心；PR #29 InfoOS 可操作壳层第一批；PR #30 ObjectRef 核心；PR #31 跨 App 操作协调；PR #32 真实路径返回栈；PR #33 单 App 导出边界与选择性恢复；PR #34 恢复排程与逾期发布幂等；PR #35 权限等待、原时区与依赖恢复；PR #36 故障历史、恢复诊断与单次安全重试；PR #37 App 本地搜索边界；PR #38 私库受保护双入口；PR #39 Aire 私库自主读写；PR #40 单条私库整理；PR #41 普通消息详情封存；PR #43 软件首屏与共用锁屏入口；PR #42 私库工具错误封存；PR #44 软件此刻详情与评论
- 私库整理已随签名 APK `0.1.0-preview.231` 发布。PR Build #230 和 main Build #231 各通过 64/64 项模拟器测试，Preview Publish #235 成功。 PR #41 已合 main，PR Build #232 通过 64/64 项模拟器测试。main Build #233 的 Android 构建成功，模拟器任务被取消。包含 #41 和软件首屏 #43 的 main Build #239 通过 64/64，APK 签名验证通过，Preview Publish #244 成功。版本 `0.1.0-preview.239`。
- PR #42 已发布，PR Build #240 和 main Build #244 的模拟器测试分别为 64/64 和 65/65，Preview Publish #247 成功，vivo 真机待验。签名版 `0.1.0-preview.244`。
- PR #45 的 VAULT-011 已随签名版 `0.1.0-preview.249` 发布。PR Build #248 与 main Build #249 的模拟器各通过 71/71 项，Preview Publish #254 成功，vivo 真机待验。[OS 验收记录](./OS/开发记录/2026-11-30-普通搜索排除私库正文.md)。
- [下载本批签名 APK](https://github.com/krodon998/InfoSET/releases/download/v0.1.0-preview.1/InfoSET-0.1.0-preview.apk)
- 数据库 Room v47。
- 当前进度：整产品约 **32%**，完全闭环约 **21%**。VAULT-007、009、010、011 已发布。vivo 真机授权和整理往返待验。
- 当前阶段：**整机核心功能连续闭环／APK／真机验证**。功能按总表依赖逐项推进；隐已定 2026-12-05 为统一美化与最终调整的硬切点。
- 视觉资料已经额外收束到《视觉与表达原意总档》，以后不让隐重新描述已经说过的意思。

## 以后先读这四份

| 顺序 | 文件 | 职责 | 效力 |
| --- | --- | --- | --- |
| 1 | [InfoSET 全产品信息架构｜当前层级树](./共通/模块设计/InfoSET全产品信息架构-当前层级树.md) | P1–P268 最新产品层级、对象、入口、权限与 Later | **产品权威** |
| 2 | [设置架构重构｜Q1–Q44 最终裁决](./共通/模块设计/设置架构重构问卷-裁决记录.md) | 设置层级、截图核对、D 自定义与后续纠正 | **设置权威** |
| 3 | [InfoSET 全产品功能实现总表](./共通/模块设计/InfoSET全产品功能实现总表.md) | 542 个唯一功能编号、实现状态、依赖、测试与施工批次 | **实现追踪权威** |
| 4 | [隐的原意与视觉参考总档](./共通/视觉与表达原意总档.md) | 用户原话、审美意图、截图用途、以后美化不重复询问的内容 | **视觉／表达必读** |

这四份之外，遇到技术底座再读 ADR；遇到历史证据再读开发记录；遇到早期视觉细节再读旧 Scene 文件。

## 软件模式统一美化的阅读入口

| 资料 | 效力与用途 |
| --- | --- |
| [InfoSET 视觉设计语言与动效母本](./软件/模块设计/InfoSET视觉设计语言与动效母本.md) | 现行视觉方向与设计方法。区分可复用语法、概念候选、原生待验证项。 |
| [设计资产接收与证据索引](./软件/开发记录/2026-11-30-Infoset设计资产接收与证据索引.md) · [逐文件清单](./软件/开发记录/2026-11-30-Infoset设计资产逐文件清单.md) | 对查用户裁决、版本、完整源码、原始截图、回归报告与审阅边界。 |
| [Claude Atlas A1 原文](./软件/开发记录/设计参考/Claude-A1/INFOSET-VISUAL-DESIGN-ATLAS.md) | 独立设计参考，保留未采用方向与 Wild Ideas；原型效果不改变正式业务协议。 |

## 技术决策现行入口

| 文件 | 职责 | 效力 |
| --- | --- | --- |
| [ADR-0004](./共通/技术决策/ADR-0004-基于RikkaHub原生底座增量演进.md) | 当前工程底座、数据边界与开发顺序 | 现行 |
| [ADR-0005](./OS/技术决策/ADR-0005-RikkaHub遗留设置收敛.md) | 旧 RikkaHub 设置的保留、隐藏、兼容与迁移 | 现行 |
| [ADR-0003](./共通/技术决策/ADR-0003-对话上下文记忆与API成本架构.md) | Archive、Context Composer、Checkpoint、记忆与成本 | 原则现行 |
| ADR-0001 / ADR-0002 | 早期架构与 Web 薄宿主路线 | 历史；后续决策已覆盖其部署方向 |

## InfoSET 代码仓模块地图

根据当前 krodon998/InfoSET 全仓目录与构建配置：

| 模块 | 当前职责 |
| --- | --- |
| app | 主 Android App；Compose 页面、VM、Room、Repository、Tool、InfoOS、备份、运行时业务 |
| ai | 多 Provider AI 抽象、消息结构、usage、请求／流式处理 |
| speech | ASR / TTS / 音频播放底座 |
| document | PDF / DOCX / PPTX / EPUB 解析 |
| search | 多搜索 Provider SDK |
| workspace | 每 Workspace 的文件系统、PRoot/SSH、Shell 与 AI 工具 |
| terminal | Termux terminal-emulator 派生终端核心 |
| ui | 不依赖 app 业务的通用 Compose UI |
| material3 | Material 颜色／组件扩展与工具 |
| mediagen | 媒体生成 Provider |
| oauth | OAuth 回调／授权基础设施 |
| web + web-ui | 内嵌 Web 服务与 React 前端；不是当前 InfoOS 主呈现 |
| common | 通用工具与共享代码 |
| build-logic | Gradle convention / 构建逻辑 |
| docs / scripts / tools | 架构说明、签名脚本、i18n／模型／trace 工具 |

InfoSET 的 AGENTS.md 仍描述“MD3 Expressive”为代码仓当前默认设计语言；**最终 InfoSET 视觉阶段还要结合隐的 Liquid Glass、iPad/iPhone 参考与自定义设计重新统一**，不能把上游默认样式当成最终审美裁决。

## 视觉文件怎么读

- [视觉与表达原意总档](./共通/视觉与表达原意总档.md)：以后美化**先读这一份**。
- [场景与视觉](./OS/场景与视觉.md)：长期视觉原则与早期构想来源。
- [模块设计/Scene与视觉](./OS/模块设计/Scene与视觉.md)：大量旧截图批注和细节设计来源；功能层级以 P/Q 最新裁决覆盖。
- [交接/Scene与视觉](./OS/交接/Scene与视觉.md)：历史窗口交接与旧 Library 示意图索引，仅追溯用。

## 问卷现在是什么状态

- **设置问卷：Q1–Q44 已完成并封存。**
- **全产品问卷：P1–P268 已完成并收束进当前层级树。**
- 旧 Q45–Q47 不启用；历史段落出现“待问／下轮继续”的文字，只代表当时过程。
- 以后遇到真正没裁决的新问题再新增，不为美化阶段重复提问已经确定的内容。

## 各目录的职责

- `开发记录/`：已经发生过的实现、提交、构建和验收证据。按时间保存，不把旧 SHA 改写成今天。
- `交接/`：某一开发窗结束时的快照。只用于追溯当时状态，不作为今日 main。
- `评审/`：用户在当时对原型和细节作出的裁决。后续明确决定可以覆盖它。
- `技术决策/`：会改变底座、数据权威、运行时部署或共享契约的决定。
- `模块设计/`：足够细的功能和交互设计。标注候选、已确认、已实现和待验证。
- `功能构想/`：暂不插队的长期方向，开发遇到自然接口时留扩展点。

## 已解决的文档冲突

1. ADR-0002 的 Web 主呈现路线已经被原生 RikkaHub 底座取代。
2. InfoSET 整体不是聊天单页；聊天 App 本身只管单时间线聊天。
3. 旧文件型 Markdown 记忆保留为兼容／文档视图，长期记忆真形状改为稀疏原子记录。
4. 历史开发记录里的“当前 main”只代表记录写成时的状态。
5. 视觉原型与旧自研壳继续作为参考，不再决定当前工程模块和交付顺序。

## 当前不需要重新讨论的事

- 保留成熟聊天、Provider、模型、Context Composer、成本遥测、设置、素材、备份、信箱与 VoiceMode。
- 引用结构化保存，用户正文保持纯净。
- 模型分气泡使用显式标记，原始返回保留，segments 为派生数据。
- 本地多气泡可独立保存，最后一次触发只产生一个模型请求。
- 稳定 partId 已经落地，后续身份扩展复用这条路线。
- 开发记录和交接记录作为历史证据保留，不为“看起来整齐”而删除。

## 下一节点的交付边界

1. 覆盖安装最新永久签名 Preview，在 Daddy 回家入口完成真实 ChatGPT／Codex 登录；
2. 核验官方模型列表、Responses 流式对话、刷新／退出／重连与凭证隔离；
3. 用真实私有条目重放 Archive→原子记忆→召回→注入→回答→反馈，观察候选、过滤与 token 成本；
4. 将 Personal API Organization／Project 与 Pro API credits 作为独立 API-key Provider 路线绑定，组织和计费来源保持用户可见；
5. 继续淡忘／休眠／强提示再浮现与 dream 候选审核，同时保持 Provider request 投影确定。

问卷卡、拍一拍、心情、join-point 与统一视觉美化继续排在这条数据主线之后。
