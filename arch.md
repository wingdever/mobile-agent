# mobile-agent 架构

Android 端离线自足的 agent 客户端：本地运行 core，云端只提供模型 API，不连远程 agent 服务。与 agent 按 agent-specs 对齐语义，不共用代码。运行时与渲染终端通过可替换的传输模块连接，契约固定、传输可插拔。

## 1. 分层全景

```mermaid
flowchart TB
    subgraph P["表现层"]
        H5["H5 界面<br/>index.html / styles.css / app.js"]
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
        CFG["llm/asr/t9n-providers.json<br/>permissions.json"]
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
- 默认无服务器、无前台服务；对外提供运行时是显式开启的可选能力。
- 不用 Compose、JS Bridge 之外的内置浏览器、PTY、MCP stdio。
- `StorageAccess` 通过 SAF 授权目录树访问应用外文件，URI 权限持久化，不申请所有文件访问等危险权限。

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
    participant H as H5 app.js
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
    C->>DB: 建 session/turn/step，落 user 消息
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
    C->>DB: 落 assistant 消息，收尾 turn/step
    C-->>H: result 事件 = assistant 消息对象
```

调用方只提交本轮输入；历史由 core 从 Room 回放，assistant 的工具调用从 `calls` 表还原。每次模型请求另起 step。`effort` 由深度思考开关决定，关闭时为 `none`；模型层按 provider 的 `reasoning_param` 转成 `thinking:{type:disabled}` 或 `reasoning_effort:"none"`，从而不产生思维链。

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

## 6. RPC 命令面

| 命令 | 职责 |
|---|---|
| `chat.send` | 对话 + 工具循环；参数含 `messages`、可选 `sessionId`/`model`/`effort`/`search` |
| `session.list` / `message.list` | 会话列表 / step 历史消息 |
| `models.capabilities` | 按 provider/model 查能力 |
| `fs.read` | 读 workspace 文件；传目录时返回 `entries`（name/isDirectory/size） |
| `app.storage` | 浏览应用私有目录 `filesDir`；`op` 为 `list`/`read`，供应用内存储子页使用 |
| `storage.access` | 浏览 SAF 授权的本机目录；`op` 为 `status`/`list`/`read`/`import` |
| `config.get` / `config.set` | 配置占位 |
| `config.providers.get` / `.upsert` | provider 配置读写 |
| `config.providers.presets` | 按 `type` 返回内置供应商预设清单（name/base_url/model），供 UI 新建 provider 时带出默认值 |
| `voice.create` / `voice.list` / `voice.get` / `voice.transcribe` / `voice.update` / `voice.delete` | 语音转写记录的增删改查与转写 |
| `control.confirm` | 审批确认（扩展 `approved:false` 拒绝） |

约束：命令名照搬 agent 的 `<domain>.<verb>` 子集；未知命令与未知参数一律拒绝。`fs.write`、`fs.list` 仅作模型工具名，不进 RPC 命令面。`fs.read` 限定 workspace，`app.storage` 覆盖 `filesDir`，`storage.access` 访问用户授权的目录树，三者权限逐级放开。H5 的「文件面板」负责 workspace 读写与导入，云盘的「应用内存储」「本机存储」子页分别基于 `app.storage` 与 `storage.access`。

## 7. 数据模型

```mermaid
erDiagram
    SESSION ||--o{ TURN : has
    TURN ||--o{ STEP : has
    STEP ||--o{ MESSAGE : has

    SESSION {
        long id PK
        string title
        string model
        long createdAt
        long updatedAt
    }
    TURN {
        long id PK
        long sessionId FK
        string status
        long startedAt
        long endedAt
    }
    STEP {
        long id PK
        long turnId FK
        int seq
        string status
        long startedAt
        long endedAt
    }
    MESSAGE {
        long id PK
        long stepId FK
        string role
        string content
        string toolCallId
        long createdAt
    }
```

逻辑字段与关系对齐 agent，表结构自行设计。外键级联删除，按 session/turn/step 建索引。

## 8. 存储布局

```mermaid
flowchart LR
    FD["filesDir (App 私有)"] --> DB["agent.db"]
    FD --> PJ["llm/asr/t9n-providers.json"]
    FD --> MJ["permissions.json"]
    FD --> SS["serving 设置"]
    FD --> WS["workspace/"]
    SP["SharedPreferences external_storage"] --> SAUTH["SAF 目录树授权 URI"]
```

Workspace 路径经规范化校验，越界拒绝。用户文件经系统文档选择器按需导入。SAF 授权的目录树 URI 通过 `takePersistableUriPermission` 持久化到 SharedPreferences（`external_storage`），重开后无需重新授权。`app.storage` 对 `filesDir` 内的相对路径同样做规范化与越界校验。

## 9. 关键约束

- H5 默认经 JS Bridge 与运行时通信，不经 HTTP；WebView 导航被限制在内置资源，避免 Bridge 暴露给外部页面。页面缩放被禁用，图表查看由 H5 自行处理局部缩放。
- 自有静态资源为 `index.html`、`styles.css`、`app.js`，用相对路径兼容 file:// 与 HTTP 两种宿主。第三方库放在 `web/vendor/`（marked、DOMPurify、mermaid），由 `scripts/fetch-vendor.sh` 下载并 gitignore，不占仓库空间；HttpAdapter 提供 `/vendor/<file>` 只读路由供 HTTP 宿主加载。
- 模型输出以事件对象回调，Bridge 与 SSE 共用 `reasoning / token / approval-request / result / error` 形状。
- provider 接入按 agent 注册表实现，鉴权为 Bearer Token；网络安全配置仅在对外 HTTP 模式需要。provider 配置按用途拆为三个独立文件 `llm-providers.json` / `asr-providers.json` / `t9n-providers.json`，各自顶层数组：LLM 按 `models[].enabled` 选模型，ASR/T9N 按 `model` 选（T9N 仅配置占位）。ASR 请求仅当 provider 配置 `language` 时才带该字段，以兼容硅基流动等不接受 `language` 的服务。各服务接口差异与默认声明由 agent 侧 `providers/{llm,asr,t9n}/` 适配器维护。
- 文件访问分三级：`fs.read` 仅 workspace，`app.storage` 覆盖 `filesDir`，`storage.access` 访问 SAF 授权目录树；路径均做规范化校验，越界拒绝。

## 10. 路线

- P1：云端 provider；本地对话与文件读写。断网可浏览/管理会话和文件，不能生成回复。
- P2：接入 1–3B 端侧模型，云端优先、离线兜底；grammar 约束输出以支持工具调用；管理模型加载/卸载与内存压力。
