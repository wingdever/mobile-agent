# 语音转写实施计划

## 目标

新增语音转写能力：用户在聊天页长按输入框录音，经云端 ASR 得到转录文本并弹框展示，用户可编辑后发送、直接发送或取消。系统为每次录音保存三份数据——原始音频文件、ASR 原始转录、用户修正文本，三者独立保留、可回看与再编辑。录音与转写的唯一入口是聊天页输入框长按；独立「语音转写」页只承载记录管理（列表、播放、回看与编辑、重试、删除）。

## 设计决策

- ASR 复用现有 provider 配置：`providers.json` 的 `base_url` + `api_key`，请求 OpenAI 兼容的 `<base_url>/audio/transcriptions`，不引入第二套密钥管理；provider 需支持该端点并配置 `asr_model`。
- 原始语音只来自麦克风实时录音，不支持从文件导入。
- 修正文本由用户手动编辑产生，不调用模型润色；ASR 原始转录只读保留，修正文本初始化为原始转录的副本，之后独立修改。
- 录音与转写只有聊天输入框长按一个入口，转写完成后弹框让用户编辑或取消；独立语音转写页只作记录管理、不承载录入，所有录音都会出现在其列表中。
- 导出支持单条与全部：把记录的音频、原始转录、修正文本与元数据打包成 zip，经 SAF `ACTION_CREATE_DOCUMENT` 由用户选位置另存，不引入 FileProvider 或额外权限。

## 数据结构

### 数据表

`voice_records` 表与应用其它业务表同在 `agent.db`，`id` 为自增主键。列定义：

- `audioPath`：音频文件相对 `filesDir/voices/` 的文件名，如 `1710000000000.m4a`。
- `audioMime`：录音容器 MIME，取 `audio/mp4`。
- `durationMs`：录音时长，毫秒。
- `rawText`：ASR 原始转录，初始为空串，转写成功后写入。
- `correctedText`：用户修正文本，转写成功后初始化为 `rawText` 的副本，可由用户编辑。
- `status`：`pending`（已录音未转写）、`done`（有转录）、`error`（转写失败，可重试）。
- `error`：`status` 为 `error` 时的失败原因，供界面展示。
- `createdAt`、`updatedAt`：创建与最后修改时间。

列表按 `createdAt` 倒序，对 `createdAt` 建索引。数据库版本由 6 升到 7，以保留数据的 `Migration(6,7)` 建表，新列 `rawText`、`correctedText` 默认为空串、`status` 默认为 `pending`。

### 音频文件

音频写入 `filesDir/voices/`，文件名用时间戳生成。`audioPath` 只存相对该目录的文件名，读取与删除时都经规范化校验，目标必须仍在 `voices/` 目录内，拒绝 `..` 越界。记录删除时同时硬删除音频文件；音频文件不存进数据库，数据库只存路径与文本。

`VoiceStore` 对 RPC 与 Bridge 提供同一组操作：生成音频目标文件、按相对路径解析音频文件、`create` / `get` / `list` / `updateCorrected` / `markTranscribed` / `markError` / `delete`。`markTranscribed` 同时写入 `rawText` 与 `correctedText` 并把状态置为 `done`；`delete` 移除数据库行与音频文件。

## 录音与播放

`AudioRecorder` 封装 `MediaRecorder`：音频源为麦克风，输出格式 `MPEG_4`，编码器 `AAC`，输出文件由 `VoiceStore` 生成；`start(output)` 开始计时，`stop()` 停止、释放资源并返回时长与 MIME。应用声明 `RECORD_AUDIO` 权限。

录音只在应用前台进行，用户长按聊天输入框期间录制，松开即停止；切换到后台或页面销毁时停止并释放，不支持后台录音。麦克风权限在首次录音时申请， Bridge 暴露权限查询与跳转应用设置的能力，供被永久拒绝时引导用户开启。

音频播放走 Bridge 的 `MediaPlayer`，H5 只发播放/停止指令，不直接加载 `filesDir` 下的本地文件，避免 WebView 本地文件访问限制与整段音频 base64 传输。

## 语音识别 API

`ProviderConfig` 增加两个可选字段：`asr_model` 为 ASR 模型名，`asr_language` 为识别语言（默认 `zh`）。两者缺省为空，现有 provider 配置继续可用；`config.providers.upsert` 保存后自动带上新字段。

