# InfoSET 文档入口

这份入口连接源码、产品权威与历史证据。只在本仓有权限时，先读工作线 README 和本页已验证的工程状态；需要私有产品裁决时使用获授权的 Aire-memory，或读取有来源提交的只读任务快照。

## 新任务最少读哪些

1. [AGENTS](../AGENTS.md)：代码维护约定与跨线边界。
2. [Aire-memory 文档地图](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/文档地图与现行基线.md)：产品、功能、视觉权威及工作线导航。
3. 本线 [OS](../OS/README.md)／[软件](../软件/README.md)，以及 Aire-memory 对应 README。
4. [工程状态与工作分支](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/共通/工程状态与工作分支.md)，再刷新本仓 [PR](https://github.com/krodon998/InfoSET/pulls) 和 [branches](https://github.com/krodon998/InfoSET/branches)。
5. [功能总表](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/共通/模块设计/InfoSET全产品功能实现总表.md)中本批 ID；视觉任务加[视觉原意](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/共通/视觉与表达原意总档.md)与[软件母本](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/软件/模块设计/InfoSET视觉设计语言与动效母本.md)。

P/Q 是产品要求，功能表记录实现证据；README 不另造第二套排期。图库、原型与快照不能自动改变数据、权限或备份协议。

## 本轮核验的状态（2026-11-30）

| 对象 | 事实与处理 |
| --- | --- |
| 功能 main | `87ba2ccb`，Room v47，PR #1～#49 已合；本轮仅文档与 gitignore 改动会另推 SHA |
| 发布 | preview.265；main Build #265 常规设备 73/73、Publish #268 成功；vivo 授权／分享／长图／手势仍待验 |
| #50 | `feature/atlas-twist-diorama @ d7fd088c`，开放、冻结、未合；Build #266 构建通过、73 常规用例通过，独立 ConverterJourney 失败 |
| Claude 软件美化 | `visual/claude-software-finish @ 97b9a27` 已在远端，无 PR，包含 #50 与后续视觉代码；作者交接里的“推送失败”已过时。全部保留，设备验收待做 |
| Dock 实验 | `test/dock-glass-preview @ c9283a4`，无 PR、有 9 个独有提交，保留待核对 |
| 旧分支 | `feat/life-native-tools` 有 20 个独有提交，avatar WIP 可从 main 追溯；49 条已合并工作分支仍在，未确认使用状态，均保留 |

Claude 成果入口：[固定提交交接](https://github.com/krodon998/InfoSET/blob/97b9a27d4934dfc467a1e809c0956ec26d21e43a/docs/CLAUDE-VISUAL-HANDOFF.md) · [14 张截图](https://github.com/krodon998/InfoSET/tree/97b9a27d4934dfc467a1e809c0956ec26d21e43a/docs/claude-visual/shots) · [施工快照](https://github.com/krodon998/InfoSET/tree/97b9a27d4934dfc467a1e809c0956ec26d21e43a/docs/claude-visual-brief)。

## 文档效力与保留方式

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

Skills／外部参考按 [资料维护与参考归档](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/共通/资料维护与参考归档.md)登记来源、版本、许可、采用范围和验证环境。代码仓 `.agents/skills/`、`skills-lock.json` 保持原状；本轮没有安装或修改技能。

本轮实际变化与保留项见[仓库卫生记录](maintenance/2026-11-30-repository-hygiene.md)。
