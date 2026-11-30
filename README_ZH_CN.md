# InfoSET

现行施工先读 [AGENTS](AGENTS.md) 与[文档入口](docs/README.md)。2026-11-30 核验代码基线为 Room v47；原生 OS／软件共用 app，游戏预留。PR #50 冻结、Claude 视觉分支尚未合入，详情见入口。以下“首个里程碑”按早期历史理解。

InfoSET 是基于 RikkaHub 成熟代码建立、由我们独立维护的 Android AI 前端。

产品目录分为 [OS](OS/README.md)、[软件](软件/README.md)、[游戏](游戏/README.md)。OS 和软件同包开发，共用 app 的导航、身份、业务仓库和数据库；游戏预留。

首个里程碑保留聊天、Provider、模型配置、本地会话、设置、工具和备份基础，同时完成独立应用标识：

- 上游固定版本：`rikkahub/rikkahub@1fb09152942a0f3ae46bf796fe17eeaf2b022f19`
- 应用 ID：`com.infoset.app`；调试版为 `com.infoset.app.debug`
- InfoSET 版本：`0.1.0`
- 许可证：GNU AGPL-3.0，详见 `LICENSE` 与 `NOTICE`
- 已关闭 RikkaHub 更新检查、更新提醒和自动发布／每日构建
- 后续只按需人工移植上游功能，不自动跟随升级

构建命令与后续工程落点见 [README.md](README.md)。

永久签名 Preview 使用 `com.infoset.app`，普通 Debug 才有 `.debug` 后缀；InfoSET 自己的 Preview 发布链见 [release-signing](docs/release-signing.md)。
