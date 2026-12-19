# InfoSET · Sol 桥梁（RUN-026）

此目录提供电脑端程序与合成测试。它需要一台已登录本人 ChatGPT 订阅的电脑，并且该电脑上的 Codex App Server 能启动指定的 gpt-5.6-sol 线程。已在 Codex CLI 0.179.0-alpha.5.1 验证临时线程和隔离动态工具。依赖实验接口，账号与模型可用性会变化。这个实现直接使用指定线程，未调用 Codex 桌面聊天中的 spawn_agent。

## 电脑端

1. 在你本人信任的电脑上准备 Python 3.10+、Codex CLI 和已有的 SSH 登录。确认非交互 SSH 使用的系统账号、Codex 订阅和你期望的账号一致。请勿发送登录令牌、同步 Codex 配置目录或开启公网代理。
2. 将审核过的同版 bridge.py、stdio_bridge.py 和对应系统的启动文件单独放在受信目录。Windows 使用 infoset-sol-bridge.cmd，要求 python 在 PATH 中。Unix 使用 infoset-sol-bridge，要求 python3 在 PATH 中，并给启动文件执行权限。确认该目录及 codex 命令可从非交互 SSH 的 PATH 找到。不要把整个可写工作区加入 PATH。
3. 手机侧必须显式指定已确认主机密钥的 SSH 配置。跳板机也需要已确认的密钥。每次召回单独打开无终端的 infoset-sol-bridge 命令，关闭后释放本条连接。不会修改现有 SSH 服务、后台安装程序或自动选取当前工作区。Android 界面和真机使用仍待接入验收。

主机能接触到发给它的指令、聊天原文和已授权的工具结果。启用前需确认目的地和账号。手机不接收 Codex 登录凭据。桥梁不使用额外 API Key，调用会消耗订阅额度。额度信号缺失、任一窗口用量达到 99% 或检测到额外点数时会停止。这些检查不能作为账单保证。

## 协议

标准输入输出每行一帧 UTF-8 JSON。单进程只接受一个 scope。不要把此进程作为通用 RPC 或网络服务。仅发送已经过 InfoSET 当前账号、助手、会话、分支及工具权限检查的数据。

- open 携带 instructions 和 tools，收到 starting 和 ready 后仍需等待端侧动画。开关不生成聊天消息。
- send 携带唯一 requestId、text 和可选 context。首轮可给 memorySummary、recentRaw，每轮可给 retrievedMemory、runtimeState。重发必须复用完全相同的帧，同进程仅缓存最近八个完整结果。断线不得自动重发。
- tool 携带 requestId、callId、name、arguments。调用方应走既有审批与执行路径，用 toolResult 回传对应编号和 approved。拒绝时不带正文。单轮最多八次，等待上限 60 秒。
- final 的 text 是单条已完成的最终答复。保留空白和换行。threadModel 来自线程元数据。仅保存可核对的来源与工具回执，不保存中间推理。
- error 或断线后阻止继续发送，禁止静默换模。close 释放会话，下一句才回默认 Brain。主动断开后忽略旧回包。

## 验证

在本目录运行 `python -B -m unittest -v`，默认全程离线。fixture.py 仅用于 ContractCheck.kt，以合成客户端替代 Codex，仍执行真实的协议、线程和工具处理代码。Kotlin 类需和应用中的 SolBridgeProtocol.kt 在同一个模块编译。

仅在明确要消耗本人订阅额度时才运行 `python -B smoke.py --subscription-turns 5`。该命令发送五轮合成消息，首轮调用测试工具，验证同线程、原文复述、去重和关闭。不连接真实信箱或私库。

### 共享运行层回环

- 以 Kotlin 2.3.21、JVM 17、kotlinx.serialization JSON 1.11.0、coroutines core 1.10.2 编译。SSH 组另需项目 workspace 的 SSH 实现、JSch 2.28.8、Apache SSHD core/common 2.20.1 和 SLF4J API。联调源文件与内部类型需在同一 Kotlin 模块。
- 两个独立入口位于 me.rerere.rikkahub.data.runtime 包，工作目录为 tools/sol_bridge，唯一参数为 Python 解释器绝对路径。ContractCheckKt 启动直接管道。SshContractCheckKt 使用本机临时端口、随机主机密钥和合成账号，分别测 SolBridgeLink 与 SolBridgeSession。后者需要同时编入前者，以及 app 的 SolBridgeProtocol、SolBridgeLink 和 SolBridgeSession。
- 接入时每次召回新建一个 SolBridgeSession。由同一串行调度器调用 open、animationFinished、send 和 close。传入读取实时身份的函数，避免捕获旧账号。用户切换目标、关闭或页面销毁时须取消待审批任务并关闭会话。禁止在工具回调里直接执行模型参数。回调缺省拒绝，执行前仍须走既有权限门。
