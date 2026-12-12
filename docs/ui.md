# mobile-agent UI 规格

本文件描述 mobile-agent 的 H5 界面。名称统一为全单词小写并用 `-` 连接；名称后紧跟 `*` 表示可重复节点，`?` 表示可选节点。布局树为第一真值：DOM 层级、节点名与包含关系以下文为准，其它章节与布局树冲突时以布局树为准。

## 1. 界面要素 Name 与 Desc

| Name | Desc |
|---|---|
| **app-shell** | 根容器，纵向铺满视口；顶部用 `env(safe-area-inset-top)` 让出系统状态栏区域 |
| **topbar** | 顶部工具条，横向排列：会话栏开关、应用名、连接状态、文件入口、设置入口 |
| **menu-btn** | 打开或收起会话抽屉 |
| **brand** | 应用名「Mobile Agent」 |
| **connection-status** | 本地服务状态：连接中…／就绪／等待服务…／错误: … |
| **file-btn** | 打开 workspace 文件面板 |
| **settings-btn** | 打开 provider 配置面板 |
| **sidebar** | 会话抽屉，从左侧滑入；覆盖在聊天视图之上 |
| **sidebar-header** | 抽屉头部：标题与新建会话按钮 |
| **new-session-btn** | 清空当前会话选择，开始新会话 |
| **sidebar-close-btn** | 收起会话抽屉；抽屉打开时会盖住菜单按钮，需在抽屉内提供关闭入口 |
| **session-list** | 会话列表容器 |
| **session-item*** | 单条会话；展示标题与更新时间，点击载入该会话消息 |
| **chat-view** | 主聊天区，纵向为消息列表 + 输入区 |
| **message-list** | 消息滚动区 |
| **empty-state?** | 无消息时的提示文案 |
| **message*** | 单条消息，按角色区分样式 |
| **message-role** | 角色标签：用户／助手 |
| **message-content** | 消息正文，保留换行并对内容做 HTML 转义 |
| **composer** | 底部输入区：输入框与发送按钮 |
| **input-textarea** | 消息输入框；Enter 发送，Shift+Enter 换行 |
| **send-btn** | 发送当前输入；忙碌时禁用 |
| **panel-overlay?** | 面板遮罩层，覆盖聊天区；点击空白处关闭 |
| **panel** | 面板容器，含标题、关闭按钮与面板内容 |
| **panel-title** | 面板标题 |
| **panel-close-btn** | 关闭面板 |
| **settings-panel?** | provider 配置面板：JSON 文本框与保存按钮 |
| **providers-input** | provider 配置 JSON；字段与 agent 的 providers.json 一致 |
| **save-config-btn** | 保存 provider 配置 |
| **serving-row** | 对外服务配置行；本地模式显示，HTTP 模式隐藏 |
| **serving-enabled** | 开启对外提供运行时；开启后启动前台 Service 与 HttpAdapter |
| **serving-base-url** | 对外访问地址回显 |
| **serving-token** | 运行时令牌回显 |
| **files-panel?** | workspace 文件面板：路径读取、内容回显、本地导入 |
| **file-path-input** | workspace 内相对路径 |
| **file-read-btn** | 按路径读取文件并回显 |
| **file-content** | 文件内容回显框 |
| **file-import-input** | 系统文件选择器入口；导入文件存入 workspace 根目录 |
| **permission-modal?** | 工具权限确认弹层 |
| **permission-text** | 确认文案，含工具名与参数摘要 |
| **perm-deny-btn** | 拒绝本次工具执行 |
| **perm-allow-btn** | 允许本次工具执行 |

## 2. 包含关系 布局树（第一真值）

