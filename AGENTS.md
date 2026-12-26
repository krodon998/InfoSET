# Repository Guidelines

## Project Overview

InfoSET is an independently maintained native Android LLM client based on RikkaHub revision
`1fb09152942a0f3ae46bf796fe17eeaf2b022f19`. It supports switching between different AI providers
while growing InfoSET-owned continuity, archive, and capability features.
Built with Jetpack Compose and Kotlin. The inherited Material 3 Expressive layer is a compatible
implementation baseline, not a design requirement for InfoSET.

Do not merge upstream automatically. Review and port individual upstream changes when they are
explicitly selected. Preserve `LICENSE`, `NOTICE`, and upstream attribution.

## Start a scoped task

Read [docs/README.md](docs/README.md) for the short task entry, then only the relevant work-line README,
product decisions/feature rows, and source paths linked there. Do not preload all historical plans,
the complete feature table or the entire visual archive. The source directories `OS/src/` and
`软件/src/` are part of the same app build, not separate data owners.

Before editing, inspect the working tree, remote main, actual target HEAD, and relevant open PRs
and no-PR work lines. When the correct line is uncertain, first inspect branch/PR metadata;
do not overwrite or merge unrelated work. The current engineering state is live in the linked
product map and GitHub, not a dated SHA copied into this file. The 2026-11-30 frozen branches and
audit remain documented in [historical evidence](docs/README.md#historical-evidence).
Do not mistake historical “next steps” or copied visual briefs for a new task.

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

**Current authority for visual and interaction work across InfoSET:** the most recent explicit
product feedback and the [current visual authority](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/参考库/共通/视觉与表达原意总档.md#visual-authority) in Aire-memory, as located from [docs/README.md](docs/README.md). The points below only summarize engineering consequences; they do not form a second product design brief. The existing implementation, a screenshot or a prototype
alone does not decide the product; old examples remain useful evidence, not new instructions.

- Read the actual relevant reference image/video and the current rendered page; reason from
  content, eye-path, subject, proportions, real visual hierarchy, material, light and space.
  Find the object that stays the same across two states before arranging its travel, scale,
  perspective, occlusion, hand-following motion or the entry of new elements.
- Visual work is expressly allowed to use real 3D, shaders, geometry, layered materials, glass,
  complex lighting and multiple coherent camera/motion layers purely for expression, beauty
  and experience. Choose appropriate tools and a feasible native implementation; there is no
  requirement that visual spectacle add a new business function.
- Older visual constraints that required 3D to carry extra information, barred rich motion on
  ordinary screens, limited the camera to one operation at a time, restricted complete animation
  to the first visit or once per day, or fixed universal duration/layer counts are superseded.
  Do not reintroduce those constraints from historical diagrams, screenshots or design briefs.
- Material 3 Expressive (`MaterialExpressiveTheme`, `MaterialShapes`, expressive typography),
  `CardGroup`, Compose stocks, tonal containers and large radii remain available for inherited
  conventional surfaces where appropriate. They are not mandatory styling templates. Do not force
  them on a custom product surface, replace a designed hierarchy with generic forms, or treat
  nested cards and decorative layers as a substitute for design. Reuse behavior and existing
  components without blindly reusing their skin.
- For significant new visual work, first validate composition and movement with a scoped visual
  study/prototype (or the already approved reference where it suffices), then implement it in the
  real Compose/renderer route. A desktop demo or screenshot is design evidence, not completion.
  Small corrections do not require inventing an extra reference/prototype or questionnaire.
- Engineering invariants still apply: actual content and permissions, stable object identity and
  shared services, readable text and accessible named touch targets, correct focus/selection/
  scrolling/back/cancel/reverse behavior, reduced motion and thermal/performance fallbacks.
  Let a permitted effect run or repeat; submit a real action only once and show success only
  after its result. Inspect the actual Android implementation and keep emulator, device and
  preview evidence distinct. No renderer should own a second business truth.

For software-specific established visual decisions, see [software README](软件/README.md#视觉执行规则);
newer approved decisions take precedence over old styling examples. Functional/data/permission
constraints are not waived by a visual change.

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
