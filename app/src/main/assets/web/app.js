(function () {
  "use strict";

  var state = {
    tab: "chat",
    page: null,
    sidebarOpen: false,
    dataReturnToChat: false,
    navGestureActive: false,
    composerMode: "normal",
    sessionId: null,
    sessionTitle: "Mobile Agent",
    agentKind: "chat",
    // agent.list 结果：id → profile 名称；agentKind 里 main 记为 "chat"。
    agents: [],
    agentNames: { note: "灵感记忆", record: "日常记录", workspace: "文件助手", operator: "界面助手" },
    noteEditId: null,
    recordEditId: null,
    renameTargetId: null,
    pendingWorkspacePath: "",
    activeWorkspacePath: "",
    messages: [],
    busy: false,
    stopped: false,
    pendingPerm: null,
    currentItem: null,
    actionTargetId: null,
    actionTargetTitle: "",
    currentStepSeq: 0,
    currentTurn: 1,
    cloudSub: "storage",
    cloudPath: "",
    dedicatedPath: "",
    devicePath: "",
    deviceAuthorized: false,
    devicePickerPath: "",
    devicePickerRoot: "",
    model: "",
    deepThink: false,
    search: false,
    mermaidSource: "",
    mermaidViewerSource: false,
    diagramKind: "mermaid",
    mermaidRotation: 0,
    mermaidScale: 1,
    mermaidPanX: 0,
    mermaidPanY: 0,
    providerDraft: { llm: [], asr: [], t9n: [] },
    providerPresets: { llm: [], asr: [], t9n: [] },
    providerSub: "llm",
    providerChoosing: null,
    voiceDetailId: null,
    voicePlaying: false,
    voiceLongPressTimer: null,
    voiceRecording: false,
    voicePending: null,
    // Who a side page's composer addresses (see sendFromSidePage).
    sideAgent: "auto",
    activeDeviceEntry: null
  };
  var pending = {};
  var config = { mode: "local", baseUrl: "", token: "" };
  var transport;
  var themeSetting = "system";
  var $ = function (id) { return document.getElementById(id); };

  function makeId() { return Math.random().toString(36).slice(2); }

  function deltaText(value) {
    return typeof value === "string" ? value : "";
  }

  function setStatus(text, ok) {
    var node = $("status-row");
    node.textContent = text;
    node.style.color = ok ? "var(--ok)" : "var(--muted)";
  }

  function placeholder(text) {
    setStatus(text, true);
  }

  function applyTheme(setting) {
    themeSetting = setting;
    var dark = setting === "dark" ||
      (setting === "system" && window.matchMedia &&
        window.matchMedia("(prefers-color-scheme: dark)").matches);
    document.documentElement.setAttribute("data-theme", dark ? "dark" : "light");
    try { localStorage.setItem("theme", setting); } catch (e) {}
  }

  function resetSessionToggles() {
    state.deepThink = true;
    state.search = false;
    var deep = $("deep-think-toggle");
    deep.classList.add("active");
    deep.setAttribute("aria-pressed", "true");
    var search = $("smart-search-toggle");
    search.classList.remove("active");
    search.setAttribute("aria-pressed", "false");
  }

  function formatTime(ms) {
    var date = new Date(Number(ms) || 0);
    if (isNaN(date.getTime())) return "";
    return date.toLocaleString("zh-CN", {
      month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", hour12: false,
    });
  }

  function formatRecordTime(ms) {
    var d = new Date(Number(ms) || 0);
    if (isNaN(d.getTime())) return "";
    function pad(n) { return (n < 10 ? "0" : "") + n; }
    return d.getFullYear() + "-" + pad(d.getMonth() + 1) + "-" + pad(d.getDate()) +
      " " + pad(d.getHours()) + ":" + pad(d.getMinutes());
  }

  function createBridgeTransport() {
    return {
      call: function (request, onEvent) {
        return new Promise(function (resolve, reject) {
          var id = request.callId;
          pending[id] = function (event) {
            if (event.type === "result") resolve(event.result);
            else if (event.type === "error") reject(new Error(event.error || "调用失败"));
            else if (onEvent) onEvent(event);
          };
          window.Agent.call(JSON.stringify(request), id);
        });
      },
      importFile: function (name, data) {
        return new Promise(function (resolve, reject) {
          var id = makeId();
          pending[id] = function (event) {
            if (event.type === "result") resolve(event.result);
            else if (event.type === "error") reject(new Error(event.error || "导入失败"));
          };
          window.Agent.importFile(name, data, id);
        });
      },
    };
  }

  function createHttpTransport(baseUrl, token) {
    function call(request, onEvent) {
      return fetch(baseUrl + "/api/call", {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "Authorization": "Bearer " + token,
        },
        body: JSON.stringify(request),
      }).then(function (res) {
        var contentType = res.headers.get("content-type") || "";
        if (contentType.indexOf("application/json") >= 0) {
          return res.json().then(function (data) {
            if (!res.ok) throw new Error(data.error || "HTTP " + res.status);
            return data;
          });
        }
        if (!res.ok) throw new Error("HTTP " + res.status);
        var reader = res.body.getReader();
        var decoder = new TextDecoder();
        var buffer = "";
        var result = null;
        var failure = null;
        function pump() {
          return reader.read().then(function (chunk) {
            if (chunk.done) {
              if (failure) throw failure;
              return result;
            }
            buffer += decoder.decode(chunk.value, { stream: true });
            var index;
            while ((index = buffer.indexOf("\n\n")) !== -1) {
              var block = buffer.slice(0, index);
              buffer = buffer.slice(index + 2);
              var line = block.split("\n").filter(function (l) { return l.indexOf("data:") === 0; })[0];
              if (!line) continue;
              var data = line.slice(5).trim();
              if (!data || data === "[DONE]") continue;
              var event;
              try { event = JSON.parse(data); } catch (e) { continue; }
              if (event.type === "result") result = event.result;
              else if (event.type === "error") failure = new Error(event.error || "调用失败");
              else if (onEvent) onEvent(event);
            }
            return pump();
          });
        }
        return pump();
      });
    }

    function importFile(name, data) {
      var binary = atob(data);
      var bytes = new Uint8Array(binary.length);
      for (var i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
      return fetch(baseUrl + "/api/import", {
        method: "POST",
        headers: {
          "Content-Type": "application/octet-stream",
          "X-File-Name": encodeURIComponent(name),
          "Authorization": "Bearer " + token,
        },
        body: bytes,
      }).then(function (res) {
        if (!res.ok) throw new Error("HTTP " + res.status);
        return res.json();
      });
    }

    return { call: call, importFile: importFile };
  }

  window.__agentEmit = function (id, event) {
    var entry = pending[id];
    if (!entry) return;
    if (event.type === "result" || event.type === "error") delete pending[id];
    entry(event);
  };

  // device-link UI tree (device-ui.js): what is on screen, in the app's terms.
  window.__uiScreen = function () {
    var page = state.page ? state.page + "-page" : state.tab + "-tab";
    var section = $(page);
    var titleNode = page === "chat-page" ? $("chat-title") :
      section && section.querySelector(".topbar-title, [id$='-title']");
    var screen = {
      page: page,
      title: titleNode ? titleNode.textContent.trim() : "",
      busy: !!(state.busy || state.voiceRecording || state.pendingWork > 0),
    };
    if (page === "chat-page") {
      screen.agent = state.agentKind === "chat" ? "main" : state.agentKind;
      screen.sessionId = state.sessionId;
      screen.messages = state.messages.length;
    }
    return screen;
  };

  window.__agentBack = function () {
    if (!$("mermaid-viewer").classList.contains("hidden")) {
      closeMermaidViewer();
      return true;
    }
    var dismissable = [
      "project-sheet", "session-action-sheet", "session-menu", "workstation-menu",
      "more-menu", "danger-menu", "usage-modal", "voice-transcript-modal", "rename-modal", "confirm-modal", "command-sheet", "agent-picker",
    ];
    for (var i = 0; i < dismissable.length; i++) {
      var node = $(dismissable[i]);
      if (!node.classList.contains("hidden")) {
        if (dismissable[i] === "voice-transcript-modal") closeTranscriptModal();
        else if (PANELS.indexOf(dismissable[i]) >= 0) closeOverlay();
        else node.classList.add("hidden");
        return true;
      }
    }
    if (!$("overlay").classList.contains("hidden")) {
      closeOverlay();
      return true;
    }
    if (state.sidebarOpen) {
      toggleSidebar(false);
      return true;
    }
    var page = state.page;
    if (!page) {
      if (state.dataReturnToChat) {
        state.dataReturnToChat = false;
        openPage("chat");
        return true;
      }
      // Agents, create, cloud and profile sit beside the home composer.
      showTab("chat");
      return true;
    }
    if (page === "chat" && !state.returnToRouter) {
      // An open conversation backs out to a fresh composer; the fresh one exits.
      if (isFreshChat()) return false;
      newSession();
      return true;
    }
    if (page === "note-editor") openNotesPage();
    else if (page === "record-editor") openRecordsPage();
    else if (page === "voice-detail") backFromVoiceDetail();
    else if (page === "settings-item") backFromSettingsItem();
    else closePage();
    return true;
  };

  function call(fn, params, onEvent) {
    var request = { fn: fn, params: params || {}, callId: makeId() };
    return transport.call(request, function (event) {
      if (event.type === "approval-request") showPermission(event);
      else if (onEvent) onEvent(event);
    });
  }

  function showPermission(event) {
    state.pendingPerm = event.id;
    var text = $("permission-text");
    text.textContent = "";
    if (event.display) {
      var strong = document.createElement("strong");
      strong.textContent = event.display;
      text.appendChild(strong);
      text.appendChild(document.createElement("br"));
    }
    if (event.warning) {
      var warn = document.createElement("span");
      warn.className = "perm-warning";
      warn.textContent = event.warning;
      text.appendChild(warn);
      text.appendChild(document.createElement("br"));
    }
    var detail = document.createElement("span");
    detail.className = "perm-detail";
    detail.textContent = "工具 " + (event.name || "") + "，参数 " + (event.arguments || "");
    text.appendChild(detail);
    $("permission-modal").classList.remove("hidden");
  }

  function answerPermission(approved) {
    var id = state.pendingPerm;
    if (!id) return;
    state.pendingPerm = null;
    $("permission-modal").classList.add("hidden");
    call("control.confirm", { confirmationId: id, approved: approved }).catch(showError);
  }

  function showError(error) {
    setStatus("错误: " + error.message, false);
  }

  function confirmAction(message, onConfirm, title, okLabel) {
    $("confirm-title").textContent = title || "删除会话";
    $("confirm-text").textContent = message || "确定删除这个会话吗？此操作不可恢复。";
    $("confirm-ok-btn").textContent = okLabel || "删除";
    $("confirm-modal").classList.remove("hidden");
    $("confirm-ok-btn").onclick = function () {
      $("confirm-modal").classList.add("hidden");
      onConfirm();
    };
  }

  function confirmDelete(message, onConfirm, title) {
    confirmAction(message, onConfirm, title, "删除");
  }

  function deleteSession(sessionId) {
    if (!sessionId) return;
    call("session.delete", { sessionId: sessionId })
      .then(function () {
        var wasCurrent = state.sessionId === sessionId;
        setStatus("已删除会话", true);
        if (wasCurrent) newSession();
        return loadSessions();
      })
      .catch(showError);
  }

  function openRename(sessionId, title) {
    state.renameTargetId = sessionId;
    $("rename-input").value = title || "";
    $("rename-modal").classList.remove("hidden");
    $("rename-input").focus();
    $("rename-input").select();
  }

  function submitRename() {
    var title = $("rename-input").value.trim();
    if (!title) { placeholder("名称不能为空"); return; }
    var id = state.renameTargetId;
    if (!id) { placeholder("新会话尚未保存"); return; }
    call("session.rename", { sessionId: id, title: title }).then(function () {
      $("rename-modal").classList.add("hidden");
      if (state.sessionId === id) {
        state.sessionTitle = title;
        $("chat-title").textContent = title;
      }
      return loadSessions();
    }).catch(showError);
  }

  // 在指定位置弹出会话操作表（长按列表项用）。
  function openSessionActions(sessionId, title, x, y) {
    state.actionTargetId = sessionId;
    state.actionTargetTitle = title || "这个会话";
    var sheet = $("session-action-sheet");
    sheet.classList.remove("hidden");
    var maxX = window.innerWidth - 180;
    var maxY = window.innerHeight - 200;
    sheet.style.left = Math.max(8, Math.min(x, maxX)) + "px";
    sheet.style.top = Math.max(8, Math.min(y, maxY)) + "px";
  }

  // 顶栏下拉与列表长按共用同一批操作项的点击处理。
  function handleSessionAction(node) {
    $("session-menu").classList.add("hidden");
    $("session-action-sheet").classList.add("hidden");
    var targetId = state.actionTargetId;
    var title = state.actionTargetTitle || "这个会话";
    var action = node.dataset.action || (node.classList.contains("danger") ? "delete" : "");
    if (action === "rename") {
      if (!targetId) { placeholder("新会话尚未保存"); return; }
      openRename(targetId, title);
    } else if (action === "delete") {
      if (!targetId) { placeholder("新会话尚未保存"); return; }
      confirmDelete("确定删除会话「" + title + "」吗？此操作不可恢复。", function () {
        deleteSession(targetId);
      });
    } else {
      placeholder(node.textContent + "（未开放）");
    }
  }

  /* ---------- 导航 ---------- */

  function hideAllPages() {
    var pages = document.querySelectorAll(".tab-page, .down-page");
    for (var i = 0; i < pages.length; i++) pages[i].classList.add("hidden");
  }

  var UI_STATE_KEY = "ui.state";

  function persistUI() {
    try {
      var value = {
        tab: state.tab || "chat",
        page: state.page || null,
        currentItem: state.currentItem || "",
        recordEditId: state.recordEditId || null,
        editAgentId: state.editAgentId || null,
        sessionId: state.sessionId || null,
        draft: $("input-textarea") ? $("input-textarea").value : ""
      };
      localStorage.setItem(UI_STATE_KEY, JSON.stringify(value));
    } catch (e) {}
  }

  function restoreUI() {
    var saved = null;
    try {
      var raw = localStorage.getItem(UI_STATE_KEY);
      if (raw) saved = JSON.parse(raw);
    } catch (e) { saved = null; }
    if (!saved || typeof saved !== "object") saved = {};
    var knownTabs = ["chat", "agents", "create", "cloud", "profile"];
    var tab = knownTabs.indexOf(saved.tab) >= 0 ? saved.tab : "chat";
    var page = typeof saved.page === "string" ? saved.page : null;
    var draft = typeof saved.draft === "string" ? saved.draft : "";
    // Home is a fresh composer: the first message goes through the router.
    newSession();
    $("input-textarea").value = draft;
    updateComposerFromInput();
    showTab(tab);

    function openSavedSession() {
      if (!saved.sessionId) { showTab(tab); return; }
      call("session.list").then(function (result) {
        var items = (result && result.sessions) || [];
        var found = null;
        for (var i = 0; i < items.length; i++) {
          if (Number(items[i].sessionId) === Number(saved.sessionId)) { found = items[i]; break; }
        }
        if (!found) { showTab(tab); return; }
        openSession(
          Number(found.sessionId), found.stepIds || [], found.title,
          found.workspacePath, found.agentKind,
        );
      }).catch(function () { showTab(tab); });
    }

    if (page === "notes") openNotesPage();
    else if (page === "records") openRecordsPage();
    else if (page === "record-editor") openRecordEditor(saved.recordEditId || null);
    else if (page === "router") { showTab("agents"); openRouterPage(); }
    else if (page === "create-agent") { showTab("agents"); openAgentEditor(saved.editAgentId || null); }
    else if (page === "voice") openVoicePage();
    else if (page === "voice-detail") {
      if (saved.currentItem) openVoiceDetail(saved.currentItem);
      else openVoicePage();
    } else if (page === "settings") openPage("settings");
    else if (page === "settings-item") {
      if (saved.currentItem) openSettingsItem(saved.currentItem);
      else openPage("settings");
    } else if (page === "chat" && tab === "chat") openSavedSession();
    else showTab(tab);
    autoResizeInput();
    persistUI();
  }

  // "chat" is the home composer (the chat page as it stands); the other tabs
  // are side pages reached from the sidebar.
  function showTab(name) {
    state.dataReturnToChat = false;
    if (name === "chat") {
      toggleSidebar(false);
      openPage("chat");
      return;
    }
    state.tab = name;
    state.page = null;
    hideAllPages();
    var tab = $(name + "-tab");
    if (tab) tab.classList.remove("hidden");
    if (name === "agents") loadAgents();
    syncNavActive();
    syncComposer();
    toggleSidebar(false);
    closeOverlay();
    if (name === "cloud") loadCloudPath(state.cloudPath);
    persistUI();
  }

  function syncNavActive() {
    var current = state.page === "chat" ? "chat" : state.page ? "" : state.tab;
    var items = document.querySelectorAll(".nav-item");
    for (var i = 0; i < items.length; i++) {
      // 新对话 lights up only on an untouched composer.
      var on = items[i].dataset.tab === current && (current !== "chat" || isFreshChat());
      items[i].classList.toggle("active", on);
    }
  }

  function isFreshChat() {
    return state.page === "chat" && !state.sessionId && !state.busy && state.messages.length === 0;
  }

  // Sidebar 新对话: reuse an untouched composer, otherwise start one.
  function goHome() {
    if (isFreshChat()) { showTab("chat"); return; }
    newSession();
  }

  function openPage(name) {
    state.page = name;
    if (name === "chat") state.tab = "chat";
    hideAllPages();
    var page = $(name + "-page");
    if (page) page.classList.remove("hidden");
    closeOverlay();
    syncNavActive();
    syncComposer();
    persistUI();
  }

  function closePage() {
    if (state.page === "chat" && state.returnToRouter) {
      state.returnToRouter = false;
      openRouterPage();
      return;
    }
    state.page = null;
    if (state.dataReturnToChat) {
      state.dataReturnToChat = false;
      openPage("chat");
      return;
    }
    showTab(state.tab);
  }

  function toggleSidebar(open) {
    state.sidebarOpen = open;
    $("app-shell").classList.toggle("sidebar-open", open);
    $("sidebar-scrim").classList.toggle("hidden", !open);
    $("edge-toggle-btn").classList.toggle("hidden", !open);
  }

  function syncDataPageButton() {
    var btn = $("speak-toggle");
    var target = "";
    var icon = "";
    var label = "";
    if (state.agentKind === "note") {
      target = "notes"; icon = "i-bulb"; label = "查看灵感记忆";
    } else if (state.agentKind === "record") {
      target = "records"; icon = "i-paste"; label = "查看日常记录";
    } else if (state.activeWorkspacePath || state.pendingWorkspacePath) {
      target = "device"; icon = "i-folder"; label = "查看设备目录";
    }
    btn.classList.toggle("hidden", !target);
    if (target) {
      btn.dataset.target = target;
      btn.querySelector("use").setAttribute("href", "#" + icon);
      btn.setAttribute("aria-label", label);
      btn.title = label;
    } else {
      delete btn.dataset.target;
    }
  }

  function openDataPage(target) {
    if (target === "notes") openNotesPage();
    else if (target === "records") openRecordsPage();
    else if (target === "device") {
      showTab("cloud");
      switchCloudSub("device");
    } else return;
    state.dataReturnToChat = true;
  }

  /* ---------- 弹层 ---------- */

  var PANELS = ["attachment-menu", "more-menu", "settings-panel", "files-panel"];

  function openPanel(id) {
    $("overlay").classList.remove("hidden");
    PANELS.forEach(function (name) { $(name).classList.add("hidden"); });
    $(id).classList.remove("hidden");
  }

  function closeOverlay() {
    $("overlay").classList.add("hidden");
    PANELS.forEach(function (name) { $(name).classList.add("hidden"); });
  }

  /* ---------- 消息渲染 ---------- */

  var markdownReady = typeof window.marked !== "undefined" && typeof window.DOMPurify !== "undefined";
  var mermaidReady = typeof window.mermaid !== "undefined";
  if (mermaidReady) {
    try {
      var mermaidTheme = document.documentElement.getAttribute("data-theme") === "dark" ? "dark" : "default";
      window.mermaid.initialize({ startOnLoad: false, theme: mermaidTheme, securityLevel: "strict" });
    } catch (e) { mermaidReady = false; }
  }

  function renderMarkdown(el, raw) {
    if (!markdownReady) { el.textContent = raw; return; }
    try {
      var html = window.marked.parse(raw || "", { gfm: true, breaks: true });
      var clean = window.DOMPurify.sanitize(html, {
        USE_PROFILES: { html: true },
        FORBID_ATTR: ["style"],
      });
      el.className = "message-bubble md-body";
      el.innerHTML = clean;
      var links = el.querySelectorAll("a[href]");
      for (var i = 0; i < links.length; i++) {
        links[i].target = "_blank";
        links[i].rel = "noopener noreferrer";
      }
    } catch (e) {
      el.className = "message-bubble";
      el.textContent = raw;
    }
  }

  function paintMermaid(view, source) {
    if (!mermaidReady) { paintMermaidSource(view, source); return; }
    view.textContent = "图表渲染中…";
    window.mermaid.render("mermaid-" + makeId(), source).then(function (result) {
      view.innerHTML = result.svg;
    }).catch(function () {
      paintMermaidSource(view, source);
    });
  }

  function paintSvg(view, source) {
    if (!markdownReady) { view.textContent = source; return; }
    try {
      var clean = window.DOMPurify.sanitize(source, {
        USE_PROFILES: { html: true, svg: true, svgFilters: true },
        ADD_TAGS: ["animate", "animateTransform", "animateMotion", "set"],
        FORBID_TAGS: ["script", "foreignObject"],
      });
      view.innerHTML = clean;
      var svg = view.querySelector("svg");
      if (!svg) { view.textContent = source; return; }
      var animations = svg.querySelectorAll("animate, animateTransform, animateMotion, set");
      for (var i = 0; i < animations.length; i++) {
        var name = (animations[i].getAttribute("attributeName") || "").toLowerCase();
        if (name.indexOf("href") >= 0 || name.indexOf("on") === 0) {
          animations[i].parentNode.removeChild(animations[i]);
        }
      }
      svg.style.display = "block";
      svg.style.maxWidth = "100%";
      svg.style.height = "auto";
      if (!svg.getAttribute("width")) svg.setAttribute("width", "100%");
      scheduleSvgRestart(view);
    } catch (e) {
      view.textContent = source;
    }
  }

  function restartSvgAnimations(view) {
    var svg = view.querySelector("svg");
    if (!svg) return;
    try {
      if (typeof svg.unpauseAnimations === "function") svg.unpauseAnimations();
      if (typeof svg.setCurrentTime === "function") svg.setCurrentTime(0);
      var anims = svg.querySelectorAll("animate, animateTransform, animateMotion, set");
      for (var i = 0; i < anims.length; i++) {
        var anim = anims[i];
        if (anim.getAttribute("begin") === "indefinite" && typeof anim.beginElement === "function") {
          anim.beginElement();
        }
      }
    } catch (e) {}
  }

  function scheduleSvgRestart(view) {
    window.setTimeout(function () { restartSvgAnimations(view); }, 80);
  }

  function paintDiagram(view, source, kind) {
    if (kind === "svg") paintSvg(view, source);
    else paintMermaid(view, source);
  }

  function paintMermaidSource(view, source) {
    view.innerHTML = "";
    var pre = document.createElement("pre");
    pre.textContent = source;
    view.appendChild(pre);
  }

  function renderMermaid(el) {
    if (state.busy) return;
    var blocks = el.querySelectorAll("pre > code.language-mermaid, pre > code.language-svg");
    for (var i = 0; i < blocks.length; i++) {
      (function (code) {
        var kind = code.classList.contains("language-svg") ? "svg" : "mermaid";
        var source = code.textContent;
        var pre = code.parentNode;
        var holder = document.createElement("div");
        holder.className = "md-mermaid";
        holder.dataset.ui = "diagram";
        var bar = document.createElement("div");
        bar.className = "md-mermaid-bar";
        var view = document.createElement("div");
        view.className = "md-mermaid-view";
        var showingSource = false;

        var toggle = document.createElement("button");
        toggle.title = "切换源码/图表";
        toggle.dataset.ui = "source";
        toggle.innerHTML = '<svg class="icon small"><use href="#i-code"/></svg>';
        var copy = document.createElement("button");
        copy.title = "复制 mermaid 源码";
        copy.dataset.ui = "copy";
        copy.innerHTML = '<svg class="icon small"><use href="#i-copy"/></svg>';
        var expand = document.createElement("button");
        expand.title = "放大查看";
        expand.dataset.ui = "expand";
        expand.innerHTML = '<svg class="icon small"><use href="#i-expand"/></svg>';
        bar.appendChild(toggle);
        bar.appendChild(copy);
        bar.appendChild(expand);
        if (kind === "svg") {
          var replay = document.createElement("button");
          replay.title = "重播动画";
          replay.dataset.ui = "replay";
          replay.innerHTML = '<svg class="icon small"><use href="#i-rotate"/></svg>';
          replay.onclick = function () { restartSvgAnimations(view); };
          bar.appendChild(replay);
        }
        holder.appendChild(bar);
        holder.appendChild(view);
        pre.parentNode.replaceChild(holder, pre);

        toggle.onclick = function () {
          showingSource = !showingSource;
          if (showingSource) paintMermaidSource(view, source);
          else paintDiagram(view, source, kind);
        };
        copy.onclick = function () { copyText(source); };
        expand.onclick = function () { openMermaidViewer(source, kind); };
        paintDiagram(view, source, kind);
      })(blocks[i]);
    }
  }

  function applyMermaidTransform() {
    $("mermaid-viewer-content").style.transform =
      "translate(" + state.mermaidPanX + "px," + state.mermaidPanY + "px) " +
      "rotate(" + state.mermaidRotation + "deg) " +
      "scale(" + state.mermaidScale + ")";
  }

  function rotateMermaidViewer() {
    state.mermaidRotation = (state.mermaidRotation + 90) % 360;
    applyMermaidTransform();
  }

  function openMermaidViewer(source, kind) {
    state.mermaidSource = source;
    state.diagramKind = kind || "mermaid";
    state.mermaidViewerSource = false;
    state.mermaidRotation = 0;
    state.mermaidScale = 1;
    state.mermaidPanX = 0;
    state.mermaidPanY = 0;
    $("mermaid-viewer").classList.remove("hidden");
    paintDiagram($("mermaid-viewer-content"), source, state.diagramKind);
    if (state.diagramKind === "svg") scheduleSvgRestart($("mermaid-viewer-content"));
    applyMermaidTransform();
  }

  function toggleMermaidViewerSource() {
    state.mermaidViewerSource = !state.mermaidViewerSource;
    var content = $("mermaid-viewer-content");
    if (state.mermaidViewerSource) paintMermaidSource(content, state.mermaidSource);
    else {
      paintDiagram(content, state.mermaidSource, state.diagramKind);
      if (state.diagramKind === "svg") scheduleSvgRestart(content);
    }
    applyMermaidTransform();
  }

  function closeMermaidViewer() {
    $("mermaid-viewer").classList.add("hidden");
  }

  var mermaidTouch = { mode: "", dist: 0, scale: 1, x: 0, y: 0, panX: 0, panY: 0 };

  function touchDistance(touches) {
    var dx = touches[0].clientX - touches[1].clientX;
    var dy = touches[0].clientY - touches[1].clientY;
    return Math.sqrt(dx * dx + dy * dy);
  }

  function bindMermaidTouch() {
    var body = $("mermaid-viewer-body");
    body.addEventListener("touchstart", function (e) {
      if (e.touches.length === 2) {
        mermaidTouch.mode = "pinch";
        mermaidTouch.dist = touchDistance(e.touches);
        mermaidTouch.scale = state.mermaidScale;
      } else if (e.touches.length === 1 && state.mermaidScale > 1) {
        mermaidTouch.mode = "pan";
        mermaidTouch.x = e.touches[0].clientX;
        mermaidTouch.y = e.touches[0].clientY;
        mermaidTouch.panX = state.mermaidPanX;
        mermaidTouch.panY = state.mermaidPanY;
      } else {
        mermaidTouch.mode = "";
      }
      if (mermaidTouch.mode) e.preventDefault();
    }, { passive: false });

    body.addEventListener("touchmove", function (e) {
      if (mermaidTouch.mode === "pinch" && e.touches.length === 2) {
        var dist = touchDistance(e.touches);
        if (mermaidTouch.dist > 0) {
          state.mermaidScale = Math.max(0.5, Math.min(5, mermaidTouch.scale * dist / mermaidTouch.dist));
          applyMermaidTransform();
        }
        e.preventDefault();
      } else if (mermaidTouch.mode === "pan" && e.touches.length === 1) {
        state.mermaidPanX = mermaidTouch.panX + e.touches[0].clientX - mermaidTouch.x;
        state.mermaidPanY = mermaidTouch.panY + e.touches[0].clientY - mermaidTouch.y;
        applyMermaidTransform();
        e.preventDefault();
      }
    }, { passive: false });

    body.addEventListener("touchend", function (e) {
      if (e.touches.length < 2 && mermaidTouch.mode === "pinch") {
        mermaidTouch.mode = "";
        if (state.mermaidScale <= 1.01) {
          state.mermaidScale = 1;
          state.mermaidPanX = 0;
          state.mermaidPanY = 0;
          applyMermaidTransform();
        }
      }
      if (e.touches.length === 0) mermaidTouch.mode = "";
    });
  }

  function actionRow(message) {
    var row = document.createElement("div");
    row.className = "assistant-actions";
    var actions = [
      ["copy", "复制", function () { copyText(message.content || ""); }],
      ["speaker", "语音播放", function () { speakText(message.content || ""); }],
      ["like", "点赞", function () { placeholder("已记录反馈"); }],
      ["dislike", "点踩", function () { placeholder("已记录反馈"); }],
      ["share", "分享", function () { placeholder("分享未开放"); }],
      ["token", "查看本轮 token 用量", function () { openUsage(message); }],
      ["regenerate", "重新生成", function () { regenerate(); }],
    ];
    actions.forEach(function (item) {
      var button = document.createElement("button");
      button.title = item[1];
      button.dataset.ui = item[0];
      if (item[0] === "regenerate") button.classList.add("action-right");
      button.innerHTML = '<svg class="icon small"><use href="#i-' + item[0] + '"/></svg>';
      button.onclick = item[2];
      row.appendChild(button);
    });
    return row;
  }

  function makeBlock(cls, label, body, defaultOpen) {
    var details = document.createElement("details");
    details.className = cls;
    details.dataset.ui = cls.replace(/-block$/, "");
    if (defaultOpen) details.open = true;
    var summary = document.createElement("summary");
    summary.dataset.ui = "expand";
    summary.innerHTML = '<svg class="icon small reasoning-chevron"><use href="#i-chevron"/></svg><span></span>';
    summary.querySelector("span").textContent = label;
    var content = document.createElement("div");
    content.className = "block-content";
    content.textContent = body || "";
    details.appendChild(summary);
    details.appendChild(content);
    return details;
  }

  function renderMessages() {
    var box = $("message-list");
    var welcome = $("welcome-state");
    if (welcome) welcome.classList.toggle("hidden", state.messages.length > 0);
    box.querySelectorAll(".message").forEach(function (node) { node.remove(); });
    var lastAssistant = -1;
    for (var li = state.messages.length - 1; li >= 0; li--) {
      if (state.messages[li].role === "assistant") { lastAssistant = li; break; }
    }
    state.messages.forEach(function (m, idx) {
      var row = document.createElement("div");
      row.className = "message " + m.role;
      row.dataset.ui = m.role;
      row.dataset.uiKey = String(idx);

      if (m.role === "route") {
        row.className = "message route agent-route-note";
        row.textContent = m.content || "";
        box.appendChild(row);
        return;
      }
      if (m.role === "system") {
        row.appendChild(makeBlock("system-block", "系统提示", m.content || "", false));
        box.appendChild(row);
        return;
      }
      if (m.role === "tool") {
        row.appendChild(makeBlock("tool-result-block", "工具结果", m.content || "", true));
        box.appendChild(row);
        return;
      }

      var isAssistant = m.role === "assistant";
      if (isAssistant && m.thought && m.thought !== "null") {
        var details = document.createElement("details");
        details.className = "reasoning-block";
        details.dataset.ui = "reasoning";
        details.open = !!m.thoughtExpanded;
        var thinking = state.busy && idx === lastAssistant && m.thinkMs == null && !state.stopped;
        var summary = document.createElement("summary");
        summary.dataset.ui = "expand";
        summary.innerHTML = (thinking && !details.open
          ? '<svg class="icon small reasoning-spinner"><use href="#i-spinner"/></svg>'
          : '<svg class="icon small reasoning-chevron"><use href="#i-chevron"/></svg>') + '<span></span>';
        var label = summary.lastChild;
        if (thinking) {
          label.textContent = "思考中 · ";
          label.appendChild(liveSeconds(m.thinkStart || state.turnStart));
        } else {
          label.textContent = m.thinkMs != null ? "已思考 " + formatSeconds(m.thinkMs) : "深度思考";
        }
        // 点击时浏览器尚未切换 open（默认行为在 click 之后），读到的是旧值，
        // 故取反立即写入新状态；流式重绘据此重建，展开得以保持。
        summary.onclick = function () { m.thoughtExpanded = !details.open; };
        var content = document.createElement("div");
        content.className = "reasoning-content";
        content.textContent = m.thought;
        details.appendChild(summary);
        details.appendChild(content);
        var collapse = document.createElement("div");
        collapse.className = "reasoning-collapse";
        var collapseBtn = document.createElement("button");
        collapseBtn.type = "button";
        collapseBtn.className = "reasoning-collapse-btn";
        collapseBtn.dataset.ui = "collapse";
        collapseBtn.setAttribute("aria-label", "收起思考");
        collapseBtn.innerHTML = '<svg class="icon small"><use href="#i-chevron"/></svg>';
        collapseBtn.onclick = function () {
          details.open = false;
          m.thoughtExpanded = false;
        };
        collapse.appendChild(collapseBtn);
        details.appendChild(collapse);
        row.appendChild(details);
      }
      // An assistant step with no text yet (thinking, calling tools) shows no
      // empty bubble; the turn status line below says what is going on.
      if (!isAssistant || m.content) {
        var bubble = document.createElement("div");
        bubble.className = "message-bubble";
        bubble.dataset.ui = "content";
        if (isAssistant) {
          renderMarkdown(bubble, m.content || "");
          renderMermaid(bubble);
        } else {
          bubble.textContent = m.content || "";
        }
        row.appendChild(bubble);
      }
      // 工具调用排在回答之后：每步结构为 思考 → 回答 → 工具。
      if (isAssistant && m.toolCalls && m.toolCalls.length) {
        m.toolCalls.forEach(function (call) {
          var body = "参数：" + (call.arguments || "{}");
          if (call.result) body += "\n结果：" + call.result;
          var block = makeBlock("tool-call-block state-" + (call.state || "over"), "调用工具 · " + (call.name || ""), body, false);
          row.appendChild(block);
        });
      }
      if (isAssistant && idx === lastAssistant && !state.busy) row.appendChild(actionRow(m));
      box.appendChild(row);
    });
    if (state.busy && !state.stopped) box.appendChild(turnStatusRow());
    box.scrollTop = box.scrollHeight;
  }

  /* ---------- 回合状态：阶段、计时、停止 ---------- */

  // What the running turn is doing: wait | think | tool | write.
  function setPhase(kind, name) {
    state.phase = { kind: kind, name: name || "" };
  }

  function turnStatusRow() {
    var row = document.createElement("div");
    row.className = "message turn-status";
    row.dataset.ui = "status";
    var phase = state.phase || { kind: "wait" };
    var text = phase.kind === "think" ? "思考中" :
      phase.kind === "tool" ? "调用 " + phase.name :
      phase.kind === "write" ? "生成中" : "等待回复";
    row.innerHTML = '<svg class="icon small reasoning-spinner"><use href="#i-spinner"/></svg><span></span>';
    var label = row.lastChild;
    label.textContent = text + " · ";
    label.appendChild(liveSeconds(state.turnStart));
    return row;
  }

  // A seconds counter the ticker keeps current without a re-render.
  function liveSeconds(since) {
    var span = document.createElement("span");
    span.className = "live-secs";
    span.dataset.since = String(since || Date.now());
    span.textContent = formatSeconds(Date.now() - Number(span.dataset.since));
    return span;
  }

  function formatSeconds(ms) {
    var s = Math.max(0, Math.round(Number(ms) / 1000));
    return s < 60 ? s + " 秒" : Math.floor(s / 60) + " 分 " + (s % 60) + " 秒";
  }

  var liveTicker = null;
  function startTicker() {
    if (liveTicker) return;
    liveTicker = setInterval(function () {
      var now = Date.now();
      document.querySelectorAll(".live-secs").forEach(function (node) {
        node.textContent = formatSeconds(now - Number(node.dataset.since));
      });
    }, 1000);
  }
  function stopTicker() {
    if (liveTicker) { clearInterval(liveTicker); liveTicker = null; }
  }

  // While the open chat runs, its send button is the stop button.
  function syncSendButton() {
    var busy = state.busy && !state.stopped && onChatPage();
    $("composer").classList.toggle("busy", busy);
    $("send-btn").disabled = state.busy && !busy;
    $("send-btn").querySelector("use").setAttribute("href", busy ? "#i-stop" : "#i-send");
    $("send-btn").setAttribute("aria-label", busy ? "停止生成" : "发送");
  }

  /* ---------- token 用量 ---------- */

  function sumUsage(list) {
    var total = { input: 0, output: 0, reasoning: 0, cached: 0, thinkMs: 0, calls: 0 };
    list.forEach(function (m) {
      if (m.thinkMs != null) total.thinkMs += Number(m.thinkMs);
      if (!m.usage) return;
      total.calls += 1;
      total.input += Number(m.usage.input) || 0;
      total.output += Number(m.usage.output) || 0;
      total.reasoning += Number(m.usage.reasoning) || 0;
      total.cached += Number(m.usage.cached) || 0;
    });
    return total;
  }

  function usageLine(u) {
    var parts = ["输入 " + fmtNum(u.input), "输出 " + fmtNum(u.output)];
    if (u.reasoning) parts.push("其中推理 " + fmtNum(u.reasoning));
    if (u.cached) parts.push("缓存命中 " + fmtNum(u.cached));
    return parts.join(" · ");
  }

  function fmtNum(n) { return String(Math.round(Number(n) || 0)).replace(/\B(?=(\d{3})+(?!\d))/g, ","); }

  // The turn holding this message: every assistant step since its user message.
  function openUsage(message) {
    var at = state.messages.indexOf(message);
    var from = at;
    while (from > 0 && state.messages[from - 1].role !== "user") from--;
    var steps = state.messages.slice(from, at + 1).filter(function (m) { return m.role === "assistant"; });
    var assistants = state.messages.filter(function (m) { return m.role === "assistant"; });
    var turn = sumUsage(steps);
    var session = sumUsage(assistants);
    var body = $("usage-body");
    body.textContent = "";
    function section(title, lines) {
      var h = document.createElement("div");
      h.className = "usage-title";
      h.textContent = title;
      body.appendChild(h);
      lines.forEach(function (text) {
        var p = document.createElement("div");
        p.className = "usage-line";
        p.textContent = text;
        body.appendChild(p);
      });
    }
    if (!turn.calls) {
      section("本轮", ["服务商未提供用量数据" + (turn.thinkMs ? "；思考 " + formatSeconds(turn.thinkMs) : "")]);
    } else {
      section("本轮（" + steps.length + " 次模型调用）", [
        "合计 " + fmtNum(turn.input + turn.output) + " tokens",
        usageLine(turn),
      ].concat(turn.thinkMs ? ["思考 " + formatSeconds(turn.thinkMs)] : []));
      if (steps.length > 1) {
        section("每一步", steps.map(function (m, i) {
          return (i + 1) + ". " + (m.usage ? usageLine(m.usage) : "未提供") +
            (m.thinkMs != null ? " · 思考 " + formatSeconds(m.thinkMs) : "");
        }));
      }
    }
    if (session.calls) {
      section("整个对话", ["合计 " + fmtNum(session.input + session.output) + " tokens · " + session.calls + " 次调用", usageLine(session)]);
    }
    $("usage-modal").classList.remove("hidden");
  }

  var renderTimer = null;
  function scheduleRender() {
    if (renderTimer) return;
    renderTimer = window.setTimeout(function () { renderTimer = null; renderMessages(); }, 80);
  }
  function flushRender() {
    if (renderTimer) { window.clearTimeout(renderTimer); renderTimer = null; }
    renderMessages();
  }

  function copyText(text) {
    try {
      if (navigator.clipboard && navigator.clipboard.writeText) {
        navigator.clipboard.writeText(text);
      } else {
        var area = document.createElement("textarea");
        area.value = text;
        document.body.appendChild(area);
        area.select();
        document.execCommand("copy");
        document.body.removeChild(area);
      }
      placeholder("已复制");
    } catch (e) { placeholder("复制失败"); }
  }

  function speakText(text) {
    try {
      if (!window.speechSynthesis) { placeholder("语音朗读不可用"); return; }
      window.speechSynthesis.cancel();
      window.speechSynthesis.speak(new SpeechSynthesisUtterance(text));
    } catch (e) { placeholder("语音朗读不可用"); }
  }

  /* ---------- 会话 ---------- */

  function closeRevealedConversations() {
    var nodes = document.querySelectorAll(".conversation-wrap.revealed");
    for (var i = 0; i < nodes.length; i++) {
      nodes[i].classList.remove("revealed");
      var inner = nodes[i].querySelector(".conversation-item-inner");
      if (inner) inner.style.transform = "";
    }
  }

  function agentTitle(kind) {
    if (!kind || kind === "chat") return "";
    if (kind === "auto") return "自动选择";
    return state.agentNames[kind] || kind;
  }

  function conversationGroupOf(session) {
    var title = agentTitle(session.agentKind);
    if (title) return title;
    return session.workspacePath ? agentTitle("workspace") : "对话";
  }

  function renderConversationList(containerId, items) {
    var list = $(containerId);
    var swipeToDelete = containerId !== "sidebar-conversation-list";
    list.textContent = "";
    var grouped = {};
    items.forEach(function (s) {
      var group = conversationGroupOf(s);
      (grouped[group] = grouped[group] || []).push(s);
    });
    var groups = Object.keys(grouped).map(function (name) {
      var sorted = grouped[name].slice().sort(function (a, b) {
        return (Number(b.updatedAt) || 0) - (Number(a.updatedAt) || 0);
      });
      return { name: name, items: sorted, latest: Number(sorted[0].updatedAt) || 0 };
    }).sort(function (a, b) { return b.latest - a.latest; });
    groups.forEach(function (group) {
      // One named container per agent, so a reader knows whose sessions these are.
      var section = document.createElement("div");
      section.className = "conversation-group";
      section.dataset.ui = "group";
      section.dataset.uiKey = group.name;
      var heading = document.createElement("div");
      heading.className = "conversation-group-title";
      heading.dataset.ui = "title";
      heading.textContent = group.name;
      section.appendChild(heading);
      list.appendChild(section);
      group.items.forEach(function (s) {
      var wrap = document.createElement("div");
      wrap.className = "conversation-wrap";
      wrap.dataset.ui = "session";
      wrap.dataset.uiKey = String(s.sessionId);

      var reveal = null;
      if (swipeToDelete) {
        reveal = document.createElement("div");
        reveal.className = "conversation-delete-reveal";
        var remove = document.createElement("button");
        remove.className = "conversation-reveal-btn";
        remove.setAttribute("aria-label", "删除会话");
        remove.dataset.ui = "delete";
        remove.innerHTML = '<svg class="icon"><use href="#i-delete"/></svg>';
        remove.onclick = function () {
          confirmDelete(
            "确定删除会话「" + (s.title || "未命名会话") + "」吗？此操作不可恢复。",
            function () { deleteSession(Number(s.sessionId)); },
          );
        };
        reveal.appendChild(remove);
      }

      var button = document.createElement("button");
      button.className = "conversation-item conversation-item-inner";
      button.dataset.ui = "open";
      button.dataset.id = String(s.sessionId);
      button.dataset.steps = JSON.stringify(s.stepIds || []);
      button.dataset.title = s.title || "未命名会话";
      button.dataset.workspace = s.workspacePath || "";
      button.dataset.agent = s.agentKind || "chat";
      // Long-press opens the action sheet; exposed to device-link as an action.
      button.dataset.uiActions = "longPress";
      button.__uiActions = {
        longPress: function () {
          var rect = button.getBoundingClientRect();
          openSessionActions(Number(button.dataset.id), button.dataset.title, rect.left + 40, rect.bottom);
        },
      };
      var name = document.createElement("span");
      name.className = "conversation-title";
      name.textContent = s.title || "未命名会话";
      var updated = document.createElement("span");
      updated.className = "conversation-time";
      updated.textContent = formatTime(s.updatedAt);
      button.appendChild(name);
      button.appendChild(updated);
      button.onclick = function () {
        if (Date.now() < (state.suppressClickUntil || 0)) return;
        if (wrap.classList.contains("revealed")) {
          closeRevealedConversations();
          state.suppressClickUntil = Date.now() + 300;
          return;
        }
        openSession(Number(button.dataset.id), JSON.parse(button.dataset.steps || "[]"), button.dataset.title, button.dataset.workspace, button.dataset.agent);
      };
      var pressTimer = null;
      var startX = 0, startY = 0;
      function beginPress(x, y) {
        startX = x; startY = y;
        pressTimer = setTimeout(function () {
          pressTimer = null;
          if (state.navGestureActive) return;
          state.suppressClickUntil = Date.now() + 600;
          var rect = button.getBoundingClientRect();
          openSessionActions(Number(button.dataset.id), button.dataset.title, rect.left + 40, rect.bottom);
        }, 500);
      }
      function cancelPress() { if (pressTimer) { clearTimeout(pressTimer); pressTimer = null; } }
      var swipeX = 0, swipeY = 0, baseX = 0, swiping = false, decided = false;
      wrap.addEventListener("touchstart", function (e) {
        if (e.touches.length !== 1) return;
        swipeX = e.touches[0].clientX;
        swipeY = e.touches[0].clientY;
        baseX = wrap.classList.contains("revealed") ? -64 : 0;
        swiping = swipeToDelete;
        decided = false;
        beginPress(swipeX, swipeY);
      }, { passive: true });
      wrap.addEventListener("touchmove", function (e) {
        if (e.touches.length !== 1) return;
        var dx = e.touches[0].clientX - swipeX;
        var dy = e.touches[0].clientY - swipeY;
        if (Math.abs(dx) > 10 || Math.abs(dy) > 10) cancelPress();
        if (!swiping) return;
        if (!decided) {
          if (Math.abs(dx) < 8 && Math.abs(dy) < 8) return;
          if (Math.abs(dy) > Math.abs(dx)) { swiping = false; return; }
          decided = true;
          closeRevealedConversations();
        }
        if (e.cancelable) e.preventDefault();
        var x = Math.max(-64, Math.min(0, baseX + dx));
        button.style.transition = "none";
        button.style.transform = "translateX(" + x + "px)";
      }, { passive: false });
      function finishSwipe() {
        cancelPress();
        if (!swiping) return;
        swiping = false;
        button.style.transition = "";
        var match = /translateX\((-?\d+)px\)/.exec(button.style.transform);
        var x = match ? Number(match[1]) : (wrap.classList.contains("revealed") ? -64 : 0);
        if (x <= -32) {
          wrap.classList.add("revealed");
          button.style.transform = "translateX(-64px)";
          state.suppressClickUntil = Date.now() + 300;
        } else {
          wrap.classList.remove("revealed");
          button.style.transform = "";
        }
      }
      wrap.addEventListener("touchend", finishSwipe);
      wrap.addEventListener("touchcancel", finishSwipe);
      button.addEventListener("mousedown", function (e) { beginPress(e.clientX, e.clientY); });
      button.addEventListener("mousemove", function (e) {
        if (Math.abs(e.clientX - startX) > 10 || Math.abs(e.clientY - startY) > 10) cancelPress();
      });
      button.addEventListener("mouseup", cancelPress);
      button.addEventListener("mouseleave", cancelPress);
      button.addEventListener("contextmenu", function (e) {
        e.preventDefault();
        state.suppressClickUntil = Date.now() + 600;
        openSessionActions(Number(button.dataset.id), button.dataset.title, e.clientX, e.clientY);
      });
      if (reveal) wrap.appendChild(reveal);
      wrap.appendChild(button);
      section.appendChild(wrap);
      });
    });
  }

  function loadSessions() {
    return call("session.list").then(function (result) {
      var items = (result && result.sessions) || [];
      renderConversationList("sidebar-conversation-list", items);
    }).catch(showError);
  }

  function openSession(id, stepIds, title, workspacePath, agentKind) {
    return requireDeviceAuthForSession(workspacePath || "").then(function (ok) {
      if (!ok) return;
      resetSessionToggles();
      state.dataReturnToChat = false;
      state.returnToRouter = false;
      state.sessionId = id;
      state.sessionTitle = title || "Mobile Agent";
      state.agentKind = agentKind || "chat";
      state.pendingWorkspacePath = "";
      state.activeWorkspacePath = workspacePath || "";
      $("chat-title").textContent = state.sessionTitle;
      showWorkspaceBadge(workspaceNameForPath(workspacePath), false);
      syncAgentChip();
      renderMentionList();
      var steps = stepIds || [];
      // Routing notes come from their own table; a missing list just means none.
      var routesByStep = {};
      var routesLoaded = call("route.list", { sessionId: id }).then(function (result) {
        ((result && result.routes) || []).forEach(function (r) {
          if (r.stepId != null) routesByStep[r.stepId] = r;
        });
      }).catch(function () {});
      return Promise.all(steps.map(function (stepId) {
        return call("message.list", { step_id: stepId }).then(function (result) {
          return (result && result.messages) || [];
        });
      }).concat([routesLoaded])).then(function (groups) {
        groups = groups.slice(0, steps.length);
        // 每个 step 一组消息；按 step 分组渲染，重现 turn 内各步的分离。
        var resultsById = {};
        groups.forEach(function (group) {
          group.forEach(function (m) {
            if (m.role === "tool" && m.toolCallId) resultsById[m.toolCallId] = m.content || "";
          });
        });
        var out = [];
        var turnNo = 0;
        var stepInTurn = 0;
        groups.forEach(function (group, stepIndex) {
          // 含 user 消息的 step 是一个新 turn 的第一步。
          var startsTurn = group.some(function (m) { return m.role === "user"; });
          if (startsTurn) { turnNo += 1; stepInTurn = 1; }
          else { stepInTurn += 1; }
          var stepMessages = group.filter(function (m) {
            if (m.role !== "user" && m.role !== "assistant" && m.role !== "system") return false;
            if (m.role === "assistant") {
              var c = cleanText(m.content);
              var t = cleanText(m.thought);
              var hasCalls = m.tool_calls && m.tool_calls.length;
              if (!c && !t && !hasCalls) return false;
            }
            return true;
          }).map(function (m) {
            var item = { role: m.role, content: cleanText(m.content), thought: cleanText(m.thought), step: stepIndex };
            if (m.role === "assistant") {
              if (m.thinkMs != null) item.thinkMs = Number(m.thinkMs);
              if (m.usage) item.usage = m.usage;
            }
            if (m.role === "assistant" && m.tool_calls && m.tool_calls.length) {
              item.toolCalls = m.tool_calls.map(function (c) {
                return { id: c.id, name: c.function && c.function.name, arguments: c.function && c.function.arguments, result: resultsById[c.id] || "", state: "over" };
              });
            }
            return item;
          });
          if (!stepMessages.length) return;
          var route = routesByStep[steps[stepIndex]];
          if (route) {
            var at = stepMessages.findIndex(function (m) { return m.role === "user"; });
            stepMessages.splice(Math.max(0, at), 0, { role: "route", content: routeNote(route) });
          }
          out = out.concat(stepMessages);
        });
        state.currentTurn = Math.max(1, turnNo);
        state.messages = out;
        flushRender();
        toggleSidebar(false);
        openPage("chat");
        persistUI();
      });
    }).catch(showError);
  }

  /* ---------- 新对话：选择智能体 ---------- */

  function openAgentPicker() {
    var list = $("agent-picker-list");
    list.textContent = "";
    pickableAgents().forEach(function (agent) {
      var kind = agent.id === "main" ? "chat" : agent.id;
      var button = document.createElement("button");
      button.className = "theme-option" + (state.agentKind === kind ? " active" : "");
      button.dataset.ui = "agent";
      button.dataset.uiKey = agent.id;
      button.innerHTML = '<span></span><svg class="icon small theme-check"><use href="#i-check"/></svg>';
      button.firstChild.textContent = (agent.name || agent.id) + (agent.description ? " — " + agent.description : "");
      button.onclick = function () {
        $("agent-picker").classList.add("hidden");
        setNewChatAgent(kind);
      };
      list.appendChild(button);
    });
    $("agent-picker").classList.remove("hidden");
  }

  /* ---------- 输入框 @ 指定智能体 ---------- */

  function agentKindOf(agent) { return agent.id === "main" ? "chat" : agent.id; }

  /* The composer is shared by the main pages. On the chat page it talks to
     the open chat; on a side page (智能体/创作/云盘/我的) it always starts a new
     one, addressed to state.sideAgent, and on 云盘 › 设备目录 bound to the
     folder being browsed. */
  var COMPOSER_TABS = ["agents", "create", "cloud", "profile"];

  function onChatPage() { return state.page === "chat"; }

  function syncComposer() {
    var show = onChatPage() || (!state.page && COMPOSER_TABS.indexOf(state.tab) >= 0);
    $("composer").classList.toggle("hidden", !show);
    $("composer").classList.toggle("side", !onChatPage());
    syncSendButton();
    syncAgentChip();
    renderMentionList();
  }

  // The folder a side-page message is bound to: the active device folder,
  // while 云盘 › 设备目录 is on screen.
  function composerFolder() {
    if (onChatPage() || state.page || state.tab !== "cloud" || state.cloudSub !== "device") return null;
    return state.deviceAuthorized ? state.activeDeviceEntry : null;
  }

  function composerIsNew() {
    return !onChatPage() || (!state.sessionId && !state.messages.length && !state.busy);
  }

  function composerAgent() { return onChatPage() ? state.agentKind : state.sideAgent; }

  // Start the new chat a side-page message asked for, then send it there.
  function sendFromSidePage() {
    var text = $("input-textarea").value.trim();
    if (!text) return;
    if (state.busy) { placeholder("当前对话还在进行，请稍后"); return; }
    var kind = state.sideAgent;
    var folder = composerFolder();
    state.sideAgent = "auto";
    if (kind === "operator" && !folder) {
      $("input-textarea").value = "";
      updateComposerFromInput();
      runUiCommand(text);
      return;
    }
    var started = folder
      ? newSessionForWorkspace(folder.path, folder.name || folder.path)
      : Promise.resolve(newSession() || true);
    started.then(function (ok) {
      if (!ok) { $("input-textarea").value = text; updateComposerFromInput(); return; }
      // "auto" means the new-chat default, which the setting may make main.
      if (!folder && kind !== "auto") setNewChatAgent(kind);
      $("input-textarea").value = text;
      send();
    });
  }

  // Who answers an unsent new chat; a started conversation keeps its agent.
  function setNewChatAgent(kind) {
    if (!onChatPage()) {
      state.sideAgent = kind;
      syncAgentChip();
      return;
    }
    state.agentKind = kind;
    $("chat-title").textContent = agentTitle(kind) || "Mobile Agent";
    syncDataPageButton();
    syncAgentChip();
    persistUI();
  }

  function syncAgentChip() {
    var folder = composerFolder();
    var label = "";
    if (folder) {
      label = "在「" + (folder.name || folder.path) + "」中 · " + agentTitle("workspace");
    } else if (composerIsNew() && composerAgent() !== "auto" && !(onChatPage() && state.pendingWorkspacePath)) {
      // A folder chat always goes to the file agent; its badge already says so.
      label = "交给 " + (agentTitle(composerAgent()) || "Mobile Agent");
    }
    $("agent-chip").classList.toggle("hidden", !label);
    // Only a chosen agent can be cleared; the folder follows the page.
    $("agent-chip-clear").classList.toggle("hidden", !!folder);
    $("agent-chip-label").textContent = label;
  }

  function findAgent(token) {
    var t = token.toLowerCase();
    var all = pickableAgents();
    for (var i = 0; i < all.length; i++) {
      if (all[i].id.toLowerCase() === t || (all[i].name || "").toLowerCase() === t) return all[i];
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
    var options = q == null ? [] : pickableAgents().filter(function (a) {
      return !q || a.id.toLowerCase().indexOf(q) === 0 || (a.name || "").toLowerCase().indexOf(q) >= 0;
    });
    box.textContent = "";
    box.classList.toggle("hidden", !options.length);
    options.forEach(function (agent) {
      var item = document.createElement("button");
      item.className = "mention-item";
      item.dataset.ui = "agent";
      item.dataset.uiKey = agent.id;
      var name = document.createElement("b");
      name.textContent = agent.name || agent.id;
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

  /* ---------- 自动选择（路由）页 ---------- */

  function openRouterPage() {
    openPage("router");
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
      empty.textContent = "还没有路由记录";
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
      to.textContent = "→ " + (r.name || r.agentId);
      meta.appendChild(to);
      meta.appendChild(document.createTextNode(
        (r.reason ? " · " + r.reason : "") + " · " + formatTime(Number(r.createdAt))
      ));
      item.appendChild(text);
      item.appendChild(meta);
      item.onclick = function () {
        openSessionById(Number(r.sessionId)).then(function () {
          if (state.page === "chat") state.returnToRouter = true;
        });
      };
      box.appendChild(item);
    });
  }

  function openSessionById(id) {
    return call("session.list").then(function (result) {
      var items = (result && result.sessions) || [];
      var found = items.filter(function (s) { return Number(s.sessionId) === id; })[0];
      if (!found) { placeholder("该对话已不存在"); loadRouterHistory(); return; }
      return openSession(id, found.stepIds || [], found.title, found.workspacePath, found.agentKind);
    }).catch(showError);
  }

  // Stay here while the router decides; the routed event opens the new
  // conversation, and back from it returns here.
  function sendFromRouter(text) {
    text = (text || "").trim();
    if (!text || state.busy) return;
    newSession();
    state.agentKind = "auto";
    $("chat-title").textContent = agentTitle("auto");
    $("input-textarea").value = text;
    $("router-input").value = "";
    state.routerPending = true;
    state.returnToRouter = true;
    openPage("router");
    $("router-status").textContent = "正在选择智能体…";
    $("router-status").classList.remove("hidden");
    send();
  }

  function bindRouterMic(node) {
    var holding = false;
    function down(e) {
      if (e.cancelable) e.preventDefault();
      if (holding || state.busy) return;
      holding = true;
      node.classList.add("recording");
      node.textContent = "松开结束";
      commandRecorder.start();
    }
    function up() {
      if (!holding) return;
      holding = false;
      node.classList.remove("recording");
      node.textContent = "按住说话";
      commandRecorder.finish(function (text) {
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

  function routeNote(route) {
    var name = route.name || route.agentId;
    if (route.routed === false) return "自动选择：未能判断，交给「" + name + "」" + (route.reason ? " · " + route.reason : "");
    return "自动选择：交给「" + name + "」" + (route.reason ? " · " + route.reason : "");
  }

  function openNotesPage() {
    openPage("notes");
    loadNotes();
  }

  function loadNotes() {
    return call("note.list", {}).then(function (result) {
      renderNotes((result && result.notes) || []);
    }).catch(function () { renderNotes([]); });
  }

  function closeRevealedNotes() {
    var nodes = document.querySelectorAll(".notes-item.revealed");
    for (var i = 0; i < nodes.length; i++) {
      nodes[i].classList.remove("revealed");
      var inner = nodes[i].querySelector(".notes-item-inner");
      if (inner) inner.style.transform = "";
    }
  }

  function renderNotes(items) {
    var list = $("notes-list");
    list.textContent = "";
    $("notes-empty").classList.toggle("hidden", items.length > 0);
    items.forEach(function (note) {
      var title = note.title || "未命名记忆";
      var item = document.createElement("div");
      item.className = "notes-item";
      item.dataset.ui = "note";
      item.dataset.uiKey = String(note.id);

      var reveal = document.createElement("div");
      reveal.className = "notes-delete-reveal";
      var remove = document.createElement("button");
      remove.className = "notes-reveal-btn";
      remove.setAttribute("aria-label", "删除笔记");
      remove.dataset.ui = "delete";
      remove.innerHTML = '<svg class="icon"><use href="#i-delete"/></svg>';
      remove.onclick = function () {
        confirmDelete(
          "确定删除「" + title + "」吗？此操作不可恢复。",
          function () {
            call("note.delete", { id: note.id }).then(loadNotes).catch(showError);
          },
          "删除灵感记忆",
        );
      };
      reveal.appendChild(remove);

      var inner = document.createElement("div");
      inner.className = "notes-item-inner";
      var heading = document.createElement("div");
      heading.className = "notes-title";
      heading.textContent = title;
      var edit = document.createElement("button");
      edit.className = "notes-edit";
      edit.setAttribute("aria-label", "编辑笔记");
      edit.dataset.ui = "edit";
      edit.innerHTML = '<svg class="icon small"><use href="#i-edit"/></svg>';
      edit.onclick = function (event) { event.stopPropagation(); openNoteEditor(note.id); };
      heading.appendChild(edit);
      var content = document.createElement("div");
      content.className = "notes-content";
      content.textContent = note.description || "";
      var date = document.createElement("div");
      date.className = "notes-date";
      date.textContent = "记录于 " + formatTime(note.createdAt) + " · 修改于 " + formatTime(note.updatedAt);
      inner.appendChild(heading);
      inner.appendChild(content);
      inner.appendChild(date);

      var startX = 0, startY = 0, baseX = 0, dragging = false, decided = false;
      item.addEventListener("touchstart", function (event) {
        if (event.touches.length !== 1) return;
        startX = event.touches[0].clientX;
        startY = event.touches[0].clientY;
        baseX = item.classList.contains("revealed") ? -64 : 0;
        dragging = true;
        decided = false;
      }, { passive: true });
      item.addEventListener("touchmove", function (event) {
        if (!dragging || event.touches.length !== 1) return;
        var dx = event.touches[0].clientX - startX;
        var dy = event.touches[0].clientY - startY;
        if (!decided) {
          if (Math.abs(dx) < 8 && Math.abs(dy) < 8) return;
          if (Math.abs(dy) > Math.abs(dx)) { dragging = false; return; }
          decided = true;
          closeRevealedNotes();
        }
        if (event.cancelable) event.preventDefault();
        var x = Math.max(-64, Math.min(0, baseX + dx));
        inner.style.transition = "none";
        inner.style.transform = "translateX(" + x + "px)";
      }, { passive: false });
      function finishSwipe() {
        if (!dragging) return;
        dragging = false;
        inner.style.transition = "";
        var match = /translateX\((-?\d+)px\)/.exec(inner.style.transform);
        var x = match ? Number(match[1]) : (item.classList.contains("revealed") ? -64 : 0);
        if (x <= -32) {
          item.classList.add("revealed");
          inner.style.transform = "translateX(-64px)";
        } else {
          item.classList.remove("revealed");
          inner.style.transform = "";
        }
      }
      item.addEventListener("touchend", finishSwipe);
      item.addEventListener("touchcancel", finishSwipe);

      item.appendChild(reveal);
      item.appendChild(inner);
      list.appendChild(item);
    });
  }

  function openNoteEditor(id) {
    state.noteEditId = id || null;
    $("note-editor-title").textContent = id ? "编辑笔记" : "新建笔记";
    $("note-title-input").value = "";
    $("note-description-input").value = "";
    if (id) {
      call("note.get", { id: id }).then(function (result) {
        var note = result && result.note;
        if (!note) return;
        $("note-title-input").value = note.title || "";
        $("note-description-input").value = note.description || "";
      }).catch(showError);
    }
    openPage("note-editor");
  }

  function saveNote() {
    var title = $("note-title-input").value.trim();
    var description = $("note-description-input").value.trim();
    if (!description) { placeholder("内容不能为空"); return; }
    var params = { title: title || "未命名记忆", description: description };
    var request = "note.create";
    if (state.noteEditId) {
      request = "note.update";
      params.id = state.noteEditId;
    }
    call(request, params).then(function () {
      openNotesPage();
    }).catch(showError);
  }

  function openRecordsPage() {
    openPage("records");
    loadRecords();
  }

  function loadRecords() {
    return call("record.list", {}).then(function (result) {
      renderRecords((result && result.records) || []);
    }).catch(function () { renderRecords([]); });
  }

  function closeRevealedRecords() {
    var nodes = document.querySelectorAll(".records-item.revealed");
    for (var i = 0; i < nodes.length; i++) {
      nodes[i].classList.remove("revealed");
      var inner = nodes[i].querySelector(".records-item-inner");
      if (inner) inner.style.transform = "";
    }
  }

  function renderRecords(items) {
    var list = $("records-list");
    list.textContent = "";
    $("records-empty").classList.toggle("hidden", items.length > 0);
    items.forEach(function (record) {
      var item = document.createElement("div");
      item.className = "records-item";
      item.dataset.ui = "record";
      item.dataset.uiKey = String(record.id);

      var reveal = document.createElement("div");
      reveal.className = "records-delete-reveal";
      var remove = document.createElement("button");
      remove.className = "records-reveal-btn";
      remove.setAttribute("aria-label", "删除记录");
      remove.dataset.ui = "delete";
      remove.innerHTML = '<svg class="icon"><use href="#i-delete"/></svg>';
      remove.onclick = function () {
        confirmDelete(
          "确定删除这条记录吗？此操作不可恢复。",
          function () {
            call("record.delete", { id: record.id }).then(loadRecords).catch(showError);
          },
          "删除日常记录",
        );
      };
      reveal.appendChild(remove);

      var inner = document.createElement("div");
      inner.className = "records-item-inner";
      var heading = document.createElement("div");
      heading.className = "records-heading";
      var time = document.createElement("span");
      time.className = "records-time";
      time.textContent = formatRecordTime(record.time);
      var edit = document.createElement("button");
      edit.className = "records-edit";
      edit.setAttribute("aria-label", "编辑记录");
      edit.dataset.ui = "edit";
      edit.innerHTML = '<svg class="icon small"><use href="#i-edit"/></svg>';
      edit.onclick = function (e) { e.stopPropagation(); openRecordEditor(record.id); };
      heading.appendChild(time);
      heading.appendChild(edit);
      var content = document.createElement("div");
      content.className = "records-content";
      content.textContent = record.event || "";
      inner.appendChild(heading);
      inner.appendChild(content);

      var startX = 0, startY = 0, baseX = 0, dragging = false, decided = false;
      item.addEventListener("touchstart", function (event) {
        if (event.touches.length !== 1) return;
        startX = event.touches[0].clientX;
        startY = event.touches[0].clientY;
        baseX = item.classList.contains("revealed") ? -64 : 0;
        dragging = true;
        decided = false;
      }, { passive: true });
      item.addEventListener("touchmove", function (event) {
        if (!dragging || event.touches.length !== 1) return;
        var dx = event.touches[0].clientX - startX;
        var dy = event.touches[0].clientY - startY;
        if (!decided) {
          if (Math.abs(dx) < 8 && Math.abs(dy) < 8) return;
          if (Math.abs(dy) > Math.abs(dx)) { dragging = false; return; }
          decided = true;
          closeRevealedRecords();
        }
        if (event.cancelable) event.preventDefault();
        var x = Math.max(-64, Math.min(0, baseX + dx));
        inner.style.transition = "none";
        inner.style.transform = "translateX(" + x + "px)";
      }, { passive: false });
      function finishSwipe() {
        if (!dragging) return;
        dragging = false;
        inner.style.transition = "";
        var match = /translateX\((-?\d+)px\)/.exec(inner.style.transform);
        var x = match ? Number(match[1]) : (item.classList.contains("revealed") ? -64 : 0);
        if (x <= -32) {
          item.classList.add("revealed");
          inner.style.transform = "translateX(-64px)";
        } else {
          item.classList.remove("revealed");
          inner.style.transform = "";
        }
      }
      item.addEventListener("touchend", finishSwipe);
      item.addEventListener("touchcancel", finishSwipe);

      item.appendChild(reveal);
      item.appendChild(inner);
      list.appendChild(item);
    });
  }

  function openRecordEditor(id) {
    state.recordEditId = id ? Number(id) : null;
    $("record-editor-title").textContent = id ? "编辑记录" : "新建记录";
    $("record-event-input").value = "";
    $("record-time-label").textContent = "记录于 " + formatRecordTime(Date.now()) + "（不可修改）";
    if (id) {
      call("record.get", { id: id }).then(function (result) {
        var record = result && result.record;
        if (!record) return;
        $("record-event-input").value = record.event || "";
        $("record-time-label").textContent = "记录于 " + formatRecordTime(record.time) + "（不可修改）";
      }).catch(showError);
    }
    openPage("record-editor");
  }

  function saveRecord() {
    var event = $("record-event-input").value.trim();
    if (!event) { placeholder("事件不能为空"); return; }
    var params = { event: event };
    var request = "record.add";
    if (state.recordEditId) {
      request = "record.update";
      params.id = state.recordEditId;
    }
    call(request, params).then(function () {
      state.recordEditId = null;
      openRecordsPage();
    }).catch(showError);
  }

  function openVoicePage() {
    openPage("voice");
    loadVoiceList();
  }

  function loadVoiceList() {
    return call("voice.list", {}).then(function (result) {
      renderVoiceList((result && result.records) || []);
    }).catch(function () { renderVoiceList([]); });
  }

  function formatDuration(ms) {
    var total = Math.round((Number(ms) || 0) / 1000);
    var m = Math.floor(total / 60);
    var s = total % 60;
    return m + ":" + (s < 10 ? "0" : "") + s;
  }

  function closeRevealedVoices() {
    var nodes = document.querySelectorAll(".voice-item.revealed");
    for (var i = 0; i < nodes.length; i++) {
      nodes[i].classList.remove("revealed");
      var inner = nodes[i].querySelector(".voice-item-inner");
      if (inner) inner.style.transform = "";
    }
  }

  function renderVoiceList(items) {
    var list = $("voice-list");
    list.textContent = "";
    $("voice-empty").classList.toggle("hidden", items.length > 0);
    $("voice-export-all-btn").disabled = items.length === 0;
    items.forEach(function (record) {
      var item = document.createElement("div");
      item.className = "voice-item";
      item.dataset.ui = "voice";
      item.dataset.uiKey = String(record.id);

      var reveal = document.createElement("div");
      reveal.className = "voice-delete-reveal";
      var remove = document.createElement("button");
      remove.className = "voice-reveal-btn";
      remove.setAttribute("aria-label", "删除录音");
      remove.dataset.ui = "delete";
      remove.innerHTML = '<svg class="icon"><use href="#i-delete"/></svg>';
      remove.onclick = function () {
        confirmDelete(
          "确定删除这条录音吗？音频与文本将被一并删除，不可恢复。",
          function () {
            call("voice.delete", { id: record.id }).then(loadVoiceList).catch(showError);
          },
          "删除录音",
        );
      };
      reveal.appendChild(remove);

      var inner = document.createElement("div");
      inner.className = "voice-item-inner";
      var preview = record.correctedText || record.rawText || "未转写";
      var head = document.createElement("div");
      head.className = "voice-item-head";
      head.textContent = formatTime(record.createdAt) + " · " + formatDuration(record.durationMs);
      var body = document.createElement("div");
      body.className = "voice-item-preview";
      body.textContent = preview;
      inner.appendChild(head);
      inner.appendChild(body);

      var startX = 0, startY = 0, baseX = 0, dragging = false, decided = false;
      item.addEventListener("touchstart", function (event) {
        if (event.touches.length !== 1) return;
        startX = event.touches[0].clientX;
        startY = event.touches[0].clientY;
        baseX = item.classList.contains("revealed") ? -64 : 0;
        dragging = true;
        decided = false;
      }, { passive: true });
      item.addEventListener("touchmove", function (event) {
        if (!dragging || event.touches.length !== 1) return;
        var dx = event.touches[0].clientX - startX;
        var dy = event.touches[0].clientY - startY;
        if (!decided) {
          if (Math.abs(dx) < 8 && Math.abs(dy) < 8) return;
          if (Math.abs(dy) > Math.abs(dx)) { dragging = false; return; }
          decided = true;
          closeRevealedVoices();
        }
        if (event.cancelable) event.preventDefault();
        var x = Math.max(-64, Math.min(0, baseX + dx));
        inner.style.transition = "none";
        inner.style.transform = "translateX(" + x + "px)";
      }, { passive: false });
      function finishSwipe() {
        if (!dragging) return;
        dragging = false;
        inner.style.transition = "";
        var match = /translateX\((-?\d+)px\)/.exec(inner.style.transform);
        var x = match ? Number(match[1]) : (item.classList.contains("revealed") ? -64 : 0);
        if (x <= -32) {
          item.classList.add("revealed");
          inner.style.transform = "translateX(-64px)";
        } else {
          item.classList.remove("revealed");
          inner.style.transform = "";
        }
      }
      item.addEventListener("touchend", finishSwipe);
      item.addEventListener("touchcancel", finishSwipe);

      inner.dataset.ui = "open";
      inner.onclick = function () {
        if (item.classList.contains("revealed")) { closeRevealedVoices(); return; }
        openVoiceDetail(record.id);
      };

      item.appendChild(reveal);
      item.appendChild(inner);
      list.appendChild(item);
    });
  }

  function openVoiceDetail(id) {
    state.voiceDetailId = id;
    state.currentItem = String(id);
    state.voicePlaying = false;
    $("voice-corrected-input").value = "";
    $("voice-raw-text").textContent = "";
    $("voice-duration").textContent = "";
    $("voice-retry-row").classList.add("hidden");
    $("voice-play-btn").textContent = "播放";
    call("voice.get", { id: id }).then(function (result) {
      var record = result && result.record;
      if (!record) return;
      $("voice-raw-text").textContent = record.rawText || "（无原始转录）";
      $("voice-corrected-input").value = record.correctedText || "";
      $("voice-duration").textContent = "时长 " + formatDuration(record.durationMs);
      $("voice-retry-row").classList.toggle("hidden", record.status !== "error");
    }).catch(showError);
    openPage("voice-detail");
  }

  function saveVoiceDetail() {
    var id = state.voiceDetailId;
    if (!id) return;
    var text = $("voice-corrected-input").value;
    call("voice.update", { id: id, correctedText: text }).then(function () {
      placeholder("已保存");
    }).catch(showError);
  }

  function retryVoiceDetail() {
    var id = state.voiceDetailId;
    if (!id) return;
    call("voice.transcribe", { id: id }).then(function (result) {
      var record = result && result.record;
      if (!record) return;
      $("voice-raw-text").textContent = record.rawText || "（无原始转录）";
      $("voice-corrected-input").value = record.correctedText || "";
      $("voice-retry-row").classList.toggle("hidden", record.status !== "error");
    }).catch(showError);
  }

  function toggleVoicePlay() {
    if (state.voicePlaying) {
      if (window.Agent && window.Agent.stopAudio) window.Agent.stopAudio();
      state.voicePlaying = false;
      $("voice-play-btn").textContent = "播放";
      return;
    }
    if (!state.voiceDetailId) return;
    call("voice.get", { id: state.voiceDetailId }).then(function (result) {
      var record = result && result.record;
      if (!record) return;
      return nativeCall("playAudio")(record.audioPath).then(function () {
        state.voicePlaying = false;
        $("voice-play-btn").textContent = "播放";
      });
    }).then(function () {
      if (!state.voicePlaying) {
        state.voicePlaying = true;
        $("voice-play-btn").textContent = "停止";
      }
    }).catch(showError);
  }

  function exportVoiceRecords(ids) {
    if (!window.Agent || !window.Agent.exportVoice) { placeholder("当前环境不支持导出"); return; }
    nativeCall("exportVoice")(JSON.stringify(ids)).then(function (result) {
      if (result && result.cancelled) placeholder("已取消导出");
      else if (result && result.ok) setStatus("已导出 " + (result.name || "文件"), true);
    }).catch(showError);
  }

  function deleteVoiceDetail() {
    var id = state.voiceDetailId;
    if (!id) return;
    confirmDelete("确定删除这条录音吗？音频与文本将被一并删除，不可恢复。", function () {
      if (state.voicePlaying && window.Agent && window.Agent.stopAudio) window.Agent.stopAudio();
      call("voice.delete", { id: id }).then(function () {
        closePage();
        openVoicePage();
      }).catch(showError);
    }, "删除录音");
  }

  function newSession(inherit) {
    var snapshot = null;
    if (inherit) {
      snapshot = {
        agentKind: state.agentKind,
        model: state.model,
        deepThink: state.deepThink,
        search: state.search,
        workspace: state.activeWorkspacePath || state.pendingWorkspacePath
      };
    }
    resetSessionToggles();
    state.dataReturnToChat = false;
    state.sessionId = null;
    state.sessionTitle = "Mobile Agent";
    // The first message goes through the router unless the setting says main.
    state.agentKind = chatSettings.newAgent === "main" ? "chat" : "auto";
    state.returnToRouter = false;
    state.pendingWorkspacePath = "";
    state.activeWorkspacePath = "";
    state.messages = [];
    $("chat-title").textContent = agentTitle(state.agentKind) || "Mobile Agent";
    showWorkspaceBadge("", false);
    renderMessages();
    toggleSidebar(false);
    openPage("chat");
    $("input-textarea").value = "";
    setComposerMode("normal");
    autoResizeInput();
    if (snapshot) {
      state.agentKind = snapshot.agentKind;
      state.model = snapshot.model;
      state.deepThink = snapshot.deepThink;
      state.search = snapshot.search;
      state.pendingWorkspacePath = snapshot.workspace;
      state.activeWorkspacePath = "";
      var deep = $("deep-think-toggle");
      deep.classList.toggle("active", state.deepThink);
      deep.setAttribute("aria-pressed", state.deepThink ? "true" : "false");
      if (snapshot.workspace) showWorkspaceBadge(workspaceNameForPath(snapshot.workspace), false);
      if (agentTitle(state.agentKind)) $("chat-title").textContent = agentTitle(state.agentKind);
      syncDataPageButton();
    }
    syncAgentChip();
    renderMentionList();
    $("input-textarea").focus();
    persistUI();
  }

  // 以某个 Agent Profile 开新会话；首条消息随 agent 参数在服务端建会话并冻结快照。
  function newAgentSession(id) {
    newSession();
    if (id === "auto") return;
    setNewChatAgent(!id || id === "main" ? "chat" : id);
  }

  function newNoteSession() { newAgentSession("note"); }

  function newRecordSession() { newAgentSession("record"); }

  var AGENT_ICONS = {
    auto: "i-sparkle", main: "i-chat", note: "i-bulb", record: "i-paste", manager: "i-settings",
    workspace: "i-folder", operator: "i-desktop",
  };
  var AUTO_AGENT = { id: "auto", name: "自动选择", description: "说什么都行，自动交给合适的智能体" };
  // Hidden from agent.list (it never owns a conversation), but addressable:
  // a message to it runs as a UI command instead of starting a chat.
  var UI_AGENT = { id: "operator", name: "界面助手", description: "操作本应用界面：打开页面、回到某个会话、切换开关" };
  function pickableAgents() { return [AUTO_AGENT].concat(state.agents, [UI_AGENT]); }
  var LONG_PRESS_EDIT_MS = 550;

  // Long-press without stealing the click: a fired long-press swallows the
  // click that follows it. Also exposed to device-link as a longPress action.
  function bindLongPress(node, onLongPress) {
    var timer = null;
    var fired = false;
    var startX = 0, startY = 0;
    function cancel() { if (timer) { clearTimeout(timer); timer = null; } }
    function down(e) {
      fired = false;
      var t = e.touches && e.touches[0];
      startX = t ? t.clientX : e.clientX;
      startY = t ? t.clientY : e.clientY;
      cancel();
      timer = setTimeout(function () { timer = null; fired = true; onLongPress(); }, LONG_PRESS_EDIT_MS);
    }
    function move(e) {
      var t = e.touches && e.touches[0];
      var x = t ? t.clientX : e.clientX, y = t ? t.clientY : e.clientY;
      if (Math.abs(x - startX) > 10 || Math.abs(y - startY) > 10) cancel();
    }
    node.addEventListener("touchstart", down, { passive: true });
    node.addEventListener("touchmove", move, { passive: true });
    node.addEventListener("touchend", cancel);
    node.addEventListener("touchcancel", cancel);
    node.addEventListener("contextmenu", function (e) { e.preventDefault(); });
    node.addEventListener("click", function (e) {
      if (fired) { fired = false; e.stopImmediatePropagation(); e.preventDefault(); }
    }, true);
    node.dataset.uiActions = ((node.dataset.uiActions || "") + " longPress").trim();
    node.__uiActions = Object.assign(node.__uiActions || {}, { longPress: onLongPress });
  }

  function renderAgentGrid() {
    var grid = $("agent-grid");
    if (!grid) return;
    grid.innerHTML = "";
    if (!state.agents.length) {
      var empty = document.createElement("div");
      empty.className = "agent-card-desc";
      empty.textContent = "暂无智能体";
      grid.appendChild(empty);
      return;
    }
    pickableAgents().forEach(function (agent) {
      var card = document.createElement("button");
      card.className = "agent-card";
      card.dataset.ui = "agent-card";
      card.dataset.uiKey = agent.id;
      card.dataset.agent = agent.id;
      var icon = document.createElementNS("http://www.w3.org/2000/svg", "svg");
      icon.setAttribute("class", "icon agent-card-icon");
      var use = document.createElementNS("http://www.w3.org/2000/svg", "use");
      use.setAttribute("href", "#" + (AGENT_ICONS[agent.id] || "i-sparkle"));
      icon.appendChild(use);
      var name = document.createElement("span");
      name.className = "agent-card-name";
      name.dataset.ui = "name";
      name.textContent = agent.name || agent.id;
      var desc = document.createElement("span");
      desc.className = "agent-card-desc";
      desc.dataset.ui = "description";
      desc.textContent = agent.description || "";
      var tag = document.createElement("span");
      tag.className = "agent-card-tag";
      tag.dataset.ui = "id";
      tag.textContent = agent.id;
      card.appendChild(icon);
      card.appendChild(name);
      card.appendChild(desc);
      card.appendChild(tag);
      card.onclick = function () { newAgentSession(agent.id); };
      if (agent.id !== "auto" && agent.id !== "operator") bindLongPress(card, function () { openAgentEditor(agent.id); });
      grid.appendChild(card);
    });
    var hint = document.createElement("p");
    hint.className = "placeholder-note agent-grid-hint";
    hint.textContent = "长按卡片可编辑；「创建智能体」可新建";
    grid.appendChild(hint);
  }

  function loadAgents() {
    return call("agent.list").then(function (result) {
      state.agents = (result && result.agents) || [];
      state.agents.forEach(function (agent) {
        if (agent.id !== "main") state.agentNames[agent.id] = agent.name || agent.id;
      });
      renderAgentGrid();
    }).catch(function () { renderAgentGrid(); });
  }

  /* ---------- 智能体编辑 ---------- */

  // Background work a UI-tree reader should wait for (reported as screen.busy).
  function trackBusy(promise) {
    state.pendingWork = (state.pendingWork || 0) + 1;
    return promise.finally(function () { state.pendingWork -= 1; });
  }

  // Tool list is fixed per app build; fetch once.
  var agentToolsCache = null;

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
        head.textContent = tool.group;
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
    openPage("create-agent");
    $("agent-editor-title").textContent = id ? "编辑智能体" : "创建智能体";
    $("agent-draft-box").classList.toggle("hidden", !!id);
    $("agent-draft-input").value = "";
    $("agent-delete-btn").classList.add("hidden");
    fillAgentForm({ tools: [] }).catch(showError);
    if (!id) return;
    call("agent.get", { id: id }).then(function (profile) {
      if (state.editAgentId !== id) return;
      fillAgentForm(profile);
      if (profile.custom) {
        $("agent-delete-btn").textContent = profile.builtin ? "恢复默认" : "删除";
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
    if (!params.name) { placeholder("请填写名称"); return; }
    if (state.editAgentId) params.id = state.editAgentId;
    $("agent-save-btn").disabled = true;
    trackBusy(call("agent.save", params)).then(function () {
      placeholder("已保存「" + params.name + "」");
      state.editAgentId = null;
      return loadAgents().then(function () { closePage(); showTab("agents"); });
    }).catch(showError).finally(function () { $("agent-save-btn").disabled = false; });
  }

  function deleteAgent() {
    var id = state.editAgentId;
    if (!id) return;
    var restoring = $("agent-delete-btn").textContent === "恢复默认";
    confirmAction(
      restoring ? "恢复为内置版本？你的修改将丢失。" : "确定删除这个智能体吗？已有对话不受影响。",
      function () {
        call("agent.delete", { id: id }).then(function () {
          placeholder(restoring ? "已恢复默认" : "已删除");
          state.editAgentId = null;
          return loadAgents().then(function () { closePage(); showTab("agents"); });
        }).catch(showError);
      },
      restoring ? "恢复默认" : "删除智能体",
      restoring ? "恢复" : "删除",
    );
  }

  function draftAgent() {
    var request = $("agent-draft-input").value.trim();
    if (!request) { placeholder("先用一句话描述你想要的智能体"); return; }
    var btn = $("agent-draft-btn");
    btn.disabled = true;
    btn.textContent = "生成中…";
    trackBusy(call("agent.draft", { request: request })).then(fillAgentForm).catch(showError).finally(function () {
      btn.disabled = false;
      btn.textContent = "AI 生成草稿";
    });
  }

  /* ---------- 语音操控（界面助手） ---------- */

  var commandStatusTimer = null;
  var FAB_SIZE = 48;
  var FAB_MARGIN = 14;
  var FAB_IDLE_MS = 3000;
  var FAB_DRAG_SLOP = 8;
  // Kotlin owns the values (config.get); these only cover the first paint.
  var uiAssistant = { fab: false, tap: "sheet", side: "right", y: null };
  var chatSettings = { newAgent: "auto" };

  function showCommandStatus(text, hideAfterMs) {
    var node = $("command-status");
    if (commandStatusTimer) { clearTimeout(commandStatusTimer); commandStatusTimer = null; }
    node.textContent = text;
    node.classList.remove("hidden");
    if (hideAfterMs) commandStatusTimer = setTimeout(function () { node.classList.add("hidden"); }, hideAfterMs);
  }

  function openCommandSheet() {
    if (state.commandRunning || commandRecorder.active) return;
    $("command-input").value = "";
    $("command-sheet").classList.remove("hidden");
  }

  function closeCommandSheet() { $("command-sheet").classList.add("hidden"); }

  function describeUiStep(event) {
    if (event.name === "ui.view") return "查看界面";
    var args = {};
    try { args = JSON.parse(event.arguments || "{}"); } catch (e) {}
    var target = String(args.node_id || "").split("/").pop();
    return (args.action || "操作") + (target && target !== "screen" ? " · " + target : "");
  }

  function setCommandWorking(working) {
    $("ui-command-fab").classList.toggle("working", working);
    wakeFab();
  }

  // The sheet closes first so the assistant sees (and acts on) the real screen.
  function runUiCommand(text) {
    text = (text || "").trim();
    if (!text || state.commandRunning) return;
    closeCommandSheet();
    state.commandRunning = true;
    setCommandWorking(true);
    var steps = 0;
    showCommandStatus("正在执行：" + text);
    call("ui.command", { text: text }, function (event) {
      if (event.type !== "ui-step") return;
      steps += 1;
      showCommandStatus("第 " + steps + " 步：" + describeUiStep(event));
    }).then(function (result) {
      showCommandStatus((result && result.content) || "已完成", 4000);
    }).catch(function (error) {
      showCommandStatus("没能完成：" + error.message, 6000);
    }).finally(function () {
      state.commandRunning = false;
      setCommandWorking(false);
    });
  }

  // One recording at a time, shared by the sheet's hold-to-talk and the
  // button's tap-to-listen. Transcribed once (nothing is kept), then run.
  var commandRecorder = {
    active: false,
    start: function (onStarted) {
      if (this.active || state.commandRunning) return;
      if (!window.Agent || !window.Agent.startRecording) { placeholder("当前环境不支持录音"); return; }
      if (!hasRecordPermission()) {
        placeholder("需要麦克风权限");
        if (window.Agent.openAppSettings) nativeCall("openAppSettings")();
        return;
      }
      var self = this;
      self.active = true;
      setCommandWorking(true);
      nativeCall("startRecording")().then(function () {
        if (onStarted) onStarted();
      }).catch(function (err) {
        self.active = false;
        setCommandWorking(false);
        placeholder(err.message || "录音启动失败");
      });
    },
    finish: function (onText) {
      if (!this.active) return Promise.resolve();
      var self = this;
      self.active = false;
      showCommandStatus("正在识别…");
      return nativeCall("stopRecording")().then(function (audio) {
        return call("asr.once", { audioPath: audio.audioPath });
      }).then(function (result) {
        var text = ((result && result.text) || "").trim();
        // Silence often comes back as bare punctuation ("。"): nothing to run.
        if (!/[\p{L}\p{N}]/u.test(text)) { showCommandStatus("没听清，请再说一次", 3000); return; }
        if (onText) { onText(text); return; }
        $("command-input").value = text;
        runUiCommand(text);
      }).catch(function (err) {
        showCommandStatus("没能识别：" + (err.message || "转写失败"), 4000);
      }).finally(function () {
        if (!state.commandRunning) setCommandWorking(false);
      });
    }
  };

  function bindCommandMic(node) {
    var holding = false;
    function down(e) {
      if (e.cancelable) e.preventDefault();
      if (holding) return;
      holding = true;
      node.classList.add("recording");
      node.textContent = "松开结束";
      commandRecorder.start();
    }
    function up() {
      if (!holding) return;
      holding = false;
      node.classList.remove("recording");
      node.textContent = "按住说话";
      closeCommandSheet();
      commandRecorder.finish();
    }
    node.addEventListener("touchstart", down);
    node.addEventListener("touchend", up);
    node.addEventListener("touchcancel", up);
    node.addEventListener("mousedown", down);
    node.addEventListener("mouseup", up);
    node.addEventListener("mouseleave", up);
  }

  // Tap: open the sheet, or (tap mode "listen") start / stop listening.
  function onFabTap() {
    if (state.commandRunning) { showCommandStatus("助手正在执行，请稍候", 2000); return; }
    if (uiAssistant.tap !== "listen") { openCommandSheet(); return; }
    if (commandRecorder.active) { commandRecorder.finish(); return; }
    commandRecorder.start(function () { showCommandStatus("正在听…说完再点一下按钮"); });
  }

  /* 悬浮按钮：可拖动，松手吸附到左右边缘，位置存入设置。 */

  var fabIdleTimer = null;

  function wakeFab() {
    var fab = $("ui-command-fab");
    fab.classList.remove("idle");
    if (fabIdleTimer) clearTimeout(fabIdleTimer);
    fabIdleTimer = setTimeout(function () {
      if (!state.commandRunning && !commandRecorder.active) fab.classList.add("idle");
    }, FAB_IDLE_MS);
  }

  // Vertical room: below the top bar, above the composer.
  function fabBounds() {
    var stage = $("main-stage").getBoundingClientRect();
    var bottomReserve = 150;
    var minTop = 60;
    var maxTop = Math.max(minTop, stage.height - bottomReserve - FAB_SIZE);
    return { width: stage.width, minTop: minTop, maxTop: maxTop };
  }

  function placeFab() {
    var fab = $("ui-command-fab");
    fab.classList.toggle("hidden", !uiAssistant.fab);
    if (!uiAssistant.fab) return;
    var b = fabBounds();
    var top = uiAssistant.y == null ? b.maxTop : b.minTop + uiAssistant.y * (b.maxTop - b.minTop);
    fab.style.top = Math.round(Math.min(b.maxTop, Math.max(b.minTop, top))) + "px";
    fab.style.left = (uiAssistant.side === "left" ? FAB_MARGIN : b.width - FAB_SIZE - FAB_MARGIN) + "px";
  }

  function bindFab(fab) {
    var drag = null;
    var dragged = false;
    fab.addEventListener("pointerdown", function (e) {
      wakeFab();
      var rect = fab.getBoundingClientRect();
      var stage = $("main-stage").getBoundingClientRect();
      drag = { id: e.pointerId, x: e.clientX, y: e.clientY,
        left: rect.left - stage.left, top: rect.top - stage.top, moving: false };
      dragged = false;
    });
    fab.addEventListener("pointermove", function (e) {
      if (!drag || e.pointerId !== drag.id) return;
      var dx = e.clientX - drag.x, dy = e.clientY - drag.y;
      if (!drag.moving) {
        if (Math.abs(dx) < FAB_DRAG_SLOP && Math.abs(dy) < FAB_DRAG_SLOP) return;
        drag.moving = true;
        fab.setPointerCapture(e.pointerId);
        fab.classList.add("dragging");
      }
      var b = fabBounds();
      fab.style.left = Math.min(b.width - FAB_SIZE, Math.max(0, drag.left + dx)) + "px";
      fab.style.top = Math.min(b.maxTop, Math.max(b.minTop, drag.top + dy)) + "px";
    });
    function end(e) {
      if (!drag || e.pointerId !== drag.id) return;
      var moved = drag.moving;
      drag = null;
      if (!moved) return;
      dragged = true;
      fab.classList.remove("dragging");
      var b = fabBounds();
      var left = parseFloat(fab.style.left) || 0;
      var top = parseFloat(fab.style.top) || b.minTop;
      saveUiAssistant({
        side: left + FAB_SIZE / 2 < b.width / 2 ? "left" : "right",
        y: b.maxTop > b.minTop ? Math.round((top - b.minTop) / (b.maxTop - b.minTop) * 1000) / 1000 : 0,
      });
    }
    fab.addEventListener("pointerup", end);
    fab.addEventListener("pointercancel", end);
    // A drag ends with a click on the same element; only a real tap acts.
    fab.addEventListener("click", function () {
      if (dragged) { dragged = false; return; }
      wakeFab();
      onFabTap();
    });
    if (window.ResizeObserver) {
      var observer = new ResizeObserver(placeFab);
      observer.observe($("main-stage"));
      observer.observe($("page-stack"));
    }
    wakeFab();
  }

  // Loaded once at boot; anything that shows the values waits for it.
  var uiAssistantReady = null;

  function loadUiAssistant() {
    if (uiAssistantReady) return uiAssistantReady;
    uiAssistantReady = call("config.get").then(function (config) {
      if (config && config.uiAssistant) uiAssistant = config.uiAssistant;
      if (config && config.chat) applyChatSettings(config.chat);
      placeFab();
    }).catch(placeFab);
    return uiAssistantReady;
  }

  function saveUiAssistant(patch) {
    Object.keys(patch).forEach(function (key) { uiAssistant[key] = patch[key]; });
    placeFab();
    return call("config.set", { payload: { uiAssistant: patch } }).then(function (config) {
      if (config && config.uiAssistant) uiAssistant = config.uiAssistant;
      placeFab();
    }).catch(showError);
  }

  // An untouched new chat follows the setting as soon as it is known or changed.
  function applyChatSettings(chat) {
    chatSettings = chat;
    var untouched = !state.sessionId && !state.busy && state.messages.length === 0 &&
      (state.agentKind === "auto" || state.agentKind === "chat");
    if (!untouched) return;
    state.agentKind = chat.newAgent === "main" ? "chat" : "auto";
    $("chat-title").textContent = agentTitle(state.agentKind) || "Mobile Agent";
    syncAgentChip();
  }

  function renderTrash(body) {
    call("trash.list").then(function (result) {
      if (state.currentItem !== "trash") return;
      var note = body.querySelector(".placeholder-note");
      body.textContent = "";
      var items = (result && result.sessions) || [];
      if (!items.length) {
        var empty = document.createElement("p");
        empty.className = "placeholder-note";
        empty.textContent = "回收站是空的";
        body.appendChild(empty);
      }
      items.forEach(function (s) {
        var row = document.createElement("div");
        row.className = "trash-item";
        row.dataset.ui = "trashed";
        row.dataset.uiKey = String(s.sessionId);
        var title = document.createElement("div");
        title.className = "router-item-text";
        title.textContent = s.title || "未命名会话";
        var meta = document.createElement("div");
        meta.className = "router-item-meta";
        meta.textContent = (agentTitle(s.agentId === "main" ? "chat" : s.agentId) || "对话") +
          " · " + formatTime(Number(s.expiresAt)) + " 自动清除";
        var actions = document.createElement("div");
        actions.className = "row trash-actions";
        var purge = document.createElement("button");
        purge.className = "ghost";
        purge.dataset.ui = "purge";
        purge.textContent = "彻底删除";
        purge.onclick = function () {
          confirmDelete("彻底删除对话「" + (s.title || "未命名会话") + "」？此操作不可恢复。", function () {
            call("trash.purge", { sessionId: s.sessionId }).then(function () { renderTrash(body); }).catch(showError);
          });
        };
        var restore = document.createElement("button");
        restore.className = "primary";
        restore.dataset.ui = "restore";
        restore.textContent = "恢复";
        restore.onclick = function () {
          call("trash.restore", { sessionId: s.sessionId }).then(function () {
            placeholder("已恢复");
            loadSessions();
            renderTrash(body);
          }).catch(showError);
        };
        actions.appendChild(purge);
        actions.appendChild(restore);
        row.appendChild(title);
        row.appendChild(meta);
        row.appendChild(actions);
        body.appendChild(row);
      });
      if (note) body.appendChild(note);
    }).catch(showError);
  }

  function renderNewChatSettings(body) {
    loadUiAssistant().then(function () {
      if (state.currentItem !== "newChat") return;
      var note = body.querySelector(".placeholder-note");
      body.textContent = "";
      var head = document.createElement("div");
      head.className = "agent-tool-group";
      head.textContent = "新对话的第一条消息交给";
      body.appendChild(head);
      [["auto", "自动选择：先判断该交给哪个智能体（多一次模型调用）"], ["main", "对话：直接用通用对话智能体"]].forEach(function (option) {
        var button = document.createElement("button");
        button.className = "theme-option" + (chatSettings.newAgent === option[0] ? " active" : "");
        button.dataset.ui = "new-agent";
        button.dataset.uiKey = option[0];
        button.innerHTML = '<span></span><svg class="icon small theme-check"><use href="#i-check"/></svg>';
        button.firstChild.textContent = option[1];
        button.onclick = function () {
          body.querySelectorAll("[data-ui='new-agent']").forEach(function (node) {
            node.classList.toggle("active", node === button);
          });
          call("config.set", { payload: { chat: { newAgent: option[0] } } }).then(function (config) {
            if (config && config.chat) applyChatSettings(config.chat);
          }).catch(showError);
        };
        body.appendChild(button);
      });
      if (note) body.appendChild(note);
    });
  }

  function renderUiAssistantSettings(body) {
    loadUiAssistant().then(function () {
      if (state.currentItem !== "uiAssistant") return;
      var note = body.querySelector(".placeholder-note");
      body.textContent = "";
      fillUiAssistantSettings(body);
      if (note) body.appendChild(note);
    });
  }

  function fillUiAssistantSettings(body) {
    function section(text) {
      var head = document.createElement("div");
      head.className = "agent-tool-group";
      head.textContent = text;
      body.appendChild(head);
    }
    var showRow = document.createElement("label");
    showRow.className = "theme-option";
    var showText = document.createElement("span");
    showText.textContent = "显示悬浮按钮";
    var show = document.createElement("input");
    show.type = "checkbox";
    show.checked = !!uiAssistant.fab;
    show.dataset.ui = "show-fab";
    show.setAttribute("aria-label", "显示悬浮按钮");
    show.onchange = function () { saveUiAssistant({ fab: show.checked }); };
    showRow.appendChild(showText);
    showRow.appendChild(show);
    body.appendChild(showRow);

    section("轻点悬浮按钮时");
    [["sheet", "打开指令面板（输入或按住说话）"], ["listen", "直接开始听，再点一下结束"]].forEach(function (option) {
      var button = document.createElement("button");
      button.className = "theme-option" + (uiAssistant.tap === option[0] ? " active" : "");
      button.dataset.ui = "tap";
      button.dataset.uiKey = option[0];
      button.innerHTML = '<span></span><svg class="icon small theme-check"><use href="#i-check"/></svg>';
      button.firstChild.textContent = option[1];
      button.onclick = function () {
        saveUiAssistant({ tap: option[0] });
        body.querySelectorAll("[data-ui='tap']").forEach(function (node) {
          node.classList.toggle("active", node === button);
        });
      };
      body.appendChild(button);
    });

    var row = document.createElement("div");
    row.className = "row";
    var reset = document.createElement("button");
    reset.className = "ghost";
    reset.dataset.ui = "reset-position";
    reset.textContent = "重置按钮位置";
    reset.onclick = function () { saveUiAssistant({ side: null, y: null }); placeholder("已重置"); };
    var open = document.createElement("button");
    open.className = "primary";
    open.dataset.ui = "open-assistant";
    open.textContent = "打开界面助手";
    open.onclick = openCommandSheet;
    row.appendChild(reset);
    row.appendChild(open);
    body.appendChild(row);
  }

  function regenerate() {
    var lastUser = null;
    for (var i = state.messages.length - 1; i >= 0; i--) {
      if (state.messages[i].role === "user") { lastUser = state.messages[i]; break; }
    }
    if (!lastUser) return;
    $("input-textarea").value = lastUser.content;
    updateComposerFromInput();
    send();
  }

  /* ---------- 输入区三态 ---------- */

  function setComposerMode(mode) {
    state.composerMode = mode;
    var node = $("composer");
    node.classList.remove("mode-normal", "mode-content");
    node.classList.add("mode-" + mode);
  }

  function autoResizeInput() {
    var area = $("input-textarea");
    area.style.height = "auto";
    area.style.height = Math.max(44, Math.min(area.scrollHeight, 120)) + "px";
  }

  function updateComposerFromInput() {
    var hasText = $("input-textarea").value.trim().length > 0;
    var mode = hasText ? "content" : "normal";
    if (state.composerMode !== mode) setComposerMode(mode);
    autoResizeInput();
    renderMentionList();
    persistUI();
  }

  /* ---------- 语音转写 ---------- */

  function nativeCall(method) {
    return function () {
      var args = Array.prototype.slice.call(arguments);
      return new Promise(function (resolve, reject) {
        var id = makeId();
        pending[id] = function (event) {
          if (event.type === "result") resolve(event.result);
          else if (event.type === "error") reject(new Error(event.error || "调用失败"));
        };
        args.push(id);
        window.Agent[method].apply(window.Agent, args);
      });
    };
  }

  function hasRecordPermission() {
    return !!(window.Agent && window.Agent.recordPermission && window.Agent.recordPermission());
  }

  function setVoiceStatus(text) {
    var node = $("voice-status");
    if (!node) return;
    if (!text) { node.classList.add("hidden"); node.textContent = ""; return; }
    node.classList.remove("hidden");
    node.textContent = text;
  }

  var LONG_PRESS_MS = 450;

  function bindVoiceLongPress(node) {
    var startX = 0, startY = 0;
    function cancelTimer() {
      if (state.voiceLongPressTimer) { clearTimeout(state.voiceLongPressTimer); state.voiceLongPressTimer = null; }
    }
    function down(e) {
      if (state.busy || state.voiceRecording) return;
      var touch = e.touches && e.touches[0];
      startX = touch ? touch.clientX : e.clientX;
      startY = touch ? touch.clientY : e.clientY;
      cancelTimer();
      state.voiceLongPressTimer = setTimeout(function () {
        state.voiceLongPressTimer = null;
        beginVoiceRecording();
      }, LONG_PRESS_MS);
    }
    function move(e) {
      if (!state.voiceLongPressTimer) return;
      var touch = e.touches && e.touches[0];
      var x = touch ? touch.clientX : e.clientX;
      var y = touch ? touch.clientY : e.clientY;
      if (Math.abs(x - startX) > 10 || Math.abs(y - startY) > 10) cancelTimer();
    }
    function up() {
      cancelTimer();
      if (state.voiceRecording) finishVoiceRecording();
    }
    node.addEventListener("touchstart", down, { passive: true });
    node.addEventListener("touchmove", move, { passive: true });
    node.addEventListener("touchend", up);
    node.addEventListener("touchcancel", up);
    node.addEventListener("mousedown", down);
    node.addEventListener("mousemove", move);
    node.addEventListener("mouseup", up);
    node.addEventListener("mouseleave", up);
  }

  function beginVoiceRecording() {
    if (state.busy || state.voiceRecording) return;
    if (!window.Agent || !window.Agent.startRecording) { placeholder("当前环境不支持录音"); return; }
    if (!hasRecordPermission()) {
      setVoiceStatus("需要麦克风权限，点输入框开启");
      if (window.Agent.openAppSettings) nativeCall("openAppSettings")();
      return;
    }
    state.voiceRecording = true;
    $("input-textarea").blur();
    nativeCall("startRecording")().then(function () {
      setVoiceStatus("录音中… 松开结束");
    }).catch(function (e) {
      state.voiceRecording = false;
      setVoiceStatus("");
      placeholder(e.message || "录音启动失败");
    });
  }

  function finishVoiceRecording() {
    if (!state.voiceRecording) return;
    setVoiceStatus("转写中…");
    nativeCall("stopRecording")().then(function (audio) {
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
      placeholder(e.message || "转写失败");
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
      ? (record.error || "转写失败，可重试或手动输入")
      : "可编辑后发送；原始转录：" + (record.rawText || "（空）");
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
    if (!text) { placeholder("文本为空，已取消"); closeTranscriptModal(); return; }
    call("voice.update", { id: record.id, correctedText: text }).catch(function () {}).finally(function () {
      closeTranscriptModal();
      $("input-textarea").value = text;
      updateComposerFromInput();
      send();
    });
  }

  function retryTranscript() {
    var record = state.voicePending;
    if (!record || !record.id) return;
    $("voice-transcript-retry-btn").classList.add("hidden");
    $("voice-transcript-hint").textContent = "重新转写中…";
    call("voice.transcribe", { id: record.id }).then(function (updated) {
      state.voicePending = updated;
      $("voice-transcript-input").value = updated.correctedText || updated.rawText || "";
      $("voice-transcript-retry-btn").classList.toggle("hidden", updated.status !== "error");
      $("voice-transcript-hint").textContent = updated.status === "error"
        ? (updated.error || "转写失败，可重试或手动输入")
        : "可编辑后发送；原始转录：" + (updated.rawText || "（空）");
    }).catch(function (e) {
      $("voice-transcript-retry-btn").classList.remove("hidden");
      $("voice-transcript-hint").textContent = e.message || "重试失败";
    });
  }

  function renderAttachmentTags() {
    var box = $("attachment-tags");
    box.textContent = "";
  }

  function send() {
    if (!onChatPage()) { sendFromSidePage(); return; }
    if (state.busy) return;
    var text = $("input-textarea").value.trim();
    if (!state.sessionId && !state.messages.length) {
      var mention = /^@(\S+)\s+([\s\S]+)$/.exec(text);
      var target = mention && findAgent(mention[1]);
      if (target) {
        setNewChatAgent(agentKindOf(target));
        text = mention[2].trim();
      }
    }
    if (!text || /^@\S*$/.test(text) && currentMention() != null) return;
    if (!state.sessionId && !state.messages.length && state.agentKind === "operator") {
      // Not a conversation: run it on the screen, then leave a fresh composer.
      $("input-textarea").value = "";
      updateComposerFromInput();
      setNewChatAgent("auto");
      runUiCommand(text);
      return;
    }
    state.busy = true;
    state.stopped = false;
    state.turnStart = Date.now();
    setPhase("wait");
    startTicker();
    syncSendButton();
    $("input-textarea").value = "";
    setComposerMode("normal");
    autoResizeInput();
    renderAttachmentTags();
    persistUI();

    // 一个新 turn 以 user 消息开始：轮号 = 已有 user 消息数 + 1。
    var userCount = 0;
    state.messages.forEach(function (m) { if (m.role === "user") userCount++; });
    state.currentTurn = userCount + 1;
    state.messages.push({ role: "user", content: text });
    var assistant = { role: "assistant", step: 0, content: "", thought: "", toolCalls: [] };
    state.messages.push(assistant);
    state.currentStepSeq = 0;
    renderMessages();
    syncAgentChip();
    renderMentionList();
    syncNavActive();

    if (!state.sessionId && state.pendingWorkspacePath && state.agentKind !== "workspace") {
      state.agentKind = "workspace";
      $("chat-title").textContent = agentTitle("workspace");
    }
    var params = { messages: [{ role: "user", content: text }] };
    if (state.sessionId) params.sessionId = state.sessionId;
    else if (state.pendingWorkspacePath) {
      params.workspacePath = state.pendingWorkspacePath;
      state.activeWorkspacePath = state.pendingWorkspacePath;
    }
    if (state.model) params.model = state.model;
    if (state.agentKind !== "chat") params.agent = state.agentKind;
    // A new auto chat may turn out to be a UI command ("打开云盘"): see uiCommand below.
    if (!state.sessionId && state.agentKind === "auto") params.uiCommands = true;
    var uiCommandText = "";
    if (!state.deepThink) params.effort = "none";
    if (state.search) params.search = true;

    call("chat.send", params, function (event) {
      if (state.stopped) return;
      if (event.type === "routed") {
        if (event.agentId === "operator") return;
        if (event.sessionId != null) state.sessionId = Number(event.sessionId);
        if (state.routerPending) {
          state.routerPending = false;
          $("router-status").classList.add("hidden");
          openPage("chat");
        }
        state.agentKind = event.agentId === "main" ? "chat" : event.agentId;
        if (event.agentId !== "main") state.agentNames[event.agentId] = event.name || event.agentId;
        $("chat-title").textContent = agentTitle(state.agentKind) || "Mobile Agent";
        var note = routeNote(event);
        state.messages.splice(state.messages.length - 2, 0, { role: "route", content: note });
        syncDataPageButton();
        persistUI();
        scheduleRender();
        return;
      }
      if (event.type === "step-start") {
        var seq = Number(event.seq) || 0;
        state.currentStepSeq = seq;
        if (seq > 0) {
          assistant = { role: "assistant", step: seq, content: "", thought: "", toolCalls: [] };
          state.messages.push(assistant);
        }
        setPhase("wait");
        scheduleRender();
        return;
      }
      if (event.type === "step-done" || event.type === "turn-end") {
        scheduleRender();
        return;
      }
      if (event.type === "stats") {
        // The server's numbers for the step that just finished its model call.
        if (event.thinkMs != null) assistant.thinkMs = Number(event.thinkMs);
        if (event.usage) assistant.usage = event.usage;
        scheduleRender();
        return;
      }
      if (event.type === "reasoning") {
        if (!assistant.thinkStart) assistant.thinkStart = Date.now();
        if (!state.phase || state.phase.kind !== "think") { setPhase("think"); scheduleRender(); }
        assistant.thought += deltaText(event.delta);
        scheduleRender();
        return;
      }
      if (event.type === "system") {
        if (!state.messages.some(function (m) { return m.role === "system"; })) {
          state.messages.unshift({ role: "system", content: event.content || "" });
        }
        scheduleRender();
        return;
      }
      if (event.type === "tool_calls") {
        // 本步全部工具调用一次性到位：先全部渲染为 wait。
        var calls = (event.calls || []).map(function (c) {
          return {
            id: c.id,
            name: c.function && c.function.name,
            arguments: c.function && c.function.arguments,
            result: "", state: "wait",
          };
        });
        assistant.toolCalls = assistant.toolCalls.concat(calls);
        endThinking(assistant);
        scheduleRender();
        return;
      }
      if (event.type === "tool_start") {
        var tc = findToolCall(assistant, event.id);
        if (tc) tc.state = "on";
        setPhase("tool", tc && tc.name);
        scheduleRender();
        return;
      }
      if (event.type === "tool_end") {
        var tc2 = findToolCall(assistant, event.id);
        if (tc2) { tc2.state = "over"; tc2.result = event.content || ""; }
        setPhase("wait");
        scheduleRender();
        return;
      }
      endThinking(assistant);
      if (!state.phase || state.phase.kind !== "write") setPhase("write");
      assistant.content += deltaText(event.delta);
      scheduleRender();
    }).then(function (result) {
      if (result && result.uiCommand) {
        // Routed to the UI assistant: no conversation was made. Clear the
        // composer back to fresh and run the text once the send is over.
        uiCommandText = result.text || text;
        state.messages = [];
        state.pendingWorkspacePath = "";
        return null;
      }
      if (result && typeof result.content === "string") {
        assistant.content = cleanText(result.content);
        if (state.activeWorkspacePath && result.content.indexOf("绑定的设备目录已移除") >= 0) {
          showWorkspaceBadge(workspaceNameForPath(state.activeWorkspacePath), true);
        }
      }
      flushRender();
      state.pendingWorkspacePath = "";
      if (state.sessionId) return null;
      return call("session.list").then(function (list) {
        var items = (list && list.sessions) || [];
        if (items.length) state.sessionId = items[0].sessionId;
      });
    }).then(function () {
      // The app manager may have changed settings or agents: pick them up.
      if (state.agentKind === "manager") {
        uiAssistantReady = null;
        loadUiAssistant();
        loadAgents();
      }
      return loadSessions();
    }).then(function () {
      setStatus("就绪", true);
    }).catch(function (error) {
      assistant.content = "[调用失败] " + error.message;
      flushRender();
      showError(error);
    }).finally(function () {
      // Failed before any routing decision: show the error where the reply would be.
      if (state.routerPending) {
        state.routerPending = false;
        $("router-status").classList.add("hidden");
        openPage("chat");
      }
      state.busy = false;
      state.stopped = false;
      stopTicker();
      syncSendButton();
      renderMessages();
      if (uiCommandText) {
        syncAgentChip();
        syncNavActive();
        runUiCommand(uiCommandText);
      }
    });
  }

  function stop() {
    if (!state.busy) return;
    state.stopped = true;
    syncSendButton();
    flushRender();
  }

  // Live estimate until the server's stats event replaces it.
  function endThinking(assistant) {
    if (assistant.thinkStart && assistant.thinkMs == null) assistant.thinkMs = Date.now() - assistant.thinkStart;
  }

  /* ---------- 设置 ---------- */

  function openSettingsPage() {
    toggleSidebar(false);
    openPage("settings");
  }

  function openSettingsItem(name) {
    state.currentItem = name;
    // Rows keyed by an id (provider/serving/roadmap) show their label, not the key.
    var row = document.querySelector('.settings-row[data-item="' + name + '"]');
    $("settings-item-title").textContent = row ? row.textContent.trim() : name;
    var body = $("settings-item-body");
    body.textContent = "";
    var note = document.createElement("p");
    note.className = "placeholder-note";
    if (name === "provider") {
      $("danger-menu").classList.add("hidden");
      openPage("settings-item");
      loadProviders().then(function () {
        if (state.page === "settings-item" && state.currentItem === "provider") renderProviderForm();
      }).catch(showError);
      return;
    } else if (name === "serving") {
      var servingButton = document.createElement("button");
      servingButton.className = "primary";
      servingButton.dataset.ui = "manage-serving";
      servingButton.textContent = "管理对外服务";
      servingButton.onclick = function () { openPanel("settings-panel"); loadServing(); };
      body.appendChild(servingButton);
      note.textContent = "开启后可通过 HTTP/SSE 对外提供运行时";
    } else if (name === "trash") {
      renderTrash(body);
      note.textContent = "应用管家删除的对话会先放进回收站，到期自动清除；你在对话菜单里直接删除的对话不经过回收站。";
    } else if (name === "newChat") {
      renderNewChatSettings(body);
      note.textContent = "从智能体卡片进入、或在空对话里点标题选定的智能体不受此影响；绑定了设备目录的对话直接交给「对话」。";
    } else if (name === "uiAssistant") {
      renderUiAssistantSettings(body);
      note.textContent = "界面助手按你的指令操作本应用；工具审批等受保护的按钮只能由你本人点击。";
    } else if (name === "roadmap") {
      var callEntry = document.createElement("button");
      callEntry.className = "primary";
      callEntry.dataset.ui = "call";
      callEntry.textContent = "语音通话（开发中）";
      callEntry.onclick = function () { openPage("call"); };
      body.appendChild(callEntry);
      note.textContent = "开发路线图：语音/视频通话、智能体与创作能力规划中；通话入口暂置于此。";
    } else if (name === "背景") {
      var options = [["system", "跟随系统"], ["light", "浅色模式"], ["dark", "深色模式"]];
      options.forEach(function (option) {
        var optionButton = document.createElement("button");
        optionButton.className = "theme-option" + (themeSetting === option[0] ? " active" : "");
        optionButton.dataset.ui = "theme";
        optionButton.dataset.uiKey = option[0];
        optionButton.innerHTML = '<span></span><svg class="icon small theme-check"><use href="#i-check"/></svg>';
        optionButton.firstChild.textContent = option[1];
        optionButton.onclick = function () {
          applyTheme(option[0]);
          var opts = body.querySelectorAll(".theme-option");
          for (var i = 0; i < opts.length; i++) opts[i].classList.remove("active");
          optionButton.classList.add("active");
        };
        body.appendChild(optionButton);
      });
      note.textContent = "选择应用的显示背景";
    } else {
      note.textContent = name + "（该项设置内容）";
    }
    body.appendChild(note);
    $("danger-menu").classList.add("hidden");
    openPage("settings-item");
  }

  function backFromSettingsItem() {
    $("settings-item-page").classList.add("hidden");
    $("settings-page").classList.remove("hidden");
    state.page = "settings";
    $("danger-menu").classList.add("hidden");
    persistUI();
  }

  function backFromVoiceDetail() {
    if (state.voicePlaying && window.Agent && window.Agent.stopAudio) window.Agent.stopAudio();
    state.voicePlaying = false;
    openVoicePage();
  }

  function clone(value) { return JSON.parse(JSON.stringify(value)); }

  var PROVIDER_TYPES = [
    { type: "llm", label: "LLM Provider（对话）", note: "模型每行一个：名称,是否启用；调用 <base_url>/chat/completions" },
    { type: "asr", label: "ASR Provider（语音转写）", note: "示例：name=free-asr，base_url=https://api.siliconflow.cn/v1，model=FunAudioLLM/SenseVoiceSmall，language 留空；调用 <base_url>/audio/transcriptions" },
    { type: "t9n", label: "T9N Provider（翻译，配置占位）", note: "翻译调用暂未接入，先保存配置：name/base_url/api_key/model" },
  ];

  var PROVIDER_PLACEHOLDER_TABS = [
    { type: "tts", subtitle: "语音合成（占位）", empty: "语音合成暂未接入", icon: "i-speaker" },
  ];
  var PROVIDER_TABS = PROVIDER_TYPES.concat(PROVIDER_PLACEHOLDER_TABS);

  function loadProviders() {
    return Promise.all(PROVIDER_TYPES.map(function (kind) {
      return Promise.all([
        call("config.providers.get", { type: kind.type }),
        call("config.providers.presets", { type: kind.type }),
      ]).then(function (results) {
        return {
          providers: clone((results[0] && results[0].providers) || []),
          presets: clone((results[1] && results[1].presets) || []),
        };
      });
    })).then(function (groups) {
      state.providerDraft = { llm: groups[0].providers, asr: groups[1].providers, t9n: groups[2].providers };
      state.providerPresets = { llm: groups[0].presets, asr: groups[1].presets, t9n: groups[2].presets };
      return state.providerDraft;
    });
  }

  function presetFor(type, name) {
    var list = state.providerPresets[type] || [];
    for (var i = 0; i < list.length; i++) if (list[i].name === name) return list[i];
    return null;
  }

  function providerFieldLabel(text) {
    var label = document.createElement("label");
    label.textContent = text;
    return label;
  }

  function providerInput(value, placeholder) {
    var input = document.createElement("input");
    input.className = "field";
    input.type = "text";
    input.value = value || "";
    if (placeholder) input.placeholder = placeholder;
    return input;
  }

  function switchProviderSub(type) {
    state.providerSub = type;
    PROVIDER_TABS.forEach(function (kind) {
      var page = $("provider-subpage-" + kind.type);
      if (page) page.classList.toggle("hidden", kind.type !== type);
    });
    var saveBar = $("provider-save-bar");
    if (saveBar) saveBar.classList.toggle("hidden", type === "tts");
    var tabs = document.querySelectorAll(".provider-subtab");
    for (var i = 0; i < tabs.length; i++) {
      tabs[i].classList.toggle("active", tabs[i].dataset.sub === type);
    }
  }

  var PROVIDER_SUBTITLES = { llm: "对话模型", asr: "语音识别", t9n: "翻译（配置占位）" };
  var PROVIDER_EMPTY = { llm: "还没有大语言模型供应商", asr: "还没有语音识别供应商", t9n: "还没有翻译供应商" };
  var PROVIDER_ICONS = { llm: "i-sparkle", asr: "i-mic", t9n: "i-globe" };

  function renderProviderForm() {
    var body = $("settings-item-body");
    body.textContent = "";
    var draft = state.providerDraft;

    function statusBadge(item) {
      var configured = !!(item.api_key && item.api_key.trim());
      var badge = document.createElement("span");
      badge.className = "provider-badge " + (configured ? "configured" : "pending");
      badge.textContent = configured ? "已配置" : "待填 Key";
      return badge;
    }

    function infoTag(label, value) {
      var tag = document.createElement("div");
      tag.className = "provider-info-tag";
      var k = document.createElement("span");
      k.className = "provider-info-key";
      k.textContent = label;
      var v = document.createElement("span");
      v.textContent = value || "—";
      tag.appendChild(k);
      tag.appendChild(v);
      return tag;
    }

    function providerCard(item, type, index) {
      var card = document.createElement("div");
      card.className = "provider-card";
      card.dataset.ui = "provider";
      card.dataset.uiKey = item.name || String(index);
      var preset = presetFor(type, item.name);
      var display = (preset && preset.displayName) || item.name || ("供应者 " + (index + 1));

      var title = document.createElement("div");
      title.className = "provider-card-title";
      var nameWrap = document.createElement("div");
      nameWrap.className = "provider-name-wrap";
      var label = document.createElement("span");
      label.textContent = display;
      nameWrap.appendChild(label);
      nameWrap.appendChild(statusBadge(item));
      title.appendChild(nameWrap);
      var remove = document.createElement("button");
      remove.className = "provider-remove";
      remove.setAttribute("aria-label", "删除该 provider");
      remove.dataset.ui = "delete";
      remove.innerHTML = '<svg class="icon small"><use href="#i-delete"/></svg>';
      remove.onclick = function () {
        draft[type].splice(index, 1);
        renderProviderForm();
      };
      title.appendChild(remove);
      card.appendChild(title);

      var info = document.createElement("div");
      info.className = "provider-info";
      info.appendChild(infoTag("接口", item.base_url));
      var modelText = type === "llm"
        ? (item.models || []).map(function (m) { return m.name; }).join("、")
        : (item.model || "");
      info.appendChild(infoTag("模型", modelText));
      card.appendChild(info);

      var keySection = document.createElement("div");
      keySection.className = "provider-key-section";
      keySection.appendChild(providerFieldLabel("API Key"));
      var keyWrap = document.createElement("div");
      keyWrap.className = "apikey-row";
      var apiKey = providerInput(item.api_key || "", "填写 API Key");
      apiKey.type = "password";
      apiKey.dataset.ui = "api-key";
      apiKey.setAttribute("data-ui-secret", "");
      apiKey.oninput = function () { item.api_key = apiKey.value; };
      keyWrap.appendChild(apiKey);

      function iconButton(iconId, label, onClick) {
        var btn = document.createElement("button");
        btn.className = "apikey-icon-btn";
        btn.dataset.ui = iconId.replace(/^i-/, "") + "-key";
        btn.type = "button";
        btn.setAttribute("aria-label", label);
        btn.title = label;
        btn.innerHTML = '<svg class="icon small"><use href="#' + iconId + '"/></svg>';
        btn.onclick = onClick;
        return btn;
      }

      var eyeBtn = iconButton("i-eye", "显示", function () {
        if (apiKey.type === "password") {
          apiKey.type = "text";
          eyeBtn.querySelector("use").setAttribute("href", "#i-eye-off");
          eyeBtn.title = "隐藏";
        } else {
          apiKey.type = "password";
          eyeBtn.querySelector("use").setAttribute("href", "#i-eye");
          eyeBtn.title = "显示";
        }
      });
      var editBtn = iconButton("i-edit", "编辑", function () { apiKey.focus(); apiKey.select(); });
      var pasteBtn = iconButton("i-paste", "粘贴", function () {
        var reading;
        if (window.Agent && window.Agent.getClipboard) {
          reading = nativeCall("getClipboard")().then(function (r) { return r && r.ok ? r.text : null; });
        } else if (navigator.clipboard && navigator.clipboard.readText) {
          reading = navigator.clipboard.readText().catch(function () { return null; });
        } else {
          reading = Promise.resolve(null);
        }
        reading.then(function (text) {
          if (!text) { placeholder("剪贴板为空或读取失败"); return; }
          confirmAction(
            "确定使用剪贴板信息覆盖密钥？",
            function () {
              apiKey.value = text;
              item.api_key = apiKey.value;
              placeholder("已粘贴");
            },
            "粘贴 API Key",
            "覆盖",
          );
        }).catch(function () { placeholder("粘贴失败"); });
      });
      var copyBtn = iconButton("i-copy", "复制", function () { copyText(apiKey.value); });
      // Copying the key would let a controller move it somewhere readable.
      copyBtn.setAttribute("data-ui-protected", "");

      var actions = document.createElement("div");
      actions.className = "apikey-actions";
      actions.appendChild(editBtn);
      actions.appendChild(eyeBtn);
      actions.appendChild(pasteBtn);
      actions.appendChild(copyBtn);
      keyWrap.appendChild(actions);
      keySection.appendChild(keyWrap);
      card.appendChild(keySection);

      return card;
    }

    function openAdvanced(type) {
      $("provider-type-select").value = type;
      fillProviderJson();
      openPanel("settings-panel");
    }

    function startChoosing(type) {
      state.providerChoosing = state.providerChoosing === type ? null : type;
      renderProviderForm();
    }

    function addButton(type) {
      var add = document.createElement("button");
      add.className = "primary provider-add-btn";
      add.dataset.ui = "add-provider";
      add.textContent = "+ 添加供应商";
      add.onclick = function () { startChoosing(type); };
      return add;
    }

    // 子页切换栏（仿云盘）
    var subtabs = document.createElement("div");
    subtabs.id = "provider-subtabs";
    PROVIDER_TABS.forEach(function (kind) {
      var tab = document.createElement("button");
      tab.className = "provider-subtab";
      tab.dataset.ui = "subtab";
      tab.dataset.uiKey = kind.type;
      tab.dataset.sub = kind.type;
      tab.textContent = kind.type.toUpperCase();
      tab.onclick = function () { switchProviderSub(kind.type); };
      subtabs.appendChild(tab);
    });
    body.appendChild(subtabs);

    // 配置类子页容器
    PROVIDER_TYPES.forEach(function (kind) {
      var page = document.createElement("div");
      page.className = "provider-subpage";
      page.id = "provider-subpage-" + kind.type;

      var subhead = document.createElement("div");
      subhead.className = "provider-subhead";
      var subtitle = document.createElement("span");
      subtitle.textContent = PROVIDER_SUBTITLES[kind.type];
      subhead.appendChild(subtitle);
      var advancedLink = document.createElement("button");
      advancedLink.className = "provider-advanced-link";
      advancedLink.dataset.ui = "advanced-json";
      advancedLink.textContent = "高级 JSON";
      advancedLink.onclick = function () { openAdvanced(kind.type); };
      subhead.appendChild(advancedLink);
      page.appendChild(subhead);

      if (state.providerChoosing === kind.type) {
        var chooser = document.createElement("div");
        chooser.className = "provider-chooser";
        var presets = state.providerPresets[kind.type] || [];
        if (!presets.length) chooser.appendChild(document.createTextNode("暂无可用供应商预设"));
        presets.forEach(function (preset) {
          var option = document.createElement("button");
          option.className = "provider-chooser-item";
          option.dataset.ui = "preset";
          option.dataset.uiKey = preset.name;
          option.textContent = preset.displayName + "（" + preset.model + "）";
          option.onclick = function () {
            var fresh = { name: preset.name, base_url: preset.base_url, api_key: "", model: preset.model };
            if (kind.type === "llm") {
              fresh.models = [{ name: preset.model, fee: "unknown", enabled: true }];
              fresh.reasoning_param = null;
            } else if (kind.type === "asr") {
              fresh.language = preset.language || "";
            }
            draft[kind.type].push(fresh);
            state.providerChoosing = null;
            renderProviderForm();
          };
          chooser.appendChild(option);
        });
        var cancelChoose = document.createElement("button");
        cancelChoose.className = "ghost";
        cancelChoose.dataset.ui = "cancel";
        cancelChoose.textContent = "取消";
        cancelChoose.onclick = function () { state.providerChoosing = null; renderProviderForm(); };
        chooser.appendChild(cancelChoose);
        page.appendChild(chooser);
      } else if (!draft[kind.type].length) {
        var empty = document.createElement("div");
        empty.className = "provider-empty";
        var icon = document.createElement("div");
        icon.className = "provider-empty-icon";
        icon.innerHTML = '<svg class="icon"><use href="#' + PROVIDER_ICONS[kind.type] + '"/></svg>';
        var text = document.createElement("div");
        text.className = "provider-empty-text";
        text.textContent = PROVIDER_EMPTY[kind.type];
        empty.appendChild(icon);
        empty.appendChild(text);
        empty.appendChild(addButton(kind.type));
        page.appendChild(empty);
      } else {
        draft[kind.type].forEach(function (item, i) { page.appendChild(providerCard(item, kind.type, i)); });
        page.appendChild(addButton(kind.type));
      }
      body.appendChild(page);
    });

    PROVIDER_PLACEHOLDER_TABS.forEach(function (kind) {
      var page = document.createElement("div");
      page.className = "provider-subpage";
      page.id = "provider-subpage-" + kind.type;
      var subhead = document.createElement("div");
      subhead.className = "provider-subhead";
      var subtitle = document.createElement("span");
      subtitle.textContent = kind.subtitle;
      subhead.appendChild(subtitle);
      page.appendChild(subhead);
      var empty = document.createElement("div");
      empty.className = "provider-empty";
      var icon = document.createElement("div");
      icon.className = "provider-empty-icon";
      icon.innerHTML = '<svg class="icon"><use href="#' + kind.icon + '"/></svg>';
      var text = document.createElement("div");
      text.className = "provider-empty-text";
      text.textContent = kind.empty;
      empty.appendChild(icon);
      empty.appendChild(text);
      page.appendChild(empty);
      body.appendChild(page);
    });

    // 统一保存按钮（吸底）
    var saveBar = document.createElement("div");
    saveBar.id = "provider-save-bar";
    saveBar.className = "provider-save-bar";
    var save = document.createElement("button");
    save.className = "primary";
    save.dataset.ui = "save";
    // Provider config holds keys and endpoints: only the user saves it.
    save.setAttribute("data-ui-protected", "");
    save.textContent = "保存配置";
    save.onclick = saveProviderForm;
    saveBar.appendChild(save);
    body.appendChild(saveBar);

    switchProviderSub(state.providerSub);
  }

  function fillProviderJson() {
    var type = $("provider-type-select").value;
    $("providers-input").value = JSON.stringify(state.providerDraft[type] || [], null, 2);
  }

  function saveProviderForm() {
    var draft = state.providerDraft;
    var jobs = PROVIDER_TYPES.map(function (kind) {
      var payload = draft[kind.type].filter(function (p) { return p.name && p.name.trim(); });
      return call("config.providers.upsert", { type: kind.type, payload: payload });
    });
    Promise.all(jobs).then(function () {
      setStatus("配置已保存", true);
      return loadProviders();
    }).then(function () {
      renderProviderForm();
    }).catch(showError);
  }

  function saveConfig() {
    var type = $("provider-type-select").value;
    var parsed;
    try { parsed = JSON.parse($("providers-input").value); }
    catch (e) { showError(new Error("JSON 格式错误")); return; }
    if (!Array.isArray(parsed)) { showError(new Error("必须是 provider 数组")); return; }
    call("config.providers.upsert", { type: type, payload: parsed })
      .then(function () {
        setStatus("配置已保存", true);
        return loadProviders();
      })
      .then(function () { renderProviderForm(); })
      .catch(showError);
  }

  function loadServing() {
    if (config.mode !== "local") return;
    var value;
    try { value = JSON.parse(window.Agent.servingConfig()); }
    catch (e) { return; }
    $("serving-enabled").checked = !!value.enabled;
    $("serving-token").textContent = value.token || "";
    $("serving-base-url").textContent = value.baseUrl || "";
  }

  function toggleServing() {
    var id = makeId();
    pending[id] = function (event) {
      if (event.type === "result") {
        setStatus($("serving-enabled").checked ? "对外服务已开启" : "对外服务已关闭", true);
        loadServing();
      } else if (event.type === "error") showError(new Error(event.error || "操作失败"));
    };
    window.Agent.setServing($("serving-enabled").checked, id);
  }

  function formatSize(bytes) {
    var n = Number(bytes) || 0;
    if (n < 1024) return n + " B";
    if (n < 1024 * 1024) return Math.round(n / 1024) + " KB";
    return (n / (1024 * 1024)).toFixed(1) + " MB";
  }

  function loadCloudPath(path) {
    state.cloudPath = path || "";
    $("cloud-path-label").textContent = "/" + state.cloudPath;
    $("cloud-content-wrap").classList.add("hidden");
    return call("app.storage", { op: "list", path: state.cloudPath }).then(function (result) {
      var list = $("cloud-file-list");
      list.textContent = "";
      var entries = (result && result.entries) || [];
      if (!entries.length) {
        var note = document.createElement("p");
        note.className = "placeholder-note";
        note.textContent = "此目录为空";
        list.appendChild(note);
      }
      entries.forEach(function (entry) {
        var child = state.cloudPath ? state.cloudPath + "/" + entry.name : entry.name;
        var button = document.createElement("button");
        button.className = "cloud-file-item";
        button.dataset.ui = "entry";
        button.dataset.uiKey = entry.name;
        var name = document.createElement("span");
        name.className = "cloud-file-name";
        name.textContent = entry.name + (entry.isDirectory ? "/" : "");
        var size = document.createElement("span");
        size.className = "cloud-file-size";
        size.textContent = entry.isDirectory ? "" : formatSize(entry.size);
        button.appendChild(name);
        button.appendChild(size);
        button.onclick = function () {
          if (entry.isDirectory) loadCloudPath(child);
          else call("app.storage", { op: "read", path: child }).then(function (res) {
            $("cloud-content-name").textContent = entry.name;
            $("cloud-content").textContent = ((res && res.content) || "") + (res && res.truncated ? "\n…（内容已截断）" : "");
            $("cloud-content-wrap").classList.remove("hidden");
          }).catch(showError);
        };
        list.appendChild(button);
      });
    }).catch(showError);
  }

  function refreshDedicated() {
    return call("storage.access", { op: "status", scope: "dedicated" }).then(function (result) {
      var authorized = !!(result && result.authorized);
      $("dedicated-status").textContent = authorized
        ? "已绑定：" + ((result && result.rootName) || "")
        : "未绑定，请选择专用目录";
      $("dedicated-browser").classList.toggle("hidden", !authorized);
      $("dedicated-reset-btn").classList.toggle("hidden", !authorized);
      $("dedicated-pick-btn").textContent = authorized ? "重新选择" : "选择目录";
      if (authorized) loadDirPath("dedicated", state.dedicatedPath);
    }).catch(showError);
  }

  function pickStorageDir() {
    var id = makeId();
    pending[id] = function (event) {
      if (event.type === "result") {
        var result = event.result || {};
        if (result.ok) { setStatus("专用目录已绑定", true); refreshDedicated(); }
        else setStatus("未选择目录", true);
      } else if (event.type === "error") showError(new Error(event.error || "绑定失败"));
    };
    window.Agent.pickStorageDir(id);
  }

  function resetDedicated() {
    call("storage.access", { op: "dedicated.reset" })
      .then(function () { state.dedicatedPath = ""; setStatus("已解除绑定", true); refreshDedicated(); })
      .catch(showError);
  }

  function loadDirPath(scope, path) {
    var isDevice = scope === "device";
    if (isDevice && !ensureDeviceAuth()) return;
    var prefix = isDevice ? "device" : "dedicated";
    var current = path || "";
    $(prefix + "-path-label").textContent = "/" + current;
    $(prefix + "-content-wrap").classList.add("hidden");
    return call("storage.access", { op: "list", scope: scope, path: current }).then(function (result) {
      var list = $(prefix + "-file-list");
      list.textContent = "";
      var entries = (result && result.entries) || [];
      if (!entries.length) {
        var note = document.createElement("p");
        note.className = "placeholder-note";
        note.textContent = "此目录为空";
        list.appendChild(note);
      }
      entries.forEach(function (entry) {
        var child = current ? current + "/" + entry.name : entry.name;
        var button = document.createElement("button");
        button.className = "dir-file-item";
        button.dataset.ui = "entry";
        button.dataset.uiKey = entry.name;
        var name = document.createElement("span");
        name.className = "dir-file-name";
        name.textContent = entry.name + (entry.isDirectory ? "/" : "");
        button.appendChild(name);
        if (!entry.isDirectory) {
          var importBtn = document.createElement("button");
          importBtn.className = "dir-import-btn";
          importBtn.dataset.ui = "import";
          importBtn.textContent = "导入";
          importBtn.onclick = function (event) {
            event.stopPropagation();
            call("storage.access", { op: "import", scope: scope, path: child })
              .then(function () {
                setStatus("已导入 " + entry.name, true);
                if (state.cloudSub === "storage") loadCloudPath(state.cloudPath);
              })
              .catch(showError);
          };
          button.appendChild(importBtn);
        }
        button.onclick = function () {
          if (entry.isDirectory) {
            if (isDevice) state.devicePath = child; else state.dedicatedPath = child;
            loadDirPath(scope, child);
          } else {
            call("storage.access", { op: "read", scope: scope, path: child }).then(function (res) {
              $(prefix + "-content-name").textContent = entry.name;
              $(prefix + "-content").textContent = ((res && res.content) || "") + (res && res.truncated ? "\n…（内容已截断）" : "");
              $(prefix + "-content-wrap").classList.remove("hidden");
            }).catch(showError);
          }
        };
        list.appendChild(button);
      });
    }).catch(showError);
  }

  function goUp(scope) {
    var isDevice = scope === "device";
    var key = isDevice ? "devicePath" : "dedicatedPath";
    var parts = state[key].split("/").filter(function (p) { return p; });
    parts.pop();
    state[key] = parts.join("/");
    loadDirPath(scope, state[key]);
  }

  function refreshDevice() {
    return call("storage.access", { op: "status", scope: "managed" }).then(function (result) {
      state.deviceAuthorized = !!(result && result.authorized);
      var entries = (result && result.entries) || [];
      var activeId = result && result.activeId;
      $("device-status").textContent = "设备目录（" + entries.length + "）";
      // 未授权时常驻授权引导条（含「去开启」），不让用户在功能缺失状态下无提示地使用。
      $("device-unlock").classList.toggle("hidden", state.deviceAuthorized);
      renderDeviceEntries(entries, activeId);
      if (state.deviceAuthorized && activeId) {
        var active = null;
        for (var i = 0; i < entries.length; i++) if (entries[i].id === activeId) active = entries[i];
        state.activeDeviceEntry = active;
        if (active) {
          $("device-browser").classList.remove("hidden");
          if (!state.devicePath) loadDirPath("device", "");
        }
      } else {
        state.activeDeviceEntry = null;
        $("device-browser").classList.add("hidden");
      }
      $("device-picker").classList.add("hidden");
      syncAgentChip();
    }).catch(showError);
  }

  function renderDeviceEntries(entries, activeId) {
    var list = $("device-dir-list");
    list.textContent = "";
    if (!entries.length) {
      var note = document.createElement("p");
      note.className = "placeholder-note";
      note.textContent = "暂无设备目录，点「添加目录」新增";
      list.appendChild(note);
      return;
    }
    entries.forEach(function (entry) {
      var wrap = document.createElement("div");
      wrap.className = "dir-entry";
      wrap.dataset.ui = "dir";
      wrap.dataset.uiKey = String(entry.id);

      var item = document.createElement("div");
      item.className = "dir-entry-item" + (entry.id === activeId ? " active" : "");
      item.dataset.ui = "activate";
      var meta = document.createElement("span");
      meta.className = "dir-entry-meta";
      var name = document.createElement("span");
      name.className = "dir-entry-name";
      name.textContent = (entry.name || entry.path) + (entry.id === activeId ? " · 当前" : "");
      var path = document.createElement("span");
      path.className = "dir-entry-path";
      path.textContent = entry.path;
      meta.appendChild(name);
      meta.appendChild(path);
      item.appendChild(meta);

      var chatBtn = document.createElement("button");
      chatBtn.className = "dir-entry-chat";
      chatBtn.dataset.ui = "sessions";
      chatBtn.textContent = "会话 ▾";
      item.appendChild(chatBtn);

      var remove = document.createElement("button");
      remove.className = "dir-entry-remove";
      remove.dataset.ui = "remove";
      remove.textContent = "移除";
      remove.onclick = function (event) {
        event.stopPropagation();
        call("storage.access", { op: "managed.remove", id: entry.id })
          .then(function () { state.devicePath = ""; setStatus("已移除目录", true); refreshDevice(); })
          .catch(showError);
      };
      item.appendChild(remove);
      item.onclick = function () {
        call("storage.access", { op: "managed.activate", id: entry.id })
          .then(function () { state.devicePath = ""; refreshDevice(); })
          .catch(showError);
      };

      var panel = document.createElement("div");
      panel.className = "dir-entry-sessions hidden";
      chatBtn.onclick = function (event) {
        event.stopPropagation();
        if (panel.classList.contains("hidden")) {
          loadWorkspaceSessions(entry, panel);
          panel.classList.remove("hidden");
          chatBtn.textContent = "会话 ▴";
        } else {
          panel.classList.add("hidden");
          chatBtn.textContent = "会话 ▾";
        }
      };

      wrap.appendChild(item);
      wrap.appendChild(panel);
      list.appendChild(wrap);
    });
  }

  function findToolCall(assistant, id) {
    for (var i = 0; i < assistant.toolCalls.length; i++) {
      if (assistant.toolCalls[i].id === id) return assistant.toolCalls[i];
    }
    return null;
  }

  // 历史数据里可能有模型误输出的 "null"/"undefined" 占位文本，渲染前清理。
  function cleanText(value) {
    var text = value == null ? "" : String(value);
    if (text.trim() === "null" || text.trim() === "undefined") return "";
    // 去掉尾部连续拼接的 null/undefined 占位（如「继续移动文件：nullnullnull」）。
    return text.replace(/(?:null|undefined)+$/, "").trimEnd();
  }

  function loadWorkspaceSessions(entry, panel) {
    panel.textContent = "";
    call("session.list", { workspacePath: entry.path }).then(function (result) {
      var items = (result && result.sessions) || [];
      items.forEach(function (s) {
        var button = document.createElement("button");
        button.className = "dir-session-item";
        button.dataset.ui = "session";
        button.dataset.uiKey = String(s.sessionId);
        button.textContent = s.title || "未命名会话";
        button.onclick = function (event) {
          event.stopPropagation();
          openSession(Number(s.sessionId), s.stepIds || [], s.title, s.workspacePath || entry.path);
        };
        panel.appendChild(button);
      });
      if (!items.length) {
        var note = document.createElement("p");
        note.className = "placeholder-note";
        note.textContent = "该目录还没有会话";
        panel.appendChild(note);
      }
      if (state.deviceAuthorized) {
        var fresh = document.createElement("button");
        fresh.className = "dir-session-new";
        fresh.dataset.ui = "new-session";
        fresh.textContent = "＋ 新建会话";
        fresh.onclick = function (event) {
          event.stopPropagation();
          newSessionForWorkspace(entry.path, entry.name || entry.path);
        };
        panel.appendChild(fresh);
      } else {
        var hint = document.createElement("p");
        hint.className = "placeholder-note";
        hint.textContent = "需先开启「所有文件访问权限」才能新建会话";
        panel.appendChild(hint);
      }
    }).catch(showError);
  }

  // 绑定设备目录的会话在使用前必须有「所有文件访问权限」；否则切到设备目录页显示授权引导。
  function requireDeviceAuthForSession(workspacePath) {
    if (!workspacePath) return Promise.resolve(true);
    return call("storage.access", { op: "status", scope: "managed" }).then(function (result) {
      var authorized = !!(result && result.authorized);
      state.deviceAuthorized = authorized;
      if (authorized) return true;
      showTab("cloud");
      switchCloudSub("device");
      refreshDevice();
      setStatus("请先开启「所有文件访问权限」再使用设备目录会话", false);
      return false;
    });
  }

  function newSessionForWorkspace(path, name) {
    return requireDeviceAuthForSession(path).then(function (ok) {
      if (!ok) return;
      resetSessionToggles();
      state.dataReturnToChat = false;
      state.sessionId = null;
      state.sessionTitle = "Mobile Agent";
      state.agentKind = "workspace";
      state.returnToRouter = false;
      state.pendingWorkspacePath = path;
      state.messages = [];
      $("chat-title").textContent = agentTitle("workspace");
      syncAgentChip();
      showWorkspaceBadge(name, false);
      renderMessages();
      toggleSidebar(false);
      openPage("chat");
      $("input-textarea").value = "";
      setComposerMode("normal");
      autoResizeInput();
      $("input-textarea").focus();
      return true;
    });
  }

  function workspaceNameForPath(path) {
    if (!path) return "";
    var parts = String(path).split("/").filter(function (p) { return p; });
    return parts.length ? parts[parts.length - 1] : path;
  }

  function showWorkspaceBadge(name, invalid) {
    var badge = $("chat-workspace");
    syncDataPageButton();
    if (!state.activeWorkspacePath && !state.pendingWorkspacePath) {
      badge.classList.add("hidden");
      return;
    }
    badge.classList.remove("hidden");
    badge.textContent = (invalid ? "目录已移除 · " : "目录 · ") + (name || "");
    badge.classList.toggle("invalid", !!invalid);
  }

  function ensureDeviceAuth() {
    if (state.deviceAuthorized) return true;
    $("device-unlock").classList.remove("hidden");
    return false;
  }

  function openManageStorage() {
    var id = makeId();
    pending[id] = function (event) {
      if (event.type === "result") {
        var result = event.result || {};
        if (result.authorized) $("device-unlock").classList.add("hidden");
        refreshDevice();
      } else if (event.type === "error") showError(new Error(event.error || "打开设置失败"));
    };
    window.Agent.openManageStorageSettings(id);
  }

  function openDevicePicker() {
    if (!ensureDeviceAuth()) return;
    $("device-browser").classList.add("hidden");
    $("device-picker").classList.remove("hidden");
    state.devicePickerPath = "";
    loadDevicePicker("");
  }

  function loadDevicePicker(path) {
    state.devicePickerPath = path || "";
    return call("storage.access", { op: "managed.browse", path: state.devicePickerPath }).then(function (result) {
      state.devicePickerRoot = (result && result.root) || state.devicePickerPath || "/sdcard";
      $("device-picker-path-label").textContent = state.devicePickerPath || state.devicePickerRoot;
      var list = $("device-picker-list");
      list.textContent = "";
      var entries = (result && result.entries) || [];
      if (!entries.length) {
        var note = document.createElement("p");
        note.className = "placeholder-note";
        note.textContent = "此目录无子目录，可直接选为设备目录";
        list.appendChild(note);
      }
      entries.forEach(function (entry) {
        var button = document.createElement("button");
        button.className = "dir-file-item";
        button.dataset.ui = "entry";
        button.dataset.uiKey = entry.name;
        var name = document.createElement("span");
        name.className = "dir-file-name";
        name.textContent = entry.name + "/";
        button.appendChild(name);
        button.onclick = function () { loadDevicePicker(entry.path); };
        list.appendChild(button);
      });
    }).catch(showError);
  }

  function selectDevicePicker() {
    var current = state.devicePickerPath || state.devicePickerRoot || "/sdcard";
    call("storage.access", { op: "managed.add", path: current })
      .then(function () { $("device-picker").classList.add("hidden"); state.devicePath = ""; setStatus("已添加设备目录", true); refreshDevice(); })
      .catch(showError);
  }

  function switchCloudSub(sub) {
    state.cloudSub = sub;
    ["storage", "dedicated", "device", "ssh", "adb"].forEach(function (name) {
      $("cloud-" + name).classList.toggle("hidden", name !== sub);
    });
    var tabs = document.querySelectorAll(".cloud-subtab");
    for (var i = 0; i < tabs.length; i++) {
      tabs[i].classList.toggle("active", tabs[i].dataset.sub === sub);
    }
    if (sub === "storage") loadCloudPath(state.cloudPath);
    if (sub === "dedicated") refreshDedicated();
    if (sub === "device") refreshDevice();
    if (sub === "adb") refreshAdbStatus();
    syncAgentChip();
  }

  // Kotlin pushes status changes here via H5UiBridge.emit (no polling).
  window.__deviceLinkStatusChanged = function (result) { renderAdbStatus(result); };

  function renderAdbStatus(result) {
    var box = $("cloud-adb-status");
    var btn = $("cloud-adb-toggle");
    if (!box || !result) return;
    var lines = [
      "监听：" + (result.running ? "运行中（端口 " + result.port + "）" : "已停止"),
      "对端：" + (result.connected ? "已连接" : "未连接"),
      "协议版本：" + (result.protocolVersion || "—"),
      "对端能力：" + ((result.peerCapabilities || []).join(", ") || "—"),
    ];
    box.textContent = lines.join("\n");
    if (btn) {
      btn.textContent = result.running ? "停止监听" : "启动监听";
      btn.onclick = function () {
        var id = makeId();
        pending[id] = function (event) {
          var payload = event && event.result;
          renderAdbStatus((payload && payload.result) || payload || result);
        };
        window.Agent.setDeviceLink(!result.running, id);
      };
    }
  }

  function refreshAdbStatus() {
    if (!window.Agent.deviceLinkStatus) return;
    try { renderAdbStatus(JSON.parse(window.Agent.deviceLinkStatus())); }
    catch (e) {
      var box = $("cloud-adb-status");
      if (box) box.textContent = "状态读取失败：" + e.message;
    }
  }

  function readFile() {
    call("fs.read", { path: $("file-path-input").value })
      .then(function (result) { $("file-content").value = (result && result.content) || ""; })
      .catch(showError);
  }

  function importFileFromInput(event) {
    var file = event.target.files[0];
    if (!file) return;
    var reader = new FileReader();
    reader.onload = function () {
      var data = String(reader.result).split(",")[1] || "";
      transport.importFile(file.name, data)
        .then(function () {
          setStatus("已导入 " + file.name, true);
          if (state.tab === "cloud" && state.cloudSub === "storage") loadCloudPath(state.cloudPath);
        })
        .catch(showError);
    };
    reader.readAsDataURL(file);
  }

  function handleAttachment(kind) {
    closeOverlay();
    if (kind === "file" || kind === "image") {
      $("file-import-input").click();
    } else if (kind === "voice") {
      placeholder("请长按聊天输入框录音");
    } else if (kind === "camera") {
      placeholder("拍照入口未开放");
    } else {
      placeholder("视频输入未开放");
    }
  }

  /* ---------- 事件绑定 ---------- */

  function each(selector, handler) {
    var nodes = document.querySelectorAll(selector);
    for (var i = 0; i < nodes.length; i++) {
      nodes[i].onclick = function () { handler(this); };
    }
  }

  var navDrag = null;

  function bindNavigationGesture() {
    var shell = $("app-shell");
    var sidebar = $("sidebar");
    var stage = $("main-stage");

    function visible(id) {
      var node = $(id);
      return !!node && !node.classList.contains("hidden");
    }

    function eligible(target) {
      if (target && target.closest && target.closest("input, textarea")) return false;
      var blockers = [
        "mermaid-viewer", "overlay", "permission-modal", "confirm-modal",
        "rename-modal", "voice-transcript-modal", "project-sheet", "session-action-sheet",
      ];
      for (var i = 0; i < blockers.length; i++) {
        if (visible(blockers[i])) return false;
      }
      return true;
    }

    function clearInline() {
      sidebar.style.transform = "";
      stage.style.transform = "";
    }

    function applyDrag(mode, dist, width) {
      if (mode === "open") {
        sidebar.style.transform = "translateX(" + (dist - width) + "px)";
        stage.style.transform = "translateX(" + dist + "px)";
      } else {
        sidebar.style.transform = "translateX(" + (-dist) + "px)";
        stage.style.transform = "translateX(" + (width - dist) + "px)";
      }
    }

    function decide(dx, dy) {
      if (Math.abs(dy) > Math.abs(dx)) return "";
      if (state.sidebarOpen) return dx < 0 ? "close" : "";
      return dx > 0 ? "open" : "";
    }

    document.addEventListener("touchstart", function (e) {
      if (e.touches.length !== 1 || !eligible(e.target)) return;
      navDrag = {
        x: e.touches[0].clientX, y: e.touches[0].clientY,
        x2: e.touches[0].clientX, mode: "", decided: false, width: 0,
      };
    }, { passive: true, capture: true });

    document.addEventListener("touchmove", function (e) {
      if (!navDrag || e.touches.length !== 1) return;
      var dx = e.touches[0].clientX - navDrag.x;
      var dy = e.touches[0].clientY - navDrag.y;
      navDrag.x2 = e.touches[0].clientX;
      if (!navDrag.decided) {
        if (Math.abs(dx) < 10 && Math.abs(dy) < 10) return;
        var mode = decide(dx, dy);
        if (!mode) { navDrag = null; return; }
        navDrag.decided = true;
        navDrag.mode = mode;
        navDrag.width = sidebar.getBoundingClientRect().width;
        state.navGestureActive = true;
        closeRevealedConversations();
        shell.classList.add("dragging");
      }
      if (e.cancelable) e.preventDefault();
      e.stopPropagation();
      var dist = Math.max(0, Math.min(navDrag.width, Math.abs(dx)));
      applyDrag(navDrag.mode, dist, navDrag.width);
    }, { passive: false, capture: true });

    function finish(e) {
      if (!navDrag) return;
      var drag = navDrag;
      navDrag = null;
      if (!drag.mode) return;
      state.navGestureActive = false;
      state.suppressClickUntil = Date.now() + 400;
      if (e && e.cancelable) e.preventDefault();
      if (e && e.stopPropagation) e.stopPropagation();
      var total = drag.x2 - drag.x;
      var threshold = Math.max(56, Math.min(120, drag.width * 0.3));
      var open = drag.mode === "open" ? total >= threshold : total > -threshold;
      toggleSidebar(open);
      shell.classList.remove("dragging");
      if (window.requestAnimationFrame) window.requestAnimationFrame(clearInline);
      else clearInline();
    }

    document.addEventListener("touchend", finish, { capture: true });
    document.addEventListener("touchcancel", finish, { capture: true });
  }

  function bindEvents() {
    each(".fold-btn", function () { toggleSidebar(true); });
    $("edge-toggle-btn").onclick = function () { toggleSidebar(false); };
    $("sidebar-scrim").onclick = function () { toggleSidebar(false); };
    $("sidebar-settings-btn").onclick = openSettingsPage;
    $("profile-settings-btn").onclick = openSettingsPage;
    each(".nav-item", function (node) {
      if (node.dataset.tab === "chat") goHome();
      else showTab(node.dataset.tab);
    });
    $("router-history-btn").onclick = openRouterPage;
    $("agent-chip-clear").onclick = function () { setNewChatAgent("auto"); };
    $("sidebar-note-btn").onclick = newNoteSession;
    $("sidebar-record-btn").onclick = newRecordSession;
    each(".new-chat-btn", function (node) { newSession(node.id === "chat-new-btn"); });
    $("temp-chat-btn").onclick = function () { newSession(); placeholder("临时对话"); };
    each(".search-btn", function () { placeholder("搜索未开放"); });
    $("footer-scan-btn").onclick = function () { placeholder("扫一扫未开放"); };
    $("notification-btn").onclick = function () { placeholder("通知未开放"); };
    each(".profile-menu-item", function (node) {
      if (node.id === "notes-menu-item" || node.id === "records-menu-item" || node.id === "my-voice-menu-item" || node.id === "assistant-menu-item") return;
      placeholder("功能未开放");
    });
    $("notes-menu-item").onclick = openNotesPage;
    $("records-menu-item").onclick = openRecordsPage;
    $("my-voice-menu-item").onclick = openVoicePage;
    $("notes-back-btn").onclick = closePage;
    $("notes-new-btn").onclick = function () { openNoteEditor(null); };
    $("note-editor-back-btn").onclick = openNotesPage;
    $("note-save-btn").onclick = saveNote;
    $("records-back-btn").onclick = closePage;
    $("records-new-btn").onclick = function () { openRecordEditor(null); };
    $("record-editor-back-btn").onclick = openRecordsPage;
    $("record-save-btn").onclick = saveRecord;
    $("sidebar-voice-btn").onclick = openVoicePage;
    $("voice-create-entry").onclick = openVoicePage;
    $("voice-back-btn").onclick = closePage;
    $("voice-export-all-btn").onclick = function () { exportVoiceRecords([]); };
    $("voice-detail-back-btn").onclick = backFromVoiceDetail;
    $("voice-detail-delete-btn").onclick = deleteVoiceDetail;
    $("voice-play-btn").onclick = toggleVoicePlay;
    $("voice-save-btn").onclick = saveVoiceDetail;
    $("voice-retry-btn").onclick = retryVoiceDetail;
    $("voice-detail-export-btn").onclick = function () {
      if (state.voiceDetailId) exportVoiceRecords([state.voiceDetailId]);
    };
    $("voice-transcript-cancel-btn").onclick = closeTranscriptModal;
    $("voice-transcript-send-btn").onclick = sendTranscript;
    $("voice-transcript-retry-btn").onclick = retryTranscript;
    each(".agent-category", function (node) {
      each(".agent-category", function (n) { n.classList.remove("active"); });
      node.classList.add("active");
    });
    $("create-agent-btn").onclick = function () { openAgentEditor(null); };
    $("agent-save-btn").onclick = saveAgent;
    $("router-back-btn").onclick = closePage;
    $("agent-picker").onclick = function (event) {
      if (event.target === $("agent-picker")) $("agent-picker").classList.add("hidden");
    };
    $("router-send-btn").onclick = function () { sendFromRouter($("router-input").value); };
    bindRouterMic($("router-mic-btn"));
    $("agent-delete-btn").onclick = deleteAgent;
    $("agent-draft-btn").onclick = draftAgent;
    bindFab($("ui-command-fab"));
    $("assistant-menu-item").onclick = openCommandSheet;
    $("command-cancel-btn").onclick = closeCommandSheet;
    $("command-run-btn").onclick = function () { runUiCommand($("command-input").value); };
    bindCommandMic($("command-mic-btn"));
    each(".create-entry", function (node) {
      if (node.id === "note-create-entry" || node.id === "record-create-entry" || node.id === "voice-create-entry") return;
      placeholder(node.textContent + " 未开放");
    });
    $("note-create-entry").onclick = newNoteSession;
    $("record-create-entry").onclick = newRecordSession;
    each(".cloud-subtab", function (node) { switchCloudSub(node.dataset.sub); });
    $("cloud-up-btn").onclick = function () {
      var parts = state.cloudPath.split("/").filter(function (p) { return p; });
      parts.pop();
      loadCloudPath(parts.join("/"));
    };
    $("cloud-content-close").onclick = function () { $("cloud-content-wrap").classList.add("hidden"); };
    $("cloud-import-btn").onclick = function () { $("file-import-input").click(); };
    $("dedicated-pick-btn").onclick = pickStorageDir;
    $("dedicated-reset-btn").onclick = resetDedicated;
    $("dedicated-up-btn").onclick = function () { goUp("dedicated"); };
    $("dedicated-content-close").onclick = function () { $("dedicated-content-wrap").classList.add("hidden"); };
    $("device-add-btn").onclick = openDevicePicker;
    $("device-unlock-btn").onclick = openManageStorage;
    $("device-up-btn").onclick = function () { goUp("device"); };
    $("device-content-close").onclick = function () { $("device-content-wrap").classList.add("hidden"); };
    $("device-picker-up-btn").onclick = function () {
      var parts = state.devicePickerPath.split("/").filter(function (p) { return p; });
      parts.pop();
      loadDevicePicker(parts.join("/"));
    };
    $("device-picker-select-btn").onclick = selectDevicePicker;
    $("device-picker-cancel-btn").onclick = function () { $("device-picker").classList.add("hidden"); };

    $("chat-title").onclick = function (event) {
      event.stopPropagation();
      if (!state.sessionId && !state.busy) { openAgentPicker(); return; }
      state.actionTargetId = state.sessionId;
      state.actionTargetTitle = state.sessionTitle || "这个会话";
      $("session-menu").classList.toggle("hidden");
    };
    each(".session-menu-item", function (node) {
      handleSessionAction(node);
    });
    $("confirm-cancel-btn").onclick = function () { $("confirm-modal").classList.add("hidden"); };
    $("rename-cancel-btn").onclick = function () { $("rename-modal").classList.add("hidden"); };
    $("rename-ok-btn").onclick = submitRename;
    document.addEventListener("click", function (event) {
      if (!event.target.closest("#session-menu") && event.target !== $("chat-title")) {
        $("session-menu").classList.add("hidden");
      }
      if (!event.target.closest("#session-action-sheet") && !event.target.closest(".conversation-item")) {
        $("session-action-sheet").classList.add("hidden");
      }
      if (!event.target.closest("#workstation-menu") && event.target !== $("workstation-btn")) {
        $("workstation-menu").classList.add("hidden");
      }
      if (!event.target.closest(".notes-item")) closeRevealedNotes();
      if (!event.target.closest(".records-item")) closeRevealedRecords();
      if (!event.target.closest(".voice-item")) closeRevealedVoices();
      if (!event.target.closest(".conversation-wrap")) closeRevealedConversations();
    });
    $("speak-toggle").onclick = function () { openDataPage(this.dataset.target); };
    $("chat-more-btn").onclick = function () { openPanel("more-menu"); };
    function bindToggle(id, key) {
      var node = $(id);
      node.onclick = function () {
        state[key] = !state[key];
        node.classList.toggle("active", state[key]);
        node.setAttribute("aria-pressed", state[key] ? "true" : "false");
      };
    }
    bindToggle("deep-think-toggle", "deepThink");
    // 智能搜索未接入联网搜索工具：置灰禁用，点击提示。
    $("smart-search-toggle").classList.add("disabled");
    $("smart-search-toggle").onclick = function () { closeOverlay(); placeholder("智能搜索暂未接入（无联网搜索工具）"); };
    each(".suggestion-chip", function (node) {
      $("input-textarea").value = node.textContent;
      updateComposerFromInput();
      send();
    });
    $("workstation-btn").onclick = function (event) {
      event.stopPropagation();
      $("workstation-menu").classList.toggle("hidden");
    };
    each(".workstation-option", function (node) {
      each(".workstation-option", function (n) { n.classList.remove("active"); });
      node.classList.add("active");
      $("workstation-menu").classList.add("hidden");
      placeholder("工作站已切换至" + node.textContent);
    });
    $("project-btn").onclick = function () { $("project-sheet").classList.remove("hidden"); };
    $("project-sheet-close").onclick = function () { $("project-sheet").classList.add("hidden"); };
    $("project-sheet").onclick = function (event) {
      if (event.target === $("project-sheet")) $("project-sheet").classList.add("hidden");
    };
    $("create-project-btn").onclick = function () { placeholder("创建新项目未开放"); };

    $("input-textarea").oninput = updateComposerFromInput;
    bindVoiceLongPress($("input-textarea"));
    $("plus-btn").onclick = function () { openPanel("attachment-menu"); };
    each(".attachment-item", function (node) { handleAttachment(node.dataset.kind); });
    $("send-btn").onclick = function () {
      if (onChatPage() && state.busy) stop();
      else if (onChatPage()) send();
      else sendFromSidePage();
    };
    $("usage-close-btn").onclick = function () { $("usage-modal").classList.add("hidden"); };
    $("usage-modal").onclick = function (event) {
      if (event.target === $("usage-modal")) $("usage-modal").classList.add("hidden");
    };

    each(".settings-row", function (node) { openSettingsItem(node.dataset.item); });
    $("back-btn").onclick = backFromSettingsItem;
    $("more-btn").onclick = function () { $("danger-menu").classList.toggle("hidden"); };
    each(".danger-action", function () { placeholder("风险操作未开放"); $("danger-menu").classList.add("hidden"); });

    $("call-back-btn").onclick = closePage;
    $("agent-back-btn").onclick = closePage;
    $("video-toggle").onclick = function () { placeholder("视频通话未开放"); };
    $("mic-toggle").onclick = function () { placeholder("麦克风已切换"); };
    $("end-call-btn").onclick = closePage;

    $("save-config-btn").onclick = saveConfig;
    $("provider-type-select").onchange = fillProviderJson;
    $("serving-enabled").onchange = toggleServing;
    $("file-read-btn").onclick = readFile;
    $("file-import-input").onchange = importFileFromInput;
    $("overlay").onclick = function (event) {
      if (event.target === $("overlay")) closeOverlay();
    };
    $("perm-allow-btn").onclick = function () { answerPermission(true); };
    $("perm-deny-btn").onclick = function () { answerPermission(false); };
    $("mermaid-back-btn").onclick = closeMermaidViewer;
    $("mermaid-copy-btn").onclick = function () { copyText(state.mermaidSource); };
    $("mermaid-source-btn").onclick = toggleMermaidViewerSource;
    $("mermaid-rotate-btn").onclick = rotateMermaidViewer;
    document.addEventListener("visibilitychange", function () {
      if (!document.hidden && state.tab === "cloud" && state.cloudSub === "device") refreshDevice();
    });
  }

  function init() {
    bindEvents();
    resetSessionToggles();
    bindMermaidTouch();
    bindNavigationGesture();
    renderMessages();
    renderAttachmentTags();
    autoResizeInput();
    if (window.requestAnimationFrame) {
      window.requestAnimationFrame(function () { autoResizeInput(); });
    }
    if (window.addEventListener) {
      window.addEventListener("load", function () { autoResizeInput(); });
    }
    try { themeSetting = localStorage.getItem("theme") || "system"; }
    catch (e) { themeSetting = "system"; }
    applyTheme(themeSetting);
    if (window.matchMedia) {
      var media = window.matchMedia("(prefers-color-scheme: dark)");
      var onSystemThemeChange = function () {
        if (themeSetting === "system") applyTheme("system");
      };
      if (media.addEventListener) media.addEventListener("change", onSystemThemeChange);
      else if (media.addListener) media.addListener(onSystemThemeChange);
    }
    if (window.__AGENT_CONFIG__ && window.__AGENT_CONFIG__.baseUrl && window.__AGENT_CONFIG__.token) {
      config = {
        mode: "http",
        baseUrl: window.__AGENT_CONFIG__.baseUrl,
        token: window.__AGENT_CONFIG__.token,
      };
      transport = createHttpTransport(config.baseUrl, config.token);
      $("serving-row").classList.add("hidden");
    } else if (window.Agent) {
      transport = createBridgeTransport();
    } else {
      setStatus("运行时不可用", false);
      return;
    }
    restoreUI();
    loadAgents();
    loadUiAssistant();
    call("session.list")
      .then(function () { setStatus("就绪", true); })
      .catch(function () { setStatus("等待服务…", false); });
    loadSessions();
  }

  init();
})();
