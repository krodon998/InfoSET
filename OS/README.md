# OS · InfoOS

首次从 [文档入口](../docs/README.md)进入本线；本次只打开 [Aire-memory OS 入口](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/功能总表/OS/README.md)中相关功能 ID、需求、当前状态和参考素材。共享业务仍由 app 正本管理。
视觉工作遵循同一 [现行视觉创作许可](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/参考库/共通/视觉与表达原意总档.md#visual-authority)及[工程边界](../AGENTS.md#design-language)，不以旧 Material 3 或历史实验限制设计表达。

<details>
<summary>2026-11-30 Dock 实验历史证据（非实时状态）</summary>

当日尚未合入的 Dock 实验位于 `test/dock-glass-preview @ c9283a4`；保留并按实验来源使用，禁止用旧分支全量覆盖 main。文件夹占格／预览重排、Dock 自由内容、最终视觉与真机手感仍按 SYS 各项验收。

</details>

## 源码与实际入口

锁屏、桌面、负一屏、应用抽屉、系统设置呈现及其单元测试在本目录。主入口源码在 [desktop](src/main/kotlin/me/rerere/rikkahub/ui/pages/desktop)，设置见 [InfoOsSettingsPage.kt](src/main/kotlin/me/rerere/rikkahub/ui/pages/setting/InfoOsSettingsPage.kt)。与软件模式共用 app 路由、数据库、用户身份与能力。
