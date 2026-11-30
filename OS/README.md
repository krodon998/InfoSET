# OS · InfoOS

先读[文档入口](../docs/README.md)和 [Aire-memory OS 入口](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/OS/README.md)，再按本批功能 ID 核对需求、状态和视觉资料。共享业务仍由 app 正本管理。

尚未合入的 Dock 实验位于 `test/dock-glass-preview @ c9283a4`；保留并按实验来源使用，禁止用旧分支全量覆盖 main。文件夹占格／预览重排、Dock 自由内容、最终视觉与真机手感仍按 SYS 各项验收。

锁屏、桌面、负一屏、应用抽屉、系统设置呈现及其单元测试在本目录。主入口源码在 [desktop](src/main/kotlin/me/rerere/rikkahub/ui/pages/desktop)，设置见 [InfoOsSettingsPage.kt](src/main/kotlin/me/rerere/rikkahub/ui/pages/setting/InfoOsSettingsPage.kt)。与软件模式共用 app 路由、数据库、用户身份与能力。
