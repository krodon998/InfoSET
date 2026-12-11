# P13 · vivo device acceptance and final P0–P13 matrix

> Status: P13 CI-seal / Work-handoff checkpoint (50–75%). This file is intentionally allowed to contain
> `DEVICE-PENDING` until the Work / vivo V2507A phase. P13 is not complete while any
> device gate remains pending.

## Baseline

- Repository: `krodon998/InfoSET`
- PR: `#106`
- Branch: `feature/memory-sync-and-bubble-editor`
- P12 final HEAD / P13 actual start: `67d42b576ed418a05c403934a6c443b652b8074d`
- P12 acceptance Actions: `#1137` / `48724254285` / completed success
- P13-A1 source commit: `8883d38d3464540faf3b2baeb35e25be2bd70d15`
- Latest public release seen during the P13 source audit: `v0.1.0-preview.770`
- That release's actual arm64 asset: `InfoSET-0.1.0-preview.770-arm64-v8a.apk`
- Actual vivo installed release: `DEVICE-PENDING`; Work must read
  `dumpsys package com.infoset.app` before selecting `upgrade_from`.

## P13 25–50% source closeout

- `Settings.memoryUniverseV2` default: **true**.
- Explicit persisted `memoryUniverseV2=false`: retained and routes to legacy `MemoryStarMap`.
- `memoryUniverseSafeView`: unchanged; `SkyRenderHealth` / Archive fallback retained.
- Analyzer defaults: unchanged after calibration evidence audit.
- D21: re-executed by the existing P5 instrumentation/architecture gates plus the P13 policy JVM gate.
- P13-A1: shared Conversation display-title helper remains the only unnamed-window fallback path.
- Main architecture document: updated to Room v53 / Memory Universe 2.0 current facts.
- Aire-memory feature-table edits: suggestions only, stored in the InfoSET design folder; Aire-memory
  itself is not modified in P13.
- Release workflow architecture: P13 CI now asserts RC, signing, `upgrade_from`, package identity and
  in-place-upgrade verifier contracts. Asset-name/baseline preparation remains a 50–75% RC-readiness task.

## Calibration evidence audit

Repository evidence currently contains only
`docs/architecture/memory-universe-2.0/calibration/p5-dryrun.md`, whose library is
`test:p5-calibration`. It is a synthetic deterministic fixture and is not accepted as
real calibration evidence.

The source-side P13 decision is therefore:

**真实 14 天样本尚不足，本次没有凭测试夹具擅自调默认值。**

The current `UniverseAnalyzerParams` defaults stay unchanged unless the Work/device phase
finds a mature real target-library calibration history with proposal decisions and notes.

## Release-chain audit

`.github/workflows/release.yml` already provides:

- `-rc.N` tags as artifact-only release candidates;
- mandatory `upgrade_from` for RC;
- permanent signing verification;
- package/versionCode/versionName checks;
- in-place upgrade verification and `firstInstallTime` preservation;
- arm64 release-candidate artifact.

P13 must reconcile the upgrade downloader with the actual asset name of the device's installed
published release before dispatching an RC. The workflow currently downloads
`app-github-<abi>-release.apk`, while recent rolling-preview assets may use the published
`InfoSET-...-arm64-v8a.apk` naming convention.

## P0–P13 total acceptance matrix

Status vocabulary: `PASS`, `FAIL`, `DEVICE-PENDING`, `NOT-APPLICABLE`.

The PASS entries below are the carried P0–P12 acceptance baseline. P13 will rerun the full
host/CI matrix after the final source changes; device-only rows remain pending until vivo.

### Data · D1–D21

| ID | Status | P13 evidence / gate |
| --- | --- | --- |
| D1 | PASS | v52→v53 migration / Seed / REVIEW / fact preservation |
| D2 | PASS | deterministic repeated migration |
| D3 | PASS | v47/v50 migration chain |
| D4 | PASS | anchor parity |
| D5 | PASS | v53 DAO / indexes |
| D6 | PASS | MemoryGalaxyDAO in instrumentation suite |
| D7 | PASS | Galaxy CRUD + change/revision |
| D8 | PASS | memberships / one ANCHOR |
| D9 | PASS | multi-membership same Atom projection |
| D10 | PASS | merge / redirect / loop guard |
| D11 | PASS | SPIN_OFF / SPLIT |
| D12 | PASS | undo / conflict / transactional chain |
| D13 | PASS | lock matrix |
| D14 | PASS | Seed merge/bootstrap protection |
| D15 | PASS | change provenance |
| D16 | PASS | Atom merge/split membership follow |
| D17 | PASS | backup / restore migration paths |
| D18 | PASS | GitHub Sync v2 / conflict / deterministic birth id |
| D19 | PASS | Seed rename/archive/no physical delete |
| D20 | PASS | REVIEW boundaries |
| D21 | PASS | OFF/SUGGEST only; unknown→SUGGEST; no Auto proposal execution |

### Recall · R1–R9

