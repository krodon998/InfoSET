# 1259-rc.1 · 旧家记忆整理与待审

从1258原签名覆盖升级，不卸载、不清数据。此轮集中修改实际全量整理、长任务、漂流、待审、后台用量和排版。真实用户库比例、真实DeepSeek命中率、在线服务可用性、真机手感均未证明。所有外部付费请求为0。

| 编号 | 功能 | 实际验收 |
| --- | --- | --- |
| 634 | 全量星系整理 | 完整范围包含有效冷却、沉睡原子，保留权限、无原话等明确例外，统计实际核对数、前后Room活跃数量；有证据的合并、精简、改错、移除，积极目标剩余≤30%，不硬删独立事实凑数。 |
| 635 | 长任务逐段连续 | 已验证的短语义摘要源版本绑定、后续批次继续，原来源变更撤权即剔除；等义稳定事实新增证据、保原ID，不重复建星。 |
| 636 | 星系归属 | 已归类原子不被维护变回漂流；原生归类把真实新漂流星放进明确星系，保固定权限、原始证据及事务回执。 |
| 637 | 批次与续跑 | 可信长度截断单调拆批到底，拒绝、未知、空输出不盲重发，已成功保留；继续确有重收费可能才简明确认。 |
| 638 | 待审 | 实际选中后提交、保留、单颗垃圾桶移除；不相交的已核旧页可在当前请求状态不确定时处理，不重发；冲突禁止，授权新证明再开放，暂态不误清选中。 |
| 639 | 产品布局 | 星系列表名称/计数与长状态分行，普通/窄大字体，紧凑待审主内容区、底部固定图标、暂停继续、详情按需。 |
| 640 | 后台记忆用量 | 分开后台各阶段、实际read/write/未知回执、脱敏前缀比较，不宣称缓存已提高。 |
| 641 | 既有链路回归 | 原子提取、星系、账本、决策、做梦、召回与聊天现有回归合并执行，安装与真实库待验。 |

独立测试已见混合16→13有效核对、2合并1改写1真错删除1新归类、0误删0剩余漂流；合成100→20，80真实合并、100来源保留、10独立事实原样；40颗实际逐步拆39次可信截断，全核对，无真实付费调用。此为合成模型回传测试，不等同用户库有同样重复率。最终以整合源码真实全套检查为准。

## Final verified release (2026-12-31 09:53 CST)

- Exact source S 5486d429aed08971a78db80836179773d3dc0d04 with all 23 integration runs green. Signed R f1d6b761cd94821971d4c3844b5062d8e510da5e, gate-only parent S. Original release run [52869688414](https://github.com/krodon998/InfoSET/actions/runs/52869688414): all four checks and sign green. Its publish step failed before tag creation due to stale baseline and checklist assertions (old R1257 and 628–633). Recovery [52881969483](https://github.com/krodon998/InfoSET/actions/runs/52881969483) revalidated every original gate and the original signed artifact 18291763871 ZIP sha256 6e600b090558bbed0e3122bcf639fd3a9443a1372c389afac00e702aa80dd727, corrected just those assertions and explicit source context, published without rebuilding or retagging. This maintenance branch includes the two corrected constants for future work, not a changed installable source.
- Release ID 504781973, tag v0.1.0-preview.1259-rc.1 at R. [ARM64 APK](https://github.com/krodon998/InfoSET/releases/download/v0.1.0-preview.1259-rc.1/InfoSET-0.1.0-preview.1259-rc.1-arm64-v8a.apk) 28788752 bytes sha256 49d16a7344e7a9e36df6ea05b1217b885cc0ebb2e5f5a35a26c05770a26d8481. Verification 823 bytes sha256 f9626c253d62478e8744ab25e3ac2f00664456ddadb193ce44d3b7dec8c98e02; checklist 3320 bytes sha256 06c84ff69700d243d899c5a9a2fcd832b21784aad4bc18a16b9c82c887fd8c70. Independently redownloaded, apksig verified v2 single original certificate 41c52a187f055ef3bb60009e3ecd9708c12aa5eb318355c1bf80c03249489774, ABI arm64-v8a. Package com.infoset.app, versionCode899174462.
- Exact integrated memory [52856824358](https://github.com/krodon998/InfoSET/actions/runs/52856824358): 46 groups, 79 Android tests, zero crashes, artifact18286059923 sha256 7cff5fc24272a825231b39da48b79de32d45a462ef86185a625f870ca36d8acb; actual synthetic 100→20, 100 source proofs retained, 10 independent facts and zero drift. 40/40 verified, 39 trusted length splits. 510→502 (8 true overlaps; independent facts retained). [5448 journey](https://github.com/krodon998/InfoSET/actions/runs/52856824136): 106 genuine merges, 5424 distinct original sources retained. [First night](https://github.com/krodon998/InfoSET/actions/runs/52856824294), [drift](https://github.com/krodon998/InfoSET/actions/runs/52856824144), [pending](https://github.com/krodon998/InfoSET/actions/runs/52856824296), [delete](https://github.com/krodon998/InfoSET/actions/runs/52856824237), [row layout](https://github.com/krodon998/InfoSET/actions/runs/52856824244), [scoped cache diagnostic](https://github.com/krodon998/InfoSET/actions/runs/52856824301) green. Synthetic loopback only, no private data or paid external model. Actual production memory ratio, real DS cache and vivo upgrade unverified.
