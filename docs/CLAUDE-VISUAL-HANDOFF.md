# Claude 视觉施工交接 · 开屏 + Infoset 软件模式

> 分支：`visual/claude-software-finish`（基于 `eb6be0f`，未合并 main）
> 最终提交：见本文件所在提交（`git log -1 -- docs/CLAUDE-VISUAL-HANDOFF.md`）
> 资料依据：`docs/claude-visual-brief/00`–`08`（只读快照，本轮未修改）

## 0. 先说结论与限制

- 已落地：统一视觉层（Tokens / 材质 / 动效语法 / 仪器绘制）、「此间」首页重做、开屏沿棱入场的转场加强并与原生首页逐像素衔接、「此刻」照片 shared-object 展开与缩回（含中断反向、减少动态）、此刻详情与评论线、信箱（信封、封蜡、亲手拆封 Spectacle）、栖所（工作室剖面）、Daddy Home 能力图谱、开屏三入口的一次性可发现提示。
- `:app:compileGithubDebugKotlin` 与 `:app:compileGithubDebugAndroidTestKotlin` 在本机通过；NavigatorTest、CrossAppNavigationTest、InfoOsDesktopLayoutTest 共 13 项通过。
- **本机没有 Android 模拟器或真机**（aarch64 proot，无 KVM）。Compose 画面由 Compose Desktop（同一套 `visual/` 源码）离屏渲染验证；开屏由 Chromium 无头浏览器 + 虚拟时钟逐帧渲染验证。vivo 真机、TalkBack、120Hz、温升都**没有测**，列在 §10。
- 无头 Chromium 的 SwiftShader 在本机渲染三维沙盘时丢失 WebGL 上下文，截图里地点场景是黑的。所以本轮**没有改动 three.js 场景**（`scene3d.js` / `scene3d.min.js` 不变），只改了 2D 叠层 `opening.js`。
- **推送失败**：Work 环境的 shell 里没有 `GH_TOKEN` 环境变量，credential helper 取到空密码。提交都在本地分支上，见文末。

## 1. 修改的文件

| 文件 | 内容 |
|---|---|
| `软件/.../software/visual/Tokens.kt` | 日夜色板（R2 tokens.css）、字体角色、字号阶梯、`InfosetEnv`（减少动态 / 前台 / 低 GPU / 字号 / AGSL 工厂）、`ObservationSurface` |
| `visual/Motion.kt` | 五档时长、三条缓动、五种弹簧、`window()`/`smooth()`、只在前台且未减少动态时走的环境时钟 |
| `visual/Materials.kt` | 预生成颗粒贴图、轻玻璃（靠边缘高光与 1px 色散边，不模糊）、厚 Sheet、测绘角标、halftone、金属横线、焦点环 |
| `visual/Instruments.kt` | 提丢斯–波得轨道、刻度环、深海竖柱、Aire 核心球、双星、halftone 月面、节点、引线、地平线、扇形图 |
| `visual/Glyphs.kt` | 发丝线图标（心、回复、星、信封、门、螺旋、时间河、核心、书、封印、返回、箭头） |
| `visual/Components.kt` | `IText`/`Mono`、身份点、按下即反馈、返回胶囊、安静操作、主操作胶囊、四层标注、章节头 |
| `visual/HomeHero.kt` `HomeScreen.kt` `Timeline.kt` | 此间首页：英雄图、编号节点、标注、此刻时间河、发布器、地平线与聊天胶囊 |
| `visual/MomentDetail.kt` `SharedObject.kt` `Models.kt` | 此刻详情、回复接线、对象连续性接口与 `SharedTransitionScope` 实现 |
| `visual/Specimen.kt` `DemoVisualSource.kt` | **隔离的视觉样片**（程序生成照片与三条样片动态） |
| `visual/Envelope.kt` `Mailbox.kt` | 信封与封蜡绘制、信箱三抽屉、信纸页与拆封序列 |
| `visual/Habitat.kt` | 栖所剖面 |
| `visual/CapabilityAtlas.kt` | Daddy Home 能力图谱 |
| `软件/.../software/SoftwareVisualHost.kt` | Android 宿主：系统动画缩放、省电、字号、生命周期、JetBrains Mono、Coil 照片、AGSL 核心球 |
| `软件/.../software/SoftwareHomePage.kt` | 重写 UI，VM 不变；首页读真实计数 |
| `软件/.../software/MomentDetailPage.kt` | 重写 UI，VM 不变；`demo:` 分支只读 |
| `软件/.../software/HomeOrbit.kt` | 删除（被 `HomeHero` 取代） |
| `app/.../RouteActivity.kt` | 此刻详情的导航转场（来源页留在下面、淡入 200ms）、`NavObjectContinuity`、首页新增记忆之宇 / Daddy Home 入口、`Screen.SoftwareMoment` 增加 `source`（默认 `"timeline"`） |
| `app/.../mailbox/MailboxPage.kt` | 信箱与信件页改用视觉层；信件页改为**亲手拆封后才**调用 `dao.open()` |
| `app/.../home/ProtectedVaultReader.kt` | `HabitatPage` 改为剖面；保险箱入口文字与受保护阅读器不变 |
| `app/.../home/DaddyHomePage.kt` | 列表最上方插入能力图谱（只读），下面的开关保持为唯一编辑器 |
| `app/src/main/assets/converter/opening.js` | 冻结色调、纸面尾迹、带投影的前景缎带、终帧改画原生「此间」英雄图、三入口提示 |
| `tools/visual-preview/` | Compose Desktop 预览工程与开屏逐帧截图脚本 |
| `docs/claude-visual/shots/` | 本文件引用的截图 |

