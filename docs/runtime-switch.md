# 设备访问与会话归属规格

> 范围：手机 H5 如何分别浏览各设备的会话、如何与单个会话持续对话，以及手机自身能力的边界。
> 跨网可达与 L4 隧道见 `docs/remote-tunnel.md`；界面元素见 `docs/ui.md` 与 `docs/composer-strip.md`；当前实现见 `app/src/main/assets/web/js/core.js`、`remote.js`。

## 1 两个访问面

设备分为「本机」与已配对电脑（以主机指纹标识）。手机 H5 同时维护两个彼此独立的访问面：

| 访问面 | 入口 | 调用 | 作用 |
|---|---|---|---|
| 会话发现 | 侧栏 `sidebar-device-chip` | 所选设备的 `session.list` | 只替换侧栏会话列表 |
| 持续对话 | 会话所属设备 | `session.create`、`session.trajectory`、`chat.send` 及事件流、`chat.stop` | 该会话的创建、历史回放与流式轮次 |

会话发现只决定侧栏展示哪台设备的会话，不影响当前聊天、能力目录、智能体候选、工作区选择或 composer strip 的待发设备。点侧栏里的某条会话时，才按该会话归属设备进入持续对话。

命令按归属显式分两组，不按正则逐条匹配：

- **core 命令**：`session.*`、`message.*`、`turn.*`、`interactions.*`、`chat.send`、`agent.*`、`workspace.*`、`control.*`。按当前对话的设备整体交给同一个适配器：本机进 `BridgeTransport`，电脑进 `RemoteClient`。
- **本机命令**：`config.*`、`config.providers.*`、`route.*`、`ui.command`、`asr.once`、`trash.list`、`memory.*`、`ideas.*`、`record.*`、`todo.*`、`voice.*`、`fs.read`、`app.storage`、`storage.access`、`models.capabilities`；以及不经 RPC 的 Bridge 方法（身份、联系人、群组、中继、交流、device-link、SSH、对外服务、远程主机管理、文件导入与目录选择）。始终走本机，属于手机自身能力与设置。

某端独有的命令由 `control.catalog` 决定显隐：H5 用 `App.offers` / `App.accepts` 判断，不以命令名推断另一端有没有实现。能力目录、智能体候选与电脑工作区按当前会话或待发设备加载。

## 2 设备状态与归属

- `App.browseDevice`：侧栏当前浏览设备，取值为 `""`（本机）或电脑指纹，持久化在 `localStorage` 的 `ui.browseDevice`，启动时恢复并拉取该设备的会话列表；忘记该电脑或关闭电脑功能时回到本机。只影响会话发现。
- `state.sessionDevice`：当前会话归属设备，打开会话时取该会话所属设备，新会话在首条消息发出时确定。
- `state.pendingDeviceSwitch`：composer strip 的待发设备，与 `state.pendingAgentSwitch` 同构。
- `App.deviceAgents`：按设备指纹记忆的智能体选择表（本机键为 `""`），持久化在 `localStorage` 的 `ui.deviceAgents`；无记录时本机默认「自动选择」，电脑默认主智能体。agent chip 从属于 device chip，设备变化时显示该设备记忆的智能体。
- 内部适配层 `App.runtime.current` 由对话侧驱动：打开会话或待发设备生效时指向目标设备；会话发现独立读取 `App.browseDevice`。

一个会话只属于一台设备，不存在跨设备会话或本机镜像。侧栏会话列表的每一行都带有所属设备，点开时按该设备建立持续对话，composer strip 显示同一设备。

## 3 侧栏设备 chip（会话发现）

`sidebar-device-chip` 位于侧栏顶部搜索框内左侧，仅占一个图标宽度（`#i-phone` / `#i-desktop`，带 `data-feature="remote"`），当前浏览设备名与离线状态写入 `aria-label` / `title`；离线时图标以危险色显示。

