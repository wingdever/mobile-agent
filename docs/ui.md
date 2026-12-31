# mobile-agent UI 规格 · 豆包结构

本文件描述 mobile-agent 的 H5 界面，界面结构以豆包 app 手机端为原型。名称统一为全单词小写并用 `-` 连接；名称后紧跟 `*` 表示可重复节点，`?` 表示可选节点。布局树为第一真值：DOM 层级、节点名与包含关系以下文为准，其它章节与布局树冲突时以布局树为准。

## 1. 信息架构

豆包结构由「侧栏 + 底部标签导航 + 全屏下钻页」组成。

`app-shell` 横向分为 `sidebar` 与 `main-stage`。`sidebar` 默认收起，顶栏最左的 `fold-btn` 打开它；打开时侧栏占据左侧，`main-stage` 被推到右侧只露出一条边，`sidebar-scrim` 覆盖主舞台阻止点击其中元素，点击蒙版或露出边上的 `edge-toggle-btn` 均收起侧栏。侧栏底边栏左侧的 `account-avatar` 与 `account-name` 点击进入「我的」标签页并收起侧栏，最右的 `settings-btn` 打开设置页并收起侧栏。

一级为 `main-stage` 内底部 5 个标签：`对话`、`智能体`、`创作`、`云盘`、`我的`。五个标签页互斥，同一时刻只显示一个，切换时页面内容保持在各自容器内不销毁。标签页显示 `bottom-nav`，每个标签页顶部均有带 `fold-btn` 的顶栏。

二级为从标签页下钻的全屏页：会话详情 `chat-page`、灵感记忆 `ideas-page`、笔记编辑 `ideas-editor-page`、日常记录 `records-page`、记录编辑 `record-editor-page`、语音转写 `voice-page`、录音详情 `voice-detail-page`、设置 `settings-page`、智能体创建 `create-agent-page`、通话 `call-page`。下钻页占满主舞台并隐藏 `bottom-nav`，通过返回入口回到来源标签页。设置页再下钻的设置项子页 `settings-item-page` 顶栏左角随层级切换：设置页为 `fold-btn`，进入子页变为 `back-btn`，子页顶栏右角出现 `more-btn` 下拉风险操作菜单。

`page-stack` 内所有页面同级，用 `hidden` 类控制显隐：非当前页面加 `hidden`，当前页面移除。`bottom-nav` 仅在五个标签页可见时移除 `hidden`。弹层类节点（附件菜单、更多菜单、风险菜单、provider 配置、文件面板、权限确认）浮在页面之上。

本项目能力边界：对话标签页、聊天页、我的与设置页承载完整功能；创作标签页的 ideas 入口进入灵感记忆会话，由 agent 记录并编写笔记，record 入口进入日常记录会话，由 agent 把用户说的话记为时间加事件的记录，voice 入口进入语音转写页，其余创作入口为结构占位；智能体、云盘两个标签页保留豆包的入口结构，内容区以空态或已接入的本机存储能力呈现。豆包中的文件能力对应本项目的 workspace 文件面板，由云盘标签页与聊天页的附件入口共用。语音录入的唯一入口是聊天页长按输入框，转写后弹框编辑发送或取消，记录统一在语音转写页管理并可导出。

## 2. 界面要素 Name 与 Desc

