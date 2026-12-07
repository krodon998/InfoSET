# Repository Guidelines

## Project Overview

InfoSET is an independently maintained native Android LLM client based on RikkaHub revision
`1fb09152942a0f3ae46bf796fe17eeaf2b022f19`. It supports switching between different AI providers
while growing InfoSET-owned continuity, archive, and capability features.
Built with Jetpack Compose, Kotlin, and follows Material 3 Expressive (MD3 Expressive) design language.

Do not merge upstream automatically. Review and port individual upstream changes when they are
explicitly selected. Preserve `LICENSE`, `NOTICE`, and upstream attribution.

## Start a scoped task

Read [docs/README.md](docs/README.md), then the relevant [OS](OS/README.md),
[software](软件/README.md), or [game](游戏/README.md) entry. Follow the linked Aire-memory
document map, work-line README, engineering status and relevant feature IDs; load P/Q decisions
and visual references for the affected scope. The source directories `OS/src/` and `软件/src/`
are part of the app build, not separate data owners.

Before editing, inspect the working tree, remote main, every open PR and relevant no-PR branches.
In the 2026-11-30 audit, #50 is frozen at `d7fd088c`; `visual/claude-software-finish` is a separate
remote delivery containing #50 and further visual work. Preserve both until an integration task
explicitly covers them. Do not mistake historical “next steps” or copied visual briefs for a new task.

For shared chat, Moment data, navigation/back, permissions or backup, record in the PR: what changed,
what the other work line needs to do, and the commit/test evidence. Reference snapshots, demos,
desktop previews, Android emulator checks and device acceptance are different evidence levels.

## Aire autonomy is part of every business feature

Every new, moved, edited or refactored persistent business operation must review its Aire counterpart
in the same PR, using the product feature ID and [Aire autonomy matrix](docs/maintenance/aire-autonomy-matrix.md).
Record UI entry, Tool Directory tool/action, shared Service/Repository and persistent truth, stable
identity/provenance, actor/capability/approval, result/error, cross-mode refresh, and executable tests
with commit/run evidence. Mark gaps or pending verification explicitly. UI and Aire must use the same
business layer across OS/software/Game; do not create parallel data stores or success-only tools.
Discover schemas through search → describe → execute; tool discovery never grants permission.
Routine reversible operations with standing grants do not need repeated authorization; preserve
private and irreversible action boundaries under P200/P212/P229/P234. A source path is a mutable locator;
a content hash is version evidence, not object identity. Preserve frozen acceptance semantics and
do not move Later product work into an autonomy-only task.

## Design Language

> **Implementation baseline, not final visual authority:** the current codebase uses Material 3 Expressive
> as its coherent Compose baseline. InfoSET's final visual phase is intentionally later and may replace or
> substantially restyle this layer (including Liquid Glass / InfoOS-specific materials). Do not infer that
> inherited MD3 Expressive styling is a permanent product decision.

The UI currently follows Material 3 Expressive. Until a visual-migration task explicitly says otherwise,
new and reworked screens should match it rather than the older baseline Material 3 look (cards with dividers,
plain forms).

- The app theme is `MaterialExpressiveTheme` (app/src/main/java/me/rerere/rikkahub/ui/theme/Theme.kt); prefer the
  expressive variants of components, shapes (`MaterialShapes`), emphasized typography (e.g. `titleSmallEmphasized`)
  and motion from `androidx.compose.material3` over hand-rolled equivalents.
- Settings-style and form pages use segmented groups via `CardGroup` (
  app/src/main/java/me/rerere/rikkahub/ui/components/ui/CardGroup.kt) instead of a card with dividers.
- Favor larger corner radii, filled/tonal containers, and whole-row click targets.

## Build, Test, and Development Commands

```bash
./gradlew assembleGithubDebug    # 构建 GitHub 渠道的 Debug APK
./gradlew test                   # 运行所有模块的 JVM 单元测试
./gradlew lint                   # 运行 Android Lint
./gradlew spotlessApply          # 用 ktlint 格式化相对 origin/master 改动过的 Kotlin 文件
./gradlew spotlessCheck          # 只检查格式不改文件
```

App 有一个 `distribution` 维度的 product flavor：`github`（默认）和 `play`。InfoSET 使用永久签名 Preview 发布；普通 Debug 是独立验证包。Preview 应用 ID 为
`com.infoset.app`，普通 Debug 后缀为 `.debug`；签名约定见 [release-signing](docs/release-signing.md)。上游更新机制由
`BuildConfig.APP_UPDATES_ENABLED=false` 关闭。

## Module Structure

