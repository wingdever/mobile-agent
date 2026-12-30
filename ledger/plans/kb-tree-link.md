# 知识树联动规划

## 目标

手机向电脑上的知识库角色提问，由它检索 `kb-tree` 离线知识树、必要时联网补充并把结果写回知识树。手机沿用现有远程会话，只负责提问与阅读回答、出处和写回摘要。

## 链路

`~/Projects/kb-tree` 登记为电脑 agent 的普通工作区，手机以现有远程工作区按钮选中它，并在 `session.create` 中同时带上 `workspace_id` 与知识库角色的 `profile_id`。回答与写回摘要经现有会话事件返回。角色以该工作区为根目录，直接用文件工具与 bash 检索、写回和执行脚本，不依赖 MCP 通道；`kb-mcp` 挂载保留供其它场景使用。

```mermaid
flowchart TB
    Q["手机提问"] --> S["工作区检索"]
    S -->|命中| A["追加问题夹具"]
    S -->|未命中| W["联网检索"]
    W -->|查到资料| B["补写知识节点"]
    W -->|无资料| M["记未解之谜"]
    A --> R["简短回答＋写回摘要"]
    B --> I["刷新索引"]
    M --> R
    I --> R
```

## 电脑侧

### 工作区

- 在电脑 agent 的工作区表登记 `/home/wing/Projects/kb-tree`，`folder_name` 为 `kb-tree`，经 `workspace.create` 建立，手机经 `workspace.list` 选择。
- 工具的工作目录即知识树根目录，相对路径直接指向节点目录与脚本。

### 知识库角色

- 在 `agents/kb-answer/` 新建专用角色，id `kb-answer`、名称「知识库问答」，`config.json` 绑定 `workspace: "/home/wing/Projects/kb-tree"`、`workspaceInstructions: false`；工具集收窄为 `bash`、`read`、`write`、`web_search`、`web_fetch`。
- `identity` 说明服务于知识库问答，`persona` 为「简短迅速地回答用户问题」；`instructions.md` 按 `Workflow` / `Output` 段落定义：第一步固定 `python3 tools/kb-index/query.py "<问题>" --top 3 --json`，再 `read` 命中节点 md，不做全库漫游；三条写回分支（命中追加 `questions.jsonl`、未命中联网补写后 `build_index.py`、无解追加 `mysteries.jsonl`）；输出分「简要回答 + 可继续追问的方向 + 涉及的本知识库知识点」三段。
- 关于知识库自身的知识单独立一棵专用树 `strees/kb-tree/`：根为 `kb-tree.md`，下设 `containers/`、`nodes/`、`retrieval/`、`qa-writeback/` 四个子节点，并登记到 `tools/kb-index/kb_index.py`、`tools/kb-health/kb_health.py` 与 `tools/check.sh` 的根树清单；「知识库中有哪些内容」这类元问题直接命中该树，不现场统计全库，也不写回。
- `kb-tree/AGENTS.md` 承担知识库管理规范（节点附属文件格式与维护规则），面向在该仓库进行建库、重构与巡检的通用 agent，与问答角色分离。
- 桌面 agent 默认在会话首轮把项目根至工作目录的 `AGENTS.md` 作为持久 user 消息基线注入，角色可用 `workspaceInstructions: false` 关闭；权限沿用 agent 现有 `user/permissions.json` 的全 `allow`，不设审批。

### 判定与写回

- 命中已有知识：给出答案与命中节点路径，把问题追加到命中节点的 `questions.jsonl`。
- 未命中：联网检索资料；查到后由角色按内容形态决定追加到最相关节点的同名 md 末尾，或新建节点承载，并给出答案与来源。
- 联网也无解：把问题追加到最相关节点的 `mysteries.jsonl`，记为未解之谜。
- 写回即时执行，不设逐次规范校验；正文新增或新建节点后刷新索引，仅追加 `questions.jsonl` 或 `mysteries.jsonl` 时可延后刷新。
- 回答分三段：简要回答（附命中节点路径或来源链接）、提示可继续追问的方向、列出涉及的本知识库知识点。
- 知识集合的整理与重构由用户在电脑上手动发起，包含合并重复、补齐规范、校验问题夹具与重建索引。

## 节点内状态

- `questions.jsonl`：每行一个对象，含 `q`（自然语言问题）、`section`（答案所在小节标题）等字段；命中已有知识时追加。
- `mysteries.jsonl`：未解之谜记录，每行一个 JSON 对象，含 `q` 与 `context`；挂在最相关节点目录内，没有明显相关节点时挂在 `gtrees/` 下最贴近的根节点。
- 问题、出处与未解之谜都分布在各节点目录内，集中浏览由知识树自带的只读网页前端承担。

## 手机端

- 在已配对电脑上选中 `kb-tree` 工作区与知识库角色发起远程会话，输入问题并阅读回答、出处与写回摘要。
- 问答经现有 `chat.send` 与会话事件完成，沿用配对与双向 TLS，不引入新的页面、入口、RPC 命令、功能开关或本地 agent profile。

## 约束

- 知识库写入只追加，不删除或改写既有知识正文；结构整理留给周期性重构。
- 正文新增或新建节点后必须刷新索引；仅追加问题时可延后到周期性重构统一刷新。
- `questions.jsonl` 参与别名与精确问法命中，但即时追加不必重建索引；`mysteries.jsonl` 不在现有索引构建器范围内，未解之谜在重构前经节点路径读取，不保证被检索召回。
- 角色可在工作区内创建并运行脚本，权限为全 `allow`，操作范围由提示词约束在知识树目录内。

## 任务

### 电脑侧

- 登记 `/home/wing/Projects/kb-tree` 工作区，新建 `agents/kb-answer/` 角色并写入问答流程；恢复 `kb-tree/AGENTS.md` 的管理规范。
- 收窄角色工具面与回答篇幅，建立 `strees/kb-tree/` 自述专用树并刷新索引，使「知识库中有哪些内容」一类问题直接命中知识点。
- 桌面 agent 实现工作区 `AGENTS.md` 首轮自动注入及角色级关闭开关；确定 `mysteries.jsonl` 的行格式与节点挂载规则。
- 实现命中追加、联网补写、未解之谜三条分支的判定与写回流程。

### 手机接入

- 经已配对电脑选中 `kb-tree` 工作区与知识库角色发一次真实提问，核对问题送达、回答、出处与写回摘要显示。

## 验收

- 三条分支在电脑上各完成一次真实提问：命中追加 `questions.jsonl`，未命中联网补写并刷新索引，无解追加 `mysteries.jsonl`；回答附出处与写回摘要。
- 手机远程会话选中 `kb-tree` 工作区与知识库角色发一问，问题送达、回答与写回摘要显示正常。
- 构建与静态检查通过；真机交互由用户验收。
