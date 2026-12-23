# todo-agent 规格

todo-agent 是 `AgentCore` 的会话变体，负责把用户想做、打算做或要完成的事记成一条待办，并提供查看、勾选完成、修改与删除能力。它与普通对话 `chat`、灵感记忆 `ideas`、日常记录 `record` 并存，各自持有独立的工具集与 system prompt 段。三条数据线按「是否有执行意图」划界：日常记录收已发生的事与当下状态，灵感记忆收不指向执行的想法与知识，待办收想做、打算做或要完成的事（含项目级意图）。

## 1. 会话身份

- 每个会话有 `agent_kind`：`chat` 为普通对话，`ideas` 为灵感记忆，`record` 为日常记录，`todo` 为待办。
- profile id 为 `todo`，名称「待办 / Todos」，内置于 `assets/agents/todo/`。
- 智能体页的待办卡片或输入 `@待办` 创建 `agent_kind=todo` 的会话，聊天页标题显示「待办」。
- 历史 todo 会话重开后仍是 todo 身份，持有同一套工具与提示词，可继续新增、勾选、修改或删除。
- 普通「新对话」创建 `chat` 会话；聊天页「+」新开会话继承当前会话的 `agent_kind`，todo 会话新开后仍是 todo 会话。
- todo-agent 不绑定 workspace，使用专属工具集。

## 2. 数据模型

`todos` 表存于应用私有数据库 `agent.db`，业务字段只有正文、完成状态与创建时刻，另加技术主键：

| 列 | 类型 | 含义 |
|---|---|---|
| `id` | 自增主键 | read / update / delete 按 id 定位 |
| `text` | TEXT | 待办正文，纯文本 |
| `done` | INTEGER | 0 未完成，1 已完成 |
| `createdAt` | INTEGER | 记录时刻，`System.currentTimeMillis()`，写入时生成 |

- `done` 是业务事实；勾选完成与取消完成只改 `done`，不删除行，也不改写 `text` 与 `createdAt`。
- 不设 `updatedAt`、`completedAt` 与排序序号：列表顺序可由 `done` 与 `createdAt` 推导。
- 列表按 `done` 升序、`createdAt` 倒序展示（未完成在前，各自按创建时间从新到旧）；完成状态变化时条目在列表中的位置随之变化。
- 创建时刻以本地时区 `yyyy-MM-dd HH:mm` 呈现，附在正文下方，不按日期分组。
- 截止时间、提醒、重复、优先级不在本版范围内。

## 3. 工具集

todo 会话持有五个工具，命名与 RPC 命令共用：

| 工具 | 参数 | 行为 | 权限 |
|---|---|---|---|
| `todo_list` | — | 列出全部待办（id、text、done、createdAt），按 done 升序、createdAt 倒序 | allow |
| `todo_read` | `id` | 按 id 读取单条完整内容 | allow |
| `todo_add` | `text` | 新增一条未完成待办，createdAt 由 store 生成，返回新 id | allow |
| `todo_update` | `id`, `text?`, `done?` | 修改正文、设置完成状态或两者同时修改，createdAt 不变；至少提供一项 | allow |
| `todo_delete` | `id` | 永久删除一条待办 | ask |

- 发现：用户陈述一件要做的事时直接 `todo_add`；要求勾选完成、取消完成或改正文时先 `todo_list` 找到目标 id，再 `todo_update`；要求删除时先 `todo_list` 找到 id，再 `todo_delete`。
- 写入：`text` 取用户想记下的内容原文，不加「待办：」等前缀，`createdAt` 不出现在工具参数里。
- 删除：仅在用户明确要求时调用 `todo_delete`，challenge 的 `display` 为目标正文摘要，`warning` 为不可恢复提示。
- 所有待办按 `id` 定位，不使用文件路径，无越界面。

## 4. System prompt

todo 会话注入最小提示段：说明当前 agent 负责记录待办；用户说的话就是一条待办正文，用 `todo_add` 新增；创建时刻由系统自动记录，不要编造或复述时间。用户说「做完了」「完成 X」「取消完成」或要求改正文时，先用 `todo_list` 找到目标 id，再用 `todo_update` 改 `done` 或 `text`；用户明确要求删除时用 `todo_delete`，其余情况不要删除。写好后用一句话向用户确认。提示段随会话持久化，历史回放可读。

路由用途按「是否有执行意图」划界，写入各 profile 的 `description` / `description_zh`：

