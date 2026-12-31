# mobile-agent 架构

移动端智能代理：本地运行时（需接入模型端点），并支持与计算机上的智能体运行时以及各种其它服务联通。与 agent 按 agent-specs 对齐语义，不共用代码。运行时与渲染端通过可替换的传输模块连接，契约固定、传输可插拔。

## 0. 生态位置

agent、agent-specs、mobile-agent 是一个生态：

- **agent**：桌面 Node 实现，事实来源。
- **agent-specs**：跨实现约定，只存约定与测试向量，不存代码。
- **mobile-agent**：本仓库，在手机上本地运行 agent 语义的子集；同时是 device-link 的设备端（agent 的 `phone_*` 工具经它操作手机）。

两端不共用代码，靠约定对齐，按两个目的划界：一个客户端能驱动任一运行时（会话、命令、事件、审批、配置），以及两个运行时之间互联（device-link）。

| 约定 | agent-specs 位置 | 本仓库对应 |
|---|---|---|
| RPC 命令 | `docs/v1/rpc/commands.md` | `RpcRouter`（§6） |
| 事件 | `docs/v1/rpc/events.md` | `TurnRunner` 发出、`js/chat.js` 消费 |
| 会话模型与历史 | `docs/v1/model/` | `ConversationStore`、`ChatDao`（§7） |
| Agent Profile | `docs/v1/config/agents.md` | `agents/`（§6.1） |
| provider 与权限 | `docs/v1/config/` | `ProviderRegistry`、`PermissionGate` |
| 模型工具 | `docs/v1/tools/` | `assets/tools/` |
| 设备互联 | `docs/v1/device-link/` | `devicelink/`（§6.2） |

本仓库对外暴露的全部命令、事件与工具列在 agent-specs `fixtures/v1/impl/mobile-agent.json`，每项标 `spec`（同 agent）、`subset`（只做一部分）或 `extension`（只有本端有，如笔记、记录、语音、回收站视图、SSH）。增删或改名对外命令、事件、工具时同步改它；两端都有的能力用 agent 的名字与形状。

## 1. 分层全景

```mermaid
flowchart TB
    subgraph P["表现层"]
        H5["H5 界面<br/>index.html / styles.css / js/*.js"]
        VD["vendor 第三方库<br/>marked / DOMPurify / mermaid"]
    end
    subgraph S["壳层"]
        ACT["MainActivity<br/>WebView + JS Bridge + SAF 目录选择器"]
        SVC["AgentService<br/>仅对外服务时启动"]
    end
    subgraph TR["渲染端传输"]
        BT["BridgeTransport 默认"]
        HT["HttpTransport 可选"]
    end
    subgraph RT["运行时侧入站"]
        DIR["DirectAdapter / AgentBridge"]
        HTTP["HttpAdapter 可选"]
    end
    subgraph C["契约 · agent-specs"]
        RR["RpcRequest / RpcRouter / RpcEvent"]
    end
    subgraph D["领域层"]
        CORE["AgentCore<br/>会话状态机 + 工具循环"]
        POL["PermissionGate / ApprovalBus"]
        TOOL["ToolRegistry"]
    end
    subgraph M["模型层"]
        REG["ProviderRegistry"]
        LLM["LlmClient (OkHttp SSE)"]
    end
    subgraph DB["存储层"]
        ROOM[("Room")]
        FS["Workspace 文件"]
        CFG["providers/llm/asr/t9n.json<br/>permissions.json"]
        SA["StorageAccess<br/>SAF 授权目录树"]
    end

    H5 --> VD
    H5 --> BT
    H5 --> HT
    BT -->|进程内| DIR
    HT -->|HTTP/SSE| HTTP
    DIR --> RR
    HTTP --> RR
    RR --> CORE
    RR --> REG
    RR --> FS
    RR -->|app.storage| CFG
    RR -->|storage.access| SA
    ACT -->|注册| DIR
    SVC -->|持有| HTTP
    CORE --> LLM
    CORE --> TOOL
    CORE --> ROOM
    TOOL --> FS
    TOOL --> POL
    LLM -->|HTTPS| CLOUD["云端模型 API"]
    REG --> CFG
    POL --> CFG
```

要点：
- 契约层只有 `RpcRequest`、`RpcRouter.handle()`、`RpcEvent`，`RpcRouter` 是纯 Kotlin 函数，不依赖传输。
- 默认不自建服务器、不启动前台服务；对外提供运行时与联通外部服务是显式开启的能力。
- 不用 Compose、JS Bridge 之外的内置浏览器、PTY、MCP stdio。
- `StorageAccess` 分两类：SAF 授权目录树（URI 权限持久化）与「所有文件访问权限」（`MANAGE_EXTERNAL_STORAGE`，经 File API 访问设备目录，默认预置 Download）；`storage.access` 按 `scope` 分流，绑定设备目录的会话执行工具前校验授权，未授权则提示去开启、不调用模型。

## 1.1 双向控制：core 服务面与 UI 服务面

H5 与 core 之间是两条方向相反的控制关系，各有一个服务面：