| ID | Status | P13 evidence / gate |
| --- | --- | --- |
| R1 | PASS | golden recall invariance |
| R2 | PASS | passiveSurface invariance |
| R3 | PASS | proposals/consolidation do not change recall |
| R4 | PASS | lifecycle 45/120-day boundaries |
| R5 | PASS | Recall Inspector pure simulation |
| R6 | PASS | relation score parity |
| R7 | PASS | Context Composer / request boundary |
| R8 | PASS | FOLLOW_ATOM_ID preserves Atom truth |
| R9 | PASS | inspector traces excluded from events/analyzer |

### UI · U1–U15

| ID | Status | P13 evidence / gate |
| --- | --- | --- |
| U1 | PASS | overview → Galaxy → Atom → back journey |
| U2 | PASS | gesture direction parity |
| U3 | PASS | Archive search/filter/multi-membership/REVIEW |
| U4 | PASS | long Atom + 200% font Compose acceptance |
| U5 | PASS | edit + stale conflict |
| U6 | PASS | Galaxy management |
| U7 | PASS | change narration + undo preview |
| U8 | PASS | empty / rogue / archived states |
| U9 | PASS | 5000-Atom Archive/sky non-ANR emulator gate; final timing below |
| U10 | PASS | 360dp label collision |
| U11 | PASS | Reduced Motion zero-event animation |
| U12 | PASS | TalkBack semantics journey |
| U13 | PASS | safe-view after repeated render failure |
| U14 | PASS | coreScore, not age, controls core area |
| U15 | PASS | REVIEW keep/merge/archive governance |

### Performance · F1–F7

| ID | Status | P13 evidence / gate |
| --- | --- | --- |
| F1 | PASS | old/new deterministic benchmark harness and historical baseline |
| F2 | DEVICE-PENDING | vivo 100/1000/5000 frame P50/P90/P99, overrun, jank |
| F3 | PASS | drag 2 s: zero composition invalidation |
| F4 | PASS | projection/hit hot loop zero allocation |
| F5 | DEVICE-PENDING | vivo Scene build + Analyzer 1000/5000 |
| F6 | DEVICE-PENDING | vivo idle 5 min + active 5 min battery/thermal |
| F7 | DEVICE-PENDING | vivo power saver / thermal / no-AGSL reachability |

### Tool parity · T1–T7

| ID | Status | P13 evidence / gate |
| --- | --- | --- |
| T1 | PASS | UI/Tool same Galaxy id/revision |
| T2 | PASS | concurrent stale write |
| T3 | PASS | legacy tool parameter compatibility |
| T4 | PASS | merged-id resolution |
| T5 | PASS | user lock blocks Aire |
| T6 | PASS | proposal accept race |
| T7 | PASS | Tool output excludes visual coordinates |

## P13-A1 · window display title

Source gate:

- custom persisted title → custom title;
- blank persisted title → current Assistant name;
- blank Assistant name → `助手`;
- primary timeline and ordinary unnamed windows use the same helper;
- external floating chat uses the same helper;
- Assistant rename changes blank-title display on recomposition/Settings flow;
- custom title does not follow Assistant rename;
- stable Conversation id is untouched;
- display fallback is never written to the Conversation row;
- branch metadata such as `未命名分支` is outside this helper.

Current status: source implemented; CI for the P13-A1 commit is tracked separately.

## P13 50–75% CI seal preparation

- P13 50% source checkpoint: HEAD `e2593ddf3ec4db8136d57eec4fa50f6f2752cacc`.
- Source CI: Actions #1146 / run `48770131625` / attempt 2 / completed success.
- Android, memory instrumentation, P7 macrobenchmark, memory-library, history-management,
  memory-p7-parity, memory-p8-overview, memory-p9-detail, memory-p10-archive,
  memory-p11-governance, context-recall, branch-os/branch-set and the remaining SET journeys
  executed on that checkpoint are green.
- The generated `benchmarkRelease` application is isolated as `com.infoset.app.benchmark`, so
  vivo performance runs do not replace the installed production package `com.infoset.app`.
- F5 has dedicated deterministic SceneBuilder/Analyzer 100/1000/5000 benchmark entry points.
- `scripts/run-p13-vivo.sh` captures metadata and preserves per-test benchmark reports.
- RC upgrade preparation accepts both historical `app-github-*.apk` assets and current
  `InfoSET-<version>-arm64-v8a.apk` rolling-preview assets.
- If an installed published baseline lacks x86_64, release CI uses the exact published arm64 APK
  for baseline identity/signature proof and source-rebuilds the same old tag only for disposable
  x86 emulator upgrade verification.
- Cumulative playtest draft: `docs/maintenance/p13-cumulative-playtest.md`.
- Work handoff: `docs/maintenance/p13-work-device-release.md`.

## vivo V2507A metadata

