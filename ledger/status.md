# 状态账目

## 当前形态

Android 本地客户端，P1 最小可用版本与 agent-specs 的协议层及会话历史语义对齐，源码位于 `app/src/main`。使用 JDK 17 + Android SDK 35 完成一次 assembleDebug。

Kotlin 实现会话 / 轮次 / step 状态机、provider 注册表、OpenAI 兼容流式调用、工具与权限门控；Room 版本 12，会话侧表为 `sessions` / `workspaces` / `turns` / `steps` / `messages` / `calls` / `routes`，另有 `notes` / `records` / `voice_records`，DAO 按领域拆为 `ChatDao` / `NoteDao` / `RecordDao` / `VoiceDao`。RPC 命令经 `RpcRegistry` 按领域登记（`rpc/commands/`），`control.catalog` 列出它们；错误带 `code`（`rpc/RpcError.kt`，与 agent 同表）。`chat.send` 只认 agent 的参数名加 `search`、`uiCommands` 两个扩展，H5 先查 catalog 再发扩展参数。可把会话交给已配对电脑上的 agent 运行（`remote/`：Keystore 密钥、双向 TLS 固定主机指纹、扫码或手动配对；H5 侧栏切换运行端），已用临时 agent 经 USB 端口转发在真机上端到端验证。`AgentCore` 从本地 surface 回放历史，调用方只提交本轮输入；assistant 的工具调用落 `calls` 表、思考正文落 `messages.thought` 并经 `session.trajectory` / `message.list` 回传，工具循环中的后续模型请求另起 step；`chat.send` 返回 assistant 消息对象。

自绘 H5 经 WebView 呈现，只渲染并提交本轮输入；新会话先经 `session.create` 取得 `id`（自动选择的经 `routed` 事件），重开会话经 `session.trajectory` 一次取回整个会话。运行时与渲染端传输可替换：默认经 JS Bridge 直连、无 HTTP 与前台服务，按需可开启 HttpAdapter 对外提供运行时；远端命令面与本地一致。审批采用 challenge，provider 配置经独立命令读写，文件面板保留读取与导入。

与 agent 的对齐以 agent-specs 为准：两端共有的命令（`chat.send`、`session.*`、`agent.*`、`config.*` 等）与事件（`token`、`reasoning`、`tool_call`、`tool_result`、`turn-end` 等）用 agent 的名字与形状；本端对外的全部命令、事件与工具列在 agent-specs `fixtures/v1/impl/mobile-agent.json`。

## 未决问题

- 目录树授权持久化与批量导出。
- 在设备上验证 Bridge 模式对话、对外服务模式与多轮历史恢复；以及改用 agent 名字后的事件（`tool_call`/`tool_result`/`system-prompt`）与命令（`session.delete/update/restore`、`agent.upsert`）。
- 契约测试覆盖历史回放、工具调用配对与 bare 透传。
- 远程控制的局域网真机扫码联调、远程审批与断线重连。
- P2 端侧模型的选型、量化、上下文长度与最低内存门槛。
