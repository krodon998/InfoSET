# InfoSET 文档入口

**公开基线（2026-12-31）：** 默认 main 的运行源码同步已发行 [1260 精确源码](https://github.com/krodon998/InfoSET/tree/9faee71f8f2c18419f47268148130e2b8fa65aa1)；[发行说明](maintenance/software-1260.md)。[发行工作线](https://github.com/krodon998/InfoSET/tree/fix/tool-efficiency-reliability) 与 [1260 精确验收源码](https://github.com/krodon998/InfoSET/tree/be84e74419bf22acbc2183aa7e284fc01492bca1) 分开，后者26项全绿，正式发行成功。旧主线独有[工程索引原件](https://github.com/krodon998/InfoSET/blob/9f72583c97bad3ae4dcde216f59dc597b6696a0d/docs/README.md)保留在 Git 历史，[工程资料目录](目录.md)和[历史维护索引](maintenance/README.md)合入，索引中旧版本为历史证据；本次公开同步不改运行代码、签名或发行。

**这是一张工作地图，不是待办总册。** 工程规则、现行产品裁决、实际实现与历史证据
各有权威；根据本次任务找材料，不要求每轮重读全部文档。任何当前状态都应刷新真实分支、
提交、测试、发行证据，不从旧快照推断。

## 先读：本次任务的最短入口

1. [AGENTS](../AGENTS.md)：工程与权限边界；视觉任务读其 [Design Language](../AGENTS.md#design-language)。
2. 本次工作线：[软件](../软件/README.md)／[OS](../OS/README.md)／[游戏](../游戏/README.md)。
   确认实际工作线的本地改动、[PR](https://github.com/krodon998/InfoSET/pulls) 与
   [branches](https://github.com/krodon998/InfoSET/branches)；正在施工的独立线不得覆盖。
3. 获授权后，用 [Aire-memory 产品资料](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/README.md) 进入三项权威：先读 [产品原则](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/产品原则.md)，再按本轮域读 [功能总表](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/功能总表/README.md)、必要 ID 行，以及 [参考库](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/参考库/README.md) 的相关原件。实际 [工程状态与工作分支](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/工程记录/工程状态与工作分支.md) 独立核对。旧路径见 [路径迁移图](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/文档地图与现行基线.md)。
   不需要通读总表与其他模块；不可访问时用本仓有来源提交的只读快照，标出不足；不猜测、不把私有反馈正文复制进公共仓库。

P/Q 是产品要求，功能表记录实现证据；工程 README 不另造第二套排期。
真实源码决定当前实现，最新正式产品裁决决定目标；有冲突先核对二者，
历史计划和原型不是现行权限与数据协议。

## 按需：找到相关证据再读

| 本次工作 | 重点入口 |
| --- | --- |
| 视觉、交互、动效 | [Design Language](../AGENTS.md#design-language)；产品仓 [现行视觉创作许可](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/参考库/共通/视觉与表达原意总档.md#visual-authority)、[软件设计语言与动效母本](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/参考库/软件/模块设计/InfoSET视觉设计语言与动效母本.md)中的相关图、视频、场景。旧限制不覆盖已更新的视觉裁决。原型与真机分别核验。 |
| 新增或改动持久业务／跨模式能力 | [Aire autonomy matrix](maintenance/aire-autonomy-matrix.md)中涉及功能；[逐 ID 索引](maintenance/aire-autonomy-feature-index.csv)。核对真实业务层、权限、工具/回执与测试，不通读其历史长表。 |
| 叙说、模型请求、记忆、权限 | [chat-generation-pipeline](references/chat-generation-pipeline.md)、[memory-universe](architecture/memory-universe.md)、[daddy-home](architecture/daddy-home.md) 按问题选择；核对真正发请求的源码，而非把旧接口描述当现行事实。 |
| 归档、礼物或旧数据迁移 | [conversation-archive](architecture/conversation-archive.md)、[daily-gifts](architecture/daily-gifts.md) 的相应历史契约；当前数据模型、迁移和测试证据优先。 |
| 签名／发行 | [release-signing](release-signing.md)，GitHub Actions 和 Releases 实际产物；源码 CI、签名产物、Android 真机验收分别记录。 |
| 学习素材／外部参考 | 产品仓 [资料维护与参考归档](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/工程记录/资料维护与参考归档.md)记录来源、版本、许可、采用范围、环境。避免安装无关技能或给每份参考另造一套施工文档。 |

工程完成记录保留实际提交、测试、未验条件与后续工作；从对应状态页或相关文件链接按需追溯。
这里不重复逐版记录。旧材料不默认执行，也不因年代久远删除。

## Historical evidence

以下为历史快照，不属于日常首读，也不是目前 HEAD、Room 或发行版本。

<details>
<summary>2026-11-30 仓库卫生审计（存档，保留原状态）</summary>

### 本轮核验的状态（2026-11-30）

| 对象 | 事实与处理 |
| --- | --- |
| 功能 main | `87ba2ccb`，Room v47，PR #1～#49 已合；本轮仅文档与 gitignore 改动会另推 SHA |
| 发布 | preview.265；main Build #265 常规设备 73/73、Publish #268 成功；vivo 授权／分享／长图／手势仍待验 |
| #50 | `feature/atlas-twist-diorama @ d7fd088c`，开放、冻结、未合；Build #266 构建通过、73 常规用例通过，独立 ConverterJourney 失败 |
| Claude 软件美化 | `visual/claude-software-finish @ 97b9a27` 已在远端，无 PR，包含 #50 与后续视觉代码；作者交接里的“推送失败”已过时。全部保留，设备验收待做 |
| Dock 实验 | `test/dock-glass-preview @ c9283a4`，无 PR、有 9 个独有提交，保留待核对 |
| 旧分支 | `feat/life-native-tools` 有 20 个独有提交，avatar WIP 可从 main 追溯；49 条已合并工作分支仍在，未确认使用状态，均保留 |

Claude 成果入口：[固定提交交接](https://github.com/krodon998/InfoSET/blob/97b9a27d4934dfc467a1e809c0956ec26d21e43a/docs/CLAUDE-VISUAL-HANDOFF.md) · [14 张截图](https://github.com/krodon998/InfoSET/tree/97b9a27d4934dfc467a1e809c0956ec26d21e43a/docs/claude-visual/shots) · [施工快照](https://github.com/krodon998/InfoSET/tree/97b9a27d4934dfc467a1e809c0956ec26d21e43a/docs/claude-visual-brief)。

### 文档效力与保留方式

| 资料 | 用途 |
| --- | --- |
| [conversation-archive](architecture/conversation-archive.md)、[daily-gifts](architecture/daily-gifts.md) | 数据契约及早期实现切片；按现行源码判断完成范围，不直接执行旧计划 |
| [memory-universe](architecture/memory-universe.md)、[daddy-home](architecture/daddy-home.md) | 连续性／身份／权限的工程说明；新产品裁决和最新源码优先 |
| [release-signing](release-signing.md) | 既有构建发布说明；本次未修改签名、密钥或流水线 |
| [chat-generation-pipeline](references/chat-generation-pipeline.md) | 聊天请求处理参考，沿原记录版本理解 |
| `docs/claude-visual-brief/`（视觉分支） | 带源提交的只读施工快照，当前仍保留；视觉收口后核实原件、交接、截图与入链，再迁版本化历史目录 |
| `docs/claude-visual/shots/`（视觉分支） | 视觉工作证据，Desktop／Chromium 环境不等同 Android 实机 |
| `docs/img/`、`docs/sponsors/`、图标／donate | 继承的展示与历史素材，当前用途未全部确认，保留；不作为最终 InfoSET 审美裁决 |

Claude R1／R2／Atlas 原始材料的权威索引在 [Aire-memory 资产接收](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/软件/开发记录/2026-11-30-Infoset设计资产接收与证据索引.md)。禁止删除原件或用施工副本覆盖原件。

Skills／外部参考按 [资料维护与参考归档](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/工程记录/资料维护与参考归档.md)登记来源、版本、许可、采用范围和验证环境。代码仓 `.agents/skills/`、`skills-lock.json` 保持原状；本轮没有安装或修改技能。

本轮实际变化与保留项见[仓库卫生记录](maintenance/2026-11-30-repository-hygiene.md)。

</details>