- **core 服务面**（UI 是客户端）：H5 经 `window.Agent.call` 发 RPC，`RpcRouter` 处理，事件经 `__agentEmit` 推回 H5。契约是 agent-specs 的 RPC 命令与事件；同一服务面也可经 HttpAdapter 对外提供。
- **UI 服务面**（core 是客户端）：`H5UiBridge` 经 `evaluateJavascript` 调 `device-ui.js` 注入的 `__deviceUiTree` / `__deviceUiAct` / `__deviceUiText`，读写本应用 H5。契约是 agent-specs 的 UI 树（`docs/v1/device-link/ui-tree.md`，§6.2）。它的用途是让 agent 看见并操作手机上的界面，有两个使用方：
  - 应用内的界面助手：`operator` 的 `ui_view` / `ui_act`（`UiTools`）。
  - 电脑上的 agent：device-link 的 `device.ui.tree` / `device.ui.act` / `device.ui.text`（`DeviceCommandRouter`），即桌面 `phone_ui_*`。

两个使用方看到同一棵树、受同一组 `data-ui-protected` 限制：能看见、走到那一步，不能替用户按下。

UI 服务面只应答、不主动通知：动作执行后由 core 侧每 150ms 采样直到界面稳定（`actAndSettle`）。`H5UiBridge.emit` 是 core 向 H5 推送的旁路通知（如 device-link 状态），属于 core 服务面一侧，不是 UI 服务面的应答。

```mermaid
flowchart LR
    subgraph H5["H5 界面"]
        APP["js/*.js<br/>渲染与交互"]
        DUI["device-ui.js<br/>UI 服务面"]
    end
    subgraph CORE["Kotlin 侧"]
        RR["RpcRouter<br/>core 服务面"]
        UB["H5UiBridge"]
        OP["界面助手 operator<br/>ui_view / ui_act"]
        DL["device-link<br/>DeviceCommandRouter"]
    end
    PC["电脑上的 agent<br/>phone_ui_*"]
    USER(["用户"])

    USER -->|点按 / 输入| APP
    APP -->|"① Agent.call · RPC 请求"| RR
    RR -.->|"① __agentEmit · 事件"| APP
    OP --> UB
    DL --> UB
    PC -->|device-link| DL
    UB -->|"② evaluateJavascript · tree / act / text"| DUI
    DUI -.->|"② 应答（UI 树）"| UB
    DUI -->|读写 DOM| APP
```

> ① UI 是客户端、core 是服务端；② core 是客户端、UI 是服务端。实线 = 请求，虚线 = 回传。

```mermaid
sequenceDiagram
    participant A as 使用方<br/>界面助手 / 电脑 agent
    participant B as H5UiBridge
    participant D as device-ui.js
    A->>B: ui_view / device.ui.tree
    B->>D: __deviceUiTree()
    D-->>B: UI 树（具名节点 + actions）
    B-->>A: 树文本
    A->>B: ui_act / device.ui.act {nodeId, action}
    B->>D: __deviceUiAct()
    D-->>B: ok 或拒绝（protected / covered）
    loop 每 150ms，直到不 busy 且两次一致
        B->>D: __deviceUiTree()
    end
    B-->>A: 新树（settled）
```

## 2. 默认模式启动

```mermaid
sequenceDiagram
    participant U as 用户
    participant A as MainActivity
    participant R as RuntimeHost
    participant W as WebView
    participant H as H5

    U->>A: 启动 App
    A->>R: Application 作用域构建依赖图
    A->>W: addJavascriptInterface(AgentBridge)
    A->>W: loadUrl(file:///android_asset/web/index.html)
    W->>H: 加载内置 H5
    H->>A: window.Agent.call(fn, params, callId)
    A->>R: handle(request, emit)
    R-->>H: 事件对象经 __agentEmit 回调
```

默认模式不启 HTTP、不起前台服务、不申请通知权限。关闭应用即结束进程，无残留后台服务；状态在 Room / 私有文件中，重开恢复。

## 3. 对话主流程

```mermaid
sequenceDiagram
    participant H as H5 js/chat.js
    participant B as BridgeTransport
    participant G as AgentBridge
    participant C as AgentCore
    participant M as LlmClient
    participant Cloud as 云端模型
    participant T as ToolRegistry
    participant DB as Room

    H->>B: call(chat.send, params with effort/search)
    B->>G: window.Agent.call
    G->>C: handle(request, emit)
    C->>DB: 建 session 尾巴与分组，落 user 消息
    C->>M: streamChat(target, messages, tools, effort)
    M->>Cloud: POST /chat/completions (stream)
    Cloud-->>M: SSE 分片
    M-->>C: reasoning / text + toolCalls
    C-->>H: reasoning 事件 → 思考区（深度思考关闭时不产生）
    C-->>H: token 事件 → delta
    opt 模型返回 tool_calls
        C->>T: execute(call) + 权限判定
        C->>M: streamChat (follow-up)
    end
    C->>DB: 落 assistant 消息，前移尾巴指针
    C-->>H: result 事件 = assistant 消息对象
```

调用方只提交本轮输入（重生成时省略 `messages`）；历史由 core 沿尾巴从 Room 的消息链回放，assistant 的工具调用从 `calls` 表还原。每次模型请求另起 step。`effort` 由深度思考开关决定，关闭时为 `none`；模型层按 provider 的 `reasoning_param` 转成 `thinking:{type:disabled}` 或 `reasoning_effort:"none"`，从而不产生思维链。

## 4. 对外服务模式

