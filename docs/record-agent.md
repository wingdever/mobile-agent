# record-agent 规格

record-agent 是 `AgentCore` 的会话变体，负责把用户说的话记为一条日常事件，并提供查看、修改与删除能力。它与普通对话 `chat`、灵感记忆 `ideas` 并存，各自持有独立的工具集与 system prompt 段。

## 1. 会话身份

- 每个会话有 `agent_kind`：`chat` 为普通对话，`ideas` 为灵感记忆，`record` 为日常记录，`todo` 为待办。
- 创作页的 record 入口、侧栏的 record 入口创建 `agent_kind=record` 的会话，聊天页标题显示「日常记录」。
- 历史 record 会话重开后仍是 record 身份，持有同一套工具与提示词，可继续新增、修改或删除记录。
- 普通「新对话」创建 `chat` 会话；聊天页「+」新开会话继承当前会话的 `agent_kind`，record 会话新开后仍是 record 会话。
- record-agent 不绑定 workspace，使用专属工具集。

## 2. 数据模型

`records` 表存于应用私有数据库 `agent.db`，业务字段只有记录时刻与事件正文，另加技术主键：

| 列 | 类型 | 含义 |
|---|---|---|
| `id` | 自增主键 | read / update / delete 按 id 定位 |
| `time` | INTEGER | 记录时刻，`System.currentTimeMillis()`，写入时生成 |
| `event` | TEXT | 事件正文，纯文本 |

- `time` 是这条记录被写入的时刻，由 `RecordStore.add()` 在服务端生成，模型不能传入、也不能通过 update 改写；update 只改 `event`，原始 `time` 不变，记录在时间线上的位置不移动。
- 用户消息里出现的「昨天」「上周」等过去时间由正文表达，agent 不做时间解析，也不据此改写 `time`。
- 列表按 `time` 倒序展示；时间以本地时区 `yyyy-MM-dd HH:mm` 呈现，平铺展示，不按日期分组。
- 不设 `updatedAt`：编辑不改变排序，时间线只按记录时刻排列。

## 3. 工具集

record 会话持有五个工具，命名与 RPC 命令共用：

| 工具 | 参数 | 行为 | 权限 |
|---|---|---|---|
| `record_add` | `event` | 新增一条记录，`time` 由 store 生成，返回新 id | allow |
| `record_list` | — | 列出全部记录（id、time、event），按 time 倒序 | allow |
| `record_read` | `id` | 按 id 读取单条完整内容 | allow |
| `record_update` | `id`, `event` | 修改指定记录的正文，`time` 不变 | allow |
| `record_delete` | `id` | 按 id 永久删除一条记录 | ask |

- 发现：用户要求修改或删除某条记录时，先 `record_list` 找到目标 id，必要时 `record_read` 看全文；用户陈述一件新事件时直接 `record_add`。
- 写入：`event` 取用户想记下的内容原文，`time` 不出现在工具参数里。
- 删除：仅在用户明确要求时调用 `record_delete`，challenge 的 `display` 为目标事件正文摘要，`warning` 为不可恢复提示。
- 所有记录按 `id` 定位，不使用文件路径，无越界面。

## 4. System prompt

record 会话注入最小提示段：说明当前 agent 负责记录日常；每条记录由系统自动记录的时刻和事件正文组成；用户说的话就是事件正文，直接新增；用户要求修改或删除某条时先列出现有记录找到 id，再更新或删除；写好后用一句话确认。提示同时说明时刻由系统自动记录，不要向用户编造或复述时间。提示段随会话持久化，历史回放可读。

## 5. RPC 命令面

| 命令 | 参数 | 返回 |
|---|---|---|
| `record.list` | — | `{records:[{id,time,event}]}`，按 `time` 倒序 |
| `record.get` | `id` | `{record:{id,time,event}}` |
| `record.add` | `event` | `{id}`，`time` 由后端生成 |
| `record.update` | `id`, `event` | `{ok:true}`，保留原 `time` |
| `record.delete` | `id` | `{ok:true}` |

- `chat.send` 接受 `agent` 参数，取值为 `record` 时按 record 的工具集与提示段执行。
- `record.delete` 的确认由前端二次确认弹层承担，RPC 直接执行删除；工具侧的删除仍走审批总线。
- `event` 为空或 id 不存在时参数校验拒绝。

## 6. 界面

### 入口

- **record-create-entry**：创作页的 record 入口，新建 `agent_kind=record` 的会话，聊天页标题显示「日常记录」。
- **sidebar-record-btn**：侧栏快捷入口，从任意下钻页直接新建日常记录会话。
- **records-menu-item**：「我的」页的「日常记录」菜单项，打开时间线页。

### 时间线页

- **records-page**：全屏下钻页，隐藏底部导航，纵向为固定顶栏与可滚动列表。
- **records-topbar**：顶栏，含返回按钮与「新建记录」入口。
- **records-list**：记录列表容器，按 `time` 倒序逐条渲染。
- **records-item***：单条记录，由滑动内层与右侧删除动作层组成。
- **records-item-inner***：滑动内层，承载 `records-time`、`records-event` 与 `records-edit`。
- **records-time**：记录时刻，格式 `yyyy-MM-dd HH:mm`。
- **records-event**：事件正文，纯文本并保留换行，不解析 HTML。
- **records-edit***：常显的 SVG 编辑图标，打开编辑页并回显该条。
- **records-delete-reveal***：右侧删除动作层，左滑时露出。
- **records-delete***：左滑露出的 SVG 删除图标，弹二次确认后调 `record.delete` 并刷新列表。
- **records-empty?**：无记录时的空态提示。
- 左滑手势：横向左移时内层跟随平移，限制在 -64px 到 0；越过 -32px 吸附露出删除层，否则回弹；同一时刻只展开一条，点别处收起；竖向滚动由浏览器处理。

