# 远程与 agent 展开会话：现状调查

> 范围：手机与电脑上的 agent 展开用户对话的命令、事件与交互链路，以及 agent 端、契约层与参考项目的现状。
> 性质：现状调查，不是界面或实现规格。当前契约见 `arch.md`、`docs/ui.md`、`docs/composer-strip.md` 与 `ledger/plans/remote-agent.md`。

## 1 结论

- 目标功能的主干已具备：手机配对电脑后切换运行端，取电脑的 agent 与工作区，创建会话，以 SSE 接收 `chat.send` 事件流，按本机同一套聊天界面完成用户对话。
- 与「像本机一样完整对话」的差距集中在交互与可靠性：生成中不能插话或排队；远程提问与计划审阅未接入；断线后发送失败、草稿不保留、不重连；无后台通知；仅同局域网可达。
- agent 端已实现远程访问与 subagent 委派，但远程命令面没有会话事件订阅与按会话中断，也没有把委派父子关系暴露为 RPC。
- 参考 `ccch1mneyyy/dsh-Go` 时，可借鉴的是对话中干预、提问与授权卡、断线恢复与过程折叠；传输层与本机引擎不照搬，本端已有自己的配对、双向 TLS 与身份/中继体系。
- 参考 `liguobao/ds-harness-remote` 时，最贴近目标的是「手机作为 Host 原生窗口 + 常驻双向事件流」的形态：客户端切到 Host 的原生 API，不维护第二份会话真值；事件以流承载，断线后重开流并重读历史基线。账号 membership 与服务端分发公钥不照搬，其协议绑定 DSH 的 Typert carrier，不能直接复用于本端 `agent`。
- 本文的「展开会话」指手机与电脑 agent 的用户对话。agent 自身的 subagent 委派与子会话树不在范围内。

## 2 本端现状

### 2.1 运行端与会话归属

当前运行端存在 Kotlin 侧 `filesDir/remote/hosts.json`，取值为「本机」或某台已配对电脑的主机指纹（`arch.md` §5.1、`docs/ui.md` 的 `runtime-switch`）。切换运行端后重新读取 `control.catalog`、智能体、会话列表与电脑工作区，并新建空会话；打开历史会话时自动切到该会话所属的运行端（`ledger/plans/remote-agent.md` §1–2、`remote.js:80-89`）。

侧栏会话列表在当前运行端为电脑时按工作区分组（`sessions.js:104-110`）；`sessionView` 读取 `workspace_id`，不保留 `kind`（`sessions.js:287-291`）。`composer-strip` 在远程端显示 `strip-workspace-btn` 与 `strip-device-status`，已有会话中工作区按钮禁用（`docs/composer-strip.md` §3.7–3.8）。

### 2.2 命令分流与事件推送

H5 的 `call()` 按 `App.runsRemotely(fn)` 分流：`session.*`、`message.*`、`turn.*`、`interactions.*`、`chat.send`、`agent.list/get`、`workspace.list`、`control.catalog/describe` 走 `remoteCall`，其余设置、文件、笔记、记录、语音等留在本机（`core.js:236-265`）。

`remoteCall` 经 `window.Agent.remoteCall` 进入 `RemoteClient`：OkHttp 以 Keystore ECDSA P-256 客户端证书握手，`PinningTrustManager` 只信任配对时记下的主机指纹，向电脑的 `POST /api/call` 发送 JSON 或读取 SSE，逐帧把事件回调给 H5（`RemoteClient.kt:42-119`）。连不上报 `offline`，主机指纹不符报 `host_changed`（`RemoteClient.kt:78-84`）。停止轮次的方式是关闭该次 HTTP 连接（`RemoteClient.kt:117-119`、`core.js:267-272`）。

### 2.3 用户对话链路

