# C3 — gpt-5.6-sol Responses 12h 缓存追踪

**日期**：2026-12-31  
**作者**：克（Claude Opus 5.5）  
**状态**：调查完成，C3 修复已在本分支实施（`ecb376be`）  
**关联**：PR #110（C1/C2，独立进行中，未合，非本文范围）

---

## 结论（一句话）

gpt-5.6-sol 通过了 `supportsOfficialCacheLifetime()` 白名单、`forOfficialProcessing` 也注入了 `{ttl: "12h"}`，但因 `ContextProviderAdapter.optedIn = false`（标准聊天所有内置 slot 均为 FOLLOW_PROVIDER），显式缓存的指令打标路径被完全短路，`responseExplicitCachePlan` 无标记直接返回 null，最终发出的请求无 `mode: "explicit"`、无任何 `prompt_cache_breakpoint`，OpenAI 服务端使用隐式 30m 缓存。

---

## 完整调用顺序

```
ChatRequestFactory.buildParams()
  └─ ContextComposer.compile()         → 所有 layer/slot，全部 cachePolicy=FOLLOW_PROVIDER
  └─ ContextProviderAdapter.project()
       ├─ officialResponses = true      (OpenAI + useResponseApi + api.openai.com/v1 + /responses)
       ├─ [门控 1] optedIn = false     ← 无 CACHEABLE/TTL_30M/TTL_12H 条目，无显式 NO_CACHE 条目
       └─ mark() → 提前返回 part 不变   ← 所有 UIMessagePart.Text.promptCacheDirective = null

OpenAIProvider.streamText/generateText(params)
  └─ params.forOfficialProcessing(providerSetting)
       ├─ sameModel=true, useResponseApi=true, supportsOfficialCacheLifetime("gpt-5.6-sol")=true
       ├─ requestOptions=null → explicit=null → 条件成立
       └─ 注入 CustomBody("prompt_cache_options", {"ttl": "12h"}) → effective.customBody

ResponseAPI.toResponsesEndpoint(params)
  └─ explicitPromptCacheSupported = ("https://api.openai.com/v1" && "/responses") = true

ResponseAPI.buildRequestBody(capabilities, messages, params, stream=true, explicitPromptCacheSupported=true)
  ├─ explicitSupported = true && supportsExplicitResponseCache("gpt-5.6-sol") = true
  ├─ cache = responseExplicitCachePlan(messages, params, explicitSupported=true)
  │    └─ [门控 2] guard: messages.none { m -> m.parts.any { it is Text && it.promptCacheDirective != null } }
  │         → 所有 part.promptCacheDirective=null → 返回 null ← GATE
  ├─ wireCache = null
  ├─ officialLeadingDeveloper = true && supportsLeadingDeveloperCache("gpt-5.6-sol") = false
  │    → system → instructions 字段（非 input developer block，无 breakpoint 位置）
  ├─ buildMessages: addUserItems(message, cache=null)
  │    → addContentItem(role, parts, cache=null)
  │    → 单文本快捷路径 put("content", text)（非 content 数组，breakpoint 只能附在数组元素上）
  ├─ mergeCustomBody 过滤：(cache!=null || !explicitSupported) = (false||false) = false
  │    → prompt_cache_options {ttl:"12h"} 通过，进入 wire JSON
  └─ cache==null → 末尾不追加 cache.options（即不会有 mode:"explicit"）

HTTP POST https://api.openai.com/v1/responses
  → wire body（见下节）

PromptCacheKeepAliveProjection.fromFreshRequest()
  └─ options["mode"] != "explicit" → 返回 null → keep-alive 计划器不激活
```

---

## 实际发出的 wire JSON 形状

```json
{
  "model": "gpt-5.6-sol",
  "stream": true,
  "store": false,
  "service_tier": "flex",
  "instructions": "<合并后的系统提示词>",
  "input": [
    { "role": "user", "content": "第一轮消息" },
    { "role": "assistant", "content": "..." },
    { "role": "user", "content": "当前消息" }
  ],
  "prompt_cache_options": { "ttl": "12h" }
}
```

**关键缺失**：
- `prompt_cache_options` 中无 `"mode": "explicit"` → OpenAI 视为隐式缓存提示
- input 数组中无任何 `"prompt_cache_breakpoint"` 对象
- system 文本在 `instructions` 顶层字段，而非 input developer block → 即便有 mode:explicit 也无法放置 breakpoint

---

## 期望的 12h 显式缓存请求形状（对照）

```json
{
  "model": "gpt-5.6-sol",
  "stream": true,
  "store": false,
  "service_tier": "flex",
  "input": [
    {
      "role": "developer",
      "content": [
        {
          "type": "input_text",
          "text": "<系统提示词>",
          "prompt_cache_breakpoint": { "mode": "explicit", "ttl": "12h" }
        }
      ]
    },
    { "role": "user", "content": [{ "type": "input_text", "text": "第一轮消息" }] },
    { "role": "assistant", "content": "..." },
    { "role": "user", "content": [{ "type": "input_text", "text": "当前消息" }] }
  ],
  "prompt_cache_options": { "mode": "explicit", "ttl": "12h" }
}
```

