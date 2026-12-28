# mobile-agent 架构

## 壳层

- Activity 承载 WebView，加载内置 H5，并注册 JS Bridge；文件选择走系统文档选择器。
- 前台 Service 只在显式开启对外服务时启动，持有 HttpAdapter；默认模式不启动，关闭应用即结束进程。
- 网络安全配置放行 localhost 明文流量（API 28–36 必需；API 37+ 系统对 localhost 隐式放行）。
- 不用 Compose、PTY、内置浏览器与 MCP stdio。
- H5 用 localStorage 单键持久化当前标签、下钻页、设置项、会话 ID 与输入草稿；重开时按会话 ID 重新拉取历史，状态损坏回退对话标签。

## 传输层

- 契约固定为 `RpcRequest(fn, params, callId)` 与 `RpcEvent` 的 `token / approval-request / result / error`。
- 渲染端 `Transport` 可替换：`BridgeTransport` 默认走 JS Bridge，`HttpTransport` 走 HTTP/SSE，可连本机 HttpAdapter 或远端服务。
- 运行时入站可替换：`DirectAdapter` 直连 `RuntimeHost`，`HttpAdapter` 按需提供 RPC 与默认 H5；两者共用同一 `RpcRouter`。
- 远端命令面与本地一致；H5 的帧处理与 UI 不感知传输差异。

## core 层

