# InfoSET

InfoSET is an independently maintained Android AI client built from the mature RikkaHub codebase.
It keeps RikkaHub's provider/chat/tool foundation while adding InfoSET-owned continuity, memory,
InfoOS shell, shared-life state, capability control, and durable backup/runtime features.

## Product modes

[OS · InfoOS](OS/README.md) houses the desktop and lock screen. [软件 · Infoset](软件/README.md) houses the native software experience. [游戏 · Infoset设定](游戏/README.md) reserves the game track. Android navigation, shared data and capabilities live in the existing app and Gradle modules. Both active presentations build into the same Android application.

## Current baseline

- Upstream source: [rikkahub/rikkahub](https://github.com/rikkahub/rikkahub)
- Fixed upstream revision: 1fb09152942a0f3ae46bf796fe17eeaf2b022f19
- License: GNU AGPL-3.0; see [LICENSE](LICENSE) and [NOTICE](NOTICE)
- Android application ID: com.infoset.app
- Current main milestone: Room v41 with durable Mood/Moment shared state and dynamic-post core
- Upstream updates are reviewed and ported manually; InfoSET does not auto-merge upstream releases

## InfoSET-owned capabilities already in main

- InfoOS lock screen / desktop / Settings shell and persistent backup foundation
- Single-timeline conversation/archive work, structured reply/reference, stickers, split bubbles, tap interaction, questionnaires
- Context Composer, usage/cost telemetry, atomic memory and observable recall
- Memory Universe data foundation and archive/memory migration coverage
- Mailbox / future-letter foundation and protected tool-detail rendering
- Daddy Home identity/capability/GitHub/Workspace/Activity Journal foundation
- ChatGPT/Codex and GitHub OAuth credential isolation
- Durable Mood + Moment shared-state core
- Durable dynamic-post core for 「此刻」
- Room migration and Android instrumentation coverage through v41

The repository still contains inherited RikkaHub modules and historical architecture notes. Product
requirements and final InfoOS visual direction evolve separately from the current implementation baseline;
do not treat upstream UI defaults as the final InfoSET design.

## Build

The project uses JDK 21, Android Studio/Android SDK, Node 22, and pnpm 11.

```bash
cd web-ui
pnpm install --frozen-lockfile
cd ..
./gradlew test assembleGithubDebug
```

The debug APK is produced under `app/build/outputs/apk/github/debug/`. The committed
`google-services.json` contains local placeholder identifiers; analytics and Crashlytics collection
are disabled in the manifest.

## Planned InfoSET capabilities

- [Unified conversation timeline](docs/architecture/conversation-archive.md)
- [Daily Gifts](docs/architecture/daily-gifts.md)

The timeline preserves each original conversation and records source, conversation, message time,
branch, model, and frontend metadata. Daily Gifts preserves the current year/month/month-letter/date
layout and keeps the 5.6 Sol source layer immutable while allowing append-only continuation gifts.
