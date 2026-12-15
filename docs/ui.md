# mobile-agent UI 规格 · 豆包结构

本文件描述 mobile-agent 的 H5 界面，界面结构以豆包 app 手机端为原型。名称统一为全单词小写并用 `-` 连接；名称后紧跟 `*` 表示可重复节点，`?` 表示可选节点。布局树为第一真值：DOM 层级、节点名与包含关系以下文为准，其它章节与布局树冲突时以布局树为准。

## 1. 信息架构

豆包结构由「侧栏 + 底部标签导航 + 全屏下钻页」组成。

`app-shell` 横向分为 `sidebar` 与 `main-stage`。`sidebar` 默认收起，顶栏最左的 `fold-btn` 打开它；打开时侧栏占据左侧，`main-stage` 被推到右侧只露出一条边，`sidebar-scrim` 覆盖主舞台阻止点击其中元素，点击蒙版或露出边上的 `edge-toggle-btn` 均收起侧栏。侧栏底边栏最右的 `settings-btn` 打开设置页并收起侧栏。

一级为 `main-stage` 内底部 5 个标签：`对话`、`智能体`、`创作`、`云盘`、`我的`。五个标签页互斥，同一时刻只显示一个，切换时页面内容保持在各自容器内不销毁。标签页显示 `bottom-nav`。

二级为从标签页下钻的全屏页：会话详情 `chat-page`、设置 `settings-page`、智能体创建 `create-agent-page`、通话 `call-page`。下钻页占满主舞台并隐藏 `bottom-nav`，通过返回入口回到来源标签页。设置页再下钻的设置项子页 `settings-item-page` 顶栏左角随层级切换：设置页为 `fold-btn`，进入子页变为 `back-btn`，子页顶栏右角出现 `more-btn` 下拉风险操作菜单。

`page-stack` 内所有页面同级，用 `hidden` 类控制显隐：非当前页面加 `hidden`，当前页面移除。`bottom-nav` 仅在五个标签页可见时移除 `hidden`。弹层类节点（附件菜单、更多菜单、风险菜单、provider 配置、文件面板、权限确认）浮在页面之上。

本项目能力边界：对话标签页、聊天页、我的与设置页承载完整功能；智能体、创作、云盘三个标签页保留豆包的入口结构，内容区以空态呈现，不接后端。豆包中的文件能力对应本项目的 workspace 文件面板，由云盘标签页与聊天页的附件入口共用。

## 2. 界面要素 Name 与 Desc