```mermaid
flowchart LR
    U["用户开启开关"] --> S["前台 Service + HttpAdapter"]
    S --> A["RPC + token 鉴权 + CORS"]
    S --> H["默认 H5 (assets)"]
    A --> T["其它渲染终端<br/>HttpTransport"]
    H --> T
```

- 默认 H5 由 assets 提供；其它前端用同一命令面接入。
- HttpAdapter 提供只读静态路由：`/`、`/index.html`、`/app.js`、`/styles.css`，以及 `/vendor/<file>`（限定单文件名、拒绝 `..` 与子路径）供第三方库加载。
- `/api/*` 需 `Authorization: Bearer <token>`；入口页可用 `?token=` 引导。
- 入口页注入 `window.__AGENT_CONFIG__` 供 H5 选择 HttpTransport。
- 前台 Service 仅在该模式存在，作为生命周期壳。

## 5. 可替换传输的配对

| 渲染端 Transport | 运行时入站 | 场景 |
|---|---|---|
| BridgeTransport | DirectAdapter | 本机紧密绑定，无 server、最轻 |
| HttpTransport | HttpAdapter / 远端服务 | 对外提供运行时，或连远端 |
| BridgeTransport | HttpAdapter | 不成立 |
| HttpTransport | DirectAdapter | 不成立 |

远端命令面与本地一致，因此同一份 `HttpTransport` 对本机 HttpAdapter 与远端服务通用。H5 的 UI、命令面、事件帧处理不感知传输差异。

## 5.1 控制电脑上的 agent

手机可以把会话交给已配对电脑上的 agent 运行（设计见 `ledger/plans/remote-agent.md`，认证契约见 agent-specs `docs/v2/remote/auth.md`）。

```mermaid
flowchart LR
    H["H5 call()"] -->|会话类命令| B["AgentBridge.remoteCall"]
    H -->|其余命令| R["RuntimeHost（本机）"]
    B --> C["RemoteClient<br/>OkHttp + 双向 TLS"]
    C -->|POST /api/call · JSON / SSE| A["电脑上的 agent<br/>远程监听"]
```

- **身份**：`remote/RemoteIdentity.kt` 在 Android Keystore 生成 ECDSA P-256 密钥（私钥不可导出，自带自签证书），TLS 握手时作为客户端证书出示；指纹为 SPKI 的 SHA-256。
- **批准签名**：`remote/Approval.kt` 用同一把设备密钥按 agent-specs `docs/v2/identity/approval.md` 对高危动作提议签名（`approve` / `reject`），产出含提议 id、动作、参数哈希、选择、过期时间与签名的批准对象；对象可经任意渠道交回主机，由执行点用已授权设备公钥验签并记录单次使用。提议属于 `sysmgr`：手机上的入口是「设置 › 连接 › SysMgr」（`js/sysmgr.js`），经 `codebuddy-service` 的 `/api/sysmgr/*` 代理读取服务器 `sysmgr` 提议、追加意见，并通过 JS 桥 `Agent.approvalSign` 调 `Approval` 完成签名决定；审批后可见「执行中」进度卡片，支持刷新进度、打断执行、恢复执行，缓冲期内可撤销批准。
- **已配对电脑**：`remote/RemoteHosts.kt`，`filesDir/remote/hosts.json` 存本机名称、电脑列表（名称、地址、主机指纹、最近连接）与对话侧当前指向的设备。
- **连接**：`remote/RemoteClient.kt` 只信任配对时记下的主机指纹（`PinningTrustManager`），不做主机名校验；流式结果逐帧转回 H5。连不上报 `offline`，主机指纹不符报 `host_changed`。停止即关闭连接。
- **分流**：H5 决定哪些命令发往电脑（`core.js` 的 `App.runsRemotely`）：会话、消息、轮次、确认、`chat.send`、智能体读取、工作区列表与 catalog；设置、文件、笔记、记录、语音、SSH 等始终在本机。
- **桥接方法**（不经 RPC）：`remoteState`、`remoteCall`、`remoteCancel`、`remoteProbe`、`remotePair`、`remoteUse`、`remoteForget`、`remoteRename`、`remoteSetDeviceName`、`remotePing`、`remoteScan`（zxing 扫码）。

## 5.2 自证身份

设计见 `ledger/plans/user-identity-trust.md` §2–3：身份是一对 P-256 密钥，和 SSH 密钥一样；id 是公钥指纹，密钥文件是备份，也是在别的设备上用同一个身份的方式。自证身份只做本机的身份与名片，互认名片见下。

