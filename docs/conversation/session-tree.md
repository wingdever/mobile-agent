# 会话树契约

## 适用范围

本文件留档会话树形态的契约与表结构，对应数据库版本 19。

## 数据表

### 会话与派生

- `sessions`：`id`、`title`、`model`、`workspace_id`、`agent_kind`、`profile_snapshot`、`deleted_at`、`created_at`、`updated_at`。
- `session_forks`：`child_session_id`（主键）、`parent_session_id`、`parent_boundary_seq`、`created_at`；两条外键均指向 `sessions.id`，删除方式为级联。
- `workspaces`：`id`、`folder_path`（唯一）、`folder_name`、`created_at`、`updated_at`。

### 轮次与内容

- `turns`：`id`、`session_id`、`status`（running / done / stopped）、`started_at`、`ended_at`。
- `steps`：`id`、`turn_id`、`seq`、`status`、`started_at`、`ended_at`。
- `messages`：`id`、`step_id`、`role`（user / assistant / system / tool）、`content`、`tool_call_id`、`thought`、`created_at`、`think_ms`、`input_tokens`、`output_tokens`、`reasoning_tokens`、`cached_tokens`。
- `calls`：`id`、`reply_id`（指向 `messages.id`）、`seq`、`call_id`、`name`、`arguments`；工具结果以 `role = "tool"`、`tool_call_id` 的消息行保存。
- `routes`：`id`、`session_id`、`step_id`、`text`、`agent_id`、`reason`、`routed`、`candidates`、`model`、`latency_ms`、`created_at`。

## 读路径

### 模型回放

`ConversationStore.surface` 按步骤与消息自增 id 顺序回放，助手的工具调用从 `calls` 表还原；遇到 `session_forks` 时递归回放父会话到 `parent_boundary_seq` 为止并冻结继承段，父会话后续变化不影响子；系统提示消息置于回放结果最前。

### 界面读取

`ConversationStore.trajectory` 按 turn → step → messages + calls 返回指定会话自己的轮次，不递归 fork 父链；`message.list` 返回单步消息行；`route.list` 与 `route.recent` 返回路由决策。

## 命令

- `session.create {payload: {name, profile_id, workspace_path?}}`：创建会话行。
- `session.fork {session_id, boundary}`：按边界派生子会话行并写入 `session_forks`，父会话不变；`boundary = "before-last-user"` 取最后一条用户消息之前的最后一条消息 id 作为冻结边界；数字边界直接作为消息 id 上限；缺省取已完成消息的最大 id。
- `session.list`、`session.trajectory`、`session.update`、`session.delete`、`session.restore`、`message.list`、`route.list`、`route.recent`。
- `chat.send {messages, sessionId?, model?, effort?, search?, uiCommands?}`：只提交本轮用户输入，历史由运行时从本地回放补齐。

## 重新生成

以 `session.fork {session_id, boundary: "before-last-user"}` 从最后一条用户消息之前派生子会话，再以同一条用户输入在子会话上 `chat.send`；父会话与旧回复完整保留，子会话在界面上表现为一条独立会话。
