# 灵感记忆 Agent 实施计划

## 目标

在创作页提供 note 入口，由 agent 记录并编写用户想记住的内容。引入 note-agent，与 workspace-agent 对等：同一个 `AgentCore` 上的会话变体，会话持久字段决定它持有的工具集与 system prompt。笔记以结构化数据存于应用内，用户可在「我的 → 灵感记忆」查看与删除。

## 概念与归属

### 会话变体

- 每个会话有 `agent_kind`：`chat` 为普通对话，`note` 为灵感记忆 agent。
- 创作页点 note 进入 note 会话，会话持久标记为 `note`，历史会话重开后仍是 note 身份，可续写、更新或删除笔记。
- 普通「新对话」创建 `chat` 会话。note-agent 不与设备目录 workspace 绑定，使用专属工具集。

### 笔记数据

- Room `notes` 表，五列：`id`（主键自增）、`title`、`description`、`createdAt`、`updatedAt`。
- `description` 是用户想记住的内容的简短描述；`createdAt` 为首次记录时间，`updatedAt` 为最后修改时间。
- 列表按 `updatedAt` 倒序。
- 删除为硬删除，删除后数据不可恢复。

## 数据表与操作接口

### 数据表

`notes` 表与 `sessions.agent_kind` 同属应用数据库 `agent.db`，版本升级以保留数据的 migration 完成。

### 前端 RPC

| 命令 | 参数 | 返回 |
|---|---|---|
| `note.list` | — | `{notes:[{id,title,description,createdAt,updatedAt}]}`，按 `updatedAt` 倒序 |
| `note.get` | `id` | `{note:{id,title,description,createdAt,updatedAt}}` |
| `note.create` | `title`, `description` | `{id}`，新增笔记 |
| `note.update` | `id`, `title`, `description` | `{ok:true}`，更新笔记并刷新 `updatedAt` |
| `note.delete` | `id` | `{ok:true}` |

`note.delete` 的确认由前端二次确认弹层承担，RPC 直接执行删除。

### 数据层统一接口

`NoteStore` 对 RPC 与工具提供同一组操作：`list()` / `get(id)` / `create(title, description)` / `update(id, title, description)` / `delete(id)`。`create` 与 `update` 维护 `updatedAt`，`update` 保留原 `createdAt`。

## 工具集

### 工具清单

| 工具 | 参数 | 说明 | 权限 |
|---|---|---|---|
| `note.list` | — | 列出全部笔记（id/title/description/updatedAt） | allow |
| `note.read` | `id` | 读单条完整内容 | allow |
| `note.create` | `title`, `description` | 新增笔记，返回新 id | allow |
| `note.update` | `id`, `title`, `description` | 更新指定笔记并刷新 `updatedAt` | allow |
| `note.delete` | `id` | 硬删除指定笔记 | ask |

### 能力边界

- 发现：先 `note.list` 找已有条目，必要时 `note.read` 看全文，避免重复记录。
- 写入：同一主题已有笔记时用 `note.update`，否则 `note.create`；`title` 按 1–3 个小写英文单词加 `-` 的规则生成，`description` 只记用户想记住的内容。
- 删除：仅在用户明确要求时 `note.delete`，challenge 显示目标标题与不可恢复警示。
- 路径与越界：笔记不由文件路径定位，全部按 `id` 操作，无路径越界面。

## System Prompt

note 会话注入最小提示段：说明当前 agent 负责记录灵感记忆；每条记忆是一条标题+简短描述；`title` 用 1 到 3 个小写英文单词，单词之间用 `-` 连接，例如 `weekly-report-style`；先列出现有笔记，已有对应条目就更新而不是新建；用户要求删除时用删除工具；写好后用一句话确认。标题规则仅作提示，手动输入不强制校验。提示段随会话持久化，历史回放可读。

## 界面

### 创作页

- 创作入口网格加 note 项，点击直接进入 note 会话，聊天页标题显示「灵感记忆」。
- 其余创作入口保持结构占位。

### 灵感记忆页

- 「我的」页菜单加「灵感记忆」条目，点击进入下钻页。
- 顶栏有「新建笔记」入口；每条右侧有「编辑」与「删除」按钮。
- 列表逐条默认展开，显示标题、完整描述、创建与修改时间；排序按修改时间倒序。
- 编辑下钻页含标题与内容输入，新建或编辑均以 `note.create` / `note.update` 保存；标题 placeholder 提示 1–3 个小写英文单词用 `-` 连接，不强制校验。
- 删除按钮点击弹二次确认（显示标题与不可恢复警示），确认后删除并刷新列表，取消不变更。
- 无笔记时显示空态。
- 笔记内容以纯文本渲染，不解析 HTML。