- **密码学**（`trust/`，纯 Kotlin，可在 JVM 单测）：`IdentityKeys` 生成 P-256 私钥，ECDSA-SHA256 签名（RFC 6979 确定性 k、低 S、DER），公钥为 SPKI DER；加密密钥由私钥经 HKDF-SHA256 派生（`mobile-agent/enc/vN`），因此密钥文件一份就够。`KeyFile` 读写 PEM：导出为 PKCS#8，设口令时为 PKCS#8 PBES2（PBKDF2-HMAC-SHA256 20 万次、AES-256-CBC），openssl 可读；导入另认 SEC1（`ssh-keygen -m PEM`、`openssl ecparam -genkey` 的输出），只收 P-256。`CanonicalJson` 为签名对象的 RFC 8785 序列化（只允许整数）；`Signed` 组装并校验名片（`sig` 为 base64 DER，签去掉 `sig` 后的规范 JSON）；`QrSvg` 把名片画成内联 SVG 二维码（zxing core）。
- **存储**（`IdentityStore`）：私有 SharedPreferences `identity`，不在 filesDir 下（文件页与 device-link 都看不到）：私钥密文与名片。私钥用 Keystore AES-GCM 密钥（`user_identity_key`）加密，手机有屏幕锁时该密钥要求 30 秒内确认过屏幕锁或强生物识别，没有屏幕锁则不绑定并在页面提示；移除屏幕锁后 Android 清除该密钥，页面提示导入密钥文件恢复。
- **确认本人**：需要私钥的操作抛 `UserNotAuthenticatedException` 时，`AgentBridge.identityJob` 调 `MainActivity.confirmUser`（API 30+ 为系统 `BiometricPrompt`，允许强生物识别或锁屏凭据；更低版本为锁屏确认页），通过后重试一次。导出经系统「另存为」（`MainActivity.saveKeyFile`），导入由页面的文件选择或粘贴读入文本。
- **只在 bridge 上**：`identityState`/`identityCreate`/`identityImport`/`identityRename`/`identityExport`/`identityRemove`，不进 RPC：HTTP 对外服务、device-link 与智能体都不能创建身份、以它签名、导出私钥或移除它。界面见 `docs/ui.md`（设置 › 身份、我的页头部）。
- **互认名片**：`ContactStore` 收下别人的名片，Room 表 `contacts`（库版本 13）存名片原文、从中取出的昵称与公钥、备注名与核验状态（`none` / `fingerprint` / `inperson`）。名片须通过 `Signed.checkCard`、`at` 格式正确、昵称不超过 40 字且不含控制与双向文字覆盖字符（`ContactStore.plainText`，本人昵称同规则）；不收自己的名片。同一 id 再收到名片时取 `at` 较新者，备注名保留，核验取较强者。扫码（`MainActivity.scanQr`）收下的标 `inperson`，粘贴的标 `none`，用户逐组核对 id 后可标 `fingerprint`。同样只在 bridge 上：`contactList`/`contactGet`/`contactAdd`/`contactScan`/`contactPetname`/`contactVerify`/`contactRemove`。
- **账户背书**：`GithubProof` 以匿名 GET（OkHttp，`api.github.com`，可注入 `Http` 以便单测）读公开 gist 中的 `mobile-agent-proof.json`（`{proof, card}`）：gist 须公开、主人数字 id 等于 `proof.accountId`、名片通过 `ContactStore.parseCard`、`Signed.checkProof`（`proof.id` 等于名片 id，签名能被名片公钥验过）。GitHub 答了但没有有效证明抛 `NoProof`，没答（断网、限流）抛 `IOException`。本人证明：`IdentityStore.draftProof` 按 `GET /users/{name}` 得到的 login 与数字 id 签证明，用户自建 gist 后 `identityProofCheck` 校验其链接，通过才记入 prefs `proofs`。他人证明：`contactFindGithub` 按用户名找最新的证明 gist 并收下名片（核验状态不变），`contactProofRefresh` 按数字 id 重查——`ContactStore.proofChecked` 记 `ok` / `gone`（撤回）/ `changed`（账户改指另一把密钥，不替换 id）。只在用户操作时联网。
- **信赖传递**：`Signed.attestation`/`checkAttestation` 为 §6 声明（`verify` 0..1、`rely` −1..2，`scope` 第一期为 `*`）。`TrustStore` 用身份私钥签我的声明（同一毫秒内连签也保证 `at` 递增），对他人声明（声明互换起）用签名者名片公钥验过且更新才收；Room 表 `attestations` 以 (type, from, to, scope) 为主键只存生效的一条，`note` 只在本地不签名。`TrustGraph`（纯 Kotlin）按 §7 计算：我直接的 `rely` 即结论；否则沿 `rely ≥ 1` 的边最多 3 跳，只经过我直接信赖或推导 ≥ 0.3 的人，路径值为边权乘积 × 0.8^(跳数−1) 取最大，并给出最强路径、我信赖的人中谁不信任对方（`distrustedBy`）、谁核验过对方（`vouchedBy`）。bridge：`contactRely`/`contactTrustNote`，`contactGet` 带 `trust`；`contactVerify` 与 `contactScan` 顺带签 `verify` 声明（没有身份时跳过）。
- **声明互换**：`Bundle`（`{v, type:"bundle", card, statements}`，不签名，最大 256 KiB / 1000 条）与 `Exchange`：`bundle` 取我 `share = contacts` 的声明（`attestations.share`，默认 `self`，`TrustStore.setShare` 对某人的 rely 与 verify 一起设），`import` 把名片按未核验收为联系人，再逐条 `TrustStore.accept`（只收名片主人签的）。bridge：`contactBundle`、`contactShare`、`shareText`（系统分享面板），`contactAdd` 自动识别声明包；`contactRemove` 连带 `forgetFrom`，`identityRemove` 先 `forgetMine`。`IdentityStore` 的写入用 `commit()`，创建或移除私钥后立刻被杀也不会丢失或复活。
- **私密队列与远程互换（首版）**：设计见 `ledger/plans/relay.md`，参考中继在独立仓库 network-relay。`Envelope` 为 ECIES 式加密（一次性 P-256 ECDH → HKDF-SHA256，`info` 含 context 与一次性公钥 → AES-256-GCM，`aad` 为 context；context 为 `queueId`，连接邀请为 `"offer"`），收件方用名片 `encKey` 对应的私钥打开。`IdentityStore.encKey()` 读另一把不要求屏幕锁的 Keystore 密封里的加密私钥，收件不打扰用户；签名仍要身份私钥。`RelayClient`（OkHttp，可替换 `Http`）实现 network-relay 的建队列、投递（`X-Relay-Auth` 为发件密钥对 queueId、时间与消息体哈希的 HMAC）、取件与删队列（`X-Relay-Sig` 为收件私钥对方法、路径与时间的签名），`base()` 只放行 https 与本机 http。`RelayLink`：`offer` 在我的中继为某联系人建队列（表 `relay_queues`：收件私钥、发件密钥、游标），把我的名片与地址签名后加密给对方；`accept` 解开邀请、收下名片、验内层签名、存地址（表 `relay_routes`），我设了中继就经对方队列投回我的地址；`sync` 从每条队列取件，解密、验 `from` 是该队列的联系人且签名对、按 `msgId` 去重（表 `relay_seen`，60 天），收下 `address` 或 `bundle`（交给 `Exchange.import`，名片须是该联系人的），再把我的声明包发给每个已连通的联系人（`sentHash` 相同不重发）。中继地址存在 prefs `relay`。bridge：`relayGet`、`relaySet`（先查 `/v1/info`）、`contactConnect`、`relaySync`，`contactAdd` 识别连接邀请，`contactGet` 带 `relay`（none / invited / connected）；`contactRemove` 连带 `relay.forget`（中继上也删队列），`identityRemove` 连带 `forgetAll`。
- **信任提示（第一部分）**：智能体只读工具 `contact_list` / `contact_trust`（`tools/ContactTools.kt`，定义在 `assets/tools/contact/`），内置智能体都不带，用户在智能体编辑里勾选；不给出用户的信赖备注，没有写入工具。信任只作提示，不放行任何操作。导入别人分享的智能体或技能时的信任提醒，要等应用有了分享智能体的功能再做。

