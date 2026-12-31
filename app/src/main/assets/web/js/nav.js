// Pages, sidebar, overlays, back handling and UI-state persistence.
// Part of the H5 app: scripts load in order and share window.App (see index.html).
(function (App) {
  "use strict";
  // From core.js (loaded first).
  var $ = App.$, call = App.call, state = App.state;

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
      App.closeMermaidViewer();
      return true;
    }
    var dismissable = [
      "project-sheet", "session-action-sheet", "session-menu", "more-menu", "agents-more-menu", "talk-new-menu", "workstation-menu",
      "usage-modal", "voice-transcript-modal", "rename-modal", "confirm-modal", "command-sheet", "agent-picker",
    ];
    for (var i = 0; i < dismissable.length; i++) {
      var node = $(dismissable[i]);
      if (!node.classList.contains("hidden")) {
        if (dismissable[i] === "voice-transcript-modal") App.closeTranscriptModal();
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
    return goBack();
  };

  /* ---------- 返回历史 ----------
     Back returns to the screen you were on before, like a browser. Every
     navigation (openPage / showTab, outermost call only) pushes the screen it
     left; going to the screen on top of the history pops it instead, so an
     in-page back arrow or "save and return" does not leave a loop behind.
     With no history, back goes to the home composer, and there it asks for a
     second press within 2 s before the app closes. */

  var backStack = [];
  var shown = null;       // the screen as last navigated to
  var navDepth = 0;
  var backing = false;    // restoring a screen from the history: record nothing
  var lastBackAt = 0;
  var HISTORY_MAX = 50;
  var EXIT_WINDOW_MS = 2000;

  function screen() {
    var page = state.page || null;
    var item = null;
    if (page === "settings-item" || page === "voice-detail") item = state.currentItem;
    else if (page === "record-editor") item = state.recordEditId;
    else if (page === "todo-editor") item = state.todoEditId;
    else if (page === "create-agent") item = state.editAgentId;
    else if (page === "talk-chat") item = state.talkItem;
    return {
      page: page,
      tab: page ? null : (state.tab || "chat"),
      sessionId: page === "chat" && state.sessionId != null ? Number(state.sessionId) : null,
      item: item == null || item === "" ? null : String(item),
    };
  }

  function sameScreen(a, b) {
    return !!a && !!b && a.page === b.page && a.tab === b.tab &&
      a.sessionId === b.sessionId && a.item === b.item;
  }

  // A chat that got its id after it was shown (first message sent) is that chat now.
  function noteScreen() {
    if (!backing && navDepth === 0) shown = screen();
  }

  function track() {
    var before = shown;
    var after = screen();
    shown = after;
    if (backing || !before || sameScreen(before, after)) return;
    var top = backStack[backStack.length - 1];
    if (sameScreen(top, after)) { backStack.pop(); return; }
    if (sameScreen(top, before)) return;
    backStack.push(before);
    if (backStack.length > HISTORY_MAX) backStack.shift();
  }

  function navigate(fn) {
    navDepth++;
    try { fn(); } finally { navDepth--; }
    if (navDepth === 0) track();
  }

  function resetHistory() {
    backStack = [];
    shown = screen();
  }

  function finishBack() {
    backing = false;
    shown = screen();
  }

  function goBack() {
    if (state.page === "voice-detail" && state.voicePlaying && window.Agent && window.Agent.stopAudio) {
      window.Agent.stopAudio();
      state.voicePlaying = false;
    }
    var target = backStack.pop();
    if (!target) {
      if (!isFreshChat()) { backing = true; App.newSession(); finishBack(); return true; }
      if (Date.now() - lastBackAt < EXIT_WINDOW_MS) return false;
      lastBackAt = Date.now();
      App.placeholder(App.t("再按一次退出"));
      return true;
    }
    backing = true;
    if (target.page === "chat" && target.sessionId != null) {
      App.listSessions().then(function (items) {
        var found = items.filter(function (s) { return s.sessionId === Number(target.sessionId); })[0];
        if (!found) return false;
        return App.openSession(found.sessionId, found.title, found.workspacePath, found.agentKind)
          .then(function () { return true; });
      }).catch(function () { return false; }).then(function (opened) {
        finishBack();
        if (!opened) goBack(); // deleted since: keep going back
      });
      return true;
    }
    try { showScreen(target); } finally { finishBack(); }
    return true;
  }

  function showScreen(s) {
    var p = s.page;
    if (!p) showTab(s.tab || "chat");
    else if (p === "chat") App.newSession();
    else if (p === "ideas" || p === "ideas-editor") App.openIdeasPage();
    else if (p === "records") App.openRecordsPage();
    else if (p === "record-editor") App.openRecordEditor(s.item);
    else if (p === "todos") App.openTodosPage();
    else if (p === "todo-editor") App.openTodoEditor(s.item);
    else if (p === "voice") App.openVoicePage();
    else if (p === "voice-detail") App.openVoiceDetail(s.item);
    else if (p === "settings") openPage("settings");
    else if (p === "settings-item") App.openSettingsItem(s.item);
    else if (p === "router") App.openRouterPage();
    else if (p === "create-agent") App.openAgentEditor(s.item);
    else if (p === "talk-chat") App.openTalkChat(s.item);
    else if (p === "codebuddy") App.openCodebuddyPage();
    else if (p === "sysmgr") App.openSysmgrPage();
    else showTab("chat");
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
        todoEditId: state.todoEditId || null,
        editAgentId: state.editAgentId || null,
        talkItem: state.talkItem || null,
        sessionId: state.sessionId || null,
        composerStripCollapsed: !!state.composerStripCollapsed,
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
    var knownTabs = ["chat", "agents", "cloud", "profile", "talk"];
    var tab = knownTabs.indexOf(saved.tab) >= 0 ? saved.tab : "chat";
    var page = typeof saved.page === "string" ? saved.page : null;
    // A tab or page of a feature the user turned off is not brought back.
    if ((tab === "talk" && !App.featureOn("people")) || (tab === "cloud" && !App.featureOn("files"))) tab = "chat";
    if (page === "talk-chat" && !App.featureOn("people")) page = null;
    var draft = typeof saved.draft === "string" ? saved.draft : "";
    state.composerStripCollapsed = saved.composerStripCollapsed !== false;
    // The page stays hidden (body.booting) until the saved screen is back, so
    // start-up never flashes the home composer first.
    var revealed = false;
    function reveal() {
      if (revealed) return;
      revealed = true;
      document.body.classList.remove("booting");
      resetHistory();
      App.autoResizeInput();
    }
    setTimeout(reveal, 2000);
    var savedSnapshot = null;
    if (page === "chat" && tab === "chat" && saved.sessionId && App.loadChatSnapshot) {
      savedSnapshot = App.loadChatSnapshot(saved.sessionId);
    }
    if (savedSnapshot) {
      App.applyChatSnapshot(savedSnapshot);
    } else {
      // Home is a fresh composer: the first message goes through the router.
      App.newSession();
    }
    $("input-textarea").value = draft;
    App.updateComposerFromInput();
    showTab(tab);
    // The chat page was hidden while the snapshot rendered, so its scroll
    // height was 0; scroll it to the latest message now that it is visible.
    if (savedSnapshot) {
      state.scrollToBottom = true;
      App.renderMessages();
    }

    function openSavedSession() {
      if (!saved.sessionId) { showTab(tab); reveal(); return; }
      var revealTimer = setTimeout(reveal, 600);
      function fallbackHome() {
        App.newSession();
        $("input-textarea").value = draft;
        App.updateComposerFromInput();
      }
      function findSaved(items) {
        for (var i = 0; i < items.length; i++) {
          if (Number(items[i].sessionId) === Number(saved.sessionId)) return items[i];
        }
        return null;
      }
      function openSaved(found) {
        return App.openSession(
          found.sessionId, found.title, found.workspacePath, found.agentKind, found.device,
        );
      }
      // Local sessions are on the phone's fast bridge; only look on the browsed
      // computer when the saved session is not here.
      App.listSessions({}, "").then(function (items) {
        var found = findSaved(items);
        if (found) return openSaved(found);
        var tryCodebuddy = function () {
          if (App.codebuddyDeviceAvailable && App.codebuddyDeviceAvailable()) {
            return App.listSessions({}, App.CODEBUDDY_DEVICE).then(function (cbItems) {
              var hit = findSaved(cbItems);
              if (hit) return openSaved(hit);
              fallbackHome();
            });
          }
          fallbackHome();
        };
        if (!App.browseDevice) return tryCodebuddy();
        return App.listSessions().then(function (remoteItems) {
          var hit = findSaved(remoteItems);
          if (hit) return openSaved(hit);
          return tryCodebuddy();
        });
      }).catch(function () { fallbackHome(); }).then(function () {
        clearTimeout(revealTimer);
        reveal();
      });
    }

    var pendingRestore = null;
    if (page === "ideas") App.openIdeasPage();
    else if (page === "records") App.openRecordsPage();
    else if (page === "record-editor") App.openRecordEditor(saved.recordEditId || null);
    else if (page === "todos") App.openTodosPage();
    else if (page === "todo-editor") App.openTodoEditor(saved.todoEditId || null);
    else if (page === "router") { showTab("agents"); App.openRouterPage(); }
    else if (page === "create-agent") { showTab("agents"); App.openAgentEditor(saved.editAgentId || null); }
    else if (page === "talk-chat" && saved.talkItem) { showTab("talk"); App.openTalkChat(saved.talkItem); }
    else if (page === "codebuddy") pendingRestore = App.openCodebuddyPage();
    else if (page === "sysmgr") pendingRestore = App.openSysmgrPage();
    else if (page === "voice") App.openVoicePage();
    else if (page === "voice-detail") {
      if (saved.currentItem) App.openVoiceDetail(saved.currentItem);
      else App.openVoicePage();
    } else if (page === "settings") openPage("settings");
    else if (page === "settings-item") {
      if (saved.currentItem) App.openSettingsItem(saved.currentItem);
      else openPage("settings");
    } else if (page === "chat" && tab === "chat") {
      if (savedSnapshot) reveal();
      openSavedSession();
    } else showTab(tab);
    if (pendingRestore && typeof pendingRestore.then === "function") pendingRestore.then(reveal, reveal);
    else if (!(page === "chat" && tab === "chat")) reveal();
    App.autoResizeInput();
    persistUI();
  }

  // "chat" is the home composer (the chat page as it stands); the other tabs
  // are side pages reached from the sidebar.
  function showTab(name) { navigate(function () { showTabNow(name); }); }

  function showTabNow(name) {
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
    if (name === "agents") App.loadAgents();
    if (name === "talk") App.loadTalk();
    syncNavActive();
    App.syncComposer();
    toggleSidebar(false);
    closeOverlay();
    if (name === "cloud") App.loadCloudPath(state.cloudPath);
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

  function openPage(name) { navigate(function () { openPageNow(name); }); }

  function openPageNow(name) {
    state.page = name;
    if (name === "chat") state.tab = "chat";
    hideAllPages();
    var page = $(name + "-page");
    if (page) page.classList.remove("hidden");
    closeOverlay();
    syncNavActive();
    App.syncComposer();
    persistUI();
  }

  function closePage() {
    if (state.page === "chat" && state.returnToRouter) {
      state.returnToRouter = false;
      App.openRouterPage();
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
    if (App.onSidebarToggle) App.onSidebarToggle(open);
  }

  function syncDataPageButton() {
    var btn = $("speak-toggle");
    var target = "";
    var icon = "";
    var label = "";
    if (state.agentKind === "ideas") {
      target = "ideas"; icon = "i-bulb"; label = App.t("查看灵感记忆");
    } else if (state.agentKind === "record") {
      target = "records"; icon = "i-paste"; label = App.t("查看日常记录");
    } else if (state.agentKind === "todo") {
      target = "todos"; icon = "i-todo"; label = App.t("查看待办");
    } else if (state.agentKind === "ssh") {
      target = "terminal"; icon = "i-code"; label = App.t("显示/收起终端");
    } else if (state.activeWorkspacePath || state.pendingWorkspacePath) {
      target = "device"; icon = "i-folder"; label = App.t("查看设备目录");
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
    App.syncTerminal();
  }

  function openDataPage(target) {
    if (target === "terminal") { App.toggleTerminal(); return; }
    if (target === "ideas") App.openIdeasPage();
    else if (target === "records") App.openRecordsPage();
    else if (target === "todos") App.openTodosPage();
    else if (target === "device") {
      showTab("cloud");
      App.switchCloudSub("device");
    } else return;
    state.dataReturnToChat = true;
  }

  /* ---------- 弹层 ---------- */

  var PANELS = ["more-menu", "settings-panel", "files-panel"];

  function openPanel(id) {
    $("overlay").classList.remove("hidden");
    PANELS.forEach(function (name) { $(name).classList.add("hidden"); });
    $(id).classList.remove("hidden");
  }

  function closeOverlay() {
    $("overlay").classList.add("hidden");
    PANELS.forEach(function (name) { $(name).classList.add("hidden"); });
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
      // Swipe-to-delete rows own horizontal gestures; never start the sidebar drag on them.
      if (target && target.closest && target.closest(
        ".provider-model-item, .todos-item, .records-item, .ideas-item, .voice-item, .conversation-item"
      )) return false;
      var stripScroll = $("composer-strip-scroll");
      if (stripScroll && stripScroll.scrollWidth > stripScroll.clientWidth + 1 &&
          target && target.closest && target.closest("#composer-strip-scroll")) return false;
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
        App.closeRevealedConversations();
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

  App.bindNavigationGesture = bindNavigationGesture;
  App.goBack = goBack;
  App.noteScreen = noteScreen;
  App.closeOverlay = closeOverlay;
  App.closePage = closePage;
  App.openDataPage = openDataPage;
  App.openPage = openPage;
  App.openPanel = openPanel;
  App.persistUI = persistUI;
  App.restoreUI = restoreUI;
  App.showTab = showTab;
  App.syncDataPageButton = syncDataPageButton;
  App.syncNavActive = syncNavActive;
  App.toggleSidebar = toggleSidebar;
})(window.App = window.App || {});