| Name | Desc |
|---|---|
| **app-shell** | 根容器，横向铺满视口，分为 `sidebar` 与 `main-stage` 两栏；顶部用 `env(safe-area-inset-top)` 让出系统状态栏区域 |
| **sidebar** | 左侧折叠栏，默认收起；打开时占据左侧，把 `main-stage` 推到右边 |
| **main-stage** | 主舞台，承载状态栏占位、页面容器与底部导航；侧栏打开时被推到右侧只露出一条边 |
| **sidebar-scrim** | 侧栏打开时覆盖主舞台的蒙版，阻止点击主视图内元素；点击后收起侧栏 |
| **edge-toggle-btn** | 侧栏打开、主舞台被推到右侧时显示在露出边上的折叠按钮，点击收起侧栏 |
| **statusbar-spacer** | 状态栏占位，避免 WebView 内容顶到状态栏 |
| **page-stack** | 页面容器，所有一级页与下钻页同级堆叠，用 `hidden` 切换 |
| **fold-btn** | 顶栏最左的折叠按钮，打开侧栏；主视图、聊天页与设置页顶栏共用同一行为 |
| **chat-tab?** | 对话标签页：会话列表 |
| **chat-list-topbar** | 会话列表顶栏：折叠按钮、扫一扫、标题、搜索、新建对话 |
| **scan-btn** | 扫一扫入口 |
| **chat-list-title** | 顶栏标题「对话」 |
| **search-btn** | 搜索会话 |
| **new-chat-btn** | 新建会话；三处入口（列表顶栏、聊天页顶栏、侧边栏）共用同一行为 |
| **conversation-list** | 会话列表容器 |
| **pinned-section?** | 置顶会话分组 |
| **recent-section** | 最近会话分组，按更新时间倒序 |
| **conversation-item*** | 单条会话：标题、时间；点击进入聊天页，长按/右键弹出会话操作表 |
| **session-action-sheet?** | 浮层会话操作表：重命名/复制/归档（未开放）、删除；由列表项长按或右键触发，定位在触点附近 |
| **conversation-avatar** | 会话头像，主会话显示本应用形象 |
| **conversation-title** | 会话标题；主会话显示应用名 |
| **conversation-time** | 会话更新时间 |
| **conversation-more-btn** | 会话操作菜单：置顶、重命名、删除 |
| **agents-tab?** | 智能体标签页：智能体广场结构占位 |
| **agents-search** | 智能体搜索框 |
| **create-agent-btn** | 进入智能体创建页 |
| **agent-category-tabs** | 智能体分类标签：工作、学习、生活、情感 |
| **agent-category*** | 单个分类标签 |
| **agent-grid** | 智能体卡片列表 |
| **agent-card*** | 智能体卡片：图标、名称、简介、对话数、开始对话 |
| **create-tab?** | 创作标签页：创作入口宫格结构占位 |
| **create-grid** | 创作入口宫格 |
| **create-entry*** | 单个创作入口：mermaid、svg、markdown、html |
| **cloud-tab?** | 云盘标签页：五个子页——应用内存储、专用目录、设备目录、SSH、ADB |
| **cloud-subtabs** | 云盘子页切换栏 |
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
| **chat-workspace** | 聊天页顶栏的工作目录回显；目录失效时标记 |
| **device-browser** | 当前设备目录浏览区 |
| **device-path-bar** | 路径栏：上级按钮与路径回显 |
| **device-up-btn** | 返回上级目录 |
| **device-file-list** | 当前目录的条目列表 |
| **device-file-item*** | 目录或文件条目；目录点击进入，文件点击读取内容，附「导入」按钮 |
| **device-picker** | 内置目录浏览器：从外部存储根起用 File API 浏览子目录 |
| **device-picker-select-btn** | 把当前浏览目录选为设备目录（调 `managed.add`） |
| **device-picker-cancel-btn** | 关闭内置目录浏览器 |
| **cloud-ssh** | SSH 子页，占位说明（待实现） |
| **cloud-adb** | ADB 子页，占位说明（待实现） |
| **profile-tab?** | 我的标签页：个人中心 |
| **profile-header** | 个人信息头部：头像、昵称、用户号、编辑资料、设置入口 |
| **profile-avatar** | 个人头像 |
| **profile-name** | 昵称 |
| **profile-number** | 用户号 |
| **edit-profile-btn** | 编辑个人资料 |
| **settings-btn** | 设置入口：侧栏底边栏最右按钮与个人中心入口；打开设置页并收起侧栏 |
| **profile-menu** | 个人中心功能列表 |
| **profile-menu-item*** | 单条功能：我的智能体、我的收藏、创作历史、对话历史、使用额度 |
| **chat-page?** | 聊天页：会话详情，全屏无底部导航 |
| **chat-topbar** | 聊天页顶栏：折叠按钮、新建、标题与副标题、通话、朗读开关、更多 |
| **chat-title** | 当前会话标题，点击下拉会话菜单 |
| **session-menu?** | 会话标题下拉菜单：重命名、复制、归档、删除 |
| **session-menu-item*** | 单个会话操作项；重命名/复制/归档未开放，删除项以警示色显示并触发 `confirm-modal` |
| **speak-toggle** | 全局语音播报开关，开启后逐条朗读助手回复 |
| **more-btn** | 顶栏三个点按钮：聊天页展开会话操作菜单；设置项子页展开风险操作菜单 |
| **confirm-modal?** | 删除会话的二次确认弹层：会话名提示与不可恢复警示，取消/删除按钮 |
| **mode-bar?** | 功能开关栏：深度思考与智能搜索两个图标开关 |
| **mode-switches** | 模式栏的功能开关容器 |
| **deep-think-toggle** | 深度思考开关，默认启用并高亮；关闭时 `chat.send` 写入 `effort="none"` 禁用思维链 |
| **smart-search-toggle** | 智能搜索开关，因未接入联网搜索工具而置灰禁用，点击提示未接入 |
| **tool-call-block*** | 助手消息的单个工具调用折叠区：工具名、参数与结果，默认折叠；按 wait/on/over 三态以颜色区分 |
| **message-list** | 消息滚动区 |
| **welcome-state?** | 新会话空态：形象头像、标语、推荐问题 |
| **welcome-avatar** | 空态 IP 形象 |
| **welcome-title** | 空态标语「聊聊新话题」 |
| **suggestion-chip*** | 推荐问题，点击后填入输入框并发送 |
| **message*** | 单条消息；用户右对齐蓝底气泡，助手左对齐灰底气泡 |
| **message-bubble** | 消息正文气泡，保留换行并对内容做 HTML 转义 |
| **reasoning-block?** | 助手消息的思考过程折叠区，来自 `reasoning` 事件，默认折叠 |
| **system-block?** | 会话系统提示词折叠区，来自 system 消息与 `system` 事件，默认折叠、用户可展开查看 |
| **tool-result-block*** | 工具调用结果折叠区，来自 tool 消息，按 `tool_call_id` 归到对应调用，默认展开 |
| **assistant-actions?** | 仅最后一条助手消息下方渲染的 SVG 图标操作行；中间步骤不显示 |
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
| **composer** | 底部输入区，按输入方式呈现常态、语音态与内容态三种状态 |
| **input-bar** | 输入条，文本框与语音条叠放其中，操作按钮绝对定位覆盖在两端，三种形态一致 |
| **input-wrap** | 文本输入容器，相对定位以承载覆盖其上的操作按钮 |
| **input-textarea?** | 常态与内容态的文本输入框，高度随内容自动增长至上限；Enter 换行，发送只通过 `send-btn`；语音态隐藏 |
| **voice-bar?** | 语音条容器，相对定位以承载覆盖其上的 `keyboard-btn` |
| **hold-to-talk-btn?** | 语音态下的「按住说话」按钮，占满语音条 |
| **attachment-tag*** | 已上传附件的文件名标签，带移除按钮 |
| **voice-btn?** | 常态下覆盖在输入框右端的语音按钮，点击切换到语音输入；内容态隐藏 |
| **keyboard-btn?** | 语音态下覆盖在语音条右端的键盘按钮，点击退出语音态回到文本输入 |
| **plus-btn?** | 常态下覆盖在输入框右端的添加按钮，点击展开附件菜单添加文件；内容态隐藏 |
| **send-btn?** | 内容态下覆盖在 `input-wrap` 右端的发送按钮，点击发送当前输入；生成中由 `stop-btn` 取代 |
| **settings-page?** | 设置页，从侧栏底边栏设置入口或个人中心进入；顶栏左角是折叠按钮 |
| **page-topbar** | 下钻页通用顶栏：左角按钮与页标题 |
| **settings-title** | 设置页顶栏标题「设置」 |
| **back-btn** | 返回按钮；设置项子页、通话页与智能体创建页顶栏左角使用，回到来源页 |
| **settings-group*** | 设置分组 |
| **settings-row*** | 设置项：形象、声音、语言、字号、背景、账号与安全、隐私、通知、帮助与反馈、开发路线图；点击进入设置项子页 |
| **status-row** | 本地服务状态行：连接中…／就绪／等待服务…／错误: … |
| **settings-item-page?** | 设置项子页，渲染被点击设置项的内容；顶栏左角是返回按钮，右角是三个点按钮 |
| **settings-item-title** | 设置项子页顶栏标题，取所点击设置项的名称 |
| **settings-item-body** | 设置项子页内容区，承载该项的具体设置控件 |
| **theme-option*** | 背景设置项中的选项：跟随系统、浅色模式、深色模式；选中项带勾选标记 |
| **danger-menu?** | 设置项子页三个点按钮下拉出的风险操作菜单 |
| **danger-action*** | 单个风险操作项 |
| **call-page?** | 通话页：语音或视频通话全屏界面 |
| **call-avatar** | 通话对象形象 |
| **call-status** | 通话状态文案 |
| **video-toggle** | 语音/视频通话切换 |
| **mic-toggle** | 麦克风开关 |
| **end-call-btn** | 挂断 |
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
| **account-avatar** | 侧栏底边栏左侧的账号头像 |
| **account-name** | 侧栏底边栏左侧的账号昵称 |
| **sidebar-actions** | 侧边栏快捷操作：主页独占一行（使用频率最高），新建对话/临时对话/搜索三个挤在下一行平分 |
| **home-btn** | 回到对话标签页（会话列表主页）；独占一行，在任何下钻页均可从侧栏进入 |
| **temp-chat-btn** | 临时对话，关闭后不留历史 |
| **sidebar-sections** | 侧边栏会话分组列表 |
| **sidebar-footer** | 侧栏底边栏：左侧账号头像与昵称，右侧扫码、通知、设置三个按钮 |
| **footer-scan-btn** | 侧栏底边栏的扫码按钮 |
| **notification-btn** | 侧栏底边栏的通知按钮 |
| **overlay?** | 弹层容器，覆盖当前页面 |
| **attachment-menu?** | 附件菜单：上传图片、上传文件、拍照、语音输入、视频输入 |
| **attachment-item*** | 单个附件类型入口 |
| **more-menu?** | 会话更多菜单 |
| **more-menu-item*** | 单个更多操作：重命名、删除、分享、导出 |
| **settings-panel?** | provider 配置面板 |
| **providers-input** | provider 配置 JSON；字段与 agent 的 providers.json 一致 |
| **save-config-btn** | 保存 provider 配置 |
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
│  ├─ sidebar-actions
│  │  ├─ home-btn
│  │  ├─ new-chat-btn
│  │  ├─ temp-chat-btn
│  │  └─ search-btn
│  ├─ sidebar-sections
│  │  └─ conversation-item*
│  │     ├─ conversation-title
│  │     ├─ conversation-time
│  │     └─ conversation-more-btn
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
│  │  │     ├─ pinned-section?
│  │  │     │  └─ conversation-item*
│  │  │     │     ├─ conversation-avatar
│  │  │     │     ├─ conversation-title
│  │  │     │     ├─ conversation-time
│  │  │     │     └─ conversation-more-btn
│  │  │     └─ recent-section
│  │  │        └─ conversation-item*
│  │  │           ├─ conversation-avatar
│  │  │           ├─ conversation-title
│  │  │           ├─ conversation-time
│  │  │           └─ conversation-more-btn
│  │  ├─ agents-tab?
│  │  │  ├─ agents-search
│  │  │  ├─ create-agent-btn
│  │  │  ├─ agent-category-tabs
│  │  │  │  └─ agent-category*
│  │  │  └─ agent-grid
│  │  │     └─ agent-card*
│  │  ├─ create-tab?
│  │  │  └─ create-grid
│  │  │     └─ create-entry*
│  │  ├─ cloud-tab?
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
│  │  │  ├─ cloud-storage
│  │  │  │  ├─ cloud-path-bar
│  │  │  │  │  └─ cloud-up-btn
│  │  │  │  ├─ cloud-file-list
│  │  │  │  │  └─ cloud-file-item*
│  │  │  │  ├─ cloud-content-wrap?
│  │  │  │  │  └─ cloud-content-close
│  │  │  │  └─ cloud-import-btn
│  │  │  ├─ cloud-ssh
│  │  │  └─ cloud-adb
│  │  ├─ profile-tab?
│  │  │  ├─ profile-header
│  │  │  │  ├─ profile-avatar
│  │  │  │  ├─ profile-name
│  │  │  │  ├─ profile-number
│  │  │  │  ├─ edit-profile-btn
│  │  │  │  └─ settings-btn
│  │  │  └─ profile-menu
│  │  │     └─ profile-menu-item*
│  │  ├─ chat-page?
│  │  │  ├─ chat-topbar
│  │  │  │  ├─ fold-btn
│  │  │  │  ├─ new-chat-btn
│  │  │  │  ├─ chat-title
│  │  │  │  │  └─ session-menu?
│  │  │  │  │     └─ session-menu-item*
│  │  │  │  ├─ speak-toggle
│  │  │  │  └─ more-btn
│  │  │  ├─ mode-bar?
│  │  │  │  └─ mode-switches
│  │  │  │     ├─ deep-think-toggle
│  │  │  │     └─ smart-search-toggle
│  │  │  ├─ message-list
│  │  │  │  ├─ welcome-state?
│  │  │  │  │  ├─ welcome-avatar
│  │  │  │  │  ├─ welcome-title
│  │  │  │  │  └─ suggestion-chip*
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
│  │  │     ├─ attachment-tag*
│  │  │     ├─ input-wrap
│  │  │     │  ├─ input-textarea?
│  │  │     │  └─ send-btn?
│  │  │     ├─ voice-btn?
│  │  │     ├─ plus-btn?
│  │  │     ├─ hold-to-talk-btn?
│  │  │     └─ keyboard-btn?
│  │  ├─ settings-page?
│  │  │  ├─ page-topbar
│  │  │  │  ├─ fold-btn
│  │  │  │  └─ settings-title
│  │  │  └─ settings-group*
│  │  │     ├─ settings-row*
│  │  │     └─ status-row
│  │  ├─ settings-item-page?
│  │  │  ├─ page-topbar
│  │  │  │  ├─ back-btn
│  │  │  │  ├─ settings-item-title
│  │  │  │  └─ more-btn
│  │  │  ├─ settings-item-body
│  │  │  │  └─ theme-option*
│  │  │  └─ danger-menu?
│  │  │     └─ danger-action*
│  │  ├─ call-page?
│  │  │  ├─ page-topbar
│  │  │  │  └─ back-btn
│  │  │  ├─ call-avatar
│  │  │  ├─ call-status
│  │  │  ├─ video-toggle
│  │  │  ├─ mic-toggle
│  │  │  └─ end-call-btn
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
│  ├─ attachment-menu?
│  │  └─ attachment-item*
│  ├─ more-menu?
│  │  └─ more-menu-item*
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
└─ confirm-modal?
   ├─ confirm-text
   ├─ confirm-cancel-btn
   └─ confirm-ok-btn