| Name | Desc |
|---|---|
| **app-shell** | 根容器，横向铺满视口，分为 `sidebar` 与 `main-stage` 两栏；顶部用 `env(safe-area-inset-top)` 让出系统状态栏区域 |
| **sidebar** | 左侧折叠栏，默认收起；点击折叠按钮或在主视图右滑打开，打开时占据左侧并把 `main-stage` 推到右边；侧栏左滑收起 |
| **main-stage** | 主舞台，承载状态栏占位、页面容器与底部导航；侧栏打开时被推到右侧只露出一条边 |
| **sidebar-scrim** | 侧栏打开时覆盖主舞台的蒙版，阻止点击主视图内元素；点击后收起侧栏 |
| **edge-toggle-btn** | 侧栏打开、主舞台被推到右侧时显示在露出边上的折叠按钮，点击收起侧栏 |
| **statusbar-spacer** | 状态栏占位，避免 WebView 内容顶到状态栏 |
| **page-stack** | 页面容器，所有一级页与下钻页同级堆叠，用 `hidden` 切换 |
| **fold-btn** | 顶栏最左的折叠按钮，打开侧栏；五个标签页、聊天页与设置页顶栏共用同一行为 |
| **topbar-title** | 五个标签页与灵感记忆页顶栏的标题 |
| **chat-tab?** | 对话标签页：会话列表 |
| **chat-list-topbar** | 会话列表顶栏：折叠按钮、扫一扫、标题、搜索、新建对话 |
| **scan-btn** | 扫一扫入口 |
| **chat-list-title** | 顶栏标题「对话」 |
| **search-btn** | 搜索会话 |
| **new-chat-btn** | 新建会话；三处入口（列表顶栏、聊天页顶栏、侧边栏）共用同一行为 |
| **conversation-list** | 会话列表容器，按 agent 分组 |
| **conversation-group-title*** | agent 分组标题：workspace-agent、对话、灵感记忆、日常记录；空组不显示，组间按各组最新会话的 `updatedAt` 倒序 |
| **conversation-wrap*** | 单条会话的外层：底层删除动作层与滑动内层，左滑露出删除图标 |
| **conversation-delete-reveal*** | 会话条目右侧的删除动作层 |
| **conversation-reveal-btn*** | 左滑露出的 SVG 删除图标，弹二次确认后调 `session.delete` |
| **conversation-item-inner*** | 会话条目的滑动内层：标题、时间；点击进入聊天页，长按/右键弹出会话操作表 |
| **session-action-sheet?** | 浮层会话操作表：重命名、复制/归档（未开放）、删除；由列表项长按或右键触发，定位在触点附近 |
| **conversation-avatar** | 会话头像，主会话显示本应用形象 |
| **conversation-title** | 会话标题；主会话显示应用名 |
| **conversation-time** | 会话更新时间 |
| **conversation-more-btn** | 会话操作菜单：置顶、重命名、删除 |
| **agents-tab?** | 智能体标签页：展示 workspace-agent 与 ideas-agent 两张卡片，搜索与分类为结构占位 |
| **agents-search** | 智能体搜索框 |
| **router-history-btn** | 智能体页顶栏的表格图标，打开路由记录页 |
| **agents-more-btn** | 智能体页顶栏三个点，在按钮正下方展开 `agents-more-menu` |
| **create-agent-btn** | `agents-more-menu` 里的「创建智能体」，进入智能体创建页 |
| **agent-category-tabs** | 智能体分类标签：工作、学习、生活、情感 |
| **agent-category*** | 单个分类标签 |
| **agent-grid** | 智能体卡片列表 |
| **agent-card*** | 智能体卡片：图标、名称与简介（只显示简介的第一句，最多两行）；点击开新对话，长按编辑 |
| **agent-card-name** | 智能体名称 |
| **agent-card-desc** | 智能体简介 |
| **cloud-tab?** | 文件页（从「设置 › 连接 › 文件」进入）：三个子页——应用内存储、专用目录、设备目录 |
| **cloud-subtabs** | 文件页子页切换栏 |
| **cloud-subtab*** | 单个子页标签；选中项高亮 |
| **cloud-storage** | 应用内存储子页：目录浏览、文件查看与导入 |
| **cloud-path-bar** | 当前路径栏：上级按钮与路径回显 |
| **cloud-up-btn** | 返回上级目录 |
| **cloud-file-list** | 当前目录的条目列表 |
| **cloud-file-item*** | 目录或文件条目；目录点击进入，文件点击读取内容 |
| **cloud-content-wrap?** | 文件内容查看区 |
| **cloud-content-close** | 关闭文件内容查看区 |
| **cloud-import-btn** | 导入本地文件到 workspace |
| **cloud-dedicated** | 专用目录子页：SAF 绑定单一目录后浏览文件 |
| **dedicated-status** | 专用目录绑定状态回显 |
| **dedicated-pick-btn** | 通过 SAF（`ACTION_OPEN_DOCUMENT_TREE`）选择并绑定目录，URI 权限持久化 |
| **dedicated-reset-btn** | 解除专用目录绑定并释放 URI 权限 |
| **dedicated-browser** | 已绑定后显示的目录浏览区 |
| **dedicated-path-bar** | 路径栏：上级按钮与路径回显 |
| **dedicated-up-btn** | 返回上级目录 |
| **dedicated-file-list** | 当前目录的条目列表 |
| **dedicated-file-item*** | 目录或文件条目；目录点击进入，文件点击读取内容，附「导入」按钮 |
| **dedicated-content-wrap?** | 文件内容查看区 |
| **dedicated-content-close** | 关闭文件内容查看区 |
| **cloud-device** | 设备目录子页：管理多个设备目录并浏览文件 |
| **device-status** | 设备目录数量回显 |
| **device-add-btn** | 打开内置目录浏览器添加设备目录 |
| **device-unlock** | 未授予「所有文件访问权限」时，触及浏览/导入才显示的解锁引导 |
| **device-unlock-btn** | 跳转系统「所有文件访问权限」设置页 |
| **device-dir-list** | 设备目录条目列表 |
| **device-entry-item*** | 单个设备目录条目：名称、绝对路径、「当前」标记、会话下拉、移除按钮；点击设为当前 |
| **dir-entry-chat*** | 设备目录条目的「会话」下拉入口，展开该目录归属的会话表 |
| **dir-entry-sessions*** | 目录会话表：列出绑定该目录的会话，含「新建会话」入口 |
| **dir-session-new*** | 在指定设备目录下新建会话，自动绑定该目录 workspace |
| **ssh-terminal?** | SSH 对话（agentKind 为 ssh）顶栏下的实时终端（`terminal.js`，首次用时加载 vendor/xterm）：上部 `ssh-term` 为 xterm.js，点击即可键入；下部 `ssh-keys` 为 Esc/Tab/Ctrl-C/Ctrl-D/方向键。shell 在 Kotlin `SshClient` 中常驻，输出经 `window.__sshShellOutput` 推送，重新进入时回放最近输出；`speak-toggle` 在 SSH 对话显示 `</>` 图标，切换终端显隐 |
| **chat-workspace** | 聊天页顶栏的工作目录回显；目录失效时标记 |
| **runtime-banner?** | 聊天页顶栏下的连接提示：当前会话或待发设备连不上（「重试」）或主机身份已改变（警示色，「重新配对」） |
| **device-browser** | 当前设备目录浏览区 |
| **device-path-bar** | 路径栏：上级按钮与路径回显 |
| **device-up-btn** | 返回上级目录 |
| **device-file-list** | 当前目录的条目列表 |
| **device-file-item*** | 目录或文件条目；目录点击进入，文件点击读取内容，附「导入」按钮 |
| **device-picker** | 内置目录浏览器：从外部存储根起用 File API 浏览子目录 |
| **device-picker-select-btn** | 把当前浏览目录选为设备目录（调 `managed.add`） |
| **device-picker-cancel-btn** | 关闭内置目录浏览器 |
| **cloud-adb-status** | 设置 › ADB 项内的服务状态区：监听中/已停止、是否已连接对端、对端能力集 |
| **cloud-adb-toggle** | 启动/停止 device-link 监听按钮（调 `setDeviceLink`） |
| **talk-tab?** | 交流标签页（`talk.js`，从侧栏人与群一侧的「全部会话与新建」或「我的」页的「交流」进入）：顶栏「刷新」（`talk-refresh`：经中继同步私密队列、刷新各群组、更新中继的默认群组）与「＋」（`talk-new`：和联系人私聊 / 新建群组 / 按地址加入群组）；没有身份时提示「创建身份」，没设中继时提示「设置中继」；中继有默认群组且还没打开过时一行建议（`talk-default`，点开即只读加入）；下面是会话行（`talk-conversation`，键为 `group:<slotId>` 或 `dm:<contactId>`）：头像（群组为 `#`）、名称、群组的「公开」或「默认 · 公开」标记、时间、最后一条摘要、未读数；默认群组置顶，其余按最近消息排序；已连通但还没消息的联系人也列出 |
| **talk-chat-page?** | 一个会话：顶栏返回、名称与「详情」（`talk-chat-info`：私聊打开联系人页，群组打开群组管理页）；消息气泡（`talk-message`，自己的靠右另色，群组帖子附作者、非联系人附短 id）；在消息顶端下拉即刷新；底部输入框 `talk-input` 与发送 `talk-send`（均 `data-ui-protected`），提示私聊「端到端加密，只有对方能读」、群组「公开：任何人都能看到」；不能发时隐藏输入框，换成一行说明与操作（`talk-notice`：未连通时「打开联系人」、没设中继时「设置中继」、群组只读时「申请发帖」）。打开即清零未读 |
| **profile-tab?** | 我的标签页：个人中心 |
| **profile-header** | 个人信息头部（按钮）：头像、昵称、短 id，点击打开 设置 › 身份；没有身份时昵称为「用户」、短 id 处为「创建身份」。侧栏 `account-name` / `account-avatar` 同步显示（`identity.js refreshHeader`） |
| **profile-avatar** | 个人头像：昵称首字 |
| **profile-name** | 昵称（身份名片中的） |
| **profile-id** | 短 id：id 去掉 `SHA256:` 后前 8 位，4 位一组 |
| **sidebar-mode** | 侧栏顶部的切换「智能体 | 人与群」（英文 Agents | People）（键 `agents` / `people`，`talk.js` setSidebarMode，记在 localStorage `sidebarMode`）：智能体一侧为设备 chip、搜索与对话列表（`sidebar-agents`）；人与群一侧（`sidebar-people`）为「全部会话与新建」（`sidebar-people-all`，打开交流标签页）、刷新（`sidebar-people-refresh`）与会话行（`people-conversation`，键同 `talk-conversation`；当前打开的高亮），没有身份或中继时给一行说明与按钮（`sidebar-people-setup`），中继有默认群组还没打开过时一行建议（`people-default`）。点会话即收起侧栏、在主区域打开会话页（`talk-chat-page`）直接说话。「人与群」一格带未读总数角标（`talk-badge`）；侧栏在人与群一侧打开时取最新列表，实时推送到来时也刷新；点系统通知会切到人与群一侧 |
| **settings-btn** | 设置入口：侧栏底边栏最右按钮与个人中心入口；打开设置页并收起侧栏 |
| **profile-menu** | 个人中心功能列表 |
| **profile-menu-item*** | 单条功能：智能体（带 `data-ui="nav"`，即全局动作 `nav:agents`）、联系人、灵感记忆、日常记录、待办、语音转写、界面助手、设置 |
| **my-voice-menu-item** | 「我的」页的「语音转写」入口，打开语音转写页 `voice-page` |
| **ideas-page?** | 灵感记忆页：逐条展示笔记，全屏无底部导航 |
| **ideas-topbar** | 灵感记忆页顶栏：返回按钮与标题 |
| **ideas-new-btn** | 灵感记忆页顶栏的「新建笔记」入口 |
| **ideas-list** | 笔记列表容器，按修改时间倒序 |
| **ideas-item*** | 单条笔记：滑动内层与右侧删除动作层，内层含标题、完整描述、记录与修改时间、编辑图标 |
| **ideas-item-inner*** | 笔记条目的滑动内层，承载文字与编辑图标，左滑时随之平移 |
| **ideas-delete-reveal*** | 条目右侧的删除动作层，左滑时露出 |
| **ideas-edit*** | 单条笔记的 SVG 编辑图标，常显，打开 `ideas-editor-page` |
| **ideas-content** | 笔记描述，纯文本并保留换行 |
| **ideas-date** | 笔记的记录与修改时间 |
| **ideas-delete*** | 删除动作层里的 SVG 图标，左滑露出后弹二次确认并调 `ideas.delete` |
| **ideas-empty?** | 无笔记时的空态提示 |
| **ideas-editor-page?** | 笔记编辑页：新建或编辑标题与内容，全屏无底部导航 |
| **ideas-editor-back-btn** | 笔记编辑页返回入口，回到灵感记忆页 |
| **ideas-title-input** | 笔记标题输入框；placeholder 建议 1–3 个小写英文单词以 `-` 连接，不强制校验 |
| **ideas-description-input** | 笔记内容文本框 |
| **ideas-save-btn** | 保存笔记，按是否已有 id 调 `ideas.create` 或 `ideas.update` |
| **records-page?** | 日常记录页：按记录时刻倒序逐条展示时间与事件正文，全屏无底部导航 |
| **records-topbar** | 日常记录页顶栏：返回按钮、标题与「新建记录」入口 |
| **records-new-btn** | 日常记录页顶栏的「新建记录」入口 |
| **records-list** | 记录列表容器，按 `time` 倒序 |
| **records-item*** | 单条记录：滑动内层与右侧删除动作层，内层含记录时刻、事件正文与编辑图标 |
| **records-item-inner*** | 记录条目的滑动内层，承载文字与编辑图标，左滑时随之平移 |
| **records-delete-reveal*** | 条目右侧的删除动作层，左滑时露出 |
| **records-time** | 记录时刻，本地时区 `yyyy-MM-dd HH:mm` |
| **records-event** | 事件正文，纯文本并保留换行 |
| **records-edit*** | 单条记录的 SVG 编辑图标，常显，打开 `record-editor-page` |
| **records-delete*** | 删除动作层里的 SVG 图标，左滑露出后弹二次确认并调 `record.delete` |
| **records-empty?** | 无记录时的空态提示 |
| **record-editor-page?** | 记录编辑页：新建或修改事件正文，记录时刻只读，全屏无底部导航 |
| **record-editor-back-btn** | 记录编辑页返回入口，回到日常记录页 |
| **record-time-label** | 只读的记录时刻；新建时显示当前时刻，编辑时显示原时刻 |
| **record-event-input** | 事件正文输入框 |
| **record-save-btn** | 保存记录，按是否已有 id 调 `record.add` 或 `record.update` |
| **todos-page?** | 待办页：按 `done` 升序、`createdAt` 倒序逐条展示待办，全屏无底部导航 |
| **todos-topbar** | 待办页顶栏：返回按钮、标题与「新建待办」入口 |
| **todos-new-btn** | 待办页顶栏的「新建待办」入口 |
| **todos-list** | 待办列表容器，按 `done` 升序、`createdAt` 倒序 |
| **todos-item*** | 单条待办：滑动内层与右侧删除动作层，内层含勾选框、正文、创建时刻与编辑图标 |
| **todos-item-inner*** | 待办条目的滑动内层，承载勾选、文字与编辑图标，左滑时随之平移 |
| **todos-check*** | SVG 勾选框，点按调 `todo.update` 切换 `done`；已完成条目的正文加删除线并降低对比度 |
| **todos-text** | 待办正文，纯文本并保留换行 |
| **todos-time** | 创建时刻，本地时区 `yyyy-MM-dd HH:mm` |
| **todos-delete-reveal*** | 条目右侧的删除动作层，左滑时露出 |
| **todos-edit*** | 单条待办的 SVG 编辑图标，常显，打开 `todo-editor-page` |
| **todos-delete*** | 删除动作层里的 SVG 图标，左滑露出后弹二次确认并调 `todo.delete` |
| **todos-empty?** | 无待办时的空态提示 |
| **todo-editor-page?** | 待办编辑页：新建或修改正文，创建时刻只读，全屏无底部导航 |
| **todo-editor-back-btn** | 待办编辑页返回入口，回到待办页 |
| **todo-created-label** | 只读的创建时刻；新建时显示当前时刻，编辑时显示原时刻 |
| **todo-text-input** | 待办正文输入框 |
| **todo-save-btn** | 保存待办，按是否已有 id 调 `todo.add` 或 `todo.update` |
| **voice-page?** | 语音转写页：列出聊天页产生的录音，全屏无底部导航，无录音入口 |
| **voice-topbar** | 语音转写页顶栏：返回按钮、标题与「导出全部」按钮 |
| **voice-export-all-btn** | 把全部录音打包为 zip 经 SAF 另存；无记录时禁用 |
| **voice-list** | 录音列表容器，按时间倒序 |
| **voice-item*** | 单条录音：显示录音时间与时长、文本预览（取修正文本，无则取原始转录），点击进入详情页 |
| **voice-empty?** | 无录音时的空态提示 |
| **voice-detail-page?** | 录音详情页：播放、原始转录只读、修正文本编辑、重试与导出，全屏无底部导航 |
| **voice-detail-topbar** | 录音详情页顶栏：返回按钮、标题与删除按钮 |
| **voice-play-btn** | 播放/停止当前录音，经 Bridge 的 `playAudio`/`stopAudio` |
| **voice-duration** | 当前录音时长 |
| **voice-raw-text** | 原始转录，纯文本只读 |
| **voice-corrected-input** | 修正文本输入框，保存调 `voice.update` |
| **voice-retry-row?** | `status` 为 `error` 时显示的重新转写入口 |
| **voice-retry-btn** | 重新转写，调 `voice.transcribe` |
| **voice-save-btn** | 保存修正文本 |
| **voice-detail-export-btn** | 把当前录音打包为 zip 导出 |
| **voice-detail-delete-btn** | 删除当前录音，二次确认后调 `voice.delete`，音频文件一并清除 |
| **voice-transcript-modal?** | 转写完成弹框：可编辑文本、原始转录对照，含取消/重试/发送按钮 |
| **voice-transcript-input** | 弹框内可编辑文本，初始为修正文本 |
| **voice-transcript-hint** | 弹框内提示，失败时显示错误原因 |
| **voice-transcript-retry-btn?** | `status` 为 `error` 时显示的「重试」按钮 |
| **voice-transcript-cancel-btn** | 关闭弹框、不发消息，编辑不写回记录 |
| **voice-transcript-send-btn** | 把框内文本写回修正文本并作为本轮消息发送 |
| **chat-page?** | 聊天页：会话详情，全屏无底部导航 |
| **chat-topbar** | 聊天页顶栏：折叠按钮、新建、标题与副标题、当前 agent 的数据页入口、更多 |
| **chat-title** | 当前对话名称：打开历史会话为其 `name`，创建会话时为自动生成的名称（首条消息前 40 字），尚未发起新会话的空对话页为 `New Session`；切换智能体不改变标题，只更新智能体 chip 与 `pending-chat-text` 提示条。点击下拉会话菜单 |
| **session-menu?** | 会话标题下拉菜单：重命名、复制、归档、删除 |
| **session-menu-item*** | 单个会话操作项；重命名触发 `rename-modal`，复制/归档未开放，删除项以警示色显示并触发 `confirm-modal` |
| **speak-toggle** | 当前 agent 的数据管理入口：ideas-agent 显示灯泡图标指向灵感记忆，record-agent 显示记录图标指向日常记录，workspace-agent 显示文件夹图标指向云盘设备目录；普通对话隐藏。图标与文案随会话切换，从该按钮进入的数据页返回时回到原会话页 |
| **more-btn** | 聊天页顶栏三个点按钮：在按钮正下方下拉 `more-menu` |
| **confirm-modal?** | 删除会话或笔记的二次确认弹层：标题取 `confirm-title`，正文含目标名称与不可恢复警示，取消/删除按钮 |
| **rename-modal?** | 重命名会话的弹层：标题输入框与取消/保存按钮 |
| **tool-call-block*** | 助手消息的单个工具调用折叠区：工具名、参数与结果，默认折叠；按 wait/on/over 三态以颜色区分；展开内容不限高，摘要栏吸顶（`position: sticky`），长内容滚动到任意位置都可直接点摘要栏折叠 |
| **message-list** | 消息滚动区 |
| **welcome-state?** | 新会话空态：形象头像、标语、提示 |
| **welcome-avatar** | 空态 IP 形象 |
| **welcome-title** | 空态标语「聊聊新话题」 |
| **message*** | 单条消息；用户右对齐蓝底气泡，助手左对齐灰底气泡 |
| **message-bubble** | 消息正文气泡，保留换行并对内容做 HTML 转义 |
| **reasoning-block?** | 助手消息的思考过程折叠区，来自 `reasoning` 事件，默认折叠；当前最后一条消息生成中时折叠摘要显示转圈与「思考中…」；摘要栏吸顶且可点，展开内容不限高，与工具折叠区规则一致 |
| **reasoning-collapse-btn?** | 思考块展开后显示在内容右下角的向上箭头按钮，点击折叠该块 |
| **system-block?** | 会话系统提示词折叠区，来自 system 消息与 `system` 事件，默认折叠、用户可展开查看 |
| **tool-result-block*** | 工具调用结果折叠区，来自 tool 消息，按 `tool_call_id` 归到对应调用，默认展开 |
| **assistant-actions?** | 轮次完成后才在最后一条助手消息下方渲染的 SVG 图标操作行；生成中与中间步骤不显示 |
| **copy-btn** | 操作行最左：复制回复内容 |
| **speak-btn** | 语音播放单条回复 |
| **like-btn** | 点赞反馈 |
| **dislike-btn** | 点踩反馈 |
| **share-btn** | 分享回复 |
| **token-btn** | 查看本轮 token 额度消耗 |
| **regenerate-btn** | 操作行最右：重新生成本条回复 |
| **stop-btn?** | 生成中显示的「停止生成」按钮 |
| **skill-bar** | 输入框上方的入口栏：工作站与项目 |
| **workstation-btn** | 工作站入口，电脑图标；点击展开环境切换菜单 |
| **workstation-menu?** | 工作站环境菜单：移动端、云端 |
| **workstation-option*** | 单个工作站环境选项，当前项高亮 |
| **project-btn** | 项目入口，文件夹图标；点击上拉项目列表 |
| **project-sheet?** | 底部上拉的项目列表面板 |
| **project-sheet-panel** | 项目列表面板容器 |
| **sheet-header** | 面板头部：标题与关闭按钮 |
| **project-list** | 项目列表容器，当前为空态 |
| **create-project-btn** | 创建新项目按钮 |
| **project-sheet-close** | 关闭项目列表 |
| **composer** | 底部输入区，按输入方式呈现常态、内容态与转写态。几乎每个页面都显示：对话页使用当前会话；其他标签页与下钻页（除自带输入区的 `talk-chat` 外，包括 CodeBuddy 管理页）用于开启新的侧页会话，默认自动选择并可在 `agent-picker` 选应用管家、界面助手或其他智能体；侧页发送时若当前运行设备是电脑先切回本机（文件 › 设备目录绑定文件夹的会话例外，仍开主聊天）。侧页会话**就在当前页面内进行**：在页面底部、composer 上方显示 `side-chat-panel`（标题为智能体名、可关闭、流式文本/推理/工具名），不跳转主视图也不占用主聊天会话；离开当前页面会关闭面板并停止正在进行的请求。选中界面助手或自动路由到界面助手时关闭面板并在当前页执行 `runUiCommand`；智能体要求打开其它页面时由界面助手真正导航。键盘弹起时，点击页面其它控件的首下只收起键盘，不触发控件（`bindKeyboardDismissGuard`：触摸移动超过 10px 视为滚动不拦截） |
| **side-chat-panel?** | 管理页/标签页的内联会话面板：位于页面栈与 composer 之间，最高 40dvh 可滚动；头部 `side-chat-title` 显示智能体名与右侧三个按钮：`side-chat-history-btn`（切换该页历史会话列表 `side-chat-history`，显示当前页面助手在 `session.list` 中的历史会话标题与时间，点击经 `session.trajectory` 恢复消息并继续同一会话；`strip-page-history` 也可打开）、`side-chat-new`（停止进行中的请求并清空为同一页面助手的新会话，等待输入）、`side-chat-close`（停止请求并隐藏）；`side-chat-log` 内为 `side-chat-msg`（user 气泡、assistant 文本、`side-chat-thought` 思考与 `side-chat-tools` 工具名，无消息时显示「新对话，输入问题开始…」）；后续消息沿用同一会话。侧页默认智能体按页面取专属页面助手（`page-settings`、`page-codebuddy`、`page-ideas`、`page-records`、`page-todos`、`page-voice`、`page-router`、`page-agents`、`page-files`、`page-profile`，内置隐藏），strip 显示该助手名；切换页面后选择重置为 `auto`（即新页面的默认页面助手）。页面助手本职处理该页面事务，对非本职请求调用 `forward_task` 转发给 `ui_assistant`（界面操作）、`app_manager`（应用管理）或 `auto`（其它领域/通用问答）并转述结果，转发目标以无会话临时回合执行，不新建主聊天会话 |
| **pending-chat-hint?** | `composer` 顶部的一行 pending 提示：「下一条消息将开新会话 · <设备> · <智能体>」，右侧 `pending-chat-undo` 为「撤销」；`pendingDeviceSwitch` 或 `pendingAgentSwitch` 非空时显示，不受工具条收起与键盘弹出影响 |
| **composer-strip?** | 输入区顶部的单行横向滚动工具条，承载设备 chip、Agent 选择、深度思考、智能搜索与附件入口；默认收起，单击 `plus-btn` 切换，键盘弹出或展开输入区时隐藏 |
| **composer-strip-scroll** | 工具条的横向滚动容器，条目不换行 |
| **strip-device-chip?** | 当前会话所在设备与待发设备入口，显示「本机」（Mobile）或「远程」（Remote），未连接时追加「未连接」；具体目标设备名由 `pending-chat-hint` 给出；点击打开 `agent-picker` |
| **strip-agent-btn?** | 从属于 `strip-device-chip` 的 Agent 选择入口，显示「自动选择」「主智能体」或智能体名（不加「交给 / To」前缀）、目录绑定文案；按设备指纹记忆上次选择，设备变化时跟随目标设备的记忆值；点击弹出底部 `agent-picker` |
| **deep-think-toggle?** | 深度思考开关，默认启用并高亮；关闭时 `chat.send` 写入 `effort="none"` 禁用思维链；侧页或隐藏开关设置下不显示 |
| **smart-search-toggle?** | 智能搜索开关，点击检查联网 provider 后启用并高亮；设置页不显示 |
| **attach*** | 工具条附件入口：`image`「图片」、`file`「文件」、`camera`「拍照」、`voice`「语音」、`video`「视频」，图标＋短文案胶囊；设置页不显示 |
| **strip-folder-status?** | 本机绑定目录会话的当前操作目录提示，文案为「目录 · <目录名>」，只读 |
| **strip-workspace-btn?** | 当前会话或待发设备为电脑时的工作区目录选择，显示当前工作区名，点击弹出「电脑上的工作区」面板；已有会话中禁用 |
| **input-bar** | 输入条，承载文本框与覆盖其上的操作按钮 |
| **input-wrap** | 文本输入容器，相对定位以承载覆盖其上的操作按钮与转写态状态行 |
| **input-voice-status?** | 输入条转写态状态行，覆盖输入条，显示动态图标与「转写中…」；转写期间文本框只读并隐藏、右侧按钮隐藏，单行高度不变，展开态铺满展开输入区，结束后恢复原草稿 |
| **input-textarea?** | 文本输入框，空态提示「说点什么」，高度随内容自动增长至 120px，展开态填满整个编辑层；Enter 换行，发送只通过 `send-btn`；长按超过阈值触发录音，转写期间隐藏并只读 |
| **input-expand-btn?** | 内容达 3 行时出现在输入区右上角的展开按钮，点击展开为覆盖顶栏的编辑层并切换为折叠按钮，只能手动折叠 |
| **attachment-tag*** | 已上传附件的文件名标签，带移除按钮 |
| **plus-btn?** | 输入条右下的工具条开关，单击切换 `composer-strip` 显隐并在 ＋ / × 图标间切换；有内容或生成中时移到发送按钮左侧，键盘弹出、展开输入区与设置页隐藏 |
| **send-btn?** | 内容态下固定在 `input-wrap` 右下角的发送按钮，点击发送当前输入；生成中变为停止按钮 |
| **settings-page?** | 设置页，从侧栏底边栏设置入口或个人中心进入；顶栏左角是折叠按钮 |
| **page-topbar** | 下钻页通用顶栏：左角按钮与页标题 |
| **settings-title** | 设置页顶栏标题「设置」 |
| **back-btn** | 返回按钮；设置项子页、通话页与智能体创建页顶栏左角使用，回到来源页 |
| **settings-group*** | 设置分组 |
| **settings-row*** | 设置项，分五个区（`settings-section-title` + 圆角 `settings-group`）：个人（Provider 配置、数据＝记忆与回收站）、社交（身份：`identity.js` 渲染——没有身份时为说明、昵称与「创建身份」，下方「已有身份」导入密钥文件（选择文件或粘贴内容、口令、昵称）；有身份时为名片二维码、昵称（带「改昵称」）、短 id 与完整 id、「复制名片」「复制 id」、「账户证明」（已绑定的 `github:<login>` 行，点开 gist，「移除」只忘掉本地记录；「绑定 GitHub」展开：用户名与「生成证明」→ 步骤说明、只读的证明文本、「复制」「打开 gist.github.com」、gist 链接与「检查并保存」）、「密钥文件」（口令两次、「导出密钥文件」经系统另存为）、「从这台手机移除」（确认框）；私钥被清除时顶部提示并给导入表单；手机没有屏幕锁时红字提示。全部走 JS bridge（`identityState`/`identityCreate`/`identityImport`/`identityRename`/`identityExport`/`identityRemove`），会签名、导入导出或移除身份的控件带 `data-ui-protected`，粘贴密钥的输入框带 `data-ui-secret`；联系人、群组：与「我的」页入口相同，见 `contacts-menu-item`、`groups-menu-item`；中继：见 `contacts-menu-item` 末尾；通知：见 `notification-btn`）、应用（语言、背景、字号、个性化＝对话显示项与新对话路由）、连接（文件：打开文件页，带 `data-ui="nav"` 即全局动作 `nav:files`；电脑：`remote.js` 渲染——本机名称与指纹，已配对电脑（地址、主机指纹、在线状态、设为当前 / 重命名 / 忘记），「扫码添加」与「手动输入地址」，配对的各步（连接中、核对指纹、等待电脑允许、成功、失败）在同一子页内切换；SSH：`ssh.js` 渲染为紧凑几行——用户 @ 主机 : 端口；密钥/密码切换（密码框只在密码方式显示）；公钥一行带复制/导入/新建（导入展开粘贴私钥框）；主机密钥指纹带「忘记」；「保存并测试」「终端与对话」。全部走 JS bridge（`sshConfig`/`saveSsh`/`sshImportKey`/`sshGenerateKey`/`sshTest`/`sshForgetHostKey`），控件带 `data-ui-protected`；ADB：device-link 服务状态与手机能力开关；对外服务）、关于（检查更新：置灰未开放，显示版本号；源代码：浏览器打开 GitHub 仓库；使用指南）。设置各页与下钻页底部同样显示 `composer`，侧页会话默认自动选择（可路由到应用管家或界面助手），消息发给当前手机上的智能体 |
| **toast** | 全局弹出提示：任意页面的操作结果与错误（`App.setStatus` / `App.placeholder`）浮在输入框上方，约 2 秒后淡出，错误为红底、停留更久；不在 UI 层内，界面助手看不到 |
| **settings-item-page?** | 设置项子页，渲染被点击设置项的内容；顶栏左角是返回按钮，右角是三个点按钮 |
| **settings-item-title** | 设置项子页顶栏标题，取所点击设置项的名称 |
| **settings-item-body** | 设置项子页内容区，承载该项的具体设置控件 |
| **theme-option*** | 背景设置项中的选项：跟随系统、浅色模式、深色模式；选中项带勾选标记 |
| **create-agent-page?** | 智能体创建页结构占位 |
| **agent-avatar-input** | 智能体头像设置 |
| **agent-name-input** | 智能体名称 |
| **agent-desc-input** | 智能体简介 |
| **agent-prompt-input** | 智能体设定描述（提示词） |
| **agent-voice-select** | 声音选择 |
| **agent-language-select** | 语言选择 |
| **agent-permission-select** | 对话权限：公开／不被发现／私密 |
| **agent-save-btn** | 完成创建 |
| **bottom-nav?** | 底部标签导航，5 等分；五个标签页可见时显示 |
| **nav-item*** | 单个标签：图标与文字 |
| **nav-icon** | 标签图标 |
| **nav-label** | 标签文字 |
| **account-avatar** | 侧栏底边栏左侧的账号头像，点击进入「我的」标签页 |
| **account-name** | 侧栏底边栏左侧的账号昵称，点击进入「我的」标签页 |
| **agent-picker?** | 底部上拉选择器，含 `agent-picker-title` 与 `agent-picker-list`，三处共用：选 agent、选设备（侧栏浏览设备或 composer 当前会话/待发设备；列「本机」与已配对电脑，末项「＋ 添加电脑」进入 设置 › 连接 › 电脑）、选电脑上的工作区 |
| **remote-address?** | 手动地址输入框（带 `data-ui-protected`），填电脑 IP:端口或跨网隧道 host:port；点 `remote-connect` 调 `remoteProbe` 进入指纹核对 |
| **remote-fp-ok?** | 指纹核对页的「一致，继续」按钮，调 `remotePair` 等待电脑上允许；「不一致」按钮 `remote-fp-bad` 取消配对 |
| **sidebar-device-chip?** | `sidebar-search` 内左侧的图标按钮，仅占一个图标宽度（`#i-phone` / `#i-desktop`，带 `data-feature="remote"`），右侧以一条 1px 竖线与搜索区分隔；设备名与离线状态写入 `aria-label` / `title`；点击打开 `agent-picker` 选设备，只换下方会话列表，离线时图标变危险色 |
| **sidebar-search** | 侧栏顶部一行：`sidebar-device-chip` 以 1px 竖线与搜索区分隔，搜索区含 `sidebar-search-input` 按标题筛选下方会话（忽略大小写）与末尾 `#i-search` 图标，无匹配时显示 `sidebar-search-empty`；回到前台时自动刷新，查看智能体侧栏会话列表时经 `session.subscribe` 被动接收远程变更 |
| **sidebar-sections** | 侧边栏会话分组列表 |
| **sidebar-footer** | 侧栏底边栏：左侧账号头像与昵称，右侧扫码、通知、设置三个按钮 |
| **footer-scan-btn** | 侧栏底边栏的扫码按钮：扫电脑上 agent 显示的配对二维码，与电脑配对 |
| **notification-btn** | 侧栏底边栏的通知按钮：打开通知设置（设置 › 社交 › 通知，`talk.js` renderNotify）：总开关、私聊、我发帖的群组、只读的群组、加入申请、不显示内容，开关带 `data-ui="notify-<键>"` |
| **overlay?** | 弹层容器，覆盖当前页面 |
| **more-menu?** | 聊天页 `more-btn` 正下方的下拉菜单：重命名、删除（与标题下拉同一批 `session-menu-item`）；点菜单外收起 |
| **settings-panel?** | provider 配置的高级 JSON 编辑面板，从 provider 子页的「高级：编辑当前 JSON」进入，类别由当前子页决定 |
| **providers-input** | 当前类别的 provider 配置 JSON 数组；类别由 `provider-type-select` 选择（llm/asr/t9n） |
| **save-config-btn** | 保存 provider JSON 编辑内容 |
| **provider-subtabs** | provider 设置项内的子页切换栏，含 LLM/ASR/T9N/TTS 四个标签，TTS 为静态占位，样式仿云盘 `cloud-subtabs` |
| **provider-subtab*** | 单个子页标签，点击切到对应类别内容 |
| **provider-subpage*** | 单个子页容器（id 为 `provider-subpage-<type>`），非当前子页加 `hidden`；配置类子页含该类说明、provider 卡片、添加与高级 JSON 按钮，TTS 占位子页只有说明文案 |
| **provider-subhead*** | 配置类子页顶部副标题行（对话模型/语音识别/翻译）与右侧「高级 JSON」文字链；TTS 占位子页只有副标题 |
| **provider-advanced-link*** | 打开当前类别高级 JSON 弹层的文字链 |
| **provider-card*** | 单条 provider 卡片：标题行（供应商显示名 + 状态徽章 + 删除按钮），信息区为接口小标签行（LLM/ASR/WEB 另含模型/类型行），T9N 另含模型列表区，底部独立 API Key 区（屏蔽输入框 + 编辑/显示/粘贴/复制四个 SVG 图标按钮）；name/base_url 不在卡片编辑，走高级 JSON |
| **provider-model-list** | T9N provider 卡片内的模型列表区，标题行显示「模型」与「+ 添加」按钮 |
| **provider-model*** | 模型列表中的一行，左滑露出删除按钮；点按模型名进入内联编辑 |
| **provider-model-enabled*** | 模型行的启用复选框，切换该模型的 `enabled` |
| **provider-model-edit*** | 模型名，点按后该行切换为内联编辑输入行 |
| **provider-model-delete*** | 删除模型：左滑露出的红色底 + `#i-delete` SVG 按钮，或编辑态的「删除」文字按钮；点击后确认删除 |
| **provider-model-add** | 展开模型名输入行，用于添加新模型；同时收起已左滑的行 |
| **provider-model-input?** | 添加 / 编辑模型的名称输入框，回车确认；添加态 Esc 收起、编辑态 Esc 恢复原行 |
| **provider-model-confirm?** / **provider-model-cancel?** | 确认添加或保存改名 / 添加态收起输入行；模型名重复时以 toast 提示 |
| **apikey-icon-btn*** | API Key 区的图标按钮：编辑（`i-edit`，聚焦并全选）、显示（`i-eye`/`i-eye-off`，切换明文/密文）、粘贴（`i-paste`，经 Bridge `getClipboard` 读剪贴板——`file://` 宿主用 `ClipboardManager`，HTTP 宿主回退 `navigator.clipboard`；读到后弹确认「确定使用剪贴板信息覆盖密钥？」、确认按钮「覆盖」才填入）、复制（`i-copy`，写入剪贴板） |
| **provider-badge*** | 状态徽章：`已配置`（api_key 非空）/ `待填 Key`（api_key 空） |
| **provider-empty?** | 无 provider 时的引导空态卡：类别图标 + 文案（如「还没有语音识别供应商」）+「添加供应商」按钮 |
| **provider-add-btn*** | 添加供应商主按钮，展开该类预设选择 |
| **provider-save-bar** | 吸底的统一「保存配置」栏，仅 provider 设置项出现 |
| **provider-chooser?** | 点「+ 添加」后在当前子页展开的供应商选择列表，每项来自该类预设（显示名 + 默认模型），点选即带出 name/base_url 与待填 key 的 provider；T9N 生成 `models[]`，其余类型生成 `model` |
| **provider-readonly*** | provider 卡片内的只读信息行（接口地址、模型） |
| **provider-remove*** | 删除当前 provider 卡片 |
| **save-provider-btn** | 保存 provider 表单 |
| **serving-row** | 对外服务配置行；本地模式显示，HTTP 模式隐藏 |
| **serving-enabled** | 开启对外提供运行时；开启后启动前台 Service 与 HttpAdapter |
| **serving-base-url** | 对外访问地址回显 |
| **serving-token** | 运行时令牌回显 |
| **files-panel?** | workspace 文件面板：路径读取、内容回显、本地导入 |
| **file-path-input** | workspace 内相对路径 |
| **file-read-btn** | 按路径读取文件并回显 |
| **file-content** | 文件内容回显框 |
| **file-import-input** | 系统文件选择器入口；导入文件存入 workspace 根目录 |
| **mermaid-viewer?** | mermaid 图专用全屏查看页，层级高于普通弹层 |
| **mermaid-viewer-topbar** | mermaid 查看页顶栏：返回、复制源码、源码/图表切换、旋转 |
| **mermaid-back-btn** | 关闭 mermaid 查看页 |
| **mermaid-copy-btn** | 复制当前 mermaid 源码 |
| **mermaid-source-btn** | 在查看页内切换源码与图表 |
| **mermaid-rotate-btn** | 旋转查看页中的图表，每点一次 +90°（0/90/180/270 循环） |
| **mermaid-viewer-body** | 查看页滚动容器 |
| **mermaid-viewer-content** | 查看页内容，承载 SVG 或源码，按旋转角度做 CSS 变换 |
| **permission-modal?** | 工具权限确认弹层 |
| **permission-text** | 确认文案，含工具名与参数摘要 |
| **perm-deny-btn** | 拒绝本次工具执行 |
| **perm-allow-btn** | 允许本次工具执行 |