### 侧栏导航

- 侧栏底部头像与名称点击后进入「我的」标签页并收起侧栏。
- 智能体、创作、云盘、我的四个一级标签页各带顶栏与侧栏折叠按钮，与对话页一致。

### 页面恢复与新会话继承

- H5 用 localStorage 单键 `ui.state` 记录当前标签、下钻页、设置项、会话 ID 与输入草稿；重开应用回到上次页面，聊天页按会话 ID 重新拉取历史，状态损坏或会话已删除回退到对话标签。草稿实时保存，发送或新建会话后清空。
- 聊天页顶栏「+」新开会话继承当前会话的 agent、绑定目录、模型与开关：灵感记忆会话仍为灵感记忆会话，绑定目录的会话首条消息仍绑定同一目录；侧栏与会话列表的「+」开干净的对话会话。

## 实现改动清单

- `app/src/main/java/com/wing/mobileagent/data/Database.kt`：加 `NoteEntity`、`sessions.agent_kind`、`notes` 表、`NoteDao` 的五个操作、版本 6 与保留数据的 Migration(5,6)。
- `app/src/main/java/com/wing/mobileagent/data/NoteStore.kt`：封装五个笔记操作，供 RPC 与工具共用。
- `app/src/main/java/com/wing/mobileagent/tools/NoteTools.kt`：五个工具规格与执行分支，调用权限判定；删除附 challenge 文案。
- `app/src/main/java/com/wing/mobileagent/tools/ToolRegistry.kt`：工具规格构造函数提为包级函数共用。
- `app/src/main/java/com/wing/mobileagent/policy/PermissionGate.kt`：模板补齐五项工具权限，仅 `note.delete` 为 `ask`。
- `app/src/main/java/com/wing/mobileagent/core/AgentCore.kt`：会话创建写入 `agent_kind`，`chat()` 按类型选工具集与 prompt，`listSessions` 返回 `agent_kind`。
- `app/src/main/java/com/wing/mobileagent/runtime/RuntimeHost.kt`：构造并注入 `NoteStore`、`NoteTools`。
- `app/src/main/java/com/wing/mobileagent/config/AppConfig.kt`：加五条 note RPC 命令常量。
- `app/src/main/java/com/wing/mobileagent/rpc/commands/`：`ChatCommands.kt` 的 `chat.send` 接受 `agent` 参数；`NoteCommands.kt` 登记 `note.list/get/create/update/delete` 的实现与参数校验。
- `app/src/main/assets/web/index.html` / `app.js` / `styles.css`：四个标签页顶栏、创作页 note 入口、灵感记忆页与编辑页、删除确认、note 会话状态、页面与草稿恢复、新会话继承。
- 文档同步：`docs/ui.md`、`docs/architecture.md`。

## 关键约束

- 应用 targetSdk 35；笔记数据全在应用私有数据库，不引入新的提权与外部存储依赖。
- 数据库升级必须保留既有会话与消息；`agent_kind` 缺省值为 `chat`。
- 工具权限默认 `allow`，仅 `note.delete` 为 `ask`；前端删除走二次确认，不经审批总线。
- 笔记正文按纯文本展示，不渲染 HTML。
- 笔记身份按 `id` 定位，不使用文件路径。

## 验收

- 侧栏头像与名称可进入「我的」；四个非对话标签页顶栏的折叠按钮均可用。
- 创作页 note 入口进入灵感记忆会话；说出想记住的内容后，agent 能新增笔记，「我的 → 灵感记忆」按修改时间倒序展示标题、描述与时间。
- 历史重开 note 会话后继续要求修改，更新同一条笔记且不产生重复；要求删除时弹审批 challenge，确认后笔记移除。
- 灵感记忆页可新建、编辑、删除笔记；删除弹二次确认，确认后删除并刷新，取消不变；手动标题不受英文单词规则限制。
- agent 新建的笔记标题为 1–3 个小写英文单词以 `-` 连接。
- 重开应用回到上次的标签、下钻页与会话，草稿保留；状态损坏时回退对话标签。
- 聊天页「+」新开会话继承 agent、目录、模型与开关；侧栏与列表「+」开干净的对话会话。
- 无笔记时显示空态；描述含 HTML 标签时以文本显示。
- 数据库从旧版本升级后，既有会话与消息保留，`agent_kind` 为 `chat`。
- 构建通过。
