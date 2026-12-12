# P7 · Memory Universe renderer benchmark

## Scope

P7 changes only the rendering engine behind `Settings.memoryUniverseV2`. The feature flag remains off by default and the legacy `MemoryStarMap` remains intact.

Reference handoff HEAD: `233dafcdc671ef247ddb6456521cc5197845374a`.

## Test environments

- Host JVM / GitHub Actions: deterministic unit acceptance for projection parity, gesture direction, label layout, render budgets, F3 composition invalidation, F4 projection/hit hot-loop allocation, and F7 hit reachability.
- Android emulator / connected benchmark device: `MemoryUniverseBenchmark` now runs old and V2 engines on the same deterministic 100 / 1000 / 5000 atom fixtures.
- vivo V2507A / Android 16: final F2 / F5 numerical acceptance is intentionally deferred to P13 / Work device verification. No V2507A frame-time or Scene-build number is invented here.

## F2 · frame timing

`app/baselineprofile/.../MemoryUniverseBenchmark.kt` contains six symmetric scenarios:

- old: 100 / 1000 / 5000 atoms
- V2: 100 / 1000 / 5000 atoms

Each scenario prepares the same `bench:<count>` fixture, enters the star map, drags, zooms, enters a galaxy, drags again, and returns. `FrameTimingMetric` records the connected-device result.

P7 target remains:

- 100 / 1000: P90 frame CPU duration <= 16.6 ms
- 5000: P90 <= 22 ms
- jank frames < 5%

Numerical result: pending connected benchmark execution. V2507A is the release authority.

## F3 · two-second drag recomposition

`UniverseRendererStateTest` observes Snapshot reads during construction of the renderer modifier, performs 120 camera drag mutations (two seconds at 60 Hz), sends Snapshot apply notifications, and requires zero composition-phase invalidations.

The camera is therefore consumed from the draw phase rather than becoming a composition key.

## F4 · renderer hot loop allocation

`UniverseFrameProjector` is the production renderer's reusable projection + hit-index workspace.

`UniverseRendererAllocationTest` warms that exact path and then measures 120 frames with the host JDK thread-allocation counter. The acceptance target is 0 allocated bytes for the projection / cull / hit-index frame loop.

`HitIndex.rebuild` uses a primitive `-1` sentinel instead of nullable `Int`, removing per-star boxing from the rebuild loop.

The remaining draw primitive batching is kept in the existing cached renderer path; final connected-device allocation tracing stays in the P7 closing pass.

## F5 · Scene build

`MemoryUniverseScreen` wraps the background `SceneBuilder.build` call in the trace section:

`MemoryUniverse.SceneBuild`

The macrobenchmark trace can therefore report Scene construction independently from frame timing. The true V2507A thresholds remain:

- 100 atoms < 10 ms
- 1000 atoms < 40 ms
- 5000 atoms < 200 ms

Numerical result: pending connected device execution.

## F7 · degradation reachability

Power saver / MODERATE thermal feed `lowGpu`; SEVERE+ feeds `thermalSevere`. These reduce draw budgets and cap severe thermal rendering at 30 fps.

`RenderDegradationReachabilityTest` verifies that a star outside the high-detail draw budget remains present in `HitIndex`, alongside galaxy hit testing. Reachability is therefore independent of the draw budget.

P7 does not require AGSL for correctness: the renderer's current cached radial-gradient / sprite path is the normal fallback and the hit graph has no shader dependency.

## U2

`MemoryStarMapHierarchyTest` and `UniverseCameraTest` remain in the P7 JVM gate. The established directions remain:

- drag down -> top face
- drag up -> bottom face
- drag right -> left face
- focused view keeps the same perceived direction

## U9 · 5000 atom P7 portion

`newSky5000Atoms` enters the V2 star map with the deterministic 5000-atom fixture and performs the same interaction journey as the smaller tiers. A hang / ANR prevents the canvas or focused return control from appearing and fails the macrobenchmark journey.

Connected execution result: pending benchmark device.

## Safety and boundaries

- `memoryUniverseV2 = false` continues to route to the legacy `MemoryStarMap`.
- The legacy star map is not deleted.
- Safe-view fallback remains in `MemoryUniverseScreen`.
- P6 `EventRunner` bootstrap is untouched.
- No Galaxy morphology, P8 visual redesign, CameraFlight, search, TalkBack redesign, P9 scoring, P11 management UI, P12 EventDirector, Analyzer, Recall, Galaxy Service, DB schema, release APK, signing, or publishing work is included.


## Old/new screenshot parity

`MemoryUniverseP7VisualTest` is an API 35 emulator journey that creates one deterministic memory library, captures the legacy `MemoryStarMap` and V2 `MemoryUniverseScreen` at the same initial camera, and compares the captured canvas pixels.

The gate allows local anti-aliasing and halo-sprite approximation while rejecting structural drift:

- sampled significant-pixel ratio < 25%
- mean RGB difference < 0.08
- identical captured canvas dimensions

The journey also saves `InfoSET-Memory-P7-old.png` and `InfoSET-Memory-P7-new.png` into the CI artifact for manual inspection.


## CI acceptance evidence

Actions #970 on `7f18104077115d029d3125bdb26c9a21acf9429d` established the closing regression baseline before screenshot parity was added:

- P7 renderer JVM acceptance: success
- P2/P3/P4/P5/P6 JVM acceptance: success
- memory instrumentation: success
- Spotless / Kotlin formatting: success
- lint regression: success
- Galaxy DAO single-writer boundary: success
- Android compile / debug instrumentation APK assembly: success

The only red job in #970 was `history-management`, which failed before its test body at the emulator/file-push layer and is recorded as independent of P7.
