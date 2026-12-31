# InfoSET

## Current public source · 2026-12-31

- This default branch includes the runtime code of the latest published ARM64 preview, **0.1.0-preview.1260-rc.1** ([exact signed source](https://github.com/krodon998/InfoSET/tree/9faee71f8f2c18419f47268148130e2b8fa65aa1), [release](https://github.com/krodon998/InfoSET/releases/tag/v0.1.0-preview.1260-rc.1)).
- [Active release-line branch](https://github.com/krodon998/InfoSET/tree/fix/tool-efficiency-reliability) is the source used for delivery. [1260 exact independently accepted source](https://github.com/krodon998/InfoSET/tree/be84e74419bf22acbc2183aa7e284fc01492bca1) passed all 26 source workflows; the signed release passed all four release check shards.
- For an independent code review of memory, prompt caching, or long chat history, use the signed source above to reproduce the installed version and the active release-line branch for subsequent work. The [corresponding release notes](docs/maintenance/software-1260.md) document tested behavior and limitations; do not rely on the historical 2026-11-30 snapshots.
- This public sync preserves the old main documentation history and does not rebuild or re-sign the APK.

InfoSET is an independently maintained Android AI client built from the mature RikkaHub codebase.
It keeps RikkaHub's provider/chat/tool foundation while adding InfoSET-owned continuity, memory,
InfoOS shell, shared-life state, capability control, and durable backup/runtime features.

## Product modes

[OS · InfoOS](OS/README.md) houses the desktop and lock screen. [软件 · Infoset](软件/README.md) houses the native software experience. [游戏 · Infoset设定](游戏/README.md) reserves the game track. Android navigation, shared data and capabilities live in the existing app and Gradle modules. Both active presentations build into the same Android application.

## Contributor entry

Start at the [documentation entry](docs/README.md); it links [AGENTS.md](AGENTS.md), the work-line
README, and the relevant product/engineering evidence. Read only the scope needed for this task.
The live product/design authority is in Aire-memory. Dated branch snapshots and implementation notes
are evidence, not independent requirements. Verify the actual target HEAD and relevant in-flight work.

## Repository identity

- Upstream source: [rikkahub/rikkahub](https://github.com/rikkahub/rikkahub)
- Fixed upstream revision: 1fb09152942a0f3ae46bf796fe17eeaf2b022f19
- License: GNU AGPL-3.0; see [LICENSE](LICENSE) and [NOTICE](NOTICE)
- Android application ID: com.infoset.app
- Current engineering state: [documentation entry](docs/README.md) links the live work-line status,
  branches, PR and release evidence.
- Upstream updates are reviewed and ported manually; InfoSET does not auto-merge upstream releases

<details>
<summary>Historical audited InfoSET capability baseline · 2026-11-30</summary>

Audited code baseline: `87ba2ccb`, Room v47, merged PRs #1–#49. This is the retained 2026-11-30
snapshot, not a statement of the current implementation or the current APK.
See [historical evidence](docs/README.md#historical-evidence) for the audit.

### InfoSET-owned capabilities at that audit

- InfoOS lock screen / desktop / Settings shell and persistent backup foundation
- Single-timeline conversation/archive work, structured reply/reference, stickers, split bubbles, tap interaction, questionnaires
- Context Composer, usage/cost telemetry, atomic memory and observable recall
- Memory Universe data foundation and archive/memory migration coverage
- Mailbox / future-letter foundation and protected tool-detail rendering
- Daddy Home identity/capability/GitHub/Workspace/Activity Journal foundation
- ChatGPT/Codex and GitHub OAuth credential isolation
- Durable Mood + Moment shared-state core
- Durable dynamic-post core for 「此刻」
- Cross-app references, durable navigation, operations, selective restore, recovery scheduling and App-local search
- Protected Vault surfaces and ordinary search/export/message-detail boundaries
- Software 「此间」, real text posts/comments, converter opening and mode navigation
- Room migration and Android instrumentation coverage through v47 (published preview.265: 73 regular device tests; vivo checks remain separate)

The repository still contains inherited RikkaHub modules and historical architecture notes. Product
requirements and final InfoOS visual direction evolve separately from the current implementation baseline;
do not treat upstream UI defaults as the final InfoSET design.

</details>

## Build

The project uses JDK 21, Android Studio/Android SDK, Node 22, and pnpm 11.

```bash
cd web-ui
pnpm install --frozen-lockfile
cd ..
./gradlew test assembleGithubDebug
```

Permanently signed Preview uses `com.infoset.app`; ordinary Debug uses `com.infoset.app.debug`.
Release behavior is documented in [release-signing.md](docs/release-signing.md).

The debug APK is produced under `app/build/outputs/apk/github/debug/`. The committed
`google-services.json` contains local placeholder identifiers; analytics and Crashlytics collection
are disabled in the manifest.

## Architecture and historical implementation plans

- [Unified conversation timeline](docs/architecture/conversation-archive.md)
- [Daily Gifts](docs/architecture/daily-gifts.md)

The timeline preserves each original conversation and records source, conversation, message time,
branch, model, and frontend metadata. Daily Gifts preserves the current year/month/month-letter/date
layout and keeps the 5.6 Sol source layer immutable while allowing append-only continuation gifts.
