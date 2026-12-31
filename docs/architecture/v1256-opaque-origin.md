# Responses 跨账号不透明项目隔离（独立候选）

实机旧版请求失败的实际已知原因是新Key缺 api.responses.write 出站权限（独立 RikkaHub 同Key全新短上下文复现）。本文件记录独立代码缺陷，不将它归作该次失败根因。

1255 的原始 ResponsesAPI 对任何历史 reasoning 的 id/encrypted_content 及 raw server_tool item 仅按协议回放，不确认凭据；OAuth 与 API Key 和兼容网关共有同一协议。依据 [OpenAI reasoning](https://developers.openai.com/api/docs/guides/reasoning) 和 [官方错误说明](https://developers.openai.com/api/docs/guides/error-codes)，stateless 同账户需保留原始加密推理，不可混发不同凭据。官方同5.6模型家族兼容，服务端自行执行跨家族/降级/前缀/安全标识限制，不人为绕过。

生产 dispatch 给实际选中的Key、路由、provider配置、组织/项目范围建立不可逆域隔离本地 scope；OAuth使用当前实际已刷新账户标识，非稳定账户不猜。scope不进入请求、日志或诊断字段。未知历史原件/跨scope原件仍在本地消息中，只不向另一个服务端重放不透明字段；助手正文、用户内容、本地function调用/输出保留。同scope tier切换和同5.6家族同账户正常重放；OAuth刷新若实际账户变更不复用旧请求。旧签名/历史存储不清理，不重复付费。

Android合成真实生产路径：订阅→Sol 标准→Flex→同凭据Luna→Sol 标准→订阅同账户→新账户→新Key，同主时间线及序列化后原件继续保留。不调用外部API。单位测试包含原始 server calls、未知legacy、正文和本地工具回放。

独立安全债：既有 KeyRoulette LRU 文件将原始 key 作为 map key（源码核查，未读取任何真实文件/凭据）；建议后续迁移为不可逆标识并彻查导出/备份范围，不扩大本轮。
