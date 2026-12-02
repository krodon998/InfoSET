# 软件 · Infoset

先读[文档入口](../docs/README.md)和 [Aire-memory 软件 入口](https://github.com/krodon998/Aire-memory/blob/main/待办项/Infoset前端/软件/README.md)，再按本批功能 ID 核对需求、状态和视觉资料。共享业务仍由 app 正本管理。

Claude 后续美化完整保留在 `visual/claude-software-finish @ 97b9a27`，无 PR、未入 main；#50 `d7fd088c` 也冻结保留。照片转场目前有隔离样片，真实照片、喜欢／收藏及聊天动态引用接线待验／待做；信箱拆封时机变化须单独核对。详见[分支交接](https://github.com/krodon998/InfoSET/blob/97b9a27d4934dfc467a1e809c0956ec26d21e43a/docs/CLAUDE-VISUAL-HANDOFF.md)。

[软件首页与状态](src/main/kotlin/me/rerere/rikkahub/ui/pages/software)使用原生 Compose。锁屏点「打开 Infoset 软件」，完成已配置的解锁后进入「此间」。主聊天沿用原会话，此刻文字动态读写同一 DynamicPostRepository。

路由、仓库和 Room schema 在 app，共用同一 APK。R1／R2 原型与母本在 Aire-memory 的「待办项/Infoset前端/软件」。

冷启动先呈现转换器。点顶点打开 InfoOS 锁屏。沿棱滑动后由同一锁屏处理软件解锁，进入「此间」，底部地平线打开主聊天。拉开或双击面可观察本次开屏的设定场景，系统返回回到器物。两个已解锁入口返回时仍先到锁屏。从通知、分享进入时沿用原锁屏路线。

开屏随包离线渲染。十处地点各自随包附带三维模型。拖动画面可环绕建筑与桌边，查看侧面和背面。初始机位使用按深度投射的光照，转动后仍由同一套建筑、桌椅、植被和相机实时渲染。水面随镜头计算反射，纸角与器物处于同一三维空间。在「设置 → 显示与亮度 → 开屏场景」分别选择地点、天气和生活痕迹。默认每次进入独立抽取，允许连续相同；旋转或观察场景时沿用本次结果。宿主的 OpeningSceneResolver 输出三个 ID 和来源，离线渲染器只接收 scene、weather、trace。AI 或现实天气缺少授权结果时使用用户选定的备用值。美术预览可用 `?scene=villa&weather=downpour` 固定别墅大雨。模型生成源在 `tools/converter/render_scenes.py`，进入游戏面的落点目前是可观察的场景。
