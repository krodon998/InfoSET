# InfoSET 工程文档

[仓库约定](../AGENTS.md) · [OS](../OS/README.md) · [软件](../软件/README.md) · [游戏](../游戏/README.md) · [全部工程资料](./目录.md) · [发行版本](https://github.com/krodon998/InfoSET/releases)

**先确认正在看的版本。** [main](https://github.com/krodon998/InfoSET/tree/main) 和 [PR #106](https://github.com/krodon998/InfoSET/pull/106) 各有自己的提交记录。下表的开发版链接固定在 [519ff264](https://github.com/krodon998/InfoSET/commit/519ff264a07b5761aba6dddd8f45583660763664)，便于复查该版证据。后续变化请核对[开放 PR](https://github.com/krodon998/InfoSET/pulls) 与[分支](https://github.com/krodon998/InfoSET/branches)。

## 按任务查找

| 需要核对什么 | 从哪里读起 |
| --- | --- |
| 产品怎么定义、具体做到哪一步 | [产品文档地图](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/文档地图与现行基线.md) · [功能表](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/共通/模块设计/InfoSET全产品功能实现总表.md#carry) · [工程交接](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/共通/工程状态与工作分支.md#handoff)。需要相应仓库权限。 |
| 聊天、归档与模型调用 | [生成过程](./references/chat-generation-pipeline.md) · [对话归档](./architecture/conversation-archive.md) |
| 记忆之宇 | [初版架构](./architecture/memory-universe.md) · [2.0 设计与测试目录](./目录.md#memory) |
| 持久化操作和权限 | [身份与能力](./architecture/daddy-home.md) · [自主能力矩阵](https://github.com/krodon998/InfoSET/blob/519ff264a07b5761aba6dddd8f45583660763664/docs/maintenance/aire-autonomy-matrix.md) · [服务验收](https://github.com/krodon998/InfoSET/blob/519ff264a07b5761aba6dddd8f45583660763664/docs/maintenance/aire-tool-service-acceptance.md) |
| 软件集成、视觉和手势 | [集成记录](https://github.com/krodon998/InfoSET/blob/519ff264a07b5761aba6dddd8f45583660763664/docs/SET-INTEGRATION.md) · [实装走查](https://github.com/krodon998/InfoSET/blob/519ff264a07b5761aba6dddd8f45583660763664/docs/software-visual-walkthrough.md) · [效果图和对照图](./目录.md#visual) |
| 试玩反馈、升级与发版 | [按批次查反馈](./目录.md#feedback) · [签名说明](./release-signing.md) · [构建记录](https://github.com/krodon998/InfoSET/actions) |
| 旧方案和旧分支 | [历史记录](./maintenance/README.md) · [原始文档入口](https://github.com/krodon998/InfoSET/blob/bd771ee96540c02dd80959993acb565d2cfbfb2b/docs/README.md) |

## 开始前与交付后

先读对应工作线的 README，再按功能编号核对行为、权限、数据归属和验收。视觉任务另读[视觉原意](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/共通/视觉与表达原意总档.md)及[软件母本](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/软件/模块设计/InfoSET视觉设计语言与动效母本.md)。跨工作线的改动在 PR 中写清影响范围、另一端需要配合的内容、提交和测试结果。

历史简报内的 `06-feature-implementation-table.md` 是当时交付的只读副本。功能变更记录在产品功能表，版本证据跟随对应提交。桌面预览、模拟器与真机测试分别记录。

Claude R1／R2／Atlas 原始材料的权威索引在 [Aire-memory 资产接收](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/软件/开发记录/2026-11-30-Infoset设计资产接收与证据索引.md)。禁止删除原件或用施工副本覆盖原件。

Skills／外部参考按 [资料维护与参考归档](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/共通/资料维护与参考归档.md)登记来源、版本、许可、采用范围和验证环境。代码仓 `.agents/skills/`、`skills-lock.json` 保持原状。