```

## 4. 事件回调

所有后端调用统一为 `call(fn, params, onEvent)`，请求形状 `{fn, params, callId}`，事件类型 `token`（含 `delta`）、`reasoning`（含 `delta`）、`system`（含 `content`）、`step-start`（含 `seq`，step 开始）、`step-done`（含 `seq`，step 结束）、`turn-end`（含 `status`，回合结束）、`tool_calls`（含 `calls` 数组，本步全部工具调用，前端先全部渲染为 wait）、`tool_start`（含 `id`，标记该工具 on）、`tool_end`（含 `id`/`content`，标记该工具 over 并带结果）、`approval-request`（含 `id`/`name`/`arguments`，写删类另带 `display`/`warning`）、`result`（含 `result`）、`error`（含 `error`）。传输由 `Transport` 承担：本地用 `BridgeTransport` 经 `window.Agent.call` 直连运行时；对外 HTTP 模式用 `HttpTransport`，请求 `POST /api/call` 并携带 Bearer token，流式响应为 SSE，每帧 `data: {...}\n\n`，以 `[DONE]` 结束。两种传输向调用方交付同形事件。

**导航**

- **nav-item**：切换一级标签，移除目标页的 `hidden` 并给其余页加上，显示 `bottom-nav`；对话标签切换时刷新会话列表。
- **fold-btn**：顶栏最左的折叠按钮，打开 `sidebar`，`main-stage` 连同顶栏被推到右侧。主视图、聊天页与设置页顶栏共用此行为。
- **sidebar-scrim** 与 **edge-toggle-btn**：侧栏打开时蒙版覆盖主舞台，点击蒙版或露出边上的折叠按钮均收起 `sidebar`，主舞台复位。
- **back-btn**：从设置项子页、通话页或智能体创建页返回来源页；从设置项子页返回时该页顶栏左角恢复为 `fold-btn`。
- **home-btn**：切换回对话标签页并显示会话列表；从任意下钻页均可通过侧栏进入。
- **new-chat-btn**：三处入口行为一致——重置会话 ID、清空消息数组、收起侧栏、显示聊天页空态并聚焦输入框。
- **settings-btn**：侧栏底边栏最右按钮与个人中心入口共用——打开 `settings-page` 并收起 `sidebar`。
- **chat-title**：点击下拉 `session-menu`；点击 `session-menu-item` 执行对应操作：重命名/复制/归档未开放，删除项以警示色标识并弹出 `confirm-modal`，确认后调 `session.delete`（含会话名与不可恢复警示），删除当前会话则新建空会话并刷新列表；未保存的新会话提示「尚未保存」。点击菜单外区域收起菜单。
- **settings-row**（开发路线图）：渲染路线图内容，内含通话入口按钮，点击打开 `call-page`；会话页顶栏不再提供通话按钮。

**会话列表与侧边栏**

- **conversation-list** 与 **sidebar-sections**：初始化时以 `session.list` 拉取会话，按 `pinned` 与 `updatedAt` 分成置顶与最近两组；无会话时显示空态。
- **conversation-item**：读取 `data-id`，以 `message.list` 拉取历史消息，保留 user/assistant/system/tool 四类角色；system 渲染为 `system-block`，assistant 的 `tool_calls` 渲染为 `tool-call-block`，tool 消息按 `tool_call_id` 把结果归到对应调用并渲染为 `tool-result-block`，然后渲染到聊天页，隐藏对话标签页、显示 `chat-page`、关闭侧边栏。长按 500ms 或右键在触点附近弹出 `session-action-sheet`，绑定该项的 `sessionId` 与标题，操作项与顶栏会话菜单共用处理；长按后短时间内抑制随后的 click 避免误打开会话。
- **conversation-more-btn**：展开 `more-menu`，提供置顶、重命名、删除；删除后刷新会话列表。
- **temp-chat-btn**：以无痕标记新建会话，退出时不写入历史。
- **search-btn**：按输入关键词过滤 `session.list` 返回的会话标题。
- **scan-btn**、**footer-scan-btn**、**notification-btn**、**profile-menu-item**、**agent-card**、**create-entry**：结构占位入口，点击显示「功能未开放」提示，不发起后端调用。

**对话**

输入框三态：常态显示 `input-textarea` 与右侧的 `voice-btn`、`plus-btn`；点击 `voice-btn` 切到语音态，`input-textarea` 被 `hold-to-talk-btn` 取代，按钮文案为「按住说话」，`voice-btn` 与 `plus-btn` 隐藏并显示 `keyboard-btn`；点击 `keyboard-btn` 退出语音态回到文本输入。常态输入内容后进入内容态，`voice-btn` 与 `plus-btn` 隐藏，右下角出现 `send-btn`。`send-btn` 发送后清空输入并回到常态，生成中由 `stop-btn` 取代。

- **deep-think-toggle**：默认启用并高亮，点击可切换；关闭时 `chat.send` 写入 `effort="none"`，模型请求层按 provider 的 `reasoning_param` 转成禁用推理字段（`thinking:{type:disabled}` 或 `reasoning_effort:"none"`），不产生思维链。状态按当前会话维护，切换会话重置回启用。
- **smart-search-toggle**：因未接入联网搜索工具而置灰禁用，点击提示「智能搜索暂未接入」，不写入 `search` 参数、不改变状态。
- **suggestion-chip**：把文案填入 `input-textarea` 并触发发送。
- **workstation-btn**：展开 `workstation-menu`，在移动端与云端之间切换，当前项高亮；点击菜单外区域收起。
- **project-btn**：上拉 `project-sheet` 显示项目列表；`create-project-btn` 为创建新项目入口（当前为提示占位），`project-sheet-close` 或遮罩点击收起。
- **input-textarea**：Enter 换行，不触发发送；发送仅通过 `send-btn`。
- **send-btn**：内容态右下角出现，点击发送当前输入；忙碌或输入为空时不动作；否则先渲染用户消息与空的助手消息，再以 `chat.send` 发起流式调用。请求参数为 `messages`（当前历史，不含刚插入的空助手消息）、可选 `sessionId`、可选 `model`、新会话绑定目录时带 `workspacePath`。收到 `system` 在消息流前面插入系统提示块（默认折叠）；收到 `reasoning` 时写入 `reasoning-block` 并支持展开（流式期间展开状态保持）；收到 `tool_calls` 把本步全部工具调用追加为 wait 态；收到 `tool_start` 把对应工具标为 on；收到 `tool_end` 把对应工具标为 over 并填入结果；收到 `token` 把 `delta` 追加到助手消息并重绘；收到 `result` 用 `text` 覆盖助手消息、保存 `sessionId`、刷新会话列表；收到 `error` 把助手消息改为失败提示。无论成功失败都在结束时解除忙碌状态。
- **stop-btn**：生成中可见，点击中止当前流并保留已收到的内容。
- **assistant-actions**：操作行自左向右为 `copy-btn` 复制正文、`speak-btn` 与 **speak-toggle** 语音朗读、`like-btn`/`dislike-btn` 反馈、`share-btn` 分享、`token-btn` 查看本轮 token 额度消耗（当前为提示占位，待后端返回 usage）；`regenerate-btn` 靠最右，以同一输入重新发起 `chat.send`。
- **mermaid 块工具栏**：每个图表块带三个图标按钮——切换源码/图像、复制源码、放大查看；SVG 块额外带「重播动画」按钮以重置 SMIL 时间线。放大后打开 `mermaid-viewer`，其顶栏提供返回、复制源码、源码/图表切换、旋转。消息发送完成（忙碌结束）后重新渲染一次，确保图表块在流式结束后正确生成。`mermaid-rotate-btn` 每点一次把内容 +90°（0/90/180/270 循环），用于长宽比很大的图在窄屏上查看；打开查看页时旋转角重置为 0。
- **mermaid 查看页缩放**：双指捏合只缩放 `mermaid-viewer-content` 中的图表（scale 范围 0.5–5），放大后单指拖动平移；WebView 页面级缩放被禁用（viewport `user-scalable=no` 与 `supportZoom=false`），其它界面元素不随之缩放。打开查看页时缩放与位移重置。
- **attachment-tag**：移除对应附件并更新 `messages` 参数。

**附件与文件**

- **plus-btn**：常态右侧的添加按钮，点击展开 `attachment-menu`，列出上传图片、上传文件、拍照、语音输入、视频输入。
- **attachment-item** 的文件图片项：选文件后用 `FileReader.readAsDataURL` 读为 base64，经 `transport.importFile(name, data)` 导入；`BridgeTransport` 调 `window.Agent.importFile`，`HttpTransport` 以 `POST /api/import` 上传并携带文件名与 token；成功后在 `composer` 显示 `attachment-tag`。
- **file-read-btn**：以 `fs.read` 提交 `path`，把返回的 `content` 写入 `file-content`。
- **file-import-input**：导入本地文件到 workspace 根目录。
- **cloud-subtab**：切换云盘子页；`cloud-storage` 用 `app.storage` 的 `list`／`read` 请求应用私有目录 `filesDir`（含 `providers.json`、`permissions.json`、`workspace/` 等），目录时读取 `entries`（name/isDirectory/size）渲染列表，文件时读取 `content` 并显示，超长内容按 `truncated` 标注；`cloud-up-btn` 返回上级目录；`cloud-import-btn` 走 `transport.importFile` 导入后刷新当前目录。`cloud-ssh` 与 `cloud-adb` 为占位说明。
- **dedicated-pick-btn**：调用 `window.Agent.pickStorageDir` 打开 SAF `ACTION_OPEN_DOCUMENT_TREE`，绑定后 URI 权限持久化；`cloud-dedicated` 用 `storage.access` 的 `status`／`list`／`read`／`import`（scope 为 `dedicated`）浏览、读取、导入；`dedicated-reset-btn` 调 `dedicated.reset` 解除绑定；`dedicated-up-btn` 返回上级目录。
- **cloud-device**：用 `storage.access` 的 `status`（scope 为 `managed`）取条目与当前项，`managed.activate` 设当前、`managed.remove` 移除；当前目录的浏览、读取、导入走 `list`／`read`／`import`（scope 为 `managed`），`device-up-btn` 返回上级目录。预置条目为 Download 本身。
- **device-add-btn**：打开 `device-picker`，用 `managed.browse`（path 为空时从外部存储根起）列出子目录，逐级进入后点 `device-picker-select-btn` 调 `managed.add` 把当前目录加入列表。
- **device-unlock**：未授予「所有文件访问权限」时进入设备目录页即常驻显示（非整页遮罩，目录列表仍可见）；`device-unlock-btn` 调 `window.Agent.openManageStorageSettings` 跳系统设置页，返回后重新检测授权，已授权则隐藏引导条。会话下拉未授权时不显示「新建会话」，只提示需先授权。
- **dir-entry-chat**：下拉该设备目录归属的会话表（`session.list` 按 `workspacePath` 过滤）；点会话打开历史，`dir-session-new` 新建会话并在首次 `chat.send` 传 `workspacePath` 自动绑定 workspace。`chat-workspace` 回显目录名，绑定目录被移除时标记失效并提示重新绑定。
- 工具审批弹层：默认全部工具不弹，仅 `fs.delete` 逐次弹，展示人类可读操作清单与不可恢复警示，再附工具名与参数明细。

**设置与服务**

- **settings-row**：点击渲染 `settings-item-page`，`settings-item-title` 取该项名称，`settings-item-body` 承载该项控件；顶栏左角由 `fold-btn` 变为 `back-btn`，右角显示 `more-btn`。
- **theme-option**：背景项三选一，写入 localStorage 的 `theme` 并切换 `data-theme`；「跟随系统」按 `prefers-color-scheme` 解析，系统主题变化时自动跟随。
- **more-btn**（设置项子页顶栏）：点击下拉 `danger-menu`，列出该项的风险操作。
- **danger-action**：执行对应的风险操作。
- **status-row**：初始化时以 `session.list` 探测服务；成功显示「就绪」，失败显示「等待服务…」；其它操作的错误在此显示「错误: …」。
- **settings-panel**：打开时以 `config.providers.get` 取 `providers` 数组填入 `providers-input`；`save-config-btn` 解析 JSON，格式错误时在 `status-row` 提示，否则以 `config.providers.upsert` 提交并提示「配置已保存」。
- **serving-enabled**：本地模式显示。以 `window.Agent.servingConfig()` 回显开关、地址与令牌；勾选后调 `window.Agent.setServing(true, callbackId)`，运行时开启 HttpAdapter 与前台 Service；取消则停止服务。HTTP 模式下整行隐藏。
- **permission-modal**：收到 `approval-request` 帧时记录 `id`，把「工具 <name> 请求执行，参数 <arguments>」写入 `permission-text` 并显示弹层；`perm-allow-btn` 与 `perm-deny-btn` 以 `control.confirm` 提交 `confirmationId` 与 `approved`，随后关闭弹层。
- **overlay** 空白处点击与弹层关闭按钮：关闭当前弹层。

## 5. 布局关系

主题把 `windowOptOutEdgeToEdgeEnforcement` 设为 `true`，应用窗口不延伸到系统状态栏背后，WebView 从状态栏下方开始绘制。`statusbar-spacer` 仍保留 `env(safe-area-inset-top)` 上内边距作为兜底。`app-shell` 横向铺满视口，左栏为 `sidebar`，右栏为 `main-stage`；`main-stage` 纵向铺满，`page-stack` 占据 `statusbar-spacer` 与 `bottom-nav` 之间的全部高度。

五个标签页占满 `page-stack`，内部各自滚动。下钻页 `chat-page`、`settings-page`、`settings-item-page`、`call-page`、`create-agent-page` 覆盖整个 `main-stage` 并隐藏 `bottom-nav`。`bottom-nav` 固定在视口底部，高度含 `env(safe-area-inset-bottom)`，五个标签等分宽度。

`chat-page` 纵向为固定顶栏、可滚动消息区、固定技能栏与输入区。`message-list` 内部滚动并在新消息后滚到底部；`skill-bar` 为工作站与项目两个入口，`workstation-menu` 从工作站按钮上方展开；`composer` 始终贴在 `chat-page` 底部，输入时随键盘上移。`welcome-state` 仅在无消息时显示，首条消息发送后移除。`settings-item-page` 顶栏左角为 `back-btn`、右角为 `more-btn`，内容区承载该项控件，`danger-menu` 从右角下拉。

`sidebar` 默认宽度为零并隐藏，顶栏 `fold-btn` 打开后占据视口左侧，宽度取视口的 80% 与 320px 的较小值；`main-stage` 同步向右平移同样的距离，仅露出一条窄边，`edge-toggle-btn` 固定在该露出边上。`sidebar-scrim` 覆盖主舞台，层级高于页面内容且低于 `edge-toggle-btn`，使主视图元素不可点击；点击蒙版或露出边上的按钮均收起侧栏、主舞台复位。侧栏打开时主视图不被覆盖而是被推到一侧。`overlay` 覆盖 `main-stage`，层级高于主舞台；`mermaid-viewer` 覆盖整个视口、层级高于 `overlay`；`permission-modal` 覆盖整个视口且层级最高。

用户消息右对齐蓝底气泡、纯文本；助手消息占满内容宽度、左对齐且不加气泡，按 GFM Markdown 渲染：`marked` 解析、`DOMPurify` 净化，支持表格、代码块、`mermaid` 代码块与 `svg` 代码块（后者经 DOMPurify 净化后直接渲染为 SVG，保留 SMIL 与 CSS 动画，插入可见容器后重置 SMIL 时间线以确保启动；禁止脚本与 foreignObject，并移除针对 href/on* 属性的动画）；两类图表块均带工具栏，可切换源码/图像、复制源码、放大到 `mermaid-viewer` 全屏查看；流式期间只周期性重绘文本，生成完成后再渲染图表，库缺失时降级为纯文本。`reasoning-block` 用 `<details>` 呈现，默认折叠，点击摘要展开，展开状态在流式重绘间保持；`assistant-actions` 全部用 SVG 图标按钮，以 `title` 标注功能。主要可点击元素的最小触控高度不低于 44px；入口栏的 `entry-btn` 为 36px 紧凑样式。

## 6. 元素样式

主题由 `data-theme` 决定，默认「跟随系统」按 `prefers-color-scheme` 解析为浅色或深色，选择持久化到 localStorage。浅色主题以黑白为主、蓝色为强调：背景 `#ffffff`，面板 `#f5f6f7`，边框 `#e8eaed`，主文字 `#1f2329`，次文字 `#8f959e`，强调色 `#3b6ff2`，用户气泡 `#eaf1ff`。深色主题：背景 `#101418`，面板 `#181e25`，边框 `#2a323c`，主文字 `#e6ebf0`，次文字 `#8b98a6`，强调色 `#4a86ff`，用户气泡 `#1d2733`。就绪状态色浅色 `#34b37e`、深色 `#5ad18a`。字体使用系统无衬线字体，正文 16px、辅助文字 12px。