`ProviderRegistry.resolveAsr(providerName?)` 按名称选 provider；未指定时选第一个 `asr_model` 非空的 provider。校验 `base_url` 与 `api_key` 存在，返回 `AsrTarget(baseUrl, apiKey, model, language)`；没有可用 ASR provider 时抛出明确错误。

`AsrClient.transcribe(target, audioFile)` 以 OkHttp 发 multipart 表单 POST 到 `<base_url>/audio/transcriptions`，携带 `Authorization: Bearer <api_key>`，表单字段为 `model`、`language`、`file`（音频文件）。解析响应 JSON 的 `text` 作为转录结果；非 2xx 或解析失败时抛错，错误信息包含状态码与响应摘要。网络调用在 `Dispatchers.IO` 执行。

`voice.transcribe` 捕获上述失败，把记录置为 `error` 并写入错误原因，然后返回该记录，不向 H5 抛异常；界面据此显示失败与「重试」入口，重试即再次调用 `voice.transcribe`。

## 导出

### 导出包结构

导出为 zip 文件，单条与全部用同一套结构。包内每条录音占一个以记录 `id` 命名的子目录，避免全部导出时文件名冲突，子目录含四个文件：

- `<audioPath>` 对应的原始音频文件，保留原文件名与 `audio/mp4` 内容。
- `raw.txt`：ASR 原始转录，UTF-8。
- `corrected.txt`：修正文本，UTF-8；未编辑时与 `raw.txt` 同内容。
- `meta.json`：记录元数据，含 `id`、`audioFile`（原文件名）、`audioMime`、`durationMs`、`createdAt`、`updatedAt`、`status`、`audioMissing`（音频文件是否缺失，布尔）。

音频文件缺失时该子目录仍导出两份文本，`audioMissing` 置 `true`，不中断整包导出。默认文件名：单条为 `voice-<id>-<yyyyMMddHHmmss>.zip`，全部为 `voice-all-<yyyyMMddHHmmss>.zip`。

### 生成与保存

新增 `VoiceExporter`：接收记录 id 列表（空列表表示全部），从 `VoiceStore` 取记录并解析音频文件，用 `java.util.zip.ZipOutputStream` 把各条目的四个文件写入应用 `cacheDir` 下的临时 zip 文件。文本用 UTF-8 写入，元数据用 `JsonCodec` 序列化。生成完成后返回临时 zip 的 `File`。

保存走 SAF：`MainActivity` 注册 `ActivityResultContracts.CreateDocument("application/zip")`，Bridge 发起导出时先生成临时 zip，再以默认文件名启动该选择器；用户选定目标 URI 后，经 `ContentResolver.openOutputStream` 把临时 zip 内容复制到目标位置，删除临时文件并回调结果。用户取消选择则不写文件、回调取消状态。导出不引入 FileProvider、不申请额外权限，沿用应用已有的 SAF 文件选择链路。

## 访问接口

### Bridge 方法

| 方法 | 参数 | 返回 |
|---|---|---|
| `startRecording` | `callbackId` | 成功 `{ok:true}`；未授权时 error 事件带 `permission_denied` |
| `stopRecording` | `callbackId` | `{audioPath, audioMime, durationMs}`；未在录音时 error |
| `recordPermission` | — | 布尔值，麦克风权限是否已授予 |
| `openAppSettings` | `callbackId` | 跳转应用设置页，回调 `{ok}` |
| `playAudio` | `audioPath`, `callbackId` | 开始播放，回调 `{ok}` |
| `stopAudio` | — | 停止播放 |
| `exportVoice` | `ids`（JSON 数组字符串，空数组表示全部）, `callbackId` | 打开 SAF 另存为；完成回调 `{ok:true, name}`，取消回调 `{ok:false, cancelled:true}`，失败回调 error |

### RPC 命令

| 命令 | 参数 | 返回 |
|---|---|---|
| `voice.create` | `audioPath`, `audioMime`, `durationMs` | `{record}` |
| `voice.list` | — | `{records:[record]}`，按 `createdAt` 倒序 |
| `voice.get` | `id` | `{record}` |
| `voice.transcribe` | `id` | `{record}`，失败时 `status=error` 仍返回 |
| `voice.update` | `id`, `correctedText` | `{record}` |
| `voice.delete` | `id` | `{ok:true}` |