## 3. 包含关系 布局树（第一真值）

```text
app-shell
├─ sidebar
│  ├─ sidebar-search
│  │  ├─ sidebar-device-chip?
│  │  └─ sidebar-search-input
│  ├─ sidebar-sections
│  │  └─ conversation-group-title*
│  │     └─ conversation-wrap*
│  │        ├─ conversation-delete-reveal
│  │        │  └─ conversation-reveal-btn
│  │        └─ conversation-item-inner
│  │           ├─ conversation-title
│  │           ├─ conversation-time
│  │           └─ conversation-more-btn
│  └─ sidebar-footer
│     ├─ account-avatar
│     ├─ account-name
│     ├─ footer-scan-btn
│     ├─ notification-btn
│     └─ settings-btn
├─ main-stage
│  ├─ sidebar-scrim?
│  ├─ edge-toggle-btn?
│  ├─ statusbar-spacer
│  ├─ page-stack
│  │  ├─ chat-tab?
│  │  │  ├─ chat-list-topbar
│  │  │  │  ├─ fold-btn
│  │  │  │  ├─ scan-btn
│  │  │  │  ├─ chat-list-title
│  │  │  │  ├─ search-btn
│  │  │  │  └─ new-chat-btn
│  │  │  └─ conversation-list
│  │  │     └─ conversation-group-title*
│  │  │        └─ conversation-wrap*
│  │  │           ├─ conversation-delete-reveal
│  │  │           │  └─ conversation-reveal-btn
│  │  │           └─ conversation-item-inner
│  │  │              ├─ conversation-avatar
│  │  │              ├─ conversation-title
│  │  │              ├─ conversation-time
│  │  │              └─ conversation-more-btn
│  │  ├─ agents-tab?
│  │  │  ├─ page-topbar
│  │  │  │  ├─ fold-btn
│  │  │  │  └─ topbar-title
│  │  │  ├─ agents-search
│  │  │  ├─ create-agent-btn
│  │  │  ├─ agent-category-tabs
│  │  │  │  └─ agent-category*
│  │  │  └─ agent-grid
│  │  │     └─ agent-card*
│  │  │        ├─ agent-card-icon
│  │  │        ├─ agent-card-name
│  │  │        └─ agent-card-desc
│  │  ├─ cloud-tab?
│  │  │  ├─ page-topbar
│  │  │  │  ├─ fold-btn
│  │  │  │  └─ topbar-title
│  │  │  ├─ cloud-subtabs
│  │  │  │  └─ cloud-subtab*
│  │  │  ├─ cloud-dedicated
│  │  │  │  ├─ dedicated-pick-btn
│  │  │  │  ├─ dedicated-reset-btn?
│  │  │  │  └─ dedicated-browser?
│  │  │  │     ├─ dedicated-path-bar
│  │  │  │     │  └─ dedicated-up-btn
│  │  │  │     ├─ dedicated-file-list
│  │  │  │     │  └─ dedicated-file-item*
│  │  │  │     └─ dedicated-content-wrap?
│  │  │  │        └─ dedicated-content-close
│  │  │  ├─ cloud-device
│  │  │  │  ├─ device-status
│  │  │  │  ├─ device-add-btn
│  │  │  │  ├─ device-unlock?
│  │  │  │  │  └─ device-unlock-btn
│  │  │  │  ├─ device-dir-list
│  │  │  │  │  └─ device-entry-item*
│  │  │  │  ├─ device-browser?
│  │  │  │  │  ├─ device-path-bar
│  │  │  │  │  │  └─ device-up-btn
│  │  │  │  │  ├─ device-file-list
│  │  │  │  │  │  └─ device-file-item*
│  │  │  │  │  └─ device-content-wrap?
│  │  │  │  │     └─ device-content-close
│  │  │  │  └─ device-picker?
│  │  │  │     ├─ device-picker-path-bar
│  │  │  │     │  └─ device-picker-up-btn
│  │  │  │     ├─ device-picker-list
│  │  │  │     └─ device-picker-select-btn / device-picker-cancel-btn
│  │  │  └─ cloud-storage
│  │  │     ├─ cloud-path-bar
│  │  │     │  └─ cloud-up-btn
│  │  │     ├─ cloud-file-list
│  │  │     │  └─ cloud-file-item*
│  │  │     ├─ cloud-content-wrap?
│  │  │     │  └─ cloud-content-close
│  │  │     └─ cloud-import-btn
│  │  ├─ profile-tab?
│  │  │  ├─ page-topbar
│  │  │  │  ├─ fold-btn
│  │  │  │  └─ topbar-title
│  │  │  ├─ profile-header
│  │  │  │  ├─ profile-avatar
│  │  │  │  ├─ profile-name
│  │  │  │  └─ profile-id
│  │  │  └─ profile-menu
│  │  │     └─ profile-menu-item*
│  │  ├─ ideas-page?
│  │  │  ├─ ideas-topbar
│  │  │  │  ├─ ideas-back-btn
│  │  │  │  └─ ideas-new-btn
│  │  │  ├─ ideas-empty?
│  │  │  └─ ideas-list
│  │  │     └─ ideas-item*
│  │  │        ├─ ideas-delete-reveal
│  │  │        │  └─ ideas-delete
│  │  │        └─ ideas-item-inner
│  │  │           ├─ ideas-title
│  │  │           │  └─ ideas-edit
│  │  │           ├─ ideas-content
│  │  │           └─ ideas-date
│  │  ├─ ideas-editor-page?
│  │  │  ├─ ideas-editor-topbar
│  │  │  │  └─ ideas-editor-back-btn
│  │  │  └─ ideas-editor-body
│  │  │     ├─ ideas-title-input
│  │  │     ├─ ideas-description-input
│  │  │     └─ ideas-save-btn
│  │  ├─ records-page?
│  │  │  ├─ records-topbar
│  │  │  │  ├─ records-back-btn
│  │  │  │  └─ records-new-btn
│  │  │  ├─ records-empty?
│  │  │  └─ records-list
│  │  │     └─ records-item*
│  │  │        ├─ records-delete-reveal
│  │  │        │  └─ records-delete
│  │  │        └─ records-item-inner
│  │  │           ├─ records-time
│  │  │           │  └─ records-edit
│  │  │           └─ records-event
│  │  ├─ record-editor-page?
│  │  │  ├─ record-editor-topbar
│  │  │  │  └─ record-editor-back-btn
│  │  │  └─ record-editor-body
│  │  │     ├─ record-time-label
│  │  │     ├─ record-event-input
│  │  │     └─ record-save-btn
│  │  ├─ voice-page?
│  │  │  ├─ voice-topbar
│  │  │  │  ├─ voice-back-btn
│  │  │  │  └─ voice-export-all-btn
│  │  │  ├─ voice-empty?
│  │  │  └─ voice-list
│  │  │     └─ voice-item*
│  │  ├─ voice-detail-page?
│  │  │  ├─ voice-detail-topbar
│  │  │  │  ├─ voice-detail-back-btn
│  │  │  │  └─ voice-detail-delete-btn
│  │  │  └─ voice-detail-body
│  │  │     ├─ voice-play-bar
│  │  │     │  ├─ voice-play-btn
│  │  │     │  └─ voice-duration
│  │  │     ├─ voice-raw-text
│  │  │     ├─ voice-corrected-input
│  │  │     ├─ voice-retry-row?
│  │  │     │  └─ voice-retry-btn
│  │  │     ├─ voice-save-btn
│  │  │     └─ voice-detail-export-btn
│  │  ├─ chat-page?
│  │  │  ├─ chat-topbar
│  │  │  │  ├─ fold-btn
│  │  │  │  ├─ new-chat-btn
│  │  │  │  ├─ chat-title
│  │  │  │  │  └─ session-menu?
│  │  │  │  │     └─ session-menu-item*
│  │  │  │  ├─ speak-toggle
│  │  │  │  └─ more-btn
│  │  │  ├─ message-list
│  │  │  │  ├─ welcome-state?
│  │  │  │  │  ├─ welcome-avatar
│  │  │  │  │  └─ welcome-title
│  │  │  │  └─ message*
│  │  │  │     ├─ message-bubble
│  │  │  │     ├─ system-block?
│  │  │  │     ├─ reasoning-block?
│  │  │  │     ├─ tool-call-block*?
│  │  │  │     ├─ tool-result-block?
│  │  │  │     └─ assistant-actions?
│  │  │  │        ├─ copy-btn
│  │  │  │        ├─ speak-btn
│  │  │  │        ├─ like-btn
│  │  │  │        ├─ dislike-btn
│  │  │  │        ├─ share-btn
│  │  │  │        ├─ token-btn
│  │  │  │        └─ regenerate-btn
│  │  │  ├─ stop-btn?
│  │  │  ├─ skill-bar
│  │  │  │  ├─ workstation-btn
│  │  │  │  ├─ project-btn
│  │  │  │  └─ workstation-menu?
│  │  │  │     └─ workstation-option*
│  │  │  └─ composer
│  │  │     ├─ pending-chat-hint?
│  │  │     │  └─ pending-chat-undo?
│  │  │     ├─ composer-strip?
│  │  │     │  └─ composer-strip-scroll
│  │  │     │     ├─ strip-device-chip?
│  │  │     │     ├─ strip-agent-btn?
│  │  │     │     ├─ deep-think-toggle?
│  │  │     │     ├─ smart-search-toggle?
│  │  │     │     ├─ attach*
│  │  │     │     ├─ strip-folder-status?
│  │  │     │     └─ strip-workspace-btn?
│  │  │     ├─ mention-list?
│  │  │     ├─ attachment-tags
│  │  │     └─ input-wrap
│  │  │        ├─ input-voice-status?
│  │  │        ├─ input-textarea?
│  │  │        ├─ input-expand-btn?
│  │  │        ├─ plus-btn
│  │  │        └─ send-btn?
│  │  ├─ settings-page?
│  │  │  ├─ page-topbar
│  │  │  │  ├─ fold-btn
│  │  │  │  └─ settings-title
│  │  │  └─ settings-group*
│  │  │     ├─ settings-row*
│  │  ├─ settings-item-page?
│  │  │  ├─ page-topbar
│  │  │  │  ├─ back-btn
│  │  │  │  └─ settings-item-title
│  │  │  ├─ settings-item-body
│  │  │  │  └─ theme-option*
│  │  │  ├─ page-topbar
│  │  │  │  └─ back-btn
│  │  └─ create-agent-page?
│  │     ├─ page-topbar
│  │     │  └─ back-btn
│  │     ├─ agent-avatar-input
│  │     ├─ agent-name-input
│  │     ├─ agent-desc-input
│  │     ├─ agent-prompt-input
│  │     ├─ agent-voice-select
│  │     ├─ agent-language-select
│  │     ├─ agent-permission-select
│  │     └─ agent-save-btn
│  └─ bottom-nav?
│     └─ nav-item*
│        ├─ nav-icon
│        └─ nav-label
├─ overlay?
│  ├─ settings-panel?
│  │  ├─ providers-input
│  │  ├─ save-config-btn
│  │  └─ serving-row
│  │     ├─ serving-enabled
│  │     ├─ serving-base-url
│  │     └─ serving-token
│  └─ files-panel?
│     ├─ file-path-input
│     ├─ file-read-btn
│     ├─ file-content
│     └─ file-import-input
├─ agent-picker?
├─ project-sheet?
│  ├─ project-sheet-panel
│  │  ├─ sheet-header
│  │  │  └─ project-sheet-close
│  │  ├─ project-list
│  │  └─ create-project-btn
├─ mermaid-viewer?
│  ├─ mermaid-viewer-topbar
│  │  ├─ mermaid-back-btn
│  │  ├─ mermaid-copy-btn
│  │  ├─ mermaid-source-btn
│  │  └─ mermaid-rotate-btn
│  └─ mermaid-viewer-body
│     └─ mermaid-viewer-content
├─ permission-modal?
│  ├─ permission-text
│  ├─ perm-deny-btn
│  └─ perm-allow-btn
├─ confirm-modal?
│  ├─ confirm-text
│  ├─ confirm-cancel-btn
│  └─ confirm-ok-btn
├─ rename-modal?
│  ├─ rename-input
│  ├─ rename-cancel-btn
│  └─ rename-ok-btn
└─ voice-transcript-modal?
   ├─ voice-transcript-hint
   ├─ voice-transcript-input
   ├─ voice-transcript-cancel-btn
   ├─ voice-transcript-retry-btn?
   └─ voice-transcript-send-btn
```

