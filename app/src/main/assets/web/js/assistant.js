// The UI assistant: command sheet, recording and the floating button.
// Part of the H5 app: scripts load in order and share window.App (see index.html).
(function (App) {
  "use strict";
  // From core.js (loaded first).
  var $ = App.$, call = App.call, nativeCall = App.nativeCall, placeholder = App.placeholder,
    showError = App.showError, state = App.state;

  /* ---------- 语音操控（界面助手） ---------- */

  var commandStatusTimer = null;
  var FAB_SIZE = 48;
  var FAB_MARGIN = 14;
  var FAB_IDLE_MS = 3000;
  var FAB_DRAG_SLOP = 8;
  // Kotlin owns the values (config.get); these only cover the first paint.
  App.uiAssistant = { fab: false, tap: "sheet", side: "right", y: null };
  App.chatSettings = { newAgent: "auto" };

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
    if (event.name === "ui_view" || event.name === "ui.view") return App.t("查看界面");
    var args = {};
    try { args = JSON.parse(event.arguments || "{}"); } catch (e) {}
    var target = String(args.node_id || "").split("/").pop();
    return (args.action || App.t("操作")) + (target && target !== "screen" ? " · " + target : "");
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
    showCommandStatus(App.t("正在执行：") + text);
    call("ui.command", { text: text }, function (event) {
      if (event.type !== "ui-step") return;
      steps += 1;
      showCommandStatus(App.t("第 ") + steps + App.t(" 步：") + describeUiStep(event));
    }).then(function (result) {
      showCommandStatus((result && result.content) || App.t("已完成"), 4000);
    }).catch(function (error) {
      showCommandStatus(App.t("没能完成：") + error.message, 6000);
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
      if (!window.Agent || !window.Agent.startRecording) { placeholder(App.t("当前环境不支持录音")); return; }
      if (!App.hasRecordPermission()) {
        placeholder(App.t("需要麦克风权限"));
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
        placeholder(err.message || App.t("录音启动失败"));
      });
    },
    finish: function (onText) {
      if (!this.active) return Promise.resolve();
      var self = this;
      self.active = false;
      showCommandStatus(App.t("正在识别…"));
      return nativeCall("stopRecording")().then(function (audio) {
        return call("asr.once", { audioPath: audio.audioPath });
      }).then(function (result) {
        var text = ((result && result.text) || "").trim();
        // Silence often comes back as bare punctuation ("。"): nothing to run.
        if (!/[\p{L}\p{N}]/u.test(text)) { showCommandStatus(App.t("没听清，请再说一次"), 3000); return; }
        if (onText) { onText(text); return; }
        $("command-input").value = text;
        runUiCommand(text);
      }).catch(function (err) {
        showCommandStatus(App.t("没能识别：") + (err.message || App.t("转写失败")), 4000);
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
      node.textContent = App.t("松开结束");
      commandRecorder.start();
    }
    function up() {
      if (!holding) return;
      holding = false;
      node.classList.remove("recording");
      node.textContent = App.t("按住说话");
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
    if (state.commandRunning) { showCommandStatus(App.t("助手正在执行，请稍候"), 2000); return; }
    if (App.uiAssistant.tap !== "listen") { openCommandSheet(); return; }
    if (commandRecorder.active) { commandRecorder.finish(); return; }
    commandRecorder.start(function () { showCommandStatus(App.t("正在听…说完再点一下按钮")); });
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
    fab.classList.toggle("hidden", !App.uiAssistant.fab);
    if (!App.uiAssistant.fab) return;
    var b = fabBounds();
    var top = App.uiAssistant.y == null ? b.maxTop : b.minTop + App.uiAssistant.y * (b.maxTop - b.minTop);
    fab.style.top = Math.round(Math.min(b.maxTop, Math.max(b.minTop, top))) + "px";
    fab.style.left = (App.uiAssistant.side === "left" ? FAB_MARGIN : b.width - FAB_SIZE - FAB_MARGIN) + "px";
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
  App.uiAssistantReady = null;

  function loadUiAssistant() {
    if (App.uiAssistantReady) return App.uiAssistantReady;
    App.uiAssistantReady = call("config.get").then(function (config) {
      if (config && config.uiAssistant) App.uiAssistant = config.uiAssistant;
      if (config && config.chat) applyChatSettings(config.chat);
      // The backend keeps the language too (layer 2 and device-link read it);
      // if it differs from this page's, follow it.
      if (config && config.ui && config.ui.language && config.ui.language !== App.lang()) App.setLanguage(config.ui.language);
      placeFab();
    }).catch(placeFab);
    return App.uiAssistantReady;
  }

  function saveUiAssistant(patch) {
    Object.keys(patch).forEach(function (key) { App.uiAssistant[key] = patch[key]; });
    placeFab();
    return call("config.set", { payload: { uiAssistant: patch } }).then(function (config) {
      if (config && config.uiAssistant) App.uiAssistant = config.uiAssistant;
      placeFab();
    }).catch(showError);
  }

  // An untouched new chat follows the setting as soon as it is known or changed.
  function applyChatSettings(chat) {
    App.chatSettings = chat;
    var untouched = !state.sessionId && !state.busy && state.messages.length === 0 &&
      (state.agentKind === "auto" || state.agentKind === "chat");
    if (!untouched) return;
    state.agentKind = chat.newAgent === "main" ? "chat" : "auto";
    $("chat-title").textContent = App.agentTitle(state.agentKind) || "Mobile Agent";
    App.syncAgentChip();
  }

  App.applyChatSettings = applyChatSettings;
  App.bindCommandMic = bindCommandMic;
  App.bindFab = bindFab;
  App.closeCommandSheet = closeCommandSheet;
  App.commandRecorder = commandRecorder;
  App.loadUiAssistant = loadUiAssistant;
  App.openCommandSheet = openCommandSheet;
  App.runUiCommand = runUiCommand;
  App.saveUiAssistant = saveUiAssistant;
})(window.App = window.App || {});
