# 软件 · Infoset

[软件首页与状态](src/main/kotlin/me/rerere/rikkahub/ui/pages/software)使用原生 Compose。锁屏点「打开 Infoset 软件」，完成已配置的解锁后进入「此间」。主聊天沿用原会话，此刻文字动态读写同一 DynamicPostRepository。

路由、仓库和 Room schema 在 app，共用同一 APK。R1／R2 原型与母本在 Aire-memory 的「待办项/Infoset前端/软件」。

冷启动先呈现转换器。点顶点打开 InfoOS 锁屏。沿棱滑动后由同一锁屏处理软件解锁，进入「此间」，底部地平线打开主聊天。拉开或双击面可观察当日的设定场景，系统返回回到器物。两个已解锁入口返回时仍先到锁屏。从通知、分享进入时沿用原锁屏路线。

开屏随包离线渲染。十处地点使用独立的 Blender 场景烘焙，天气、纸页、溪中倒影、器物和蓝白宽带由设备逐帧绘制。首日为廊屋晨光，此后按本地日期选景。模型生成源在 `tools/converter/render_scenes.py`，进入游戏面的落点目前是可观察的场景。