## 4. 事件回调

所有后端调用统一为 `call(fn, params, onEvent)`，请求形状 `{fn, params, callId}`，事件类型 `token`（含 `delta`）、`reasoning`（含 `delta`）、`system-prompt`（含 `content`）、`step-start`（含 `seq`，step 开始）、`step-done`（含 `seq`，step 结束）、`turn-end`（含 `status`/`reason`，回合结束）、`tool_calls`（含 `calls` 数组，本步全部工具调用，前端先全部渲染为 wait）、`tool_call`（含 `id`/`name`/`arguments`，标记该工具 on；之前没有 `tool_calls` 预告时就地新增）、`tool_result`（含 `id`/`name`/`content`，标记该工具 over 并带结果）、`approval-request`（含 `id`/`name`/`arguments`，写删类另带 `display`/`warning`）、`result`（含 `result`）、`error`（含 `error`）。传输由 `Transport` 承担：本地用 `BridgeTransport` 经 `window.Agent.call` 直连运行时；对外 HTTP 模式用 `HttpTransport`，请求 `POST /api/call` 并携带 Bearer token，流式响应为 SSE，每帧 `data: {...}\n\n`，以 `[DONE]` 结束。两种传输向调用方交付同形事件。

**导航**

- **nav-item**：「我的」页的智能体与侧栏底边栏的账号按钮，切换到对应标签页（`showTab`）。
- **sidebar-search-input**：输入即按标题筛选侧栏会话列表（`filterConversations`），清空恢复全部。搜索草稿与各会话列表的滚动位置记在 `localStorage` 的 `ui.sidebar`（滚动位置按会话所在设备分别记）；重新打开应用或回到列表时恢复上次搜索与滚动位置，实时列表刷新保持当前滚动，搜索词变化时回到列表顶部。
- **more-btn**（聊天页顶栏）：在按钮正下方展开 `more-menu`（重命名、删除当前会话），点菜单外或返回键收起。
- **fold-btn**：顶栏最左的折叠按钮，打开 `sidebar`，`main-stage` 连同顶栏被推到右侧。五个标签页、聊天页与设置页顶栏共用此行为。
- **sidebar-scrim** 与 **edge-toggle-btn**：侧栏打开时蒙版覆盖主舞台，点击蒙版或露出边上的折叠按钮均收起 `sidebar`，主舞台复位。
- **侧栏滑动手势**：在主视图任意位置单指右滑打开 `sidebar`，侧栏显示时单指左滑回主视图。`touchmove` 以捕获阶段裁决方向：竖向滑动交给列表滚动，侧栏关闭时只响应右滑、侧栏打开时只响应左滑。手指横向移动时 `sidebar` 与 `main-stage` 实时跟手平移，拖动期间取消过渡动画；松手位移达到侧栏宽度的 30%（56–120px）则切换侧栏状态并吸附，未达阈值回弹。手势期间抑制会话条目的长按操作表；侧栏内的会话列表不渲染左滑删除图标、不绑定左滑处理器，主视图会话列表的左滑删除保持可用。输入框内及浮层、图表查看页显示时不触发该手势。
- **系统返回键**：`MainActivity` 把返回键交给 `window.__agentBack()` 处理，返回 `true` 表示页面已回退，返回 `false` 时由 Native 退出应用。JS 按层级依次处理：可见浮层（`mermaid-viewer` 查看页、项目面板、会话菜单与操作表、工作站菜单、更多菜单、风险菜单、转写弹框、重命名弹框、确认弹框）先关闭其一，`overlay` 面板再关闭；`permission-modal` 不参与，避免绕过审批；侧栏打开时先收起侧栏；有下钻页时按 `ideas-editor`→灵感记忆、`record-editor`→日常记录、`voice-detail`→语音转写、`settings-item`→设置、其余下钻页→来源标签页回退；已在根页面则退出应用。
- **back-btn**：从设置项子页、通话页或智能体创建页返回来源页；从设置项子页返回时该页顶栏左角恢复为 `fold-btn`。
- **home-btn**：切换回对话标签页并显示会话列表；从任意下钻页均可通过侧栏进入。
- **account-avatar** 与 **account-name**：点击进入「我的」标签页并收起侧栏。
- **页面恢复**：`ui.state` 记录当前标签、下钻页、设置项、会话 ID 与输入草稿。重开应用先恢复草稿，再回到上次的标签与下钻页；聊天页按会话 ID 重新拉取历史（本地、当前浏览的电脑与 CodeBuddy 设备都会查找）；会话已删除或状态损坏时回退到对话标签。输入框内容实时写入草稿，发送或新建会话后清空。主聊天最后会话的内容快照记在 `ui.chatSnapshot`（最近可容纳的消息，按约 500k 字符预算截取），重开应用时先直接渲染快照再在后台按会话 ID 拉取轨迹刷新，不先闪空对话页；会话已不存在则回退到新对话。CodeBuddy 页恢复期间保持启动遮罩，直到其页签与会话恢复完成后再显示。侧边栏会话列表的搜索草稿与各设备滚动位置保有状态；选取的会话设备（含 CodeBuddy）在应用重开后保留。
- **new-chat-btn**：三处入口都重置会话 ID、清空消息数组、收起侧栏、显示聊天页空态并聚焦输入框；聊天页顶栏的入口额外继承当前会话的 `agentKind`、`workspacePath`、`model`、`deepThink`、`search`，灵感记忆会话仍为灵感记忆会话，绑定目录的新会话首条消息仍绑定同一目录；侧栏与会话列表的入口开干净的对话会话。
- **settings-btn**：侧栏底边栏最右按钮与个人中心入口共用——打开 `settings-page` 并收起 `sidebar`。
- **chat-title**：标题由 `App.syncChatTitle` 按 `state.sessionId ? state.sessionTitle : "New Session"` 统一渲染，只在打开会话、创建会话、重命名会话或回到空对话页时更新；点击下拉 `session-menu`；点击 `session-menu-item` 执行对应操作：重命名弹出 `rename-modal`，复制/归档未开放，删除项以警示色标识并弹出 `confirm-modal`，确认后调 `session.delete`（含会话名与不可恢复警示），删除当前会话则新建空会话并刷新列表；未保存的新会话提示「尚未保存」。点击菜单外区域收起菜单。

**会话列表与侧边栏**

- **conversation-list** 与 **sidebar-sections**：初始化时以 `session.list` 拉取会话，按 agent 分成四组：workspace-agent（绑定设备目录的 `chat` 会话）、对话（未绑定目录的 `chat`）、灵感记忆（`ideas`）、日常记录（`record`）。会话行（agent 形状）经 `App.listSessions` 转成界面字段（`sessionId`/`title`/`agentKind`/`workspacePath`/`updatedAt`，后者由 UTC 时间戳解析）。组间按各组内最新会话的 `updatedAt` 从近到远排序，组内也按 `updatedAt` 倒序，因此最近有对话的组排在最前、用户最先看到最近对话；每组以 `conversation-group-title` 标注，空组不渲染，全部为空时显示空态。两处列表使用同一分组逻辑。
- **conversation-item**：读取 `data-id`，以 `session.trajectory` 一次取回整个会话（turns → steps → messages + calls），保留 user/assistant/system 三类消息；system 渲染为 `system-block`，每步的调用按 `reply_id` 归到对应 assistant 消息并渲染为 `tool-call-block`，调用的 `result` 渲染为 `tool-result-block`，然后渲染到聊天页，隐藏对话标签页、显示 `chat-page`、关闭侧边栏。长按 500ms 或右键在触点附近弹出 `session-action-sheet`，绑定该项的 `sessionId` 与标题，操作项与顶栏会话菜单共用处理；长按后短时间内抑制随后的 click 避免误打开会话。
- **conversation-wrap** 左滑：手指横向左移时 `conversation-item-inner` 跟随平移，位移限制在 -64px 到 0；越过 -32px 阈值后吸附露出删除动作层，否则回弹；展开状态下短按只收起、不打开会话；点击其它区域收起所有展开项。横向滑动会取消 500ms 长按计时，竖向滚动由浏览器正常处理，长按操作表仍可用。
- **conversation-reveal-btn**：左滑露出的 SVG 删除图标，以 `confirm-modal` 二次确认后调 `session.delete` 并刷新列表。
- **rename-modal**：顶栏菜单或长按操作表的「重命名」入口触发，输入框预填当前标题；保存时调 `session.update {payload: {id, name}}`，刷新两个会话列表，若改的是当前会话则同步聊天页标题；标题为空不保存。重命名不改变 `updatedAt`，列表排序保持不变。
- **conversation-more-btn**：展开 `more-menu`，提供置顶、重命名、删除；删除后刷新会话列表。
- **search-btn**：按输入关键词过滤 `session.list` 返回的会话标题。
- **scan-btn**、除 `record-agent` 外的 **agent-card** 及未绑定专用行为的 **profile-menu-item**（除 `ideas-menu-item`、`records-menu-item`、`todos-menu-item` 与 `my-voice-menu-item`）与 **create-entry**（除 `ideas-create-entry` 与 `record-create-entry`）：结构占位入口，点击显示「功能未开放」提示，不发起后端调用。

**灵感记忆**