| Field | Value |
| --- | --- |
| Device | vivo V2507A |
| Android | 16 |
| SoC | DEVICE-PENDING |
| Build fingerprint / build | DEVICE-PENDING |
| Refresh rate | DEVICE-PENDING |
| Power saver | DEVICE-PENDING |
| Thermal status at start | DEVICE-PENDING |
| Installed versionName | DEVICE-PENDING |
| Installed versionCode | DEVICE-PENDING |
| Matched published upgrade baseline | DEVICE-PENDING |

## F2 · renderer frame timing

| Fixture | P50 | P90 | P99 | frame overrun | jank ratio | Gate |
| ---: | ---: | ---: | ---: | ---: | ---: | --- |
| 100 Atom | DEVICE-PENDING | DEVICE-PENDING | DEVICE-PENDING | DEVICE-PENDING | DEVICE-PENDING | P90 ≤ 16.6 ms, jank < 5% |
| 1000 Atom | DEVICE-PENDING | DEVICE-PENDING | DEVICE-PENDING | DEVICE-PENDING | DEVICE-PENDING | P90 ≤ 16.6 ms, jank < 5% |
| 5000 Atom | DEVICE-PENDING | DEVICE-PENDING | DEVICE-PENDING | DEVICE-PENDING | DEVICE-PENDING | P90 ≤ 22 ms, jank < 5% |

## F5 · Scene build / Analyzer

| Fixture | Scene build | Analyzer | cluster count | proposal count | Gate |
| ---: | ---: | ---: | ---: | ---: | --- |
| 100 Atom | DEVICE-PENDING | NOT-APPLICABLE | DEVICE-PENDING | DEVICE-PENDING | Scene < 10 ms |
| 1000 Atom | DEVICE-PENDING | DEVICE-PENDING | DEVICE-PENDING | DEVICE-PENDING | Scene < 40 ms; Analyzer < 1 s |
| 5000 Atom | DEVICE-PENDING | DEVICE-PENDING | DEVICE-PENDING | DEVICE-PENDING | Scene < 200 ms; Analyzer < 8 s |

If Analyzer misses a gate, retain actual time, cluster/proposal counts, CPU/thermal state and trace.
Work stops at evidence collection; source optimization returns to Chat with deterministic output parity.

## P10 · Archive 5000 Atom

| Measurement | Result | Gate |
| --- | ---: | --- |
| First screen | DEVICE-PENDING | record |
| Search response | DEVICE-PENDING | < 150 ms |
| Filter switch | DEVICE-PENDING | record |
| Scroll | DEVICE-PENDING | no ANR / visible jank regression |

## P12 · event-heavy rendering

Scenarios: no-event baseline, static events, one event animation, 20 unread, 4 nebula,
1000 Atom and 5000 Atom.

Result: `DEVICE-PENDING`.

Acceptance records whether camera gestures remain responsive, frame loop stops after completion,
Reduced Motion produces zero event animation, and lowGpu / thermal-severe degradation keeps
information reachable. Compare against the P7 baseline; do not invent a new FPS gate.

## F6 · five-minute device runs

- idle Memory Universe 5 min: `DEVICE-PENDING`
- continuous overview drag / zoom / Galaxy / search / Archive / Detail / phenomena / return:
  `DEVICE-PENDING`
- idle persistent frame loop: `DEVICE-PENDING`
- battery activity comparison: `DEVICE-PENDING`
- final thermal status: `DEVICE-PENDING` (gate ≤ MODERATE)

## F7 · degradation reachability

| Mode | Galaxy | Atom | Detail | Archive | event list | Nebula | Inspector | Status |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Power saver | — | — | — | — | — | — | — | DEVICE-PENDING |
| Thermal degradation | — | — | — | — | — | — | — | DEVICE-PENDING |
| No AGSL / fallback | — | — | — | — | — | — | — | DEVICE-PENDING |

## Accessibility / edge-state final device pass

- Reduced Motion: `DEVICE-PENDING`
- 200% font: `DEVICE-PENDING`
- TalkBack semantics: `DEVICE-PENDING`
- 360dp narrow screen: `DEVICE-PENDING`
- 0 Atom: `DEVICE-PENDING`
- 5000 Atom: `DEVICE-PENDING`
- all archived: `DEVICE-PENDING`
- REVIEW-only: `DEVICE-PENDING`
- long Atom: `DEVICE-PENDING`
- long Galaxy name: `DEVICE-PENDING`

## RC / release record

| Field | Value |
| --- | --- |
| RC tag | DEVICE-PENDING |
| upgrade baseline | DEVICE-PENDING |
| RC workflow / Actions | DEVICE-PENDING |
| in-place upgrade | DEVICE-PENDING |
| signing certificate SHA-256 | DEVICE-PENDING |
| final preview tag | DEVICE-PENDING |
| source HEAD | DEVICE-PENDING |
| versionCode | DEVICE-PENDING |
| arm64 APK asset | DEVICE-PENDING |
| APK SHA-256 | DEVICE-PENDING |
| GitHub Release URL | DEVICE-PENDING |

P13 can change to 100% only after every required device row above is resolved and the final published
arm64-v8a APK has passed signature and in-place upgrade verification.