## 6. RPC 命令面

| 命令 | 职责 |
|---|---|
| `chat.send` | 对话 + 工具循环；参数含 `messages`（重生成时省略）、可选 `sessionId`/`model`/`effort`/`search`/`agentId`（旧名 `agent`）；`agentId:"auto"` 由路由选择，先推送 `routed` 事件；结果附 `tail_message_id` / `last_user_message_id` |
| `agent.list` | 列出 Agent Profile（id/name/description/tools），main 在首位；隐藏 profile 不列出 |
| `agent.get` / `agent.upsert` / `agent.delete` | 应用内编辑智能体：读完整 profile（含 builtin/custom）、写用户目录、删用户目录（内置项即恢复默认） |
| `agent.tools` / `agent.draft` | 可选工具清单（含分组）；一句话由模型起草 name/description/instructions/tools，不保存 |
| `ui.command` | 界面助手执行一条语音/文字指令，每步推送 `ui-step` 事件；不建会话、不落库 |
| `trash.list` | 回收站：列出（含到期时间） |
| `session.discard` / `session.branch` | `session.discard {session_id}` 把尾巴标为废弃，不再追加也不出现在 `session.list`；`session.branch {session_id, from_message_id}` 从链上已有消息分出新尾巴，返回新会话行；两者配合 `chat.send` 省略 `messages` 完成重新生成 |
| `session.delete` / `session.update` / `session.restore` | 同 agent，参数以 `payload` 包裹：`{id, hard?}` 缺省移入回收站、`hard: true` 彻底删除；`{id, name}` 改标题；`{id}` 从回收站恢复 |
| `route.recent` | 最近的路由记录（含会话标题与消息摘要），供自动选择页列出 |
| `route.list` | 一个会话的路由记录（agentId/name/reason/routed/stepId），供重开会话时显示路由提示 |
| `asr.once` | 转写一段刚录的音频后删除它（语音指令用）；已保存为语音记录的文件拒绝 |
| `control.catalog` / `control.describe` | 能力发现，形状同 agent：命令描述 `{name, domain, params?}`，`params` 为只列参数名的 JSON Schema。H5 启动时取一次（`App.loadCatalog`），用一端独有的命令或参数前以 `App.offers` / `App.accepts` 判断（如 `chat.send` 的 `search`、`uiCommands`） |
| 错误 | `error` 事件与 HTTP 失败响应为 `{error, code}`，`code` 见 `rpc/RpcError.kt`（`unknown_command` / `invalid_params` / `permission_denied` / `not_found` / `cancelled` / `internal`，同 agent `core/rpc/errors.js`）；`require` 失败即 `invalid_params`，实体不存在抛 `notFound(...)`。H5 的 `Error` 带 `code` |
| `session.list` / `session.trajectory` / `session.create` / `message.list` | 客户端读会话的路径，形状同 agent（agent-specs `docs/v1/rpc/commands.md`「结果形状」）：未废弃的尾巴行数组（`id`/`name`/`profile_id`/`updated_at`…，另带 `tail_message_id`/`discarded_at`/`model`/`workspace_path`）；沿尾巴回溯并投影为 turns → steps → messages + calls（工具结果在调用的 `result`，消息行带 `id`）；新建会话 `{payload: {name, profile_id, workspace_path?}}` 返回会话行，H5 拿到 `id` 再 `chat.send`（自动选择除外：id 随 `routed` 事件给出）；单个 step 的消息行。实体行字段为下划线形式，时间戳为 UTC `YYYY-MM-DD HH:mm:ss.fff`，轮次状态投影为 `succeeded` |
| `models.capabilities` | 按 provider/model 查能力 |
| `fs.read` | 读 workspace 文件；传目录时返回 `entries`（name/isDirectory/size） |
| `app.storage` | 浏览应用私有目录 `filesDir`；`op` 为 `list`/`read`，供应用内存储子页使用 |
| `storage.access` | 浏览 SAF 授权的本机目录；`op` 为 `status`/`list`/`read`/`import` |
| `config.get` / `config.set` | 应用设置（`AppSettings`，SharedPreferences `app_settings`）：按组读写，只认声明过的键与取值，整包校验后才写；`null` 恢复默认。现有组 `chat`：`newAgent`（`auto`/`main`，新对话是否先过路由）；`ui`：`language`（`en`/`zh`）；`memory`：`enabled` |
| `config.providers.get` / `.upsert` | provider 配置读写 |
| `config.providers.presets` | 按 `type` 返回内置供应商预设清单（name/base_url/model），供 UI 新建 provider 时带出默认值 |
| `voice.create` / `voice.list` / `voice.get` / `voice.transcribe` / `voice.update` / `voice.delete` | 语音转写记录的增删改查与转写 |
| `control.confirm` | 审批确认（扩展 `approved:false` 拒绝） |
| `ideas.*` / `record.*` / `todo.*` | 灵感记忆（list/get/create/update/delete）、日常记录（list/get/add/update/delete）与待办（list/get/add/update/delete，`done` 可切换完成状态） |
| `memory.*` | 跨对话记忆：list/add/update/delete/clear |