---

## 根因定位（文件:行）

| 层级 | 文件 | 行号 | 机制 |
|------|------|------|------|
| 门控 1 | `app/.../ContextProviderAdapter.kt` | 145–148 | `optedIn` 计算：FOLLOW_PROVIDER 条目全部排除 |
| 门控 1 | `app/.../ContextProviderAdapter.kt` | 164–165 | `mark()` 在 `!optedIn` 时立即返回原始 part |
| 门控 2 | `ai/.../ExplicitResponseCache.kt` | 85 | `responseExplicitCachePlan` 无标记时返回 null |
| TTL 注入 | `ai/.../OfficialOpenAIProcessing.kt` | 133–143 | `forOfficialProcessing` 注入 `{ttl:"12h"}`，但无 mode |
| 过滤逻辑 | `ai/.../ResponseAPI.kt` | 496–498 | cache=null+explicitSupported=true → ttl 通过但无 mode |
| keep-alive | `ai/.../PromptCacheKeepAliveProjection.kt` | 44 | 要求 `mode=="explicit"` → null 返回，计划器不激活 |

---

## 为什么是 30m

1. `prompt_cache_options: {ttl: "12h"}` 缺 `mode: "explicit"` → OpenAI 将其视为隐式缓存的 TTL 提示，实际行为由服务端决定（隐式缓存默认 30m）
2. 无 `prompt_cache_breakpoint` 标记 → 无显式缓存条目写入，不存在 12h 寿命的前缀
3. `forOfficialProcessing` 的白名单注入正确，但它只能影响 `prompt_cache_options` 顶层字段，无法触发 breakpoint 标记（后者需要 `ContextProviderAdapter.optedIn=true` 才能运行）

---

## C3 修复方案（已在本分支实施）

**核心改动**：让 `optedIn` 在官方 Responses 路由 + 支持 cacheLifetime 的模型上自动为 true。最终实现同时要求 `supportsExplicitResponseCache(modelId)` 与 `supportsOfficialCacheLifetimeModelId(modelId)`，`explicitCacheModelId=null` 时短路（见 `ContextProviderAdapter.kt`）。

**候选方案 A（推荐）**：在 ContextProviderAdapter.optedIn 末尾加短路条件：
```kotlin
val optedIn = officialResponses &&
    explicitCacheModelId?.let(::supportsOfficialCacheLifetime) == true ||
    selected.any { item -> /* 原有条件 */ }
```

**候选方案 B**：在 `ContextSlots.defaultContextSlots()` 的 `coreIdentity` / `userProfile` 等稳定 slot 上对官方 Responses 模型设置 `cachePolicy = TTL_12H`，使这些 slot 天然 opted-in。

**修复后需同步验证的点**：

1. `officialLeadingDeveloper`（gpt-5.6-sol `supportsLeadingDeveloperCache=false`）→ system 文本进入 input developer block（wireCache!=null 时已有此路径，见 ResponseAPI:413–421），不再写入 `instructions` 字段
2. `addContentItem(role, parts, cache)` 中 cache 非 null → 已核对 ResponseAPI:757 现为 `parts.isOnlyTextPart() && (cache == null || role != USER)`，USER 且有 cache 时已走 content 数组，无需改动
3. `shortSeen` 下移风险：stable runtimeState block → `INHERIT_REQUEST_TTL` → `defaultTtl=="12h"` → 不触发 `shortSeen`，不影响后续历史 breakpoint 的 TTL
4. keep-alive 计划器：只支持 30m breakpoint（`PromptCacheKeepAliveProjection:44`）→ 12h 场景 keep-alive 无需激活（12h 寿命本身足够），确认无误后无需改动
5. `promptCacheAuthorizationVersion` 路径（`ChatRequestFactory:1572`）：tools 非空时为 null → Flex 请求通常无 user tools，可激活；验证标准聊天场景是否能生成非空版本

---

## 验收标准（C3）

1. 官方 Responses gpt-5.6-sol 请求中出现 `prompt_cache_options: {mode: "explicit", ttl: "12h"}`
2. developer block（系统提示词）最后一条 input_text 携带 `prompt_cache_breakpoint: {mode: "explicit", ttl: "12h"}`
3. 历史对话 breakpoint 位置与 C1 修复（breakpoint C）语义一致，不冲突
4. gpt-5.6-sol 以外的模型（gpt-4o 等不在白名单）不受影响
5. 新增单元测试：`responseExplicitCachePlan` 对 gpt-5.6-sol + optedIn=true 场景产生非 null plan
