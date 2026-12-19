# record-agent 实施计划

## 目标

按 `docs/record-agent.md` 规格实现日常记录 agent：新增 `record` 会话变体、`records` 数据表、五个工具与 RPC 命令、独立时间线页与编辑页。与 `chat`、`note` 并存，不改动既有会话与笔记的行为。

## 实施阶段

六个阶段串行推进，每阶段结束构建一次，保证每一步都可独立回退。

### 阶段一：数据层

- `app/src/main/java/com/wing/mobileagent/data/Database.kt`：新增 `RecordEntity`，表名 `records`，字段 `id`（自增主键）、`time`（INTEGER）、`event`（TEXT），对 `time` 建索引；`RecordDao` 提供 `listRecords`（按 time 倒序）、`getRecord`、`insertRecord`、`updateRecord`（只更新 event）、`deleteRecord`；`@Database` 的 `entities` 加入 `RecordEntity`，版本升到 8；新增 `Migration(7,8)` 建表并建索引，注册进 `addMigrations`。
- `app/src/main/java/com/wing/mobileagent/data/RecordStore.kt`：封装 `list()` / `get(id)` / `add(event)` / `update(id,event)` / `delete(id)`；`add` 用 `System.currentTimeMillis()` 生成 `time` 后插入并返回 id；`update` 只写 `event`，保留原 `time`。
- 完成判据：构建通过；数据库从版本 7 升级后既有会话、消息与笔记保留。

### 阶段二：权限与工具

- `app/src/main/java/com/wing/mobileagent/policy/PermissionGate.kt`：模板补齐 `record.list` / `record.read` / `record.add` / `record.update` / `record.delete`，仅 `record.delete` 为 `ask`。
- `app/src/main/java/com/wing/mobileagent/tools/ToolRegistry.kt`：把工具规格构造函数提为包级函数，供 note 与 record 共用。
- `app/src/main/java/com/wing/mobileagent/tools/RecordTools.kt`：实现五个规格与执行分支；`list` 输出 `id / time / event` 文本表，`time` 格式化为本地时区 `yyyy-MM-dd HH:mm`；`add` 参数只有 `event`；`delete` 的 `display` 为事件正文摘要、`warning` 为不可恢复提示；参数与执行错误统一返回错误字符串。
- 完成判据：构建通过；工具名、参数与权限对齐规格。

### 阶段三：core 与运行时

- `app/src/main/java/com/wing/mobileagent/core/AgentCore.kt`：建会话时写入 `agent_kind`；`chat()` 按 `agent_kind` 切换工具集与 system prompt，record 分支注入记录提示段；`listSessions` 返回 `agent_kind`。
- `app/src/main/java/com/wing/mobileagent/runtime/RuntimeHost.kt`：构造 `RecordStore`、`RecordTools` 并注入。
- 完成判据：构建通过；record 会话只持有五个 record 工具，`chat` 与 `note` 的工具集不变。

### 阶段四：RPC 命令面

- `app/src/main/java/com/wing/mobileagent/config/AppConfig.kt`：新增五条 record 命令常量。
- `app/src/main/java/com/wing/mobileagent/rpc/commands/`：`ChatCommands.kt` 的 `chat.send` 接受 `agent` 参数；`NoteCommands.kt`（`defineRecordCommands`）实现 `record.list` / `record.get` / `record.add` / `record.update` / `record.delete`，校验 `event` 非空与 id 存在，`add` 的 `time` 由 store 生成；未知命令与缺参拒绝。
- 完成判据：构建通过；命令面与规格一致。

### 阶段五：H5 界面

- `app/src/main/assets/web/index.html`：创作页 `record-create-entry`、侧栏 `sidebar-record-btn`、「我的」页 `records-menu-item`；下钻页 `records-page`（含 `records-topbar`、`records-list`、`records-empty`）与 `record-editor-page`（含 `record-time-label`、`record-event-input`、`record-save-btn`）；删除确认复用 `confirm-modal`。
- `app/src/main/assets/web/app.js`：入口跳转与标题「日常记录」；列表按 `time` 倒序，正文以纯文本渲染并保留换行、不解析 HTML；新建与编辑回显、保存后刷新；左滑手势内层平移限制在 -64px 到 0、越过 -32px 吸附露出删除层、同一时刻只展开一条；删除经二次确认后调 `record.delete`；`ui.state` 记录标签、下钻页、会话 ID 与草稿并重开恢复；聊天页「+」继承 `agent_kind`，侧栏与列表「+」开干净对话会话。
- `app/src/main/assets/web/styles.css`：时间线页、编辑页、左滑动作层与空态样式。
- 完成判据：构建通过；交互步骤列给用户在真机验收。

### 阶段六：文档与收尾

- `docs/architecture.md`：在 core 层与存储层补 record-agent 段落，说明会话变体、`records` 表与工具集。
- `docs/ui.md`：在信息架构与布局树补 `records-page`、`record-editor-page` 及入口节点。
- 全量构建，整理验收步骤交接用户。

## 构建与验收

- 构建命令：`JAVA_HOME=/opt/android-toolchain/jdk-17 ./gradlew assembleDebug --offline --console=plain`。
- 每阶段以构建通过为完成判据；交互验收（入口跳转、记录增删改、左滑删除、页面恢复、数据库升级后数据保留）按 `docs/record-agent.md` 的验收清单交用户执行，代理不模拟用户操作。
