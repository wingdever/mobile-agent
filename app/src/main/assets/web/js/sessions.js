// The conversation list, opening, starting and managing conversations.
// Part of the H5 app: scripts load in order and share window.App (see index.html).
(function (App) {
  "use strict";
  // From core.js (loaded first).
  var $ = App.$, call = App.call, cleanText = App.cleanText, confirmDelete = App.confirmDelete,
    formatTime = App.formatTime, placeholder = App.placeholder, setStatus = App.setStatus,
    showError = App.showError, state = App.state;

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
    call("session.delete", { sessionId: sessionId })
      .then(function () {
        var wasCurrent = state.sessionId === sessionId;
        setStatus(App.t("已删除会话"), true);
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
    if (!title) { placeholder(App.t("名称不能为空")); return; }
    var id = state.renameTargetId;
    if (!id) { placeholder(App.t("新会话尚未保存")); return; }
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

  function agentTitle(kind) {
    if (!kind || kind === "chat") return "";
    if (kind === "auto") return App.t("自动选择");
    return state.agentNames[kind] || kind;
  }

  function conversationGroupOf(session) {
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
      button.dataset.steps = JSON.stringify(s.stepIds || []);
      button.dataset.title = s.title || App.t("未命名会话");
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

  var allSessions = [];

  function loadSessions() {
    return call("session.list").then(function (result) {
      allSessions = (result && result.sessions) || [];
      filterConversations();
    }).catch(showError);
  }

  // The sidebar search box: titles containing the text, case ignored.
  function filterConversations() {
    var query = $("sidebar-search-input").value.trim().toLowerCase();
    var items = !query ? allSessions : allSessions.filter(function (s) {
      return String(s.title || "").toLowerCase().indexOf(query) >= 0;
    });
    renderConversationList("sidebar-conversation-list", items);
    $("sidebar-search-empty").classList.toggle("hidden", !query || items.length > 0);
  }

  function openSession(id, stepIds, title, workspacePath, agentKind) {
    return App.requireDeviceAuthForSession(workspacePath || "").then(function (ok) {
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
      App.showWorkspaceBadge(App.workspaceNameForPath(workspacePath), false);
      App.syncAgentChip();
      App.renderMentionList();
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
            stepMessages.splice(Math.max(0, at), 0, { role: "route", content: App.routeNote(route) });
          }
          out = out.concat(stepMessages);
        });
        state.currentTurn = Math.max(1, turnNo);
        state.messages = out;
        App.flushRender();
        App.toggleSidebar(false);
        App.openPage("chat");
        App.persistUI();
      });
    }).catch(showError);
  }

  function openSessionById(id) {
    return call("session.list").then(function (result) {
      var items = (result && result.sessions) || [];
      var found = items.filter(function (s) { return Number(s.sessionId) === id; })[0];
      if (!found) { placeholder(App.t("该对话已不存在")); App.loadRouterHistory(); return; }
      return openSession(id, found.stepIds || [], found.title, found.workspacePath, found.agentKind);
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
    state.dataReturnToChat = false;
    state.sessionId = null;
    state.sessionTitle = "Mobile Agent";
    // The first message goes through the router unless the setting says main.
    state.agentKind = App.chatSettings.newAgent === "main" ? "chat" : "auto";
    state.returnToRouter = false;
    state.pendingWorkspacePath = "";
    state.activeWorkspacePath = "";
    state.messages = [];
    $("chat-title").textContent = agentTitle(state.agentKind) || "Mobile Agent";
    App.showWorkspaceBadge("", false);
    App.renderMessages();
    App.toggleSidebar(false);
    App.openPage("chat");
    $("input-textarea").value = "";
    App.setComposerMode("normal");
    App.autoResizeInput();
    if (snapshot) {
      state.agentKind = snapshot.agentKind;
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
      if (agentTitle(state.agentKind)) $("chat-title").textContent = agentTitle(state.agentKind);
      App.syncDataPageButton();
    }
    App.syncAgentChip();
    App.renderMentionList();
    $("input-textarea").focus();
    App.persistUI();
  }

  // 以某个 Agent Profile 开新会话；首条消息随 agent 参数在服务端建会话并冻结快照。
  function newAgentSession(id) {
    newSession();
    if (id === "auto") return;
    App.setNewChatAgent(!id || id === "main" ? "chat" : id);
  }

  App.agentTitle = agentTitle;
  App.closeRevealedConversations = closeRevealedConversations;
  App.filterConversations = filterConversations;
  App.handleSessionAction = handleSessionAction;
  App.loadSessions = loadSessions;
  App.newAgentSession = newAgentSession;
  App.newSession = newSession;
  App.openSession = openSession;
  App.openSessionById = openSessionById;
  App.resetSessionToggles = resetSessionToggles;
  App.submitRename = submitRename;
})(window.App = window.App || {});
