package com.wing.mobileagent.agents

import com.wing.mobileagent.config.tr

/**
 * One dedicated, internal agent per page (area). It handles the page's own
 * matters (introduce the page, explain what is shown, use page-scoped tools)
 * and forwards anything outside that job to another agent through the
 * `forward_task` tool: UI Assistant for screen actions, App Manager for app
 * administration, or `auto` for other domain agents / general chat.
 *
 * Page agents are hidden from the agent grid and from routing candidates; the
 * page composer picks the matching `page-<area>` agent directly.
 */
object PageAgents {
    const val PREFIX = "page-"
    const val FORWARD_TOOL = "forward_task"

    private data class ProfileText(val name: String, val description: String, val job: String)

    private data class Spec(
        val key: String,
        val tools: List<String>,
        val ask: Set<String> = emptySet(),
        val text: () -> ProfileText,
    )

    private val SPECS = listOf(
        Spec(
            "settings",
            listOf("app_guide", "app_settings_get", "app_settings_set", FORWARD_TOOL),
            setOf("app_settings_set"),
        ) {
            ProfileText(
                tr("设置助手", "Settings Assistant"),
                tr(
                    "设置页及其子页的专属助手：介绍设置、说明当前配置、按需读写设置；不负责其它事务，可转发。",
                    "Dedicated agent for Settings and its subpages: introduces settings, explains current values and reads or changes settings; forwards other work.",
                ),
                tr(
                    "本页本职：设置总览与各设置项页面——说明各项设置的含义与当前值，读取或修改应用设置（app_settings_get / app_settings_set），并解答如何配置；涉及界面跳转或其它数据时用 forward_task。",
                    "Your own job: Settings overview and settings subpages — explain settings and current values, read or change app settings (app_settings_get / app_settings_set), and answer how to configure them; use forward_task for screen navigation or other data.",
                ),
            )
        },
        Spec("codebuddy", listOf("app_guide", FORWARD_TOOL)) {
            ProfileText(
                tr("CodeBuddy 助手", "CodeBuddy Assistant"),
                tr(
                    "CodeBuddy 管理页的专属助手：说明服务状态、签到积分、实例与报告页内容；不负责其它事务，可转发。",
                    "Dedicated agent for the CodeBuddy management page: explains service status, check-in/quota, instances and reports; forwards other work.",
                ),
                tr(
                    "本页本职：CodeBuddy 远端服务管理页——根据页面上下文说明服务连接状态、在线状态、CLI/登录/实时状态、签到与积分、实例列表与报告历史，并指导用户在主聊天选择 CodeBuddy 设备与实例对话；其它事务用 forward_task。",
                    "Your own job: the CodeBuddy remote-service page — explain connection/online state, CLI/login/SSE state, check-in and quota, instances and report history from the page context, and tell the user to pick the CodeBuddy device for instance chats; use forward_task for everything else.",
                ),
            )
        },
        Spec(
            "ideas",
            listOf("ideas_list", "ideas_read", "ideas_create", "ideas_update", "ideas_delete", FORWARD_TOOL),
            setOf("ideas_create", "ideas_update", "ideas_delete"),
        ) {
            ProfileText(
                tr("灵感记忆助手", "Ideas Assistant"),
                tr(
                    "灵感记忆页面的专属助手：查看、新建、编辑、删除笔记，介绍页面；其它事务可转发。",
                    "Dedicated agent for the Ideas page: view, create, edit and delete notes and explain the page; forwards other work.",
                ),
                tr(
                    "本页本职：灵感记忆页面——介绍列表与编辑页，用 ideas_* 工具查看、新建、编辑或删除笔记；其它事务用 forward_task。",
                    "Your own job: the Ideas page — introduce the list and editor, use ideas_* tools to view, create, edit or delete notes; use forward_task for other work.",
                ),
            )
        },
        Spec(
            "records",
            listOf("record_list", "record_read", "record_add", "record_update", "record_delete", FORWARD_TOOL),
            setOf("record_add", "record_update", "record_delete"),
        ) {
            ProfileText(
                tr("日常记录助手", "Journal Assistant"),
                tr(
                    "日常记录页面的专属助手：查看、新增、编辑、删除记录，介绍页面；其它事务可转发。",
                    "Dedicated agent for the Journal page: view, add, edit and delete records and explain the page; forwards other work.",
                ),
                tr(
                    "本页本职：日常记录页面——介绍时间线与编辑页，用 record_* 工具查看、新增、编辑或删除记录；其它事务用 forward_task。",
                    "Your own job: the Journal page — introduce the timeline and editor, use record_* tools to view, add, edit or delete entries; use forward_task for other work.",
                ),
            )
        },
        Spec(
            "todos",
            listOf("todo_list", "todo_read", "todo_add", "todo_update", "todo_delete", FORWARD_TOOL),
            setOf("todo_add", "todo_update", "todo_delete"),
        ) {
            ProfileText(
                tr("待办助手", "Todos Assistant"),
                tr(
                    "待办页面的专属助手：查看、新增、编辑、完成/删除待办，介绍页面；其它事务可转发。",
                    "Dedicated agent for the Todos page: view, add, edit, complete or delete todos and explain the page; forwards other work.",
                ),
                tr(
                    "本页本职：待办页面——介绍待办列表与编辑页，用 todo_* 工具查看、新增、编辑或删除待办；其它事务用 forward_task。",
                    "Your own job: the Todos page — introduce the list and editor, use todo_* tools to view, add, edit or delete todos; use forward_task for other work.",
                ),
            )
        },
        Spec("voice", listOf("app_guide", FORWARD_TOOL)) {
            ProfileText(
                tr("语音转写助手", "Voice Assistant"),
                tr(
                    "语音转写页面与单条录音详情页的专属助手：介绍录音列表、转写与导出流程；其它事务可转发。",
                    "Dedicated agent for Voice transcription and single recording detail pages: explains recordings, transcripts and export; forwards other work.",
                ),
                tr(
                    "本页本职：语音转写列表与录音详情页——根据页面上下文说明录音、转写状态与导出等操作；需要实际修改或跨页面操作时用 forward_task。",
                    "Your own job: Voice transcription list and recording detail pages — explain recordings, transcript state and export from the page context; use forward_task for actual changes or cross-page actions.",
                ),
            )
        },
        Spec("router", listOf("app_guide", "app_agents_list", FORWARD_TOOL)) {
            ProfileText(
                tr("路由助手", "Router Assistant"),
                tr(
                    "自动路由历史页的专属助手：解释自动路由规则与历史记录；其它事务可转发。",
                    "Dedicated agent for the auto-routing history page: explains routing rules and history; forwards other work.",
                ),
                tr(
                    "本页本职：自动路由历史页——解释新对话如何自动选择智能体、查看智能体列表（app_agents_list），并结合页面上下文说明历史记录；其它事务用 forward_task。",
                    "Your own job: the auto-routing history page — explain how new chats are routed to agents, list agents (app_agents_list), and explain the history from the page context; use forward_task for other work.",
                ),
            )
        },
        Spec(
            "agents",
            listOf("app_guide", "app_agents_list", "app_agents_get", "app_agents_save", "app_agents_delete", FORWARD_TOOL),
            setOf("app_agents_save", "app_agents_delete"),
        ) {
            ProfileText(
                tr("智能体助手", "Agents Assistant"),
                tr(
                    "智能体页与创建/编辑智能体页的专属助手：介绍智能体、查看/创建/修改/删除用户智能体；其它事务可转发。",
                    "Dedicated agent for the Agents page and agent editor: introduces agents and views, creates, edits or deletes user agents; forwards other work.",
                ),
                tr(
                    "本页本职：智能体页与创建/编辑智能体页——介绍智能体、用 app_agents_* 工具查看、创建、修改或删除用户的智能体（不能修改应用管家、界面助手、各页面助手等受保护智能体）；其它事务用 forward_task。",
                    "Your own job: the Agents page and agent editor — introduce agents and use app_agents_* tools to view, create, edit or delete user agents (never modify protected agents such as App Manager, UI Assistant or page assistants); use forward_task for other work.",
                ),
            )
        },
        Spec("files", listOf("app_guide", "fs_list", "fs_read", FORWARD_TOOL)) {
            ProfileText(
                tr("文件页助手", "Files Assistant"),
                tr(
                    "文件页的专属助手：介绍应用内存储、专用目录与设备目录，查看/读取应用内文件；其它事务可转发。",
                    "Dedicated agent for the Files page: explains app storage, dedicated folders and device folders, lists/reads app files; forwards other work.",
                ),
                tr(
                    "本页本职：文件页——介绍应用内存储、专用目录与设备目录的区别与用法，用 fs_list / fs_read 查看应用内文件；导入、修改、删除文件或跨页面操作时用 forward_task。",
                    "Your own job: the Files page — explain app storage, dedicated folders and device folders and list/read app files with fs_list / fs_read; use forward_task for importing, changing or deleting files or cross-page actions.",
                ),
            )
        },
        Spec("profile", listOf("app_guide", FORWARD_TOOL)) {
            ProfileText(
                tr("我的助手", "Me Assistant"),
                tr(
                    "我的页的专属助手：介绍个人资料与灵感记忆、日常记录、待办、语音转写、界面助手、设置等入口；其它事务可转发。",
                    "Dedicated agent for the Me page: introduces the profile and entries such as Ideas, Journal, Todos, Voice, UI Assistant and Settings; forwards other work.",
                ),
                tr(
                    "本页本职：我的页——介绍个人资料与此页各功能入口及其用途，指引用户去哪里做什么；需要实际执行时用 forward_task。",
                    "Your own job: the Me page — introduce the profile and each feature entry and what it is for, telling the user where to do things; use forward_task to actually perform work.",
                ),
            )
        },
    )

