# P13 · cumulative vivo playtest guide

> Source-side draft. The baseline is **the release actually installed on the user's vivo**, not the
> latest GitHub Release and not an old engineering-status note. Work must read
> `dumpsys package com.infoset.app`, match that versionName/versionCode to a published release, and
> replace every `DEVICE-PENDING` below with the real baseline/result.

## Baseline

- Device: vivo V2507A / Android 16
- Installed versionName: DEVICE-PENDING
- Installed versionCode: DEVICE-PENDING
- Matched published release tag: DEVICE-PENDING
- P13 RC tag: DEVICE-PENDING
- Final preview tag: DEVICE-PENDING

## Cumulative checklist

| Area | Change | Phone entry | Operation | Expected | Status |
| --- | --- | --- | --- | --- | --- |
| V2 default | Memory Universe 2.0 is the default | Software → 记忆之宇 | open from a fresh/default Settings state | V2 overview opens directly | 待真机复测 |
| Overview | multi-Galaxy overview 2.0 | 记忆之宇 | drag / zoom / search / enter Galaxy | stable camera, labels, drifting atoms and Galaxy navigation | 待真机复测 |
| Focused Galaxy | single-Galaxy scene | tap a Galaxy | enter, drag, open Atom, return | focused layout remains navigable; return restores overview | 待真机复测 |
| coreScore | core means importance, not age | focused Galaxy | compare old/new atoms with different coreScore | core placement follows coreScore | 待真机复测 |
| Archive 2.0 | searchable non-spatial archive | 记忆之宇 → Archive | search, filter, scroll 5000 fixture/data | responsive; search target <150 ms on vivo benchmark | 待真机复测 |
| Governance | shared Galaxy governance | Galaxy card / settings | rename, lock, archive/restore, merge/split where applicable | all mutations go through shared service and appear in history | 待真机复测 |
| REVIEW | historical/non-Seed cleanup | 待整理 Galaxy | keep / merge / archive | REVIEW never silently enters main sky | 待真机复测 |
| Undo | change undo preview | Galaxy 变化记录 | preview and undo an eligible change | direct/cascade/unavailable state is explicit | 待真机复测 |
| Proposal | Analyzer suggestions only | 待决提议 | inspect, accept/reject manually | no structural proposal executes by itself | 待真机复测 |
| Sync conflict | GitHub Sync v2 conflict governance | 同步待核对 | KEEP_LOCAL / TAKE_REMOTE / UNION_MEMBERSHIPS | chosen resolution is recorded and repeat-safe | 待真机复测 |
| Phenomena | event layer / recent phenomena | overview → 最近天象 | inspect static marker and one animation | camera remains usable; event completes and frame loop stops | 待真机复测 |
| Reduced Motion | zero event/ambient animation | Android animation scale / accessibility | enable reduced motion and reopen | information remains, event animation is zero | 待真机复测 |
| Search | Universe/Archive search | search entry | query Galaxy alias and Atom text | aliases and current names both resolve | 待真机复测 |
| TalkBack | semantic navigation | Android accessibility | navigate Galaxy → Atom → Detail | semantic names/actions are reachable | 待真机复测 |
| Safe view | renderer failure fallback | P13 controlled safe-view test | trigger/enable safe view and reopen | Archive fallback remains usable | 待真机复测 |
| Legacy toggle | retained MemoryStarMap | settings | turn V2 off, reopen, then turn on | legacy renderer still works; structure facts do not change | 待真机复测 |
| Degradation | low GPU / thermal / no-AGSL | power saver + controlled fallback | enter Galaxy/Atom/Detail/Archive/Event/Nebula/Inspector | visual complexity drops; content stays reachable | 待真机复测 |
| P13-A1 | unnamed windows follow Assistant name | Chat → 所有窗口 / floating chat | inspect blank-title primary + ordinary window; rename Assistant | blank titles follow Assistant; custom titles remain stable | 待真机复测 |

## Device-only performance record

Use `scripts/run-p13-vivo.sh` with the isolated benchmark package
`com.infoset.app.benchmark`; the production package `com.infoset.app` must keep the same
versionName/versionCode/firstInstallTime while benchmarks run.

Record final numbers in `benchmarks/p13-device.md`:

- F2 frame P50/P90/P99, frame overrun and jank ratio for 100/1000/5000;
- F5 Scene build and Analyzer timing, cluster/proposal counts;
- P10 Archive first screen/search/filter/scroll;
- P12 event-heavy baseline/static/animation comparison;
- F6 idle and active five-minute battery/thermal evidence;
- F7 power saver / thermal degradation / no-AGSL reachability;
- Reduced Motion, 200% font, TalkBack, 360dp, empty/5000/all-archived/REVIEW-only/long-content states.

No item may remain `待真机复测` when P13 is declared 100%.
