// Event binding and start-up.
// Part of the H5 app: scripts load in order and share window.App (see index.html).
(function (App) {
  "use strict";
  // From core.js (loaded first).
  var $ = App.$, answerPermission = App.answerPermission, applyTheme = App.applyTheme,
    call = App.call, createBridgeTransport = App.createBridgeTransport,
    createHttpTransport = App.createHttpTransport, each = App.each, placeholder = App.placeholder,
    setStatus = App.setStatus, state = App.state;

  function bindEvents() {
    each(".fold-btn", function () { App.toggleSidebar(true); });
    $("edge-toggle-btn").onclick = function () { App.toggleSidebar(false); };
    $("sidebar-scrim").onclick = function () { App.toggleSidebar(false); };
    $("sidebar-settings-btn").onclick = App.openSettingsPage;
    $("profile-settings-btn").onclick = App.openSettingsPage;
    each(".nav-item", function (node) {
      if (node.dataset.tab === "chat") App.goHome();
      else App.showTab(node.dataset.tab);
    });
    $("router-history-btn").onclick = App.openRouterPage;
    $("agent-chip-clear").onclick = function () { App.setNewChatAgent("auto"); };
    $("sidebar-note-btn").onclick = App.newNoteSession;
    $("sidebar-record-btn").onclick = App.newRecordSession;
    each(".new-chat-btn", function (node) { App.newSession(node.id === "chat-new-btn"); });
    $("temp-chat-btn").onclick = function () { App.newSession(); placeholder(App.t("临时对话")); };
    each(".search-btn", function () { placeholder(App.t("搜索未开放")); });
    $("footer-scan-btn").onclick = function () { placeholder(App.t("扫一扫未开放")); };
    $("notification-btn").onclick = function () { placeholder(App.t("通知未开放")); };
    each(".profile-menu-item", function (node) {
      if (node.id === "notes-menu-item" || node.id === "records-menu-item" || node.id === "my-voice-menu-item" || node.id === "assistant-menu-item") return;
      placeholder(App.t("功能未开放"));
    });
    $("notes-menu-item").onclick = App.openNotesPage;
    $("records-menu-item").onclick = App.openRecordsPage;
    $("my-voice-menu-item").onclick = App.openVoicePage;
    $("notes-back-btn").onclick = App.closePage;
    $("notes-new-btn").onclick = function () { App.openNoteEditor(null); };
    $("note-editor-back-btn").onclick = App.openNotesPage;
    $("note-save-btn").onclick = App.saveNote;
    $("records-back-btn").onclick = App.closePage;
    $("records-new-btn").onclick = function () { App.openRecordEditor(null); };
    $("record-editor-back-btn").onclick = App.openRecordsPage;
    $("record-save-btn").onclick = App.saveRecord;
    $("sidebar-voice-btn").onclick = App.openVoicePage;
    $("voice-create-entry").onclick = App.openVoicePage;
    $("voice-back-btn").onclick = App.closePage;
    $("voice-export-all-btn").onclick = function () { App.exportVoiceRecords([]); };
    $("voice-detail-back-btn").onclick = App.backFromVoiceDetail;
    $("voice-detail-delete-btn").onclick = App.deleteVoiceDetail;
    $("voice-play-btn").onclick = App.toggleVoicePlay;
    $("voice-save-btn").onclick = App.saveVoiceDetail;
    $("voice-retry-btn").onclick = App.retryVoiceDetail;
    $("voice-detail-export-btn").onclick = function () {
      if (state.voiceDetailId) App.exportVoiceRecords([state.voiceDetailId]);
    };
    $("voice-transcript-cancel-btn").onclick = App.closeTranscriptModal;
    $("voice-transcript-send-btn").onclick = App.sendTranscript;
    $("voice-transcript-retry-btn").onclick = App.retryTranscript;
    each(".agent-category", function (node) {
      each(".agent-category", function (n) { n.classList.remove("active"); });
      node.classList.add("active");
    });
    $("create-agent-btn").onclick = function () { App.openAgentEditor(null); };
    $("agent-save-btn").onclick = App.saveAgent;
    $("router-back-btn").onclick = App.closePage;
    $("agent-picker").onclick = function (event) {
      if (event.target === $("agent-picker")) $("agent-picker").classList.add("hidden");
    };
    $("router-send-btn").onclick = function () { App.sendFromRouter($("router-input").value); };
    App.bindRouterMic($("router-mic-btn"));
    $("agent-delete-btn").onclick = App.deleteAgent;
    $("agent-draft-btn").onclick = App.draftAgent;
    App.bindFab($("ui-command-fab"));
    $("assistant-menu-item").onclick = App.openCommandSheet;
    $("command-cancel-btn").onclick = App.closeCommandSheet;
    $("command-run-btn").onclick = function () { App.runUiCommand($("command-input").value); };
    App.bindCommandMic($("command-mic-btn"));
    each(".create-entry", function (node) {
      if (node.id === "note-create-entry" || node.id === "record-create-entry" || node.id === "voice-create-entry") return;
      placeholder(node.textContent + App.t(" 未开放"));
    });
    $("note-create-entry").onclick = App.newNoteSession;
    $("record-create-entry").onclick = App.newRecordSession;
    each(".cloud-subtab", function (node) { App.switchCloudSub(node.dataset.sub); });
    $("cloud-up-btn").onclick = function () {
      var parts = state.cloudPath.split("/").filter(function (p) { return p; });
      parts.pop();
      App.loadCloudPath(parts.join("/"));
    };
    $("cloud-content-close").onclick = function () { $("cloud-content-wrap").classList.add("hidden"); };
    $("cloud-import-btn").onclick = function () { $("file-import-input").click(); };
    $("dedicated-pick-btn").onclick = App.pickStorageDir;
    $("dedicated-reset-btn").onclick = App.resetDedicated;
    $("dedicated-up-btn").onclick = function () { App.goUp("dedicated"); };
    $("dedicated-content-close").onclick = function () { $("dedicated-content-wrap").classList.add("hidden"); };
    $("device-add-btn").onclick = App.openDevicePicker;
    $("device-unlock-btn").onclick = App.openManageStorage;
    $("device-up-btn").onclick = function () { App.goUp("device"); };
    $("device-content-close").onclick = function () { $("device-content-wrap").classList.add("hidden"); };
    $("device-picker-up-btn").onclick = function () {
      var parts = state.devicePickerPath.split("/").filter(function (p) { return p; });
      parts.pop();
      App.loadDevicePicker(parts.join("/"));
    };
    $("device-picker-select-btn").onclick = App.selectDevicePicker;
    $("device-picker-cancel-btn").onclick = function () { $("device-picker").classList.add("hidden"); };

    $("chat-title").onclick = function (event) {
      event.stopPropagation();
      if (!state.sessionId && !state.busy) { App.openAgentPicker(); return; }
      state.actionTargetId = state.sessionId;
      state.actionTargetTitle = state.sessionTitle || App.t("这个会话");
      $("session-menu").classList.toggle("hidden");
    };
    each(".session-menu-item", function (node) {
      App.handleSessionAction(node);
    });
    $("confirm-cancel-btn").onclick = function () { $("confirm-modal").classList.add("hidden"); };
    $("rename-cancel-btn").onclick = function () { $("rename-modal").classList.add("hidden"); };
    $("rename-ok-btn").onclick = App.submitRename;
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
      if (!event.target.closest(".notes-item")) App.closeRevealedNotes();
      if (!event.target.closest(".records-item")) App.closeRevealedRecords();
      if (!event.target.closest(".voice-item")) App.closeRevealedVoices();
      if (!event.target.closest(".conversation-wrap")) App.closeRevealedConversations();
    });
    $("speak-toggle").onclick = function () { App.openDataPage(this.dataset.target); };
    $("chat-more-btn").onclick = function () { App.openPanel("more-menu"); };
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
    $("smart-search-toggle").onclick = App.toggleSearch;
    $("search-chip-clear").onclick = App.toggleSearch;
    each(".suggestion-chip", function (node) {
      $("input-textarea").value = node.textContent;
      App.updateComposerFromInput();
      App.send();
    });
    $("workstation-btn").onclick = function (event) {
      event.stopPropagation();
      $("workstation-menu").classList.toggle("hidden");
    };
    each(".workstation-option", function (node) {
      each(".workstation-option", function (n) { n.classList.remove("active"); });
      node.classList.add("active");
      $("workstation-menu").classList.add("hidden");
      placeholder(App.t("工作站已切换至") + node.textContent);
    });
    $("project-btn").onclick = function () { $("project-sheet").classList.remove("hidden"); };
    $("project-sheet-close").onclick = function () { $("project-sheet").classList.add("hidden"); };
    $("project-sheet").onclick = function (event) {
      if (event.target === $("project-sheet")) $("project-sheet").classList.add("hidden");
    };
    $("create-project-btn").onclick = function () { placeholder(App.t("创建新项目未开放")); };

    $("input-textarea").oninput = App.updateComposerFromInput;
    App.bindVoiceLongPress($("input-textarea"));
    $("plus-btn").onclick = function () { App.openPanel("attachment-menu"); };
    each(".attachment-item", function (node) { App.handleAttachment(node.dataset.kind); });
    $("send-btn").onclick = function () {
      if (App.onChatPage() && state.busy) App.stop();
      else if (App.onChatPage()) App.send();
      else App.sendFromSidePage();
    };
    $("usage-close-btn").onclick = function () { $("usage-modal").classList.add("hidden"); };
    $("usage-modal").onclick = function (event) {
      if (event.target === $("usage-modal")) $("usage-modal").classList.add("hidden");
    };

    each(".settings-row", function (node) { App.openSettingsItem(node.dataset.item); });
    $("back-btn").onclick = App.backFromSettingsItem;
    $("more-btn").onclick = function () { $("danger-menu").classList.toggle("hidden"); };
    each(".danger-action", function () { placeholder(App.t("风险操作未开放")); $("danger-menu").classList.add("hidden"); });

    $("call-back-btn").onclick = App.closePage;
    $("agent-back-btn").onclick = App.closePage;
    $("video-toggle").onclick = function () { placeholder(App.t("视频通话未开放")); };
    $("mic-toggle").onclick = function () { placeholder(App.t("麦克风已切换")); };
    $("end-call-btn").onclick = App.closePage;

    $("save-config-btn").onclick = App.saveConfig;
    $("provider-type-select").onchange = App.fillProviderJson;
    $("serving-enabled").onchange = App.toggleServing;
    $("file-read-btn").onclick = App.readFile;
    $("file-import-input").onchange = App.importFileFromInput;
    $("overlay").onclick = function (event) {
      if (event.target === $("overlay")) App.closeOverlay();
    };
    $("perm-allow-btn").onclick = function () { answerPermission(true); };
    $("perm-deny-btn").onclick = function () { answerPermission(false); };
    $("mermaid-back-btn").onclick = App.closeMermaidViewer;
    $("mermaid-copy-btn").onclick = function () { App.copyText(state.mermaidSource); };
    $("mermaid-source-btn").onclick = App.toggleMermaidViewerSource;
    $("mermaid-rotate-btn").onclick = App.rotateMermaidViewer;
    document.addEventListener("visibilitychange", function () {
      if (!document.hidden && state.tab === "cloud" && state.cloudSub === "device") App.refreshDevice();
    });
  }

  function init() {
    bindEvents();
    App.resetSessionToggles();
    App.bindMermaidTouch();
    App.bindNavigationGesture();
    App.renderMessages();
    App.renderAttachmentTags();
    App.autoResizeInput();
    if (window.requestAnimationFrame) {
      window.requestAnimationFrame(function () { App.autoResizeInput(); });
    }
    if (window.addEventListener) {
      window.addEventListener("load", function () { App.autoResizeInput(); });
    }
    try { App.themeSetting = localStorage.getItem("theme") || "system"; }
    catch (e) { App.themeSetting = "system"; }
    applyTheme(App.themeSetting);
    if (window.matchMedia) {
      var media = window.matchMedia("(prefers-color-scheme: dark)");
      var onSystemThemeChange = function () {
        if (App.themeSetting === "system") applyTheme("system");
      };
      if (media.addEventListener) media.addEventListener("change", onSystemThemeChange);
      else if (media.addListener) media.addListener(onSystemThemeChange);
    }
    if (window.__AGENT_CONFIG__ && window.__AGENT_CONFIG__.baseUrl && window.__AGENT_CONFIG__.token) {
      App.config = {
        mode: "http",
        baseUrl: window.__AGENT_CONFIG__.baseUrl,
        token: window.__AGENT_CONFIG__.token,
      };
      App.transport = createHttpTransport(App.config.baseUrl, App.config.token);
      $("serving-row").classList.add("hidden");
    } else if (window.Agent) {
      App.transport = createBridgeTransport();
    } else {
      setStatus(App.t("运行时不可用"), false);
      return;
    }
    App.restoreUI();
    App.loadAgents();
    App.loadUiAssistant();
    call("session.list")
      .then(function () { setStatus(App.t("就绪"), true); })
      .catch(function () { setStatus(App.t("等待服务…"), false); });
    App.loadSessions();
  }

  init();
})(window.App = window.App || {});
