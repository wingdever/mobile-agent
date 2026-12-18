// UI language: English by default, Chinese on request (设置 › Language).
// Part of the H5 app: scripts load in order and share window.App (see index.html).
// Loaded first, so every later script can call App.t at load time.
//
// Strings are written in Chinese in the code and HTML; the Chinese text is the
// key. App.t("已停止") is "Stopped" in English and the key itself in Chinese.
// Sentences built from pieces translate piece by piece, so each piece has its
// own entry ("确定删除「" + name + "」吗？…"). The static HTML is translated
// once at startup by translatePage(); switching language reloads the page.
(function (App) {
  "use strict";

  var STORE_KEY = "ui.language";
  var LANGS = ["en", "zh"];

  function stored() {
    try { return window.localStorage.getItem(STORE_KEY); } catch (e) { return null; }
  }

  var lang = LANGS.indexOf(stored()) >= 0 ? stored() : "en";

  var EN = {
    // Built-in agents (names and descriptions come from the backend in Chinese).
    "对话": "Chat",
    "文件助手": "Files",
    "灵感记忆": "Ideas",
    "文件工具": "Files",
    "界面操作": "App screens",
    "应用管理": "App management",
    "联网搜索": "Web",
    "日常记录": "Journal",
    "界面助手": "UI Assistant",
    "应用管家": "App Manager",
    "自动选择": "Auto",
    "通用问答与闲聊。用于：提问、解释、写作、翻译、出主意等一般对话；不用于：文件操作、记笔记或记录、管理或操作本应用":
      "General questions and conversation. For: asking, explaining, writing, translating, brainstorming. Not for: files, notes or journal entries, managing or operating this app",
    "管理并解答本应用。用于：问本应用怎么用、有什么功能、某设置在哪；改设置；建改智能体；整理对话、笔记与记录；查看存储；不用于：打开页面等界面操作":
      "Explains and manages this app. For: how the app works, its features, where a setting is; changing settings; creating or editing agents; tidying chats, notes and journal entries; storage use. Not for: opening pages or other UI actions",
    "记下并整理想长期保存的内容。用于：「记一下」某个想法、灵感、知识点、清单，之后要查看或整理的笔记；不用于：带时间的日常事件（交给日常记录）；关于用户本人的称呼、偏好等（每个智能体都会自动记住）":
      "Keeps and organizes things worth saving. For: \"note this\" ideas, insights, facts, lists, notes to look through later. Not for: timed daily events (Journal); facts about you such as your name or preferences (every agent remembers those)",
    "操作本应用界面。用于：打开某个页面（云盘、智能体、创作、我的、设置）、回到某个已有会话、切换界面开关；不用于：改数据、问用法":
      "Operates this app's screens. For: opening a page (Cloud, Agents, Create, Me, Settings), going back to a chat, flipping a switch. Not for: changing data or questions about the app",
    "把日常事件记成带时间的条目。用于：今天做了什么、几点开会、花了多少钱等流水账；不用于：要长期记住的想法（交给灵感记忆）":
      "Logs daily events with their time. For: what you did today, when a meeting is, what you spent. Not for: ideas to keep (Ideas)",
    "读写和整理文件。用于：查看、搜索、新建、编辑、移动、删除文件，管理绑定的设备目录或应用内存储；不用于：与文件无关的问答":
      "Reads, writes and organizes files. For: viewing, searching, creating, editing, moving, deleting files; managing a bound device folder or app storage. Not for: questions unrelated to files",

    // Sidebar, pages and navigation
    "新对话": "New chat",
    "智能体": "Agents",
    "创作": "Create",
    "云盘": "Cloud",
    "语音转写": "Voice notes",
    "临时对话": "Temporary chat",
    "搜索": "Search",
    "用户": "User",
    "扫码": "Scan",
    "通知": "Notifications",
    "手机能力": "Phone access",
    "桌面智能体经 device-link 可以用的手机能力，默认全部关闭。": "What a desktop agent may use of this phone over device-link. All off until you turn them on.",
    "在手机上发一条通知": "Post a notification on this phone",
    "剪贴板": "Clipboard",
    "把文字放到手机剪贴板（不读取）": "Put text on this phone's clipboard (never reads it)",
    "位置": "Location",
    "读取手机位置；应用开着时最准": "Read this phone's location; most accurate while the app is open",
    "日历": "Calendar",
    "读取手机日历里的日程": "Read events from this phone's calendar",
    "未获 Android 授权，关掉再打开可重新申请": "Android permission not granted; turn it off and on to ask again",
    "设置": "Settings",
    "收起侧栏": "Collapse sidebar",
    "展开侧栏": "Expand sidebar",
    "路由记录": "Routing history",
    "搜索智能体": "Search agents",
    "创建智能体": "Create agent",
    "工作": "Work",
    "学习": "Study",
    "生活": "Life",
    "情感": "Feelings",
    "把想象变成作品": "Turn ideas into work",
    "其余创作入口未开放": "Other creation tools are not available yet",
    "我的": "Me",
    "用户号：—": "User ID: —",
    "编辑资料": "Edit profile",
    "我的智能体": "My agents",
    "我的收藏": "Favorites",
    "创作历史": "Creation history",
    "对话历史": "Chat history",
    "使用额度": "Usage",
    "我的声音": "My voice",
    "返回": "Back",
    "上级": "Up",
    "关闭": "Close",
    "更多": "More",
    "查看数据": "View data",
    "查看灵感记忆": "View Ideas",
    "查看日常记录": "View Journal",
    "查看设备目录": "View device folder",

    // Home and composer
    "想做点什么？": "What would you like to do?",
    "自动交给合适的智能体 · 输入 @ 指定 · 长按输入框录音": "Goes to the right agent · type @ to choose one · long-press to record",
    "帮我写一段周报": "Draft my weekly report",
    "解释一个概念": "Explain a concept",
    "整理一份计划": "Put together a plan",
    "说点什么，@ 指定智能体": "Say something, @ to pick an agent",
    "深度思考": "Deep thinking",
    "添加文件": "Add file",
    "发送": "Send",
    "停止生成": "Stop",
    "语音操控": "Voice control",
    "上传图片": "Upload image",
    "上传文件": "Upload file",
    "拍照": "Take photo",
    "语音输入": "Voice input",
    "视频输入": "Video input",
    "分享": "Share",
    "智能搜索": "Web search",
    " 智能搜索": " Web search",
    " 智能搜索：已开启": " Web search: on",
    "关闭智能搜索": "Turn off web search",
    "改回自动选择": "Back to Auto",
    "交给 ": "To ",
    "在「": "In \"",
    "」中 · ": "\" · ",
    "这个对话交给谁": "Who should handle this chat",
    "说一句话，自动交给合适的智能体，并为它新建一个对话。": "Say something and it goes to the right agent, in a new chat.",
    "如：把这段话译成英文… / 记一下：今天 9 点开会": "e.g. Translate this into Chinese… / Note: meeting at 9 today",
    "当前对话还在进行，请稍后": "This chat is still running, please wait",
    "先添加一个联网服务并填写 API Key": "Add a web service and its API key first",
    "请长按聊天输入框录音": "Long-press the chat input to record",
    "拍照入口未开放": "Camera is not available yet",
    "视频输入未开放": "Video input is not available yet",
    "工作站": "Workstation",
    "项目": "Project",
    "移动端": "Mobile",
    "云端": "Cloud",
    "工作站已切换至": "Workstation switched to ",
    "暂无项目": "No projects",
    "创建新项目": "New project",
    "创建新项目未开放": "Creating projects is not available yet",

    // Recording and transcription
    "按住说话": "Hold to talk",
    "松开结束": "Release to finish",
    "当前环境不支持录音": "Recording is not supported here",
    "需要麦克风权限": "Microphone permission needed",
    "需要麦克风权限，点输入框开启": "Microphone permission needed: tap the input to allow",
    "录音启动失败": "Could not start recording",
    "录音中… 松开结束": "Recording… release to finish",
    "转写中…": "Transcribing…",
    "转写失败": "Transcription failed",
    "转写失败，可重试或手动输入": "Transcription failed: retry or type it",
    "可编辑后发送；原始转录：": "Edit before sending. Original transcript: ",
    "（空）": "(empty)",
    "文本为空，已取消": "Nothing to send, cancelled",
    "重新转写中…": "Transcribing again…",
    "重试失败": "Retry failed",
    "可编辑文本": "Editable text",
    "重试": "Retry",

    // Chat and messages
    "就绪": "Ready",
    "运行时不可用": "Runtime unavailable",
    "等待服务…": "Waiting for service…",
    "连接中…": "Connecting…",
    "[调用失败] ": "[Failed] ",
    "调用失败": "Call failed",
    "导入失败": "Import failed",
    "错误: ": "Error: ",
    "系统提示": "System prompt",
    "工具结果": "Tool result",
    "思考中 · ": "Thinking · ",
    "已思考 ": "Thought for ",
    "收起思考": "Hide thinking",
    "参数：": "Arguments: ",
    "\n结果：": "\nResult: ",
    "调用工具 · ": "Tool call · ",
    "已停止": "Stopped",
    "思考中": "Thinking",
    "调用 ": "Calling ",
    "生成中": "Writing",
    "等待回复": "Waiting for reply",
    " 秒": "s",
    " 分 ": "m ",
    "复制": "Copy",
    "已复制": "Copied",
    "复制失败": "Copy failed",
    "语音播放": "Read aloud",
    "语音朗读不可用": "Read aloud is unavailable",
    "点赞": "Good reply",
    "点踩": "Bad reply",
    "已记录反馈": "Feedback noted",
    "分享未开放": "Sharing is not available yet",
    "查看本轮 token 用量": "Token usage for this turn",
    "重新生成": "Regenerate",
    "图表渲染中…": "Rendering chart…",
    "切换源码/图表": "Toggle source/chart",
    "复制 mermaid 源码": "Copy mermaid source",
    "复制源码": "Copy source",
    "放大查看": "Enlarge",
    "重播动画": "Replay animation",
    "旋转图表": "Rotate chart",
    "图表查看": "Chart viewer",
    "自动选择：未能判断，交给「": "Auto: couldn't decide, sent to \"",
    "自动选择：交给「": "Auto: sent to \"",
    "」": "\"",
    "正在选择智能体…": "Choosing an agent…",

    // Token usage
    "Token 用量": "Token usage",
    "输入 ": "Input ",
    "输出 ": "Output ",
    "其中推理 ": "reasoning ",
    "缓存命中 ": "cached ",
    "本轮": "This turn",
    "服务商未提供用量数据": "The provider did not report usage",
    "；思考 ": "; thinking ",
    "本轮（": "This turn (",
    " 次模型调用）": " model calls)",
    "合计 ": "Total ",
    "思考 ": "Thinking ",
    "每一步": "Each step",
    "未提供": "Not reported",
    " · 思考 ": " · thinking ",
    "整个对话": "Whole chat",
    " 次调用": " calls",

    // Chats (sessions)
    "新建对话": "New chat",
    "重命名": "Rename",
    "归档": "Archive",
    "删除": "Delete",
    "重命名会话": "Rename chat",
    "会话名称": "Chat name",
    "删除会话": "Delete chat",
    "确定删除这个会话吗？此操作不可恢复。": "Delete this chat? This can't be undone.",
    "确定删除会话「": "Delete chat \"",
    "」吗？此操作不可恢复。": "\"? This can't be undone.",
    "已删除会话": "Chat deleted",
    "名称不能为空": "Name can't be empty",
    "新会话尚未保存": "This new chat isn't saved yet",
    "这个会话": "this chat",
    "未命名会话": "Untitled chat",
    "（未开放）": " (not available yet)",
    "该对话已不存在": "This chat no longer exists",
    "搜索未开放": "Search is not available yet",
    "扫一扫未开放": "Scanning is not available yet",
    "通知未开放": "Notifications are not available yet",
    "功能未开放": "Not available yet",
    " 未开放": " is not available yet",
    "风险操作未开放": "This action is not available yet",
    "视频通话未开放": "Video calls are not available yet",
    "麦克风已切换": "Microphone toggled",

    // Dialogs
    "取消": "Cancel",
    "工具权限确认": "Approve tool use",
    "拒绝": "Deny",
    "允许": "Allow",
    "工具 ": "Tool ",
    "，参数 ": ", arguments ",
    "操作失败": "Action failed",

    // Agents page and editor
    "还没有路由记录": "No routing history yet",
    "最近的路由": "Recent routing",
    "说什么都行，自动交给合适的智能体": "Say anything; it goes to the right agent",
    "操作本应用界面：打开页面、回到某个会话、切换开关": "Operates this app: opens pages, returns to a chat, flips switches",
    "暂无智能体": "No agents",
    "长按卡片可编辑；「创建智能体」可新建": "Long-press a card to edit it; \"Create agent\" makes a new one",
    "编辑智能体": "Edit agent",
    "恢复默认": "Restore default",
    "恢复": "Restore",
    "请填写名称": "Enter a name",
    "已保存「": "Saved \"",
    "恢复为内置版本？你的修改将丢失。": "Restore the built-in version? Your changes will be lost.",
    "确定删除这个智能体吗？已有对话不受影响。": "Delete this agent? Existing chats are not affected.",
    "已恢复默认": "Default restored",
    "已删除": "Deleted",
    "删除智能体": "Delete agent",
    "先用一句话描述你想要的智能体": "First describe the agent you want in one sentence",
    "生成中…": "Generating…",
    "AI 生成草稿": "Draft with AI",
    "一句话描述你想要的智能体，AI 帮你写草稿": "Describe the agent you want in one sentence and AI drafts it",
    "如：帮我背英语单词，每次出 5 个词并考我": "e.g. Help me learn English words: give me 5 at a time and quiz me",
    "名称": "Name",
    "如 单词教练": "e.g. Word Coach",
    "用途（写清用于什么、不用于什么；自动选择据此分配消息）": "Purpose (what it's for and not for; Auto routes messages by this)",
    "如 背单词教练。用于：背英语单词、词汇小测；不用于：翻译整段文章": "e.g. Vocabulary coach. For: learning English words, quick quizzes. Not for: translating whole articles",
    "指令": "Instructions",
    "告诉它该做什么、怎么做、不做什么": "Tell it what to do, how, and what not to do",
    "工具": "Tools",
    "保存后对新对话生效，已有对话不变。": "Changes apply to new chats; existing chats keep the old version.",

    // UI assistant
    "让助手操作界面": "Let the assistant operate the app",
    "如：打开云盘 / 回到中英翻译的会话 / 关掉深度思考": "e.g. Open Cloud / Go back to my translation chat / Turn off deep thinking",
    "执行": "Run",
    "查看界面": "Looking at the screen",
    "操作": "Action",
    "正在执行：": "Running: ",
    "第 ": "Step ",
    " 步：": ": ",
    "已完成": "Done",
    "没能完成：": "Couldn't finish: ",
    "正在识别…": "Recognizing…",
    "没听清，请再说一次": "Didn't catch that, please say it again",
    "没能识别：": "Couldn't recognize: ",
    "助手正在执行，请稍候": "The assistant is busy, please wait",
    "正在听…说完再点一下按钮": "Listening… tap the button again when done",

    // Cloud
    "应用内存储": "App storage",
    "专用目录": "Dedicated folder",
    "设备目录": "Device folders",
    "导入文件": "Import file",
    "导入": "Import",
    "已导入 ": "Imported ",
    "此目录为空": "This folder is empty",
    "\n…（内容已截断）": "\n…(truncated)",
    "已绑定：": "Bound: ",
    "未绑定，请选择专用目录": "Not bound: choose a dedicated folder",
    "重新选择": "Choose again",
    "选择目录": "Choose folder",
    "解除绑定": "Unbind",
    "专用目录已绑定": "Dedicated folder bound",
    "未选择目录": "No folder chosen",
    "绑定失败": "Binding failed",
    "已解除绑定": "Unbound",
    "添加目录": "Add folder",
    "设备目录（": "Device folders (",
    "）": ")",
    "（": " (",
    "暂无设备目录，点「添加目录」新增": "No device folders yet: tap \"Add folder\"",
    " · 当前": " · current",
    "会话 ▾": "Chats ▾",
    "会话 ▴": "Chats ▴",
    "移除": "Remove",
    "已移除目录": "Folder removed",
    "该目录还没有会话": "No chats for this folder yet",
    "＋ 新建会话": "+ New chat",
    "需先开启「所有文件访问权限」才能新建会话": "Turn on \"All files access\" first to start a chat",
    "请先开启「所有文件访问权限」再使用设备目录会话": "Turn on \"All files access\" first to use device folder chats",
    "目录已移除 · ": "Folder removed · ",
    "目录 · ": "Folder · ",
    "打开设置失败": "Could not open settings",
    "此目录无子目录，可直接选为设备目录": "No subfolders here: you can choose this folder",
    "已添加设备目录": "Device folder added",
    "访问设备目录需要「所有文件访问权限」。点击后在此页操作即可，无需离开应用。": "Device folders need \"All files access\". Tap and allow it on the next screen; you stay in the app.",
    "去开启": "Turn on",
    "选为设备目录": "Use as device folder",
    "SSH 远程访问（待实现）。后续将支持连接远程主机浏览与传输文件。": "SSH remote access (coming later): browse and transfer files on a remote host.",
    "device-link 服务状态": "device-link status",
    "读取中…": "Loading…",
    "手机为被动 responder：桌面经 adb forward 连入后，可查看本机界面、配置 provider 与读写 workspace 文件。": "The phone waits for the desktop: once connected through adb forward, the desktop can view this screen, configure providers and read and write workspace files.",
    "监听：": "Listening: ",
    "运行中（端口 ": "running (port ",
    "对端：": "Peer: ",
    "已连接": "connected",
    "未连接": "not connected",
    "协议版本：": "Protocol version: ",
    "对端能力：": "Peer capabilities: ",
    "停止监听": "Stop listening",
    "启动监听": "Start listening",
    "状态读取失败：": "Could not read status: ",
    "Workspace 文件": "Workspace files",
    "路径（相对 workspace）": "Path (relative to workspace)",
    "文件名": "File name",
    "读取": "Read",
    "导入本地文件": "Import local file",

    // Ideas (notes), Journal (records), voice notes
    "暂无灵感记忆": "No ideas yet",
    "新建笔记": "New note",
    "编辑笔记": "Edit note",
    "删除笔记": "Delete note",
    "删除灵感记忆": "Delete idea",
    "未命名记忆": "Untitled note",
    "确定删除「": "Delete \"",
    "标题（建议 1–3 个小写英文单词，用 - 连接）": "Title (suggested: 1–3 lowercase words joined with -)",
    "如 weekly-report-style": "e.g. weekly-report-style",
    "内容": "Content",
    "写下要记住的内容": "Write what you want to keep",
    "内容不能为空": "Content can't be empty",
    "保存": "Save",
    "已保存": "Saved",
    "记录于 ": "Recorded ",
    " · 修改于 ": " · edited ",
    "暂无日常记录": "No journal entries yet",
    "新建记录": "New entry",
    "编辑记录": "Edit entry",
    "删除记录": "Delete entry",
    "删除日常记录": "Delete journal entry",
    "确定删除这条记录吗？此操作不可恢复。": "Delete this entry? This can't be undone.",
    "事件": "Event",
    "写下刚发生的事": "Write what just happened",
    "事件不能为空": "Event can't be empty",
    "（不可修改）": " (can't be changed)",
    "导出全部": "Export all",
    "暂无录音": "No recordings yet",
    "录音详情": "Recording",
    "原始转录": "Original transcript",
    "修正文本": "Corrected text",
    "修正后的文本": "Corrected text",
    "重新转写": "Transcribe again",
    "导出": "Export",
    "删除录音": "Delete recording",
    "确定删除这条录音吗？音频与文本将被一并删除，不可恢复。": "Delete this recording? The audio and its text are deleted and can't be recovered.",
    "未转写": "Not transcribed",
    "播放": "Play",
    "停止": "Stop",
    "（无原始转录）": "(no original transcript)",
    "时长 ": "Length ",
    "当前环境不支持导出": "Export is not supported here",
    "已取消导出": "Export cancelled",
    "已导出 ": "Exported ",
    "文件": " file(s)",

    // Settings
    "形象": "Avatar",
    "声音": "Voice",
    "语言": "Language",
    "字号": "Text size",
    "背景": "Appearance",
    "Provider 配置": "Providers",
    "对外服务": "Serving",
    "回收站": "Trash",
    "记忆": "Memory",
    "新对话的第一条消息交给": "The first message of a new chat goes to",
    "账号与安全": "Account & security",
    "隐私": "Privacy",
    "帮助与反馈": "Help & feedback",
    "开发路线图": "Roadmap",
    "清空该项数据": "Clear this data",
    "恢复默认设置": "Reset to defaults",
    "（该项设置内容）": "(Settings for this item)",
    "跟随系统": "System",
    "浅色模式": "Light",
    "深色模式": "Dark",
    "选择应用的显示背景": "Choose the app's appearance",
    "回收站是空的": "Trash is empty",
    " 自动清除": " auto-deleted",
    "彻底删除": "Delete forever",
    "彻底删除对话「": "Delete chat \"",
    "」？此操作不可恢复。": "\" forever? This can't be undone.",
    "已恢复": "Restored",
    "应用管家删除的对话会先放进回收站，到期自动清除；你在对话菜单里直接删除的对话不经过回收站。":
      "Chats deleted by the App Manager go to the trash and are removed when they expire; chats you delete from a chat's menu skip the trash.",
    "跨对话记忆": "Memory across chats",
    "已开启记忆": "Memory on",
    "已关闭记忆（已记住的内容保留）": "Memory off (what's remembered is kept)",
    "已记住 ": "Remembering ",
    " 条（点一条可修改）": " (tap one to edit)",
    "还没有记住任何内容": "Nothing remembered yet",
    "删除这条记忆": "Delete this memory",
    "手动添加，如：我喜欢简短的回答": "Add one yourself, e.g. I like short answers",
    "添加": "Add",
    "全部清除": "Clear all",
    "清除全部 ": "Clear all ",
    " 条记忆？此操作不可恢复。": " memories? This can't be undone.",
    "清除记忆": "Clear memory",
    "开启后，每个智能体在每次回答时都能看到这些内容，并会在你透露称呼、偏好等信息或说「记住…」时自动记下。关闭后不再读写，已记住的内容保留。":
      "When on, every agent sees these in every reply, and saves new ones when you mention your name, preferences and the like, or say \"remember…\". When off, nothing is read or saved; what's remembered is kept.",
    "自动选择：先判断该交给哪个智能体（多一次模型调用）": "Auto: decide which agent should handle it first (one extra model call)",
    "对话：直接用通用对话智能体": "Chat: go straight to the general chat agent",
    "从智能体卡片进入、或在空对话里点标题选定的智能体不受此影响；绑定了设备目录的对话直接交给「对话」。":
      "Doesn't apply when you start from an agent card or pick an agent from the title of an empty chat; chats bound to a device folder go straight to Chat.",
    "显示悬浮按钮": "Show floating button",
    "轻点悬浮按钮时": "When the floating button is tapped",
    "打开指令面板（输入或按住说话）": "Open the command panel (type or hold to talk)",
    "直接开始听，再点一下结束": "Start listening; tap again to finish",
    "重置按钮位置": "Reset button position",
    "已重置": "Reset",
    "打开界面助手": "Open UI Assistant",
    "界面助手按你的指令操作本应用；工具审批等受保护的按钮只能由你本人点击。":
      "The UI Assistant operates this app on your instructions; protected buttons such as tool approvals can only be tapped by you.",
    "管理对外服务": "Manage serving",
    "开启后可通过 HTTP/SSE 对外提供运行时": "When on, the runtime is served over HTTP/SSE",
    "对外提供运行时": "Serve the runtime",
    "对外服务已开启": "Serving on",
    "对外服务已关闭": "Serving off",
    "语音通话（开发中）": "Voice call (in development)",
    "开发路线图：语音/视频通话、智能体与创作能力规划中；通话入口暂置于此。":
      "Roadmap: voice and video calls, agents and creation features are planned; the call entry lives here for now.",
    "正在通话…": "In call…",
    "视频通话": "Video call",
    "麦克风": "Microphone",
    "挂断": "Hang up",

    // Providers
    "LLM Provider（对话）": "LLM provider (chat)",
    "模型每行一个：名称,是否启用；调用 <base_url>/chat/completions": "One model per line: name,enabled; calls <base_url>/chat/completions",
    "ASR Provider（语音转写）": "ASR provider (speech to text)",
    "示例：name=free-asr，base_url=https://api.siliconflow.cn/v1，model=FunAudioLLM/SenseVoiceSmall，language 留空；调用 <base_url>/audio/transcriptions":
      "Example: name=free-asr, base_url=https://api.siliconflow.cn/v1, model=FunAudioLLM/SenseVoiceSmall, language empty; calls <base_url>/audio/transcriptions",
    "T9N Provider（翻译，配置占位）": "T9N provider (translation, config only)",
    "翻译调用暂未接入，先保存配置：name/base_url/api_key/model": "Translation calls aren't wired up yet; save the config for now: name/base_url/api_key/model",
    "WEB Provider（联网服务）": "WEB provider (web services)",
    "model 填接口类型：bocha / tavily / brave / searxng（自建，可不填 Key）；对话里打开「智能搜索」后使用":
      "Set model to the API type: bocha / tavily / brave / searxng (self-hosted, key optional); used when Web search is on in a chat",
    "语音合成（占位）": "Text to speech (placeholder)",
    "语音合成暂未接入": "Text to speech isn't wired up yet",
    "对话模型": "Chat models",
    "语音识别": "Speech recognition",
    "翻译（配置占位）": "Translation (config only)",
    "联网服务（智能搜索用）": "Web services (for Web search)",
    "还没有大语言模型供应商": "No LLM providers yet",
    "还没有语音识别供应商": "No speech recognition providers yet",
    "还没有翻译供应商": "No translation providers yet",
    "还没有联网服务": "No web services yet",
    "已配置": "Configured",
    "待填 Key": "Key needed",
    "供应者 ": "Provider ",
    "删除该 provider": "Delete this provider",
    "接口": "Endpoint",
    "、": ", ",
    "类型": "Type",
    "模型": "Model",
    "填写 API Key": "Enter API key",
    "显示": "Show",
    "隐藏": "Hide",
    "编辑": "Edit",
    "粘贴": "Paste",
    "剪贴板为空或读取失败": "Clipboard is empty or unreadable",
    "确定使用剪贴板信息覆盖密钥？": "Replace the key with the clipboard contents?",
    "已粘贴": "Pasted",
    "粘贴 API Key": "Paste API key",
    "覆盖": "Replace",
    "粘贴失败": "Paste failed",
    "+ 添加供应商": "+ Add provider",
    "高级 JSON": "Advanced JSON",
    "暂无可用供应商预设": "No provider presets available",
    "保存配置": "Save config",
    "配置已保存": "Config saved",
    "JSON 格式错误": "Invalid JSON",
    "必须是 provider 数组": "Must be an array of providers",
    "Provider 配置（高级 JSON）": "Providers (advanced JSON)",
    "类别": "Type",
    "Provider 配置（JSON 数组）": "Providers (JSON array)",

    // Language setting (new)
    "界面语言": "Display language",
    "切换后界面会重新加载": "The app reloads to switch language",
  };

  var DICTS = { en: EN };

  /** The UI text for a Chinese source string; unknown strings pass through. */
  function t(text) {
    if (lang === "zh" || text == null) return text;
    var dict = DICTS[lang];
    if (Object.prototype.hasOwnProperty.call(dict, text)) return dict[text];
    return text;
  }

  var CJK = /[\u4e00-\u9fa5]/;
  var ATTRS = ["placeholder", "aria-label", "title", "alt"];

  /** Translates the static page once: text nodes and the attributes above. */
  function translatePage(root) {
    if (lang === "zh") return;
    document.documentElement.lang = lang;
    var walker = document.createTreeWalker(root || document.body, NodeFilter.SHOW_TEXT, null);
    var node;
    var nodes = [];
    while ((node = walker.nextNode())) if (CJK.test(node.nodeValue)) nodes.push(node);
    nodes.forEach(function (n) {
      var raw = n.nodeValue;
      var key = raw.trim().replace(/\s+/g, " ");
      var text = t(key);
      if (text !== key) n.nodeValue = raw.replace(raw.trim(), text);
    });
    (root || document.body).querySelectorAll("[placeholder],[aria-label],[title],[alt]").forEach(function (el) {
      ATTRS.forEach(function (name) {
        var value = el.getAttribute(name);
        if (value && CJK.test(value)) el.setAttribute(name, t(value.trim()));
      });
    });
  }

  /** Saves the language and reloads; the backend setting is written by the caller. */
  function setLanguage(next) {
    if (LANGS.indexOf(next) < 0 || next === lang) return;
    try { window.localStorage.setItem(STORE_KEY, next); } catch (e) {}
    // Reload only if the choice survives it; otherwise the page would come
    // back in the old language and reload again.
    if (stored() === next) window.location.reload();
  }

  App.t = t;
  App.lang = function () { return lang; };
  App.LANGS = LANGS;
  App.setLanguage = setLanguage;
  App.translatePage = translatePage;
  App.I18N_EN = EN;

  translatePage();
})(window.App = window.App || {});