## 2. 各 Surface 的设计意图

**全局。** 生活面冷白 `#f3f6fb`、墨 `#0c1430`、钴蓝 `#2442d6`；观察面 `#04060c`、蓝 `#6f93ff`。线 0.75 / 1.25dp 两档。宋体读正文，黑体做控件，等宽排时间与编号，花体只做每屏一处的仪式标题（Here & Now / Moment / Letters / Atelier / Daddy Home），展示数字用细衬线。金只出现在 Aire 身份点、封蜡、Daddy Home 节点、私库符号；红只用于发送 / 发布失败的提示文字。玻璃只用于工具（返回胶囊、节点签、聊天胶囊、发布器），内容放在纸或厚 Sheet 上。本轮重做的页面（此间、此刻详情、信箱、信件、栖所）不再使用 Material `Text`/`Card`/`Scaffold`，颜色不继承 MD3；Daddy Home 只加了图谱，其余仍是 MD3。

**此间。** 一个核心，六条轨道，竖柱从屏幕顶部落进核心，右上是 halftone 月面残片，左下是扇形测绘线。六个编号节点就是从家能去的地方：01 信箱、02 栖所、03 此刻、04 叙说、05 记忆之宇、06 Daddy Home（金）。下面的四层标注读真实数据：可拆信数 / 下一封开启日、今天的活动数与最近时间、今天的此刻条数、最近一条作者与时间。只显示计数和时间，不显示活动标题。底部是半径 1.15 倍屏宽的球面地平线，聊天胶囊站在上面。

**此刻。** 时间河竖线，按天分组，大号日期数字。每条动态是一张挂在河上的纸，作者身份点、等宽时间、宋体正文、16:10 照片、「N 条评论」。详情页：照片 4:3、正文、喜欢 / 评论 / 收藏、金属横线、评论线。回复用「回复接线」：子回复从父评论的竖线弯出一段弧线接到自己的节点。新回复到达时节点亮起、背景淡出 1.2s。

**信箱。** 主名词是信封，专属动词是拆封。三个抽屉签（可拆 / 待抵达 / 归档），选中的抽屉拉出来变成纸色。可拆：金色封蜡、手写感标题。待抵达：深海蓝封蜡、halftone 印刷纸、时间轴上只有倒计时数字和日期，不显示标题、摘要或字数。归档：封舌打开、信纸露出一角、拆封日期。

**栖所。** 工作室剖面（Atlas §8.2）。向下滑就是下楼，底色从冷白沉到观察面。L1 工作室：窗、灯、桌，桌上摊着今天真实的活动账本条目（最多 3 张纸），其余列在楼板下。B0 收藏室：陈列格是空的，注明由 Aire 以后决定摆什么，不放假物件。B1 机房：机柜指示灯、带金色手轮的门，推门进 Daddy Home。最下面是只有虚线轮廓的保险箱，入口文字与受保护阅读器保持原样。

**Daddy Home。** 观察面的能力图谱：中心 Aire 核心，外圈每项能力一个扇区，已授权为实心并有连线和外送光包，未授权缩回外圈并变虚线；直接写 main 与永久清除原文两项授权时用金色。三层同心环读作身份 / 授权 / 执行。开关、账号卡等其余部分没有重做。

**开屏。** 见 §3。

## 3. 开屏与 Infoset 入口

