# 入住扩建 1 · 第四窗｜栖所收藏室真正入住

日期：2026-12-15  
PR：#106  
分支：`feature/memory-sync-and-bubble-editor`  
实现基线：`d3a74ffdbcbc360edb1d75c2595d03523a129240`

## 本窗交付

收藏室继续复用既有 Habitat Room / ObjectRef / Activity Journal / Backup 正本，不创建第二套业务数据。

### 持久化对象

`HabitatRoomObjectEntity` 现在保存：

- 稳定 itemId；
- kind / label / description；
- ownerActorId；
- acquiredAt；
- Aire note；
- favorite；
- displayState；
- createdAt / updatedAt。

`HabitatRoomPlacementEntity` 保存同一 itemId 的实际摆放关系：

- containerKey；
- slotIndex；
- layer；
- visible。

来源仍由 `HabitatRoomObjectLinkEntity` 保存稳定 `ObjectRef(sourceAppId, objectType, objectId)`。收藏室不复制书、信、动态、图片或外部 App 的正文。

### 真正空间

Room v57 把原来的单一十二格陈列升级为“容器 + 容器内位置”：

- DISPLAY_RACK / 展示架；
- DRAWER / 抽屉；
- CABINET / 柜子；
- WORKBENCH / 工作台；
- ARCHIVE / 归档；
- STRUCTURE / 固定结构，仅用于保险箱等房间结构。

旧 RoomObject 自动迁入 DISPLAY_RACK，原 itemId、slot、RoomObjectLink 均保持。

### Aire 自主操作

`infoset_habitat_room` 继续使用现有 TOOL_EXECUTE、Room Repository 和审计链，新增：

- store / display / archive；
- favorite / unfavorite；
- note / describe；
- 容器内移动；
- stable source link / unlink；
- 普通收藏关系 remove。

Activity Journal 只写“放进收藏室、调整摆放、收纳、归档、留言”等高层事件，不写来源正文和私密正文。

### UI

栖所 B0 收藏室保留建筑剖面与现有视觉语言，并加入：

- 展示架十二格；
- 最近带回来的东西；
- 收纳与归档区；
- 物件管理弹窗；
- Aire 留言；
- 收藏置顶；
- 展示架 / 抽屉 / 柜子 / 工作台 / 归档切换；
- 来源 AVAILABLE 时回到原对象；
- UNRESTORED / DELETED / RESTRICTED / UNSUPPORTED 时显示安全占位状态。

## 自动化验收

新增 `HabitatRoomRepositoryTest`：

- 放入 BOOK；
- 放入 MAILBOX LETTER 引用；
- 放入 GAME / 外部纪念物引用；
- 放入 IMAGE 引用；
- 放入 Aire 自己创建的普通收藏；
- 留言、收藏置顶；
- 抽屉 / 柜子 / 工作台移动；
- 来源 unlink 后 itemId 与物件本体仍保留；
- 不同容器可使用相同位置号，再返回展示架。

新增 `Migration_56_57_Test`：

- 从真实 v53 Habitat 旧表结构经过 53→54→55→56→57；
- acquiredAt 从旧 createdAt 稳定补齐；
- 原 RoomObjectLink 的 sourceObjectId 不变；
- 原 slot 保留并进入 DISPLAY_RACK；
- AppDatabaseFactory 可从 v53 打开到当前 v57。

新增 `HabitatCollectionBackupScopeTest`：

- Habitat 选择性备份继续完整包含 layout / object / placement / link 四张正本表；
- 因而 itemId、Aire note、favorite、displayState、containerKey 与 stable sourceRef 由同一 Room 备份链保存。

## 仍需真实运行验证

源码 CI 负责 Room schema、迁移、编译和自动化测试。以下项目保留到真实运行 / 试玩验收，不在提交时伪造通过：

- 进程重启后的收藏室视觉恢复；
- 真正导出 → 清空 / 新安装 → 恢复后的 itemId 与摆放一致；
- 原来源移动后的 resolver 回源；
- 原来源 unavailable 时的占位 UI；
- 五类真实对象从实际 App / 外部来源进入后的手感与视觉。

本窗不发行 APK；完成文档同步后启动源码 CI，由隐盯红绿。