- **灵感记忆会话**（智能体卡片或输入 @ 指定）：新建 `agent_kind` 为 `ideas` 的会话，聊天页标题显示「灵感记忆」；该会话持有 `ideas_list` / `ideas_read` / `ideas_create` / `ideas_update` / `ideas_delete` 五个工具，由 agent 按用户意图记录或整理笔记。
- **contacts-menu-item**：「我的」页的联系人入口，打开 settings-item 页 `contacts`（`contacts.js`）：「扫码添加」（相机扫对方身份页的二维码，标「已核验 · 当面」）、「粘贴名片」（展开文本框与「添加」，可贴名片或声明包，标「未核验」；声明包收下后提示收下几条、跳过几条并打开发送者）、「我的名片」（打开设置 › 身份），一行 GitHub 用户名输入与「按 GitHub 查找」（找到对方的账户证明即收下其名片），「分享我的名片与声明」（系统分享面板发出声明包），设了中继时「经中继同步」（`contacts-sync`：取件并发送，toast 报收到与发出条数与问题），说明，下面按备注名或昵称排序的联系人行（头像首字、名字、有备注名时附名片昵称、短 id、核验标记）。点行打开 `contact:<id>`：头像、名字、名片昵称、短 id 与完整 id、核验标记；「备注名」输入与「保存」；「核验」——未核验时显示四字一组的完整 id 与「一致，标为已核验」，已核验时显示来源与「取消核验」；「信赖」——有身份时为说明与四个单选（完全信赖 / 有限信赖 / 未表态 / 不信任，`role=radiogroup`，点选即以私钥签名）、没有直接表态时的推导结果（较可信 / 有些可信 / 未知与数值，「因为：你 → A（完全信赖）→ …」）、「有人不信任这个人：…」红字、未核验时的「经担保：A 核验过这把钥匙」，收到此人声明时「收到这个人的声明 N 条」，有我对此人的声明时「分享给联系人：开 / 关」（`role=switch`，决定是否进我的声明包），以及已表态时的备注输入与「保存」（只在本地）；没有身份时只有一句提示；有身份时「中继」——状态一句（`contact-relay-state`：未连接 / 已发出邀请等对方收下 / 已连接），没设中继时「设置中继」，设了且未连接时说明与「发送连接邀请」（`contact-relay-invite`，生成后打开系统分享面板）；粘贴框贴入连接邀请时收下对方名片并连接，toast 说明是否已回复；有账户证明时「账户证明」：`github:<login>`（点开 gist）与状态（证明有效 / 证明已撤回 / 指向另一把密钥，后者附红字提醒）、「重新检查」；「复制名片」「复制 id」；「移除联系人」（确认框，完成后返回列表）。核验标记在未核验但证明有效时显示「已核验 · 账户证明」。设置项「中继」（`relay.js`）：说明、中继地址输入（`relay-url`）与「检查并保存」（`relay-save`，先查中继的 `/v1/info`，空值即清除），下面一行中继版本、单条上限与保留天数（`relay-info`，中继有默认群组时注明）；设了中继时「公开资料」：说明与「开启公开资料 / 关闭公开资料」（`relay-public-toggle`，开启即把名片与分享的声明写进中继上的公开槽），开启后「分享公开资料地址」（`relay-public-share`）。粘贴框也收公开资料地址（收下对方名片与声明）和群组地址（打开该群组）。全部走 JS bridge（`contact*`、`relay*`），扫码、添加、核验与移除的控件带 `data-ui-protected`，标题栏为「联系人」。
- **私聊**：联系人页在已经中继连通时有「私聊」（`contact-chat`），打开该联系人的 `talk-chat` 会话。
- **bot-tag**：「机器人」小标签（`App.botTag`，relay 计划 §6.4）：名片带 `bot: true` 时出现在群组帖子作者、群主、「交流」会话行与会话气泡的名字、联系人行与联系人详情的昵称旁；联系人详情另显示名片的 `about`。标签来自对方名片的自述，不是认证。
- **relay-bots**：设置 › 中继在中继信息下列出 `/v1/info` 的 `bots`（中继自带的机器人，附「由运营者运行、能读到发给它们的内容」的说明），每行「加为联系人」（`relay-bot-add`，经 `contactAdd` 读它的公开资料）；打开页面时经 `relayInfo` 取一次中继信息。中继信息一行另显示每个发件密钥的限流与「不欢迎机器人」。
- **groups-menu-item**：「我的」页的群组入口（也在 设置 › 社交），打开 settings-item 页 `groups`（`groups.js`）：说明（帖子公开、不加密），「刷新」（`groups-refresh`：先经中继同步，再取各群组新帖）、「新建群组」（展开名称、简介、「任何人都能发帖」勾选与「在我的中继上新建」，附作为中继默认群组的提示）、「按地址加入」（展开粘贴框与「加入（只读）」），设了中继时「看看中继的默认群组」（`groups-default`），下面是群组行（`#`、名称、身份与群主、未读数）。点行打开 `group:<slotId>`：名称、简介、身份 · 群主 · 成员数；「刷新」「分享地址」，只读时「申请发帖」（经私密队列发给群主，要求群主是经中继连通的联系人）；能发帖时文本框与「发帖」（`group-post`）；「静音通知」/「取消静音」（`group-mute`，只管这个群组的系统通知）；帖子列表（作者、非联系人附短 id、时间、名片自称机器人时加 `bot-tag`「机器人」标签、正文，自己的帖子另色；群主每条有「删除」）；群主另有「管理」：开放与关闭发帖的切换、申请与成员行（「同意」「拒绝」/「移除」）；「群组 id」（填中继 `-default-group` 用）；「退出群组」或群主的「删除群组」（确认框）。全部走 JS bridge（`group*`），发帖、新建、申请与管理的控件带 `data-ui-protected`，标题栏为群组名。
- **ideas-menu-item**：「我的」页的灵感记忆入口，打开 `ideas-page` 并以 `ideas.list` 拉取笔记，按 `updatedAt` 倒序逐条渲染，标题、完整描述、记录与修改时间默认展开显示，空结果显示 `ideas-empty`。
- **ideas-new-btn**：打开空白 `ideas-editor-page` 新建笔记。
- **ideas-edit**：常显的 SVG 编辑图标，打开 `ideas-editor-page`，以 `ideas.get` 回显该条标题与内容。
- **ideas-item** 左滑：手指横向左移时 `ideas-item-inner` 跟随平移，位移限制在 -64px 到 0；越过 -32px 阈值后吸附展开删除动作层，否则回弹；点击其它区域收起所有展开的条目，同一时刻只有一个条目展开。竖向滑动由浏览器正常滚动列表。
- **ideas-delete**：左滑露出的 SVG 删除图标，以 `confirm-modal` 二次确认（标题「删除灵感记忆」，正文含笔记标题与不可恢复警示）；确认后调 `ideas.delete` 并刷新列表，取消不变更。
- **ideas-save-btn**：内容为空时提示；否则按编辑页是否已有 id 调 `ideas.create` 或 `ideas.update`，保存后返回灵感记忆页并刷新列表。标题输入框以 placeholder 建议 1–3 个小写英文单词用 `-` 连接，不强制校验；ideas-agent 的提示词遵守同一规则。
- **ideas-editor-back-btn** 与 **ideas-back-btn**：笔记编辑页返回灵感记忆页，灵感记忆页返回来源标签页；历史中的灵感记忆会话重开时按会话行的 `profile_id` 恢复为 ideas 会话。
- 笔记正文以 `textContent` 渲染为纯文本，不解析 HTML。

**日常记录**

- **日常记录会话**（智能体卡片或输入 @ 指定）：新建 `agent_kind` 为 `record` 的会话，聊天页标题显示「日常记录」；该会话持有 `record_add` / `record_list` / `record_read` / `record_update` / `record_delete` 五个工具，由 agent 把用户说的话记为一条记录。记录时刻由数据层在写入时生成，模型不传时间，也不修改已有记录的时刻。
- **records-menu-item**：「我的」页的日常记录入口，打开 `records-page` 并以 `record.list` 拉取记录，按 `time` 倒序逐条渲染 `yyyy-MM-dd HH:mm` 与事件正文，空结果显示 `records-empty`。正文以 `textContent` 渲染为纯文本并保留换行，不解析 HTML。
- **records-new-btn**：打开空白 `record-editor-page` 新建记录，时刻显示当前时间且只读。
- **records-edit**：常显的 SVG 编辑图标，打开 `record-editor-page`，以 `record.get` 回显事件正文与原时刻；时刻只读，保存只改正文。
- **records-item** 左滑：手势与笔记条目一致，竖向滚动优先，位移限制在 -64px 到 0，越过 -32px 吸附展开删除动作层，点别处收起，同一时刻只有一个条目展开。
- **records-delete**：左滑露出的 SVG 删除图标，以 `confirm-modal` 二次确认（标题「删除日常记录」，正文含事件摘要与不可恢复警示）；确认后调 `record.delete` 并刷新列表，取消不变更。
- **record-save-btn**：事件为空时提示；否则按编辑页是否已有 id 调 `record.add` 或 `record.update`，保存后返回日常记录页并刷新列表。
- **record-editor-back-btn** 与 **records-back-btn**：记录编辑页返回日常记录页，日常记录页返回来源标签页；历史中的日常记录会话重开时按会话行的 `profile_id` 恢复为 record 会话。

**待办**

- **待办会话**（智能体卡片或输入 @ 指定）：新建 `agent_kind` 为 `todo` 的会话，聊天页标题显示「待办」；该会话持有 `todo_list` / `todo_read` / `todo_add` / `todo_update` / `todo_delete` 五个工具，由 agent 把用户要做的动作记为一条待办、勾选完成或按明确要求删除。创建时刻由数据层写入时生成，模型不传也不修改。
- **todos-menu-item**：「我的」页的待办入口，打开 `todos-page` 并以 `todo.list` 拉取待办，按 `done` 升序、`createdAt` 倒序逐条渲染，空结果显示 `todos-empty`。正文以 `textContent` 渲染为纯文本并保留换行，不解析 HTML。
- **todos-check**：SVG 勾选框，点按调 `todo.update` 切换 `done`；已完成条目仍在列表中，正文加删除线并降低对比度，正文与创建时刻不变。
- **todos-new-btn**：打开空白 `todo-editor-page` 新建待办，创建时刻显示当前时间且只读。
- **todos-edit**：常显的 SVG 编辑图标，打开 `todo-editor-page`，以 `todo.get` 回显正文与原创建时刻；时刻只读，保存只改正文。
- **todos-item** 左滑：手势与记录条目一致，竖向滚动优先，位移限制在 -64px 到 0，越过 -32px 吸附展开删除动作层，点别处收起，同一时刻只有一个条目展开。
- **todos-delete**：左滑露出的 SVG 删除图标，以 `confirm-modal` 二次确认（标题「删除待办」，正文含正文摘要与不可恢复警示）；确认后调 `todo.delete` 并刷新列表，取消不变更。
- **todo-save-btn**：正文为空时提示；否则按编辑页是否已有 id 调 `todo.add` 或 `todo.update`，保存后返回待办页并刷新列表。
- **todo-editor-back-btn** 与 **todos-back-btn**：待办编辑页返回待办页，待办页返回来源标签页；历史中的待办会话重开时按会话行的 `profile_id` 恢复为 todo 会话。

**对话**

输入框分为常态、内容态与转写态，右侧 `plus-btn`、`send-btn` 与 `input-expand-btn` 为 36px 圆形实底按钮，单行时上下各留 4px 居中、多行时贴底：常态只显示 `plus-btn`；内容态 `plus-btn` 移到 `send-btn` 左侧，生成中 `send-btn` 变为停止按钮且 `plus-btn` 保留；转写态 `input-voice-status` 覆盖输入条显示动态图标与「转写中…」，文本框只读隐藏、右侧按钮隐藏，边框用强调色呼吸动画，单行高度不变、展开态铺满展开输入区，转写结束后恢复原草稿。键盘弹出时 `plus-btn` 隐藏且输入框右侧留白收窄至 48px，展开输入区时 `plus-btn` 隐藏。`send-btn` 发送后清空输入并回到常态。内容达到 3 行时 `input-expand-btn` 出现在输入区右上角，点击展开为覆盖顶栏与消息区的编辑层、输入区填满可用高度，并切换为折叠图标，只能手动折叠。长按 `input-textarea` 超过阈值触发录音：先查麦克风权限，未授予则以 toast 显示提示并引导去应用设置；录音期间显示 `voice-overlay` 计时与「松开结束，上滑取消」，松开后输入条进入转写态，依次调 `voice.create` 与 `voice.transcribe`，结果写入一条记录并弹出 `voice-transcript-modal`。短按与移动超过阈值不触发录音，保持正常文本输入；未聚焦且文本超出输入框时可上下滑动查看，滑动不触发录音和聚焦。

- **composer-strip**：输入区顶部的单行横向滚动工具条，默认收起，单击 `plus-btn` 切换（＋ ↔ ×，状态持久化），依次承载 `strip-page-chip`、`strip-device-chip`、`strip-agent-btn`、`deep-think-toggle`、`smart-search-toggle` 与五个附件入口。管理页（下钻页，除对话与 `talk-chat`）使用不同的侧页工具条：显示 `strip-page-chip`（当前页面标题，点击把输入框填为「介绍一下当前页面」）与 `strip-agent-btn`，隐藏设备 chip、工作区、深度思考、智能搜索、附件与目录状态（`composer-strip.side-context`）；主聊天与标签页仍显示完整主视图条。侧页会话发起时把当前页面/标签页上下文（标题与 id、说明、页签或设置项、当前可见内容摘录，最多 1500 字）作为 `chat.send` 的 `pageContext` 参数随首轮发送，后端写入新会话系统提示词，让页面助手知道用户从哪个页面发起并据此回答页面相关问题。每个页面助手有本页相关工具（如设置页 `app_settings_*`、灵感页 `ideas_*`、智能体页 `app_agents_*`、文件页 `fs_list/fs_read`），并统一带 `forward_task` 转发工具。用户展开后由临时键盘态（输入法弹出时视口高度较历史最大值缩小超过 120px 则工具条与 `plus-btn` 同时隐藏、输入框右留白收窄至 48px，收起后按用户设置恢复）与展开输入区覆盖。设置页不显示 `plus-btn` 与工具条。`strip-agent-btn` 在设置页不显示，其余页面显示当前目标（「自动选择」「主智能体」或智能体名、目录绑定文案）；绑定设备目录的聊天会话显示「交给 Files」，与会话 `profile_id` 无关。agent chip 从属于 `strip-device-chip`，各设备按指纹在 `localStorage` 的 `ui.deviceAgents` 中记住上次选的 agent（本机默认「自动选择」、电脑默认主智能体），设备变化时跟随目标设备的记忆值，用户选 agent 时更新该设备的记忆值。点击弹出底部 `agent-picker` 选择目标智能体；在已有会话中切离原 agent 后发送下一条消息时，保留当前草稿并开新会话按新目标分派（其它 agent 建对应会话、界面助手执行界面操作、自动选择路由新对话）；切回原 agent 则取消切换，消息仍发给当前会话。`strip-folder-status` 在本机对话且存在绑定目录时显示「目录 · <目录名>」，与聊天页目录徽标同名，只读。`strip-device-chip` 按当前会话或待发设备显示「本机」/「远程」；新对话下点选设备即设为待发设备，agent chip 跟随显示该设备记忆的智能体，已有会话中点选只记 `state.pendingDeviceSwitch` 并保留草稿、由 `pending-chat-hint` 提示具体目标设备，agent chip 同步显示目标设备记忆的智能体，下一条消息在新设备开新会话，选回当前设备恢复原会话 agent 并取消两项 pending；点击打开 `agent-picker` 选具体设备或添加电脑，待发设备与待发 agent 并存时先按设备开新会话再校验 agent。`strip-workspace-btn` 仅当前会话或待发设备为电脑时显示当前工作区名，点击上拉切换（已有会话禁用）。当前会话或待发设备连接失败时 chip 以危险色追加「未连接」，连接恢复后还原。仅当 `composer-strip-scroll` 内容溢出且在滚动区内起手时，横向滑动交给条内滚动、不触发侧栏拖拽；条目无需滚动时侧栏手势照常。
- **pending-chat-hint**：`composer` 顶部的一行 pending 提示，文案为「下一条消息将开新会话 · <设备> · <智能体>」，右侧 `pending-chat-undo` 为「撤销」。`pendingDeviceSwitch` 或 `pendingAgentSwitch` 非空时显示，工具条收起或键盘弹出时仍可见；点「撤销」恢复原会话的 agent、清空两项 pending 并保留草稿，提示行消失；切回原设备与原 agent 使两项 pending 清空时同样消失。
- **deep-think-toggle**：默认启用并高亮，点击可切换；关闭时 `chat.send` 写入 `effort="none"`，模型请求层按 provider 的 `reasoning_param` 转成禁用推理字段（`thinking:{type:disabled}` 或 `reasoning_effort:"none"`），不产生思维链。状态按当前会话维护，切换会话重置回启用。
- **speak-toggle**：聊天页顶栏的数据管理入口，按当前会话身份切换图标与文案，并在会话身份或工作区路径变化时同步。ideas-agent 显示灯泡图标并打开灵感记忆页，record-agent 显示记录图标并打开日常记录页，todo-agent 显示勾选图标并打开待办页，workspace-agent 显示文件夹图标并切到云盘「设备目录」子页；普通对话隐藏该按钮。经此入口进入数据页时记下返回目标，该页的返回按钮或系统返回键回到原会话的聊天页，而非标签页列表；打开其它会话、新建会话或切换标签时清除该目标。单条助手消息的语音播放由操作行的 `speak-btn` 承担。
- **reasoning-collapse-btn**：思考块展开后显示在内容右下角，点击折叠该块并同步把消息的展开状态置为折叠，流式重绘不再重新展开；点击横栏摘要仍可再次展开。
- **smart-search-toggle**：工具条内的智能搜索开关，点击先查可用的联网 provider，未配置则提示「先添加一个联网服务并填写 API Key」并打开 Provider 配置；启用后高亮并置 `aria-pressed="true"`，在 `control.catalog` 列出时 `chat.send` 携带 `search` 参数。
- **workstation-btn**：展开 `workstation-menu`，在移动端与云端之间切换，当前项高亮；点击菜单外区域收起。
- **project-btn**：上拉 `project-sheet` 显示项目列表；`create-project-btn` 为创建新项目入口（当前为提示占位），`project-sheet-close` 或遮罩点击收起。
- **input-textarea**：Enter 换行，不触发发送；发送仅通过 `send-btn`；长按录音见「语音转写」小节。
- **send-btn**：内容态右下角出现，点击发送当前输入；忙碌或输入为空时不动作；否则先渲染用户消息与空的助手消息；新会话且智能体已定（非自动选择）时先 `session.create {payload: {name, profile_id, workspace_path?}}` 取得 `id`，再以 `chat.send` 发起流式调用（自动选择的新会话直接发送，`id` 随 `routed` 事件到达）。请求参数用 agent 的名字：`messages`（本轮输入）、`sessionId`、可选 `model`、`effort`，自动选择的新会话带 `agentId`（指定智能体的新会话已由 `session.create` 定下）；`search`、`uiCommands` 是本端扩展，只在 `control.catalog` 列出时发送。收到 `system-prompt` 在消息流前面插入系统提示块（默认折叠）；收到 `reasoning` 时写入 `reasoning-block` 并支持展开；系统提示、工具结果、工具调用与思考块的展开状态均随流式重绘保持；收到 `tool_calls` 把本步全部工具调用追加为 wait 态；收到 `tool_call` 把对应工具标为 on；收到 `tool_result` 把对应工具标为 over 并填入结果；收到 `token` 把 `delta` 追加到助手消息并重绘；收到 `result` 用 `content` 覆盖助手消息、刷新会话列表；收到 `error` 把助手消息改为失败提示。无论成功失败都在结束时解除忙碌状态。
- **stop-btn**：生成中可见，点击中止当前流并保留已收到的内容。
- **assistant-actions**：操作行自左向右为 `copy-btn` 复制正文、`speak-btn` 语音播放、`like-btn`/`dislike-btn` 反馈、`share-btn` 分享、`token-btn` 查看本轮 token 额度消耗（当前为提示占位，待后端返回 usage）；`regenerate-btn` 靠最右，复用最后一条 user 消息：先调 `session.discard {session_id}` 废弃旧尾巴，再调 `session.branch {session_id, from_message_id}` 从该 user 消息分出代表本对话的新尾巴，最后以省略 `messages` 的 `chat.send {session_id}` 生成新回复；旧回复留在库中，界面不显示废弃尾巴，也不提供切回入口。操作行仅在轮次完成后渲染，生成中该位置为空。
- **mermaid 块工具栏**：每个图表块带三个图标按钮——切换源码/图像、复制源码、放大查看；SVG 块额外带「重播动画」按钮以重置 SMIL 时间线。放大后打开 `mermaid-viewer`，其顶栏提供返回、复制源码、源码/图表切换、旋转。消息发送完成（忙碌结束）后重新渲染一次，确保图表块在流式结束后正确生成。`mermaid-rotate-btn` 每点一次把内容 +90°（0/90/180/270 循环），用于长宽比很大的图在窄屏上查看；打开查看页时旋转角重置为 0。
- **mermaid 查看页缩放**：双指捏合只缩放 `mermaid-viewer-content` 中的图表（scale 范围 0.5–5），放大后单指拖动平移；WebView 页面级缩放被禁用（viewport `user-scalable=no` 与 `supportZoom=false`），其它界面元素不随之缩放。打开查看页时缩放与位移重置。
- **attachment-tag**：移除对应附件并更新 `messages` 参数。

