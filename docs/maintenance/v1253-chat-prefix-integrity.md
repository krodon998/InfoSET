# Chat request prefix integrity (pre-migration)
 
Baseline: signed release v1252. This branch changes request projection only; no
existing memory file is removed or rewritten.

- Legacy profile/preferences are optional memory evidence. They follow the
  selected legacy-segment switch, the recall budget and their respective
  context slots. Native explicit style settings and core identity remain
  independent. The bounded complete-paragraph excerpt is derived locally; a
  skipped large block stays in its original file.
- Revocation or changed recall settings invalidate an already captured
  standing/retrieved selection and an approval-continuation projection.
  A fresh turn computes a new selection. No permission is extended for cache.
- Local tool parts now record the provider dispatch batch. Parallel calls keep
  one batch, but consecutive provider responses cannot be merged into a single
  earlier batch when replayed. Legacy unmarked history retains its prior
  representation rather than guessing chronology.
- The unedited default Runtime State slot keeps current provider/model/segment
  facts and generic UI guidance before recent conversation history. Current
  time, request-specific guidance, pending events and live shared state still
  follow the live turn. Explicit runtime placement, anchors or cache override
  are never silently changed. Live time is not made into a stale snapshot. The
  default no-time/no-memory case can append previous messages unchanged; time
  enabled, actual evidence changes, checkpoint, route/account/model changes and
  changing authorization may still legitimately shorten the common prefix.
- Current RikkaHub upstream (audited commit
  [94a1c7f2](https://github.com/rikkahub/rikkahub/tree/94a1c7f2e6b99ed03b3127b3f95956f9409e10ba)):
  [ChatRequestFactory](https://github.com/rikkahub/rikkahub/blob/94a1c7f2e6b99ed03b3127b3f95956f9409e10ba/app/src/main/java/me/rerere/rikkahub/data/ai/ChatRequestFactory.kt)
  constructs a leading system prompt and then raw history; its enabled legacy
  memory is included in that system prompt. It does not have InfoSET's
  independent recall switches and slot policies. Its
  [TimeReminderTransformer](https://github.com/rikkahub/rikkahub/blob/94a1c7f2e6b99ed03b3127b3f95956f9409e10ba/app/src/main/java/me/rerere/rikkahub/data/ai/transformers/TimeReminderTransformer.kt)
  derives interval reminders from persisted message timestamps, while InfoSET
  promises actual current request time. Replacing that current time with an old
  timestamp would violate freshness, so the changing time remains at the tail.
  Historical timestamp injection was not added without integrating its budget
  and synthetic-history boundaries. Upstream
  [ProviderMessageUtils](https://github.com/rikkahub/rikkahub/blob/94a1c7f2e6b99ed03b3127b3f95956f9409e10ba/ai/src/main/java/me/rerere/ai/provider/providers/ProviderMessageUtils.kt)
  also groups consecutive executed tools without dispatch markers.

## Verification

The isolated JVM checks exercise real provider serializers, tool grouping,
authorization and intercepted final HTTP payloads. The disposable emulator
journey uses real Room data, SettingsStore, ChatRequestFactory, AgentLoop, local
tool execution, all three production provider transports (DeepSeek Chat
Completions, OpenAI Responses, ChatGPT account Responses), and persisted
UsageRecorder observations. It uses about 41K characters of actual historical
conversation, a 14K estimated-token legacy preference file, sequential and
parallel tools, repeated turns, disabled/enabled/mid-turn revoked recall,
time-on/time-off and user-moved runtime slot. Test output records final-wire
common/previous/current character counts and first-difference type.

Every test dispatch is intercepted locally and external DNS is disabled. Any
token receipt is synthetic; no cache hit or price is inferred from local
prefix similarity. Subscription cache duration remains provider-confirmation
dependent; no unsupported 12-hour option is added to that route.