实现：`RpcRegistry` 按 agent `core/rpc/registry.js` 的形式登记命令（名称、允许的参数、校验、处理函数），各领域在 `rpc/commands/` 下各一个文件（`ChatCommands`、`AgentCommands`、`ConfigCommands`、`StorageCommands`、`MemoryCommands`、`IdeasCommands`、`VoiceCommands`），`RpcRouter` 只负责组装。新增命令即在对应文件里 `define`，并同步 agent-specs 的实现清单。

约束：命令名照搬 agent 的 `<domain>.<verb>` 子集；未知命令与未知参数一律拒绝。`fs.write`、`fs.list` 仅作模型工具名，不进 RPC 命令面。`fs.read` 限定 workspace，`app.storage` 覆盖 `filesDir`，`storage.access` 访问用户授权的目录树，三者权限逐级放开。H5 的「文件面板」负责 workspace 读写与导入，云盘的「应用内存储」「本机存储」子页分别基于 `app.storage` 与 `storage.access`。

## 6.1 Agent Profile

智能体按 agent 的 `agents/<id>/` 格式声明（子集）：`config.json`（name/description/identity/persona/provider/model/effort/`permissions.tools`）、`instructions.md`（旧名 `prompt`）、`tools.json`（缺失即无工具）。内置 `assets/agents/{main,ideas,record,todo}`；`filesDir/agents/<id>/` 存在 `config.json` 时整体替换同名内置项，也可新增，桌面经 device-link 的 `app` 根写入即可下发。

- 会话创建时冻结 profile 快照（`sessions.profileSnapshot`）；之后的 profile 修改只影响新会话。旧会话按 `agentKind`（`chat` 即 main）解析当前 profile。
- 系统提示词按 identity → persona → instructions 组装，首轮持久化；绑定设备目录时追加工作目录说明。
- 工具只暴露 profile 列出且当前可用的；未暴露的工具调用直接拒绝。profile 的 `permissions.tools` 在本轮覆盖 `permissions.json`。
- 设备目录绑定是会话参数，仅对含 `fs.*` 工具的 profile 生效；未知 agent id 拒绝，不回落 main。
- `config.hidden: "true"` 的 profile 不进智能体页、不参与路由（内置 `operator` 即界面助手）。
- **路由**（`AgentRouter`）：新会话 `agentId:"auto"` 时，用默认模型对首条消息做一次无工具的 JSON 判定（候选为非隐藏 profile 的 id/name/description），失败或未知 id 回落 main；结果作为普通会话的 agent 固化，之后不再路由。只在用户选「自动选择」时路由，不是每条消息都过路由。入口是「自动选择」页（智能体页的「自动选择」卡片）：输入或按住说话，页面停在「正在选择智能体…」，`routed` 事件（带新会话 `sessionId`）到达后跳到该会话，回复在那里流式显示，返回键回到自动选择页；页下列出最近的路由（`route.recent`），点开即跳到对应会话。

  「新对话」默认也先过路由（设置 › 新对话，`config.chat.newAgent`：`auto` / `main`）：在聊天页原地发送，`routed` 到达后标题、智能体与路由提示就地切换，聊天页的深度思考、附件、目录绑定等照常可用。空对话里点标题可改选具体智能体；从智能体卡片进入即用该智能体。绑定了设备目录的新对话不过路由、直接用 main（目录只对带 `fs.*` 的智能体生效），核心侧同样兜底：`agentId:"auto"` 未路由时一律按 main 建会话。每次决定写入 `routes` 表（Room 10）：会话、被路由消息所在的首个 step、所见文本、选中的 agent、理由、是否回落、候选 id、模型与耗时；与消息分表，不进模型上下文，随会话级联删除。`route.list {sessionId}` 供 H5 重开会话时在对应消息前显示「自动选择：交给…」。description 因此是路由依据，编辑页如此提示。内置优先级为 `record, todo, ideas, manager, operator, workspace, translator, ssh`，`main` 兜底；三条数据智能体按「是否有执行意图」划界：日常记录收已发生的事与当下状态，灵感记忆收不指向执行的想法与知识，待办收想做、打算做或要完成的事（含项目级意图）。
