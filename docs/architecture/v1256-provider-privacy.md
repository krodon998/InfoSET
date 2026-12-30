# 1256 · 官方直连文本请求：默认不保存响应

候选基线：1255 正式发行源码门控 `cc5051d9098afab33ea662fe40c90ee40b0d577d`。区分产品的本地历史、模型请求缓存、项目可检索的响应保存、安全监测日志四件事，不能把任何一个等同于端到端加密或零数据保留。

## 旧端审计

- `ResponseAPI.buildRequestBody` 已置 `store:false`，但随后 `mergeCustomBody` 可覆盖，普通 ChatGPT OAuth 也经同一构建器。
- `ChatCompletionsAPI.buildChatCompletionRequest` 原先未置 `store`，项目若配置默认保存，调用将受其影响。
- 叙说、秘书、标题/建议、原子提取、星系整理、后台事实任务、压缩均经 ProviderManager 和 RuntimeModelExecutor/ChatRequestFactory，最终使用上述具体文本序列化器；任务自己的自定义请求体在这些序列化器最终合并。此次不改变任务权限和路由。
- 专门的官方非生成缓存预热使用预留投影、`store:false`、隔离客户端；已有明确用户配置的后台待办审阅完成窗口在 DiscountWindowProtocol 中使用 `background:true,store:false`，它仍需服务端暂存以便轮询，独立路径不变。向量、语音和图像端点没有同一文本响应保存参数，不向它们硬塞不支持字段。
- 旧本机通用请求日志默认关闭但可显式开启；直接官方文本请求的普通请求/响应日志不能自动泄露正文（包括 SSE），区别单独用户明确启用的诊断捕获；不改变兼容提供商原有行为和私密 vault 的独立保护。

## 约束

仅实际 HTTPS `api.openai.com:443/v1/responses` 或 `/v1/chat/completions`，无额外 query/fragment/用户凭证 URL，才执行明确直连策略：
1. 在最终 JSON 合并后检查。如自定义 `store` 与布尔 false 冲突，明确报错、未发送，不悄然删除用户设置。
2. 无冲突即显式 `store:false`。Responses 原输入、工具、加密推理内容和缓存项并不因此改变。
3. 自定义非空 `conversation` / `previous_response_id` 或普通文本自定义后台保存请求明确失败，不破坏服务端续线而假装成功；用户可移除冲突，使用本地历史或独立已配置的后台功能。
4. 直连文本普通日志停止自动输出响应正文、流式正文、请求正文及通用请求捕获。保留既有用户明确启用、受限的逐次诊断；不是删除用户聊天历史，也不是更改其 API 账户或项目设置。
5. 兼容提供商不添加新字段，不保证第三方是否保存数据。改动不涉及账户、密钥、转发链或供应商侧日志权限。项目成员可见的用量、费用等其他数据不在本地控制范围。

## 依据与验收

官方数据控制：https://developers.openai.com/api/docs/guides/your-data ；响应状态：https://developers.openai.com/api/docs/guides/conversation-state 。Chat Completions 明确 false 可拒绝项目默认保存；Responses 默认保存可检索对象而 false 关闭标准保存。安全监测日志另有保留政策，专门后台完成窗口另有临时保留；不是 ZDR，不保证卖家、网关或其他第三方无法看到聊天。

本机/CI 合成验证包括准确 URL 匹配、完整数据合并后的 JSON、兼容网关原字段、非法状态冲突无发送、真实 Android ChatRequestFactory 两轮及实际文本传输、后台/压缩参数两次、流式续跑，所有 HTTP 请求在连接和 DNS 之前本机截获，零外部模型调用；实际平台后台日志及真机无法由合成测试验证。候选 CI 红绿需以 Actions 精确提交为准。

## 官 Key 默认成本设置（2026-12-30 用户追加）

依据官方完整价格 Markdown https://developers.openai.com/api/docs/pricing.md#text-tokens 的单独 Flex 表、https://developers.openai.com/api/docs/guides/flex-processing 和 https://developers.openai.com/api/docs/guides/prompt-caching 。支持的确切型号（5.6 Sol/Terra/Luna、6 Astra/Sol/Luna、6.1 Sol/Terra，含 gpt-5.6 官方别名）默认 Flex；保留已有显式标准/自动/自定义档位，6.2 Astra/Sol 和6.3 Astra 不支持 Flex，不发 Flex。标准价自动回退仍不存在。官方 key Responses 支持的明确型号默认请求缓存寿命12h，可在现有模型高级设置切至30m；自定义 TTL 与原有明确分段缓存策略保持优先。Chat Completions 不发12h，OAuth、兼容网关、未确认模型不新增默认 Flex/TTL。不会额外启动自动保活。缓存寿命为服务目标，不是永久保证或删除期限。

官方已明确价格的直连现代型号按2026-12-30发布标准单价为默认估算，保留用户自己的定价；5.6 Sol促销到期后恢复标准价。5.6 Luna短上下文Flex input 0.10、output 0.60、read 0.01、30m write 0.125、12h write 0.25 USD/每百万Token；每请求分别用实际返回的service_tier与缓存读/写计数结算估算；未返回完整计数或未知档位不猜零、不把订阅当官Key；未知写TTL拆分仍标既有保守上界，不称账单。具体配置页面选中状态由 Android 实际生产控件测试与截图验证。

### 追加：真实旧版 Flex 错误诊断
旧 1255 将任意非取消 Flex 失败包成同一错误，HttpException 丢失 HTTP 状态；无法从旧诊断确定根因。官方直连新错误仅保留数字 HTTP 状态、严格白名单 error.code 和本地简短说明，拒绝回显上游正文或任意 code。非流式与流式均使用同一错误类型，Flex 包装保留状态；不自动转标准价。新增模拟 400/401/403/404/429/503，429 rate_limit_exceeded，其余任意隐私代码，覆盖两条官方 Key 路径的 Flex 和标准档、订阅路径及 generate/stream，60 次本地失败请求，无回退/重复。测试不能证明实际供应商故障原因，仍须根据用户已有故障回执判定。


### 独立审计合入：Sol MAX 与流内安全回执

6.3a 独立提交 d7be21e111a6c647d865ff6264239b31a2d54c2f 和 230eb02d6a41b553c54406455e37149af837794c 经核对：官方 Responses 在 reasoning 非 none（Sol省略effort默认medium）时可能拒绝 temperature/top_p，甚至显式 top_p=1；仅移除继承的默认助手采样参数，显式custom body仍保留，MAX、函数工具、服务档、上下文本身不动。参见[官方 Responses API reference](https://developers.openai.com/api/reference/resources/responses/methods/create)及[GPT-5.6 Sol模型](https://developers.openai.com/api/docs/models/gpt-5.6-sol)。
HTTP 200可收到 `response.failed`、`error`，也可非流正常transport但status=failed；安全回执保留准确event/限定code/已知短字段param（如input[401].encrypted_content），不把字段下标401误判成HTTP认证错误，不回显供应商正文，不生成空成功回复/虚构HTTP状态。新增两个JVM suite与生产Android实际local wire六个失败调用（Flex、Standard，对应HTTP200 stream/nonstream），且验证MAX/web_search、store:false/12h及不兼容继承采样字段不存在。无额外付费请求。
缓存现行代码：无任何directive→默认TTL不强制explicit；有明确NO_BREAKPOINT或按现有规则无可用边界→explicit零断点是既有用户配置的有意无写入。保留，不强制新增边界/重复付费。不将本次源码缺陷推断为全部实机故障根因；需实际合法安全回执确认。