**附件与文件**

- **plus-btn**：常驻在输入条右下的工具条开关，单击切换 `composer-strip` 显隐并在 `#i-plus` / `#i-close` 间切换图标；有内容或生成中时移到 `send-btn` 左侧，键盘弹出、展开输入区与设置页隐藏。
- **input-expand-btn**：文本达到 3 行时出现在输入区右上角；点击给 `composer` 加上 `expanded` 态，使其绝对定位覆盖整个主舞台（含顶栏），textarea 填满可用高度并可滚动，同时隐藏 `composer-strip` 与 `plus-btn`，按钮图标切换为折叠并只能再次点击收回。
- **attach** 的文件图片项：选文件后用 `FileReader.readAsDataURL` 读为 base64，经 `transport.importFile(name, data)` 导入；`BridgeTransport` 调 `window.Agent.importFile`，`HttpTransport` 以 `POST /api/import` 上传并携带文件名与 token；成功后在 `composer` 显示 `attachment-tag`。
- **file-read-btn**：以 `fs.read` 提交 `path`，把返回的 `content` 写入 `file-content`。
- **file-import-input**：导入本地文件到 workspace 根目录。

**语音转写**

- **input-textarea 长按**：按住超过 450ms 调 `recordPermission` 查权限，未授予时显示 toast 引导并调 `openAppSettings`；已授权则调 `startRecording` 原生录音，显示 `voice-overlay` 计时与「松开结束，上滑取消」。移动超过阈值取消长按、保持正常输入；未聚焦且文本超出输入框时不拦截 `touchstart`，可上下滑动查看而不聚焦、不录音。松开调 `stopRecording` 拿到 `audioPath`/`audioMime`/`durationMs`，输入条进入转写态显示「转写中…」并锁定编辑，依次调 `voice.create` 与 `voice.transcribe`，完成后恢复输入条并弹 `voice-transcript-modal`。无论发送或取消，录音都已落库并出现在语音转写页。
- **voice-transcript-modal**：`voice-transcript-input` 初始为修正文本，`voice-transcript-hint` 显示原始转录，失败时显示错误并露 `voice-transcript-retry-btn`。`voice-transcript-send-btn` 先调 `voice.update` 把框内文本写回修正文本，再关闭弹框并填入 `input-textarea` 触发发送；`voice-transcript-cancel-btn` 关闭弹框、不发消息，编辑不写回；`voice-transcript-retry-btn` 调 `voice.transcribe` 刷新弹框内容。
- **my-voice-menu-item**：「我的」页的语音转写入口，打开 `voice-page`，以 `voice.list` 拉取录音，按 `createdAt` 倒序逐条渲染时间、时长与文本预览，空结果显 `voice-empty`。
- **voice-item**：单条录音由 `voice-item-inner` 与右侧 `voice-delete-reveal` 组成，左滑露出 SVG 删除图标（`voice-reveal-btn`），吸附后点击弹 `confirm-modal` 二次确认（标题「删除录音」、含不可恢复警示），确认调 `voice.delete` 并刷新列表。左滑手势与灵感记忆一致（竖向滚动优先、点别处收起）；未露出时点条目打开 `voice-detail-page`，以 `voice.get` 回显原始转录（只读）、修正文本与时长，`status` 为 `error` 时露 `voice-retry-row`。
- **voice-play-btn**：调 `playAudio` 播放当前录音，再点调 `stopAudio` 停止；离开详情页时停止播放。
- **voice-save-btn**：调 `voice.update` 保存修正文本。
- **voice-retry-btn**：调 `voice.transcribe` 重新转写并回显。
- **voice-detail-export-btn / voice-export-all-btn**：调 `exportVoice`，参数为当前 id 的数组或空数组（全部）；`VoiceExporter` 把每条录音的音频、`raw.txt`、`corrected.txt`、`meta.json` 打成 zip，经 `CreateDocument` 让用户另存；取消不产生文件，完成提示已导出。
- **voice-detail-delete-btn**：以 `confirm-modal` 二次确认后调 `voice.delete`，音频文件一并删除，返回并刷新列表。
- **agent-picker**：已配对电脑存在 Kotlin 侧（`filesDir/remote/hosts.json`），启动时经 `remoteState()` 读入 `App.runtime.hosts`。底部上拉面板按入口显示三类内容：设备、智能体与电脑上的工作区。`sidebar-device-chip` 打开设备列表，列出「本机」与已配对电脑（各自显示电脑名），选中只更新 `App.browseDevice`、重拉该设备的 `session.list` 并订阅其 `session.subscribe` 列表变更，不影响当前聊天与 composer pending；`strip-device-chip` 打开同一设备列表，新对话下设为待发设备，已有会话下记入 `state.pendingDeviceSwitch`，发送下一条消息时按该设备开新会话；`strip-agent-btn` 打开智能体列表，待发设备与当前会话设备不同时直达该设备拉取 `agent.list`；`strip-workspace-btn` 打开工作区列表，选择按电脑记在 `localStorage`，新会话以 `session.create {workspace_id, name, profile_id}` 建立。设备面板末项「＋ 添加电脑」进入手动地址与扫码配对。会话归属电脑时，`core.js` 把 core 命令（`session.*`、`message.*`、`turn.*`、`interactions.*`、`chat.send`、`agent.list/get`、`workspace.list`、`control.catalog/describe`）经 `remoteCallOn` 发往该电脑，其余（设置、文件、笔记、记录、语音等）仍在本机。能力目录与智能体候选按当前会话或待发设备加载，一端独有的功能按 catalog 显隐，智能体候选按设备过滤：本机显示「自动选择」与「界面助手」及本机内置智能体，电脑只显示其 `agent.list` 的智能体；电脑对话下设置页的应用管家输入框隐藏，智能体卡片不可长按编辑；本机专属智能体（ideas、record 等）不可在电脑新建会话。电脑会话列表按其工作区分组；打开历史时只显示 `source` 为 `user` 的用户消息（电脑注入的提醒不显示），没有 `reply_id` 的工具调用归到该步最后一条回复。停止对电脑调 `chat.stop {payload:{session_id}}`，对本机调 `chat.stop {callId}`；工具确认在 catalog 有 `interactions.approve` 时用它作答，`approval-resolved` 到来时收起授权弹窗。
- **runtime-banner**：当前会话或待发设备的调用返回 `offline` 或 `host_changed` 时出现；该设备调用成功后收起。「重试」调 `remotePing`，「重新配对」进入 设置 › 连接 › 电脑。侧栏拉会话列表失败不走 banner，由 `sidebar-device-chip` 标「未连接」并提示。
- **footer-scan-btn** 与「扫码添加」：调 `remoteScan` 打开相机扫码（zxing），二维码为 `{v, url, host, code}`，随即 `remotePair(url, host, code)`；主机指纹不符报「身份已改变」，配对码过期报相应提示。「手动输入地址」(`remote-manual`) 显示 `remote-address` 输入框，填局域网 `IP:端口` 或跨网 L4 隧道入口 `host:port`，`remote-connect` 先 `remoteProbe` 读出主机指纹供核对，`remote-fp-ok` 确认后 `remotePair(url, 指纹, "")` 并等待电脑上允许（120 秒），`remote-fp-bad` 取消。「忘记」调 `remoteForget`：电脑在线时同时撤销本机授权。
- **cloud-subtab**：切换云盘子页；`cloud-storage` 用 `app.storage` 的 `list`／`read` 请求应用私有目录 `filesDir`（含 `providers/` 下的 `llm.json` 等配置、`permissions.json`、`workspaces/` 等），目录时读取 `entries`（name/isDirectory/size）渲染列表，文件时读取 `content` 并显示，超长内容按 `truncated` 标注；`cloud-up-btn` 返回上级目录；`cloud-import-btn` 走 `transport.importFile` 导入后刷新当前目录。设置 › ADB 项打开时由 `cloud.js` 的 `renderAdbSettings` 生成 `cloud-adb-status`、`cloud-adb-toggle` 与 `phone-access-list`，并调 `deviceLinkStatus` 读取 device-link 服务初始状态并渲染：监听中/已停止、是否已连接桌面、对端能力集。连接状态变化由 Kotlin 侧 `DeviceLinkTcpServer` 在握手完成、断开与启停监听时经 `H5UiBridge.emit` 推送到 H5 全局函数 `window.__deviceLinkStatusChanged`，页面据推送实时刷新，不用轮询；`cloud-adb-toggle` 调 `setDeviceLink(enabled)` 启动或停止监听，回调返回最新状态。监听开关下是 `cloud-adb-press-protected-toggle`「允许桌面按受保护的控件」（`setDeviceLinkPressProtected`，存 `DeviceLinkSettings.pressProtected`）：默认开（device-link 只在用户开启后监听手机本机回环、经 adb 才能连入，而 adb 本来就能点屏幕），本身受保护（只有用户能拨），停止监听不改它；开着时 device-link 的 `device.ui.tree` 给受保护节点也列出动作、`device.ui.act` 可以执行，界面助手始终不能；`data-ui-secret` 的内容照旧不可读，要屏幕锁确认的操作照旧要人确认。开发时的用法见仓库根的 `AGENTS.md` 与 `scripts/device-ui.py`。手机为被动 responder，不主动连接桌面。
- **dedicated-pick-btn**：调用 `window.Agent.pickStorageDir` 打开 SAF `ACTION_OPEN_DOCUMENT_TREE`，绑定后 URI 权限持久化；`cloud-dedicated` 用 `storage.access` 的 `status`／`list`／`read`／`import`（scope 为 `dedicated`）浏览、读取、导入；`dedicated-reset-btn` 调 `dedicated.reset` 解除绑定；`dedicated-up-btn` 返回上级目录。
- **cloud-device**：用 `storage.access` 的 `status`（scope 为 `managed`）取条目与当前项，`managed.activate` 设当前、`managed.remove` 移除；当前目录的浏览、读取、导入走 `list`／`read`／`import`（scope 为 `managed`），`device-up-btn` 返回上级目录。预置条目为 Download 本身。
- **device-add-btn**：打开 `device-picker`，用 `managed.browse`（path 为空时从外部存储根起）列出子目录，逐级进入后点 `device-picker-select-btn` 调 `managed.add` 把当前目录加入列表。
- **device-unlock**：未授予「所有文件访问权限」时进入设备目录页即常驻显示（非整页遮罩，目录列表仍可见）；`device-unlock-btn` 调 `window.Agent.openManageStorageSettings` 跳系统设置页，返回后重新检测授权，已授权则隐藏引导条。会话下拉未授权时不显示「新建会话」，只提示需先授权。
- **dir-entry-chat**：下拉该设备目录归属的会话表（`session.list` 按 `workspacePath` 过滤）；点会话打开历史，`dir-session-new` 新建会话，首次发送时以 `session.create {workspace_path}` 建会话并绑定 workspace。`chat-workspace` 回显目录名，绑定目录被移除时标记失效并提示重新绑定。
- 工具审批弹层：默认全部工具不弹，仅 `fs_delete` 与 `ideas_delete` 逐次弹，展示人类可读操作清单与不可恢复警示，再附工具名与参数明细。

**设置与服务**

- **功能（features）**：设置 › 应用 › 功能（`features.js`，Kotlin `config/Features.kt`）：用户可关掉的功能，每项一个开关（`feature-<名>`，带 `data-ui-protected`）：`people`（人与群：身份、联系人、群组、中继、交流与通知；关掉后侧栏无「智能体 | 人与群」切换、「我的」页无交流、联系人、群组，设置无「社交」与底边栏通知按钮，停止中继实时连接与后台取件）、`remote`（电脑，英文 Remote：关掉后侧栏与 composer strip 均无设备 chip、设置无「电脑」，对话限定在本机）、`ssh`（设置无 SSH，智能体页无 SSH 智能体）、`files`（设置无「文件」）、`adb`（设置无 ADB，停止 device-link 监听）、`serving`（设置无「对外服务」，停止服务）。关掉只是隐藏并停止，数据与设置都在。页面元素以 `data-feature="<名>"` 标记，`body.feature-off-<名>` 把它们 `display:none`，所以也不出现在 device-ui 树里，`screen actions` 也不列它们的 `nav:`。从未设过的功能默认看是否已在用（配对过电脑、有身份、配了 SSH、device-link 已开、对外服务已开；文件默认开），第一次读到即存下。
- **settings-row**：点击渲染 `settings-item-page`，`settings-item-title` 取该项名称，`settings-item-body` 承载该项控件；顶栏左角由 `fold-btn` 变为 `back-btn`。
- **theme-option**：背景项三选一，写入 localStorage 的 `theme` 并切换 `data-theme`；「跟随系统」按 `prefers-color-scheme` 解析，系统主题变化时自动跟随。
- **toast**：初始化时以 `session.list` 探测服务，失败弹出「等待服务…」；其它操作的结果与错误（「错误: …」）都以 toast 弹出，新的替换旧的。
- **provider 设置项**：进入时以 `config.providers.get`（分别传 `type=llm/asr/t9n`）取三类数组填入 `state.providerDraft`，并以 `config.providers.presets`（按 type）取内置供应商预设填入 `state.providerPresets`；后端不再预填任何 provider，空配置显示引导空态卡。在 `settings-item-body` 内渲染子页切换栏与四个子页容器（id 为 `provider-subpage-<type>`），三个配置子页顶部为副标题行（对话模型/语音识别/翻译）与右侧「高级 JSON」文字链，TTS 占位子页顶部只有副标题。`switchProviderSub` 按 `state.providerSub` 切换子页显隐与标签高亮，切换不重新拉取、不丢失未保存的 draft。无 provider 时显示带类别图标的引导空态卡（文案如「还没有语音识别供应商」+「添加供应商」按钮）；有 provider 时显示卡片列表并在下方留「添加供应商」按钮。点「添加供应商」展开该类预设选择列表（`provider-chooser`），点选后带出 name/base_url/model（LLM 生成一个启用的默认模型）加入 draft，`api_key` 留空待填。provider 卡片标题行为供应商显示名 + 状态徽章（`已配置`/`待填 Key`，按 api_key 是否非空）+ 删除按钮；信息区用接口/模型小标签行展示；底部独立 API Key 区用 password 输入框填写，右侧四个 SVG 图标按钮：编辑（聚焦并全选）、显示（`i-eye`↔`i-eye-off` 切换明文/密文）、粘贴（经 Bridge `getClipboard` 读剪贴板，读到后弹确认「确定使用剪贴板信息覆盖密钥？」、点「覆盖」才填入）、复制（写入剪贴板）；标签仅为「API Key」。name/base_url/model 的完整编辑走「高级 JSON」文字链。底部「保存配置」栏以 `position:sticky` 吸底，以三次 `config.providers.upsert`（各带 `type` 与 `payload`）提交三类数组（过滤掉名称为空的条目），成功后重新拉取并重绘表单。T9N 子页仅配置占位，未接入翻译调用。TTS 子页为静态占位，显示「语音合成暂未接入」空态，不读取或保存配置、不显示添加供应商与「高级 JSON」，切换该标签时吸底保存栏隐藏；高级 JSON 面板的类别下拉不包含 TTS。
- **settings-panel**：从当前 provider 子页的「高级：编辑当前 JSON」进入，类别由当前子页决定（写入 `provider-type-select`）并把该类 draft 数组填入 `providers-input`；切换下拉时 `fillProviderJson` 刷新内容。`save-config-btn` 解析 JSON 数组并以 `config.providers.upsert`（带当前 `type`）提交，格式错误时在 `status-row` 提示，返回后重绘表单。
- **serving-enabled**：本地模式显示。以 `window.Agent.servingConfig()` 回显开关、地址与令牌；勾选后调 `window.Agent.setServing(true, callbackId)`，运行时开启 HttpAdapter 与前台 Service；取消则停止服务。HTTP 模式下整行隐藏。
- **permission-modal**：收到 `approval-request` 帧时记录 `id`，把「工具 <name> 请求执行，参数 <arguments>」写入 `permission-text` 并显示弹层；`perm-allow-btn` 与 `perm-deny-btn` 以 `control.confirm` 提交 `confirmationId` 与 `approved`，随后关闭弹层。
- **overlay** 空白处点击与弹层关闭按钮：关闭当前弹层。

