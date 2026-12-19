# 协议面对齐

## 决策

mobile-agent 的 loopback RPC 以 agent 的对外语义为准：严格参数校验、step 分层消息、按模型查询能力、settings 与 providers 分离的命令面、服务端 challenge 审批、流式命令 SSE 与非流式 JSON。provider 配置经 `config.providers.get` / `config.providers.upsert` 读写。`fs.write` 与 `fs.list` 只作为模型工具名，不进 RPC 命令面。

两端都有的命令与事件用 agent 的名字与形状：写命令以 `payload` 包裹（`agent.upsert`、`session.update/delete/restore`），事件用 `system-prompt`、`tool_call`、`tool_result`、`turn-end {status, reason}`。只有本端有的（笔记、记录、语音、记忆、回收站视图、路由记录、`tool_calls`/`step-done`/`stats` 等事件）是扩展，名字列在 agent-specs `fixtures/v1/impl/mobile-agent.json`。命令按 agent `core/rpc/registry.js` 的形式登记（`RpcRegistry.define`）。

## 背景与约束

agent-specs 的规范取自 agent 事实语义，mobile-agent 是后实现的客户端，协议层差异没有保留理由。本地客户端没有多 workspace、preset、compaction 等能力，这些按子集处理。

## 取舍

- 不保留宽松参数解析：严格 schema 与 agent 一致。
- 不把 `fs.write` / `fs.list` 暴露为 RPC 命令：与 agent 的工具层边界一致；H5 文件面板因此只保留读取与导入。
- 不用 `config.get` / `config.set` 读写 providers：settings 与 providers 在 agent 中分离。
- `control.confirm` 以 `confirmationId` 确认，拒绝经扩展 `approved: false`。
- 不保留旧命令名（`agent.save`、`session.rename`、`trash.restore`、`trash.purge`）与旧事件名（`system`、`tool_start`、`tool_end`）的兼容：命令面只在本机 H5 与对外服务间使用，一次改齐。
- 回收站视图 `trash.list` 留作扩展：它带到期时间，agent 用 `session.list {includeDeleted}` 表达同一集合但无到期语义。
- 文件工具不改成 agent 的短名（`read`、`grep`）：理由见 agent-specs `docs/v1/tools/README.md`。

## 后果与边界

协议面变更需同步 agent-specs（约定文档与本端实现清单）并走 PR 评审；能力子集的补齐由本仓排期，不进跨实现约定。
- 能力靠问不靠猜：一端独有的命令与参数，H5 先查 `control.catalog` 再用；失败按 `error` 事件的 `code` 分支，不匹配翻译后的文本。
