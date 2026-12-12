# mobile-agent 使用说明

## 配置入口

打开应用 → 点顶栏 ⚙ → 「Provider 配置（JSON）」文本框 → 粘贴配置 → 点「保存」。

配置保存在 App 私有目录 `files/providers.json`，首次启动会生成一份 `deepseek` 模板，但 `api_key` 为空，所以未配置前对话会失败。

## 配置格式

顶层是 provider 数组：

| 字段 | 说明 |
|---|---|
| `name` | provider 名 |
| `base_url` | API 根地址；实际请求为 `<base_url>/chat/completions`，必须兼容 OpenAI Chat Completions |
| `api_key` | Bearer Token |
| `models` | 模型数组 |
| `models[].name` | 模型名 |
| `models[].enabled` | 是否可用；未指定模型时只会从 `enabled: true` 的模型里选 |
| `models[].fee` / `context_window` | 可选，仅用于能力查询 |

`description`、`reasoning_param` 可省略。agent 配置里的 `effort` 等额外字段会被忽略；保存后这些字段不会保留。

## 复用 agent 的现有配置

agent 的配置在：

```text
/home/wing/Projects/agent/user/providers.json
```

它是一个可直接粘贴的 JSON 数组。用下面的命令查看并复制内容到文本框：

```bash
cat /home/wing/Projects/agent/user/providers.json
```

该文件含真实 API Key，视为机密：不要提交进仓库，也不要粘贴到聊天、日志或公开环境。

粘贴后按「保存」即可。agent 配置里 `deepseek` 的 `deepseek-flash` 与 `xf-yun` 的 `spark-x2.6-4b` 处于启用状态；`radeon` 全部模型未启用。应用未显式指定模型时，会选择第一个含启用模型的 provider 的第一个启用模型，因此默认走 `deepseek / deepseek-flash`。想换模型时，把目标模型之外的 `enabled` 改为 `false` 再保存。

## 验证

保存后回到对话页发一条消息。连接状态显示「就绪」且助手消息随流式增量增长即配置生效。若失败，状态栏会显示错误，常见原因：

- `401` / 鉴权失败：`api_key` 填错或已过期
- 连接失败 / 404：`base_url` 不是 OpenAI 兼容根地址，或请求路径 `<base_url>/chat/completions` 不通
- 模型不存在：`models[].name` 与服务端接受的模型名不一致

## 离线行为

断网时仍可打开已有会话、浏览消息、读写 workspace 文件，但不能生成回复。

## 对外服务（可选）

设置面板底部可开启「对外提供运行时」，开启后会启动前台服务并暴露 HTTP 接口，面板回显访问地址与令牌。其它渲染终端用该地址与令牌经 HTTP/SSE 接入，命令面与本地一致。关闭开关即停止服务。
