# 1257-rc.1 · 旧家缓存与记忆处理完善

从1256原包名 com.infoset.app／ARM64 原签名覆盖升级，先保备份，不卸载、不清理原主线、原始记忆或信件。按隐22:28最后裁决，本版仅缓存和记忆处理；回跳及压缩落位动效仍在独立分支，本版不宣称该旧问题已经修复。真实服务端缓存及语义质量以正常使用为准，不需要主动反复收费试验。

| 编号 | 功能反馈 | 实际试玩 |
| --- | --- | --- |
| 622 | 官 Key 缓存时长正确继承 | 1256真机 gpt-5.6-sol/MAX/Flex 命中7216/9256（78%）但实际明确30m。普通可缓存/跟随供应商继承模型或请求实际时长；明示30m、12h、禁止缓存优先，按真实缓存写入回执计费，不伪称同读数即已写12h。 |
| 623 | 滚动缓存断点及诊断 | 固定前缀和最近可复用历史端点共同存在，不因新消息替换掉已有可匹配位置；仅经过授权、完整成功的历史文本工具结果可过渡到后续允许的用户端点。保护私密/失败/未完成/未知及动态边界，分开正文与显式断点HMAC诊断，不保存正文、不过权、不自动保活；实际命中增长待正常使用。 |
| 624 | 漂流归类使用真实模型容量 | 80颗仅确认5、4096触顶的旧失败；不再把估计4096/8192或固定小页当传输额度，只使用真实模型能力、用户明示任务预算和上下文物理上限，未知元数据让服务商决定默认；用户费用限制和已有内容不改。 |
| 625 | 漂流自适应和继续处理 | 只有明示长度截断且真实用量回执时减小未派发剩余批，一直处理至实际能成功或单颗仍截断停；失败原回执、已成功归类、明确保留与未确认各自记录。不重复支付相同未知失败，不绕过拒绝。 |
| 626 | 每日做梦纳入漂流星 | 沿用已有夜梦授权及任务流程，新/变化/未确认漂流进入实际分类阶段，依实际结果更新账本，再继续既有复核、决策、做梦；已明确保留或归类不重复请求，原始材料不删。 |
| 627 | 做梦断点、暂停和进程恢复 | 冻结工作集合与证据版本、真实每页完成回执及任务ID；暂停继续只续剩余、确切孤儿仍需预算与恢复边界、未知计费不重放，不误清理正常在途任务。其余原子提取、星系复核、账本和决策语义保持。 |

## 独立候选

- [官方缓存/工具历史候选](https://github.com/krodon998/InfoSET/commit/0f28bddb6193921bb88514e864e8d20483e759fe)；[时长与滚动依据](../maintenance/software-1257-cache-lifetime.md)
- [漂流容量与自适应候选](https://github.com/krodon998/InfoSET/commit/ff400e5217b1e7b81e4aa97928f5e21443200756)；[容量依据](../maintenance/software-1257-drift-capacity.md)
- [夜梦漂流候选](https://github.com/krodon998/InfoSET/commit/fc68fb63f930d79018520c3b800f5c0e8ca41a1e)；[夜梦进度](../maintenance/software-1257-nightly-drift.md)

无真实隐私数据、无外部付费模型、未自动迁移。用户明确只需正常使用以确认服务实际回执，不要求刷测试请求。

## 正式签发证据（2026-12-31 02:08:33 北京）

- 源码 S `fe9a5d86885d8b653d3a8f85c47eaf457c3ff5ab`；[精确18工作流](https://github.com/krodon998/InfoSET/commit/fe9a5d86885d8b653d3a8f85c47eaf457c3ff5ab/checks)全部绿。R `8a980b06ff6c8b0c2264212a046f3f0fd5206bb4` 门槛唯一变更两行；[实际签发#52796084976](https://github.com/krodon998/InfoSET/actions/runs/52796084976) 第二次同R六作业全绿。无跳过产品测试，无真实付费模型。
- [Release 1257](https://github.com/krodon998/InfoSET/releases/tag/v0.1.0-preview.1257-rc.1) ID 504330464，ARM64 com.infoset.app versionCode899174460，APK 28746380 bytes、SHA256 `8edbda64d5b887be3b1a36ef941334086249f872079a5792dcdb3e7901839401`。独立回下载三资产一致，Android apksig v2 verified 原证书 `41c52a187f055ef3bb60009e3ecd9708c12aa5eb318355c1bf80c03249489774`。
- [隐私/历史工具](https://github.com/krodon998/InfoSET/actions/runs/52785808430)、[80/323漂流与原子工厂](https://github.com/krodon998/InfoSET/actions/runs/52785808477)、[每日做梦](https://github.com/krodon998/InfoSET/actions/runs/52785808413)、[自然全会话](https://github.com/krodon998/InfoSET/actions/runs/52785808400)、[整库5448](https://github.com/krodon998/InfoSET/actions/runs/52785808412)均实际成功，合成数据。323夜梦保留与真实归类、暂停续跑和下一夜不重复POST，80无人工cap、323单颗真实长度停止及手动继续全覆盖。独立实际历史工具三轮条件端点增长及未完成保护通过。服务端真实缓存与语义质量仍须正常使用，vivo尚未核验覆盖安装。
- [实际下载](https://github.com/krodon998/InfoSET/releases/download/v0.1.0-preview.1257-rc.1/InfoSET-0.1.0-preview.1257-rc.1-arm64-v8a.apk)。签发后只同步本文记录，原发布tag与R不改；后续独立UI合并包含本文即可。