开屏三维沙盘、地点 × 天气 × 痕迹组合、点 / 棱 / 面手势都保持 PR #46–#50 的实现，没有设默认地点。本轮改动：

1. **三入口提示。** 凝实完成（`settledTime` 6.85s）后 0.9s，如果用户还没碰过画面，器物自己演示一次三个动词：尖端像一盏小点灯亮起（InfoOS），一粒光沿一条可见的棱跑上去（Infoset），一道光泽扫过最大的可见面（设定）。每轮 4.6s，最多两轮，第二轮减弱 35%。任何触摸或按键后不再出现；减少动态时不出现。开屏仍然没有按钮。
2. **穿过停滞的环境。** 场景时钟在选中棱时已经停住；现在 t = .015–.21 叠加去饱和 + 冷蓝色调，环境先被“冻住”。
3. **纸面是缎带的尾迹。** 原来从缎带头部放射状漫开的白光改为：先有一条手掌宽的纸带沿缎带走过的路径展开（宽 10→150px），t = .19–.33 再漫满全屏。读起来是缎带把世界卷成了纸。
4. **深度。** 前半圈缎带画到离屏层，向右下投一层模糊阴影（blur 7px，透明度 .17），后半圈仍被星核遮挡。
5. **终帧等于原生首页首帧。** 竖柱、轨道半径与透明度、刻度、节点圆盘、双星相位、核心球、月面、结构线、扇形、地平线、聊天胶囊、标题与日期都改为按 `HomeHeroSpec` 重画，颜色按 Compose `copy(alpha)` 的绝对透明度对齐。390×844、statusInset 24 下，WebView 终帧与原生首帧逐像素平均差 2.27/255，差异只在字体光栅化（`docs/claude-visual/shots/03-handoff-webview-vs-native-diff.jpg`）。原生页随后再淡入节点签、标注和此刻列表（`reveal`）。

状态机（`opening.js`）：`loading → birth → inspect →(point|line|face) enter → landing`。中途返回 `returnToObject()`；后台时暂停 rAF，回来后把间隔加回 `start`/`entry`；`resize` 清掉缓存路径。提示只在 `inspect` 且未触摸时驱动 rAF。

## 4. 「此刻」shared object

- 键：`moment/{id}/photo/{photoId}@{source}`（照片，`sharedElement`），`moment/{id}/panel@{source}`（卡片 ↔ 详情面板，`sharedBounds` + `scaleToBounds(FillWidth, TopCenter)`）。`source` 由 `Screen.SoftwareMoment.source` 携带，飞回哪张卡由来源决定。
- 弹簧：R2 share（ζ=1, k=210）。弹簧可重定向并保留速度，所以中途返回、预测性返回、再次点开都从当前位置反向（`06-moment-interrupt-reverse.jpg`：开 200ms 时返回，120ms 后再开）。
- 导航：进入时详情页 200ms 淡入，来源页 `KeepUntilTransitionsFinished` 留在下面；返回时详情 280ms 淡出。正文、操作行、评论、回复栏按 `afterArrival(order)` 在 210ms + 55ms·序号后淡入并上移 14dp（对应 R2 的正文 p=.5–.96）。
- 首页返回后的滚动锚点沿用原逻辑（按稳定 key 计算索引，`homeItemKeys()`），androidTest 依赖的 tag 和文字保持：`software.timeline`、`moment:{id}`、`post:{id}`、`software.discussion`、`comment:{id}`、`software.comment.editor`、「回复」「发送」「返回此间」「N 条评论」「对 Aire 说…」「信箱」「栖所」「保险箱 · Aire 的私密记录」。
- 减少动态：边界变换改为 `snap()`，页面切换 0ms（`07-moment-reduced-motion.jpg`）。
- **真实动态目前没有照片**：时间线查询不带附件，发布器只能发文字。所以照片转场只能在样片上看到，见 §6。

## 5. 信箱拆封（Spectacle）

`LetterPhase.Sealed → Unsealing → Open`。

- Sealed：信件页先用 `getUnlocked()` 读出信封，**不再在打开页面时自动标记已开启**。长按封蜡 0.9s（松手按 380ms 回退，封蜡放大至 1.08 并抖动 ±4°·p，外圈金色进度环），或用「拆封」按钮 / TalkBack 的点击动作。完成时触觉反馈并调用 `dao.open()`。
- Unsealing（2.3s，线性主时钟，各段 smoothstep）：封蜡碎成四片翻落 260–780ms，封舌翻开 420–940ms，信纸抽出 700–1600ms，信纸展开到阅读栏并逐段显影 1500–2300ms。
- Open：厚纸、三折折痕、金色页边线、碎开的小封蜡与拆封日期。已拆过的信直接进入 Open。
- 中途离开安全：开启记录在序列开始时已经写入；重新进入直接是 Open。减少动态直接 Open。