点击打开 `agent-picker`，列出「本机」与已配对电脑的具体名称，当前浏览项带勾；末项「＋ 添加电脑」进入手动地址与扫码配对。选中某设备只更新 `App.browseDevice` 并重新拉取该设备的 `session.list`，保留当前聊天与 composer strip 的待发设备，不重载能力目录、智能体与工作区。

该设备 `session.list` 返回的行都归属于该设备；侧栏按此标记每行归属，点开时按该归属进入持续对话。拉列表失败时侧栏 chip 图标变危险色、提示「未连接」，当前聊天照常可用。

## 4 composer strip 设备 chip（持续对话）

`strip-device-chip` 位于工具条首位，按当前会话或待发设备显示「本机」（Mobile）或「远程」（Remote），不附带设备名与 pending 后缀；具体目标设备名由 `pending-chat-hint` 给出。

- 新对话下点选设备即设为待发设备，agent chip 跟随为该设备记忆的智能体（不可用则回退默认），首条消息在该设备建立会话。
- 已有会话中点选只记 `state.pendingDeviceSwitch` 并保留草稿与当前会话，agent chip 同步显示目标设备记忆的智能体；下一条消息在新设备开新会话、按新设备重载能力目录与智能体。选回当前会话设备则取消设备与智能体两项 pending，agent chip 恢复原会话的智能体。
- 点击打开 `agent-picker`，列出「本机」与已配对电脑，也可从「＋ 添加电脑」进入手动地址与扫码配对。面板按当前会话设备与 pending 分别标示勾选。
- 用户在某设备下选择智能体时更新该设备的记忆值。发送时先按设备开新会话并加载该设备的能力目录与智能体，再校验待发 agent 在该设备是否存在，不存在则回退到该设备的主智能体，最后分派消息。
- `pendingDeviceSwitch` 或 `pendingAgentSwitch` 任一非空时，composer 上方显示一行「下一条消息将开新会话 · <设备> · <智能体>」与「撤销」；点「撤销」或两项 pending 都清空时提示条消失，草稿保留。
- 当前会话或待发设备连不上时显示 `runtime-banner`，strip chip 追加「未连接」并以危险色显示；连接恢复后按 `session.trajectory` 刷新当前会话，不重放消息。
- `strip-agent-btn` 弹出智能体列表时按显示设备拉取 `agent.list`：待发设备与当前会话设备不同时直达该电脑，列表只含该电脑的智能体，不显示本机智能体。

## 5 主动发起访问

地址入口填电脑地址，既可以是局域网 `IP:端口`（如 `192.168.1.5:18766`），也可以是跨网 L4 隧道入口 `host:port`；统一补 `https://`。点「连接」后 `remoteProbe` 读取主机指纹并展示供人工核对，核对一致再 `remotePair` 等待电脑上允许（120 秒）；或扫电脑显示的配对二维码 `{v, url, host, code}`（跨网时带 `tunnel`）一次完成。成功后写入 `hosts.json`，可在侧栏或 composer strip 的设备面板中选择。

## 6 适配层职责

- 事件按 `callId` 路由到发起该调用的 Promise；`approval-request` 与 `control.confirm` 的 challenge 在适配层统一消费，业务代码只拿到最终结果。
- 取消：`App.stopCall(callId)` 调当前对话设备的适配器 `cancel`；本机走 `chat.stop`，远程关闭该次 HTTP/SSE 连接，隧道连接保持复用。
- 流式判定以对端响应为准（`text/event-stream` 或 `core.rpc.isStreaming`），H5 不按命令名猜；两端帧形状一致。
- actor 由对端传输层注入：经 Bridge 调用为本机 UI，经远程为 `remote:<客户端指纹>`（见 `agent-specs/docs/v2/remote/auth.md`）；H5 不传 actor，也不从参数里读。

## 7 本机能力在远程对话下的呈现

设置、身份、联系人、群组、中继、交流、设备目录、ADB/device-link、SSH 与对外服务属于手机本身，入口保留且始终走本机；顶栏副标题与 `runtime-banner` 明确当前对话发往哪台电脑。

