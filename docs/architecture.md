# mobile-agent 架构

## 壳层

- Activity 承载 WebView，加载内置 H5，并注册 JS Bridge；文件选择走系统文档选择器。
- 前台 Service 只在显式开启对外服务时启动，持有 HttpAdapter；默认模式不启动，关闭应用即结束进程。
- 网络安全配置放行 localhost 明文流量（API 28–36 必需；API 37+ 系统对 localhost 隐式放行）。
- 不用 Compose、PTY、内置浏览器与 MCP stdio。

## 传输层

- 契约固定为 `RpcRequest(fn, params, callId)` 与 `RpcEvent` 的 `token / approval-request / result / error`。
- 渲染端 `Transport` 可替换：`BridgeTransport` 默认走 JS Bridge，`HttpTransport` 走 HTTP/SSE，可连本机 HttpAdapter 或远端服务。
- 运行时入站可替换：`DirectAdapter` 直连 `RuntimeHost`，`HttpAdapter` 按需提供 RPC 与默认 H5；两者共用同一 `RpcRouter`。
- 远端命令面与本地一致；H5 的帧处理与 UI 不感知传输差异。

## core 层

- Kotlin 实现会话/轮次/step 状态机、模型调用与工具执行。
- 命令名照搬 agent 的 `<domain>.<verb>` 子集，参数与事件形状遵循 agent-specs。
- 模型接入按 agent 的 provider 注册表实现；鉴权为 Bearer Token。
- 权限判定读 App 私有目录中的配置副本；首次启动从内置模板生成。

## 存储层

- Room 持久化 session / turn / message，逻辑字段与关系对齐 agent，表结构自行设计。
- App 私有目录作为 workspace，应用内自由读写。
- 用户文件通过系统文档选择器按需导入 workspace；目录树授权持久化尚未实现。

## 模型层

- P1 只走云端 provider。
- P2 接入 1–3B 端侧模型，云端优先、离线兜底；用 grammar 约束输出以支持工具调用；管理模型加载、卸载与内存压力。
