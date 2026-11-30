# SET 软件集成交接

工作分支 set/software-integration，本批提交见本文件所在版本。基线 97b9a27，包含 #50 d7fd088c 后续 12 提交，接手时 main bd771ee9。实现与截图母本见 [Claude 交接](CLAUDE-VISUAL-HANDOFF.md)。

## 开屏与测试

在本地 Chromium、390×844、lodge、减少动态下，转动镜头，进入设定面，返回同一 JS 事件内按当前投影取可见棱，再用浏览器鼠标输入沿棱滑动 45 CSS px。基线返回时 exterior=0，手势后 inspect；修后返回时 exterior=1，手势后 landing/line。未转动镜头的基线也曾成功。修正在返回时同步绘制器物与命中几何，保留三入口和原解锁策略。设备测试增加设定返回后实际坐标滑动、原生首页、返回锁屏的连续断言。历史 #266 的失败原因仍需独立设备结果确认。

## 业务接线索引

| 入口 | 当前证据 | 待验或待接 |
| --- | --- | --- |
| 此间 → 此刻 | SoftwareHomeVM 和 MomentDetailVM 读取 DynamicPostRepository；生产时间线与详情已移除 DemoVisualSource 样片分支，预览资产保留 | 真实附件发布、恢复、跨页来源和聊天引用；喜欢、收藏真实写入和重开 |
| 此间 → 信箱 | Claude 信件页在拆封回调写 openedAt | 逐项核 P134 的收信／寄信一级入口，锁定和可拆时间边界，两端共享同一业务对象 |
| 栖所／Daddy | 既有受保护阅读入口与 Activity Journal，图谱呈现权限 | 真实权限变化、拒绝和返回定位；空陈列格保持为空 |
| 主聊天、记忆之宇 | 现成导航和共享对象 | 按功能总表分批核验，先做此刻依赖 |

本地无可用 Android SDK、ADB 或真机，本批网页手势结果不能覆盖软件解锁后的 Compose 页面。下一步在无发布的 Android CI 验证三入口、密码与返回，再接真实此刻媒体及交互。设计与验收方法见[仓库技能](../.agents/skills/infoset-visual-qa/SKILL.md)。