- `todo` 用于：想做、打算做、要完成的事，包括「买牛奶」「明天交报告」「想做一个读书 App」，做完可以勾掉；不用于：已发生的事或当下状态（交给日常记录）、不指向执行的想法或知识（交给灵感记忆）。
- `ideas` 用于：不指向执行的想法、灵感、知识点、清单，如「读书 App 支持划线导出」；「不用于」明确排除「想做、打算做的事（交给待办）」。`record` 与 `main` 的「不用于」也补上待办事项。
- `manager` 用途补上整理待办；工具权限中 `todo_list`、`todo_read` 为 allow，`todo_add`、`todo_update`、`todo_delete` 为 ask。
- `AgentRouter.PRIORITY` 顺序为 `record, todo, ideas, manager, operator, workspace, translator, ssh`，main 兜底；待办排在灵感记忆之前，短状态播报规则只匹配陈述自身状态或动态的短句，不吞「买牛奶」这类动作短句。

## 5. RPC 命令面

| 命令 | 参数 | 返回 |
|---|---|---|
| `todo.list` | — | `{todos:[{id,text,done,createdAt}]}` |
| `todo.get` | `id` | `{todo:{id,text,done,createdAt}}` |
| `todo.add` | `text` | `{id}`，`createdAt` 由后端生成 |
| `todo.update` | `id`, `text?`, `done?` | `{ok:true}`，`createdAt` 不变 |
| `todo.delete` | `id` | `{ok:true}` |

- `chat.send` 接受 `agentId` 参数，取值为 `todo` 时按 todo 的工具集与提示段执行。
- `todo.update` 的 `done` 取布尔值；`text` 与 `done` 至少提供一个。
- `todo.delete` 的确认由前端二次确认弹层承担，RPC 直接执行删除；工具侧的删除仍走审批总线。
- `text` 为空或 id 不存在时参数校验拒绝。

## 6. 界面

### 入口

- **agent-card[todo]**：智能体页的待办卡片，新建 `agent_kind=todo` 的会话，聊天页标题显示「待办」；输入 `@待办` 有同样效果。
- **todos-menu-item**：「我的」页的「待办」菜单项，打开待办列表页。
- **speak-toggle**：todo 会话显示勾选图标，指向待办列表页；从该页返回时回到原会话聊天页。

### 待办列表页

- **todos-page**：全屏下钻页，隐藏底部导航，纵向为固定顶栏与可滚动列表。
- **todos-topbar**：顶栏，含返回按钮与「新建待办」入口。
- **todos-list**：列表容器，逐条渲染 `todos-item*`，按 `done` 升序、`createdAt` 倒序。
- **todos-item***：单条待办，由滑动内层与右侧删除动作层组成。
- **todos-item-inner***：滑动内层，承载 `todos-check*`（SVG 勾选框）、`todos-text`、`todos-time`、`todos-edit*` 与 `todos-delete-reveal*`。
- **todos-check***：勾选框，点按调 `todo.update` 切换 `done`；已完成条目的正文加删除线并降低对比度，不隐藏条目。
- **todos-time**：创建时刻，格式 `yyyy-MM-dd HH:mm`，纯文本展示。
- **todos-text**：待办正文，纯文本并保留换行，不解析 HTML。
- **todos-edit***：常显的 SVG 编辑图标，打开编辑页并回显该条。
- **todos-delete***：左滑露出的 SVG 删除图标，弹二次确认后调 `todo.delete` 并刷新列表。
- **todos-empty?**：无待办时的空态提示。
- 左滑手势：横向左移时内层跟随平移，限制在 -64px 到 0；越过 -32px 吸附露出删除层，否则回弹；同一时刻只展开一条，点别处收起；竖向滚动由浏览器处理。

### 编辑页

- **todo-editor-page**：新建或编辑一条待办的全屏下钻页，隐藏底部导航，纵向为固定顶栏与正文输入区。
- **todo-editor-topbar**：顶栏，含返回按钮。
- **todo-created-label**：创建时刻，只读展示；新建时展示当前时刻，编辑时展示原时刻，均不可修改。
- **todo-text-input**：待办正文输入框。
- **todo-save-btn**：正文为空时提示；按编辑页是否已有 id 调 `todo.add` 或 `todo.update`，保存后返回待办列表页并刷新列表。
- **todo-editor-back-btn** 与 **todos-back-btn**：编辑页返回待办列表页，列表页返回来源标签页。
- 删除二次确认复用 `confirm-modal`：标题「删除待办」，正文含待办正文摘要与不可恢复警示。

### 页面恢复与其他界面