```text
app-shell
├─ topbar
│  ├─ menu-btn
│  ├─ brand
│  ├─ connection-status
│  ├─ file-btn
│  └─ settings-btn
├─ sidebar
│  ├─ sidebar-header
│  │  ├─ sidebar-title
│  │  ├─ new-session-btn
│  │  └─ sidebar-close-btn
│  └─ session-list
│     └─ session-item*
│        ├─ session-name-label
│        └─ session-updated-label
├─ chat-view
│  ├─ message-list
│  │  ├─ empty-state?
│  │  └─ message*
│  │     ├─ message-role
│  │     └─ message-content
│  └─ composer
│     ├─ input-textarea
│     └─ send-btn
├─ panel-overlay?
│  └─ panel
│     ├─ panel-title
│     ├─ panel-close-btn
│     ├─ settings-panel?
│     │  ├─ providers-input
│     │  ├─ save-config-btn
│     │  └─ serving-row
│     │     ├─ serving-enabled
│     │     ├─ serving-base-url
│     │     └─ serving-token
│     └─ files-panel?
│        ├─ file-path-input
│        ├─ file-read-btn
│        ├─ file-content
│        └─ file-import-input
└─ permission-modal?
   ├─ permission-text
   ├─ perm-deny-btn
   └─ perm-allow-btn
```

## 3. 事件回调

所有后端调用统一为 `call(fn, params, onEvent)`，请求形状 `{fn, params, callId}`，事件类型 `token`（含 `delta`）、`approval-request`（含 `id`/`name`/`arguments`）、`result`（含 `result`）、`error`（含 `error`）。传输由 `Transport` 承担：本地用 `BridgeTransport` 经 `window.Agent.call` 直连运行时；对外 HTTP 模式用 `HttpTransport`，请求 `POST /api/call` 并携带 Bearer token，流式响应为 SSE，每帧 `data: {...}\n\n`，以 `[DONE]` 结束。两种传输向调用方交付同形事件。

- **menu-btn**：切换 `sidebar` 的 `open` 类。
- **new-session-btn**：重置会话 ID 与消息列表，关闭抽屉，聚焦输入框。
- **sidebar-close-btn**：收起抽屉。抽屉打开时会盖住 `menu-btn`，所以关闭必须由此按钮或会话选择后的自动收起完成。
- **session-item**：读取节点上的 `data-id` 与 `data-steps`，以 `message.list` 拉取每个 step 的 `messages`，过滤出 user/assistant 角色后按 step 顺序渲染，关闭抽屉。
- **input-textarea**：Enter 且未按住 Shift 时阻止默认行为并触发发送；Shift+Enter 换行。
- **send-btn**：忙碌或输入为空时不动作；否则先渲染用户消息与空的助手消息，再以 `chat.send` 发起流式调用。请求参数为 `messages`（当前历史，不含刚插入的空助手消息）、可选 `sessionId`、可选 `model`。每收到 `token` 就把 `delta` 追加到助手消息并重绘；收到 `result` 后用 `text` 覆盖助手消息、保存 `sessionId`、刷新会话列表；收到 `error` 时把助手消息改为失败提示。无论成功失败都在结束时解除忙碌状态。
- **connection-status**：初始化时以 `session.list` 探测服务；成功显示「就绪」，失败显示「等待服务…」；其它操作的错误在此显示「错误: …」。
- **settings-btn**：以 `config.providers.get` 取 `providers` 数组，填入 `providers-input` 并打开面板。
- **save-config-btn**：解析 `providers-input` 为 JSON；格式错误时在 `connection-status` 提示；否则以 `config.providers.upsert` 提交 `payload`，成功后提示「配置已保存」。
- **serving-enabled**：本地模式显示。以 `window.Agent.servingConfig()` 回显开关、地址与令牌；勾选后调 `window.Agent.setServing(true, callbackId)`，运行时开启 HttpAdapter 与前台 Service，并提示「对外服务已开启」；取消则停止服务。HTTP 模式下整行隐藏。
- **file-btn**：打开 `files-panel`。
- **file-read-btn**：以 `fs.read` 提交 `path`，把返回的 `content` 写入 `file-content`。
- **file-import-input**：选文件后用 `FileReader.readAsDataURL` 读取为 base64，经 `transport.importFile(name, data)` 导入；`BridgeTransport` 调 `window.Agent.importFile`，`HttpTransport` 以 `POST /api/import` 上传并携带文件名与 token。成功后提示「已导入 <文件名>」。
- **panel-close-btn** 与面板外点击：关闭 `panel-overlay`。
- **permission-modal**：收到 `approval-request` 帧时记录 `id`，把「工具 <name> 请求执行，参数 <arguments>」写入 `permission-text` 并显示弹层；`perm-allow-btn` 与 `perm-deny-btn` 以 `control.confirm` 提交 `confirmationId` 与 `approved`，随后关闭弹层。