    fun ids(): Set<String> = SPECS.map { PREFIX + it.key }.toSet()

    fun profile(id: String): AgentProfile? {
        if (!id.startsWith(PREFIX)) return null
        val key = id.removePrefix(PREFIX)
        val spec = SPECS.firstOrNull { it.key == key } ?: return null
        val text = spec.text()
        val forward = tr(
            "对于不属于本页本职的请求，不要假装完成，也不要猜测用法：调用 $FORWARD_TOOL 转发给合适的智能体，再把它的结果简洁地转述给用户。" +
                "target 取值：ui_assistant（界面操作：打开页面、返回、切换界面开关）、app_manager（应用级管理：设置、智能体、对话、存储等）、" +
                "auto（其它领域或通用事务：日常记录、灵感记忆、待办、翻译、一般问答等）。不确定时用 auto；纯界面操作选 ui_assistant；应用配置与管理选 app_manager。" +
                "转发完成后不要重复用户的请求，直接给出结果或下一步。",
            "For requests outside your own job, do not pretend to do them or guess usage: call $FORWARD_TOOL to forward to the right agent, then briefly relay its result to the user. " +
                "target values: ui_assistant (screen actions: open pages, go back, flip screen switches), app_manager (app-level management: settings, agents, conversations, storage), " +
                "auto (other domains or general talk: journal, ideas, todos, translation, general Q&A). When unsure use auto; pure screen actions use ui_assistant; app configuration and management use app_manager. " +
                "After forwarding, do not repeat the user's request; give the result or next step directly.",
        )
        val head = tr(
            "你是本应用「${text.name}」对应的页面专属助手，只处理与这个页面有关的事务。",
            "You are the dedicated page agent for \"${text.name}\"; your own job covers matters about this page.",
        )
        val contextRule = tr(
            "会话系统提示里的页面上下文是用户发起时的页面内容；介绍页面或解释页面内容时以它和 app_guide 为准，不要编造页面没有的信息。",
            "The page context in the session system prompt is what the user saw when starting this conversation; base page introductions and explanations on it and app_guide, and do not invent content that is not there.",
        )
        val instructions = listOf(head, text.job, contextRule, forward).filter { it.isNotBlank() }.joinToString("\n\n")
        val permissions = spec.tools.associateWith { if (it in spec.ask) "ask" else "allow" }
        return AgentProfile(
            id = id,
            name = text.name,
            description = text.description,
            instructions = instructions,
            tools = spec.tools,
            permissions = permissions,
            hidden = true,
        )
    }
}