## 5. 布局关系

主题把 `windowOptOutEdgeToEdgeEnforcement` 设为 `true`，应用窗口不延伸到系统状态栏背后，WebView 从状态栏下方开始绘制。`statusbar-spacer` 仍保留 `env(safe-area-inset-top)` 上内边距作为兜底。`app-shell` 横向铺满视口，左栏为 `sidebar`，右栏为 `main-stage`；`main-stage` 纵向铺满，`page-stack` 占据 `statusbar-spacer` 与 `bottom-nav` 之间的全部高度。

五个标签页占满 `page-stack`，内部各自滚动。下钻页 `chat-page`、`ideas-page`、`ideas-editor-page`、`records-page`、`record-editor-page`、`voice-page`、`voice-detail-page`、`settings-page`、`settings-item-page`、`call-page`、`create-agent-page` 覆盖整个 `main-stage` 并隐藏 `bottom-nav`。`bottom-nav` 固定在视口底部，高度含 `env(safe-area-inset-bottom)`，五个标签等分宽度。

`chat-page` 纵向为固定顶栏、可滚动消息区、固定技能栏与输入区。`message-list` 内部滚动并在新消息后滚到底部；`skill-bar` 为工作站与项目两个入口，`workstation-menu` 从工作站按钮上方展开；`composer` 始终贴在 `chat-page` 底部，输入时随键盘上移。`welcome-state` 仅在无消息时显示，首条消息发送后移除。`ideas-page` 纵向为固定顶栏与可滚动的笔记列表，列表项默认展开完整描述。`ideas-editor-page` 纵向为固定顶栏与可滚动的表单区，标题、内容输入与保存按钮依次排列。`records-page` 纵向为固定顶栏与可滚动的记录列表，列表项默认展开记录时刻与事件正文。`record-editor-page` 纵向为固定顶栏与可滚动的表单区，只读时刻、事件输入与保存按钮依次排列。`voice-page` 纵向为固定顶栏与可滚动的录音列表，`voice-detail-page` 纵向为固定顶栏与可滚动的播放/文本/操作区。`voice-transcript-modal` 浮在聊天页之上，含可编辑文本与取消/重试/发送按钮。`settings-item-page` 顶栏左角为 `back-btn`，内容区承载该项控件。provider 设置项的内容区纵向为固定子页切换栏、可滚动的当前子页内容与固定底部保存按钮；四个子页同级，用 `hidden` 控制显隐，切换栏样式与云盘 `cloud-subtabs` 一致；TTS 占位子页显示时底部保存按钮隐藏。

`sidebar` 默认宽度为零并隐藏，顶栏 `fold-btn` 打开或主视图右滑后占据视口左侧，宽度取视口的 80% 与 320px 的较小值；`main-stage` 同步向右平移同样的距离，仅露出一条窄边，`edge-toggle-btn` 固定在该露出边上。`sidebar-scrim` 覆盖主舞台，层级高于页面内容且低于 `edge-toggle-btn`，使主视图元素不可点击；点击蒙版、露出边上的按钮或在侧栏上左滑均收起侧栏、主舞台复位。侧栏打开时主视图不被覆盖而是被推到一侧；手势拖动期间 `#sidebar` 与 `#main-stage` 取消 transition 以跟手，松手后恢复 .2s 动画吸附到开或合的终态。`overlay` 覆盖 `main-stage`，层级高于主舞台；`mermaid-viewer` 覆盖整个视口、层级高于 `overlay`；`permission-modal` 覆盖整个视口且层级最高。

用户消息右对齐蓝底气泡、纯文本；助手消息占满内容宽度、左对齐且不加气泡，按 GFM Markdown 渲染：`marked` 解析、`DOMPurify` 净化，支持表格、代码块、`mermaid` 代码块与 `svg` 代码块（后者经 DOMPurify 净化后直接渲染为 SVG，保留 SMIL 与 CSS 动画，插入可见容器后重置 SMIL 时间线以确保启动；禁止脚本与 foreignObject，并移除针对 href/on* 属性的动画）；两类图表块均带工具栏，可切换源码/图像、复制源码、放大到 `mermaid-viewer` 全屏查看；流式期间只周期性重绘文本，生成完成后再渲染图表，库缺失时降级为纯文本。系统提示、工具结果、工具调用与 `reasoning-block` 均用 `<details>` 呈现，点击摘要切换展开，展开状态写入对应消息或工具调用并在流式重绘间保持；流式重绘时仅在消息列表处于底部附近才自动跟随到底部，否则保持当前滚动位置。`reasoning-block` 展开后内容右下角显示向上箭头形收起按钮，点击即折叠。当前最后一条助手消息生成中且该块折叠时，摘要显示旋转图标与「思考中…」，生成结束后恢复普通摘要。`assistant-actions` 全部用 SVG 图标按钮，以 `title` 标注功能，轮次完成后才渲染。笔记条目的内层用 `transform` 跟随左滑平移，右侧删除动作层以危险色铺底；旋转图标由 `@keyframes spin` 驱动。主要可点击元素的最小触控高度不低于 44px；入口栏的 `entry-btn`、输入区操作按钮与工具条条目为 36px 紧凑样式。

## 6. 元素样式

主题由 `data-theme` 决定，默认「跟随系统」按 `prefers-color-scheme` 解析为浅色或深色，选择持久化到 localStorage。浅色主题以黑白为主、蓝色为强调：背景 `#ffffff`，面板 `#f5f6f7`，边框 `#e8eaed`，主文字 `#1f2329`，次文字 `#8f959e`，强调色 `#3b6ff2`，用户气泡 `#eaf1ff`。深色主题：背景 `#101418`，面板 `#181e25`，边框 `#2a323c`，主文字 `#e6ebf0`，次文字 `#8b98a6`，强调色 `#4a86ff`，用户气泡 `#1d2733`。就绪状态色浅色 `#34b37e`、深色 `#5ad18a`。字体使用系统无衬线字体，正文 16px、辅助文字 12px。

`chat-list-topbar`、`chat-topbar`、`page-topbar` 与 `composer` 用背景色并加细分隔线；`bottom-nav` 用面板色背景，选中项图标与文字为强调色，未选中为次文字色。`conversation-item` 用通栏按钮配底部分隔线；`message.user` 用蓝底圆角块右对齐，`message.assistant` 为左对齐纯文本；`entry-btn` 与 `suggestion-chip` 用描边胶囊；`textarea.field` 与 `input.field` 统一边框、圆角与内边距。所有图标用内联 SVG symbol，经 `currentColor` 继承控件文字色，不使用 emoji 字符。`input-wrap` 相对定位，`input-textarea` 单行高 44px、高度随内容增长至 120px（展开态填满编辑层），超出时可上下滑动查看，右侧 `plus-btn` 与 `send-btn` 为 36px 圆形实底、`input-expand-btn` 同为 36px 位于右上角；`composer.expanded` 绝对定位覆盖主舞台并置于浮层之下。`input-wrap.transcribing` 用 `--accent` 边框与呼吸动画，`input-voice-status` 绝对定位覆盖输入条，`input-textarea` 以 `visibility: hidden` 保留高度并设为只读，右侧按钮隐藏。`composer-strip` 默认收起，单行横向滚动并隐藏滚动条，条目为 36px 高的圆角胶囊，按钮 `touch-action: pan-x`。`hidden` 类以 `display: none` 隐藏元素。

## 7. 文件构成与调用约束

自有静态资源为三个：`web/index.html` 声明布局树节点与样式/脚本引用，`web/styles.css` 实现样式，`web/js/*.js` 是按功能拆分的脚本（见下）。第三方库放在 `web/vendor/`（marked、DOMPurify、mermaid），由 `scripts/fetch-vendor.sh` 下载并加入 `.gitignore`，不占仓库空间；HttpAdapter 提供只读的 `/vendor/<file>` 与 `/js/<file>.js` 路由（限定单文件名、拒绝 `..` 与子路径），使 HTTP 宿主也能加载。`file://` 宿主与 HTTP 宿主均用相对路径引用，换机或首次构建前先执行下载脚本。

脚本拆分：`web/js/` 下十三个普通脚本按顺序加载（不用 ES module：页面经 `file://` 加载），各自包在一个闭包里，共享命名空间 `window.App`：

| 文件 | 内容 |
| --- | --- |
| `i18n.js` | 界面语言：`App.t()`、英文词典、启动时翻译静态页面；最先加载 |
| `core.js` | 共享状态 `state`、Transport、`call()`、格式化与确认框等小工具 |
| `nav.js` | 页面与侧栏切换、弹层、返回键、界面状态持久化与恢复 |
| `render.js` | 消息渲染（markdown / mermaid / svg）、回合状态行、token 用量弹窗 |
| `sessions.js` | 会话列表、打开与新建会话、会话操作 |
| `composer.js` | 共用输入框：@ 指定、智能体标签、侧页发送、语音输入与转写 |
| `chat.js` | `send()` 与流事件处理、`stop()`、重新生成 |
| `agents.js` | 智能体网格、编辑页、路由页 |
| `records.js` | 灵感记忆、日常记录、语音转写页 |
| `todos.js` | 待办列表与编辑页 |
| `assistant.js` | 界面助手：指令面板、录音；启动时读取应用设置（`loadAppSettings`） |
| `settings.js` | 设置页、Provider、对外服务 |
| `cloud.js` | 文件页：应用内存储、专用目录、设备目录与目录会话；设置 › ADB 项 |
| `main.js` | 事件绑定与启动（`init()`），最后加载 |

约定：一个文件要用的别的文件的函数写作 `App.name()`（调用时才取值，所以加载顺序只影响加载时就执行的代码）；`core.js` 的导出在各文件开头用 `var x = App.x` 取一次别名。会被重新赋值的共享变量（`config`、`transport`、`themeSetting`、`chatSettings`、`appSettingsReady`）只存在 `App` 上，一律写 `App.x`。每个文件末尾用 `App.name = name` 导出别处用到的名字。

调用层次（函数现分布在上述文件中）：`call()` 统一发起请求并把事件分给帧处理；`createBridgeTransport()` 与 `createHttpTransport()` 实现可替换的 `Transport`；`window.__agentEmit()` 按 `callId` 把 Kotlin 回调路由回 Promise；`showTab()` 切换一级标签与下钻页，`toggleSidebar()` 控制侧栏推拉与主舞台位移，`openSettingsPage()` 与 `openSettingsItem()` 处理设置页与设置项子页及其顶栏切换；`loadSessions()` 与 `openSession()` 处理会话列表与历史消息；`newIdeasSession()` 创建灵感记忆会话，`openIdeasPage()` / `loadIdeas()` / `renderNotes()` 处理灵感记忆列表与删除，`openNoteEditor()` / `saveNote()` 处理笔记新建与编辑；`nativeCall()` 封装原生 Bridge 方法，`bindVoiceLongPress()` / `beginVoiceRecording()` / `finishVoiceRecording()` 处理长按录音与转写，`openTranscriptModal()` / `sendTranscript()` / `retryTranscript()` 处理转写弹框，`openVoicePage()` / `openVoiceDetail()` / `saveVoiceDetail()` / `toggleVoicePlay()` / `exportVoiceRecords()` / `deleteVoiceDetail()` 处理录音记录管理与导出；`persistUI()` 与 `restoreUI()` 处理页面、会话与草稿的持久化恢复；`send()` 与 `stop()` 处理对话流；`showPermission()` 与 `answerPermission()` 处理工具确认；`openSettings()` 与 `openFiles()` 处理面板；初始化段选择 Transport、绑定事件、渲染空态并做 `session.list` 探测。共享状态只有当前标签、当前下钻页、当前会话 ID、会话类型、正在编辑的笔记 ID、消息数组、忙碌标记与待确认 ID。

## 8. 验收清单

