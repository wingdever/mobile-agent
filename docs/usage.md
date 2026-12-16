# mobile-agent 使用说明

## 配置入口

打开应用 → 设置 → 「Provider 配置」。页面以 LLM / ASR / T9N 三个子页切换，每页只显示该类 provider。新增 provider 时从内置供应商列表中选一个（接口地址与默认模型自动带入），只需填写 API Key；已配置的 provider 以卡片展示，密钥屏蔽显示、可修改或删除。点「保存配置」提交全部改动。需要编辑完整字段时点每个子页的「高级：编辑当前 JSON」。

配置保存在 App 私有目录，按用途分为 `llm-providers.json`、`asr-providers.json`、`t9n-providers.json` 三个文件。首次启动不预填任何 provider，页面显示空态，需自行添加并填写 API Key 后才能使用对话/转写。

## 配置格式

三个文件各自是顶层数组，字段采用 snake_case。界面新建时由后端 `config.providers.presets`（按 `type` 返回内置供应商清单）带出 `name` / `base_url` / `model`，用户只填 `api_key`；完整字段仍可通过高级 JSON 编辑。

LLM 文件（`llm-providers.json`）字段：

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

ASR provider 字段（`asr-providers.json[]`）：

| 字段 | 说明 |
|---|---|
| `name` | provider 名，如 `free-asr` |
| `base_url` | API 根地址；实际请求为 `<base_url>/audio/transcriptions`，必须兼容 OpenAI Audio Transcriptions |
| `api_key` | Bearer Token |
| `model` | ASR 模型名，如 `FunAudioLLM/SenseVoiceSmall` |
| `language` | 可选；仅当填写时请求才带该字段，多数服务（如硅基流动）不需要，留空即可 |
| `description` | 可选说明 |

未配置 ASR provider 时对话不受影响，但语音转写会提示未配置。未指定 provider 名时，默认选第一个填了 `model` 的 ASR provider。

### 硅基流动 ASR 示例

在「ASR」子页点「+ 添加」，从供应商列表选「硅基流动」，`name` / `base_url`（`https://api.siliconflow.cn/v1`）/ `model`（`FunAudioLLM/SenseVoiceSmall`）自动带入，只填 API Key；该服务不接受 `language`，留空即可。保存后长按输入框即可转写。

provider 的适配器（各服务的接口差异与默认声明）由 agent 项目在 `providers/{llm,asr,t9n}/` 维护；mobile-agent 只消费三类配置文件，不含适配器层。

## 语音转写

聊天页长按输入框录音，松开后转写并弹框：可编辑后发送、直接发送或取消；无论发送或取消，录音都保存到「语音转写」记录中。入口在创作页 `voice`、侧栏「语音转写」与「我的」页「我的声音」。记录页可播放、查看原始转录、编辑并保存修正文本、失败时重试、单条或全部导出为 zip（经系统另存到所选位置）。录音需要麦克风权限；音频与转写数据均存应用私有目录，不上传除 ASR 服务外的第三方。

## 复用 agent 的现有配置

agent 的配置在：

```text
/home/wing/Projects/agent/user/providers.json
```

它是一个可直接粘贴的 JSON 数组（LLM provider 列表）。在「高级：直接编辑 JSON」里粘贴该数组后保存，应用会把它识别为 `providers`，`asr_providers` 留空。用下面的命令查看并复制内容到文本框：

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