- **应用内编辑**（`AgentStudio`）：只写 `filesDir/agents/<id>/`，三个文件先写入临时目录再整体换入；表单不展示的字段（provider/model/persona…）原样保留；工具须在 `ToolCatalog.describe()` 内，`*.delete` 缺省 `ask`；`auto` 为保留 id。H5：「创建智能体」页新建（可先 AI 起草），长按智能体卡片编辑。
- **应用管家**（内置 profile `manager`，工具组 `app.*`，`AppTools`）：直接调用功能而非操作界面。`app.settings.get/set`（`AppSettings` 白名单内的键）、`app.agents.list/get/save/delete`（复用 `AgentStudio`）、`app.sessions.list/rename/trash/restore`、`app.trash.list`、`app.storage`，外加 ideas.* / record.* / todo.*。读取 allow，修改一律 ask；审批文本由工具生成可读摘要，批量移入回收站时逐条列出标题。不能修改 `manager` / `operator` 自身，也不能给任何智能体添加 `app.*` / `ui.*`（只能由用户在编辑页添加，AI 起草也不会提议）；碰不到 API Key、device-link 与对外服务。审批弹窗为 protected，界面助手与 device-link 都无法代为批准。管家一轮结束后 H5 重新读取设置与智能体列表。
- **回收站**（`SessionTrash`，`sessions.deletedAt`，Room 11；当前数据库结构导出到 `app/schemas/current.json`，写迁移时据此核对）：管家删除对话只做标记，普通列表、路由历史都不显示；设置 › 回收站可恢复或彻底删除（`trash.list`、`session.restore`、`session.delete {hard: true}`），满 30 天启动时自动清除。用户在对话菜单里的删除仍是直接删除。
- **界面助手**（`AgentCore.command`）：隐藏 profile `operator` 只有 `ui.view` / `ui.act`（`UiTools`，经 `H5UiBridge` 读写本应用 H5，文本格式同桌面 `phone_ui_*`），每条指令一个临时循环，最多 15 轮。「我的」页的「界面助手」打开 `sheet:command`（输入或按住说话），执行前先关闭 sheet；只含标点的转写（静音）不执行，进度显示在层外的状态条（不在 UI 树里，助手看不到也点不到）。工具审批弹窗为 protected，助手无法自行批准。

## 6.2 UI 树（device-link）

`device.ui.tree` / `device.ui.act` 由 `assets/web/device-ui.js` 读本应用 H5，形状见 agent-specs `docs/v1/device-link/ui-tree.md`：`screen`（页面、标题、busy、层、全局动作）+ 具名节点树（每个节点列出允许的 `actions`）。标注约定：

- `data-ui`：节点名，缺省取元素 `id`；`data-ui=""` 为纯包装层，不命名。未命名元素被压平，文本并入最近的具名祖先，且不给动作。
- `data-ui-key`：重复项的键（`agent-card[translator]`、`session[23]`、`assistant[2]`），id 不随列表增删漂移。
- `data-ui-layer`：可见层（`page`、`sidebar`、`modal:<name>`…）；非顶层标 `covered`，不可操作。
- `data-ui-protected`：可见不可操作，只有用户本人能点。用于：工具审批弹窗、所有确认框的确认键（都是删除或覆盖密钥）、device-link 开关、对外服务开关、provider 配置的保存、智能体编辑页里 `app.*` / `ui.*` 工具的勾选框（勾了它们时保存与删除键也随之受保护）、API Key 复制。原则：让应用对外开放、改动密钥与端点、授予控制应用的能力、彻底删除数据，都必须由用户亲手完成；界面助手与桌面 device-link 只能走到这一步，不能替用户按下去。
- `data-ui-actions`：应用额外声明的动作（如会话的 `longPress` 打开操作单），处理函数由渲染代码挂在元素上：`el.__uiActions[action](value)`。
- `data-ui-secret`：值永不回传，仍可写；标在容器上时其子项文字也不进树。`type=password` 输入框自动视为机密（API Key、高级 JSON 配置）。

长文本在树里被缩短并标 `cut`；`device.ui.text {nodeId}` 只读返回该节点完整文本（保留换行，机密拒绝），模型侧即 `ui.view` / `phone_ui_view` 的 `node_id` 参数。

