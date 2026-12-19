# 文件管理 Agent 实施计划

## 目标

在设备目录之上提供文件管理 agent：会话按设备目录归属，引入 workspace 概念承载工作目录，让模型通过 `fs.*` 工具了解目录组织与内容、重新组织目录、删除内容。所有路径相对 workspace 根解析，操作限定在绑定子树内。应用内存储、SSH、ADB 与现有对话行为不变。

## 概念与归属

### 会话归属

- 设备目录子页里每个目录条目可下拉出会话表，会话表里可新建会话。
- 会话按设备目录归属：新建会话自动关联该条目的 workspace（不存在则按条目路径建一条）。
- 一个设备目录条目对应一条 workspace，该目录下多个会话共享这条 workspace。
- 设备目录条目被移除时，保留绑定它的会话与消息，把会话标记为目录失效；agent 工具调用时提示重新选择目录。

### Workspace 与设备目录

- 两套数据并存、通过路径关联：设备目录条目在 SharedPreferences `external_storage` 的 `managed_entries`，workspace 在 Room `workspaces` 表。
- `workspaces.folder_path` 取设备目录条目的绝对路径，`folder_name` 取条目名；session 通过 `workspace_id` 关联 workspace。
- 工具调用的 `path` 是相对 workspace 根的 POSIX 风格路径，拒绝绝对路径、`..` 越界与超出根的解析结果；空字符串表示根。

## 工具集

### 分流

会话绑定 workspace 时用文件管理工具集，未绑定时用现有 workspace 工具集。分流在后端按会话是否绑定完成，前端不传目录 id。

### 工具清单

沿用 `fs.*` 前缀，现有 `fs.read` / `fs.write` / `fs.list` 保留，新增：

- `fs.mkdir`：新建目录。
- `fs.move`：移动或重命名，源与目标都必须在当前 workspace 子树内。
- `fs.delete`：只删文件与空目录，永久删除；非空目录必须先清空才能删。
- `fs.search`：按名称、类型、大小、修改时间筛选与统计。
- `fs.stat`：查看单个文件/目录元信息。

### 能力边界

- 了解目录：按需 `fs.list` + `fs.search` + `fs.stat`，不预先 dump 整棵文件树。
- 重组：`fs.mkdir` + `fs.move` + `fs.delete`。
- 删除安全：只删文件与空目录，永久删除不可逆；approval challenge 展示人类可读的目标清单与「永久删除不可恢复」警示。不另建操作日志——删除本就是工具调用，会话历史里的 tool_calls、结果与审批记录即完整记录。
- 审批：读类（`fs.read` / `fs.list` / `fs.search` / `fs.stat`）配 `allow`；写删类（`fs.write` / `fs.mkdir` / `fs.move` / `fs.delete`）配 `ask`，每次调用弹 challenge。

## System Prompt

新增最小 workspace 段，在现有提示组装里注入：说明当前工作目录根、文件工具用法、`path` 相对根解析、删除边界（只删文件与空目录、永久删除不可恢复）。模型只从提示词知道工作目录，不接收绝对路径。

## 界面

### 设备目录子页

- 每个目录条目右侧增加下拉入口，展开该条目归属的会话表。
- 会话表支持新建会话；新建后进入聊天页，会话自动绑定该条目 workspace。

### 会话与失效

- 会话标题或聊天页顶栏回显绑定的设备目录名，便于确认当前工作目录。
- 目录被移除后，该目录下会话仍可打开历史，但发消息时提示目录失效、需重新绑定。

## 实现改动清单

- `app/src/main/java/com/wing/mobileagent/data/Database.kt`：Room 增加 `workspaces` 表（`id` / `folder_path` / `folder_name` / 时间戳）与 `sessions.workspace_id`；提供 workspace 的增删改查与按 session 查询。
- `app/src/main/java/com/wing/mobileagent/tools/ToolRegistry.kt`：接收当前会话的 workspace 根，新增五个 `fs.*` 工具规格与执行分支；所有路径相对根解析并校验越界；审批配置补齐新工具。
- `app/src/main/java/com/wing/mobileagent/core/AgentCore.kt`：按会话是否绑定 workspace 选择工具集；组装 system prompt 的 workspace 段；`chat.send` 处理目录失效会话的提示。
- `app/src/main/java/com/wing/mobileagent/policy/PermissionGate.kt`：模板补齐新工具的 allow/ask 分级。
- `app/src/main/java/com/wing/mobileagent/policy/ApprovalBus.kt`：challenge payload 支持人类可读的目标清单与警示文案。
- `app/src/main/java/com/wing/mobileagent/rpc/commands/ChatCommands.kt`：`session.list` 支持按 workspace 过滤；`chat.send` 接受可选的 workspace 绑定信息。
- `app/src/main/assets/web/index.html` / `app.js` / `styles.css`：设备目录条目的下拉会话表、新建会话、workspace 回显与目录失效提示。
- 文档同步：`docs/architecture.md`、`docs/ui.md`、`docs/local-storage.md`。

## 关键约束

- 应用 targetSdk 35；设备目录访问沿用 `MANAGE_EXTERNAL_STORAGE` + File API，不引入新的提权。
- 工具路径必须相对 workspace 根，越界一律拒绝。
- 删除不可逆，只删文件与空目录，challenge 必须显式警示。
- workspace 与设备目录条目是两套并存数据，仅通过路径关联，不合并存储。

## 验收

- 设备目录每个条目能下拉会话表并新建会话；新会话自动绑定该条目 workspace，同一条目多个会话共享。
- 绑定 workspace 的会话中，模型能列出并搜索目录、查看元信息、新建目录、移动重命名、删除文件与空目录。
- 路径越界（绝对路径、`..`、超出根）被拒绝；非空目录删除被拒绝。
- 删除 challenge 显示目标清单与不可恢复警示；写删操作逐次弹审批，读操作不弹；会话历史保留完整工具调用与审批记录。
- 设备目录移除后，其会话历史仍可查看，发消息时提示目录失效。
- 未绑定 workspace 的会话工具行为、应用内存储与 SSH/ADB 行为不变。
- 构建通过。