| 步骤 | 入口 | 行为 |
|---|---|---|
| 选 agent | 智能体页卡片或工具条 `strip-agent-btn` | `agent.list` 取电脑的 agent；点卡片调 `newAgentSession`，远程时本机专属 agent 被拦下（`agents.js:160-161`、`sessions.js:469-479`）；已有会话中切离原 agent 后下一条消息开新会话（`composer.js:145-153`、`chat.js:34-45`） |
| 选工作区 | `strip-workspace-btn` / `remote-chip` | `workspace.list` 按电脑记住选择；新会话必选（`remote.js:155-204`） |
| 建会话 | `chat.js:116-131` | 首条消息时 `session.create {payload: {name, profile_id, workspace_id}}`；自动选择则随 `routed` 事件取得会话 id |
| 发消息与渲染 | `chat.js:132` 起 | `chat.send` 消费 `routed`、`step-start`、`step-done`、`turn-end`、`stats`、`reasoning`、`token`、`tool_calls`、`tool_call`、`tool_result`、`result`、`error`、`approval-request`；工具审批弹层走 `control.confirm` |
| 重开历史 | `session.trajectory` | 与本机同一渲染；只显示 `source=user` 的用户消息，工具调用按 `reply_id` 归到对应回复 |

### 2.4 已知缺口

| 领域 | 现状 | 依据 |
|---|---|---|
| 生成中干预 | `state.busy` 时发送直接返回，只有 `stop-btn` 停止并保留已生成内容 | `chat.js:30`、`docs/ui.md` 的 `send-btn` / `stop-btn` |
| 远程提问与计划审阅 | 工具确认之外未接入 | `ledger/plans/remote-agent.md` §10 |
| 断线与在途恢复 | 断线显示 `runtime-banner`，消息照常发出并显示失败，发送按钮不置灰、草稿不保留；无重连续接 | `ledger/plans/remote-agent.md` §10、`docs/ui.md` 的 `runtime-banner`、`remote.js:240-249` |
| 后台通知 | 未做 | `ledger/roadmap.md` §R |
| 网络可达性 | 仅同局域网或 USB 端口转发 | `ledger/plans/remote-agent.md` §4、`ledger/status.md` 未决问题 |
| 真机联调 | 局域网真机扫码联调未做；已用临时 agent 经 `adb reverse` 端到端验证 | `ledger/roadmap.md` §R、`ledger/plans/remote-agent.md` §10 |
| 智能体编辑 | 远程时卡片长按编辑禁用 | `agents.js:161` |

## 3 agent 端与契约

### 3.1 远程访问

agent 的远程监听默认关闭，`remote.enabled` 开关即起停，端口默认 `18766`（`docs/runtime/remote-access.md` §1）。证书与授权记录在 `user/remote/`，主机私钥为 ECDSA P-256，指纹取 SPKI SHA-256，重启重签证书不改变指纹（§2）。TLS 握手要求客户端证书，指纹在 `authorized_keys` 中即以 `remote:<指纹>` 身份获得与本机 UI 同权；不在其中只能调 `remote.pair`（§3）。配对支持二维码一次性配对码与 120 秒等待本机允许两种流程（§4）。

远程面没有会话事件订阅通道；配对请求由 UI 每 3 秒轮询 `remote.status` 发现（§5）。

### 3.2 会话与委派能力边界

`session.list` 直读 `sessions` 表，返回行含 `kind`（`normal` / `subagent`），不含父子关系字段（`core/storage/repositories/conversation.js:22-30`、`core/rpc/handlers/storage.js:39-46`）。`subagents` 表的 `(par_sess_id, sub_sess_id, agent_name)` 只在存储与内部工具层，未通过 RPC 暴露（`core/control-plane/policy.js:359-378`）。

`subagent` / `subagent_fork` 是 agent 内含的委派能力：子会话为持久会话，事件发往自己的轨迹、不并入父会话流，结束后以结算通知回灌父会话；子代理权限门钉死为不自动弹审批、ask 档直接拒绝（`docs/agents/subagent.md` §1、§3、§4）。会话树与 fork 继承见 `docs/foundation/storage/session-tree.md`。

### 3.3 契约层

