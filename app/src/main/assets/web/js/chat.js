// Sending a turn and handling its stream; stop and regenerate.
// Part of the H5 app: scripts load in order and share window.App (see index.html).
(function (App) {
  "use strict";
  // From core.js (loaded first).
  var $ = App.$, call = App.call, cleanText = App.cleanText, deltaText = App.deltaText,
    setStatus = App.setStatus, showError = App.showError, state = App.state;

  function regenerate() {
    var lastUser = null;
    for (var i = state.messages.length - 1; i >= 0; i--) {
      if (state.messages[i].role === "user") { lastUser = state.messages[i]; break; }
    }
    if (!lastUser) return;
    $("input-textarea").value = lastUser.content;
    App.updateComposerFromInput();
    send();
  }

  function send() {
    if (!App.onChatPage()) { App.sendFromSidePage(); return; }
    if (state.busy) return;
    var text = $("input-textarea").value.trim();
    if (!state.sessionId && !state.messages.length) {
      var mention = /^@(\S+)\s+([\s\S]+)$/.exec(text);
      var target = mention && App.findAgent(mention[1]);
      if (target) {
        App.setNewChatAgent(App.agentKindOf(target));
        text = mention[2].trim();
      }
    }
    if (!text || /^@\S*$/.test(text) && App.currentMention() != null) return;
    if (!state.sessionId && !state.messages.length && state.agentKind === "operator") {
      // Not a conversation: run it on the screen, then leave a fresh composer.
      $("input-textarea").value = "";
      App.updateComposerFromInput();
      App.setNewChatAgent("auto");
      App.runUiCommand(text);
      return;
    }
    state.busy = true;
    state.stopped = false;
    state.turnStart = Date.now();
    App.setPhase("wait");
    App.startTicker();
    App.syncSendButton();
    $("input-textarea").value = "";
    App.setComposerMode("normal");
    App.autoResizeInput();
    App.renderAttachmentTags();
    App.persistUI();

    // 一个新 turn 以 user 消息开始：轮号 = 已有 user 消息数 + 1。
    var userCount = 0;
    state.messages.forEach(function (m) { if (m.role === "user") userCount++; });
    state.currentTurn = userCount + 1;
    state.messages.push({ role: "user", content: text });
    var assistant = { role: "assistant", step: 0, content: "", thought: "", toolCalls: [] };
    state.messages.push(assistant);
    state.currentStepSeq = 0;
    App.renderMessages();
    App.syncAgentChip();
    App.renderMentionList();
    App.syncNavActive();

    if (!state.sessionId && state.pendingWorkspacePath && state.agentKind !== "workspace") {
      state.agentKind = "workspace";
      $("chat-title").textContent = App.agentTitle("workspace");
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

    var callId = App.makeId();
    state.turnCallId = callId;
    call("chat.send", params, function (event) {
      // After a stop the rest of the stream is ignored, except where the chat now lives.
      if (state.stopped && event.type !== "routed") return;
      if (event.type === "routed") {
        if (event.agentId === "operator") return;
        if (event.sessionId != null) state.sessionId = Number(event.sessionId);
        if (state.routerPending) {
          state.routerPending = false;
          $("router-status").classList.add("hidden");
          App.openPage("chat");
        }
        state.agentKind = event.agentId === "main" ? "chat" : event.agentId;
        if (event.agentId !== "main") state.agentNames[event.agentId] = App.t(event.name) || event.agentId;
        $("chat-title").textContent = App.agentTitle(state.agentKind) || "Mobile Agent";
        var note = App.routeNote(event);
        state.messages.splice(state.messages.length - 2, 0, { role: "route", content: note });
        App.syncDataPageButton();
        App.persistUI();
        App.scheduleRender();
        return;
      }
      if (event.type === "step-start") {
        var seq = Number(event.seq) || 0;
        state.currentStepSeq = seq;
        if (seq > 0) {
          assistant = { role: "assistant", step: seq, content: "", thought: "", toolCalls: [] };
          state.messages.push(assistant);
        }
        App.setPhase("wait");
        App.scheduleRender();
        return;
      }
      if (event.type === "step-done" || event.type === "turn-end") {
        App.scheduleRender();
        return;
      }
      if (event.type === "stats") {
        // The server's numbers for the step that just finished its model call.
        if (event.thinkMs != null) assistant.thinkMs = Number(event.thinkMs);
        if (event.usage) assistant.usage = event.usage;
        App.scheduleRender();
        return;
      }
      if (event.type === "reasoning") {
        if (!assistant.thinkStart) assistant.thinkStart = Date.now();
        if (!state.phase || state.phase.kind !== "think") { App.setPhase("think"); App.scheduleRender(); }
        assistant.thought += deltaText(event.delta);
        App.scheduleRender();
        return;
      }
      if (event.type === "system") {
        if (!state.messages.some(function (m) { return m.role === "system"; })) {
          state.messages.unshift({ role: "system", content: event.content || "" });
        }
        App.scheduleRender();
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
        App.scheduleRender();
        return;
      }
      if (event.type === "tool_start") {
        var tc = App.findToolCall(assistant, event.id);
        if (tc) tc.state = "on";
        App.setPhase("tool", tc && tc.name);
        App.scheduleRender();
        return;
      }
      if (event.type === "tool_end") {
        var tc2 = App.findToolCall(assistant, event.id);
        if (tc2) { tc2.state = "over"; tc2.result = event.content || ""; }
        App.setPhase("wait");
        App.scheduleRender();
        return;
      }
      endThinking(assistant);
      if (!state.phase || state.phase.kind !== "write") App.setPhase("write");
      assistant.content += deltaText(event.delta);
      App.scheduleRender();
    }, callId).then(function (result) {
      if (result && result.uiCommand) {
        // Routed to the UI assistant: no conversation was made. Clear the
        // composer back to fresh and run the text once the send is over.
        uiCommandText = result.text || text;
        state.messages = [];
        state.pendingWorkspacePath = "";
        return null;
      }
      if (result && result.stopped) {
        // Keep what was on screen; the server saved the same partial reply.
        var last = state.messages[state.messages.length - 1];
        if (last && last.role === "assistant") last.stopped = true;
        App.flushRender();
        state.pendingWorkspacePath = "";
        // Stopped before the chat was created: there is no session to find.
        return null;
      }
      if (result && typeof result.content === "string") {
        assistant.content = cleanText(result.content);
        if (state.activeWorkspacePath && /绑定的设备目录已移除|device folder this chat is bound to was removed/.test(result.content)) {
          App.showWorkspaceBadge(App.workspaceNameForPath(state.activeWorkspacePath), true);
        }
      }
      App.flushRender();
      state.pendingWorkspacePath = "";
      if (state.sessionId) return null;
      return call("session.list").then(function (list) {
        var items = (list && list.sessions) || [];
        if (items.length) state.sessionId = items[0].sessionId;
      });
    }).then(function () {
      // The app manager may have changed settings or agents: pick them up.
      if (state.agentKind === "manager") {
        App.uiAssistantReady = null;
        App.loadUiAssistant();
        App.loadAgents();
      }
      return App.loadSessions();
    }).then(function () {
      setStatus(App.t("就绪"), true);
    }).catch(function (error) {
      assistant.content = App.t("[调用失败] ") + error.message;
      App.flushRender();
      showError(error);
    }).finally(function () {
      // Failed before any routing decision: show the error where the reply would be.
      if (state.routerPending) {
        state.routerPending = false;
        $("router-status").classList.add("hidden");
        App.openPage("chat");
      }
      state.busy = false;
      state.stopped = false;
      App.stopTicker();
      App.syncSendButton();
      App.renderMessages();
      if (uiCommandText) {
        App.syncAgentChip();
        App.syncNavActive();
        App.runUiCommand(uiCommandText);
      }
    });
  }

  // Ends the turn on the server too: the model call is aborted and the reply
  // so far is kept (chat.stop). The send then finishes with stopped: true.
  function stop() {
    if (!state.busy || state.stopped) return;
    state.stopped = true;
    App.syncSendButton();
    App.flushRender();
    if (state.turnCallId) call("chat.stop", { callId: state.turnCallId }).catch(showError);
  }

  // Live estimate until the server's stats event replaces it.
  function endThinking(assistant) {
    if (assistant.thinkStart && assistant.thinkMs == null) assistant.thinkMs = Date.now() - assistant.thinkStart;
  }

  App.regenerate = regenerate;
  App.send = send;
  App.stop = stop;
})(window.App = window.App || {});