新增或改动界面后，用 `device.ui.tree {audit: true}` 检查：`screen.unnamed` 列出可操作却未命名的控件，应为空。
- `window.__uiScreen()`：应用状态（page/title/busy/agent/sessionId）。

`device.ui.act` 只接受节点 `actions` 中列出的动作；执行后 Kotlin 侧每 150ms 采样，直到 busy 为假且两次一致（上限 `waitMs`，缺省 2s），再回传新树。新页面要被控制，给其可操作部分加 `data-ui`/`id` 即可。

## 7. 数据模型

```mermaid
erDiagram
    SESSION }o--o| MESSAGE : "tail"
    MESSAGE |o--o{ MESSAGE : "prev"
    MESSAGE ||--o{ CALL : "reply"
    SESSION ||--o{ ROUTE : "routed by"
    MESSAGE ||--o{ ANCHOR : "covers until"

    SESSION {
        long id PK
        string title
        string model
        long tailMessageId
        string agentKind
        string profileSnapshot
        long discardedAt
        long deletedAt
        long createdAt
        long updatedAt
    }
    MESSAGE {
        long id PK
        long prevMessageId
        long turnId
        long stepId
        int turnSeq
        int stepSeq
        string role
        string content
        string toolCallId
        long createdAt
    }
    ANCHOR {
        long id PK
        long coversUntilMessageId
        string summary
        long createdAt
    }
    ROUTE {
        long id PK
        long sessionId FK
        long stepId
        string agentId
        string reason
        bool routed
        string candidates
    }
```

另有 `calls`（assistant 消息的工具调用，挂 `replyId`）、`workspaces`（设备目录绑定，`folderPath` 唯一）与四张独立表 `ideas`、`records`、`todos`、`voice_records`。

会话行是消息链的一条尾巴，多个尾巴可共享前缀；`turn_id` / `step_id` 是消息上的分组标记，轮次与步骤由分组字段投影。外键级联删除，按 `prevMessageId` / `turnId` / `stepId` 建索引。

**存储分层**：Room 的 DAO 按领域拆分，上层只依赖自己那一份，测试替身也随之变小（参照 agent `core/storage/repositories/` 的按域划分）：

| DAO | 表 | 使用方 |
|---|---|---|
| `ChatDao` | sessions（含回收站）、workspaces、messages、compaction_anchors、calls、routes | `ConversationStore`、`AgentCore`、`SessionTrash`、`AppTools` |
| `IdeasDao` | ideas | `IdeasStore` |
| `TodoDao` | todos | `TodoStore` |
| `RecordDao` | records | `RecordStore` |
| `VoiceDao` | voice_records | `VoiceStore` |

工具与 RPC 经 store 访问数据；`AppTools` 统计条数用 `IdeasStore`/`RecordStore`/`VoiceStore`。

## 8. 存储布局

```mermaid
flowchart LR
    FD["filesDir (App 私有)"] --> DB["agent.db"]
    FD --> PJ["providers/llm.json 等"]
    FD --> MJ["permissions.json"]
    FD --> SS["serving 设置"]
    FD --> WS["workspaces/default/"]
    SP["SharedPreferences external_storage"] --> SAUTH["SAF 目录树授权 URI"]
```

Workspace 路径经规范化校验，越界拒绝。用户文件经系统文档选择器按需导入。SAF 授权的目录树 URI 通过 `takePersistableUriPermission` 持久化到 SharedPreferences（`external_storage`），重开后无需重新授权。`app.storage` 对 `filesDir` 内的相对路径同样做规范化与越界校验。

## 9. 关键约束

- H5 默认经 JS Bridge 与运行时通信，不经 HTTP；WebView 导航被限制在内置资源，避免 Bridge 暴露给外部页面。页面缩放被禁用，图表查看由 H5 自行处理局部缩放。
- 自有静态资源为 `index.html`、`styles.css`、`app.js`，用相对路径兼容 file:// 与 HTTP 两种宿主。第三方库放在 `web/vendor/`（marked、DOMPurify、mermaid），由 `scripts/fetch-vendor.sh` 下载并 gitignore，不占仓库空间；HttpAdapter 提供 `/vendor/<file>` 只读路由供 HTTP 宿主加载。
- 模型输出以事件对象回调，Bridge 与 SSE 共用 `reasoning / token / approval-request / result / error` 形状。
- provider 接入按 agent 注册表实现，鉴权为 Bearer Token；网络安全配置仅在对外 HTTP 模式需要。provider 配置按用途拆为三个独立文件，放在 `providers/` 目录：`llm.json` / `asr.json` / `t9n.json`，各自顶层数组：LLM 与 T9N 按 `models[].enabled` 选模型，ASR 按 `model` 选（T9N 仅配置占位）。ASR 请求仅当 provider 配置 `language` 时才带该字段，以兼容硅基流动等不接受 `language` 的服务。各服务接口差异与默认声明由 agent 侧 `providers/{llm,asr,t9n}/` 适配器维护。
- 文件访问分三级：`fs.read` 仅 workspace，`app.storage` 覆盖 `filesDir`，`storage.access` 访问 SAF 授权目录树或 `MANAGE_EXTERNAL_STORAGE` 授权的设备目录；路径均做规范化校验，越界拒绝。
- 本地运行时断网时可浏览、管理会话和文件，不能生成回复。