`agent-specs/docs/v1/rpc/commands.md` 规定客户端读会话的四步为 `session.list`、`session.trajectory`、`session.create`、`chat.send`，两端形状一致；实体行用下划线字段，事件与控制字段用驼峰；实现可加字段，不改已有字段的名字与含义。能力发现经 `control.catalog {withParams: true}`，客户端用一端独有命令或参数前先查目录。远程认证契约见 `agent-specs/docs/v2/remote/auth.md`。

## 4 参考项目

### 4.1 dsh-Go

来源：`ccch1mneyyy/dsh-Go` 的 `README.en.md`、`docs/guide/zh/01-chat.md` 与 `docs/guide/zh/03-engine-hosts.md`。

#### 4.1.1 主机与会话组织

对话、工作区与插件属于各自主机。打开 App 时连回上次使用的主机，可关闭「连接上次使用的主机」；切换主机从对话列表底部进入，列表随之换成目标主机的对话。首次启动可选「本机」「远程主机」或仅角色聊天，远程主机模式不安装本机引擎。同一段对话可在原生界面与官方网页版之间切换，重新打开沿用上次使用的界面。

#### 4.1.2 事件与对话干预

AI 生成时可直接发送即「插话」，不打断当前任务，AI 下一步会看到；长按发送键另选「中断并发送」或「排队」（本轮结束后发送）。插话与排队消息显示在对话底部，可立即发送、改为插话或撤回。输入为空时生成中的发送键变为停止键，停止后自动开始排队消息。多步任务时输入框上方出现时间线进度条，可查看任务树状态，部分主机支持暂停、恢复与留言；已完成的步骤折叠成一行。

提问卡支持选项或直接自写回答，回答后保留「已回答」回执；授权卡核对命令、文件和原因后允许本次或拒绝，也可对本对话自动允许。权限胶囊常显在输入框上方。

#### 4.1.3 断线与恢复

主机重启且对话停在半路时，重新连上后顶部出现「重启后恢复」横幅，可一键全部接着做或勾选要继续的对话。弱网有连接状态提示与加载失败退避重试，实时流式转发。Android 上远程会话运行在独立 Service。

#### 4.1.4 传输与历史

远程连接有 SSH（托管 DSH 或已有 DSH 实例，主机指纹核验）与 DSH Remote（端到端加密、扫码配对、LAN/P2P → TURN → Relay 自动回落，显示实际路径与延迟）两条路径。远程主机可选「精简历史」，把历史工具参数与输出转为摘要以减少传输量，正文、实时回复与审批不变。

### 4.2 DSH Remote

来源：`liguobao/ds-harness-remote` 的 `README.zh.md`、`docs/protocol.md`、`docs/network.md` 与 `docs/end-to-end-encryption.md`。

#### 4.2.1 定位与分层

DSH Remote 是部署在 Host 上的远程插件与线协议，把手机、网页、另一台电脑变成同一个 Harness 实例的原生窗口，Host 不监听公网端口。分层为 REST（账号登录、设备注册、presence、短期 TURN 凭据）→ Control WSS（hello 与 capability 协商、WebRTC signaling、Noise 握手、Relay 路由）→ Secure Channel（`Noise_IK_25519_ChaChaPoly_SHA256`）→ 业务隧道（官方 Typert Remote 的 `harness.remote.call`、`stream.open`、`frame`、`stream.closed`，Host 用固定 allowlist 限制可调用的原生 endpoint）。Control frame 不得包含业务明文，Server 与 Relay 只搬运密文。

#### 4.2.2 会话归属与事件流

客户端切换到所选 Host 的原生 Harness API，工作区、工具与权限流程留在 Host，不另维护第二份会话存储或通用事件回放缓冲。安全通道内 `rpc.request`、`rpc.response`、`rpc.error`、`event` 四类消息承载长连接流：token、工具进度、审批与提问都经 `harness.remote.frame` 推送，流结束发 `harness.remote.stream.closed`。多个客户端可同时连接同一 Host，RPC 与流按连接隔离。