- 底部五个标签齐全，点击能互斥切换；下钻页隐藏底部导航，返回后恢复。
- 顶栏完整可见，不与系统状态栏重叠；顶栏最左为折叠按钮，不显示「内容由 AI 生成」副标题。
- 会话标题下拉菜单含重命名、复制、归档、删除，重命名可保存并同步标题与列表，删除项为红色警示；设置页含开发路线图与通话入口。
- 顶栏菜单与长按菜单的重命名都能弹层、预填与保存，空标题不保存，重命名不改变列表排序。
- 主会话列表左滑露出删除图标并吸附，点别处收起；删除弹二次确认；竖向滚动与长按操作表不受影响。侧栏内的会话列表左滑只回主视图，不露出删除图标，点击会话与长按操作表仍可用。
- 点击折叠按钮打开侧栏，主视图被推到右侧只露出一条边并覆盖蒙版，蒙版下的主视图元素不可点击；点击蒙版或露出边上的折叠按钮可收起侧栏并复位主视图。
- 主视图任意位置右滑打开侧栏，侧栏显示时左滑回主视图；侧栏与主视图在手指拖动时实时跟手，松手位移达标吸附、不足回弹；竖向滑动只滚动列表不触发侧栏；输入框内与浮层显示时手势不生效。
- 系统返回键从下钻页逐层回退：笔记编辑回灵感记忆、记录编辑回日常记录、待办编辑回待办、录音详情回语音转写、设置项回设置、其余下钻页回来源标签页；从聊天页顶栏数据按钮进入的灵感记忆、日常记录、待办与设备目录页返回原会话聊天页；浮层打开时先关浮层，侧栏打开时先收侧栏；在根页面按返回退出应用。
- 侧栏的「主页」按钮可从任意下钻页回到对话会话列表；「灵感记忆」按钮可直接新建灵感记忆会话，「日常记录」按钮可直接新建日常记录会话。
- 侧栏底边栏最右的设置按钮打开设置页，侧栏同时收起；点击侧栏头像或昵称进入「我的」标签页。
- 五个标签页顶栏的折叠按钮均可打开侧栏，蒙版与露出边上的按钮均可收起。
- 点击设置项渲染该项子页，顶栏左角由折叠按钮变为返回按钮，右角三个点下拉出风险操作菜单；返回后顶栏左角恢复折叠按钮。
- 连接状态从「连接中…」变为「就绪」。
- 会话列表能列出会话，点击后进入聊天页并恢复历史消息。
- 新会话显示空态与推荐问题，点击推荐问题可直接发送。
- 输入区上方入口栏含工作站（电脑图标）与项目（文件夹图标）；工作站可切换移动端/云端并高亮当前项，项目上拉列表并含创建新项目。
- 输入框常态右侧只有工具条开关；输入内容后开关移到右下角发送按钮左侧；输入框高度随内容增长至上限；回车只换行不发送，发送仅通过发送按钮；短按输入框保持正常文本输入，长按超过阈值触发录音。
- 工具条默认收起，单击工具条开关展开并切换图标，展开后点深度思考默认高亮启用、可点击切换，切换会话后重置回启用；点智能搜索检查联网 provider 后启用并高亮。
- 深度思考默认启用产生 `reasoning` 事件（思考块）；关闭时不产生思维链。
- 展开思考块后内容右下角出现收起按钮，点击即折叠且流式重绘不再自动展开；点击横栏摘要仍可再次展开。
- 一个 turn 内多步工具调用时，各步消息连续排列、不渲染分隔线或步次标签；操作行在轮次完成后才出现在最后一条助手消息，生成中该位置为空。工具调用块默认折叠，并以颜色区分 wait（灰）/on（高亮）/over（常规）：模型一次返回全部调用时先全部置 wait，随后逐个 on→over，其余保持 wait。
- 发送一条消息后出现用户与助手两条消息，助手消息随 `token` 增量增长并出现回复操作行。
- 助手回复中的 Markdown 表格、mermaid 图与 svg 代码块正确渲染；图表块可切换源码/图像、复制源码、放大全屏查看并旋转 0/90/180/270；查看页双指只缩放图表、不缩放其它界面元素；第三方库缺失时降级为纯文本。
- 生成中显示「停止生成」，点击后保留已生成内容；折叠的深度思考摘要显示转圈与「思考中…」，结束后恢复「深度思考」，展开时不显示进行中提示。
- 灵感记忆条目的编辑与删除均为 SVG 图标、位置上移不蹭内容；左滑时删除图标跟手滑出并吸附，点别处收起，竖向滚动不受影响。
- 侧边栏能列出会话，点击后载入对应会话并自动收起。
- 附件菜单能导入本地文件并在输入框显示文件名标签；文件面板能读取 workspace 文件内容。
- 云盘「应用内存储」能浏览应用私有目录 `filesDir`（含 `providers/` 下的 `llm.json` 等配置）与文件并导入；「专用目录」经 SAF 绑定目录后可浏览文件并导入；「设备目录」预置 Download、可添加/切换/移除多个目录，经「所有文件访问权限」用 File API 浏览与导入，未授权时常驻显示授权引导条、不提供新建会话，绑定会话无法进入。
- provider 设置项内以 LLM/ASR/T9N/TTS 四个标签切换子页，前三类各显示对应 provider 配置，TTS 为静态占位页，样式与交互仿云盘子页切换栏；切换不丢失未保存改动。
- 聊天页顶栏的数据按钮在灵感记忆会话显示灯泡图标并打开灵感记忆页，在日常记录会话显示记录图标并打开日常记录页，在待办会话显示勾选图标并打开待办页，在绑定设备目录的会话显示文件夹图标并跳到云盘设备目录，普通对话不显示；从这四个数据页返回都回到进入前的会话聊天页，而不是标签页列表。
- 首次进入无任何 provider 时显示带图标的引导空态卡，不预填模板；点「添加供应商」展开内置供应商列表，选一个后自动带出接口与默认模型，用户只填 API Key（屏蔽显示、可切「显示」），保存后生效。
- 每个子页顶部为简短副标题与「高级 JSON」文字链，卡片按标题（供应商名 + 已配置/待填 Key 徽章 + 删除）、接口/模型小标签、独立 API Key 区分组展示；「保存配置」栏吸底，内容滚动时始终可见。
- 各子页可增删条目、编辑字段（LLM 含模型启用开关，ASR 含 model 与可选 language，T9N 含 model），底部统一保存三类，保存后重开仍回显；每个子页的高级 JSON 入口按当前类别读写。
- 高级 JSON 入口能按类别（llm/asr/t9n）读回并保存对应 provider 数组；格式错误时提示。
- TTS 标签下只显示「语音合成暂未接入」占位文案，没有添加供应商与高级 JSON 入口，底部保存栏隐藏，不发 provider 配置请求。
- 配置 ASR provider（如硅基流动 `FunAudioLLM/SenseVoiceSmall`）后长按转写可用，未配置 language 时请求不带该字段。
- 背景设置提供跟随系统、浅色模式、深色模式三选一，默认跟随系统；选择后即时生效并在重启后保留。
- 设置面板能开启对外服务并回显地址与令牌，开启后另一终端经 HTTP/SSE 完成一次对话；无令牌请求被拒绝。
- 工具调用弹层出现时，允许与拒绝都能让流程继续；`ideas.delete`、`record.delete` 与 `todo.delete` 也逐次弹审批。
- 灵感记忆会话中，agent 能新增与更新笔记，标题为 1–3 个小写英文单词以 `-` 连接；「我的 → 灵感记忆」按修改时间倒序逐条展开标题、描述与时间。
- 灵感记忆页可新建笔记、点条目「编辑」回显后修改并保存、点「删除」二次确认后移除；手动标题只提示不拦截；无笔记时显示空态，描述含 HTML 标签时以纯文本显示。
- 历史中的灵感记忆会话重开后仍持有笔记工具，可续写或整理笔记。
- 日常记录会话中，agent 把用户说的话记为一条记录；「我的 → 日常记录」按记录时刻倒序逐条显示 `yyyy-MM-dd HH:mm` 与事件正文，正文含 HTML 标签时以纯文本显示。
- 要求 agent 修改或删除某条记录时，它先列出记录找到 id，更新后正文变化而时刻与排序位置不变，删除时弹审批 challenge 且确认后记录移除。
- 日常记录页可新建、编辑、删除记录；删除弹二次确认，确认后刷新、取消不变；时刻只读、正文为空不保存；无记录时显示空态。
- 历史中的日常记录会话重开后仍持有记录工具，可继续新增、修改或删除记录。
- 待办会话中，agent 把用户想做、打算做或要完成的事记为一条待办；「我的 → 待办」按未完成在前、各自按创建时刻倒序逐条展示，正文含 HTML 标签时以纯文本显示。
- 说「做完了」或要求改正文时，agent 先 `todo_list` 找到 id 再 `todo_update` 改 `done` 或 `text`；完成后条目仍在列表中并带完成标记，正文与创建时刻不变；删除时弹审批 challenge 且确认后移除。
- 待办页可新建、编辑、勾选切换与删除；删除弹二次确认，确认后刷新、取消不变；创建时刻只读、正文为空不保存；无待办时显示空态。
- 历史中的待办会话重开后仍持有待办工具，可继续新增、勾选、修改或删除待办。
- 重开应用回到上次的标签、下钻页与会话，草稿保留；发送或新建会话后草稿清空；状态损坏时回退到对话标签。
- 聊天页「+」新开会话继承 agent、目录、模型与开关；侧栏与列表「+」开干净的对话会话。
- 智能体页展示 workspace-agent、ideas-agent 与 record-agent 三张卡片，含图标、名称、简介与能力标签；点击 record-agent 新建日常记录会话，另两张点击只提示未开放；搜索、创建与分类控件保持占位行为。
- 侧栏快捷按钮分三行：主页独占一行；灵感记忆、日常记录、语音转写共占一行；新对话、临时对话、搜索共占一行。
- 对话列表与侧栏会话列表按 agent 分成 workspace-agent、对话、灵感记忆、日常记录四组，组标题可见、空组不显示；组间与组内均按最后对话时间从近到远排序，最近有对话的组排最前；点击各组会话打开对应身份的聊天页。
- 聊天页长按输入框录音，松开后转写并弹框：转写中输入条显示「转写中…」并锁定编辑，工具条保持原有显隐，结束后恢复原草稿；弹框编辑后发送写回修正文本并发出消息，取消不发消息且不写回；短按保持正常输入，移动超阈值不触发录音。未授予麦克风权限时长按以 toast 显示引导并可跳应用设置。无论发送或取消都生成一条录音记录。
- 语音转写页按时间倒序列出录音，显示时长与文本预览，无记录时为空态且「导出全部」禁用；本页无录音入口。
- 录音条目左滑露出 SVG 删除图标并吸附，点别处收起、竖向滚动不受影响；点删除弹二次确认，确认后音频与文本一并移除并刷新列表。
- 「我的」页菜单点击「语音转写」打开语音转写页。
- 系统返回键：先关闭弹层、菜单与侧栏；否则回到上一个页面（`nav.js` 的返回历史，像浏览器一样，最多 50 步；页内返回箭头或保存后回到上一页会弹出历史而不是再压入）；历史为空时回到新对话主页；在主页时弹出「再按一次退出」，2 秒内再按才关闭应用。
- 打开应用时页面先隐藏（`body.booting`），恢复到上次所在页面（含上次打开的会话）后再显示，不会先闪一下新对话主页。
- 侧栏只有搜索框、按智能体分组的会话列表与底边栏；「我的」页只有头像昵称与功能列表；设置页只列出已接入的设置项。
- 录音详情页可播放/停止音频，原始转录只读、修正文本可编辑保存，失败时显示「重新转写」；删除弹二次确认并一并清除音频文件。
- 单条与全部导出都打成 zip 并经系统另存：包内每条录音一个子目录，含原始音频、`raw.txt`、`corrected.txt` 与 `meta.json`；取消另存不产生文件。
- 默认启动无前台通知、无监听端口；退出应用后无残留服务。

界面语言：默认英文，可在 设置 › Language 切换为中文（后端设置 `ui.language`，页面另存 `localStorage` 以便启动时立即生效；切换后重新加载页面）。文案仍以中文写在代码与 HTML 里，中文原文就是词典的键：脚本里显示给用户的中文一律写成 `App.t("中文")`，静态 HTML 不加标记，由 `i18n.js` 在启动时整页翻译文本与 `placeholder`/`aria-label`/`title`。拼接的句子按片段各自翻译（`App.t("确定删除「") + name + App.t("」吗？…")`）。后端也跟随 `ui.language` 说话（见 architecture.md「语言」），内置智能体名称与描述直接按语言返回；显示处仍经 `App.t()`，为的是旧版保存的中文副本；用户自建的不在词典里，原样显示。与后端文本或 HTML 键比较的字符串不翻译（chat.js 识别「设备目录已移除」时两种语言都匹配）。`I18nTest` 检查每条中文都有英文、脚本里没有漏包 `App.t` 的中文。

## CodeBuddy 远端服务（Settings › CodeBuddy）

- 设置页「连接」区有 `data-item="codebuddy"` 行，点击进入独立的 `codebuddy-page`（标题 CodeBuddy，返回按钮 `codebuddy-back-btn` 调 `App.codebuddyBack` 并断开订阅），页面主体 `#codebuddy-body` 由 `js/codebuddy.js` 渲染。
- 本功能只在 Android 应用内可用（`window.Agent.codebuddyState` 存在时）：尚未连接时展示 `codebuddy-url`、`codebuddy-token` 与 `codebuddy-connect`，调用 `Agent.codebuddyConnect(url, token)`，通过 `/api/auth` 读取并固定在首次连接时看到的服务器证书公钥指纹，再用 token 调 `/api/status` 验证；成功后 token 经 Android Keystore 加密保存，配置在私有 SharedPreferences `codebuddy`。地址只接受 HTTPS；之后证书指纹变化直接报错要求重连。
- 已连接时顶部展示服务地址、证书指纹缩写、`codebuddy-refresh`（刷新）与 `codebuddy-forget`（忘记，清除配置并断开订阅）；状态行 `cb-status-line` 显示 CodeBuddy CLI 版本、登录态、实例数与 SSE 连接状态。签到行 `cb-checkin-text` 显示今日是否已签、连签天数、积分，`cb-checkin-btn` 调 `POST /api/checkin`。
- 签到行 `cb-checkin-text` 同时展示账户剩余积分（`GET /api/quota`，含套餐名）、连签天数与今日是否已签；`cb-checkin-btn` 调 `POST /api/checkin` 后刷新两者。
- 管理页只有两个页签 `codebuddy-tab-instances` / `codebuddy-tab-reports`，不再提供直接对话（与 CodeBuddy 实例的对话统一走主聊天的 CodeBuddy runtime 设备）：
  - 实例：`#cb-instance-list` 列出实例与删除按钮（`DELETE /instances/:workspace_id/:instance`）；`cb-ws-id` / `cb-ws-path` / `cb-ws-name` + `codebuddy-ws-add` 调 `POST /instances`。
  - 报告：`cb-reports-refresh` 与列表 `#cb-reports-list` 来自 `GET /api/reports?limit=100`；SSE `report` 帧会刷新该列表。
- 连接后页面通过 `Agent.codebuddySubscribe(since)` 订阅 `/assignments/subscribe` SSE（原生线程、断线 2 秒重连、`report.seq` 作为 next since），忘记连接时 `codebuddyUnsubscribe`；服务端 token 与证书固定只留在原生侧，页面拿不到 token。`chat` 帧只服务主聊天的 CodeBuddy 设备会话（适配层按事件流 `seq` 去重并在重连时按 `since` 补拉）。
- 会话列表与 strip：CodeBuddy 会话的实例 cwd 不当作手机绑定的设备目录，`strip-agent-btn` 显示所选实例名（如 kb-answer），不显示「Files」，`strip-folder-status` 不出现。
- 管理页布局：`codebuddy-body` 可竖向滚动；顶部服务卡片显示名称与在线/离线徽标、地址、证书指纹缩写、刷新/忘记按钮，下面一行状态 chips（CLI 版本、登录态、实例数、SSE 实时状态）与签到/积分行；页签为分段控件（实例 / 报告），全局 `composer` 在页面底部可用（询问应用管家或界面助手）。实例页签为实例卡片（名称、工作区、ID、删除）与新建实例表单卡片；报告页签为状态徽标、编号、时间与摘要组成的卡片列表。未连接时为居中的连接表单卡片。
- 页面状态持久化：`localStorage` 的 `ui.codebuddy` 只记录当前管理页签（实例 / 报告）；离开再回来或重开应用恢复原页签，旧值或无效值回退到实例页签。
- 原生落点：`config/CodebuddySettings.kt`（配置与 Keystore 加密 token）、`remote/CodebuddyClient.kt`（证书固定 HTTPS 客户端、SSE 订阅）、`bridge/AgentBridge.kt` 的 `codebuddyState` / `codebuddyConnect` / `codebuddyForget` / `codebuddyRequest` / `codebuddySubscribe` / `codebuddyUnsubscribe`。
- 设备目标：`sidebar-device-chip` 与 `strip-device-chip` 的设备面板在已配置 CodeBuddy 服务时多出单个 `runtime-option[data-ui-key=codebuddy]`（名 `CodeBuddy`，图标 `#i-cloud`，目标值 `__codebuddy__` / `App.CODEBUDDY_DEVICE`）。选中后该目标是普通 runtime：`App.runtime.current` 指向它，会话列表、新会话、trajectory、chat.send、chat.stop、session.delete 经 `App.call`/`App.callOnDevice` 进入 `App.codebuddyCall` 适配层（core.js `invoke` 分流），映射到 `codebuddy-service` 的 `/sessions`、`/sessions/:id/events`、`/sessions/:id/events/:seq/payload`、`/sessions/:id/prompt`、`/sessions/:id/cancel`、`/sessions/:id?forget=1`；agent/workspace/route 等命令由适配层的精简 `control.catalog` 隐藏。
- composer strip：CodeBuddy 设备不显示 `strip-workspace-btn`（CodeBuddy 实例自带工作区），`strip-device-chip` 图标为 `#i-cloud`、文字 `CodeBuddy`。
- Agent chip：设备为 CodeBuddy 时，`agent.list` 由适配层返回 CodeBuddy 的各个实例（id `cb:<workspace_id>:<instance>`，名称取实例名，图标 `#i-cloud`），所以 agent chip 列出的是 `kb-answer`、`work #1`、`server-audit`、`codebuddy-manager` 等实例；选中实例后新会话的 `session.create` 带该实例的 `profile_id`，会话行的 `profile_id` 也映射回该实例，打开历史会话时 agent chip 显示对应实例。`deviceAgentOf` 未记住实例时由 `ensureDeviceAgent` 落到第一个实例；`chat.send` 里切设备回退也取第一个实例。
- 会话就地展开：侧栏里该实例的 CodeBuddy 会话与普通会话同样点击进入主聊天页（`openSession` → `session.trajectory` 调 `GET /sessions/:id/events`，按事件重建回合：`user` 开轮、`text`/`reasoning` 归并、工具调用按 `toolCallId` 合并、`turn_end` 收尾，渲染形状与实时一致），发送走 `chat.send` 适配层，SSE `chat`/`chat_end` 帧映射为 delta/reasoning/tool_call/tool_result/turn-end 事件；`chat.stop` 映射 `/sessions/:id/cancel`；`session.delete` 用 `?forget=1` 删除历史。历史里的工具调用行默认显示预览（名称、状态、参数/结果前缀），点开时才经原生桥调 `GET /sessions/:id/events/:seq/payload` 取输入/结果正文，实时工具调用同样可展开；一轮输出按工具调用边界切分为多条 assistant 消息，每条为「一段文本（含推理）+ 紧随其后的工具调用」，实时与回看同一分段规则，保证工具与文本的先后顺序不乱；断线重连按最后事件 `seq` 以 `since=<seq>` 补齐缺失事件。会话 id 在适配层由字符串 `chat-…` 稳定哈希为数字以复用现有会话状态；侧栏分组标题取会话所属实例名（`agentTitle`）。
