# 计划账目

## 当前阶段

协议面已与 agent-specs 对齐。当前进行运行时与渲染终端解耦改造：默认形态为进程内直连、无常驻服务；对外提供运行时作为可选能力。

## 目标形态

### 契约层

命令名为 agent 的 `<domain>.<verb>` 子集，请求形状为 `fn / params / callId`，事件形状为 `token / approval-request / result / error`。契约由 `RpcRequest`、`RpcRouter.handle`、`RpcEvent` 承载，`RpcRouter` 保持纯 Kotlin 函数，不依赖任何传输。远端命令面与本地一致。

### 运行时侧

`RuntimeHost` 在 Application 作用域持有 core 依赖图，对外暴露 `handle(request, emit)`。`DirectAdapter` 把 JS Bridge 调用接入该入口。`HttpAdapter` 为可选模块，按需创建，提供 RPC 与默认 H5 静态资源；其它前端经同一命令面接入，需 token 鉴权与 CORS 来源限制。前台 Service 仅在开启对外服务时启动，作为生命周期壳。

### 渲染侧

H5 以 `Transport.call(request, onEvent)` 为统一入口，事件以对象形式回调，UI 与帧处理不感知传输。`BridgeTransport` 为默认实现，经 `window.Agent.call` 连 `DirectAdapter`；`HttpTransport` 走 HTTP/SSE，可连本机 HttpAdapter 或远端服务。启动时由 Kotlin 注入运行模式与 baseURL。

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

### 其它

- 构建验证：配置 Android SDK 35 与 JDK 17，完成一次 assembleDebug。
- P2 端侧模型选型：1–3B 候选、量化方案、grammar 约束工具调用、云端优先切换；确定上下文长度与最低内存门槛。
- 目录树授权持久化与批量导出。

## 验收

### 解耦改造

- 默认启动无前台通知、无监听端口；应用退出后无残留进程与服务。
- 内置 H5 经 Bridge 完成一次联网对话与一次离线会话浏览，token 流式增量正常，工具审批弹层可用。
- 同一份 H5 切换 Transport 后，命令面、事件帧与界面行为一致。
- 开启对外服务后，另一渲染终端经 HTTP/SSE 完成一次对话，默认 H5 可访问；无 token 或来源不符的请求被拒绝。
- 构建通过，应用能在设备或模拟器完成一次联网对话与一次离线会话浏览。

### 其它

- P2 选型确定模型、量化、上下文长度与最低内存门槛，并给出接入方案。
- 目录树授权范围在应用重启后保留；批量导出覆盖所选文件。
