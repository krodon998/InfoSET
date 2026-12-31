# 入住扩建 1 · 第五窗｜安静后台街机 / nudge v1

日期：2026-12-15  
PR：#106  
分支：`feature/memory-sync-and-bubble-editor`  
实现基线：`836aee19fbf8fe9ca305dcb2bf47ef4c6d388292`

## 本窗交付

第五窗把已有的自主活动设置、BACKGROUND_WAKE、Activity Journal、Runtime 模型路由真正接成后台闭环。

### 调度与恢复

- 每个启用助手使用唯一 WorkManager periodic work；
- 频率直接读取现有 `AutonomousActivityPolicy.heartbeatIntervalMinutes`；
- 暂停 / 关闭会取消对应 work；
- 设置变化使用 UPDATE 原位更新周期；
- App 进程启动时从 Settings 重新对账；
- WorkManager 负责系统重启后的持久调度；
- 不创建 Android 通知，不创建聊天消息，不使用常驻 foreground service；
- WorkManager 只提供近似后台时机，不声称精确准点或永久常驻。

### Runtime gate

每次轻拍先读真实状态：BACKGROUND_WAKE / ACTIVITY_JOURNAL_WRITE 当前授权、enabled / paused、quiet / active window、App 是否正在前台互动、power save、是否已有非终态 Runtime task、5 分钟重复 nudge 合并、当天已完成自主活动额度。skip / defer / RESTED 不扣完成额度。

### 决策梯

优先本地确定性判断，再读 Habitat 房间、自己的待办、Current Shared State、最近街机结果；有价值且本地无法决定时才进入 `ModelOperation.BACKGROUND`。现有候选池中优先 fast model。模型只返回 REST / LOOK_ROOM / CHECK_TASKS，不能发聊天消息，不能拿工具扩权。

v1 的本地动作保持低风险只读：看看房间、看看自己的待办。没有值得做的事情时 REST 是正常成功路径。

### Provider 与失败

后台模型继续复用现有 Runtime taskId / attempt / usage / cost / Provider availability / fallback。Provider 全部不可用时记录 deferred，终止本次后台模型任务，等待下一个正常 nudge；Worker 不返回 `Result.retry()`，不会因为断网形成短周期重试风暴。

### Activity Journal

`executionSource=BACKGROUND_NUDGE`。普通 Journal 只记录高层结果，例如安静时段略过、前台互动略过、已有任务本轮合并、继续休息、看过房间的物件数量、看过自己的未完成待办数量、模型暂不可用后延后。Shared State 正文、模型 prompt、Private Vault 正文、凭据和 Tool 参数都不写进 Journal。

### 设置 UI

现有「自主活动」页新增街机当前状态与最近 4 条后台轻拍结果；原总开关、暂停 / 恢复、heartbeat 频率、active / quiet window、每日活动额度、允许活动类型继续使用同一份 policy，并显示 Android 近似后台、不常驻、不通知的真实说明。

Aire 在聊天里通过既有 `activity_journal update_policy` 修改暂停、频率、时段时，继续写同一份 per-assistant policy，不另造一份后台设置。

## 自动化验收源码

新增 `AireNudgeRuntimeTest`，覆盖 master disabled、Aire paused、quiet skip、foreground skip、power-save skip、active Runtime task skip、duplicate merge、daily budget、跨午夜时段、empty-state no-op、房间重复抑制、房间本地动作、自己的待办本地动作、模型 action 边界、enable / pause / resume schedule 推导。

源码 CI 由 PR #106 的 Build InfoSET 工作流验证。本记录写入时不伪造 CI 通过。

## 真实运行待验

Android 16 真实后台延迟与省电行为、App 被杀后下一次 WorkManager 唤醒、设备 reboot 后周期恢复、备份恢复后 Settings schedule 重建、Provider 真实断网 / 恢复、页面实时状态与 Journal 手感。

## 发行

本窗不发行 APK。完成源码、架构文档与产品总表同步后只启动源码 CI，由隐盯红绿。