- **app**: Main application module with UI, ViewModels, and core logic
- **ai**: AI SDK abstraction layer for different providers (OpenAI, Google, Anthropic)
- **common**: Common utilities and extensions
- **document**: Document parsing module for handling PDF, DOCX, PPTX, and EPUB files
- **material3**: Material color utility extensions used by the app UI
- **ui**: Reusable Compose UI components that do not depend on app logic
- **search**: Search functionality SDK for multiple providers (Exa, Tavily, Zhipu, Bing, Brave, SearXNG, and others)
- **speech**: Speech module for TTS and ASR implementations
- **web**: Embedded web server module that provides Ktor server startup function and hosts static frontend build files (
  built from web-ui/ React project)
- **workspace**: Sandboxed per-workspace file system and shell execution environment exposed to the AI as tools.
- **terminal**: Terminal emulator core taken from termux-app's `terminal-emulator` (package `com.termux.terminal`, kept
  binary compatible with the `terminal-view` aar). `TerminalSession` runs over a `TerminalTransport`: local PRoot
  terminals use `LocalPtyTransport`, SSH workspaces use the app's `SshTerminalTransport`. Origin and local changes are
  listed in terminal/README.md.

## Concepts

- **Assistant**: An assistant configuration with system prompts, model parameters, and conversation isolation. Each
  assistant maintains its own settings including temperature, context size, custom headers, tools, memory options, regex
  transformations, and prompt injections (mode/lorebook). Assistants provide isolated chat environments with specific
  behaviors and capabilities. (app/src/main/java/me/rerere/rikkahub/data/model/Assistant.kt)

- **Conversation**: A persistent conversation thread between the user and an assistant. Each conversation maintains a
  list of MessageNodes in a tree structure to support message branching, along with metadata like title, creation time,
  update time, pin status, chat suggestions, optional conversation-level system prompt, and prompt injection bindings.
  Once a conversation is persisted it also holds a `ConversationConfig` snapshot (chat model, reasoning level, search,
  MCP servers, workspace, skills) taken from the assistant; from then on chat-page changes to those settings stay on
  the conversation, and code should read them through `Settings.getAssistantOf(conversation)` /
  `Settings.getChatModelOf(conversation)` instead of the assistant directly. Once loaded, the in-memory
  `ConversationSession` is the single source of truth: change a conversation through `ChatService` (which applies
  `session.update { latest -> ... }` and then `flush()`), never by saving a whole `Conversation` snapshot or one read
  back from the database; deleting also goes through `ChatService` so a running generation cannot re-insert it. (
  app/src/main/java/me/rerere/rikkahub/data/model/Conversation.kt,
  app/src/main/java/me/rerere/rikkahub/data/model/ConversationConfig.kt,
  app/src/main/java/me/rerere/rikkahub/service/ConversationSession.kt)

- **UIMessage**: A platform-agnostic message abstraction that encapsulates chat messages with different types of content
  parts (text, images, documents, reasoning, tool calls/results, etc.). Each message has a role (USER, ASSISTANT,
  SYSTEM, TOOL), creation timestamp, model ID, token usage information, and optional annotations. UIMessages support
  streaming updates through chunk merging. (ai/src/main/java/me/rerere/ai/ui/Message.kt)

- **MessageNode**: A container holding one or more UIMessages to implement message branching functionality. Each node
  maintains a list of alternative messages and tracks which message is currently selected (selectIndex). This enables
  users to regenerate responses and switch between different conversation branches, creating a tree-like conversation
  structure. (app/src/main/java/me/rerere/rikkahub/data/model/Conversation.kt)

- **Message Transformer**: A pipeline mechanism for transforming messages before sending to AI providers (
  InputMessageTransformer) or after receiving responses (OutputMessageTransformer). Transformers can modify message
  content, add metadata, apply templates, handle special tags, convert formats, and perform OCR. Common transformers
  include:
  - TemplateTransformer: Apply Pebble templates to user messages with variables like time/date
  - ThinkTagTransformer: Extract `<think>` tags and convert to reasoning parts
  - RegexOutputTransformer: Apply regex replacements to assistant responses
  - DocumentAsPromptTransformer: Convert document attachments to text prompts
  - Base64ImageToLocalFileTransformer: Convert base64 images to local file references
  - OcrTransformer: Perform OCR on images to extract text

  Output transformers support `visualTransform()` for UI display during streaming and `onGenerationFinish()` for final
  processing after generation completes.
  (app/src/main/java/me/rerere/rikkahub/data/ai/transformers/Transformer.kt)

## Internationalization

- String resources are usually located in `app/src/main/res/values*/strings.xml`; feature modules such as `search`
  may also maintain their own `values*/strings.xml`
- Use `stringResource(R.string.key_name)` in Compose
- Page-specific strings should use page prefix (e.g., `setting_page_`)
- If the user does not explicitly request localization, prioritize implementing functionality without considering
  localization. (e.g `Text("Hello world")`)
- Add, translate or clean up strings with the `tools/i18n` CLI (Bun); see the `i18n-localization` skill.
