# Agent Profile 实施计划

## 目标

把 AgentCore 里硬编码的 chat / note / record 分支改为按 agent 的 Agent Profile 目录格式声明，新增智能体只需新增目录。对齐 agent `docs/agents/agent-profile-isomorphism.md` 的子集。

## 已完成

- `assets/agents/{main,note,record}`：提示词与权限级别与原硬编码逐字一致（单元测试校验）。
- `ProfileRegistry`：用户目录优先、内置兜底；未知 id 拒绝；`permissions.tools` 接受对象与数组两种形状，非法级别回落 `ask`。
- `sessions.profileSnapshot`（Room 9）；`ToolCatalog` 按 profile 过滤并拒绝未暴露工具；`ProfilePermissions` 经协程上下文覆盖本轮权限。
- RPC `agent.list`、`chat.send` 的 `agentId`；H5 智能体页由 `agent.list` 渲染。
- 首个 JVM 单元测试：`app/src/test/.../ProfileRegistryTest.kt`。
- 路由智能体：`agentId:"auto"`（`AgentRouter`，新对话默认），`routed` 事件与会话内提示。
- 应用内创建 / 编辑 / 删除（恢复默认）智能体，AI 起草（`AgentStudio`，`agent.get/save/delete/tools/draft`）。
- 界面助手：隐藏 profile `operator` + `ui.view`/`ui.act` + `ui.command`；悬浮按钮、文字或按住说话（`asr.once`）。
- 单元测试：`AgentStudioTest`、`ModelJsonTest`、`UiTreeTextTest`。
- 路由记录：`routes` 表（Room 10），重开会话仍显示路由提示；回落原因也记录。
- 自动选择页：输入 / 按住说话 → 选定后跳到新会话，返回回到该页；最近路由列表可点开。
- 应用管家（`manager`，`app.*`）与回收站（Room 11 `sessions.deletedAt`，30 天自动清除）。新对话默认先过路由（可在设置改为 main）；空对话点标题选智能体；绑定目录时直接用 main。

## 待办

- agent-specs 收录 Agent Profile 目录格式为 v2 建议目标（两端均已有事实实现后可转正）。
- 桌面经 device-link 下发 profile 的 UX（目前可用 `device.fs.write` 写 `app` 根下 `agents/<id>/`）。
- 工具命名与 agent 不一致（`fs.read` vs `read`），profile 跨端复用前需定映射或收敛。
- 编辑页暂不开放 provider/model/persona/权限级别。
- 应用管家第二阶段：provider（不读 Key）、笔记/记录批量、导出备份。
- 路线图：路由到已有会话（需「改投」与更保守的提示词），见 arch.md §10。
- 按住说话的真机录音路径未经自动化验证（device-link 无法模拟按压）。