## 4. 布局关系

主题把 `windowOptOutEdgeToEdgeEnforcement` 设为 `true`，应用窗口不延伸到系统状态栏背后，WebView 从状态栏下方开始绘制。`app-shell` 仍保留 `env(safe-area-inset-top)` 上内边距作为兜底，在无法退出的设备上继续让开状态栏。`topbar` 固定在顶部，`chat-view` 占据剩余高度；`message-list` 内部滚动并在新消息后滚到底部，`composer` 始终贴在底部。

`sidebar` 默认平移出屏幕，打开时覆盖 `chat-view` 左侧；窄屏下宽度取视口的 78% 与 280px 的较小值。`panel-overlay` 覆盖 `topbar` 之外的区域，`panel` 在遮罩内靠上居中，内容超高时面板自身滚动。`permission-modal` 覆盖整个视口且层级高于面板。

消息正文只做文本渲染，不解释 HTML；用户与助手消息用背景和左边框区分。所有可点击元素的最小触控高度不低于 40px。

## 5. 元素样式

深色主题：背景 `#101418`、面板 `#181e25`、边框 `#2a323c`、主文字 `#e6ebf0`、次文字 `#8b98a6`、强调色 `#2e7dff`、就绪状态色 `#5ad18a`。字体使用系统无衬线字体，正文 15px、辅助文字 12px。

`topbar` 与 `composer` 用面板色背景并加细分隔线；`session-item` 用通栏按钮配底部分隔线；`message.user` 用浅蓝底圆角块，`message.assistant` 用强调色左边框；`textarea.field` 与 `input.field` 统一边框、圆角与内边距。`hidden` 类以 `display: none` 隐藏元素。

## 6. 文件构成与调用约束

静态资源只有三个：`web/index.html` 声明布局树节点与样式/脚本引用，`web/styles.css` 实现样式，`web/app.js` 在单一闭包内持有状态、Transport、渲染与事件绑定。三个文件用相对路径互相引用，以同时兼容 `file:///android_asset/web/` 与 HttpAdapter 的 HTTP 宿主；新增脚本或样式文件不会被任一宿主提供，所以 UI 不拆分额外前端文件。

`app.js` 的调用层次：`call()` 统一发起请求并把事件分给帧处理；`createBridgeTransport()` 与 `createHttpTransport()` 实现可替换的 `Transport`；`window.__agentEmit()` 按 `callId` 把 Kotlin 回调路由回 Promise；`showPermission()` 与 `answerPermission()` 处理工具确认；`loadSessions()` 与 `openSession()` 处理会话列表与历史消息；`send()` 处理对话；`openSettings()` 与 `openFiles()` 处理面板；初始化段选择 Transport、绑定事件、渲染空态并做 `session.list` 探测。共享状态只有会话 ID、消息数组、忙碌标记与待确认 ID。

## 7. 验收清单

- 顶栏完整可见，不与系统状态栏重叠。
- 连接状态从「连接中…」变为「就绪」。
- 发送一条消息后出现用户与助手两条消息，助手消息随流式增量增长。
- 会话抽屉能列出会话，点击后恢复历史消息。
- 断网后仍能打开已有会话浏览消息。
- provider 配置面板能读回并保存 providers JSON。
- 文件面板能读取 workspace 文件并导入本地文件。
- 工具调用弹层出现时，允许与拒绝都能让流程继续。
- 默认启动无前台通知、无监听端口；退出应用后无残留服务。
- 设置面板能开启对外服务并回显地址与令牌，开启后另一终端经 HTTP/SSE 完成一次对话；无令牌请求被拒绝。
