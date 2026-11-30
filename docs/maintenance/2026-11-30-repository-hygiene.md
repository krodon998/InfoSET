# Repository hygiene audit · 2026-11-30

## Scope and baseline

Audited main `87ba2ccb92dea1f5f316f729e42a6d5b6766df64`, all 55 remote branches, PRs #1–#50,
1,838 tracked main files, repository entry documents, architecture notes, ignored-output rules and
the unmerged visual delivery. This task changes Markdown and `.gitignore` only. No product code,
database schema, signing, credentials, workflow logic, runtime assets or Skills changed. No APK built.

## Changes made

- Added `docs/README.md` as the code-to-product entry, including the no-PR Claude delivery.
- Updated root READMEs from the old v41/Debug-only milestone to the audited v47/Preview distinction;
  kept upstream attribution, license and history.
- Updated AGENTS and work-line READMEs with scoped startup reading, shared-change handoff and
  preservation of the frozen opening and independent visual work.
- Marked old archive/gifts implementation slices and the v37 memory-split instructions as historical;
  linked current source locations and fixed the working-memory authority description.
- Ignored local Node dependencies, Python bytecode/virtual environments and tool build directories.
  Converter model binaries, scene WebP and bundled JS remain tracked runtime resources.

## Findings retained for later work

| Finding | Disposition |
| --- | --- |
| #50 `feature/atlas-twist-diorama @ d7fd088c` | Frozen by user; retained, no merge or modification |
| `visual/claude-software-finish @ 97b9a27` | Remote delivery includes #50, visual code, 14 screenshots, brief and preview tools; retained completely; no PR or device acceptance yet |
| Visual handoff says push failed | Historical text retained at its original commit; current entry records verified remote availability |
| `test/dock-glass-preview @ c9283a4` | 9 commits ahead / 22 behind audited main; no PR, experimental preview/test evidence retained |
| `feat/life-native-tools @ 25d2a0e` | 20 ahead / 134 behind; no PR, old board route conflicts with later product direction; retained pending ownership/usage check |
| `wip/avatar-history-ordering @ 8bef8df` | 0 ahead / 259 behind; commit reachable from main, usage unknown; retained |
| 49 branches match the head of merged PRs #1–#49 | Cleanup candidates only; no proof all associated workspaces have released them; no branch deleted |
| `docs/claude-visual-brief/` | Exists on visual branch, source-tagged read-only copy; retain while work is in flight; after acceptance, verify originals/hashes/citations, then migrate to a versioned history location |
| `docs/claude-visual/shots/` | Evidence, not disposable captures; retain with capture environment |
| inherited `docs/img`, sponsors and donate assets | Purpose not fully confirmed; preserve historical/upstream materials |
| `build.gradle.kts` uses `ratchetFrom("origin/master")` | Current remote default is main; build logic is out of this cleanup's scope; retained and flagged for a build-maintenance task |
| `skills-lock.json` lists material-3-expressive, absent from tracked `.agents/skills/` | Source/installation state needs confirmation; no skill removed, installed or edited |

No tracked APK/AAB, temporary logs, Python bytecode or node_modules were found in audited main.
No byte-identical duplicate documents were found under main docs. Similar architecture/reference
notes have different purposes; preserve and label them instead of deleting by age.

## Visual integration boundaries to verify later

Claude's photo transitions currently have isolated demos; real photo attachments, reaction/favorite
UI and chat-origin cards are separate unfinished connections. The branch changes mailbox openedAt
timing and shows three mailbox drawers; check product requirements and both OS/software routes.
Original opening notes describe a first-day lodge; the visual brief says no fixed representative
scene. Preserve both dated sources and resolve against the selected implementation and user task.
Desktop/Chromium screenshots and author-reported compilation are not Android device acceptance.

## Validation

Check relative documentation links, referenced source paths and `.gitignore` positive/negative
samples; run `git diff --check`. Confirm changed paths are only Markdown / `.gitignore`, and all
existing Kotlin/JS/Python, model assets, schemas, licenses and Skills are untouched. Re-read remote
entries and main after publishing. This docs-only commit does not run product tests or build an APK.

Full branch status and product authority are linked from [docs/README](../README.md).