`chat-list-topbar`、`chat-topbar`、`page-topbar` 与 `composer` 用背景色并加细分隔线；`bottom-nav` 用面板色背景，选中项图标与文字为强调色，未选中为次文字色。`conversation-item` 用通栏按钮配底部分隔线；`message.user` 用蓝底圆角块右对齐，`message.assistant` 为左对齐纯文本；`entry-btn` 与 `suggestion-chip` 用描边胶囊；`textarea.field` 与 `input.field` 统一边框、圆角与内边距。所有图标用内联 SVG symbol，经 `currentColor` 继承控件文字色，不使用 emoji 字符。`input-wrap` 相对定位，`input-textarea` 高度随内容增长至上限，`send-btn` 绝对定位覆盖在其右下角。`hidden` 类以 `display: none` 隐藏元素。

## 7. 文件构成与调用约束

自有静态资源为三个：`web/index.html` 声明布局树节点与样式/脚本引用，`web/styles.css` 实现样式，`web/app.js` 在单一闭包内持有状态、Transport、渲染与事件绑定。第三方库放在 `web/vendor/`（marked、DOMPurify、mermaid），由 `scripts/fetch-vendor.sh` 下载并加入 `.gitignore`，不占仓库空间；HttpAdapter 提供只读的 `/vendor/<file>` 路由（限定单文件名、拒绝 `..` 与子路径），使 HTTP 宿主也能加载。`file://` 宿主与 HTTP 宿主均用相对路径引用，换机或首次构建前先执行下载脚本。