`record` 形状为 `{id, audioPath, audioMime, durationMs, rawText, correctedText, status, error, createdAt, updatedAt}`。六条命令经 `RpcRegistry.define` 登记允许参数：`voice.create` 要求 `audioPath`/`audioMime`/`durationMs` 非空，`voice.get`/`voice.transcribe`/`voice.update`/`voice.delete` 要求 `id` 非空，`voice.update` 允许 `correctedText` 为空串但参数必须存在。`voice.delete` 不经审批，由前端二次确认承担。

## 用户交互

### 聊天页长按语音输入（唯一录入入口）

- 长按聊天输入框 `input-textarea` 触发录音：按下超过短按阈值后调 `startRecording` 进入录音态，短按仍为普通文本输入、不触发录音。
- 录音态期间按钮/输入框显示「录音中…」，松开调 `stopRecording`，拿到音频信息后依次调 `voice.create`、`voice.transcribe`，转写期间显示「转写中…」。
- 拿到结果后弹出编辑框：展示可编辑文本（初始为修正文本），原始转录只读展示供对照；提供「发送」「取消」两个按钮。
- 「发送」先调 `voice.update` 把弹框内文本写回修正文本，再用该文本作为本轮消息内容发送，关闭弹框；未编辑时写回并发送的就是转写文本。
- 「取消」关闭弹框、不发消息；弹框内的编辑不写回记录，记录的修正文本保持转写后的副本，需长期保留改动时到独立页详情页编辑保存。
- 未授予麦克风权限时不启动录音，显示权限引导并调 `openAppSettings`；转写失败时弹框显示错误原因与「重试」调 `voice.transcribe`。
- 现有基于 WebView `SpeechRecognition` 的 `startVoiceInput()` 及语音态相关节点（`hold-to-talk-btn`、`voice-btn` 进入的语音条）移除，长按输入框成为唯一入口；附件菜单「语音输入」项改为提示用长按输入框，或直接进入同一长按链路。
- 每次录音无论发送或取消都保存到 `voice_records`，出现在独立页列表中。

### 语音转写页（记录管理）

- 创作标签页入口网格新增「语音转写」项，侧栏新增快捷入口；两处都打开 `voice-page`，全屏下钻并隐藏底部导航。本页不提供录音入口，只列出聊天页产生的录音。
- 页面顶栏为返回按钮与标题「语音转写」，右侧「导出全部」按钮调 `exportVoice` 传入空数组，把全部记录打包另存。记录列表逐条显示录音时间、时长与文本预览；预览取修正文本，无修正文本时取原始转录，都为空时显示「未转写」。无记录时显示空态，「导出全部」在无记录时禁用。
- 点记录进入 `voice-detail-page`：顶栏返回；提供播放/停止按钮；原始转录以纯文本只读展示；修正文本为可编辑文本框；「保存」调 `voice.update`；`status` 为 `error` 时显示「重试」调 `voice.transcribe`；「导出」调 `exportVoice` 只传当前 id；「删除」弹二次确认后调 `voice.delete`。离开详情页时停止播放。
- 原始转录与修正文本都用 `textContent` 渲染，不解析 HTML。

## 实现改动清单

