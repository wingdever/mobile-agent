# 运行端切换与传输适配规格

> 范围：手机 H5 如何把命令交给本机 core 或电脑 agent core，以及远程时手机自身能力的边界。
> 跨网可达与 L4 隧道见 `docs/remote-tunnel.md`；界面元素见 `docs/ui.md` 与 `docs/composer-strip.md`；当前实现见 `app/src/main/assets/web/js/core.js`、`remote.js`。

## 1 结构

手机 H5 只有一个调用入口 `App.call(fn, params, onEvent, callId)`，返回 Promise；事件按 `callId` 关联到对应调用，取消经 `App.stopCall(callId)`。

传输适配器有两个，接口同为 `call(request, onEvent)` 与 `cancel(callId)`：

| 适配器 | 对端 | 承载 |
|---|---|---|
| `BridgeTransport` | 本机 Kotlin core | JS Bridge 直连 `RuntimeHost`，无 HTTP |
| `RemoteClient` | 已配对电脑上的 agent | `POST /api/call` + SSE，双向 TLS 固定主机指纹；跨网经 L4 隧道 |

命令按归属显式分两组，不按正则逐条匹配：

- **core 命令**：`session.*`、`message.*`、`turn.*`、`interactions.*`、`chat.send`、`agent.*`、`workspace.*`、`control.*`。按当前运行端整体交给同一个适配器：本机时全部进 `BridgeTransport`，电脑时全部进 `RemoteClient`。
- **本机命令**：`config.*`、`config.providers.*`、`route.*`、`ui.command`、`asr.once`、`trash.list`、`memory.*`、`ideas.*`、`record.*`、`todo.*`、`voice.*`、`fs.read`、`app.storage`、`storage.access`、`models.capabilities`；以及不经 RPC 的 Bridge 方法（身份、联系人、群组、中继、交流、device-link、SSH、对外服务、远程主机管理、文件导入与目录选择）。始终走本机，属于手机自身能力与设置。

某端独有的命令由 `control.catalog` 决定显隐：H5 用 `App.offers` / `App.accepts` 判断，不以命令名推断另一端有没有实现。

## 2 运行端切换

`App.runtime.current` 为空表示本机，否则是已配对电脑的主机指纹。切换动作只改变运行端状态，随后整体重载 `control.catalog`、智能体、会话列表与电脑工作区，并新建空会话。

切换后所有 core 命令走同一适配器；打开历史会话时自动切到该会话所属运行端。一个会话只属于一个 core，不存在跨端会话或本机镜像。

电脑不在线时 core 命令失败并显示 `runtime-banner`，本机命令照常可用；连接恢复后按 `session.trajectory` 刷新当前会话。

## 3 主动发起访问

会话工具条的 `strip-device-chip` 是运行端切换的唯一入口，显示「本机」（Mobile）或「远程」（Remote），点击打开 `agent-picker`；面板列出「本机」与已配对电脑的具体名称，选中即切换 `App.runtime.current`，「添加电脑」进入手动地址与扫码配对。

地址入口填电脑地址，既可以是局域网 `IP:端口`（如 `192.168.1.5:18766`），也可以是跨网 L4 隧道入口 `host:port`；统一补 `https://`。点「连接」后 `remoteProbe` 读取主机指纹并展示供人工核对，核对一致再 `remotePair` 等待电脑上允许（120 秒）；或扫电脑显示的配对二维码 `{v, url, host, code}`（跨网时带 `tunnel`）一次完成。成功后写入 `hosts.json`，可设为当前运行端。

已有会话中点击 chip 只提示切换在新对话生效，不把当前会话的消息或草稿发往另一台电脑；切回本机或另一台电脑时新建空会话。

## 4 适配层职责

- 事件按 `callId` 路由到发起该调用的 Promise；`approval-request` 与 `control.confirm` 的 challenge 在适配层统一消费，业务代码只拿到最终结果。
- 取消：`App.stopCall(callId)` 调当前 core 适配器的 `cancel`；本机走 `chat.stop`，远程关闭该次 HTTP/SSE 连接，隧道连接保持复用。
- 流式判定以对端响应为准（`text/event-stream` 或 `core.rpc.isStreaming`），H5 不按命令名猜；两端帧形状一致。
- actor 由对端传输层注入：经 Bridge 调用为本机 UI，经远程为 `remote:<客户端指纹>`（见 `agent-specs/docs/v2/remote/auth.md`）；H5 不传 actor，也不从参数里读。

## 5 本机能力在远程下的呈现

设置、身份、联系人、群组、中继、交流、设备目录、ADB/device-link、SSH 与对外服务属于手机本身，入口保留且始终走本机；顶栏副标题与 `runtime-banner` 明确当前对话发往哪台电脑。

电脑没有的命令按 `control.catalog` 隐藏入口：灵感记忆、日常记录、语音转写、回收站、自动路由、界面助手、智能体编辑等；切回本机后恢复。

附件导入按运行端选择 `transport.importFile` 的实现：本机调 `window.Agent.importFile`，远程以 `POST /api/import` 上传到电脑；由附件入口决定，不混入命令分流。

## 6 与 agent UI 的对齐

agent 的 UI 通过单一 `core.rpc.handle(fn, params, {onEvent, onCancel, actor})` 入口接入 IPC、HTTP 与远程 HTTPS 三个传输（`core/transports/ipc.js`、`http.js`、`remote.js`、`ui/web/api.js`）。手机侧与之同构：`App.call` 对应 `AgentClient.call`，`BridgeTransport` / `RemoteClient` 对应 IPC / HTTP + Remote，`callId` 事件路由、取消与 challenge 确认一致。

差异是手机同时承载本机 core 与本机设备能力，因此额外保留「本机命令」一组；agent 的远程客户端已按 `ui` 同权，手机无需另外的权限模型。

## 7 改动清单

| 位置 | 内容 |
|---|---|
| `core.js` | 以显式 core 命令归属替代 `REMOTE_FNS` 正则；`App.call` 按运行端选适配器；统一 `callId` 事件路由、取消与 challenge 确认 |
| `RemoteClient.kt` | 实现与 `BridgeTransport` 一致的 `call` / `cancel` 契约，跨网路径沿用 `docs/remote-tunnel.md` |
| `remote.js` | 切换运行端后整体重载 catalog、智能体、会话与工作区；`agent-picker` 的「添加电脑」复用手动地址与扫码流程 |
| `composer.js` | 工具条渲染 `strip-device-chip` 并在点击时打开 `agent-picker` |
| `chat.js` / `sessions.js` | 远程下本机专属入口按 catalog 显隐；附件导入按运行端选实现 |
| `docs/ui.md` / `docs/composer-strip.md` | chip、地址入口与显隐描述 |
| `i18n.js` | 新增可见文案补英文 |

## 8 验收要点

- 切到电脑后，会话列表、新会话、发送与流式渲染、停止、重开历史、工具审批、重命名与删除全部走电脑；本机不再保存第二份会话真值。
- 切到电脑后，设置、身份、联系人、中继、设备目录、ADB、SSH 等本机能力照常可用且明确属于本机；电脑没有的入口隐藏，切回本机后恢复。
- 在会话页点 `strip-device-chip` 可添加电脑并主动发起访问：填 IP:端口或隧道入口、核对指纹、等待电脑允许后切到远程；已有会话中切换只在新对话生效。
- 电脑断线时 core 命令失败并提示 `runtime-banner`，本机设置仍可打开；恢复后刷新当前会话且不重放消息。
- 经 L4 隧道跨网访问时，上述行为与局域网直连一致。