这一项改变了 openedAt 的写入时机（从“进入页面”改为“拆封动作”），符合 P139/P145「到期仍须亲手拆封」。`MailboxLetterDAO` 与数据结构没有改。如果 GPT / Aire 认为应保留旧时机，只需把 `MailboxLetterPage` 的 `LaunchedEffect` 改回 `dao.open()`。

## 6. 真实数据与样片

| 页面 | 真实 | 样片 / 空态 |
|---|---|---|
| 此间 | 此刻时间线、发布、评论数；可拆 / 待抵达信的数量与日期；今天的活动数与最近时间 | 无 |
| 此刻详情 | 帖子、评论、回复、删除占位、发送失败保留文字 | 喜欢 / 收藏按钮未接 Reaction / Favorite（显示为不可用） |
| 视觉样片 | — | `DemoVisualSource.kt` 三条 `demo:` 动态和程序生成照片。只在**没有任何真实动态带照片**时出现在首页底部「视觉样片 · DEMO」标题下，卡片带 DEMO 标签，详情只读、回复禁用，不写库、不进模型、不导出 |
| 信箱 | 三个列表、导入延时盒、拆封 | 无 |
| 栖所 | 近两天的活动账本条目 | 收藏室为空态说明 |
| Daddy Home | 授权状态、账号状态、审计条数 | 无 |

## 7. 实现方式与关键参数

- **视觉层平台无关。** `软件/.../software/visual/` 只依赖 Compose common（foundation / ui / animation），所以同一份代码可以在 Android 与 Compose Desktop 预览里渲染。Android 专属的只有 `SoftwareVisualHost.kt`。
- **Canvas** 画所有仪器、信封、剖面；装饰画布用 `clearAndSetSemantics {}`，可点对象都是普通 Compose 节点。
- **AGSL**（API 33+、非省电）：核心球球体着色器（漫反射 + 缓慢云带 + fresnel 边 + 高光）。编译失败或低于 33 时返回 null，用径向渐变。为了不破坏开屏终帧衔接，着色器在首页出现 700ms 后用 1.4s 淡入到渐变上面。
- **WebGL / Canvas2D**：开屏沿用 three.js 场景，2D 叠层用离屏 canvas 做纸面遮罩和缎带阴影，`ctx.filter` 模糊。
- 首页几何：`heroHeight = clamp(width, 300, 430)dp`，`farR = min(width·.41, heroH·.45)`，核心 = `farR·.118`，竖柱宽 = 核心·2.7，轨道 `r(n) = farR·(0.4+0.3·2ⁿ)/5.2`，n = −1…4；节点 `[(4,−140°),(4,−40°),(4,150°),(4,30°),(5,128°),(5,52°)]`；双星静止相位 .62、经线静止相位 .44。改这些数时要同时改 `opening.js` 的 `homeFrame()`/`HOME_NODES`/`REST_*`。
- 常驻运动：经线 30s 一圈、双星 160s、四芒星呼吸 6s ±6%、竖柱闪烁、桌灯呼吸、机柜灯。全部由 `rememberAmbientSeconds()` 驱动，减少动态或不在前台（`ON_PAUSE`）或省电时停在静止相位。阅读区（详情正文、信纸）没有常驻运动。

## 8. 降级

| 条件 | 行为 |
|---|---|
| 系统动画关闭 | 所有常驻时钟停在静止相位；shared object 瞬切；拆封直接 Open；开屏沿用原 `reduce` 路径（170ms）且不显示提示 |
| 省电模式 | 视为低 GPU：不建 AGSL、常驻时钟停止 |
| API < 33 / 着色器编译失败 | 渐变核心球 |
| 字号 ≥ 1.3 | 首页标注改单列、隐藏花体副标；不删信息（`04-home-variants.jpg` 第 4 张为 1.6 倍） |
| 后台 | 生命周期非 RESUMED 时常驻时钟停止；开屏 rAF 暂停 |

## 9. 验证

本机做过的：

