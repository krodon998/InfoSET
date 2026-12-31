# 软件 88 · 伴侣事件、连续阅读与消息交互

[本轮源文件差异](https://github.com/krodon998/InfoSET/commit/7b92dcc16f70e5cf888ac08fc9f4272384b1aecd) · [从 1218 起的累计差异](https://github.com/krodon998/InfoSET/compare/e288c8759186d2a15075c20ebc20401b28c4476d...7b92dcc16f70e5cf888ac08fc9f4272384b1aecd) · [逐项试玩](../maintenance/software-88.md)

## 软件 89 · 复核补丁

[补丁文件和逐行差异](https://github.com/krodon998/InfoSET/compare/9c8b22ebfcbf112e619bfe588cddd2b5cc69b2eb...bca27315656ded762e6d291d432693f46c211d9a) · [试玩 305–314](../maintenance/software-89.md)

- Room 仍为 61。打开时重装 27 个触发器并写入当前接收人。归档、移除、恢复与关联事件同步，助手写入的日程排除自身回声。批注按授权编号读回并检查回复对象。抽取详情可从历史版本还原，隐藏应用与日程标题会再核验权限。
- ConnectedToolCall 将当前工具和绑定关系限在调用上下文内。独立设置和撤销继续生效。图 18 要求的所有入口零弹窗尚未逐端核验。
- WakeSession 将日记和私库返回的失败消息计为失败。空闲整理在上批成功后移动进度，失败后从原批续跑。复核加载期间保留弹层，账本进度显示已完成的条数。
- 短 text 和 JSON 随默认代码折叠设置。日记同日吊牌保留独立点击与左右滑动，搜索按日记、日历或待办使用各自图标位置。
- 本轮独立环境通过 8 项折叠和压缩阈值测试、10 项收件箱测试、22 项记忆与唤醒测试、4 项日记手势和 2 项桌面 Compose 测试。Android 运行器、主题和玻璃层在桌面测试中使用替身。SQLite 以合成事件检查 27 个触发器。本轮与软件 88 的回归用例重叠，分别记录。设备、实库和线上模型仍待核验。

## 软件 88 · 一次生活动作怎样进入叙说

1. Room 61 以 59 到 60 的收件箱为基础，增加 interaction_ref、revision 和接收偏好。AppDatabaseFactory 打开库时安装 20 个 SQLite 触发器。发动态、评论、回复、提及、反应、拆信、共读、抽取及日程随原操作提交或回滚。状态沿用 SharedStateDAO 的事务。私密日记以加密页为准，DiaryStore 只投递申请编号与版本，重新打开时核对未解决申请。
2. 事件保存来源、稳定编号、当时的接收人、版本及状态。SharedStateRepository 根据当前绑定、可见性和偏好筛选。状态到期、原物删除或撤回会限制再次读取。正文在来源对象中按需取回。给同一条评论发送回复可把事件标为已处理，撤销对应回复会恢复为已确认。
3. PartnerState 按优先级选取，连续反应合并展示，保留各自编号。ChatRequestFactory 把转义后的数据放在当前发言之前，跳过持久记忆和前缀缓存。只对编排后仍完整出现的事件写送达批次。超出预算的部分等待下一轮。失败批次可重送，旧批次回执不能确认新批次。模型调用成功的回执仅表示已接收，实际动作单独记账。
4. 自主活动里的事件收件箱可查看待送达、已送达、已确认、已处理、已撤回。正常与摘要参与自动投递，静音可以手动查看，关闭会阻止相应工具查询。应用与类型同时设置时采用更严格的一项。事件本身不额外启动一次模型请求。
5. infoset_event_inbox 提供 list、read、ack、acted。通过 event_id、batch_id、cursor 读回。此刻按 post_id 和 interaction_id 继续操作，日记按 segmentId 核对访问，共读按 annotation_id 回复。抽取按原版本索引读取。引用失效时返回原因。日历详情另查任务访问能力。

## 对象写入与权限

此刻列表默认摘要，提供总数、游标、收藏状态与可用动作。通知支持查未读和标记已读。NowMutation 使用请求编号、版本检查及加密快照支持重试、查回执与撤销。新版本无法从空快照复原旧版已删除内容。正式任务和私密意图按稳定引用衔接，意图正文保持私密，短期交接单独管理。

已连接工具在目录和直接调用处使用同一执行设置。首次选定的伴侣默认直连，按当前助手保存，关闭后恢复逐项判定。提问仍需用户作答，写操作保持原有重试策略。自动唤醒还核对所选活动范围。客户端持有的凭据、设备权限和日记作者的逐篇分享独立生效。

## 章节的唯一数据源

ReadingTool 与 ReadingShelfActions 调用 ReadingRepository。写入时用 SourceMigrationStore 保存原文版本，ReadingDAO 在同一事务更新系列、章节和顺序，再读回原文。ReadingShelfPolicy 只对非空系列分组，单篇保留自己的身份。ReadingSearch 搜索当前书名、章名与原文。ReadingPages 和 ReadingBookPage 订阅同一份章节数据，ChapterNavigation 与 ChapterProgress 负责目录、接读和进度。共享已移除以原成员关系恢复，旧版批注仍按文档版本定位。

| 变更 | 源码与回归 |
|---|---|
| fix(共读): 章末直达下一章，退出正文回到同一本书的目录 | [6b4d78fc](https://github.com/krodon998/InfoSET/commit/6b4d78fc16614c9698c3ffbae3507a18f3ff402c) |
| fix(共读): 书架和搜索结果按系列合成书卡，书名可检索，正文命中直达原段 | [bcb182d2](https://github.com/krodon998/InfoSET/commit/bcb182d2a58dbc2f8eb34cf5a4d64f5ff6c28d4d) |
| fix(共读): 读回共享已移除清单，按章或整本恢复原书 | [17c526f0](https://github.com/krodon998/InfoSET/commit/17c526f08290563e83352b1198175aab5d7522a2) |
| fix(共读): 保留长章原文，按版本分段读回并核验保存内容 | [30eb6b7d](https://github.com/krodon998/InfoSET/commit/30eb6b7d57d58489738450b69d25451dd10a62b9) |
| fix(叙说): 自动压缩遵循窗口和助手手动长度，修复书架编译与星系整理回归 | [aeac3d44](https://github.com/krodon998/InfoSET/commit/aeac3d447da17b836d6583764948b4a7788f273a) |
| fix(日记): 按篇核对双方权限，验证一小时授权和收回后的实际可读性 | [a1560e09](https://github.com/krodon998/InfoSET/commit/a1560e09b4d329fd3cdde6f57a4b5cecf983cb63) |
| feat(待办): 私密意图按篇关联正式任务，统一显示子项进度与完成状态 | [2f731fde](https://github.com/krodon998/InfoSET/commit/2f731fdee92938adc6595bd596dce49f89658de4) |
| feat(待办): 完善私密意图的分页、触发筛选、去重、撤销与转任务 | [17b1f7f5](https://github.com/krodon998/InfoSET/commit/17b1f7f54d192dff0e32ae2cee517ec3c1f68ba3) |
| feat(上下文编排): 长按预设重命名、导出 Markdown 和删除 | [946035c3](https://github.com/krodon998/InfoSET/commit/946035c3cc317ac0f56e3e4d57adfcb2ada4f442) |
| feat(日记): 共享页移入回收站，按原编号和删除回执恢复 | [82083f9f](https://github.com/krodon998/InfoSET/commit/82083f9fa4d0a4e8b3a18a9ed26237ad412f6dd2) |
| feat(叙说): 原生流式交互界面、图形计算和消息内状态回传 | [ff857c12](https://github.com/krodon998/InfoSET/commit/ff857c1285795d1d7578c83a629666fe36a5c360) |
| feat(此刻): 向 Aire 送达伴侣心情与此刻更新，支持主动读取和成功回执 | [c8b25844](https://github.com/krodon998/InfoSET/commit/c8b25844150ddde5b7ffbc5b5dd251259b832f94) |
| feat(叙说): 多选导出直接复制整条正文或 PNG，独立控制思维与工具调用 | [bfcaeca3](https://github.com/krodon998/InfoSET/commit/bfcaeca3d69b050eebf2cd3a88768e9bdf10dd85) |
| fix(叙说): 长按高亮贴合气泡实际圆角与可见边界，恢复 Markdown 导出接口 | [56658c9d](https://github.com/krodon998/InfoSET/commit/56658c9dfb42b314b4e119219d599b62df19f8a4) |
| fix(叙说): 将备用模型加载图标移到两行状态文字旁 | [31f183fe](https://github.com/krodon998/InfoSET/commit/31f183fe7898759fce763f4380200a73031fb238) |
| fix(叙说): 长回复按自然段分到末尾，代码块不再带走正文底色 | [e0f3435b](https://github.com/krodon998/InfoSET/commit/e0f3435b7163ace8d94b22d87757246f9558c333) |
| 消息搜索长按多选、收藏左划操作、长文本默认折叠和译文原位切换，修复分泡回归测试 | [a436d12c](https://github.com/krodon998/InfoSET/commit/a436d12c12faad74bc38e729257cf2c97d526d40) |

## 叙说的生成式交互界面

UiCatalog 只常驻简短提示，通过 infoset_ui_guide 展开协议。UiProtocol 按完整 JSON 行读取正文内的 infoset-ui 代码块。单次最多 8 块，每块最多 96 个节点，容器深度最多 6 层。UiFormula、UiGraphics、InlineAnswer、UiElements、UiCharts 与 UiVectorView 在本地解释布局、公式、图表、绘画和受限 SVG。界面描述不能调用宿主工具、执行任意脚本、访问文件或联网。

UiHistory 用会话、分支节点、消息、内容片段、界面 ID 和结构签名定位状态。局部编辑只改本地变量。明确提交才把选定字段与回传标识发给模型，更新需匹配原对象。重新生成和历史分支按各自地址恢复。

参考 [Serai_intelligentUI](https://github.com/KKarsyline/Serai_intelligentUI/tree/c1d4fc98ac9f008f72574c0b34fbbec467836800) 的流式收件、程序表示、历史与呈现分工。该快照未见覆盖全库的许可，仅研究设计，未移植其 SwiftUI 或第三方实现。[A2UI](https://github.com/a2ui-project/a2ui/tree/e5b34f59902b75d491eb3a9221aefa97351d8ab4) 采用 Apache-2.0，参考 v0.9 的组件目录、数据绑定与客户端事件。InfoSET 使用自身消息协议和原生渲染器，无需额外网关。

## 软件 88 验证记录

独立 JVM 与宿主替身共 72 项通过，其中书架 30、消息内交互和模拟流 11、收件箱与工具授权 6、此刻 4、日记手势 3、记忆与自主活动 18。71 个变更 Kotlin 文件通过语法解析。SQLite 以 29 条合成事件覆盖 20 个触发器及实际 DAO 查询，包含事务回滚、撤回、跨助手隔离、分页和过期回执。

HouseholdReopenTest 使用唯一命名的临时数据库，写入两章后改稿、调序，关闭数据库再重开，检查书卡、正文、版本、搜索和排序，最后删除临时库。第二项用重新打开的数据库验证失败重送与回执。DiaryToolAccessTest 验证一小时分享、收回、撤回及相邻页隔离。两部原有连载使用测试样本验证，未改动用户作品。

Android 端编译、Room 代码生成、模拟器用例与签名由本次 Actions 分别报告。真机覆盖安装、当前设备里的作品和私密页、跨设备恢复、真实模型生成、后台调度与实际缓存计费待核验。
