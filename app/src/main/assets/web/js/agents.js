// Agent grid, agent editor and the router page.
// Part of the H5 app: scripts load in order and share window.App (see index.html).
(function (App) {
  "use strict";
  // From core.js (loaded first).
  var $ = App.$, bindLongPress = App.bindLongPress, call = App.call,
    confirmAction = App.confirmAction, formatTime = App.formatTime, placeholder = App.placeholder,
    showError = App.showError, state = App.state, trackBusy = App.trackBusy;

  /* ---------- 自动选择（路由）页 ---------- */

  function openRouterPage() {
    App.openPage("router");
    if (!state.routerPending) $("router-status").classList.add("hidden");
    loadRouterHistory();
  }

  function loadRouterHistory() {
    return call("route.recent", { limit: 30 }).then(function (result) {
      renderRouterHistory((result && result.routes) || []);
    }).catch(function () { renderRouterHistory([]); });
  }

  function renderRouterHistory(routes) {
    var box = $("router-history");
    box.textContent = "";
    if (!routes.length) {
      var empty = document.createElement("p");
      empty.className = "placeholder-note";
      empty.textContent = App.t("还没有路由记录");
      box.appendChild(empty);
      return;
    }
    routes.forEach(function (r) {
      var item = document.createElement("button");
      item.className = "router-item";
      item.dataset.ui = "route";
      item.dataset.uiKey = String(r.id);
      var text = document.createElement("span");
      text.className = "router-item-text";
      text.textContent = r.text || r.title || "";
      var meta = document.createElement("span");
      meta.className = "router-item-meta";
      var to = document.createElement("b");
      to.textContent = "→ " + (App.t(r.name) || r.agentId);
      meta.appendChild(to);
      meta.appendChild(document.createTextNode(
        (r.reason ? " · " + r.reason : "") + " · " + formatTime(Number(r.createdAt))
      ));
      item.appendChild(text);
      item.appendChild(meta);
      item.onclick = function () {
        App.openSessionById(Number(r.sessionId)).then(function () {
          if (state.page === "chat") state.returnToRouter = true;
        });
      };
      box.appendChild(item);
    });
  }

  // Stay here while the router decides; the routed event opens the new
  // conversation, and back from it returns here.
  function sendFromRouter(text) {
    text = (text || "").trim();
    if (!text || state.busy) return;
    App.newSession();
    state.agentKind = "auto";
    $("chat-title").textContent = App.agentTitle("auto");
    $("input-textarea").value = text;
    $("router-input").value = "";
    state.routerPending = true;
    state.returnToRouter = true;
    App.openPage("router");
    $("router-status").textContent = App.t("正在选择智能体…");
    $("router-status").classList.remove("hidden");
    App.send();
  }

  function bindRouterMic(node) {
    var holding = false;
    function down(e) {
      if (e.cancelable) e.preventDefault();
      if (holding || state.busy) return;
      holding = true;
      node.classList.add("recording");
      node.textContent = App.t("松开结束");
      App.commandRecorder.start();
    }
    function up() {
      if (!holding) return;
      holding = false;
      node.classList.remove("recording");
      node.textContent = App.t("按住说话");
      App.commandRecorder.finish(function (text) {
        $("command-status").classList.add("hidden");
        sendFromRouter(text);
      });
    }
    node.addEventListener("touchstart", down);
    node.addEventListener("touchend", up);
    node.addEventListener("touchcancel", up);
    node.addEventListener("mousedown", down);
    node.addEventListener("mouseup", up);
    node.addEventListener("mouseleave", up);
  }

  var AGENT_ICONS = {
    auto: "i-sparkle", main: "i-chat", ideas: "i-bulb", record: "i-paste", todo: "i-todo", manager: "i-settings",
    workspace: "i-folder", operator: "i-desktop", translator: "i-globe", ssh: "i-code",
  };
  var AUTO_AGENT = { id: "auto", name: App.t("自动选择"), description: App.t("自动交给合适的智能体") };
  // Hidden from agent.list (it never owns a conversation), but addressable:
  // a message to it runs as a UI command instead of starting a chat.
  var UI_AGENT = { id: "operator", name: App.t("界面助手"), description: App.t("打开页面、切换开关") };
  // Auto routing, the UI assistant and this phone's built-in agents are only
  // offered when the device is this phone; a computer offers its own agent.list.
  var LOCAL_AGENTS = ["auto", "operator", "ideas", "record", "todo", "workspace", "manager", "translator", "ssh"];
  function pickableAgentsFor(remote, agents) {
    var list = agents || state.agents;
    return remote
      ? list.filter(function (agent) { return LOCAL_AGENTS.indexOf(agent.id) < 0; })
      : [AUTO_AGENT].concat(list, [UI_AGENT]);
  }
  function pickableAgents() { return pickableAgentsFor(App.isRemote()); }
  App.pickableAgentsFor = pickableAgentsFor;
  function agentAvailable(kind) {
    if (!kind || kind === "chat") return true;
    return pickableAgents().some(function (agent) { return agent.id === kind; });
  }
  App.agentAvailable = agentAvailable;
  var LONG_PRESS_EDIT_MS = 550;

  // Agent descriptions go on to say what the agent is for and not for (the
  // router reads that); the UI shows only the first sentence.
  function firstSentence(text) { return String(text).split(/(?<=[。.])\s*/)[0]; }

  function renderAgentGrid() {
    var grid = $("agent-grid");
    if (!grid) return;
    grid.innerHTML = "";
    if (!state.agents.length) {
      var empty = document.createElement("div");
      empty.className = "agent-card-desc";
      empty.textContent = App.t("暂无智能体");
      grid.appendChild(empty);
      return;
    }
    pickableAgents().forEach(function (agent) {
      var card = document.createElement("button");
      card.className = "agent-card";
      card.dataset.ui = "agent-card";
      card.dataset.uiKey = agent.id;
      card.dataset.agent = agent.id;
      if (agent.id === "ssh") card.dataset.feature = "ssh";
      var icon = document.createElementNS("http://www.w3.org/2000/svg", "svg");
      icon.setAttribute("class", "icon agent-card-icon");
      var use = document.createElementNS("http://www.w3.org/2000/svg", "use");
      use.setAttribute("href", "#" + (AGENT_ICONS[agent.id] || "i-sparkle"));
      icon.appendChild(use);
      var name = document.createElement("span");
      name.className = "agent-card-name";
      name.dataset.ui = "name";
      name.textContent = App.t(agent.name) || agent.id;
      var desc = document.createElement("span");
      desc.className = "agent-card-desc";
      desc.dataset.ui = "description";
      desc.textContent = firstSentence(App.t(agent.description) || "");
      card.appendChild(icon);
      card.appendChild(name);
      card.appendChild(desc);
      card.onclick = function () { App.newAgentSession(agent.id); };
      if (agent.id !== "auto" && agent.id !== "operator" && !App.isRemote()) bindLongPress(card, function () { openAgentEditor(agent.id); });
      grid.appendChild(card);
    });
    var hint = document.createElement("p");
    hint.className = "placeholder-note agent-grid-hint";
    hint.textContent = App.t("长按卡片编辑");
    grid.appendChild(hint);
  }

  function loadAgents() {
    return call("agent.list").then(function (result) {
      // agent lists main apart ({main, agents}); this phone lists it with the rest.
      state.agents = ((result && result.main) ? [result.main] : []).concat((result && result.agents) || []);
      state.agents.forEach(function (agent) {
        if (agent.id !== "main") {
          state.agentNames[agent.id] = App.t(agent.name) || agent.id;
          App.rememberAgentName(state.sessionDevice || App.runtime.current, agent.id, state.agentNames[agent.id]);
        }
      });
      renderAgentGrid();
      if (App.syncAgentChip) App.syncAgentChip();
      if (state.sessionId && state.agentKind) {
        $("chat-title").textContent = App.agentTitle(state.agentKind) || "Mobile Agent";
      }
      return true;
    }).catch(function () { renderAgentGrid(); return false; });
  }

  // Tool list is fixed per app build; fetch once.
  var agentToolsCache = null;

  // Tool groups as the backend sends them (the first part of a tool name).
  var TOOL_GROUPS = {
    fs: App.t("文件工具"), ideas: App.t("灵感记忆"), record: App.t("日常记录"), todo: App.t("待办工具"), ui: App.t("界面操作"),
    app: App.t("应用管理"), web: App.t("联网搜索"), memory: App.t("记忆"), contact: App.t("联系人与信赖"),
  };

  function loadAgentTools() {
    if (agentToolsCache) return Promise.resolve(agentToolsCache);
    return call("agent.tools").then(function (result) {
      agentToolsCache = (result && result.tools) || [];
      return agentToolsCache;
    });
  }

  function renderAgentTools(tools, checked) {
    var box = $("agent-tools-list");
    box.textContent = "";
    var lastGroup = "";
    tools.forEach(function (tool) {
      if (tool.group !== lastGroup) {
        lastGroup = tool.group;
        var head = document.createElement("div");
        head.className = "agent-tool-group";
        head.textContent = TOOL_GROUPS[tool.group] || tool.group;
        box.appendChild(head);
      }
      var row = document.createElement("label");
      row.className = "agent-tool-row";
      var input = document.createElement("input");
      input.type = "checkbox";
      input.value = tool.name;
      input.checked = checked.indexOf(tool.name) >= 0;
      input.dataset.ui = "tool";
      input.dataset.uiKey = tool.name;
      if (isPrivilegedTool(tool.name)) input.setAttribute("data-ui-protected", "");
      input.onchange = syncAgentSaveProtection;
      input.setAttribute("aria-label", tool.name);
      var text = document.createElement("span");
      text.textContent = tool.name;
      var desc = document.createElement("span");
      desc.className = "agent-tool-desc";
      desc.textContent = tool.description;
      text.appendChild(desc);
      row.appendChild(input);
      row.appendChild(text);
      box.appendChild(row);
    });
  }

  // App-control (app.*) and screen-control (ui.*) tools are granted by the
  // user only: neither device-link nor the UI assistant may tick them, nor
  // save a form that carries them.
  function isPrivilegedTool(name) { return /^(app|ui)\./.test(name); }

  function syncAgentSaveProtection() {
    var privileged = checkedAgentTools().some(isPrivilegedTool);
    $("agent-save-btn").toggleAttribute("data-ui-protected", privileged);
    $("agent-delete-btn").toggleAttribute("data-ui-protected", privileged);
  }

  function checkedAgentTools() {
    var out = [];
    document.querySelectorAll("#agent-tools-list input[type=checkbox]").forEach(function (box) {
      if (box.checked) out.push(box.value);
    });
    return out;
  }

  function fillAgentForm(profile) {
    $("agent-name-input").value = profile.name || "";
    $("agent-desc-input").value = profile.description || "";
    $("agent-instructions-input").value = profile.instructions || "";
    return loadAgentTools().then(function (tools) {
      renderAgentTools(tools, profile.tools || []);
      syncAgentSaveProtection();
    });
  }

  // id null: create. Otherwise edit; delete is offered only for the user's own
  // copy (for a built-in that means "restore default").
  function openAgentEditor(id) {
    state.editAgentId = id || null;
    App.openPage("create-agent");
    $("agent-editor-title").textContent = id ? App.t("编辑智能体") : App.t("创建智能体");
    $("agent-draft-box").classList.toggle("hidden", !!id);
    $("agent-draft-input").value = "";
    $("agent-delete-btn").classList.add("hidden");
    fillAgentForm({ tools: [] }).catch(showError);
    if (!id) return;
    call("agent.get", { id: id }).then(function (profile) {
      if (state.editAgentId !== id) return;
      fillAgentForm(profile);
      if (profile.custom) {
        $("agent-delete-btn").textContent = profile.builtin ? App.t("恢复默认") : App.t("删除");
        $("agent-delete-btn").classList.remove("hidden");
      }
    }).catch(showError);
  }

  function saveAgent() {
    var params = {
      name: $("agent-name-input").value.trim(),
      description: $("agent-desc-input").value.trim(),
      instructions: $("agent-instructions-input").value.trim(),
      tools: checkedAgentTools(),
    };
    if (!params.name) { placeholder(App.t("请填写名称")); return; }
    if (state.editAgentId) params.id = state.editAgentId;
    $("agent-save-btn").disabled = true;
    trackBusy(call("agent.upsert", { payload: params })).then(function () {
      placeholder(App.t("已保存「") + params.name + App.t("」"));
      state.editAgentId = null;
      return loadAgents().then(function () { App.closePage(); App.showTab("agents"); });
    }).catch(showError).finally(function () { $("agent-save-btn").disabled = false; });
  }

  function deleteAgent() {
    var id = state.editAgentId;
    if (!id) return;
    var restoring = $("agent-delete-btn").textContent === App.t("恢复默认");
    confirmAction(
      restoring ? App.t("恢复为内置版本？你的修改将丢失。") : App.t("确定删除这个智能体吗？已有对话不受影响。"),
      function () {
        call("agent.delete", { id: id }).then(function () {
          placeholder(restoring ? App.t("已恢复默认") : App.t("已删除"));
          state.editAgentId = null;
          return loadAgents().then(function () { App.closePage(); App.showTab("agents"); });
        }).catch(showError);
      },
      restoring ? App.t("恢复默认") : App.t("删除智能体"),
      restoring ? App.t("恢复") : App.t("删除"),
    );
  }

  function draftAgent() {
    var request = $("agent-draft-input").value.trim();
    if (!request) { placeholder(App.t("先用一句话描述你想要的智能体")); return; }
    var btn = $("agent-draft-btn");
    btn.disabled = true;
    btn.textContent = App.t("生成中…");
    trackBusy(call("agent.draft", { request: request })).then(fillAgentForm).catch(showError).finally(function () {
      btn.disabled = false;
      btn.textContent = App.t("AI 生成草稿");
    });
  }

  App.LONG_PRESS_EDIT_MS = LONG_PRESS_EDIT_MS;
  App.bindRouterMic = bindRouterMic;
  App.deleteAgent = deleteAgent;
  App.draftAgent = draftAgent;
  App.loadAgents = loadAgents;
  App.loadRouterHistory = loadRouterHistory;
  App.openAgentEditor = openAgentEditor;
  App.openRouterPage = openRouterPage;
  App.pickableAgents = pickableAgents;
  App.firstSentence = firstSentence;
  App.agentIcon = function (id) { return AGENT_ICONS[id] || "i-sparkle"; };
  App.saveAgent = saveAgent;
  App.sendFromRouter = sendFromRouter;
})(window.App = window.App || {});