- Kotlin 实现消息链上的会话、分组、模型调用与工具执行。一个回合内模型每步请求都携带完整工具规格，工具结果回填后可继续发起下一轮工具调用（带上限防护）；消息与调用持久化到本地链供回放。
- `core/` 的分工：`AgentCore` 是入口（选智能体、路由新对话、建会话、分叉与废弃尾巴）；`TurnRunner` 跑一个回合的工具循环、流式事件与停止；`ConversationStore` 管会话尾巴、消息链、压缩锚点与调用的读写，模型看到的历史由它从库里回放；`PromptBuilder` 组装会话的系统提示词与只属于本回合的记忆、搜索段；`ModelMessages` 是发给模型的消息形状。`AgentCoreTest` 用本地假模型服务端到端覆盖普通回合、工具回合与回放、搜索、停止、重新生成。
- 工具循环在每个 step 边界发 `step-start`/`step-done` 生命周期事件、回合末发 `turn-end`；模型一次返回的工具调用先以 `tool_calls` 批量下发（前端全部置 wait），随后逐个 `tool_call`（on）/`tool_result`（over）执行（事件名与形状同 agent，见 agent-specs `docs/v1/rpc/events.md`），故工具调用呈现 wait/on/over 三态。各步消息连续排列、不渲染分隔标签，操作行只在最后一条助手消息。
- 命令名照搬 agent 的 `<domain>.<verb>` 子集，参数与事件形状遵循 agent-specs。
- 会话可绑定设备目录对应的 workspace；绑定会话使用完整 `fs.*` 工具集（含 mkdir/move/delete/search/stat），未绑定会话使用基础三件套。工具 path 相对工作目录根解析，拒绝绝对与越界。
- 绑定会话注入最小 system prompt 段说明工作目录与删除边界；会话绑定的目录被移除后保留历史并提示重新绑定。
- 灵感记忆会话以 `sessions.agent_kind` 标记，与 workspace-agent 同为 `AgentCore` 的会话变体；持有 `ideas_list` / `ideas_read` / `ideas_create` / `ideas_update` / `ideas_delete` 工具并注入记录笔记的 system prompt 段。工具按 `id` 操作 `ideas` 表，权限默认 allow，仅 `ideas_delete` 需逐次审批；审批文案含目标标题与不可恢复警示。
- 日常记录会话以 `sessions.agent_kind = "record"` 标记，与 ideas 同为 `AgentCore` 的会话变体；持有 `record_list` / `record_read` / `record_add` / `record_update` / `record_delete` 工具并注入记录日常的 system prompt 段。每条记录由记录时刻与事件正文组成，时刻由 `RecordStore.add()` 在写入时生成，模型不传时间、`record_update` 不改时刻；权限默认 allow，仅 `record_delete` 需逐次审批，审批文案含事件摘要与不可恢复警示。
- 语音转写不经审批总线、不作为 agent 工具：H5 长按聊天输入框调 Bridge 原生录音，音频写入 `filesDir/voices/`，再由 `voice.create` / `voice.transcribe` 落到 `voice_records` 表并调用云端 ASR。三份数据（音频文件、原始转录、修正文本）独立保留，修正文本可由弹框或记录详情页编辑。单条/全部导出由 `VoiceExporter` 打成 zip 经 SAF 另存。
- 模型接入按 agent 的 provider 注册表实现；鉴权为 Bearer Token。provider 配置按用途拆为三个独立文件，放在 `providers/` 目录：`llm.json`（LLM，按 `models[].enabled` 选模型）、`asr.json`（语音转写，按 `model` 选）、`t9n.json`（翻译，仅配置占位，按 `models[].enabled` 选模型）、`web.json`（联网工具用的服务，`model` 填接口种类 tavily/bocha/brave/searxng，见 agent-specs v2 `config/web.md`；工具 `web_search`/`web_fetch` 按 v1 `tools/web.md` 与 agent 对齐），各自顶层数组。ASR 请求仅当 provider 配置 `language` 时才携带该字段。各服务的接口差异与默认声明由 agent 侧 `providers/{llm,asr,t9n}/` 适配器维护，mobile-agent 只消费配置、不含适配器层。
- 权限判定读 App 私有目录中的配置副本；首次启动从内置模板生成。默认全部工具免审，仅 `fs_delete` 需逐次 challenge（清单 + 不可恢复警示）；已有配置在加载时与新模板合并完成迁移，用户显式设置的项优先。
- 工具以数据声明：一个工具一个 `assets/tools/<分组>/<名>.json`（`name`、`description`、`parameters`、`mode`、`group`、可选 `requires`；描述为英文，旁边的 `description_zh` 是中文版，见下条「语言」），字段取自 agent 的 `registry.json`（agent-specs v1 `tools/README.md`「工具定义」）；Kotlin 的工具类只负责执行。`requires: ["fs.folder"]` 的文件工具只在会话绑定了设备目录时出现。`ToolDefinitionsTest` 检查每个声明都有执行分支、每个执行分支都有声明；与 agent 共有的工具（`web_search`、`web_fetch`）由 agent-specs 的 `fixtures/v1/tools/definitions.json` 核对形状。
- 语言：后端跟随界面语言（设置 `ui.language`，默认 en）。`AppSettings` 加载与每次修改后更新 `Lang.code`；Kotlin 里给用户或模型看的文字一律写成 `tr("中文", "English")`，两种写在一处。模型看到的资源以英文为主、中文并列：工具描述 `description` / `description_zh`（工具与每个参数，发给模型前去掉 `_zh` 键），内置智能体 `config.json` 的 `name`/`description` 与 `name_zh`/`description_zh`、`instructions.md` 与 `instructions.zh.md`，使用指南 `docs/app-guide.md` 与 `app-guide.zh.md`。用户文件夹里的智能体只有一种语言，原样使用；在编辑页保存内置智能体时不保留 `_zh` 字段。已建会话的 profile 快照不随语言改变。`BackendI18nTest` 检查 Kotlin 里的中文都在 `tr` 的第一个参数、第二个参数没有中文，以及上述资源成对齐全。
- device-link 的手机能力（`device.phone.notify` / `clipboard.set` / `location` / `calendar`，agent-specs v2 `device-link/commands.md`「手机能力」）：`PhoneCommands` 管开关、系统权限与参数，`AndroidPhoneDevice` 调 Android 接口。每项在 设置 › ADB › 手机能力 各有开关，默认关闭，受保护（device-link 与界面助手都不能拨）；打开时向 Android 申请所需权限。关闭的命令不列入 `device.info`，调用回失败响应。
- 工具名一律 snake_case（`group_verb`，如 `fs_read`、`app_sessions_rename`），只用 `[a-zA-Z0-9_-]`、不超过 64 字符：OpenAI、Anthropic 等拒收含点号的工具名（agent-specs v1 `tools/README.md`）。RPC 命令（`ideas.list`、`chat.send`）不进模型，仍用点号。应用里不写旧数据的兼容转换：改名或改格式时，设备上已有的数据由 agent 一次性转换（Room 的表结构迁移除外）。
- SSH（设置 › SSH，一台主机）：`SshSettings` 存在私有 SharedPreferences（不在 filesDir 下，文件页与 device-link 都看不到），密码与私钥用 Android Keystore 里的 AES-GCM 密钥加密；`SshClient`（JSch）复用一个会话，命令走 exec 通道（输出各保留头 4 KB + 尾 12 KB，超时即停，轮次被停止时随之取消），文件走 SFTP；主机密钥首次使用即信任，之后变化拒绝连接。手机生成的密钥为 ECDSA P-256，也可导入已有私钥（OpenSSH/PEM，无口令）；BouncyCastle 在类路径上，JSch 借它支持 Ed25519 与 curve25519（Android 自身没有）。SSH 对话的终端是同一会话上的一个常驻 shell 通道（xterm-256color PTY），输出保留最近 100K 字符供重新进入时回放，经 `H5UiBridge.emit("__sshShellOutput")` 推给页面。`ssh_exec`/`ssh_list`/`ssh_read`/`ssh_write` 由 `SshTools` 执行，`ssh_exec`、`ssh_write` 在权限模板里为 ask，审批框显示 user@host 与完整命令；内置智能体 `ssh` 只列这四个工具。设置页操作只在 JS bridge 上，不进 RPC：HTTP 对外服务与 device-link 不能读配置或绕过审批直接运行命令。
- 联系人与信赖（只读）：`contact_list`（联系人、核验方式、GitHub 证明、信赖档位）与 `contact_trust`（按 id、备注名、昵称或 GitHub 账户解释直接信赖或推导值、最强路径、谁不信任、谁核验过）由 `ContactTools` 执行，组 `contact`，权限默认 allow。没有内置智能体列它们，由用户在智能体编辑里勾选（联系人名字与 id 会发给模型）；用户写的信赖备注不经工具给出；签发、改动、分享声明都只在界面上（`data-ui-protected`），工具做不到。设计见 `ledger/plans/user-identity-trust.md` §9。

