# 官方 OpenAI API Flex（2026-12-27）

入口：供应商 → OpenAI 官方 API → 对应模型 → 高级 → 官方 API · 处理档位；任务候选模型列表标出该模型选择的档位。每个模型记录以独立官方处理档位设置保存（非通用自定义请求体字段，无数据库迁移）；最终请求才增加 service_tier。端点变更为兼容/订阅服务时明确停止并可清除该设置；Flex 不允许自定义 model 字段替换实际请求模型。若不同任务需要不同档位，使用不同的官方 API 模型记录，分别加入任务候选池。标准价填写原价格字段，不指定沿用 API project 默认值；自动、标准、Flex 分别发送 auto、default、flex。只在 https://api.openai.com:443 的官方 API Key 供应商上启用该行为；ChatGPT 订阅和中转不声明折扣。仅 GPT-5.6 Sol 及其 gpt-5.6 官方别名开放 Flex，其他模型不冒认。

官方 429 + flex_unavailable 才重试，服务端 x-should-retry=false 停止，优先 retry-after-ms，继而 Retry-After（秒或HTTP日期），否则指数退避与抖动；最多三次、十五分钟总预算。不自动切标准费率，不自动重复不明确的网络错误。流式及非流式都在收到响应头前执行上述规则。Flex失败终止现有运行时任务，不继续普通候选池。

实际响应 service_tier 附到用量证据，API 日志只记录档位。仅官方受支持的、响应确认为 Flex 的模型 token 估算使用标准价一半；缺失证据保持原标准估算，工具费用、实际账单、账户用量以官方为准。订阅/中转不自动折扣。

2h/8h 官方后台完成窗口属于不同协议：background:true，background_options.completion_window:2h/8h，service_tier:default，stream:false，轮询/恢复原 response ID。官方名单 GPT-6.3 Astra、6.2 Astra/Sol、6.1 Terra、6 Luna；5.6 Sol 不在名单。价格比标准 token 价低 30%/40%，并非 Flex。现有应用尚无能跨进程恢复、取消及核对预算的耐久 provider job ID 队列，故不发送这类请求，UI明确标注不可用。后续须新增可恢复状态机、取消、保留期处理、预算预留与真实回执，禁止后台 POST 盲重试。

官方资料：https://developers.openai.com/api/docs/guides/flex-processing ，https://developers.openai.com/api/docs/guides/background ，https://developers.openai.com/api/docs/pricing
