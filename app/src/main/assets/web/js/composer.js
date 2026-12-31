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

  // On the settings page and the user guide the composer asks the app manager.
  function onSettingsPage() {
    return state.page === "settings" || (state.page === "settings-item" && state.currentItem === "guide");
  }

  function syncComposer() {
    // The settings composer talks to this phone's app manager: not while on a computer.
    var show = onChatPage() || (onSettingsPage() && !App.isRemote()) || (!state.page && COMPOSER_TABS.indexOf(state.tab) >= 0);
    $("composer").classList.toggle("hidden", !show);
    $("composer").classList.toggle("side", !onChatPage());
    $("composer").classList.toggle("no-tools", onSettingsPage());
    $("input-textarea").placeholder = onSettingsPage()
      ? App.t("问问应用管家…")
      : App.t("说点什么");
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
    if (onSettingsPage()) return "manager";
    return onChatPage() ? state.agentKind : state.sideAgent;
  }

  // Start the new chat a side-page message asked for, then send it there.
  function sendFromSidePage() {
    var text = $("input-textarea").value.trim();
    if (!text) return;
    if (state.busy) { placeholder(App.t("当前对话还在进行，请稍后")); return; }
    var kind = composerAgent();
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

  function bindComposerKeyboard() {
    if (window.addEventListener) window.addEventListener("resize", checkKeyboard);
    if (window.visualViewport && window.visualViewport.addEventListener) {
      window.visualViewport.addEventListener("resize", checkKeyboard);
    }
    checkKeyboard();
  }

  function syncComposerStrip() {
    var folder = composerFolder();
    var shownDevice = App.pendingDeviceOr(state.sessionDevice || App.runtime.current || "");
    var shown = App.deviceOf(shownDevice);
    var remote = !shown.local;
    var boundPath = onChatPage() ? (state.activeWorkspacePath || state.pendingWorkspacePath) : "";
    var label = "";
    var showAgent = !onSettingsPage();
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
    var codebuddyRuntime = remote && App.isCodebuddyDevice && App.isCodebuddyDevice(shownDevice);
    workspaceBtn.classList.toggle("hidden", !remote || codebuddyRuntime);
    if (remote && !codebuddyRuntime) {
      $("strip-workspace-label").textContent =
        App.remoteWorkspaceName(App.remoteWorkspaceId()) || App.t("电脑上还没有工作区");
      workspaceBtn.disabled = !!state.sessionId;
    }

    var deviceChip = $("strip-device-chip");
    deviceChip.classList.toggle("hidden", onSettingsPage());
    var banner = $("runtime-banner");
    var offline = !!banner && !banner.classList.contains("hidden");
    deviceChip.classList.toggle("offline", offline);
    deviceChip.querySelector("use").setAttribute("href", shown.codebuddy ? "#i-cloud" : remote ? "#i-desktop" : "#i-phone");
    $("strip-device-label").textContent = (shown.codebuddy ? "CodeBuddy" : remote ? App.t("远程") : App.t("本机")) +
      (offline ? " " + App.t("未连接") : "");

    var collapsed = !!state.composerStripCollapsed;
    var hasItems = !onSettingsPage() || !folderStatus.classList.contains("hidden") ||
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
    var show = !onSettingsPage() && !!(App.hasPendingDevice() || state.pendingAgentSwitch);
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
    if (!composerIsNew() || composerFolder() || onSettingsPage() || (onChatPage() && state.pendingWorkspacePath)) return null;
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
