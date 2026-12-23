# Composer 上边栏规格

## 1. 结构

上边栏 `composer-strip` 是 `composer` 的第一个子节点，位于输入条上方，随 `composer` 一起显示或隐藏。

```
composer
├─ composer-strip
│  ├─ composer-strip-scroll
│  │  ├─ strip-agent-btn?
│  │  ├─ strip-folder-status?
│  │  ├─ strip-workspace-btn?
│  │  ├─ strip-status?
│  │  │  └─ strip-status-item*
│  │  └─ strip-device-status?
│  └─ strip-toggle-btn
├─ mention-list?
├─ search-chip?
├─ attachment-tags
└─ input-bar
   └─ input-wrap
      ├─ input-textarea
      ├─ input-expand-btn?
      ├─ deep-think-toggle
      ├─ plus-btn
      └─ send-btn?
```

`composer-strip-scroll` 单行横向滚动，条目不换行、不省略按钮；`strip-toggle-btn` 固定在右端，不随内容滚动。远程运行端专用的 `strip-workspace-btn` 与 `strip-device-status` 仅在 `App.isRemote()` 时渲染；本机目录提示 `strip-folder-status` 仅在 `!App.isRemote()` 且存在绑定目录时渲染。

## 2. 显隐规则

条内有可见条目是显示的前提；在此基础上由两层控制决定是否显示，任一层要求隐藏时整条都以 `hidden` 消失、不占任何高度：

- **用户设置层**：`strip-toggle-btn` 收起上边栏，长按 `plus-btn` 切换收起与展开；状态记入 `state.composerStripCollapsed` 并随 `App.persistUI()` / `App.restoreUI()` 持久化。短按 `plus-btn` 照常打开底部附件面板。
- **临时键盘层**：输入法弹出使视口高度相对历史最大高度缩小超过 120px 时临时隐藏上边栏；输入法收起后按用户设置层恢复——未手动收起则重新显示，已手动收起则保持隐藏。

设置页的 composer 交给应用管家，不显示 `strip-agent-btn`。无其他条目时整条隐藏。

## 3. 条目

### 3.1 `strip-agent-btn`

Agent 选择入口，在对话页、智能体/云盘/我的侧页显示（设置页除外）。文字随目标变化：

- 新对话且未指定：显示「自动选择」。
- 新对话且已指定：显示「交给 <智能体名>」。
- 文件页绑定设备目录：显示「在「<目录名>」中 · <工作区智能体名>」，不可清除（由页面决定）。
- 聊天页绑定设备目录（`state.activeWorkspacePath` 或 `state.pendingWorkspacePath`）：显示「交给 Files」，对应工作区智能体，不受会话 `profile_id` 影响。

点击后从底部弹出 `agent-picker` 上拉面板，列出 `App.pickableAgents()`，当前选中项带勾（绑定目录的会话勾选 Files）。选中某项调用 `App.setNewChatAgent(kind)` 并关闭面板：只决定未发送的新会话由谁回答，已开始的会话保持原智能体不变。面板内的「自动选择」项用于清除指定。

### 3.2 `strip-status`

状态提示容器，只读、不占据输入焦点：

- 录音/转写期间的提示文案，如「转写中…」「需要麦克风权限，点输入框开启」，渲染为 `strip-status-item`。
- 工作区绑定提示显示在 `strip-agent-btn` 文案中，不重复显示。

提示为空时不渲染该条目。条目容器按状态增删，供后续状态提示复用同一条横向区域。

### 3.3 `strip-folder-status`

本机运行端的当前操作目录提示，仅 `!App.isRemote()` 且 `state.activeWorkspacePath` 或 `state.pendingWorkspacePath` 非空时显示，位于 `strip-agent-btn` 之后。文案为「目录 · <末级目录名>」，与聊天页顶栏目录徽标同名，只读、不可在条内切换目录。

### 3.4 `strip-workspace-btn`

远程运行端的工作区目录选择，仅 `App.isRemote()` 时显示，位于 `strip-folder-status` 之后。文案为当前工作区名，没有工作区时显示「电脑上还没有工作区」。点击从底部弹出「电脑上的工作区」上拉面板选择并持久化到当前电脑；已有会话中按钮禁用，工作区随会话固定。

### 3.5 `strip-device-status`

远程运行端的设备状态提示，仅 `App.isRemote()` 时显示，位于 `strip-status` 之后。文案为当前电脑名称，`runtime-banner` 可见时追加「未连接」并以危险色显示；连接恢复后自动回到普通状态色。

## 4. 横向滑动隔离

仅当 `composer-strip-scroll` 内容溢出（`scrollWidth > clientWidth`）且触点落在该滚动区内时，横向滑动交给条内滚动，不启动 `nav.js` 的全局侧栏拖拽（`navDrag`）。条目无需滚动时，包括条在内的整个区域照常响应侧栏手势；`composer-strip` 隐藏时同样不阻挡。实现方式是在 `nav.js` 的 `eligible()` 中按滚动溢出与触点位置判断，而非按条的可见性无条件阻挡。

`composer-strip-scroll` 使用 `overflow-x: auto; touch-action: pan-x;`，隐藏滚动条，条目 `flex: none`。

## 5. 样式与文案

- 上边栏单行高 36px，与相邻元素间留 8px 间距；条目为圆角胶囊，图标左、文字右，字号 13px。
- 颜色使用 `--bg` / `--panel` / `--line` / `--text` / `--accent`；`strip-agent-btn` 为强调色文字，`strip-status-item` 为弱色文字。
- 所有可见文案走 `App.t("中文")`，并在 `js/i18n.js` 补齐英文。

## 6. 验收要点

- 对话页新会话：上边栏显示「自动选择」；点开面板选智能体后变为「交给 <名称>」，输入并发送即由该智能体回答。
- 文件页设备目录：显示目录绑定文案，点击面板可切换目标。
- 设置页：上边栏在默认状态下不出现。
- 长按录音后：上边栏出现「转写中…」提示，结束后消失。
- 手动收起与展开：点条内右端收起按钮或长按 `＋` 收起，整条消失且不占高度；长按 `＋` 展开，刷新页面后保持收起状态；短按 `＋` 仍打开底部附件面板。
- 输入法弹出时上边栏整条消失、输入区上移；输入法收起后若未手动收起则自动恢复，若已手动收起则仍不显示。
- 打开 Files 分组下绑定设备目录的会话：Agent 显示「交给 Files」，并显示「目录 · <当前目录名>」；打开面板时 Files 项带勾。从云盘目录新建会话时同样显示两项。
- 本机运行时不显示远程工作区选择和设备状态；切到配对电脑后显示当前工作区与电脑名称，点击工作区可上拉切换（已有会话中禁用）；电脑连接失败时设备状态显示「未连接」且恢复后消失。
- `composer-strip-scroll` 内容不溢出时，在条上从左向右滑动可照常拉出侧栏；内容溢出需要滚动时，在滚动区内左右滑动只滚动条内内容、不拉出侧栏。
