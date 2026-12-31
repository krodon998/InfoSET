# InfoSET

## 目前公開原始碼（2026-12-31）

預設分支已同步最新正式發行的 **0.1.0-preview.1260-rc.1** 執行原始碼：[精確簽名原始碼](https://github.com/krodon998/InfoSET/tree/9faee71f8f2c18419f47268148130e2b8fa65aa1) · [已發行 APK](https://github.com/krodon998/InfoSET/releases/tag/v0.1.0-preview.1260-rc.1)。發行工作線為 [fix/tool-efficiency-reliability](https://github.com/krodon998/InfoSET/tree/fix/tool-efficiency-reliability)；[1260 精確驗收原始碼](https://github.com/krodon998/InfoSET/tree/be84e74419bf22acbc2183aa7e284fc01492bca1) 26項同原始碼檢查全綠，正式發行四分片及原簽名通過。審查記憶、快取與長訊息流時，以實際版本原始碼與[發行說明](docs/maintenance/software-1260.md)為準，下文 11 月 30 日基線僅屬歷史。本次公開主線同步沒有重新建置或簽發 APK。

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
