// The conversation list, opening, starting and managing conversations.
// Part of the H5 app: scripts load in order and share window.App (see index.html).
(function (App) {
  "use strict";
  // From core.js (loaded first).
  var $ = App.$, call = App.call, cleanText = App.cleanText, confirmDelete = App.confirmDelete,
    formatTime = App.formatTime, placeholder = App.placeholder, setStatus = App.setStatus,
    showError = App.showError, state = App.state;

  var SIDEBAR_STATE_KEY = "ui.sidebar";
  var sidebarUI = { search: "", scroll: {} };
  var sidebarRestorePending = true;
  var sidebarLastQuery = null;
  var sidebarSaveTimer = null;

  function persistSidebarUI() {
    try { window.localStorage.setItem(SIDEBAR_STATE_KEY, JSON.stringify(sidebarUI)); } catch (e) {}
  }

  (function initSidebarState() {
    try {
      var raw = window.localStorage.getItem(SIDEBAR_STATE_KEY);
      var saved = raw ? JSON.parse(raw) : null;
      if (saved && typeof saved === "object") {
        if (typeof saved.search === "string") sidebarUI.search = saved.search;
        if (saved.scroll && typeof saved.scroll === "object") sidebarUI.scroll = saved.scroll;
      }
    } catch (e) {}
    var input = $("sidebar-search-input");
    if (input && sidebarUI.search) input.value = sidebarUI.search;
    var box = $("sidebar-sections");
    if (box) {
      box.addEventListener("scroll", function () {
        sidebarUI.scroll[App.browseDevice || ""] = box.scrollTop;
        if (sidebarSaveTimer) return;
        sidebarSaveTimer = setTimeout(function () { sidebarSaveTimer = null; persistSidebarUI(); }, 150);
      }, { passive: true });
    }
  })();

  var CHAT_SNAPSHOT_KEY = "ui.chatSnapshot";
  var chatSnapshotTimer = null;

  function scheduleSaveChatSnapshot() {
    if (chatSnapshotTimer) return;
    chatSnapshotTimer = setTimeout(function () { chatSnapshotTimer = null; saveChatSnapshot(); }, 300);
  }

  function trimMessagesForSnapshot(messages) {
    var budget = 500000;
    var out = [];
    for (var i = messages.length - 1; i >= 0; i--) {
      var m = messages[i];
      var size = 0;
      try { size = JSON.stringify(m).length; } catch (e) { continue; }
      if (size > budget) break;
      out.unshift(m);
      budget -= size;
    }
    return out;
  }

  function saveChatSnapshot() {
    try {
      if (!state.sessionId || !state.messages || !state.messages.length) {
        if (!state.sessionId) window.localStorage.removeItem(CHAT_SNAPSHOT_KEY);
        return;
      }
      var messages = trimMessagesForSnapshot(state.messages);
      if (!messages.length) return;
      window.localStorage.setItem(CHAT_SNAPSHOT_KEY, JSON.stringify({
        sessionId: state.sessionId,
        title: state.sessionTitle || "",
        agentKind: state.agentKind || "chat",
        agent: state.sessionAgent || state.agentKind || "chat",
        device: state.sessionDevice || "",
        workspacePath: state.activeWorkspacePath || "",
        currentTurn: state.currentTurn || 1,
        messages: messages,
      }));
    } catch (e) {
      try { window.localStorage.removeItem(CHAT_SNAPSHOT_KEY); } catch (_) {}
    }
  }

  function loadChatSnapshot(expectedSessionId) {
    try {
      var raw = window.localStorage.getItem(CHAT_SNAPSHOT_KEY);
      if (!raw) return null;
      var snap = JSON.parse(raw);
      if (!snap || !Array.isArray(snap.messages) || !snap.sessionId) return null;
      if (expectedSessionId != null && Number(snap.sessionId) !== Number(expectedSessionId)) return null;
      return snap;
    } catch (e) { return null; }
  }

  // Show the last conversation immediately on startup; the background
  // session.trajectory refresh replaces it with the authoritative state.
  function applyChatSnapshot(snap) {
    state.sessionId = Number(snap.sessionId);
    state.sessionTitle = snap.title || "New Session";
    state.agentKind = snap.agentKind || "chat";
    state.sessionAgent = snap.agent || state.agentKind;
    state.sessionDevice = snap.device || "";
    state.activeWorkspacePath = snap.workspacePath || "";
    state.pendingWorkspacePath = "";
    state.pendingAgentSwitch = "";
    state.pendingDeviceSwitch = null;
    state.currentTurn = snap.currentTurn || 1;
    state.busy = false;
    state.messages = snap.messages;
    App.syncChatTitle();
    App.showWorkspaceBadge(snap.workspacePath ? App.workspaceNameForPath(snap.workspacePath) : "", false);
    App.syncAgentChip();
    // Open directly at the latest message, like the refreshed session will be.
    state.scrollToBottom = true;
    App.renderMessages();
  }

  function resetSessionToggles() {
    state.deepThink = true;
    state.search = false;
    var deep = $("deep-think-toggle");
    deep.classList.add("active");
    deep.setAttribute("aria-pressed", "true");
    App.syncSearchToggle();
  }

  function deleteSession(sessionId) {
    if (!sessionId) return;
    App.callOnDevice("session.delete", {
      payload: App.browseDevice ? { id: sessionId } : { id: sessionId, hard: true }
    }, App.browseDevice)
      .then(function () {
        var wasCurrent = state.sessionId === sessionId;
        setStatus(App.t("已删除会话"), true);
      if (wasCurrent) newSession();
    })
    .catch(showError)
    .then(function () { return loadSessions().catch(showError); });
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
    if (!title) { placeholder(App.t("名称不能为空")); return; }
    var id = state.renameTargetId;
    if (!id) { placeholder(App.t("新会话尚未保存")); return; }
    App.callOnDevice("session.update", { payload: { id: id, name: title } }, App.browseDevice).then(function () {
      $("rename-modal").classList.add("hidden");
      if (state.sessionId === id) {
        state.sessionTitle = title;
        App.syncChatTitle();
      }
      return loadSessions().catch(showError);
    }).catch(showError);
  }

  // 在指定位置弹出会话操作表（长按列表项用）。
  function openSessionActions(sessionId, title, x, y) {
    state.actionTargetId = sessionId;
    state.actionTargetTitle = title || App.t("这个会话");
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
    $("more-menu").classList.add("hidden");
    $("session-action-sheet").classList.add("hidden");
    var targetId = state.actionTargetId;
    var title = state.actionTargetTitle || App.t("这个会话");
    var action = node.dataset.action || (node.classList.contains("danger") ? "delete" : "");
    if (action === "rename") {
      if (!targetId) { placeholder(App.t("新会话尚未保存")); return; }
      openRename(targetId, title);
    } else if (action === "delete") {
      if (!targetId) { placeholder(App.t("新会话尚未保存")); return; }
      confirmDelete(App.t("确定删除会话「") + title + App.t("」吗？此操作不可恢复。"), function () {
        deleteSession(targetId);
      });
    } else {
      placeholder(node.textContent + App.t("（未开放）"));
    }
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

  function syncChatTitle() {
    $("chat-title").textContent = state.sessionId ? (state.sessionTitle || "New Session") : "New Session";
  }
  App.syncChatTitle = syncChatTitle;

  function agentTitle(kind) {
    if (!kind || kind === "chat") return "";
    if (kind === "auto") return App.t("自动选择");
    return App.cachedAgentName(state.sessionDevice || App.runtime.current, kind) || state.agentNames[kind] ||
      (App.pageAgentName && App.pageAgentName(kind)) || "";
  }

  function conversationGroupOf(session) {
    if (session.device && App.isCodebuddyDevice && App.isCodebuddyDevice(session.device)) {
      var cbTitle = agentTitle(session.agentKind);
      if (cbTitle) return cbTitle;
      return "CodeBuddy";
    }
    // Sessions of the conversation's computer group by its workspaces.
    if (App.browseDevice && App.browseDevice === App.runtime.current) {
      return App.remoteWorkspaceName(session.workspaceId) || App.t("对话");
    }
    var title = agentTitle(session.agentKind);
    if (title) return title;
    return session.workspacePath ? agentTitle("workspace") : App.t("对话");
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
        remove.setAttribute("aria-label", App.t("删除会话"));
        remove.dataset.ui = "delete";
        remove.innerHTML = '<svg class="icon"><use href="#i-delete"/></svg>';
        remove.onclick = function () {
          confirmDelete(
            App.t("确定删除会话「") + (s.title || App.t("未命名会话")) + App.t("」吗？此操作不可恢复。"),
            function () { deleteSession(Number(s.sessionId)); },
          );
        };
        reveal.appendChild(remove);
      }

      var button = document.createElement("button");
      button.className = "conversation-item conversation-item-inner";
      button.dataset.ui = "open";
      button.dataset.id = String(s.sessionId);
      button.dataset.title = s.title || App.t("未命名会话");
      button.dataset.workspace = s.workspacePath || "";
      button.dataset.agent = s.agentKind || "chat";
      button.dataset.device = s.device || "";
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
      name.textContent = s.title || App.t("未命名会话");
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
        openSession(Number(button.dataset.id), button.dataset.title, button.dataset.workspace, button.dataset.agent, button.dataset.device);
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

  var allSessions = [];

  // Agent's timestamp form: UTC "YYYY-MM-DD HH:mm:ss.fff" without a zone.
  function parseTime(text) {
    if (!text) return 0;
    var ms = Date.parse(String(text).replace(" ", "T") + "Z");
    return isNaN(ms) ? 0 : ms;
  }

  // session.list returns agent's session rows; the UI keeps its own field names.
  function sessionView(row, device) {
    var agentId = row.profile_id || "main";
    return {
      sessionId: Number(row.id),
      title: row.name,
      agentId: agentId,
      agentKind: agentId === "main" ? "chat" : agentId,
      workspacePath: row.workspace_path || "",
      workspaceId: row.workspace_id == null ? null : Number(row.workspace_id),
      updatedAt: parseTime(row.updated_at),
      device: device || "",
    };
  }

  function listSessions(params, device) {
    var target = device === undefined ? App.browseDevice : device;
    return App.callOnDevice("session.list", params || {}, target).then(function (rows) {
      if (target === App.browseDevice) App.sessionListRows = rows || [];
      return (rows || []).map(function (row) { return sessionView(row, target); });
    });
  }

  function loadSessions() {
    return listSessions().then(function (items) {
      allSessions = items;
      filterConversations();
    });
  }

  App.applySessionUpsert = function applySessionUpsert(row) {
    if (!row || row.id == null) return;
    var id = Number(row.id);
    var rows = App.sessionListRows || [];
    var rIdx = -1;
    rows.forEach(function (r, i) { if (Number(r.id) === id) rIdx = i; });
    if (row.deleted_at != null) {
      if (rIdx >= 0) rows.splice(rIdx, 1);
    } else if (rIdx >= 0) {
      rows[rIdx] = row;
    } else {
      rows.push(row);
    }
    rows.sort(function (a, b) { return parseTime(b.updated_at) - parseTime(a.updated_at); });
    App.sessionListRows = rows;

    var items = allSessions || [];
    var vIdx = -1;
    items.forEach(function (s, i) { if (Number(s.sessionId) === id) vIdx = i; });
    if (row.deleted_at != null) {
      if (vIdx >= 0) items.splice(vIdx, 1);
    } else if (vIdx >= 0) {
      items[vIdx] = sessionView(row, App.browseDevice);
    } else {
      items.push(sessionView(row, App.browseDevice));
    }
    allSessions = items;
    filterConversations();
  };

  // The sidebar search box: titles containing the text, case ignored.
  // The list remembers its scroll position per device and the search draft
  // across re-renders and app restarts; live updates keep the current scroll.
  function filterConversations() {
    var rawQuery = $("sidebar-search-input").value;
    var query = rawQuery.trim().toLowerCase();
    if (rawQuery !== sidebarUI.search) {
      sidebarUI.search = rawQuery;
      persistSidebarUI();
    }
    var box = $("sidebar-sections");
    var prevScroll = box ? box.scrollTop : 0;
    var queryChanged = sidebarLastQuery !== null && sidebarLastQuery !== query;
    sidebarLastQuery = query;
    var items = !query ? allSessions : allSessions.filter(function (s) {
      return String(s.title || "").toLowerCase().indexOf(query) >= 0;
    });
    renderConversationList("sidebar-conversation-list", items);
    $("sidebar-search-empty").classList.toggle("hidden", !query || items.length > 0);
    if (!box) return;
    if (sidebarRestorePending && items.length) {
      sidebarRestorePending = false;
      box.scrollTop = Number(sidebarUI.scroll[App.browseDevice || ""]) || 0;
    } else if (queryChanged) {
      box.scrollTop = 0;
    } else {
      box.scrollTop = prevScroll;
    }
  }

  function lastReply(messages) {
    for (var i = messages.length - 1; i >= 0; i--) if (messages[i].role === "assistant") return messages[i];
    return null;
  }

  function openSession(id, title, workspacePath, agentKind, device) {
    var owner = device || (App.findSession(id) && App.findSession(id).device) || App.browseDevice || "";
    return App.activateDevice(owner).then(function () {
      state.sessionDevice = owner;
      if (App.isCodebuddyDevice && App.isCodebuddyDevice(owner)) return true;
      return App.requireDeviceAuthForSession(workspacePath || "");
    }).then(function (ok) {
      if (!ok) return;
      resetSessionToggles();
      state.pendingAgentSwitch = "";
      state.pendingDeviceSwitch = null;
      state.dataReturnToChat = false;
      state.returnToRouter = false;
      state.sessionId = id;
      if (App.remoteSync) App.remoteSync.setSession(id);
      state.sessionTitle = title || "New Session";
      state.agentKind = agentKind || "chat";
      state.sessionAgent = state.agentKind;
      state.pendingWorkspacePath = "";
      var codebuddyOwner = App.isCodebuddyDevice && App.isCodebuddyDevice(owner);
      state.activeWorkspacePath = codebuddyOwner ? "" : (workspacePath || "");
      App.syncChatTitle();
      App.showWorkspaceBadge(codebuddyOwner ? "" : App.workspaceNameForPath(workspacePath), false);
      App.syncAgentChip();
      App.renderMentionList();
      // Routing notes come from their own table; a missing list just means none.
      var routesByStep = {};
      var routesLoaded = (App.offers("route.list") ? call("route.list", { sessionId: id }) : Promise.resolve(null)).then(function (result) {
        ((result && result.routes) || []).forEach(function (r) {
          if (r.stepId != null) routesByStep[r.stepId] = r;
        });
      }).catch(function () {});
      // session.trajectory: turns → steps → messages + calls, as agent returns it.
      var trajectory = call("session.trajectory", { session_id: id });
      return Promise.all([trajectory, routesLoaded]).then(function (loaded) {
        var steps = [];
        (loaded[0] || []).forEach(function (turn) {
          (turn.steps || []).forEach(function (step) { steps.push(step); });
        });
        var out = [];
        var turnNo = (loaded[0] || []).length;
        steps.forEach(function (step, stepIndex) {
          var group = step.messages || [];
          var calls = step.calls || [];
          var stepMessages = group.filter(function (m) {
            if (m.role !== "user" && m.role !== "assistant" && m.role !== "system") return false;
            // agent marks what the user typed with source "user"; other user-role
            // rows are its own injections (skill reminders and the like).
            if (m.role === "user" && m.source !== undefined && m.source !== "user") return false;
            if (m.role === "assistant") {
              var c = cleanText(m.content);
              var t = cleanText(m.thought);
              var hasCalls = calls.some(function (c) { return c.reply_id === m.id; }) ||
                (!calls.some(function (c) { return c.reply_id != null; }) && calls.length > 0 && m === lastReply(group));
              if (!c && !t && !hasCalls) return false;
            }
            return true;
          }).map(function (m) {
            var item = { id: m.id, role: m.role, content: cleanText(m.content), thought: cleanText(m.thought), step: stepIndex };
            if (m.role === "assistant") {
              if (m.think_ms != null) item.thinkMs = Number(m.think_ms);
              if (m.usage) item.usage = m.usage;
            }
            // agent's calls carry no reply_id: they belong to the step's last reply.
            var own = calls.some(function (c) { return c.reply_id != null })
              ? calls.filter(function (c) { return c.reply_id === m.id; })
              : (m === lastReply(group) ? calls : []);
            if (m.role === "assistant" && own.length) {
              item.toolCalls = own.map(function (c) {
                var text = function (v) { return v == null ? "" : (typeof v === "string" ? v : JSON.stringify(v)); };
                var tc = { id: c.call_id, name: c.name, arguments: text(c.arguments), result: text(c.result || c.error), state: "over" };
                if (c.input_seq != null) { tc.inputAvailable = true; tc.inputSeq = c.input_seq; }
                if (c.result_seq != null) { tc.resultAvailable = true; tc.resultSeq = c.result_seq; }
                if (c.session_id) tc.sessionId = c.session_id;
                return tc;
              });
            }
            return item;
          });
          if (!stepMessages.length) return;
          var route = routesByStep[step.id];
          if (route) {
            var at = stepMessages.findIndex(function (m) { return m.role === "user"; });
            stepMessages.splice(Math.max(0, at), 0, { role: "route", content: App.routeNote(route) });
          }
          out = out.concat(stepMessages);
        });
        state.currentTurn = Math.max(1, turnNo);
        state.messages = out;
        state.scrollToBottom = true;
        App.flushRender();
        App.toggleSidebar(false);
        App.openPage("chat");
        App.persistUI();
      });
    }).catch(showError);
  }

  function openSessionById(id) {
    return listSessions().then(function (items) {
      var found = items.filter(function (s) { return s.sessionId === id; })[0];
      if (!found) { placeholder(App.t("该对话已不存在")); App.loadRouterHistory(); return; }
      return openSession(id, found.title, found.workspacePath, found.agentKind, found.device);
    }).catch(showError);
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
    state.pendingAgentSwitch = "";
    state.pendingDeviceSwitch = null;
    state.sessionDevice = App.runtime.current;
    state.dataReturnToChat = false;
    state.sessionId = null;
    state.sessionTitle = "New Session";
    // The new chat starts with the agent remembered for its device.
    state.agentKind = App.deviceAgentOf(state.sessionDevice || App.runtime.current);
    state.sessionAgent = state.agentKind;
    state.returnToRouter = false;
    state.pendingWorkspacePath = "";
    state.activeWorkspacePath = "";
    state.messages = [];
    App.syncChatTitle();
    App.showWorkspaceBadge("", false);
    App.renderMessages();
    App.toggleSidebar(false);
    App.openPage("chat");
    $("input-textarea").value = "";
    App.setComposerMode("normal");
    App.autoResizeInput();
    if (snapshot) {
      state.agentKind = snapshot.agentKind;
      state.sessionAgent = state.agentKind;
      state.model = snapshot.model;
      state.deepThink = snapshot.deepThink;
      state.search = snapshot.search;
      App.syncSearchToggle();
      state.pendingWorkspacePath = snapshot.workspace;
      state.activeWorkspacePath = "";
      var deep = $("deep-think-toggle");
      deep.classList.toggle("active", state.deepThink);
      deep.setAttribute("aria-pressed", state.deepThink ? "true" : "false");
      if (snapshot.workspace) App.showWorkspaceBadge(App.workspaceNameForPath(snapshot.workspace), false);
      App.syncDataPageButton();
    }
    App.syncAgentChip();
    App.renderMentionList();
    App.persistUI();
  }

  // 以某个 Agent Profile 开新会话；首条消息随 agent 参数在服务端建会话并冻结快照。
  function newAgentSession(id) {
    // Note, journal and the like are this phone's agents: a computer may not have them.
    if (App.isRemote() && id && id !== "main" && id !== "auto" &&
        !state.agents.some(function (agent) { return agent.id === id; })) {
      App.setStatus(App.t("该智能体只在本机上，请先切回本机"), false);
      return;
    }
    newSession();
    if (id === "auto") return;
    App.setNewChatAgent(!id || id === "main" ? "chat" : id);
  }

  App.agentTitle = agentTitle;
  App.applyChatSnapshot = applyChatSnapshot;
  App.loadChatSnapshot = loadChatSnapshot;
  App.saveChatSnapshot = scheduleSaveChatSnapshot;
  App.findSession = function (id) {
    return allSessions.filter(function (s) { return s.sessionId === Number(id); })[0] || null;
  };
  App.clearSessions = function () { allSessions = []; App.sessionListRows = []; sidebarRestorePending = true; filterConversations(); };
  App.closeRevealedConversations = closeRevealedConversations;
  App.filterConversations = filterConversations;
  App.handleSessionAction = handleSessionAction;
  App.loadSessions = loadSessions;
  App.newAgentSession = newAgentSession;
  App.newSession = newSession;
  App.openSession = openSession;
  App.listSessions = listSessions;
  App.parseTime = parseTime;
  App.openSessionById = openSessionById;
  App.resetSessionToggles = resetSessionToggles;
  App.submitRename = submitRename;
})(window.App = window.App || {});
