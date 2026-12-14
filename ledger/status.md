# 状态账目

## 当前形态

Android 本地客户端，P1 最小可用版本与 agent-specs 的协议层及会话历史语义对齐，源码位于 `app/src/main`。使用 JDK 17 + Android SDK 35 完成一次 assembleDebug。

Kotlin 实现会话 / 轮次 / step 状态机、provider 注册表、OpenAI 兼容流式调用、fs 工具与权限门控；Room 版本 4，表为 `sessions` / `turns` / `steps` / `messages` / `calls`。`AgentCore` 从本地 surface 回放历史，调用方只提交本轮输入；assistant 的工具调用落 `calls` 表、思考正文落 `messages.thought` 并经 `message.list` 回传，工具循环中的后续模型请求另起 step；`chat.send` 返回 assistant 消息对象。

自绘 H5 经 WebView 呈现，只渲染并提交本轮输入，从 `session.list` 获取 `sessionId`。运行时与渲染端传输可替换：默认经 JS Bridge 直连、无 HTTP 与前台服务，按需可开启 HttpAdapter 对外提供运行时；远端命令面与本地一致。审批采用 challenge，provider 配置经独立命令读写，文件面板保留读取与导入。

## 未决问题

- 目录树授权持久化与批量导出。
- 在设备上验证 Bridge 模式对话、对外服务模式与多轮历史恢复。
- 契约测试覆盖历史回放、工具调用配对与 bare 透传。
- Flutter 客户端的实现形态与仓库落点。
- P2 端侧模型的选型、量化、上下文长度与最低内存门槛。
