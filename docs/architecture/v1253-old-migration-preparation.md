# 1253 旧家搬迁前置：清点包协议 v1（候选，不是可入住备份）

基线：已发行 1252 R=e3ba08aba4f7fe54b467e34f8a6e9e4687cb256e，业务 S=219a02258881abc33be32a7508bd7149c33c0889。对应独立审计 ZIP SHA-256 b6c2df76b4ffdb3fe02a4b217f6b0a307bde001d86aafb90e5d87b5601f738dc。此分支禁止直接发行、禁止用清点包卸载旧家。

## 明确两种包

- 普通备份格式、分区选择与旧恢复路径不变；并行的改进只是 SQLite 批读取、已压缩媒体快速写入、长流取消检查、SAF 后台写入并读回校验完成才更新备份提醒。
- 搬家准备包：已有 zip4j AES-256 保护外 ZIP，内 ZIP 固定清单 `infoset-old-migration-preparation.json` 与按顺序生成的 `parts/NNNNNN.bin`。不是 Android 文件覆盖包；旧恢复入口显式拒绝。所有数据只写本机 cache 随机临时目录；完成后 fsync，重新读取用户所选文档对比 SHA-256/字节数；取消、异常删除私有暂存。SAF 远端提供者不能保证原子替换，绝不覆盖旧备份以假装原子提交；新建文档失败后可能保留残缺文件，不能使用。
- 结构 `format=infoset-old-migration-preparation`, major/minor=1/0, generation=UUID, capturedAt, databaseSchema, inventory[], parts[], blockers[], requiredFeatures[], migrationReady=false。库存包含 CAPTURED/OPAQUE/INVENTORIED_ONLY/ABSENT/REAUTH_REQUIRED/REBUILD/BLOCKED。parts 绑定内 ZIP 相对编号、逻辑域、精确字节数和 SHA-256；外层 AES 鉴权。禁止从旧 ID/绝对路径拼接恢复文件名；禁止只根据压缩包能打开就当成功。
- 这不是最终 portable home contract。后续 converter/native restore 必须拒绝当前 `no-activation` feature，不能自动复制 DB、设置、文件或重新派发任务。不认识主版本/required feature 应失败；未知字段/表/文件不得默认丢弃。
- 未配对的准备包绝不打开或导出任何主体的私密日记/交接/意图正文或密包，不要求用户用共享口令解封各主体。只盘点私密根数量与缺授权状态。私密迁移另有旧端 ISETD003 actor/generation/count/scope AES-GCM 鉴权清单、每 actor 随机独立秘密与 PBKDF2-HMAC-SHA256 600000；仅受信接收端外层密文内持有对应 actor key，等待该主体实际授权才可解封并重加密到新 Keystore。转换器与普通备份恢复码都拿不到 actor key，绝非自动解封。现阶段只有合成测试可显式选择 actor，生产未有实际授权接收器，相关内容阻断。旧有普通每 actor v1/v2 救灾继续兼容，v3 必须显式 requireBound 并验证 actor 与 generation。全域旧 v3 actor 草案含 encrypted legacyEvidence，仅历史、不自动重跑。
- 现有 JDK ZIP/MessageDigest/SQLite/Android SAF、既有 zip4j 与 JournalPack 加密，没有另加打包或密码库；不修改签名、包名和发布流程。

## 目前实际覆盖而非承诺（独立审计 70 Room 表 / 79 设置 / 389 检查）

| 域 | 候选状态 | 仍待 |
|---|---|---|
| Room 全 70 业务表 | 独立 VACUUM 快照上的行数及缺失/新增表；**原始 DB 不进入此包** | mailbox/source 密封范围和重复副本隔离后逐表导出，还需 FK、历史引用、墓碑、版本逐项恢复等价证明 |
| 配置 | 已有普通备份投影排除认证材料，进一步剔除 vault PIN、设备锁屏凭据；保留模型、供应商及可转移配置 | 每字段 native mapping、非活动授权和设备重认证验证 |
| SharedPreferences | 按已知域保留历史事实（mail trash/purge/favorite；旧开关已授权转待复核，拒绝保留明确拒绝） | 逐键 audit、未分类类型标阻断，不以此直接覆盖新 app preferences |
| 私密日记、handoff、意图 | 未配对准备只清点主体与文件数量；受信 actor 级密封草案仅合成实验，有独立内层 key、v3 绑定、历史与墓碑 | 实际用户/每个主体授权、新接收器持钥政策、native 恢复，未知 actor/丢钥立即阻断 |
| 本地媒体、书籍章节、private vault 来源链接、历史版本、运行时 outbox、账单与向量 | 按目录盘点数量/大小、不导出未审核路径和内容 | 独立域映射；大文件流式哈希、文件引用/缺失/去重检查；历史 pending 不恢复为待执行 |
| 外部唯一原件 | 未探测，明确阻断 | 用户授权对实际远端内容完整取得离线原件并校验；外部渠道未连接不能称“全家可入住” |
| 设备密钥/认证 | 不转移明文，不复刻 device-bound authority | 新设备重新认证或单独明确受权加密恢复 |
| 密封邮件/迁入来源 | 此包不提供任何原始 Room 字节 | 新 package 的同签名可信公钥配对 + sealed payload 隔离；converter 不应持解密权；原有拆封/时间锁/收件人/权限不变 |
| 冻结/恢复 | 当前仅 DB 自身快照、单个私密库同步锁 | 全写者同一代切点、恢复疑似在途任务历史且不重放、全量端到端新旧双 app 验收 |

