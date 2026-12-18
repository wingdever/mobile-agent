// The shared composer: @-mentions, agent chip, side-page sends and voice input.
// Part of the H5 app: scripts load in order and share window.App (see index.html).
(function (App) {
  "use strict";
  // From core.js (loaded first).
  var $ = App.$, call = App.call, nativeCall = App.nativeCall, placeholder = App.placeholder,
    setStatus = App.setStatus, showError = App.showError, state = App.state;

  /* ---------- 新对话：选择智能体 ---------- */

  function openAgentPicker() {
    var list = $("agent-picker-list");
    list.textContent = "";
    App.pickableAgents().forEach(function (agent) {
      var kind = agent.id === "main" ? "chat" : agent.id;
      var button = document.createElement("button");
      button.className = "theme-option" + (state.agentKind === kind ? " active" : "");
      button.dataset.ui = "agent";
      button.dataset.uiKey = agent.id;
      button.innerHTML = '<span></span><svg class="icon small theme-check"><use href="#i-check"/></svg>';
      button.firstChild.textContent = (App.t(agent.name) || agent.id) + (agent.description ? " — " + App.t(agent.description) : "");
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
    syncSearchToggle();
    App.syncSendButton();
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
    if (state.busy) { placeholder(App.t("当前对话还在进行，请稍后")); return; }
    var kind = state.sideAgent;
    var folder = composerFolder();
    state.sideAgent = "auto";
    if (kind === "operator" && !folder) {
      $("input-textarea").value = "";
      updateComposerFromInput();
      App.runUiCommand(text);
      return;
    }
    var started = folder
      ? App.newSessionForWorkspace(folder.path, folder.name || folder.path)
      : Promise.resolve(App.newSession() || true);
    started.then(function (ok) {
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
    row.lastChild.textContent = on ? App.t(" 智能搜索：已开启") : App.t(" 智能搜索");
    $("search-chip").classList.toggle("hidden", !(on && onChatPage()));
  }

  function toggleSearch() {
    App.closeOverlay();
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
  function setNewChatAgent(kind) {
    if (!onChatPage()) {
      state.sideAgent = kind;
      syncAgentChip();
      return;
    }
    state.agentKind = kind;
    $("chat-title").textContent = App.agentTitle(kind) || "Mobile Agent";
    App.syncDataPageButton();
    syncAgentChip();
    App.persistUI();
  }

  function syncAgentChip() {
    var folder = composerFolder();
    var label = "";
    if (folder) {
      label = App.t("在「") + (folder.name || folder.path) + App.t("」中 · ") + App.agentTitle("workspace");
    } else if (composerIsNew() && composerAgent() !== "auto" && !(onChatPage() && state.pendingWorkspacePath)) {
      // A folder chat always goes to the file agent; its badge already says so.
      label = App.t("交给 ") + (App.agentTitle(composerAgent()) || "Mobile Agent");
    }
    $("agent-chip").classList.toggle("hidden", !label);
    // Only a chosen agent can be cleared; the folder follows the page.
    $("agent-chip-clear").classList.toggle("hidden", !!folder);
    $("agent-chip-label").textContent = label;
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
    App.persistUI();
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
    if (!window.Agent || !window.Agent.startRecording) { placeholder(App.t("当前环境不支持录音")); return; }
    if (!hasRecordPermission()) {
      setVoiceStatus(App.t("需要麦克风权限，点输入框开启"));
      if (window.Agent.openAppSettings) nativeCall("openAppSettings")();
      return;
    }
    state.voiceRecording = true;
    $("input-textarea").blur();
    nativeCall("startRecording")().then(function () {
      setVoiceStatus(App.t("录音中… 松开结束"));
    }).catch(function (e) {
      state.voiceRecording = false;
      setVoiceStatus("");
      placeholder(e.message || App.t("录音启动失败"));
    });
  }

  function finishVoiceRecording() {
    if (!state.voiceRecording) return;
    setVoiceStatus(App.t("转写中…"));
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
    App.closeOverlay();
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
  App.bindVoiceLongPress = bindVoiceLongPress;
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
  App.setNewChatAgent = setNewChatAgent;
  App.syncAgentChip = syncAgentChip;
  App.syncComposer = syncComposer;
  App.updateComposerFromInput = updateComposerFromInput;  App.syncSearchToggle = syncSearchToggle;
  App.toggleSearch = toggleSearch;
})(window.App = window.App || {});
