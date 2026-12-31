// The shared composer: @-mentions, agent chip, side-page sends and voice input.
// Part of the H5 app: scripts load in order and share window.App (see index.html).
(function (App) {
  "use strict";
  // From core.js (loaded first).
  var $ = App.$, call = App.call, nativeCall = App.nativeCall, placeholder = App.placeholder,
    setStatus = App.setStatus, showError = App.showError, state = App.state;

  /* ---------- 新对话：选择智能体 ---------- */

  // Each device remembers the agent last chosen for its new chats.
  var DEVICE_AGENTS_KEY = "ui.deviceAgents";
  var AGENT_NAMES_KEY = "ui.deviceAgentNames";
  var deviceAgents = {};
  var deviceAgentNames = {};
  try { deviceAgents = JSON.parse(localStorage.getItem(DEVICE_AGENTS_KEY)) || {}; } catch (e) {}
  try { deviceAgentNames = JSON.parse(localStorage.getItem(AGENT_NAMES_KEY)) || {}; } catch (e) {}
  function agentNameKey(device, kind) { return (device || "") + "::" + (kind || ""); }
  App.rememberAgentName = function (device, kind, name) {
    if (!kind || !name) return;
    deviceAgentNames[agentNameKey(device, kind)] = name;
    state.agentNames[kind] = name;
    try { localStorage.setItem(AGENT_NAMES_KEY, JSON.stringify(deviceAgentNames)); } catch (e) {}
  };
  App.cachedAgentName = function (device, kind) {
    return deviceAgentNames[agentNameKey(device, kind)] || "";
  };
  App.deviceAgentOf = function (fingerprint) {
    var fp = fingerprint || "";
    var remembered = deviceAgents[fp];
    if (remembered) return remembered;
    if (fp) return "chat";
    return App.chatSettings && App.chatSettings.newAgent === "main" ? "chat" : "auto";
  };
  App.hasRememberedDeviceAgent = function (fingerprint) { return !!deviceAgents[fingerprint || ""]; };
  // Called once the current device's agent.list has loaded: keeps a remembered
  // agent only when that device actually offers it.
  App.ensureDeviceAgent = function (device) {
    if (state.sessionId || state.messages.length) return;
    device = device === undefined ? App.pendingDeviceOr(state.sessionDevice || App.runtime.current || "") : device;
    if (App.isCodebuddyDevice && App.isCodebuddyDevice(device)) {
      var ids = (state.agents || []).map(function (a) { return a.id === "main" ? "chat" : a.id; });
      var wantedCb = App.deviceAgentOf(device);
      state.agentKind = ids.indexOf(wantedCb) >= 0 ? wantedCb : (ids[0] || "");
      state.sessionAgent = state.agentKind;
      if (ids.length) App.rememberDeviceAgent(device, state.agentKind);
      App.syncDataPageButton();
      App.syncAgentChip();
      return;
    }
    var wanted = App.deviceAgentOf(device);
    var fallback = device ? "chat" : "auto";
    var available = App.agentAvailable(wanted);
    state.agentKind = available ? wanted : fallback;
    state.sessionAgent = state.agentKind;
    // Never overwrite a device's remembered agent with a fallback caused by an
    // unavailable or not-yet-loaded agent.list.
    if (available) App.rememberDeviceAgent(device, state.agentKind);
    App.syncDataPageButton();
    App.syncAgentChip();
  };
  App.rememberDeviceAgent = function (fingerprint, kind) {
    if (!kind) return;
    deviceAgents[fingerprint || ""] = kind;
    try { localStorage.setItem(DEVICE_AGENTS_KEY, JSON.stringify(deviceAgents)); } catch (e) {}
  };

  function openAgentPicker() {
    App.closeOverlay();
    $("agent-picker-title").textContent = App.t("这个对话交给谁");
    // The agent list belongs to the device chip points at, which may still be
    // only pending while the conversation itself runs on another device.
    var targetDevice = App.pendingDeviceOr(state.sessionDevice || App.runtime.current || "");
    var isRemote = !!targetDevice;
    var load = isRemote && (targetDevice !== App.runtime.current || state.agentsDevice !== targetDevice)
      ? App.callOnDevice("agent.list", {}, targetDevice)
      : Promise.resolve(null);
    load.then(function (result) {
      var list = $("agent-picker-list");
      list.textContent = "";
      var agents = result
        ? ((result && result.main) ? [result.main] : []).concat((result && result.agents) || [])
        : state.agents;
      if (result) {
        state.agents = agents;
        state.agentsDevice = targetDevice;
      }
      var current = onChatPage()
        ? ((state.activeWorkspacePath || state.pendingWorkspacePath) ? "workspace" : state.agentKind)
        : state.sideAgent;
      var options = App.pickableAgentsFor(isRemote, agents);
      if (!options.length) {
        var empty = document.createElement("p");
        empty.className = "placeholder-note";
        empty.textContent = isRemote ? App.t("没有可用的智能体，请检查与电脑的连接") : App.t("暂无智能体");
        list.appendChild(empty);
        $("agent-picker").classList.remove("hidden");
        return;
      }
      options.forEach(function (agent) {
        var kind = agent.id === "main" ? "chat" : agent.id;
        var button = document.createElement("button");
        button.className = "agent-option" + (current === kind ? " active" : "");
        button.dataset.ui = "agent";
        button.dataset.uiKey = agent.id;
        button.innerHTML = '<svg class="icon agent-option-icon"><use/></svg>' +
          '<span class="agent-option-text"><span class="agent-option-name"></span><span class="agent-option-desc"></span></span>' +
          '<svg class="icon small agent-option-check"><use href="#i-check"/></svg>';
        button.querySelector(".agent-option-icon use").setAttribute("href", "#" + App.agentIcon(agent.id));
        button.querySelector(".agent-option-name").textContent = App.t(agent.name) || agent.id;
        var desc = button.querySelector(".agent-option-desc");
        if (agent.description) desc.textContent = App.firstSentence(App.t(agent.description));
        else desc.remove();
        button.onclick = function () {
          $("agent-picker").classList.add("hidden");
          setNewChatAgent(kind, agent.name);
        };
        list.appendChild(button);
      });
      $("agent-picker").classList.remove("hidden");
    }).catch(showError);
  }

  /* ---------- 输入框 @ 指定智能体 ---------- */

  function agentKindOf(agent) { return agent.id === "main" ? "chat" : agent.id; }

  /* The composer is shared by the main pages. On the chat page it talks to
     the open chat; on a side page (智能体/文件/我的) it always starts a new
     one, addressed to state.sideAgent, and on 文件 › 设备目录 bound to the
     folder being browsed. */
  var COMPOSER_TABS = ["agents", "cloud", "profile"];

  function onChatPage() { return state.page === "chat"; }

  // One dedicated page agent per page/tab area; its own job is that page and
  // it forwards other requests through the forward_task tool.
  var PAGE_AGENTS = {
    settings: "page-settings", "settings-item": "page-settings",
    codebuddy: "page-codebuddy", sysmgr: "page-sysmgr",
    ideas: "page-ideas", "ideas-editor": "page-ideas",
    records: "page-records", "record-editor": "page-records",
    todos: "page-todos", "todo-editor": "page-todos",
    voice: "page-voice", "voice-detail": "page-voice",
    router: "page-router", "create-agent": "page-agents",
    agents: "page-agents", cloud: "page-files", profile: "page-profile",
  };
  var PAGE_AGENT_NAMES = {
    "page-settings": App.t("设置助手"), "page-codebuddy": App.t("CodeBuddy 助手"),
    "page-sysmgr": App.t("SysMgr 助手"),
    "page-ideas": App.t("灵感记忆助手"), "page-records": App.t("日常记录助手"),
    "page-todos": App.t("待办助手"), "page-voice": App.t("语音转写助手"),
    "page-router": App.t("路由助手"), "page-agents": App.t("智能体助手"),
    "page-files": App.t("文件页助手"), "page-profile": App.t("我的助手"),
  };
  function pageAgentIdForCurrent() {
    if (onChatPage() || state.page === "talk-chat") return "";
    var key = state.page || state.tab;
    return PAGE_AGENTS[key] || "";
  }
  App.pageAgentName = function (id) {
    return PAGE_AGENT_NAMES[id] || "";
  };

  function pageRoot() { return state.page ? document.getElementById(state.page + "-page") : null; }

  function currentPageTitle() {
    var root = pageRoot();
    if (!root) return "";
    var title = root.querySelector(".topbar-title");
    return title ? String(title.textContent || "").trim() : "";
  }

  function pageDescription(page, title) {
    switch (page) {
      case "settings": return App.t("应用设置总览页：Provider 配置、数据、身份/联系人/群组/中继、语言与外观、连接（电脑、SSH、ADB、文件、对外服务）及关于/使用指南。");
      case "settings-item": return App.t("设置项子页「") + title + App.t("」；设置项 id 为 ") + (state.currentItem || "");
      case "codebuddy": return App.t("CodeBuddy 远端服务管理页；可查看服务状态、签到与积分、管理实例、查看报告历史，与实例对话在主聊天选择 CodeBuddy 设备进行。");
      case "sysmgr": return App.t("SysMgr 提议页：查看、讨论并用设备密钥签名批准/拒绝服务器安全提议。");
      case "ideas": return App.t("灵感记忆列表页：查看、新建、编辑与删除笔记。");
      case "ideas-editor": return App.t("灵感记忆笔记编辑页。");
      case "records": return App.t("日常记录时间线页。");
      case "record-editor": return App.t("日常记录编辑页。");
      case "todos": return App.t("待办列表页。");
      case "todo-editor": return App.t("待办编辑页。");
      case "voice": return App.t("语音转写列表页：录音记录与转写。");
      case "voice-detail": return App.t("单条录音详情与转写页。");
      case "router": return App.t("自动路由历史页：查看新对话被自动交给哪个智能体。");
      case "create-agent": return App.t("创建/编辑智能体页。");
      default: return App.t("应用内页面。");
    }
  }

  function tabDescription(tab) {
    if (tab === "agents") return App.t("智能体页：浏览和选择智能体。");
    if (tab === "cloud") return App.t("文件页：浏览应用内存储、专用目录与设备目录。");
    if (tab === "profile") return App.t("我的页：个人资料与功能入口（灵感记忆、日常记录、待办、语音转写、界面助手、设置等）。");
    return App.t("应用内页面。");
  }

  // What the conversation started from a management page should know about it:
  // the page identity plus a short excerpt of what is currently on screen.
  function currentPageContext() {
    var page = state.page;
    if (page === "chat" || page === "talk-chat") return "";
    var tab = page ? "" : state.tab;
    if (!page && !tab) return "";
    var root = page ? pageRoot() : document.getElementById(tab + "-tab");
    var title = "";
    if (root) {
      var titleEl = root.querySelector(".topbar-title");
      title = titleEl ? String(titleEl.textContent || "").trim() : "";
    }
    var key = page || ("tab-" + tab);
    var extra = "";
    if (page === "codebuddy" && App.codebuddyCurrentTab) {
      extra = App.codebuddyCurrentTab() === "reports" ? App.t("当前页签：报告") : App.t("当前页签：实例");
    }
    var excerpt = "";
    if (root) {
      var parts = [];
      Array.prototype.forEach.call(root.children, function (child) {
        if (!child || child.classList.contains("page-topbar") || child.classList.contains("hidden")) return;
        var text = String(child.innerText || child.textContent || "").replace(/\s+/g, " ").trim();
        if (text) parts.push(text);
      });
      excerpt = parts.join(" | ");
      if (excerpt.length > 1500) excerpt = excerpt.slice(0, 1500) + "…";
    }
    var lines = [App.t("页面：") + (title || key) + " (" + key + ")"];
    if (extra) lines.push(extra);
    lines.push(App.t("说明：") + (page ? pageDescription(page, title) : tabDescription(tab)));
    if (excerpt) lines.push(App.t("页面当前内容摘录：") + excerpt);
    return lines.join("\n");
  }
  App.currentPageContext = currentPageContext;

  // The shared bottom composer is available on nearly every page. Pages with
  // their own input (talk-chat, CodeBuddy chat) opt out; sending elsewhere
  // starts a new conversation with the routed local agent (App Manager /
  // UI Assistant / any agent).
  function composerVisible() {
    if (onChatPage()) return true;
    if (state.page) {
      if (state.page === "talk-chat") return false;
      return true;
    }
    return COMPOSER_TABS.indexOf(state.tab) >= 0;
  }

  var lastComposerPageKey = null;
  function syncComposer() {
    var pageKey = sidePageKey();
    if (pageKey !== lastComposerPageKey) {
      lastComposerPageKey = pageKey;
      state.sideAgent = "auto";
    }
    if (state.sideChat && state.sideChat.pageKey !== pageKey) closeSideChat();
    var show = composerVisible();
    $("composer").classList.toggle("hidden", !show);
    $("composer").classList.toggle("side", !onChatPage());
    $("composer").classList.toggle("no-tools", false);
    $("input-textarea").placeholder = App.t("说点什么");
    syncSearchToggle();
    App.syncSendButton();
    syncComposerStrip();
    renderMentionList();
  }

  // The folder a side-page message is bound to: the active device folder,
  // while 文件 › 设备目录 is on screen.
  function composerFolder() {
    if (onChatPage() || state.page || state.tab !== "cloud" || state.cloudSub !== "device") return null;
    return state.deviceAuthorized ? state.activeDeviceEntry : null;
  }

  function composerIsNew() {
    return !onChatPage() || (!state.sessionId && !state.messages.length && !state.busy);
  }

  function composerAgent() {
    if (onChatPage()) return state.agentKind;
    if (!state.sideAgent || state.sideAgent === "auto") {
      return pageAgentIdForCurrent() || state.sideAgent || "auto";
    }
    return state.sideAgent;
  }

  // Start the new chat a side-page message asked for, then send it there.
  function sidePageKey() {
    if (!state.page) return "tab:" + state.tab;
    return "page:" + state.page + (state.page === "settings-item" ? ":" + (state.currentItem || "") : "");
  }

  function closeSideChat() {
    var chat = state.sideChat;
    state.sideChat = null;
    if (chat && chat.busy && chat.callId && App.stopCall) {
      try { App.stopCall(chat.callId); } catch (e) {}
    }
    var panel = $("side-chat-panel");
    if (panel) panel.classList.add("hidden");
    var log = $("side-chat-log");
    if (log) log.textContent = "";
  }
  App.closeSideChat = closeSideChat;

  function sideAgentNameFor(kind) {
    return App.pageAgentName(kind) || App.agentTitle(kind) || App.t("智能体");
  }

  function freshSideChat(key) {
    var agentId = pageAgentIdForCurrent();
    return {
      pageKey: key, sessionId: null, agentKind: agentId, agentName: sideAgentNameFor(agentId) || App.t("新对话"),
      messages: [], busy: false, callId: null, renderPending: false,
      historyOpen: false, historyItems: [], historyLoading: false,
    };
  }

  function openSideChat() {
    var key = sidePageKey();
    if (!state.sideChat || state.sideChat.pageKey !== key) state.sideChat = freshSideChat(key);
    var panel = $("side-chat-panel");
    if (panel) panel.classList.remove("hidden");
    return state.sideChat;
  }

  function sideMessagesFromTrajectory(turns) {
    var messages = [];
    (turns || []).forEach(function (turn) {
      (turn.steps || []).forEach(function (step) {
        var calls = step.calls || [];
        (step.messages || []).forEach(function (m) {
          if (m.role === "user") {
            if (m.source !== undefined && m.source !== "user") return;
            messages.push({ role: "user", content: m.content || "" });
          } else if (m.role === "assistant") {
            var tools = [];
            calls.forEach(function (c) { if (c.reply_id == null || c.reply_id === m.id) tools.push(c.name || ""); });
            if (String(m.content || "").trim() || String(m.thought || "").trim() || tools.length) {
              messages.push({ role: "assistant", content: m.content || "", thought: m.thought || "", tools: tools, done: true });
            }
          }
        });
      });
    });
    return messages;
  }

  function renderSideChat() {
    var chat = state.sideChat;
    if (!chat) return;
    var panel = $("side-chat-panel");
    if (panel) panel.classList.remove("hidden");
    var title = $("side-chat-title");
    if (title) title.textContent = chat.agentName || App.t("新对话");
    var hist = $("side-chat-history");
    var log = $("side-chat-log");
    if (hist) hist.classList.toggle("hidden", !chat.historyOpen);
    if (log) log.classList.toggle("hidden", !!chat.historyOpen);
    if (chat.historyOpen && hist) {
      hist.textContent = "";
      if (chat.historyLoading) {
        hist.appendChild(el("p", "placeholder-note side-chat-empty", "…"));
        return;
      }
      if (!chat.historyItems.length) {
        hist.appendChild(el("p", "placeholder-note side-chat-empty", App.t("暂无历史会话")));
        return;
      }
      chat.historyItems.forEach(function (row) {
        var item = el("button", "side-chat-history-item", "");
        item.type = "button";
        item.dataset.ui = "side-chat-history-item";
        item.dataset.uiKey = String(row.id);
        var name = el("span", "side-chat-history-title", row.name || App.t("未命名会话"));
        var time = el("span", "side-chat-history-time", String(row.updated_at || "").replace("T", " ").slice(0, 16));
        item.appendChild(name);
        item.appendChild(time);
        item.onclick = function () { loadSideChatSession(row); };
        hist.appendChild(item);
      });
      return;
    }
    if (!log) return;
    var prev = log.scrollTop;
    var atBottom = log.scrollHeight - prev - log.clientHeight < 48;
    log.textContent = "";
    if (!chat.messages.length) {
      log.appendChild(el("p", "placeholder-note side-chat-empty", App.t("新对话，输入问题开始…")));
    }
    chat.messages.forEach(function (m) {
      var node = document.createElement("div");
      node.className = "side-chat-msg " + m.role;
      node.dataset.ui = "side-chat-msg";
      if (m.role === "user") {
        node.textContent = m.content || "";
      } else {
        if (m.thought) {
          var th = document.createElement("div");
          th.className = "side-chat-thought";
          th.textContent = m.thought;
          node.appendChild(th);
        }
        (m.tools || []).forEach(function (tool) {
          var line = document.createElement("div");
          line.className = "side-chat-tools";
          line.textContent = App.t("工具") + " " + tool;
          node.appendChild(line);
        });
        var body = document.createElement("div");
        body.className = "side-chat-text";
        body.textContent = m.content || (m.done ? "" : "…");
        node.appendChild(body);
      }
      log.appendChild(node);
    });
    if (atBottom) log.scrollTop = log.scrollHeight;
    else log.scrollTop = prev;
  }

  function el(tag, className, text) {
    var node = document.createElement(tag);
    node.className = className || "";
    if (text != null) node.textContent = text;
    return node;
  }

  function loadSideChatSessions() {
    var chat = openSideChat();
    var agentId = pageAgentIdForCurrent();
    chat.historyOpen = true;
    chat.historyLoading = true;
    chat.historyItems = [];
    renderSideChat();
    if (!agentId) {
      chat.historyLoading = false;
      renderSideChat();
      return Promise.resolve();
    }
    return App.callOnDevice("session.list", {}, "").then(function (rows) {
      if (state.sideChat !== chat) return;
      var list = (rows || []).filter(function (row) {
        return !row.deleted_at && row.profile_id === agentId;
      });
      list.sort(function (a, b) { return String(b.updated_at || "").localeCompare(String(a.updated_at || "")); });
      chat.historyItems = list;
      chat.historyLoading = false;
      renderSideChat();
    }).catch(function (error) {
      if (state.sideChat !== chat) return;
      chat.historyLoading = false;
      renderSideChat();
      showError(error);
    });
  }

  App.openSideChatHistory = function () {
    openSideChat();
    return loadSideChatSessions();
  };
  App.toggleSideChatHistory = function () {
    var chat = openSideChat();
    if (chat.historyOpen) {
      chat.historyOpen = false;
      renderSideChat();
    } else {
      loadSideChatSessions();
    }
  };
  App.newSideChat = function () {
    if (state.sideChat && state.sideChat.busy && state.sideChat.callId && App.stopCall) {
      try { App.stopCall(state.sideChat.callId); } catch (e) {}
    }
    state.sideChat = freshSideChat(sidePageKey());
    renderSideChat();
    var area = $("input-textarea");
    if (area) area.focus();
  };

  function loadSideChatSession(row) {
    var chat = openSideChat();
    chat.historyLoading = true;
    renderSideChat();
    App.callOnDevice("session.trajectory", { session_id: row.id }, "").then(function (turns) {
      if (state.sideChat !== chat) return;
      chat.historyLoading = false;
      chat.historyOpen = false;
      chat.sessionId = Number(row.id);
      chat.agentKind = row.profile_id || pageAgentIdForCurrent();
      chat.agentName = sideAgentNameFor(chat.agentKind);
      chat.messages = sideMessagesFromTrajectory(turns || []);
      chat.busy = false;
      chat.callId = null;
      renderSideChat();
    }).catch(function (error) {
      if (state.sideChat !== chat) return;
      chat.historyLoading = false;
      renderSideChat();
      showError(error);
    });
  }

  function scheduleSideChatRender(chat) {
    if (chat.renderPending) return;
    chat.renderPending = true;
    window.requestAnimationFrame(function () {
      chat.renderPending = false;
      if (state.sideChat === chat) renderSideChat();
    });
  }

  function sideChatEvent(chat, event, assistant) {
    if (state.sideChat !== chat || !event || !event.type) return;
    if (event.type === "routed") {
      if (event.agentId && event.agentId !== "operator") {
        if (event.sessionId != null) chat.sessionId = Number(event.sessionId);
        chat.agentKind = event.agentId === "main" ? "chat" : event.agentId;
        if (event.name) chat.agentName = App.t(event.name) || event.name;
        if (event.sessionId != null) App.loadSessions().catch(function () {});
      }
      scheduleSideChatRender(chat);
      return;
    }
    if (event.type === "reasoning") { assistant.thought += event.delta || ""; scheduleSideChatRender(chat); return; }
    if (event.type === "token") { assistant.content += event.delta || ""; scheduleSideChatRender(chat); return; }
    if (event.type === "tool_call") {
      if (event.name) assistant.tools.push(event.name);
      scheduleSideChatRender(chat);
      return;
    }
    if (event.type === "tool_calls") {
      (event.calls || []).forEach(function (c) {
        var name = c && c.function && c.function.name;
        if (name) assistant.tools.push(name);
      });
      scheduleSideChatRender(chat);
    }
  }

  // A management-page conversation runs inside the page (like the UI
  // Assistant): the page stays visible, the panel above the composer streams
  // the replies, and nothing jumps into the main chat. An Operator route runs
  // as a UI command on the current page instead.
  function startSideChat(kind, text, pageContext) {
    var chat = openSideChat();
    if (chat.busy) { placeholder(App.t("当前对话还在进行，请稍后")); return; }
    var input = $("input-textarea");
    if (input) { input.value = ""; updateComposerFromInput(); }
    chat.historyOpen = false;
    if (!chat.sessionId) {
      chat.agentKind = kind;
      chat.agentName = sideAgentNameFor(kind);
    }
    var assistant = { role: "assistant", content: "", thought: "", tools: [], done: false };
    chat.messages.push({ role: "user", content: text });
    chat.messages.push(assistant);
    chat.busy = true;
    renderSideChat();

    var newSession = !chat.sessionId;
    var prepare = Promise.resolve();
    if (newSession && kind !== "auto") {
      prepare = call("session.create", { payload: { name: text.slice(0, 40), profile_id: kind === "chat" ? "main" : kind } }).then(function (row) {
        chat.sessionId = Number(row.id);
        chat.agentKind = kind;
        chat.agentName = App.agentTitle(kind) || App.t(kind) || App.t("智能体");
      });
    }
    prepare.then(function () {
      var params = { messages: [{ role: "user", content: text }] };
      if (chat.sessionId) params.sessionId = chat.sessionId;
      else if (kind === "auto") params.agentId = "auto";
      else params.agentId = kind === "chat" ? "main" : kind;
      if (newSession && pageContext) params.pageContext = pageContext;
      if (newSession && kind === "auto" && App.accepts("chat.send", "uiCommands")) params.uiCommands = true;
      var callId = App.makeId();
      chat.callId = callId;
      return call("chat.send", params, function (event) { sideChatEvent(chat, event, assistant); }, callId);
    }).then(function (result) {
      if (state.sideChat !== chat) return;
      if (result && result.uiCommand) {
        var command = result.text || text;
        chat.busy = false;
        closeSideChat();
        App.runUiCommand(command);
        return;
      }
      assistant.done = true;
      chat.busy = false;
      if (result && result.error) {
        assistant.content = (assistant.content ? assistant.content + "\n\n" : "") + App.t("[调用失败] ") + result.error;
      } else if (result && typeof result.content === "string" && !assistant.content) {
        assistant.content = result.content;
      }
      renderSideChat();
      App.loadSessions().catch(function () {});
    }).catch(function (error) {
      if (state.sideChat !== chat) return;
      assistant.done = true;
      chat.busy = false;
      assistant.content = (assistant.content ? assistant.content + "\n\n" : "") + App.t("[调用失败] ") + ((error && error.message) || "");
      renderSideChat();
      showError(error);
    });
  }

  function sendFromSidePage() {
    var text = $("input-textarea").value.trim();
    if (!text) return;
    var kind = composerAgent();
    var folder = composerFolder();
    var pageContext = currentPageContext();
    // Non-main views keep the conversation inside the page (a folder-bound
    // 文件 › 设备目录 chat still opens the main chat with that folder).
    if (state.page || !folder) {
      if (kind === "operator" && !folder) {
        $("input-textarea").value = "";
        updateComposerFromInput();
        App.runUiCommand(text);
        return;
      }
      if (App.isRemote()) {
        App.activateDevice("").then(function () { startSideChat(kind, text, pageContext); }).catch(showError);
      } else {
        startSideChat(kind, text, pageContext);
      }
      return;
    }
    if (state.busy) { placeholder(App.t("当前对话还在进行，请稍后")); return; }
    state.sideAgent = "auto";
    var started = Promise.resolve();
    started.then(function () {
      return folder
        ? App.newSessionForWorkspace(folder.path, folder.name || folder.path)
        : Promise.resolve(App.newSession() || true);
    }).then(function (ok) {
      if (!ok) { $("input-textarea").value = text; updateComposerFromInput(); return; }
      // "auto" means the new-chat default, which the setting may make main.
      if (!folder && kind !== "auto") setNewChatAgent(kind);
      $("input-textarea").value = text;
      App.send();
    });
  }

  /* 智能搜索: per chat, on the chat page; needs a search service configured. */

  function syncSearchToggle() {
    var on = !!state.search;
    var row = $("smart-search-toggle");
    row.classList.toggle("active", on);
    row.setAttribute("aria-pressed", on ? "true" : "false");
  }

  function toggleSearch() {
    if (state.search) { state.search = false; syncSearchToggle(); return; }
    call("config.providers.get", { type: "web" }).then(function (result) {
      var usable = ((result && result.providers) || []).some(function (p) {
        var kind = String(p.model || p.name || "").toLowerCase();
        return p.base_url && (kind === "searxng" || (p.api_key && p.api_key.trim()));
      });
      if (!usable) {
        placeholder(App.t("先添加一个联网服务并填写 API Key"));
        App.openSettingsItem("provider", "web");
        return;
      }
      state.search = true;
      syncSearchToggle();
    }).catch(showError);
  }

  // Who answers an unsent new chat; a started conversation keeps its agent.
  // The choice is remembered for the device the chip currently points at.
  function setNewChatAgent(kind, name) {
    var device = App.pendingDeviceOr(state.sessionDevice || App.runtime.current || "");
    App.rememberDeviceAgent(device, kind);
    if (name) App.rememberAgentName(device, kind, App.t(name) || name);
    if (!onChatPage()) {
      if (state.sideChat && state.sideChat.sessionId) closeSideChat();
      state.sideAgent = kind;
      syncComposerStrip();
      return;
    }
    if (state.sessionId || state.messages.length) {
      if (!state.pendingAgentSwitch && !App.hasPendingDevice()) state.sessionAgent = state.agentKind;
      state.pendingAgentSwitch = App.hasPendingDevice()
        ? kind
        : (kind === state.sessionAgent ? "" : kind);
    }
    state.agentKind = kind;
    App.syncDataPageButton();
    syncComposerStrip();
    App.persistUI();
  }

  var maxViewportHeight = 0;
  var keyboardOpen = false;

  function checkKeyboard() {
    var vv = window.visualViewport;
    var height = Math.min(window.innerHeight || 0, vv && vv.height ? vv.height : Infinity);
    if (height > maxViewportHeight) maxViewportHeight = height;
    var open = maxViewportHeight > 0 && maxViewportHeight - height > 120;
    if (open === keyboardOpen) return;
    keyboardOpen = open;
    syncComposerStrip();
  }

  function isTypingElement(node) {
    if (!node || !node.tagName) return false;
    var tag = node.tagName;
    return tag === "TEXTAREA" || tag === "INPUT" || node.isContentEditable === true;
  }

  // While the IME is up, the first tap outside the composer only dismisses the
  // keyboard: the tap never reaches buttons or other controls underneath it.
  // A scroll gesture (moved beyond 10px) is left alone.
  var keyboardTapGuard = null;
  var suppressClickUntil = 0;
  function bindKeyboardDismissGuard() {
    document.addEventListener("touchstart", function (e) {
      if (e.touches.length !== 1) return;
      var active = document.activeElement;
      if (!keyboardOpen && !isTypingElement(active)) return;
      var target = e.target;
      if (!target || !target.closest) return;
      if (target.closest("#composer") || target.closest("input, textarea, select, [contenteditable='true']")) return;
      keyboardTapGuard = { x: e.touches[0].clientX, y: e.touches[0].clientY };
    }, { capture: true, passive: true });
    document.addEventListener("touchmove", function (e) {
      if (!keyboardTapGuard || !e.touches[0]) return;
      if (Math.abs(e.touches[0].clientX - keyboardTapGuard.x) > 10 ||
          Math.abs(e.touches[0].clientY - keyboardTapGuard.y) > 10) {
        keyboardTapGuard = null;
      }
    }, { capture: true, passive: true });
    document.addEventListener("touchend", function (e) {
      if (!keyboardTapGuard) return;
      keyboardTapGuard = null;
      suppressClickUntil = Date.now() + 600;
      var active = document.activeElement;
      if (isTypingElement(active) && active.blur) active.blur();
      if (e.cancelable) e.preventDefault();
    }, { capture: true, passive: false });
    document.addEventListener("touchcancel", function () { keyboardTapGuard = null; }, { capture: true, passive: true });
    document.addEventListener("click", function (e) {
      if (Date.now() < suppressClickUntil) {
        e.preventDefault();
        e.stopPropagation();
      }
    }, true);
  }

  function bindComposerKeyboard() {
    if (window.addEventListener) window.addEventListener("resize", checkKeyboard);
    if (window.visualViewport && window.visualViewport.addEventListener) {
      window.visualViewport.addEventListener("resize", checkKeyboard);
    }
    bindKeyboardDismissGuard();
    checkKeyboard();
  }

  function syncComposerStrip() {
    var folder = composerFolder();
    var localSide = !onChatPage() && state.page !== "talk-chat";
    var shownDevice = localSide ? "" : App.pendingDeviceOr(state.sessionDevice || App.runtime.current || "");
    var shown = App.deviceOf(shownDevice);
    var remote = !shown.local;
    var codebuddyRuntime = remote && App.isCodebuddyDevice && App.isCodebuddyDevice(shownDevice);
    // CodeBuddy instances carry their own server-side workspace; its cwd is
    // not a folder bound to this phone (that would show the Files agent).
    var boundPath = onChatPage() && !codebuddyRuntime ? (state.activeWorkspacePath || state.pendingWorkspacePath) : "";
    var label = "";
    var showAgent = true;
    if (folder) {
      label = App.t("在「") + (folder.name || folder.path) + App.t("」中 · ") + App.agentTitle("workspace");
    } else if (showAgent) {
      var agent = boundPath ? "workspace" : (composerIsNew() ? composerAgent() : state.agentKind);
      label = !agent || agent === "auto" ? App.t("自动选择")
        : agent === "chat" ? App.t("主智能体")
        : App.agentTitle(agent) || App.t("智能体");
    }
    $("strip-agent-btn").classList.toggle("hidden", !showAgent || !label);
    $("strip-agent-label").textContent = label;

    var folderStatus = $("strip-folder-status");
    var localFolder = !remote && boundPath;
    folderStatus.classList.toggle("hidden", !localFolder);
    if (localFolder) folderStatus.textContent = App.t("目录 · ") + App.workspaceNameForPath(localFolder);

    var workspaceBtn = $("strip-workspace-btn");
    workspaceBtn.classList.toggle("hidden", !remote || codebuddyRuntime);
    if (remote && !codebuddyRuntime) {
      $("strip-workspace-label").textContent =
        App.remoteWorkspaceName(App.remoteWorkspaceId()) || App.t("电脑上还没有工作区");
      workspaceBtn.disabled = !!state.sessionId;
    }

    var pageChip = $("strip-page-chip");
    if (pageChip) {
      pageChip.classList.toggle("hidden", !localSide);
      if (localSide) $("strip-page-label").textContent = currentPageTitle() || App.t("当前页面");
    }
    var historyChip = $("strip-page-history");
    if (historyChip) historyChip.classList.toggle("hidden", !localSide);
    $("composer-strip").classList.toggle("side-context", localSide);
    var deviceChip = $("strip-device-chip");
    deviceChip.classList.toggle("hidden", localSide);
    var banner = $("runtime-banner");
    var offline = !!banner && !banner.classList.contains("hidden");
    deviceChip.classList.toggle("offline", offline);
    deviceChip.querySelector("use").setAttribute("href", shown.codebuddy ? "#i-cloud" : remote ? "#i-desktop" : "#i-phone");
    $("strip-device-label").textContent = (shown.codebuddy ? "CodeBuddy" : remote ? App.t("远程") : App.t("本机")) +
      (offline ? " " + App.t("未连接") : "");

    var collapsed = !!state.composerStripCollapsed;
    var hasItems = (pageChip && !pageChip.classList.contains("hidden")) ||
      !folderStatus.classList.contains("hidden") ||
      !workspaceBtn.classList.contains("hidden") || !deviceChip.classList.contains("hidden");
    $("composer-strip").classList.toggle("hidden", !(hasItems && !collapsed && !keyboardOpen));

    $("composer").classList.toggle("keyboard-open", keyboardOpen);
    var plus = $("plus-btn");
    plus.classList.toggle("hidden", keyboardOpen);
    plus.querySelector("use").setAttribute("href", collapsed ? "#i-plus" : "#i-close");
    var plusLabel = collapsed ? App.t("展开工具条") : App.t("收起工具条");
    plus.setAttribute("aria-label", plusLabel);
    plus.title = plusLabel;
    syncPendingChatHint();
  }

  function pendingAgentLabel(kind) {
    if (kind === "auto" || !kind) return App.t("自动选择");
    if (kind === "chat") return App.t("主智能体");
    return App.agentTitle(kind) || App.t("智能体");
  }

  function syncPendingChatHint() {
    var hint = $("pending-chat-hint");
    if (!hint) return;
    var show = onChatPage() && !!(App.hasPendingDevice() || state.pendingAgentSwitch);
    hint.classList.toggle("hidden", !show);
    if (!show) return;
    var device = App.deviceOf(App.pendingDeviceOr(state.sessionDevice || App.runtime.current || ""));
    var agent = pendingAgentLabel(state.pendingAgentSwitch || state.agentKind);
    $("pending-chat-text").textContent = App.t("下一条消息将开新会话") + " · " + device.name + " · " + agent;
  }

  function cancelPendingChat() {
    if (!App.hasPendingDevice() && !state.pendingAgentSwitch) return;
    state.pendingDeviceSwitch = null;
    state.pendingAgentSwitch = "";
    if (state.sessionAgent) state.agentKind = state.sessionAgent;
    App.syncDataPageButton();
    syncComposerStrip();
  }

  function setComposerStripCollapsed(on) {
    state.composerStripCollapsed = !!on;
    syncComposerStrip();
    App.persistUI();
  }

  function toggleComposerStrip() {
    setComposerStripCollapsed(!state.composerStripCollapsed);
  }

  function findAgent(token) {
    var t = token.toLowerCase();
    var all = App.pickableAgents();
    for (var i = 0; i < all.length; i++) {
      if (all[i].id.toLowerCase() === t || (all[i].name || "").toLowerCase() === t ||
        (App.t(all[i].name) || "").toLowerCase() === t) return all[i];
    }
    return null;
  }

  // "@query" alone in an unsent new chat's input lists the matching agents.
  function currentMention() {
    if (!composerIsNew() || composerFolder() || (onChatPage() && state.pendingWorkspacePath)) return null;
    var m = /^@(\S*)$/.exec($("input-textarea").value);
    return m ? m[1].toLowerCase() : null;
  }

  function renderMentionList() {
    var box = $("mention-list");
    var q = currentMention();
    var options = q == null ? [] : App.pickableAgents().filter(function (a) {
      return !q || a.id.toLowerCase().indexOf(q) === 0 || (a.name || "").toLowerCase().indexOf(q) >= 0 ||
        (App.t(a.name) || "").toLowerCase().indexOf(q) >= 0;
    });
    box.textContent = "";
    box.classList.toggle("hidden", !options.length);
    options.forEach(function (agent) {
      var item = document.createElement("button");
      item.className = "mention-item";
      item.dataset.ui = "agent";
      item.dataset.uiKey = agent.id;
      var name = document.createElement("b");
      name.textContent = App.t(agent.name) || agent.id;
      var desc = document.createElement("span");
      desc.textContent = agent.description || "";
      item.appendChild(name);
      item.appendChild(desc);
      item.onclick = function () {
        $("input-textarea").value = "";
        setNewChatAgent(agentKindOf(agent));
        updateComposerFromInput();
        $("input-textarea").focus();
      };
      box.appendChild(item);
    });
  }

  /* ---------- 输入区三态 ---------- */

  function setComposerMode(mode) {
    state.composerMode = mode;
    var node = $("composer");
    node.classList.remove("mode-normal", "mode-content");
    node.classList.add("mode-" + mode);
  }

  function updateExpandButton() {
    var area = $("input-textarea");
    var style = window.getComputedStyle(area);
    var line = parseFloat(style.lineHeight) || 24;
    var pad = (parseFloat(style.paddingTop) || 0) + (parseFloat(style.paddingBottom) || 0);
    var lines = Math.floor((area.scrollHeight - pad) / line + 0.001);
    var expanded = $("composer").classList.contains("expanded");
    $("input-expand-btn").classList.toggle("hidden", !expanded && lines < 3);
  }

  function autoResizeInput() {
    var area = $("input-textarea");
    if ($("composer").classList.contains("expanded")) area.style.height = "";
    else {
      area.style.height = "auto";
      area.style.height = Math.max(44, Math.min(area.scrollHeight, 120)) + "px";
    }
    updateExpandButton();
  }

  function setInputExpanded(on) {
    $("composer").classList.toggle("expanded", !!on);
    var btn = $("input-expand-btn");
    var label = on ? App.t("折叠输入区") : App.t("展开输入区");
    btn.querySelector("use").setAttribute("href", on ? "#i-chevron" : "#i-expand");
    btn.setAttribute("aria-label", label);
    btn.title = label;
    autoResizeInput();
  }

  function updateComposerFromInput() {
    var hasText = $("input-textarea").value.trim().length > 0;
    var mode = hasText ? "content" : "normal";
    if (state.composerMode !== mode) setComposerMode(mode);
    autoResizeInput();
    renderMentionList();
    App.persistUI();
  }

  function hasRecordPermission() {
    return !!(window.Agent && window.Agent.recordPermission && window.Agent.recordPermission());
  }

  function setVoiceStatus(text) {
    var on = !!text;
    $("input-wrap").classList.toggle("transcribing", on);
    $("input-voice-status").classList.toggle("hidden", !on);
    if (on) $("input-voice-status-text").textContent = text;
    $("input-textarea").readOnly = on;
  }

  var LONG_PRESS_MS = 450;
  var CANCEL_SLIDE_PX = 80;   // slide this far up from the press point to arm "cancel"
  var MIN_RECORD_MS = 700;    // shorter than this is treated as a slip, not speech

  /* Hold-to-talk overlay: a timer while recording; sliding up arms cancel
     (red, "release to cancel"), sliding back down disarms it. */
  var voiceTimer = null;

  function showVoiceOverlay() {
    var started = Date.now();
    state.voiceStartedAt = started;
    setVoiceCancel(false);
    $("voice-timer").textContent = "0:00";
    $("voice-overlay").classList.remove("hidden");
    $("input-wrap").classList.add("recording");
    if (voiceTimer) clearInterval(voiceTimer);
    voiceTimer = setInterval(function () {
      var s = Math.floor((Date.now() - started) / 1000);
      $("voice-timer").textContent = Math.floor(s / 60) + ":" + ("0" + (s % 60)).slice(-2);
    }, 250);
  }

  function hideVoiceOverlay() {
    if (voiceTimer) { clearInterval(voiceTimer); voiceTimer = null; }
    $("voice-overlay").classList.add("hidden");
    $("input-wrap").classList.remove("recording");
  }

  function setVoiceCancel(on) {
    if (state.voiceCancel === on && !$("voice-overlay").classList.contains("hidden")) return;
    state.voiceCancel = on;
    $("voice-overlay").classList.toggle("cancel", on);
    $("voice-icon-use").setAttribute("href", on ? "#i-close" : "#i-mic");
    $("voice-hint").textContent = on ? App.t("松开取消") : App.t("松开结束，上滑取消");
  }

  /* Long-press the input box to talk. While the box is not focused the touch
     is ours (so Android's own text long-press, handles and menu never start):
     a tap focuses the box, a hold records. Once the box is focused (typing),
     touches behave as normal text editing. */
  function bindVoiceLongPress(node) {
    var startX = 0, startY = 0, owned = false, moved = false;
    function cancelTimer() {
      if (state.voiceLongPressTimer) { clearTimeout(state.voiceLongPressTimer); state.voiceLongPressTimer = null; }
    }
    function point(e) {
      var touch = (e.touches && e.touches[0]) || (e.changedTouches && e.changedTouches[0]);
      return touch ? { x: touch.clientX, y: touch.clientY } : { x: e.clientX, y: e.clientY };
    }
    function down(e) {
      if (e.touches) {
        owned = document.activeElement !== node;
        if (!owned) return;
        // Keep native vertical scrolling when the text overflows the box.
        if (e.cancelable && node.scrollHeight <= node.clientHeight + 1) e.preventDefault();
      }
      moved = false;
      var p = point(e);
      startX = p.x; startY = p.y;
      cancelTimer();
      if (state.busy || state.voiceRecording) return;
      state.voiceLongPressTimer = setTimeout(function () {
        state.voiceLongPressTimer = null;
        beginVoiceRecording();
      }, LONG_PRESS_MS);
    }
    function move(e) {
      var p = point(e);
      if (state.voiceRecording) {
        if (e.cancelable) e.preventDefault(); // no scrolling while holding to talk
        setVoiceCancel(startY - p.y > CANCEL_SLIDE_PX);
        return;
      }
      if (Math.abs(p.x - startX) > 10 || Math.abs(p.y - startY) > 10) { moved = true; cancelTimer(); }
    }
    function end(e, tapAllowed) {
      cancelTimer();
      var mine = owned;
      owned = false;
      if (state.voiceRecording) {
        if (e && e.cancelable) e.preventDefault();
        if (state.voiceCancel) cancelVoiceRecording();
        else finishVoiceRecording();
        return;
      }
      // A plain tap on a box we kept the touch from: focus it ourselves.
      if (mine && tapAllowed && !moved) node.focus();
    }
    node.addEventListener("touchstart", down, { passive: false });
    node.addEventListener("touchmove", move, { passive: false });
    node.addEventListener("touchend", function (e) { end(e, true); });
    node.addEventListener("touchcancel", function (e) { end(e, false); });
    node.addEventListener("mousedown", down);
    node.addEventListener("mousemove", move);
    node.addEventListener("mouseup", function (e) { end(e, false); });
    node.addEventListener("mouseleave", function (e) { end(e, false); });
    node.addEventListener("contextmenu", function (e) {
      if (state.voiceRecording || state.voiceLongPressTimer) e.preventDefault();
    });
  }


  function beginVoiceRecording() {
    if (state.busy || state.voiceRecording) return;
    if (!window.Agent || !window.Agent.startRecording) { placeholder(App.t("当前环境不支持录音")); return; }
    if (!hasRecordPermission()) {
      placeholder(App.t("需要麦克风权限，点输入框开启"));
      if (window.Agent.openAppSettings) nativeCall("openAppSettings")();
      return;
    }
    state.voiceRecording = true;
    $("input-textarea").blur();
    showVoiceOverlay();
    // Release can come before the recorder is up: stop and cancel wait for this.
    state.voiceStart = nativeCall("startRecording")().catch(function (e) {
      state.voiceRecording = false;
      hideVoiceOverlay();
      placeholder(e.message || App.t("录音启动失败"));
      throw e;
    });
  }

  function cancelVoiceRecording(message) {
    if (!state.voiceRecording) return;
    state.voiceRecording = false;
    hideVoiceOverlay();
    if (message) placeholder(message);
    (state.voiceStart || Promise.resolve()).then(function () {
      if (window.Agent && window.Agent.cancelRecording) window.Agent.cancelRecording();
    }).catch(function () {});
  }

  function finishVoiceRecording() {
    if (!state.voiceRecording) return;
    if (Date.now() - (state.voiceStartedAt || 0) < MIN_RECORD_MS) {
      cancelVoiceRecording(App.t("说话时间太短"));
      return;
    }
    hideVoiceOverlay();
    setVoiceStatus(App.t("转写中…"));
    (state.voiceStart || Promise.resolve()).then(function () {
      return nativeCall("stopRecording")();
    }).then(function (audio) {
      return call("voice.create", {
        audioPath: audio.audioPath,
        audioMime: audio.audioMime,
        durationMs: audio.durationMs,
      }).then(function (created) {
        return call("voice.transcribe", { id: created.id });
      });
    }).then(function (record) {
      setVoiceStatus("");
      openTranscriptModal(record || {});
    }).catch(function (e) {
      setVoiceStatus("");
      placeholder(e.message || App.t("转写失败"));
    }).finally(function () {
      state.voiceRecording = false;
    });
  }

  function openTranscriptModal(record) {
    state.voicePending = record;
    var failed = record.status === "error";
    var text = record.correctedText || record.rawText || "";
    $("voice-transcript-input").value = text;
    $("voice-transcript-hint").textContent = failed
      ? (record.error || App.t("转写失败，可重试或手动输入"))
      : App.t("可编辑后发送；原始转录：") + (record.rawText || App.t("（空）"));
    $("voice-transcript-retry-btn").classList.toggle("hidden", !failed);
    $("voice-transcript-modal").classList.remove("hidden");
    $("voice-transcript-input").focus();
  }

  function closeTranscriptModal() {
    $("voice-transcript-modal").classList.add("hidden");
    state.voicePending = null;
  }

  function sendTranscript() {
    var record = state.voicePending;
    if (!record || !record.id) { closeTranscriptModal(); return; }
    var text = $("voice-transcript-input").value.trim();
    if (!text) { placeholder(App.t("文本为空，已取消")); closeTranscriptModal(); return; }
    call("voice.update", { id: record.id, correctedText: text }).catch(function () {}).finally(function () {
      closeTranscriptModal();
      $("input-textarea").value = text;
      updateComposerFromInput();
      App.send();
    });
  }

  function retryTranscript() {
    var record = state.voicePending;
    if (!record || !record.id) return;
    $("voice-transcript-retry-btn").classList.add("hidden");
    $("voice-transcript-hint").textContent = App.t("重新转写中…");
    call("voice.transcribe", { id: record.id }).then(function (updated) {
      state.voicePending = updated;
      $("voice-transcript-input").value = updated.correctedText || updated.rawText || "";
      $("voice-transcript-retry-btn").classList.toggle("hidden", updated.status !== "error");
      $("voice-transcript-hint").textContent = updated.status === "error"
        ? (updated.error || App.t("转写失败，可重试或手动输入"))
        : App.t("可编辑后发送；原始转录：") + (updated.rawText || App.t("（空）"));
    }).catch(function (e) {
      $("voice-transcript-retry-btn").classList.remove("hidden");
      $("voice-transcript-hint").textContent = e.message || App.t("重试失败");
    });
  }

  function renderAttachmentTags() {
    var box = $("attachment-tags");
    box.textContent = "";
  }

  function importFileFromInput(event) {
    var file = event.target.files[0];
    if (!file) return;
    var reader = new FileReader();
    reader.onload = function () {
      var data = String(reader.result).split(",")[1] || "";
      App.transport.importFile(file.name, data)
        .then(function () {
          setStatus(App.t("已导入 ") + file.name, true);
          if (state.tab === "cloud" && state.cloudSub === "storage") App.loadCloudPath(state.cloudPath);
        })
        .catch(showError);
    };
    reader.readAsDataURL(file);
  }

  function handleAttachment(kind) {
    if (kind === "file" || kind === "image") {
      $("file-import-input").click();
    } else if (kind === "voice") {
      placeholder(App.t("请长按聊天输入框录音"));
    } else if (kind === "camera") {
      placeholder(App.t("拍照入口未开放"));
    } else {
      placeholder(App.t("视频输入未开放"));
    }
  }

  App.agentKindOf = agentKindOf;
  App.autoResizeInput = autoResizeInput;
  App.bindComposerKeyboard = bindComposerKeyboard;
  App.bindVoiceLongPress = bindVoiceLongPress;
  App.cancelPendingChat = cancelPendingChat;
  App.closeTranscriptModal = closeTranscriptModal;
  App.currentMention = currentMention;
  App.findAgent = findAgent;
  App.handleAttachment = handleAttachment;
  App.hasRecordPermission = hasRecordPermission;
  App.importFileFromInput = importFileFromInput;
  App.onChatPage = onChatPage;
  App.openAgentPicker = openAgentPicker;
  App.renderAttachmentTags = renderAttachmentTags;
  App.renderMentionList = renderMentionList;
  App.retryTranscript = retryTranscript;
  App.sendFromSidePage = sendFromSidePage;
  App.sendTranscript = sendTranscript;
  App.setComposerMode = setComposerMode;
  App.setInputExpanded = setInputExpanded;
  App.setComposerStripCollapsed = setComposerStripCollapsed;
  App.setNewChatAgent = setNewChatAgent;
  App.syncAgentChip = syncComposerStrip;
  App.syncComposer = syncComposer;
  App.updateComposerFromInput = updateComposerFromInput;
  App.syncSearchToggle = syncSearchToggle;
  App.toggleComposerStrip = toggleComposerStrip;
  App.toggleSearch = toggleSearch;
})(window.App = window.App || {});