旧 app 必须在真正完整迁出前继续使用。此准备包只用于本机清点、验证现有代码，**不算搬家第一步完成**。最终责任矩阵每个真实源必须捕获、明确可重建或受权重认证；缺原件或权限无法保留时阻断迁入；不得因为目录映射困难而扔内容。

## 验收证据（待独立 CI）
实际 BackupManager 入口 synthetic 测试：70 表覆盖、未知探针不读取、回读 SHA-256、旧 restore 拒绝、旧数据库不变；JVM 校验协议/路径/未完成状态、权限历史投影、私密包错密码/错 actor/错 generation/截断与旧兼容。性能以 20,000 合成 Node、每五条含验证用虚拟私密工具回执、8MiB 已压缩类附件标称、真实 BackupManager + SAF 等式校验路径为样本；记录耗时、大小，不能声称是真机或用户实库性能。原审计 Python SQLite 模拟中 20k 单行查询 20,001 次 vs 256 批次 80 次（本机 Android 实际采用64行+1Mi字符界限）；不把原审计模拟当作当前 Android 测量。

下一阶段需要完成上述所有阻断项后才有另一个经过验证的 format/manifest 激活协议。清点包 UI 状态必须保持明确；不得发布仅这部分让用户认为能进行变换或卸载。

## 集成候选补充（仍不激活）

本次候选实际通过 `MigrationWriteFence.withFrozenSnapshot` 在本机缓存生成同代 DB 快照（独立读连接）、记录设置/历史偏好/各主体私密档案的同代数量证据；封装加密 ZIP 前释放写闸，不在长压缩/外部文档保存期间阻塞旧家。Guard 最终重读并哈希验证所有实拍快照/复制物；准备包中 `cutoff/count-only` 只保留代号、时点、监视规模、声明/验证/缺失源数、历史任务需要复核的数量，绝非执行任务列表。若没有完整声明的 raw source coverage，即使本机全目录前后稳定也不算整家迁完。未知/未分类源保持阻断。外部/系统写者尚未统一冻结；当前无法证明全部写者，证据强度以 proof 的 scope/limitations 为准。

`MigrationMailSeal.analyze` 检查全部密封/迁入引用权威，`inspectCopies` 提供 CHAT/MEMORY/SOURCE/READING/LIFE 等跨域直接副本及未分类数量与受限扫描证据。0 个直接副本绝对不证明所有语义副本不存在。**未配对准备包一律仅含数量清点和切点证明**：即便信箱与私密日记不存在，也不能推定其他域无私密来源；设置与历史偏好仅由受信 draft 提取，不在准备包输出正文、原始数据库、附件或工具输出。真实新家接收器尚不存在；准备操作不解密私密日记，也不会凭共享密码绕开信件密封边界。