### 编辑页

- **record-editor-page**：新建或编辑一条记录的全屏下钻页，隐藏底部导航。
- **record-editor-topbar**：顶栏，含返回按钮。
- **record-time-label**：记录时刻，只读展示；新建时展示当前时刻，编辑时展示原时刻，均不可修改，后端写入时以系统时刻为准。
- **record-event-input**：事件正文输入框。
- **record-save-btn**：正文为空时提示；按编辑页是否已有 id 调 `record.add` 或 `record.update`，保存后返回时间线页并刷新。
- **record-editor-back-btn** 与 **records-back-btn**：编辑页返回时间线页，时间线页返回来源标签页。
- 删除二次确认复用 `confirm-modal`：标题「删除日常记录」，正文含事件正文摘要与不可恢复警示。

### 页面恢复

- H5 用 localStorage 单键 `ui.state` 记录当前标签、下钻页、设置项、会话 ID 与输入草稿；重开应用回到上次页面。
- 历史 record 会话按 `session.list` 会话行的 `profile_id` 恢复为 record 会话，标题显示「日常记录」。
- 状态损坏或会话已删除时回退到对话标签；草稿实时保存，发送或新建会话后清空。

## 7. 实现构成

- `data/Database.kt`：新增 `RecordEntity` 与 `records` 表；`RecordDao` 提供 `listRecords` / `getRecord` / `insertRecord` / `updateRecord` / `deleteRecord` 五个操作；数据库版本升到 8，加入 `Migration(7,8)` 以保留数据的方式建表并对 `time` 建索引。
- `data/RecordStore.kt`：`list()` / `get(id)` / `add(event)` / `update(id,event)` / `delete(id)`，供 RPC 与工具共用；`add` 内部生成 `time`，`update` 不触碰 `time`。
- `tools/RecordTools.kt`：五个工具的规格与执行分支，调用权限判定；删除附 challenge 文案。
- `tools/ToolRegistry.kt`：工具规格构造函数提为包级函数，供 note 与 record 共用。
- `policy/PermissionGate.kt`：模板补齐五项工具权限，仅 `record_delete` 为 `ask`。
- `core/AgentCore.kt`：会话创建写入 `agent_kind`；`chat()` 按类型选工具集与 prompt；`listSessions` 返回 `agent_kind`。
- `runtime/RuntimeHost.kt`：构造并注入 `RecordStore`、`RecordTools`。
- `config/AppConfig.kt`：新增五条 record RPC 命令常量。
- `rpc/commands/`：`ChatCommands.kt` 的 `chat.send` 接受 `agent` 参数；`IdeasCommands.kt` 的 `defineRecordCommands` 登记五条 record 命令及参数校验。
- `assets/web/index.html` / `app.js` / `styles.css`：创作页 record 入口、侧栏 record 入口、「我的」页记录菜单、时间线页与编辑页、删除二次确认、record 会话状态与页面恢复。

## 8. 关键约束

- 应用 targetSdk 35；记录数据全在应用私有数据库，不引入新的提权与外部存储依赖。
- 数据库升级必须保留既有会话、消息与笔记；`agent_kind` 缺省值为 `chat`。
- `time` 由服务端生成，工具不接受 time 参数，编辑不改写 time。
- 工具权限默认 `allow`，仅 `record_delete` 为 `ask`；前端删除走二次确认，不经审批总线。
- 事件正文按纯文本展示，不渲染 HTML；身份按 `id` 定位，不使用文件路径。

## 9. 验收

- 创作页 record 入口、侧栏 record 入口进入日常记录会话，聊天页标题显示「日常记录」；历史 record 会话重开后仍是 record 身份。
- 说出一件日常事件后，agent 调用 `record_add` 新增记录；「我的 → 日常记录」按记录时刻倒序显示时间与事件正文。
- 要求修改某条记录时，agent 先列出记录找到 id，更新后正文变化、时间不变、排序位置不变。
- 要求删除时工具侧弹审批 challenge，确认后记录移除；审批文案含事件摘要与不可恢复警示。
- 时间线页可新建、编辑、删除记录；删除弹二次确认，确认后刷新、取消不变；正文为空不保存。
- `time` 显示为本地时区 `yyyy-MM-dd HH:mm`；正文含 HTML 标签时以纯文本显示；无记录时显示空态。
- 记录时刻由系统生成，用户消息里的「昨天」等时间词不被解析为记录时刻、也不改写既有记录。
- 重开应用回到上次页面与会话，草稿保留；聊天页「+」继承 agent，侧栏与列表「+」开干净的对话会话。
- 数据库从版本 7 升级后，既有会话、消息与笔记保留，已有会话 `agent_kind` 为 `chat`。
- 构建通过。
