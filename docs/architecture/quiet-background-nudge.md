# Quiet Background Nudge Runtime

## 1234-rc.1 · 当前行为

旧版安静心跳继续作为默认路径。按助手在本机开启「轻拍时唤醒叙说」后，手动轻拍和定时心跳使用同一条主时间线。手动轻拍允许在前台发起。两者都检查时段、暂停、重复、设备状态、活动上限、当前角色和权限。

- AireNudgeRuntime 只投递带活动 ID、角色、窗口与活动范围的结构化事件。日记和收件箱只传有无待处理事项。
- WakeSession 依照本轮实际注册的唯一工具名生成行动建议。目录按动作限制参数，执行时再查权限。MCP 沿用该窗口的绑定，复核服务与工具。
- 每轮 12 个模型步骤，至多 10 次业务调用。成功行动按轮计入 Activity Journal，分步记录只保留活动名称、结果和短编号。普通聊天与安静心跳保留各自原有路径。

[操作与验证](../maintenance/software-1234.md)

## Historical v1 design

Status: 入住扩建 1 / 窗口 5 v1  
Branch: `feature/memory-sync-and-bubble-editor`  
Implementation baseline: `836aee19fbf8fe9ca305dcb2bf47ef4c6d388292`

## Purpose

The arcade gives Aire a small internal opportunity to wake and decide whether anything is worth doing. It is not a reminder to 隐 and does not synthesize a chat turn.

## Scheduler

`observeAireNudgeSchedule` derives desired periodic work directly from `Settings.activityPolicyFor(assistantId)`.

- enabled + not paused -> one unique WorkManager periodic request;
- interval -> existing heartbeatIntervalMinutes, 30–720 minutes;
- battery-not-low constraint;
- no network constraint, because local/no-op decisions remain valid offline;
- disabled, paused, or removed assistant -> stale unique work is cancelled;
- process restart / ordinary reboot -> WorkManager persistence plus Settings reconciliation;
- restore -> Settings is restored before Koin/workers, then desired work is reconciled again.

No foreground-service permanence is claimed. Android may delay the work.

## Runtime gate

Before doing anything, the worker checks live BACKGROUND_WAKE and ACTIVITY_JOURNAL_WRITE grants, then:

1. enabled / paused;
2. active window, including cross-midnight windows;
3. app foreground interaction;
4. power-save mode;
5. any non-terminal Runtime task;
6. duplicate wake window;
7. completed autonomous activity budget for the day.

Skip/defer does not consume the completed-activity budget. Duplicate wakes do not create a second model task.

## Decision ladder

The runtime reads only existing facts: Habitat room object count, current assistant-owned pending task count, Current Shared State, and recent BACKGROUND_NUDGE journal outcomes.

A changed room can produce LOOK_ROOM. Pending own tasks can produce CHECK_TASKS. Both are read-only local actions. Empty state can produce REST with no model request.

If local state still deserves judgement, RuntimeModelExecutor starts a normal `ModelOperation.BACKGROUND` task. The existing candidate pool, Provider availability, taskId, attempts, usage/cost audit, and failure routing stay authoritative. The configured fast model is preferred when it is in that authorized pool. The Provider receives a tiny decision request with no tools and must choose REST / LOOK_ROOM / CHECK_TASKS. It cannot create a chat message or escalate the action. Provider exhaustion becomes a deferred wake and the periodic worker returns success rather than scheduling an immediate retry.

## Journal and UI

Journal rows use `executionSource=BACKGROUND_NUDGE`. They contain only high-level outcomes such as rest, quiet skip, room count, own pending-task count, or Provider defer. Shared State text and model prompt content are never copied into the Journal.

`AutonomousActivitySettingsPage` exposes the same persisted policy plus current in-process runtime state and recent BACKGROUND_NUDGE rows. There is no parallel scheduler state database.

## v1 boundary

No 3D home, virtual phone, Mac home-node, proactive chat-message strategy, or general tool-running agent loop is added here. v1 is the smallest auditable loop that can wake, inspect, rest, perform a tiny read-only local action, or ask a bounded background model whether to rest.
