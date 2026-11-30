# InfoSET

現行施工先讀 [AGENTS](AGENTS.md) 與[文件入口](docs/README.md)。2026-11-30 核驗程式碼基線為 Room v47；OS／軟體共用 app，遊戲預留。PR #50 與 Claude 視覺分支仍未合入，詳見入口。以下首個里程碑屬早期歷史。

InfoSET 是以 RikkaHub 成熟程式碼為底、由我們獨立維護的 Android AI 前端。

第一個里程碑保留聊天、Provider、模型設定、本機對話、設定、工具及備份基礎，同時建立獨立應用識別：

- 上游固定版本：`rikkahub/rikkahub@1fb09152942a0f3ae46bf796fe17eeaf2b022f19`
- 應用 ID：`com.infoset.app`；除錯版為 `com.infoset.app.debug`
- InfoSET 版本：`0.1.0`
- 授權：GNU AGPL-3.0，詳見 `LICENSE` 與 `NOTICE`
- 已關閉 RikkaHub 更新檢查、更新提醒及自動發佈／每日建置
- 後續只按需人工移植上游功能，不自動跟隨升級

建置指令與後續工程落點請見 [README.md](README.md)。

永久簽章 Preview 使用 `com.infoset.app`，一般 Debug 才有 `.debug` 後綴；InfoSET 的 Preview 發佈流程見 [release-signing](docs/release-signing.md)。
