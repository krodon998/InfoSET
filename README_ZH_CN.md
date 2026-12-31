# InfoSET

## 当前公开源码（2026-12-31）

仓库首页已同步最新已发行 **0.1.0-preview.1260-rc.1** 的运行源码：[精确签名源码](https://github.com/krodon998/InfoSET/tree/9faee71f8f2c18419f47268148130e2b8fa65aa1) · [已发行 APK](https://github.com/krodon998/InfoSET/releases/tag/v0.1.0-preview.1260-rc.1)。实际发行工作线为 [fix/tool-efficiency-reliability](https://github.com/krodon998/InfoSET/tree/fix/tool-efficiency-reliability)。[1260 精确验收源码](https://github.com/krodon998/InfoSET/tree/be84e74419bf22acbc2183aa7e284fc01492bca1) 26项同源码检查全绿，正式发行四分片及原签名通过。审查记忆系统、缓存和长消息流时，请以对应实际版本源码与[发行说明](docs/maintenance/software-1260.md)为准；下文 11 月 30 日基线仅为历史。本次公开主线同步没有重新构建或签发 APK。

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