## 存储层

- Room 持久化会话尾巴、消息链、压缩锚点与工具调用，`sessions.tail_message_id` 指向链尾，`messages.prev_message_id` 形成分支，`turn_id` / `step_id` 为分组标记；另有 `workspaces` 表（`folder_path` 唯一）与 `session.workspace_id` 绑定；`sessions.agent_kind` 标记会话类型。现行契约见 `docs/conversation/message-chain.md`。
- `ideas` 表（`id` / `title` / `description` / `createdAt` / `updatedAt`）承载灵感记忆，按 `updatedAt` 倒序展示；`ideas.list` / `ideas.get` / `ideas.create` / `ideas.update` / `ideas.delete` 供 H5 读取与增删改，删除经前端二次确认，不经审批总线。
- `records` 表（`id` / `time` / `event`，`time` 建索引）承载日常记录，按 `time` 倒序展示；`record.list` / `record.get` / `record.add` / `record.update` / `record.delete` 供 H5 读取与增删改，`time` 由写入时生成、编辑不改，前端展示为本地时区 `yyyy-MM-dd HH:mm`；删除经前端二次确认，不经审批总线。数据库版本 8，由 `Migration(7,8)` 保留数据升级。
- `todos` 表（`id` / `text` / `done` / `createdAt`，`done` 与 `createdAt` 建索引）承载待办，按 `done` 升序、`createdAt` 倒序展示；`todo.list` / `todo.get` / `todo.add` / `todo.update` / `todo.delete` 供 H5 读取与增删改，`createdAt` 由写入时生成、编辑不改，`done` 表示是否完成且不删除行；删除经前端二次确认，不经审批总线。数据库版本 17，由 `Migration(16,17)` 保留数据升级。
- `voice_records` 表（`id` / `audioPath` / `audioMime` / `durationMs` / `rawText` / `correctedText` / `status` / `error` / `createdAt` / `updatedAt`，`createdAt` 建索引）承载语音转写，按 `createdAt` 倒序展示。音频文件单独存 `filesDir/voices/`，表内只存相对该目录的文件名，删除记录时一并清文件。数据库版本 7，由 `Migration(6,7)` 保留数据升级。
- App 私有目录作为未绑定会话的 workspace，应用内自由读写。
- 用户文件通过系统文档选择器按需导入 workspace。
- 本机存储分两类：专用目录经 SAF（`ACTION_OPEN_DOCUMENT_TREE` + `DocumentFile`）绑定单一根并持久化 URI 权限；设备目录经「所有文件访问权限」（`MANAGE_EXTERNAL_STORAGE`）用 File API 直接访问绝对路径，默认预置 Download，可管理多个目录。两类共用 `storage.access` 按 `scope` 分流，与 `app.storage`（应用内存储）分开。未授予「所有文件访问权限」时 File API 只能枚举共享目录的目录名、看不到其他应用的文件，因此绑定设备目录的会话在执行工具前必须校验授权，未授权直接提示去开启、不调用模型。

## 模型层

- 云端模型：只走云端 provider。
- 端侧兜底：接入 1–3B 端侧模型，云端优先、离线兜底；用 grammar 约束输出以支持工具调用；管理模型加载、卸载与内存压力。