```bash
# Android 编译（主代码 + androidTest）
./gradlew :app:compileGithubDebugKotlin :app:compileGithubDebugAndroidTestKotlin -x :web:buildWebUi
# 导航相关单测（Screen.SoftwareMoment 增加了字段）
./gradlew :app:testGithubDebugUnitTest --tests me.rerere.rikkahub.ui.context.NavigatorTest \
  --tests me.rerere.rikkahub.ui.context.CrossAppNavigationTest \
  --tests me.rerere.rikkahub.ui.pages.desktop.InfoOsDesktopLayoutTest
# Compose 画面（同一份 visual/ 源码，桌面离屏渲染，含 shared transition 逐帧）
cd tools/visual-preview && ./gradlew run          # 输出 build/shots/*.png；--args="open interrupt" 只跑部分
# 开屏逐帧（Chromium + 虚拟时钟，需要 playwright）
python tools/visual-preview/web/shoot.py tools/visual-preview/web/plan_line.json OUT 'scene=lodge&weather=sunbreak&trace=draft&statusInset=24'
```

CI 里的 `SoftwareMomentJourneyTest` 与 `ConverterJourneyTest` 本机无法运行（无模拟器）。两者依赖的 tag、文字和函数签名都已保留，`compileGithubDebugAndroidTestKotlin` 通过。请在 CI / 模拟器上跑一次完整的 `assembleGithubDebugAndroidTest` 与这两个用例。

## 10. 交给 GPT / Aire 的事项

1. **推送分支**：在设置了 `GH_TOKEN` 的环境里 `git push origin visual/claude-software-finish`。
2. **真机 / 模拟器**：vivo 上看开屏提示、缎带阴影、纸面尾迹的帧率；首页 120Hz 下常驻时钟耗电；AGSL 核心球；预测性返回拖动时照片的连续反向；键盘弹起时详情回复栏；TalkBack 遍历首页节点签与标注。
3. **照片附件进入此刻**：`PublishedMomentRow` 增加附件（`DynamicPostObjectEntity` 中图片类 kind 的 uri），在 `toUi()` 填入 `MomentUi.photos`，`AndroidPhotoPainter` 已经用 Coil 支持 uri。有真实照片后删除 `DemoVisualSource.kt` 与 `MomentDetailPage` 的 `demo:` 分支，首页样片区会自动消失。
4. **聊天里的此刻引用卡**：现在聊天里没有动态引用的渲染。接上之后用 `ObjectSource.CHAT` 作为来源键、`Screen.SoftwareMoment(id, "chat")` 进入，就能飞回原消息；返回原消息的滚动与焦点恢复需要在聊天页按消息 key 保存。
5. **喜欢 / 收藏**：详情页的按钮已经画好，接 `setReaction` / `setFavorite` 并把计数与状态放进 `MomentUi` 即可。
6. **拆封时机**：确认 §5 的 openedAt 写入时机。
7. **叙说（聊天）、记忆之宇、日记、共读、设置等**仍是原样式，本轮没有改。
8. 开屏三维场景本轮未动；若在真机上发现 `project()` 与三维渲染有偏差，提示光点会偏离棱和面（手势命中用的是同一投影）。

## 11. 已知问题

- 无头环境无法渲染三维沙盘，开屏截图中的地点为黑底；冻结色调在真机上的观感未看到。
- Compose Desktop 预览缺少花体与 CJK 衬线的精确字体，截图中的花体是无衬线替代；Android 上 `FontFamily.Cursive` 与 WebView `cursive` 应解析到同一系统字体，未在真机核对。
- `MailboxPage.kt` 中保留了几个未使用的旧颜色常量和 `formatDate`，只产生警告。
- 首页标注「Aire 的生活痕迹」等次标题是固定文案，不是数据。

## 12. 截图

`docs/claude-visual/shots/`：

| 文件 | 内容 |
|---|---|
| 01 / 02 | 沿棱入场全程，日 / 夜（雪夜卧铺） |
| 03 | WebView 终帧 / 原生首帧 / 差值 |
| 04 | 首页：日、夜、360×740、字号 1.6、交接首帧 |
| 05 | 照片从卡片展开到详情再缩回 |
| 06 | 展开中途返回、再打开 |
| 07 | 减少动态 |
| 08 | 详情：标准、1.6 倍字号、夜间；夜间信封 |
| 09 | 信箱三抽屉、封存信件、拆开后的信纸 |
| 10 | 栖所剖面 |
| 11 | Daddy Home 能力图谱 |
| 12 | 首页整页（含发布器、时间河、视觉样片区） |
| 13 | 开屏三入口提示（尖端、棱、面） |
| 14 | 纸面尾迹前段 |
