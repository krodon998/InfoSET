# 1256 请求级缓存诊断（独立候选，非发行）

基线 old-house 1255 R cc5051d9098afab33ea662fe40c90ee40b0d577d。2026-12-30 用户真机两次完成请求为同一 gpt-6.3-astra、ChatGPT 登录官方 Responses、MAX、订阅计费，输入 76,242 / 77,439 token，缓存 read/write 皆明确 0；原诊断共同字符达到 78,518 比较上限，不能证明整段相同。供应商回执两次报告 68 个 prefix_mismatch reasoning 移除；仅属真实响应证据，未证明是同一批 ID 或单一原因。不要依数值删除历史、加大回忆权限、冻结现时信息或擅自重放收费请求。

## 请求诊断和复制

- 独立源码 [7a0ebf1d](https://github.com/krodon998/InfoSET/commit/7a0ebf1d4e07f24bb14391e4ac3e614f3ad132dc)，严格 [CI 52729988321](https://github.com/krodon998/InfoSET/actions/runs/52729988321) 全绿。最终真实 Android 合成运行：DeepSeek 14 + 官方 API 14 + 订阅 18 = 46 既有回归，另各 4 次实际 Runtime 逐次请求、共 12 次；两次 instrumentation 均 OK(1 test)，crashes.txt 空，no-time 完整前缀追加 53633/53629/53631 chars。证据 ZIP 18233096202，下载 SHA256 dd0a7be5fe68e6d506bb0247f3ea2f3644a523b4687e60f54115349c03f3148a，真实合成 Compose 界面 request-copy.png SHA256 d8480711070a9c6b53fdadc84b8b0237ca8a60aacc0c4d6f7296d136bd282d1d。
- 展开逐次调用：普通复制诊断不包括聊天正文、认证或原始 response ID；完整有序的逐项 HMAC 比较可以越过原有字符采样上限（有明确项目数/字节边界）。真实供应商 input_transformations 仅报告确定匹配和重复 reasoning 项数、位置，未报告不是 0；不依据此自动剪枝。
- 明确启用临时请求采集才会有“复制实际请求”，同一会话最近 6 个已发送/接受且核对一致的请求，内存最多 30 分钟、每项 2 MiB，不存历史；停止、会话切换或超时清空。复制前提醒含私人上下文，剪贴板敏感标记；认证头/URL 不复制，Json 密钥字段、可识别 token/ID/encrypted_content 等脱敏；无脱敏保持真实已发送原字节，有脱敏按原有序结构输出，明确不是重新构造的所谓请求；仍需用户自行检查私人正文，不自动外传。历史未采集、过期、private vault、无界/改写/非 JSON 不支持复制。严禁为了诊断重复付费请求。

## 官方 API key 6.2+ 真实传输缺口

- [OpenAI Prompt Caching](https://developers.openai.com/api/docs/guides/prompt-caching) 明确 6.2 起顶层 instructions 在 input 后并每次 uncached。官方 key Responses 原源代码普通调用仍使用顶层 instructions。订阅已使用 leading developer，此机制不能解释当前订阅 zero；旧 5.6 Luna 也不适用此版本变化。不能假定 12h 可解决 0，未知供应商参数不上线。
- 开源对照：[OpenCode #64542](https://github.com/anomalyco/opencode/pull/64542) / [#64544](https://github.com/anomalyco/opencode/pull/64544) 实际源码把原系统提示改为 leading developer，开发者报告了近全缓存的测试；不是 InfoSET 真机证明。InfoSET 仅官方确切 endpoint 和确认 6.2+ 型号、未自定义 transcript 时调整相同系统文本的 wire 投影，不升权、不移动普通 user/tool、无额外请求；旧型号、兼容网关、自定义 instructions 等保持原语义。适配器展示与 wire 同步。
- 独立源码 [382069f4](https://github.com/krodon998/InfoSET/commit/382069f43ef09ada5c6420ab0595fb2153063bdc)，严格 [CI 52728568218](https://github.com/krodon998/InfoSET/actions/runs/52728568218) 全绿；ZIP 18232955109 SHA256 7e480311e674ce86b17987470b9eac4fb1d47a59cfcec9a4a1e6d23e9c534ffa，13 份测试 XML 150 项 0 failures/errors/skips。路径/版本/自定义消息保持和实际角色顺序有回归。
- 双父整合源码 651b6d9465080b9723ad69844ee56fb1da623eca，两个候选唯一共同文件 ResponseAPI.kt 保留真实采集、回执与 leading developer projection；仅为候选，不等于已发行、最终集成绿、或 provider cache 修复完毕。

## 未证实及下一步

[Reasoning item removal](https://developers.openai.com/api/docs/guides/reasoning#reasoning-item-removal-across-requests) 是服务端前缀变化后可见的行为，[phase](https://developers.openai.com/api/docs/guides/reasoning#phase-parameter) 官方要求完整 round trip；本地旧 serializer 重新构造输出项可能丢 phase/status/id，须根据用户主动采集的两个请求比对进一步验证，不直接归因为 68 个移除，也不猜旧 phase 或改写历史。没有真实服务器缓存命中、账单和新真机证据，不承诺命中率。用户收到最终 APK 后可自然聊天时自主选择临时采集，先给安全诊断，确有需要才在确认私人内容后交两次实际请求，不为测试花钱。
