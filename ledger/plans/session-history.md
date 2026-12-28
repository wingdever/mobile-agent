# 计划账目

## 当前阶段

协议面与会话历史语义已与 agent-specs 对齐。当前进行运行时与渲染终端解耦改造：默认形态为进程内直连、无常驻服务；对外提供运行时作为可选能力。

## 目标形态

### 契约层

命令名为 agent 的 `<domain>.<verb>` 子集，请求形状为 `fn / params / callId`，事件形状为 `token / approval-request / result / error`，另有与 agent 同名同形的 `reasoning / system-prompt / step-start / tool_call / tool_result / turn-end`（agent-specs `docs/v1/rpc/events.md`）。契约由 `RpcRequest`、`RpcRouter.handle`（委托 `RpcRegistry`）、`RpcEvent` 承载，保持纯 Kotlin，不依赖任何传输。远端命令面与本地一致。

`chat.send` 的 `messages` 只承载本轮输入（最后一条 `user`），省略时从当前尾巴指向的用户消息之后生成回复；历史由运行时从本地消息链回放，结果为 assistant 消息对象并附 `tail_message_id` / `last_user_message_id`。`session.discard` 标废弃旧尾巴，`session.branch` 从用户消息分出新尾巴，重新生成由此复用用户输入。压缩用独立的 `compaction_anchors` 表按 `covers_until_message_id` 截断回放；契约见 `docs/conversation/message-chain.md`。

### 运行时侧

`RuntimeHost` 在 Application 作用域持有 core 依赖图，对外暴露 `handle(request, emit)`。`DirectAdapter` 把 JS Bridge 调用接入该入口。`HttpAdapter` 为可选模块，按需创建，提供 RPC 与默认 H5 静态资源；其它前端经同一命令面接入，需 token 鉴权与 CORS 来源限制。前台 Service 仅在开启对外服务时启动，作为生命周期壳。

`AgentCore` 沿会话尾巴的 `prev_message_id` 回放本地消息链作为模型历史，assistant 的工具调用从 `calls` 表还原；轮次与步骤由消息上的分组字段投影，工具循环中的后续请求另起 step。Room 表为 `sessions` / `messages` / `compaction_anchors` / `calls` / `routes` / `workspaces`；assistant 的思考正文存 `messages.thought`，`session.trajectory` 与 `message.list` 返回该字段供历史渲染，不进入模型请求。

### 渲染侧

H5 以 `Transport.call(request, onEvent)` 为统一入口，事件以对象形式回调，UI 与帧处理不感知传输。`BridgeTransport` 为默认实现，经 `window.Agent.call` 连 `DirectAdapter`；`HttpTransport` 走 HTTP/SSE，可连本机 HttpAdapter 或远端服务。启动时由 Kotlin 注入运行模式与 baseURL。

H5 只持有当前显示用的消息，不缓存完整历史；发送时只提交本轮输入，重生成时省略 `messages`；新会话先 `session.create` 取得 `id`（自动选择的由 `routed` 事件给出），回复正文取结果的 `content` 字段。重开会话用 `session.trajectory`，读到的会话行、消息行与调用行均为 agent 的形状，消息行保留 `id` 供重生成分叉。

### 模式切换

- 默认模式：启动时不启 HTTP、不起前台服务、不申请通知权限、无 `SERVER_READY` 广播与 WebView 加载重试；WebView 加载内置 H5；关闭应用即结束进程，无残留后台服务。
- 对外服务模式：显式开启后启动 HttpAdapter 与前台 Service；默认 H5 由 assets 提供，其它前端经 HTTP/SSE 接入。

## 任务

### 运行时与渲染解耦

- 抽取 `RuntimeHost`：把 core 依赖图从 `AgentService` 迁到 Application 作用域，暴露 `handle(request, emit)`。
- 实现 `DirectAdapter` 与 JS Bridge 注册；Kotlin 事件回调经 `evaluateJavascript` 注入 H5。
- H5 抽取 `Transport` 接口及 `BridgeTransport`、`HttpTransport` 两个实现；`app.js` 只改调用层，事件帧处理与界面不变。
- H5 加载改为 `file:///android_asset` 或 `WebViewAssetLoader`，移除就绪广播与加载重试。
- 把 `LoopbackServer` 改为按需创建的 `HttpAdapter`，保留默认 H5 静态资源与 RPC，增加 token 鉴权、CORS 头与来源限制；从默认启动路径移除 `AgentService`、通知渠道与 `POST_NOTIFICATIONS` 申请。
- 增加对外服务开关与持久化设置，开启时才拉起前台 Service。
- 限制 WebView 导航到内置 H5 来源之外，避免 Bridge 暴露给外部页面。

### 会话历史

- 建立契约测试，覆盖本地 surface 回放、`tool_calls` / `tool` 按 `call_id` 配对、`chat.send` 结果形状与 bare 透传。
- 设备上验证多轮对话后重启应用，模型继续收到完整历史，工具调用与结果可从 `calls` 表恢复。

### 其它

- 构建验证：配置 Android SDK 35 与 JDK 17，完成一次 assembleDebug。
- 端侧兜底模型选型：1–3B 候选、量化方案、grammar 约束工具调用、云端优先切换；确定上下文长度与最低内存门槛。
- 目录树授权持久化与批量导出。

## 验收

### 解耦改造

- 默认启动无前台通知、无监听端口；应用退出后无残留进程与服务。
- 内置 H5 经 Bridge 完成一次联网对话与一次离线会话浏览，token 流式增量正常，工具审批弹层可用。
- 同一份 H5 切换 Transport 后，命令面、事件帧与界面行为一致。
- 开启对外服务后，另一渲染终端经 HTTP/SSE 完成一次对话，默认 H5 可访问；无 token 或来源不符的请求被拒绝。
- 构建通过，应用能在设备或模拟器完成一次联网对话与一次离线会话浏览。

### 会话历史

- 同一会话连续多轮后，数据库里的 `user` 消息不重复，`tool_calls` 与 `tool` 结果成对且按 `call_id` 对应。
- 重启应用后经 `session.list` 与 `session.trajectory` 恢复会话，模型收到的历史与重启前一致；H5 提交的请求只含本轮输入。
- 工具调用触发的 follow-up 请求另起 step，`session.trajectory` 按 turn → step 返回消息行与调用行，`message.list` 按 step 返回消息行。

### 其它

- 端侧兜底选型确定模型、量化、上下文长度与最低内存门槛，并给出接入方案。
- 目录树授权范围在应用重启后保留；批量导出覆盖所选文件。
