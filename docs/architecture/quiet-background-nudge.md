# Quiet Background Nudge Runtime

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
