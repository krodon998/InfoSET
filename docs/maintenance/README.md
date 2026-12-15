# 工程历史与维护

[返回工程入口](../README.md) · [分批反馈与工程证据](../目录.md#feedback) · [仓库整理记录](./2026-11-30-repository-hygiene.md)

早期分支、测试结果和“下一步”以记录日期为准。查当前变动请看[合并请求](https://github.com/krodon998/InfoSET/pulls)及[分支](https://github.com/krodon998/InfoSET/branches)。

## 资料的使用范围

| 资料 | 何时查 |
| --- | --- |
| [软件视觉交接](https://github.com/krodon998/InfoSET/blob/519ff264a07b5761aba6dddd8f45583660763664/docs/CLAUDE-VISUAL-HANDOFF.md) · [施工快照说明](https://github.com/krodon998/InfoSET/blob/519ff264a07b5761aba6dddd8f45583660763664/docs/claude-visual-brief/00-START-HERE.md) | 追溯视觉方案和当时采用的原件版本。简报中的文档按来源提交只读保留。 |
| [画面对照](../目录.md#visual) · [早期截图](../目录.md#screens) | 查已有画面，配合对应平台的运行记录判断实际效果。 |
| [工作版测试与交付](../目录.md#feedback) | 查某版的复现方法、已知问题和回归范围。 |
| [继承的展示素材](../目录.md#legacy) | 追溯图标、宣传图和赞助图片。保留原有路径。 |

## 历史快照（2026-11-30）

| 对象 | 事实与处理 |
| --- | --- |
| 功能 main | `87ba2ccb`，Room v47，PR #1～#49 已合；本轮仅文档与 gitignore 改动会另推 SHA |
| 发布 | preview.265；main Build #265 常规设备 73/73、Publish #268 成功；vivo 授权／分享／长图／手势仍待验 |
| #50 | `feature/atlas-twist-diorama @ d7fd088c`，开放、冻结、未合；Build #266 构建通过、73 常规用例通过，独立 ConverterJourney 失败 |
| Claude 软件美化 | `visual/claude-software-finish @ 97b9a27` 已在远端，无 PR，包含 #50 与后续视觉代码；作者交接里的“推送失败”已过时。全部保留，设备验收待做 |
| Dock 实验 | `test/dock-glass-preview @ c9283a4`，无 PR、有 9 个独有提交，保留待核对 |
| 旧分支 | `feat/life-native-tools` 有 20 个独有提交，avatar WIP 可从 main 追溯；49 条已合并工作分支仍在，未确认使用状态，均保留 |

Claude 成果入口：[固定提交交接](https://github.com/krodon998/InfoSET/blob/97b9a27d4934dfc467a1e809c0956ec26d21e43a/docs/CLAUDE-VISUAL-HANDOFF.md) · [14 张截图](https://github.com/krodon998/InfoSET/tree/97b9a27d4934dfc467a1e809c0956ec26d21e43a/docs/claude-visual/shots) · [施工快照](https://github.com/krodon998/InfoSET/tree/97b9a27d4934dfc467a1e809c0956ec26d21e43a/docs/claude-visual-brief)。

[当时的文档入口](https://github.com/krodon998/InfoSET/blob/bd771ee96540c02dd80959993acb565d2cfbfb2b/docs/README.md)保留完整说明。