`app.js` 的调用层次：`call()` 统一发起请求并把事件分给帧处理；`createBridgeTransport()` 与 `createHttpTransport()` 实现可替换的 `Transport`；`window.__agentEmit()` 按 `callId` 把 Kotlin 回调路由回 Promise；`showTab()` 切换一级标签与下钻页，`toggleSidebar()` 控制侧栏推拉与主舞台位移，`openSettingsPage()` 与 `openSettingsItem()` 处理设置页与设置项子页及其顶栏切换；`loadSessions()` 与 `openSession()` 处理会话列表与历史消息；`send()` 与 `stop()` 处理对话流；`showPermission()` 与 `answerPermission()` 处理工具确认；`openSettings()` 与 `openFiles()` 处理面板；初始化段选择 Transport、绑定事件、渲染空态并做 `session.list` 探测。共享状态只有当前标签、当前会话 ID、消息数组、忙碌标记与待确认 ID。

## 8. 验收清单

- 底部五个标签齐全，点击能互斥切换；下钻页隐藏底部导航，返回后恢复。
- 顶栏完整可见，不与系统状态栏重叠；顶栏最左为折叠按钮，不显示「内容由 AI 生成」副标题。
- 会话标题下拉菜单含重命名、复制、归档、删除，删除项为红色警示；设置页含开发路线图与通话入口。
- 点击折叠按钮打开侧栏，主视图被推到右侧只露出一条边并覆盖蒙版，蒙版下的主视图元素不可点击；点击蒙版或露出边上的折叠按钮可收起侧栏并复位主视图。
- 侧栏的「主页」按钮可从任意下钻页回到对话会话列表。
- 侧栏底边栏最右的设置按钮打开设置页，侧栏同时收起。
- 点击设置项渲染该项子页，顶栏左角由折叠按钮变为返回按钮，右角三个点下拉出风险操作菜单；返回后顶栏左角恢复折叠按钮。
- 连接状态从「连接中…」变为「就绪」。
- 会话列表能列出会话，点击后进入聊天页并恢复历史消息。
- 新会话显示空态与推荐问题，点击推荐问题可直接发送。
- 输入区上方入口栏含工作站（电脑图标）与项目（文件夹图标）；工作站可切换移动端/云端并高亮当前项，项目上拉列表并含创建新项目。
- 输入框常态右侧只有语音与添加两个按钮；输入内容后两按钮隐藏、右下角输入框内出现覆盖其上的发送按钮；输入框高度随内容增长至上限；回车只换行不发送，发送仅通过发送按钮；点击语音按钮输入框变为「按住说话」并显示键盘按钮，点击键盘按钮回到文本输入。
- 模式栏深度思考默认高亮启用、可点击切换，切换会话后重置回启用；智能搜索置灰禁用，点击提示未接入。
- 深度思考默认启用产生 `reasoning` 事件（思考块）；关闭时不产生思维链。
- 一个 turn 内多步工具调用时，各步消息连续排列、不渲染分隔线或步次标签；操作行只出现在最后一条助手消息。工具调用块默认折叠，并以颜色区分 wait（灰）/on（高亮）/over（常规）：模型一次返回全部调用时先全部置 wait，随后逐个 on→over，其余保持 wait。
- 发送一条消息后出现用户与助手两条消息，助手消息随 `token` 增量增长并出现回复操作行。
- 助手回复中的 Markdown 表格、mermaid 图与 svg 代码块正确渲染；图表块可切换源码/图像、复制源码、放大全屏查看并旋转 0/90/180/270；查看页双指只缩放图表、不缩放其它界面元素；第三方库缺失时降级为纯文本。
- 生成中显示「停止生成」，点击后保留已生成内容。
- 侧边栏能列出会话，点击后载入对应会话并自动收起。
- 附件菜单能导入本地文件并在输入框显示文件名标签；文件面板能读取 workspace 文件内容。
- 云盘「应用内存储」能浏览应用私有目录 `filesDir`（含 `providers.json` 等配置）与文件并导入；「专用目录」经 SAF 绑定目录后可浏览文件并导入；「设备目录」预置 Download、可添加/切换/移除多个目录，经「所有文件访问权限」用 File API 浏览与导入，未授权时常驻显示授权引导条、不提供新建会话，绑定会话无法进入。
- provider 配置面板能读回并保存 providers JSON。
- 背景设置提供跟随系统、浅色模式、深色模式三选一，默认跟随系统；选择后即时生效并在重启后保留。
- 设置面板能开启对外服务并回显地址与令牌，开启后另一终端经 HTTP/SSE 完成一次对话；无令牌请求被拒绝。
- 工具调用弹层出现时，允许与拒绝都能让流程继续。
- 智能体、创作、云盘三个占位标签点击入口只提示未开放，不发起后端调用。
- 默认启动无前台通知、无监听端口；退出应用后无残留服务。
