# P13 · Work device and Release handoff

This document is a source-side handoff. Work performs environment/device/release actions only.
Source fixes remain in Chat.

## Hard rules

- Repository: `krodon998/InfoSET`
- PR: `#106`
- Branch: `feature/memory-sync-and-bubble-editor`
- Start by refreshing PR HEAD and the latest successful P13 source CI.
- Do not edit source, tests, docs, workflows or Gradle files in Work.
- If a device/RC test exposes a source defect, preserve logs/screenshots/trace and return the exact
  failure to Chat.
- Do not publish a final preview Release before the vivo RC checklist passes.
- Do not infer the upgrade baseline from the latest GitHub Release.

## 1. Identify the real installed baseline

Run:

```bash
adb shell dumpsys package com.infoset.app
```

Record versionName, versionCode, firstInstallTime, signing/package identity and match versionName to
an existing **published** InfoSET release tag. The tag used as `upgrade_from` must be that matched
release.

The P13 source audit saw `v0.1.0-preview.770` as the latest public release at that time, with
`InfoSET-0.1.0-preview.770-arm64-v8a.apk`; this is context only and is not permission to assume
the phone has .770.

## 2. Capture device metadata

```bash
scripts/run-p13-vivo.sh snapshot
```

Record SoC, Android/build fingerprint, display refresh rate, power saver and thermal state in
`benchmarks/p13-device.md`.

## 3. Prepare a signed RC

Refresh existing release/tags first. Choose a unique project-conforming `-rc.N` tag and dispatch
`.github/workflows/release.yml` from the final P13 source HEAD with:

- `tag=<unique -rc.N>`
- `upgrade_from=<matched published device baseline>`

The workflow must finish green. Download:

- `InfoSET-arm64-release-candidate` artifact;
- `release-verification.txt`.

The workflow verifies the exact published arm64 baseline. When the old release has no published
x86_64 asset, it rebuilds the same old tag with the permanent signing key only for the disposable
x86 emulator upgrade test; the vivo upgrade still uses the exact published arm64 release.

## 4. Vivo in-place RC upgrade

Before install, record `firstInstallTime`. Install the arm64 RC with `adb install -r`. Confirm:

- package `com.infoset.app`;
- signing certificate matches the verification record;
- versionCode increased over the matched baseline;
- versionName is the RC tag without `v`;
- firstInstallTime is unchanged;
- cold launch succeeds;
- existing user data is present.

## 5. Run isolated benchmarks

The benchmark target is `com.infoset.app.benchmark`; it must not replace `com.infoset.app`.

Run:

```bash
scripts/run-p13-vivo.sh all-benchmarks
```

Then record:

- F2: 100 and 1000 P90 <= 16.6 ms; 5000 P90 <= 22 ms; all jank <5%;
- F5 Scene: 100 <10 ms, 1000 <40 ms, 5000 <200 ms;
- F5 Analyzer: 1000 <1 s, 5000 <8 s;
- P10 search <150 ms;
- P12 event-heavy comparison against P7 baseline.

If Analyzer misses a gate, retain actual time, cluster/proposal counts, CPU/thermal and trace, and
return to Chat. Work does not optimize source.

## 6. F6 / F7 and accessibility

For idle five minutes:

```bash
scripts/run-p13-vivo.sh idle-start
# keep Memory Universe stationary for five real minutes
scripts/run-p13-vivo.sh idle-end
```

For five minutes of continuous overview drag/zoom/Galaxy/search/Archive/Detail/phenomena/return:

```bash
scripts/run-p13-vivo.sh active-start
# perform the interaction sequence for five real minutes
scripts/run-p13-vivo.sh active-end
```

Final thermal gate: no higher than MODERATE.

For power saver:

```bash
scripts/run-p13-vivo.sh power-saver-on
# verify Galaxy/Atom/Detail/Archive/event list/Nebula/Inspector reachability
scripts/run-p13-vivo.sh power-saver-off
```

Also verify no-AGSL/fallback, Reduced Motion, 200% font, TalkBack, 360dp, 0 Atom, 5000 Atom,
all archived, REVIEW-only, long Atom and long Galaxy name. Capture screenshots/video/logs.

## 7. Cumulative playtest

Fill every row in `docs/maintenance/p13-cumulative-playtest.md` against the phone's actual
previous installed release. No `待真机复测` may remain.

## 8. Final preview Release

After the RC and all vivo gates pass, refresh releases/tags again and choose the next unique rolling
preview tag from the repository's current convention. Do not guess it from this handoff.

Dispatch `release.yml` from the same final P13 source HEAD, with the actual matched
`upgrade_from`. Confirm the Release contains the normalized arm64 asset:

`InfoSET-<version>-arm64-v8a.apk`

and the verification text asset. Record version, versionCode, source HEAD, Actions URL, APK asset,
SHA-256, signing certificate fingerprint, upgrade baseline/result and Release/APK URLs.

Only then return the full evidence to the P13 Chat for the 75→100% final report.
