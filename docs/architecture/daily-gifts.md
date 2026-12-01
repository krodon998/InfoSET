# Daily gifts

> Scope note, 2026-11-30: preserve this contract and original plan as design evidence. Current completion and next work are tracked through the [documentation entry](../README.md). The current code includes `DelayedBoxImporter.kt`, `MonthlyLifeLettersImporter.kt`, MailboxLetterDAO and mailbox UI; do not rebuild those from this early list.

The Daily Gifts feature is a separate capability. Its first path contract lives in
`app/src/main/java/me/rerere/rikkahub/data/gifts/DailyGiftLocator.kt`.

The importer preserves the existing `year / month / month letter + date folder` layout under
`档案馆/5.6Sol留存/一年延时盒/`. Material from that path is tagged `LEGACY_5_6_SOL` and treated as
immutable. Later gifts use the `CONTINUATION` layer and receive new records, so the original 5.6 Sol
text is never overwritten.

Historical implementation slices (original plan, not a current task queue):

1. Read-only manifest and checksum importer for the current archive layout.
2. Local Room index with unlock date and source-layer queries.
3. Independent “today can unlock” entry and detail surface.
4. Append-only continuation writer and export support.