- `app/src/main/AndroidManifest.xml`：声明 `RECORD_AUDIO`。
- `app/src/main/java/com/wing/mobileagent/data/Database.kt`：新增 `VoiceRecordEntity`、`VoiceDao` 增删改查、版本 7 与 `Migration(6,7)`。
- `app/src/main/java/com/wing/mobileagent/data/VoiceStore.kt`（新增）：记录 CRUD、音频路径生成与校验、删除时清理音频文件，并向导出提供按 id 取记录与解析音频文件的能力。
- `app/src/main/java/com/wing/mobileagent/data/VoiceExporter.kt`（新增）：按 id 列表（空为全部）生成 zip 临时文件，含音频、两份文本与元数据，音频缺失时标记并跳过。
- `app/src/main/java/com/wing/mobileagent/audio/AudioRecorder.kt`（新增）：`MediaRecorder` 启停与时长统计。
- `app/src/main/java/com/wing/mobileagent/audio/AudioPlayer.kt`（新增）：`MediaPlayer` 播放与停止。
- `app/src/main/java/com/wing/mobileagent/model/ProviderRegistry.kt`：`ProviderConfig` 增加 `asr_model`/`asr_language`，新增 `AsrTarget` 与 `resolveAsr`。
- `app/src/main/java/com/wing/mobileagent/model/AsrClient.kt`（新增）：multipart 上传与响应解析。
- `app/src/main/java/com/wing/mobileagent/config/AppConfig.kt`：六条 voice 命令常量；`AppPaths` 增加录音目录。
- `app/src/main/java/com/wing/mobileagent/rpc/commands/VoiceCommands.kt`：`defineVoiceCommands(VoiceStore, AsrClient, …)` 登记六条命令的允许参数、校验与实现。
- `app/src/main/java/com/wing/mobileagent/runtime/RuntimeHost.kt`：构造并注入 `VoiceStore`、`AudioRecorder`、`AudioPlayer`、`AsrClient`。
- `app/src/main/java/com/wing/mobileagent/bridge/AgentBridge.kt`：新增录音、权限、播放六个 JS 方法，以及 `exportVoice`（生成临时 zip → 打开 SAF 另存为 → 复制并回调）。
- `app/src/main/java/com/wing/mobileagent/MainActivity.kt`：`RECORD_AUDIO` 权限请求；页面销毁或切后台时停止录音；注册 `CreateDocument` launcher 并在回调中把临时 zip 写入目标 URI。
- `app/src/main/assets/web/index.html`：创作页语音入口、侧栏快捷入口、语音转写页与详情页节点、列表「导出全部」与详情「导出」按钮、聊天页转写编辑弹框与录音/转写状态文案；移除旧语音条与按住说话按钮。
- `app/src/main/assets/web/app.js`：语音记录与详情页状态、六条 RPC 封装、录音与播放 Bridge 调用、移除 `startVoiceInput()` 与语音态、输入框长按录音、转写弹框的编辑/发送/取消/重试、`exportVoice` 调用与另存为回调提示、页面与草稿恢复。
- `app/src/main/assets/web/styles.css`：记录列表、详情页、导出按钮、转写弹框与录音/转写状态文案样式。
- `docs/usage.md`、`docs/ui.md`、`docs/architecture.md`：实现后同步配置说明、界面规格与架构说明。

## 关键约束

- 应用 targetSdk 35；麦克风权限为运行时权限，`filesDir/voices/` 为应用私有目录，不引入外部存储依赖。
- ASR 端点、鉴权与 provider 配置共用一套；未配置 `asr_model` 的 provider 不参与 ASR。
- 三份数据独立保留：音频文件、原始转录、修正文本分别存储，修正文本的编辑不影响原始转录。
- 转写失败不影响已保存的音频，记录可重试；删除记录时音频文件一并清除。
- 数据库升级保留既有会话、消息与笔记；`voice_records` 为新增表。
- 文本一律按纯文本展示；H5 不直接读取本地音频文件，播放统一经 Bridge。
- 录音仅在应用前台、长按聊天输入框期间进行，不做后台录音。
- 导出 zip 在应用 `cacheDir` 生成，写入用户经 SAF 选定的位置；不引入 FileProvider 与额外权限，取消选择不留目标文件。

## 验收

- 麦克风权限未授予时长按输入框显示权限引导，点「去开启」跳转应用设置并返回后可用。
- 长按输入框录音、松开后生成一条记录，音频文件落盘，状态从 `pending` 变为 `done`，得到原始转录且修正文本初始化为同一内容。
- 语音转写页按时间倒序列出聊天页产生的录音，显示时长与文本预览，无记录时为空态；本页无录音入口。
- 详情页可播放/停止音频，原始转录只读，修正文本可编辑并保存，保存后列表预览随之更新。
- 转写失败时记录状态为 `error` 并显示原因，弹框与详情页的「重试」可重新转写；删除记录弹二次确认，确认后数据库行与音频文件一并移除。
- 聊天页长按输入框录音、松开后弹出可编辑文本：点「发送」以框内文本发出消息，点「取消」不发消息且弹框编辑不写回记录；无论发送或取消，该录音都出现在语音转写页列表。
- 配置中包含 `asr_model` 的 provider 可完成转写；未配置时给出明确错误且不影响对话功能。
- 详情页「导出」把单条记录、列表页「导出全部」把全部记录打包为 zip，经 SAF 另存到用户所选位置；包内每条一个子目录，含原始音频、原始转录、修正文本与元数据，文本为 UTF-8。
- 导出取消时不产生目标文件；音频缺失的记录仍导出两份文本且 `audioMissing` 为 `true`；无记录时「导出全部」禁用。
- 数据库从版本 6 升级后，既有会话、消息与笔记保留，语音转写表可用。
- 构建通过。
