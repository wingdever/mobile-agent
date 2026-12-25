// The UI assistant: command sheet and recording; also loads the app settings.
// Part of the H5 app: scripts load in order and share window.App (see index.html).
(function (App) {
  "use strict";
  // From core.js (loaded first).
  var $ = App.$, call = App.call, nativeCall = App.nativeCall, placeholder = App.placeholder,
    showError = App.showError, state = App.state;

  /* ---------- 语音操控（界面助手） ---------- */

  var commandStatusTimer = null;
  // Kotlin owns the values (config.get); this only covers the first paint.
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

  // The sheet closes first so the assistant sees (and acts on) the real screen.
  function runUiCommand(text) {
    text = (text || "").trim();
    if (!text || state.commandRunning) return;
    closeCommandSheet();
    state.commandRunning = true;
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
    });
  }

  // The sheet's hold-to-talk: one recording at a time, transcribed once
  // (nothing is kept), then run.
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
      nativeCall("startRecording")().then(function () {
        if (onStarted) onStarted();
      }).catch(function (err) {
        self.active = false;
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

  // Loaded once at boot; anything that shows the values waits for it.
  App.appSettingsReady = null;

  function loadAppSettings() {
    if (App.appSettingsReady) return App.appSettingsReady;
    App.appSettingsReady = call("config.get").then(function (config) {
      if (config && config.chat) applyChatSettings(config.chat);
      // The backend keeps the language too (layer 2 and device-link read it);
      // if it differs from this page's, follow it.
      if (config && config.ui && config.ui.language && config.ui.language !== App.lang()) App.setLanguage(config.ui.language);
    }).catch(function () {});
    return App.appSettingsReady;
  }

  // An untouched new chat follows the setting as soon as it is known or changed.
  function applyChatSettings(chat) {
    App.chatSettings = chat;
    var untouched = !state.sessionId && !state.busy && state.messages.length === 0 &&
      (state.agentKind === "auto" || state.agentKind === "chat");
    var device = state.sessionDevice || App.runtime.current || "";
    if (!untouched || App.hasRememberedDeviceAgent(device)) return;
    state.agentKind = App.deviceAgentOf(device);
    $("chat-title").textContent = App.agentTitle(state.agentKind) || "Mobile Agent";
    App.syncAgentChip();
  }

  App.applyChatSettings = applyChatSettings;
  App.bindCommandMic = bindCommandMic;
  App.closeCommandSheet = closeCommandSheet;
  App.commandRecorder = commandRecorder;
  App.loadAppSettings = loadAppSettings;
  App.openCommandSheet = openCommandSheet;
  App.runUiCommand = runUiCommand;
})(window.App = window.App || {});
