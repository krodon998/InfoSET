# Claude Visual Pass · START HERE

**Current visual direction · 2026-12-15** — Read the [current rendering and motion guidance](../../软件/README.md#视觉执行规则) before these snapshots. It supersedes the old 3D information-gain test, per-page effect prohibitions, limits on motion layers and camera moves, first-view gate, duration cap and 24-hour cooldown. These historical references keep their original wording.

> Branch: `visual/claude-software-finish`
> Base: `feature/atlas-twist-diorama@d7fd088c8832ccc4d207b4b873064a0e48ae96d7`
> Source design snapshot: `krodon998/Aire-memory@5699dd204d666000d1853479863f4b585506617f`
> Purpose: temporary read-only product/design context for the Claude visual implementation pass.

## 1. This folder is a snapshot, not a second source of truth

Files `01`–`08` are copied from the private Aire-memory repository so the visual implementation pass can work with one InfoSET repository/token.

- Treat them as **read-only reference snapshots**.
- Do not edit them to change product rules.
- Product/data/permission decisions remain authoritative in the original Aire-memory source.
- The implementation branch may change UI code, visual state and presentation; it must not silently rewrite product meaning.

No private diary, relationship memory, credential, token, or unrelated personal material is included here.

## 2. Read in this order

1. `01-document-map-and-baseline.md`
2. `02-visual-intent.md`
3. `03-visual-design-language.md`
4. `04-converter-opening.md`
5. `05-product-information-architecture.md`
6. `06-feature-implementation-table.md`
7. `07-visual-design-atlas-a1.md`
8. `08-r1-r2-reference-index.md`

Then inspect current InfoSET source and PR #50 implementation before changing visuals.

## 3. Current assignment

The visual pass owns:

- opening scene presentation;
- Converter visual quality and its three interaction gestures;
- Infoset software-mode visual system;
- Compose UI, Canvas, WebGL/WebView presentation, 2.5D/3D, AGSL/shaders;
- materials, typography, layout, motion, object continuity and visual navigation;
- visual polishing of existing real functional Surfaces.

The visual pass **does not own** redesign of:

- database schema;
- Auth/OAuth;
- Private Vault permission model;
- Daddy capability model;
- backup/restore protocol;
- Context Composer;
- Memory Runtime;
- Tool authorization;
- Provider security;
- data ownership or backend architecture.

If a visual concept needs unavailable data, use an isolated clearly-labelled demo/mock visual source rather than rewriting the real data layer.

## 4. Opening: fixed rules

The opening is a manipulable 3D miniature environment containing the Aire-civilization object **Converter**: a white inverted square pyramid.

The object is roughly 23% of screen width at its default framing, with approximately one-third of screen width as the normal upper bound.

There are no three mode buttons.

- Tap the tip → InfoOS.
- Slide along an edge → Infoset software.
- Pull open a face with two fingers → Infoset-setting/game world.

### There is NO fixed representative/default scene

The opening supports multiple places and multiple weather states. **No single candidate scene is the canonical representative scene.**

Do not promote the mountain-stream corridor house, seaside villa, greenhouse, rooftop kitchen, or any other candidate into a required default unless a later explicit product decision does so.

Different places × weather may combine freely where supported. Each place may have its own lived-in objects, environmental motion, reflections and time-stop details.

The stable core is:

- the Converter;
- the three interaction gestures;
- the semantic continuity of the selected point/edge/face into the destination;
- the feeling that the changing departure places all lead back to the same InfoSET.

## 5. Software-entry continuity

Sliding an edge is not “play transition animation”.

The user-selected edge should remain conceptually the **same material/object** through the transition:

selected edge
→ material gathers under the finger
→ edge becomes a physical line
→ line gains width
→ twists into a blue/white two-sided ribbon
→ leaves the Converter
→ travels through the freezing scene
→ passes behind the star core
→ reappears in front
→ unfolds into the Infoset instrument language
→ longitude/latitude, orbit, vertical axis and four-point star form
→ ribbon descends
→ the same material resolves into the `此间` horizon.

The user should be able to understand what object went where.

## 6. Visual direction

The product may be visually rich. For this pass, prefer **having enough material to edit down later** rather than prematurely flattening every screen into conventional Material cards.

Still preserve visual rhythm:

- reading and long-form content can be quiet;
- Signature moments should be recognizably InfoSET;
- Spectacle should be rare and meaningful;
- each App/Surface should have its own physical metaphor;
- do not turn every page into planets/orbits;
- gold remains rare;
- red remains primarily for genuine human-decision states;
- Chinese text, actions and status information remain readable first.

Use the Atlas for upper-bound ideas and the visual-language document for current adopted judgment.

## 7. Delivery requirement

Before finishing the visual pass, create a detailed handoff such as:

`docs/CLAUDE-VISUAL-HANDOFF.md`

It should record:

- branch and final commit;
- files changed;
- design intent by major Surface;
- Signature/Spectacle animation state machines;
- interruption/back/re-entry behavior;
- Compose/Canvas/AGSL/WebGL techniques and key parameters;
- reduced-motion and low-performance fallbacks;
- performance observations;
- real data vs mock/demo state;
- backend/data/security work deliberately left for GPT/Aire;
- screenshots/recordings;
- known issues and verification steps.

Do not store credentials or tokens in source, docs, commits, logs, screenshots, or examples.
