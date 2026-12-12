# 协议面对齐

## 决策

mobile-agent 的 loopback RPC 以 agent 的对外语义为准：严格参数校验、step 分层消息、按模型查询能力、settings 与 providers 分离的命令面、服务端 challenge 审批、流式命令 SSE 与非流式 JSON。provider 配置经 `config.providers.get` / `config.providers.upsert` 读写。`fs.write` 与 `fs.list` 只作为模型工具名，不进 RPC 命令面。

## 背景与约束

agent-specs 的规范取自 agent 事实语义，mobile-agent 是后实现的客户端，协议层差异没有保留理由。本地客户端没有多 workspace、preset、compaction 等能力，这些按子集处理。

## 取舍

- 不保留宽松参数解析：严格 schema 与 agent 一致。
- 不把 `fs.write` / `fs.list` 暴露为 RPC 命令：与 agent 的工具层边界一致；H5 文件面板因此只保留读取与导入。
- 不用 `config.get` / `config.set` 读写 providers：settings 与 providers 在 agent 中分离。
- `control.confirm` 以 `confirmationId` 确认，拒绝经扩展 `approved: false`。

## 后果与边界

协议面变更需同步 agent-specs 并走 PR 评审；能力子集的补齐由本仓排期，不进跨实现约定。
