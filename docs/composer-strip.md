# Composer 工具条规格

## 1. 结构

工具条 `composer-strip` 是 `composer` 的第一个子节点，位于输入条上方，随 `composer` 一起显示或隐藏；默认收起，由 `plus-btn` 单击切换。

```
composer
├─ composer-strip
│  └─ composer-strip-scroll
│     ├─ strip-device-chip?
│     ├─ strip-agent-btn?
│     ├─ deep-think-toggle?
│     ├─ smart-search-toggle?
│     ├─ attach* (image/file/camera/voice/video)
│     ├─ strip-folder-status?
│     ├─ strip-workspace-btn?
│     └─ strip-status?
│        └─ strip-status-item*
├─ mention-list?
├─ attachment-tags
└─ input-bar
   └─ input-wrap
      ├─ input-textarea
      ├─ input-expand-btn?
      ├─ plus-btn
      └─ send-btn?
```

`composer-strip-scroll` 单行横向滚动，条目不换行、不省略按钮；操作类 chip 在前，只读状态项在后。`strip-device-chip` 在对话页与智能体/云盘/我的侧页显示（设置页除外）；远程运行端专用的 `strip-workspace-btn` 仅在 `App.isRemote()` 时渲染；本机目录提示 `strip-folder-status` 仅在 `!App.isRemote()` 且存在绑定目录时渲染。

## 2. 显隐规则

工具条有可见条目是显示的前提；在此基础上由三层控制决定是否显示，任一层要求隐藏时整条都以 `hidden` 消失、不占任何高度：

- **用户设置层**：`state.composerStripCollapsed` 默认为 `true`（收起），单击 `plus-btn` 切换并随 `App.persistUI()` / `App.restoreUI()` 持久化；已有持久化偏好沿用原值。收起时 `plus-btn` 显示 `#i-plus`、标签「展开工具条」，展开时显示 `#i-close`、标签「收起工具条」。
- **临时键盘层**：输入法弹出使视口高度相对历史最大高度缩小超过 120px 时，工具条与 `plus-btn` 同时以 `hidden` 隐藏，`input-textarea` 右侧留白从 96px 收窄至 48px；输入法收起后按用户设置层恢复。
- **展开输入区**：`composer.expanded` 时隐藏工具条与 `plus-btn`，输入区填满编辑层。

设置页的 composer 交给应用管家，不显示 `plus-btn` 与工具条中的按钮类条目（Agent、深度思考、智能搜索与附件入口），只保留只读状态项；无状态项时整条隐藏。

## 3. 条目

### 3.1 `strip-agent-btn`

Agent 选择入口，在对话页、智能体/云盘/我的侧页显示（设置页除外）。文字随目标变化：

- 新对话且未指定：显示「自动选择」。
- 新对话且已指定：显示「交给 <智能体名>」。
- 文件页绑定设备目录：显示「在「<目录名>」中 · <工作区智能体名>」，不可清除（由页面决定）。
- 聊天页绑定设备目录（`state.activeWorkspacePath` 或 `state.pendingWorkspacePath`）：显示「交给 Files」，对应工作区智能体，不受会话 `profile_id` 影响。

点击后从底部弹出 `agent-picker` 上拉面板，列出 `App.pickableAgents()`，当前选中项带勾（绑定目录的会话勾选 Files）。选中某项调用 `App.setNewChatAgent(kind)` 并关闭面板：新对话下决定首条消息交给谁；在已有会话中切离原 agent 时记入 `state.pendingAgentSwitch`，发送下一条消息时保留草稿、开新会话并按新目标分派——其它 agent 新建对应会话，界面助手执行界面操作，自动选择由后端路由到新对话；切回原会话的 agent 则取消待生效切换，消息仍发给当前会话。面板内的「自动选择」项用于清除指定。

### 3.2 `deep-think-toggle`

深度思考开关，默认启用并高亮，仅对话页且未关闭「显示深度思考按钮」设置时显示。关闭时 `chat.send` 写入 `effort="none"`，模型请求层按 provider 的 `reasoning_param` 转成禁用推理字段（`thinking:{type:disabled}` 或 `reasoning_effort:"none"`），不产生思维链。状态按当前会话维护，切换会话重置回启用。

### 3.3 `smart-search-toggle`

智能搜索开关，默认未启用，点击先检查是否配置了可用的联网 provider；没有则提示「先添加一个联网服务并填写 API Key」并打开 Provider 配置。启用后仅高亮开关并置 `aria-pressed="true"`，不另设独立标签；`chat.send` 在 `control.catalog` 列出时携带 `search` 参数。

### 3.4 附件入口

五个「图标＋短文案」chip：`image`「图片」、`file`「文件」、`camera`「拍照」、`voice`「语音」、`video`「视频」。点击直接调用 `App.handleAttachment(kind)`：图片与文件走 `FileReader.readAsDataURL` 转 base64，经 `transport.importFile(name, data)` 导入（`BridgeTransport` 调 `window.Agent.importFile`，`HttpTransport` 以 `POST /api/import` 上传并携带文件名与 token），成功后在 composer 显示 `attachment-tag`；拍照、语音与视频给出未开放提示，语音输入以长按输入框录音为主。

### 3.5 `strip-status`

状态提示容器，只读、不占据输入焦点：