- H5 用 localStorage 单键 `ui.state` 记录当前标签、下钻页、设置项、会话 ID 与输入草稿；重开应用回到上次页面。
- 历史 todo 会话按 `session.list` 会话行的 `profile_id` 恢复为 todo 会话，标题显示「待办」。
- 状态损坏或会话已删除时回退到对话标签；草稿实时保存，发送或新建会话后清空。
- 「我的」页菜单列出待办；智能体卡片含待办与勾选图标；会话列表按 agent 分组含待办组，空组不显示；`agentNames` 含 `todo` 的中文名；工具分组标签含「待办工具」。
- 系统返回键从待办编辑页回到待办列表页，从待办列表页返回来源标签页；从 todo 会话的数据按钮进入的待办列表页返回原会话聊天页。

## 7. 实现构成

- `data/Database.kt`：新增 `TodoEntity` 与 `todos` 表，对 `done`、`createdAt` 建索引；数据库版本升到 17，加入 `Migration(16,17)` 以保留数据的方式建表，由编译同步当前 schema 到 `app/schemas/current.json`。
- `data/TodoStore.kt`：`list()` / `get(id)` / `add(text)` / `update(id, text, done)` / `delete(id)`，供 RPC 与工具共用；`add` 内部生成 `createdAt`，`done` 缺省 0。
- `assets/tools/todo/*.json`：五个工具规格，中英文描述，`group` 为 `todo`。
- `tools/TodoTools.kt`：五个工具的规格与执行分支，调用权限判定；删除附 challenge 文案。
- `tools/ToolCatalog.kt`：按 `todo_` 前缀分发到 `TodoTools`。
- `assets/agents/todo/`：`config.json`、`instructions.md`、`instructions.zh.md`、`tools.json`。
- `core/AgentRouter.kt`：`PRIORITY` 加入 `todo`；同步更新 `assets/agents/{record,ideas,main,manager}/config.json` 的用途描述，以及 `manager/tools.json` 与 `manager/config.json` 中 `todo_*` 的权限。
- `runtime/RuntimeHost.kt`：构造并注入 `TodoStore`、`TodoTools`、`ToolCatalog` 与 `RpcRouter`。
- `rpc/RpcRouter.kt`：登记 `defineTodoCommands(todoStore)`。
- `rpc/commands/IdeasCommands.kt`：登记五条 `todo.*` 命令及参数校验。
- `assets/web/`：智能体卡片图标、我的页入口、待办会话数据按钮，待办列表页与编辑页，勾选与删除交互，`ui.state` 恢复，`core.js` 的 `agentNames`、`agents.js` 的分组与工具标签。
- `assets/web/js/i18n.js`：新增界面文案的英文对应；`assets/docs/app-guide.md` 与 `app-guide.zh.md`、`docs/ui.md`、`arch.md` 同步说明。
- 测试：`TodoStoreTest`、`ToolDefinitionsTest`、`SpecFixturesTest`、`ModelJsonTest`、`ProfileRegistryTest`、`I18nTest`、`BackendI18nTest`。

## 8. 关键约束

- 应用 targetSdk 35；待办数据全在应用私有数据库，不引入新的提权与外部存储依赖。
- 数据库升级必须保留既有会话、消息、笔记与记录；`todos` 表由版本 17 的迁移建立。
- `createdAt` 由服务端生成，工具不接受该参数，编辑不改写 `createdAt`。
- 工具权限默认 `allow`，仅 `todo_delete` 为 `ask`；前端删除走二次确认，不经审批总线。
- 正文按纯文本展示，不渲染 HTML；身份按 `id` 定位，不使用文件路径。
- 勾选完成不删除行、不改正文与创建时刻；删除仅由用户明确要求触发。

## 9. 验收

- 智能体页待办卡片或 `@待办` 进入待办会话，聊天页标题显示「待办」；历史 todo 会话重开后仍是 todo 身份。
- 自动选择发「买牛奶」「明天交报告」「想做一个读书 App」落到 todo 并调用 `todo_add`；发「醒了」仍落到 `record`，发「读书 App 支持划线导出」落到 `ideas`。
- 说「牛奶买完了」后，agent 先 `todo_list` 找到 id，再 `todo_update` 将 `done` 置为 1；「我的 → 待办」中该条仍在且带完成标记，正文与创建时刻不变。
- 要求删除时工具侧弹审批 challenge，确认后记录移除，审批文案含正文摘要与不可恢复警示。
- 待办列表按未完成在前、各自按创建时刻倒序展示；正文含 HTML 标签时以纯文本显示；无待办时显示空态。
- 待办列表页可新建、编辑、勾选切换、删除；删除弹二次确认，确认后刷新、取消不变；正文为空不保存。
- 创建时刻显示为本地时区 `yyyy-MM-dd HH:mm`；`todo.update` 不改变 `createdAt`。
- 数据库从版本 16 升级后，既有会话、消息、笔记与记录保留。
- 构建与单元测试通过。