另有不向准备包 UI 暴露的旧端 typed source draft：
- `OLD-ROW-DRAFT-1`：只认 1252 Room schema 64 的精确 70 业务表，衍生 FTS 不输出，未知表立即拒绝。按稳定 rowid 顺序读取（rowid 仅证据，业务 ID 在字段内）、分页列名与 NULL/Int64/IEEE754 位/UTF8 原始存储字节/BLOB 分帧。保持空值、空串、空表、长整数、原始 BLOB；超限大记录阻断。绝不产生完整明文旧表文件给转换器，不写 SQL 脚本，不以 legacy 表名作为新家持久架构。
- `OLD-FILE-DRAFT-1`：独立列出已知旧端附件根，拒绝符号链接/路径逃逸/未完成临时下载。经过 scope verified raw stage 后用 32MiB 分片输出逻辑根、Unicode 相对名字、整体长度、整体 SHA、片偏移长度与原始字节；空文件独立存在。源名/字段只在受权接收方密封信封内，任何转换器只能复制密文。已知附件仍存在未做业务对象 ID/版本/引用映射的阻断，不因文件完整就认为全产品附件关系完成。
- 这两种 draft 的唯一生产密封接口需 `VerifiedMigrationMailRecipient`（旧新独立包、同受信签名、不同 UID、Binder 与 nonce、持钥期及一次性使用）。沿用现有跨包 AES-GCM/RSA-OAEP/ECDSA 封装，待新家准备 receiver 并共同确认 schema 后，从这类旧端源素材直接投影为 native record contract，然后才可加密转移。**新家不能永久保留 draft/旧 DB reader，converter 不能拿密钥解密旧数据供自己加工。** 当前没有本地化最终包的 activation path。
- 另修复：进入普通本地备份页不应立刻列出 WebDAV/S3（原 VM 构造即查询）；现在用户实际切换云备份 tab 才读取外部列表，独立本地操作不自动联外。新增真实 Compose 入口截图与明确不解封的确认对话框验证。

### 用户可见的导出状态

本地备份现在报告快照、整理、附件累计进度、保存和读回校验，不先记成功时间。独立搬迁清点包显示源数据大小估算、当前扫描量、剩余空间和各阶段；明确取消按钮，中断后不会报告准备包成功，系统 SAF 写入部分不保证可原子删除/替换，残留不完整文档不能迁入。数据库原生命令开始后可能需等本次操作返回才解除写闸。Guard 根据实际估算确定时限（10 分钟到 2 小时硬安全上限，绝不截断后继续报成功）；监视器、别名、空间或未知数据超限立即阻断。封装前对暂存与 ZIP 并存空间再作保守估算。附件 draft 在实际发出每片时追加整体 SHA-256 校验，而不是只比较之前/之后文件大小；同一片只能按顺序发出一次。洞悉这些证据不等于允许 native activation，旧家照常保留。

## 逐项对账
相邻 `v1253-preflight-coverage.csv` 完整保留原审计的 M001–M389 共 389 条编号：每项区分实际候选源证据（条件投影、密封准备、typed draft、盘点、重建/重认证或未实施），列出旧端仍缺及 native/接收器需验内容，保留审计反例。所有末列均为「待验 / NO_ACTIVATION」：原来审计对每项的工作要求、现有代码候选和真实最终验收是三件事，不根据代码数量算完工百分比。新发现的 M148/M149 launch_count、旧 data_version 由同代 preferencesFlow 获取，作为来源历史数据，不改变目标 schema 或执行权限。

偏好补充：已知 16 个 SharedPreferences store 不再按任意字符串 key 猜测可携带值。按真实调用处规定键形与值类型（actor UUID、库 ID、计数、日期、窗口时分、来源 hash、信件 ID 集合、目录选择与读者样式等）；未知键和值留阻断。做梦历史库开关的 inverted legacy 布尔语义和各操作开关原值单独保留，显式归一为历史 DENIED/REAUTHORISE；初始伙伴只作历史身份，不得再触发默认直连；私密模型 pin 不进入备份。GitHub worker 任意异常/响应文本不迁为水位，只保留核验形态的 SHA。此仍不是新 app 的 active SharedPreferences 填充格式。

## 同代旧端草案整合验证
旧端单代编排 MigrationLegacyHomeDraft 将 detached Room、附件、39 个历史记录域、工作区/完整工具输出、旧非秘密配置/历史偏好、actor 单独受授权时的日记密包，按同一 MigrationFenceProof.generation 暂存并验证。释放旧家写闸后，仅对受信新端一次性配对信封输出分域草案及 OLD-HOME-DRAFT-1 明确 NOT_ACTIVATABLE 清单；所有独立组均要求同代、旧数据不重放。私密 actor 内层 key 独立随机，只在 receiver ciphertext 中包含 HOLD_KEY_UNTIL_ACTOR_AUTHORISED 描述，旧端生产入口没有实际 per-actor consent receiver，故不打开私密库，合成测试独立入口只用仿真资料。旧端 .snapshot 设备加密历史只解码内存和临时受信密封，无旧秘密文件平移；运行时事实去掉 active lease/resume claim，未知费用仍历史保留。工作区 rootfs 用户差异、远端挂载和过期工具输出的完整性尚待专门来源证明，绝不报告全部迁完。