- 录音/转写期间的提示文案，如「转写中…」「需要麦克风权限，点输入框开启」，渲染为 `strip-status-item`。
- 工作区绑定提示显示在 `strip-agent-btn` 文案中，不重复显示。

提示为空时不渲染该条目。条目容器按状态增删，供后续状态提示复用同一条横向区域。

### 3.6 `strip-folder-status`

本机运行端的当前操作目录提示，仅 `!App.isRemote()` 且 `state.activeWorkspacePath` 或 `state.pendingWorkspacePath` 非空时显示，位于附件入口之后。文案为「目录 · <末级目录名>」，与聊天页顶栏目录徽标同名，只读、不可在条内切换目录。

### 3.7 `strip-workspace-btn`

远程运行端的工作区目录选择，仅 `App.isRemote()` 时显示，位于 `strip-folder-status` 之后。文案为当前工作区名，没有工作区时显示「电脑上还没有工作区」。点击从底部弹出「电脑上的工作区」上拉面板选择并持久化到当前电脑；已有会话中按钮禁用，工作区随会话固定。

### 3.8 `strip-device-chip`

运行端选择入口，位于工具条首位，`strip-agent-btn` 之前。本机运行端显示「本机」（Mobile），远程运行端显示「远程」（Remote）；`runtime-banner` 可见时追加「未连接」并以危险色显示，连接恢复后自动回到普通状态色。

点击打开 `agent-picker`，列出「本机」与已配对电脑的具体名称供选择，也可从「添加电脑」进入手动地址与扫码配对。已有会话中点击只提示切换在新对话生效，不把当前会话发往另一台电脑。

## 4. 横向滑动隔离

仅当 `composer-strip-scroll` 内容溢出（`scrollWidth > clientWidth`）且触点落在该滚动区内时，横向滑动交给条内滚动，不启动 `nav.js` 的全局侧栏拖拽（`navDrag`）。条目无需滚动时，包括条在内的整个区域照常响应侧栏手势；`composer-strip` 隐藏时同样不阻挡。实现方式是在 `nav.js` 的 `eligible()` 中按滚动溢出与触点位置判断，而非按条的可见性无条件阻挡。

`composer-strip-scroll` 使用 `overflow-x: auto; touch-action: pan-x;`，隐藏滚动条，条目 `flex: none`。

## 5. 样式与文案

- 工具条单行高 36px，与输入条间留 8px 间距；条目为 36px 高的圆角胶囊，图标左、文字右，字号 13px。附件 chip 使用短文案，不写成完整菜单行文案。
- `plus-btn`、发送与展开按钮为 36px 圆形实底；单行输入条高 44px，按钮上下各留 4px，中心与文字行对齐；键盘弹出时 `plus-btn` 隐藏，`input-textarea` 右侧留白收窄至 48px。
- 颜色使用 `--bg` / `--panel` / `--line` / `--text` / `--accent`；`strip-agent-btn` 为强调色文字，开关激活时用 `--user-bubble` 底色与 `--accent` 文字，`strip-status-item` 为弱色文字。
- 所有可见文案走 `App.t("中文")`，并在 `js/i18n.js` 补齐英文。

## 6. 验收要点

- 对话页默认工具条收起、输入区只有一行；点 `plus-btn` 展开工具条并露出 Agent、深度思考、智能搜索与五个附件入口，再点一次收起；刷新后保持收起或展开状态。
- 点工具条中的「图片」「文件」可导入文件并显示附件标签；点「拍照」「语音」「视频」给出提示；长按输入框仍可录音。
- 智能搜索点击后高亮启用并写入 `search` 参数，未配置联网 provider 时引导去 Provider 配置。
- 输入法弹出时工具条与 `plus-btn` 同时消失、文字区右侧留白收窄；输入法收起后按用户设置恢复。
- 展开输入区时工具条与 `plus-btn` 一并隐藏；设置页不显示 `plus-btn` 与工具条按钮条目。
- 对话页新会话：展开后 Agent 显示「自动选择」；点开面板选智能体后变为「交给 <名称>」，输入并发送即由该智能体回答。
- 已有会话中切换 agent 后发送：当前草稿保留，消息按新目标进入新会话；切到「界面助手」时执行界面命令而不建会话；切到「自动选择」时由路由产生新对话。
- 文件页设备目录：显示目录绑定文案，点击面板可切换目标。
- 长按录音后：工具条展开时出现「转写中…」提示，结束后消失。
- 打开 Files 分组下绑定设备目录的会话：Agent 显示「交给 Files」，并显示「目录 · <当前目录名>」；打开面板时 Files 项带勾。从云盘目录新建会话时同样显示两项。
- 本机运行时工具条显示「本机」、不显示远程工作区选择；点 `strip-device-chip` 可打开 `agent-picker` 添加电脑并切到远程，切到配对电脑后 chip 显示「远程」、工作区按钮显示当前工作区，点击工作区可上拉切换（已有会话中禁用）；电脑连接失败时 chip 显示「未连接」且恢复后消失。已有会话中点 chip 只提示新对话生效，不把当前会话发往另一台电脑。
- `composer-strip-scroll` 内容不溢出时，在条上从左向右滑动可照常拉出侧栏；内容溢出需要滚动时，在滚动区内左右滑动只滚动条内内容、不拉出侧栏。