电脑没有的命令按 `control.catalog` 隐藏入口：灵感记忆、日常记录、语音转写、回收站、自动路由、界面助手、智能体编辑等；切到本机对话后恢复。

附件导入按对话设备选择 `transport.importFile` 的实现：本机调 `window.Agent.importFile`，远程以 `POST /api/import` 上传到电脑；由附件入口决定，不混入命令分流。

## 7.5 CodeBuddy 远端 runtime

除本机与已配对电脑外，配置了 `codebuddy-service` 时设备 chip 还多出单个 **CodeBuddy** 目标（`__codebuddy__`，`App.isCodebuddyDevice`）；它与其他电脑一样进入 `App.runtime.current`，`core.js` 的 `invoke` 对 CodeBuddy 目标分流到 `App.codebuddyCall` 适配层（`js/codebuddy.js`），而 `remoteCallOn` 只用于配对电脑。

- **agent chip**：适配层的 `agent.list` 返回 CodeBuddy 的各个实例（id `cb:<workspace_id>:<instance>`，名称取实例名），因此 agent chip 选的是 `kb-answer` / `work #1` / `server-audit` / `codebuddy-manager` 等实例，而不是设备；`session.create` 用当前实例的 `profile_id` 建会话，会话行的 `profile_id` 也映射回实例。
- **会话与消息**：`session.list` → `GET /sessions`（适配层把字符串会话 id 稳定哈希成数字以复用现有会话状态）；点会话在 `chat-page` 就地打开，`session.trajectory` → `GET /sessions/:id/events`，按事件重建回合（`user` 开轮、`text`/`reasoning` 按序归并、工具调用按 `toolCallId` 合并状态、`turn_end` 收尾），渲染形状与实时一致；`chat.send` → `POST /sessions/:id/prompt`，SSE `chat`/`chat_end` 帧映射为聊天页的 delta/reasoning/tool_call/tool_result/turn-end 事件；`chat.stop` → `POST /sessions/:id/cancel`；`session.delete` → `DELETE /sessions/:id?forget=1`。
- **工具载荷与补发**：工具调用行默认只显示事件流里的预览（名称、状态、参数/结果前缀），用户点开时才经原生桥调 `GET /sessions/:id/events/:seq/payload` 取输入/结果正文；实时期间记住最后收到的事件 `seq`，断线重连后以 `since=<seq>` 取回缺失事件再续接实时帧；`chat.send` 返回前也会按 `since` 补拉一次事件，确保 SSE 漏帧时回合完整。
- **输出分段与顺序**：一轮 CodeBuddy 输出在适配层按工具调用边界切分为多条 assistant 消息——每条消息由一段文本（含推理）和紧随其后的工具调用组成；工具调用之后再来文本或新的工具调用就另起一条 assistant 消息。实时流与历史回看使用同一分段规则，保持「文本 → 工具 → 文本 → 工具」与事件流 `seq` 一致，不把工具调用堆到回答末尾。
- **不适用项**：CodeBuddy runtime 没有电脑工作区，`strip-workspace-btn` 不显示；agent profile、route、approvals、workspace 等由适配层精简的 `control.catalog` 隐藏或返回空。
- **管理面**：连接/忘记、签到、剩余积分、实例增删、报告历史仍在 设置 › CodeBuddy（`codebuddy-page`），与作为 runtime 的 CodeBuddy 设备分离；`GET /api/quota` 提供剩余积分。
- **原生**：`CodebuddySettings` 用 Android Keystore 加密保存 service token，`CodebuddyClient` 固定首次连接时的 HTTPS 服务器证书公钥，`AgentBridge` 提供 `codebuddyState` / `codebuddyConnect` / `codebuddyForget` / `codebuddyRequest` / `codebuddySubscribe` / `codebuddyUnsubscribe`，token 不下发到 H5。

## 8 与 agent UI 的对齐