#### 4.2.3 传输与信任

Host 与 Client 各自建立到 Server 的出站 WSS，按 `LAN → P2P → TURN → Relay` 选路；WebRTC DataChannel 不可用或失败时回落到加密的 WebSocket Relay。所有路径承载同一份 Noise 密文，握手 prologue 绑定协议版本、`connectionId` 与双方 `deviceId`。连接授权同时要求 Server 的同账号 membership 与本地固定的 X25519 identity key；已知设备公钥变化默认拒绝。首次公钥分发依赖服务端账号管理，服务端是首次授权的信任源。

#### 4.2.4 断线与恢复

连接断开后清理该连接的 RPC、stream、transfer 与待答句柄；重连重新校验 membership 与固定公钥、重新选路与握手，再由 Harness UI 重开 stream、读取 history baseline，不重放结果未知的 mutation，也不自动重发 Prompt、审批或终端输入。移动端保留已选设备与会话，Android 在后台按有界随机预算重试，前台先做只读健康探测再重连；订阅中断时只重建中断的订阅，旧订阅的审批与提问不能在新订阅上代答。

## 5 对照与待决策

### 5.1 交互与传输对照

| 维度 | 本端现状 | dsh-Go 对应设计 | 待决策 |
|---|---|---|---|
| 生成中对话 | 忙碌时禁止发送 | 插话、排队、中断并发送 | 是否引入插话与排队，以及本端事件流能否承载在途输入 |
| 提问与授权 | 仅工具审批弹层 | 提问卡、授权卡、本对话自动允许 | 是否接入 `interactions.*` 与计划审阅，以及远程审批的呈现方式 |
| 断线恢复 | 提示失败、草稿不保留 | 重启后恢复横幅、退避重试、在途接续 | 草稿保留、重连策略、在途轮次刷新与恢复范围 |
| 过程呈现 | 工具调用折叠块、思考块 | 时间线进度条、步骤折叠成一行 | 是否在工具条或消息区增加进度呈现 |
| 通知 | 无后台通知 | 远程会话独立 Service | 后台通知与前台服务是否纳入 |
| 传输 | 双向 TLS 固定指纹，局域网直连 | SSH、DSH Remote（P2P/Relay） | 是否扩展跨网可达，以及复用本端身份/中继还是另设通道 |
| 历史传输 | 全量 `session.trajectory` | 可选精简历史 | 大会话是否需要摘要传输 |

本端与 dsh-Go 的认证模型不同：本端配对密钥与用户身份密钥分离，另有 U/N 身份与中继体系；dsh-Go 的 SSH 登录凭据与 DSH Remote 账号登录不直接适用。事件链路的扩展需同时核对 agent 的 `control.catalog` 与 `agent-specs` 的既有事件形状。

### 5.2 形态层取舍

| 维度 | 本端现状 | DSH Remote 形态 | 本端约束 |
|---|---|---|---|
| 会话真值 | 本机 core 与所连电脑各有一套，H5 按运行端切换 | 只有 Host 一份，客户端是原生窗口 | 本机运行时仍需保留，不能改成纯远程客户端 |
| 事件通道 | 每次 `chat.send` 一条 SSE，随请求结束 | 常驻安全通道上的双向 `call` / `stream` / `event` | 需在 agent 远程面增加订阅与流生命周期，并核对 `agent-specs` |
| 在途与审批 | 只消费本次调用的帧，看不到别处发起的轮次 | 多客户端按连接隔离，审批与提问经流实时推送 | 目标形态决定是否放弃当前命令分流 |
| 跨网与重连 | 局域网直连，断线即失败 | Host 出站、四级选路、重开流并重读历史基线 | 可复用本端身份/中继体系，不引入中心账号 |

远程目标形态有三个候选：按窗口模型建立常驻双向事件流并同步扩展 agent 远程面；保留现有命令分流，仅把单次 SSE 升级为可订阅的流；交互与命令面不变，只扩展跨网传输。
