# 消息链契约

## 适用范围

会话存储与协议的现行形态：一条会话是消息链的一条尾巴，手机端与电脑端实现同一套命令与回放语义，对外命令采用 `<domain>.<verb>` 与 `RpcRequest(fn, params, callId)` 帧格式。

## 数据模型

### 会话尾巴

- `sessions` 行是会话在列表中的代表，也是一条尾巴：`tail_message_id` 指向该会话当前末端的消息。
- 列：`id`、`title`、`agent_kind`、`profile_snapshot`、`workspace_id`、`model`、`discarded_at`、`deleted_at`、`created_at`、`updated_at`。
- `discarded_at` 非空表示该尾巴已被取代，不再追加消息；`session.list` 默认只列 `discarded_at` 为空且未进回收站的行。
- `deleted_at` 表示回收站，与 `discarded_at` 正交；废弃尾巴不进回收站，不受回收站到期清理影响。
- 标题、智能体快照、工作区绑定与模型随每条尾巴行保存；同一条对话的新尾巴继承这些归属元数据。

### 消息链

- `messages` 表按 `prev_message_id` 串成一条跨轮次连续的链，链首的 `prev_message_id` 为空；一条会话的全部可见历史是从其尾巴沿 `prev_message_id` 回溯至链首的路径，模型回放与界面投影在最近可达压缩锚点处截断。
- 列：`id`、`prev_message_id`、`role`、`content`、`thought`、`tool_call_id`、`turn_id`、`step_id`、`turn_seq`、`step_seq`、`created_at`、`think_ms`、`input_tokens`、`output_tokens`、`reasoning_tokens`、`cached_tokens`。
- `turn_id` 与 `step_id` 是分组标记，轮次与步骤由消息的分组字段与组内序号投影得出，不设独立的轮次表与步骤表。
- 多个消息可以指向同一个 `prev_message_id`，分叉由此形成。已落库的前驱消息只读，分叉只通过新增消息并指向已有前驱完成。
- `calls` 表保存助手消息的工具调用请求：`id`、`reply_id`、`seq`、`call_id`、`name`、`arguments`，`reply_id` 指向 `messages.id`。工具执行结果以 `role = "tool"`、`tool_call_id` 的消息结点挂在链上，按 `call_id` 与调用配对。

### 压缩锚点

- `compaction_anchors` 表保存摘要正文与覆盖边界：`id`、`covers_until_message_id`、`summary`、`created_at`；锚点归属由覆盖消息在链上的可达性决定，不另存会话归属。
- 摘要不混入消息链，原链完整保留可追溯；`covers_until_message_id` 指向摘要所替代的最后一条消息。
- 回放时沿当前尾巴的 `prev_message_id` 回溯，取最近的可达锚点，从锚点覆盖的消息之后开始输出；锚点之前的内容不进入模型上下文。
- 锚点按消息位置生效，共享前缀内的锚点被子分支自然继承；废弃尾巴上的锚点不影响从同一前缀分出的新分支。

### 路由与工作区

- `routes` 表独立保存自动选择的决策（用户输入文本、目标智能体、理由、候选列表、模型、耗时、`session_id`、`step_id`），不进入消息链与模型上下文。
- 界面在可见消息的分组内按 `step_id` 附上路由说明；`route.recent` 保留全部历史决策，不受尾巴废弃影响。
- `workspaces` 表保存设备目录绑定，由 `sessions.workspace_id` 引用。

### 数据库版本与迁移

- 数据库版本为 20，消息链与压缩锚点按上述结构落表；已有真实数据在应用进程停止后经 adb 一次性转换，应用内不含兼容旧结构的分支。

## 命令与事件

### 帧格式与事件

- 帧格式为 `RpcRequest(fn, params, callId)` 与 `RpcEvent`。
- 流式事件为 `token`、`reasoning`、`system-prompt`、`step-start`、`step-done`、`tool_calls`、`tool_call`、`tool_result`、`stats`、`turn-end`、`routed`。

### 会话命令

- `session.create {payload: {name, profile_id, workspace_path?}}`：建立尚无消息的尾巴会话，返回会话行。
- `session.list {workspace_path?, include_deleted?}`：返回未废弃的尾巴行，按 `updated_at` 倒序。
- `session.trajectory {session_id}`：沿尾巴回溯并投影为轮次 → 步骤 → 消息与调用。
- `session.branch {session_id, from_message_id}`：从指定消息处分出一条新尾巴，新会话行的 `tail_message_id` 指向 `from_message_id`，返回新会话行；旧会话保持原样。
- `session.discard {session_id}`：将指定尾巴标为 `discarded_at`，此后不再向其追加消息。
- `session.update {payload: {id, name}}`、`session.delete {payload: {id, hard?}}`、`session.restore {payload: {id}}`。

### 对话命令

- `chat.send {session_id, messages?, model?, effort?, search?, uiCommands?}`：携带 `messages` 时先追加该用户输入再生成回复；省略 `messages` 时从尾巴指向的用户消息之后生成回复，用于复用已有用户消息后的重生成。
- `chat.stop`：中止当前流式调用，已生成内容保留在消息链上。

### 读命令

- `message.list {step_id, session_id?}`：按分组返回步骤内的消息行；带 `session_id` 时只返回该尾巴链路上的消息，避免共享前缀步混入其它分支的回复。
- `route.list {sessionId}`、`route.recent {limit}`：分别返回指定会话的路由与最近路由决策。

## 操作

### 普通续聊

在当前会话的尾巴之后追加用户输入与助手回复，前移 `tail_message_id` 与 `updated_at`，尾巴身份不变。

### 重新生成

- 复用最后一条用户消息，从它之后分出新的助手消息链；先以 `session.discard` 标废弃旧尾巴，再以 `session.branch` 指向那条用户消息，最后以省略 `messages` 的 `chat.send` 生成回复。
- 旧尾巴及其回复留在库中可追溯，界面不提供切回入口。
- 连续重新生成在同一条用户消息处累积多个废弃尾巴，只有最新尾巴出现在 `session.list` 中。

### 压缩

达到压缩条件时生成摘要并写入 `compaction_anchors`，`covers_until_message_id` 取当时的末端消息；后续消息继续追加在锚点之后。

### 硬删除

- `session.delete` 带 `hard`，以及回收站彻底清除或到期清理时，先沿该尾巴回溯消息链，再减去所有其它尾巴（含回收站与废弃尾巴）可达的消息，仅删除本尾巴独有的消息及其 `calls`，并删除覆盖这些消息的压缩锚点，最后删除 `sessions` 行；共享前缀由其它尾巴保留。
- 软删除只写 `deleted_at`，消息、调用与锚点保持原样，恢复后完整可用。

## 回放与投影

### 模型上下文

从尾巴沿 `prev_message_id` 回溯至链首或最近可达压缩锚点，系统提示消息置顶；助手的工具调用从 `calls` 表还原，工具结果按 `call_id` 配对；废弃尾巴上的消息不在可达路径内，不会进入模型上下文。

### 界面投影

`session.trajectory` 按 `turn_id` 与 `step_id` 分组投影，轮号与步骤号取分组内的 `turn_seq` 与 `step_seq`，调用结果按 `call_id` 归入对应调用；废弃尾巴不参与投影。

## 验证

单测覆盖复用分叉、废弃尾巴过滤、工具调用按 `call_id` 配对、压缩锚点继承与硬删除清理、投影轮号与迁移前后数据一致性；构建与静态检查随实现进行，真机交互由用户验收。