agent 的 UI 通过单一 `core.rpc.handle(fn, params, {onEvent, onCancel, actor})` 入口接入 IPC、HTTP 与远程 HTTPS 三个传输（`core/transports/ipc.js`、`http.js`、`remote.js`、`ui/web/api.js`）。手机侧与之同构：`App.call` 对应 `AgentClient.call`，`BridgeTransport` / `RemoteClient` 对应 IPC / HTTP + Remote，`callId` 事件路由、取消与 challenge 确认一致。

差异是手机同时承载本机 core 与本机设备能力，因此额外保留「本机命令」一组；agent 的远程客户端已按 `ui` 同权，手机无需另外的权限模型。

## 9 改动清单

| 位置 | 内容 |
|---|---|
| `core.js` | 显式 core 命令归属分组；`App.call` 按当前对话设备选适配器；统一 `callId` 事件路由、取消与 challenge 确认 |
| `RemoteClient.kt` | 实现与 `BridgeTransport` 一致的 `call` / `cancel` 契约，跨网路径沿用 `docs/remote-tunnel.md` |
| `remote/CodebuddyClient.kt`、`config/CodebuddySettings.kt` | CodeBuddy 服务的证书固定 HTTPS 客户端、SSE 订阅与 Keystore 加密 token |
| `assets/web/js/codebuddy.js` | CodeBuddy runtime 适配层（session/chat 映射）与设置页管理控制台 |
| `remote.js` | 侧栏浏览设备与对话设备状态分开维护；`agent-picker` 的设备面板与工作区面板复用；手动地址与扫码流程 |
| `sessions.js` | 会话行带归属设备；会话发现读 `App.browseDevice`，打开会话时按归属设备进入持续对话 |
| `composer.js` / `chat.js` | `strip-device-chip` 显示当前会话设备与 pending 状态；发送时消费 `pendingDeviceSwitch` 并校验待发 agent |
| `docs/ui.md` / `docs/composer-strip.md` | 两个 chip、地址入口与显隐描述 |
| `i18n.js` | 新增可见文案补英文 |

## 10 验收要点

- 侧栏 `sidebar-device-chip` 选本机或某台电脑时只换侧栏会话列表；当前聊天、能力目录、智能体候选、工作区选择与 composer strip 显示都不变。
- 点侧栏里属于某台电脑的会话，历史与后续流式轮次都走该电脑，composer strip 显示该电脑名；点属于本机的会话则走本机。
- 侧栏浏览设备连不上时侧栏 chip 图标变危险色并提示「未连接」，当前聊天照常可用。
- 新对话下点 `strip-device-chip` 选电脑后首条消息发往该电脑，agent chip 显示该电脑上次选的智能体；已有会话中点选只记 pending 并保留草稿，下一条消息在新电脑开新会话，选回当前设备恢复原会话 agent 并取消 pending。
- 各设备记住自己上次选的 agent，切到另一台设备再切回来时 agent chip 恢复该设备的值；待发设备与待发 agent 并存时按设备开新会话并校验该设备的智能体，目标设备没有该智能体时回退到主智能体。
- pending 期间 composer 上方显示「下一条消息将开新会话 · <设备> · <智能体>」与「撤销」；点「撤销」恢复原会话 agent、清空两项 pending 并保留草稿，提示条消失。
- 当前会话或待发设备连不上时显示 `runtime-banner`，恢复后刷新当前会话且不重放消息。
- 会话归属电脑时，发送与流式渲染、停止、重开历史、工具审批、重命名与删除全部走该电脑；本机不再保存第二份会话真值。
- 设置、身份、联系人、中继、设备目录、ADB、SSH 等本机能力照常可用且明确属于本机；电脑没有的入口按该设备 catalog 隐藏，切回本机对话后恢复。
- 在设备面板中填 IP:端口或隧道入口、核对指纹、等待电脑允许后可从侧栏或 strip 选取；已有会话中点 strip chip 只在新对话生效。
- 主机指纹不符时拒绝连接并提示 `host_changed`；经 L4 隧道跨网访问时上述行为与局域网直连一致。
