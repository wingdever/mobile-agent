// Sending a turn and handling its stream; stop and regenerate.
// Part of the H5 app: scripts load in order and share window.App (see index.html).
(function (App) {
  "use strict";
  // From core.js (loaded first).
  var $ = App.$, call = App.call, cleanText = App.cleanText, deltaText = App.deltaText,
    showError = App.showError, state = App.state;

  function regenerate() {
    var lastUser = null, at = -1;
    for (var i = state.messages.length - 1; i >= 0; i--) {
      if (state.messages[i].role === "user") { lastUser = state.messages[i]; at = i; break; }
    }
    if (!lastUser || !state.sessionId || lastUser.id == null) return;
    // Discard the old tail, branch from the reused user message, then resume
    // generation on that tail without sending the user input again.
    state.resumeTail = true;
    call("session.discard", { session_id: state.sessionId }).then(function () {
      return call("session.branch", { session_id: state.sessionId, from_message_id: lastUser.id });
    }).then(function (row) {
      state.pendingAgentSwitch = "";
      state.sessionId = Number(row.id);
      state.messages = state.messages.slice(0, at + 1);
      send();
    }).catch(function (error) {
      state.resumeTail = false;
      showError(error);
    });
  }

  function send() {
    if (!App.onChatPage()) { App.sendFromSidePage(); return; }
    if (state.busy) return;
    // A pending device (and/or agent) in an open session applies on the next
    // send: keep the draft, start a fresh chat on the target device and check
    // the agent against that device's catalog before dispatching.
    if (App.hasPendingDevice()) {
      var targetDevice = state.pendingDeviceSwitch;
      var switchedAgent = state.pendingAgentSwitch;
      var draft = $("input-textarea").value;
      state.pendingDeviceSwitch = null;
      state.pendingAgentSwitch = "";
      App.activateDevice(targetDevice).then(function () {
        state.sessionDevice = targetDevice;
        App.newSession();
        var wanted = switchedAgent || App.deviceAgentOf(targetDevice);
        var cbDefault = App.isCodebuddyDevice && App.isCodebuddyDevice(targetDevice) && state.agents[0]
          ? (state.agents[0].id === "main" ? "chat" : state.agents[0].id) : "chat";
        state.agentKind = App.agentAvailable(wanted) ? wanted : (targetDevice ? cbDefault : "auto");
        state.sessionAgent = state.agentKind;
        App.rememberDeviceAgent(targetDevice, state.agentKind);
        $("input-textarea").value = draft;
        App.updateComposerFromInput();
        App.syncDataPageButton();
        App.syncAgentChip();
        send();
      }).catch(App.showError);
      return;
    }
    // Switching the agent in an open session applies on the next send: start a
    // fresh chat so this message goes through the new agent's path (session,
    // UI command or auto routing) instead of the old session.
    if (state.pendingAgentSwitch) {
      var switched = state.pendingAgentSwitch;
      var draft = $("input-textarea").value;
      state.pendingAgentSwitch = "";
      App.newSession();
      state.agentKind = switched;
      $("input-textarea").value = draft;
      App.updateComposerFromInput();
      App.syncDataPageButton();
      App.syncAgentChip();
    }
    var text = state.resumeTail ? "" : $("input-textarea").value.trim();
    if (!state.sessionId && !state.messages.length) {
      var mention = /^@(\S+)\s+([\s\S]+)$/.exec(text);
      var target = mention && App.findAgent(mention[1]);
      if (target) {
        App.setNewChatAgent(App.agentKindOf(target));
        text = mention[2].trim();
      }
    }
    if (!state.resumeTail && (!text || /^@\S*$/.test(text) && App.currentMention() != null)) return;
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
    state.currentTurn = userCount + (state.resumeTail ? 0 : 1);
    if (!state.resumeTail) state.messages.push({ role: "user", content: text });
    var assistant = { role: "assistant", step: 0, content: "", thought: "", toolCalls: [] };
    state.messages.push(assistant);
    function freshAssistant(seq) {
      assistant = { role: "assistant", step: seq || 0, content: "", thought: "", toolCalls: [] };
      state.messages.push(assistant);
      return assistant;
    }
    function ensureTextSegment() {
      if (assistant.toolCalls.length > 0) freshAssistant(0);
      return assistant;
    }
    function findTurnToolCall(id) {
      for (var mi = state.messages.length - 1; mi >= 0; mi--) {
        var m = state.messages[mi];
        if (m.role === "user") break;
        if (m.role === "assistant" && m.toolCalls) {
          var found = App.findToolCall(m, id);
          if (found) return found;
        }
      }
      return null;
    }
    state.currentStepSeq = 0;
    state.scrollToBottom = true;
    App.renderMessages();
    App.syncAgentChip();
    App.renderMentionList();
    App.syncNavActive();

    if (!state.sessionId && state.pendingWorkspacePath && state.agentKind !== "workspace") {
      state.agentKind = "workspace";
    }
    // chat.send takes agent's parameters; this app's own (search, uiCommands)
    // only go where the runtime lists them (control.catalog).
    var params = state.resumeTail ? {} : { messages: [{ role: "user", content: text }] };
    var pageContext = "";
    if (!state.sessionId && state.pendingPageContext) {
      pageContext = state.pendingPageContext;
      state.pendingPageContext = "";
    }
    if (pageContext) params.pageContext = pageContext;
    var folder = "";
    if (state.sessionId) params.sessionId = state.sessionId;
    else if (state.pendingWorkspacePath) {
      folder = state.pendingWorkspacePath; // bound by session.create below
      state.activeWorkspacePath = folder;
    }
    if (state.model) params.model = state.model;
    if (state.agentKind !== "chat") params.agentId = state.agentKind;
    // A new auto chat may turn out to be a UI command ("打开文件页"): see uiCommand below.
    if (!state.sessionId && state.agentKind === "auto" && App.accepts("chat.send", "uiCommands")) params.uiCommands = true;
    var uiCommandText = "";
    if (!state.deepThink) params.effort = "none";
    if (state.search && App.accepts("chat.send", "search")) params.search = true;

    var callId = App.makeId();
    state.turnCallId = callId;
    // A new chat with a known agent is created first (agent's session.create),
    // so its id is known before anything streams. An auto chat gets its id
    // from the routed event instead.
    var created = Promise.resolve();
    if (!state.sessionId && state.agentKind !== "auto") {
      var payload = { name: text.slice(0, 40), profile_id: state.agentKind === "chat" ? "main" : state.agentKind };
      if (folder) payload.workspace_path = folder;
      // A computer's agent keeps every session in a workspace (remote.js picks it).
      // CodeBuddy is remote too, but its instances carry their own workspace.
      var cbRuntime = App.isCodebuddyDevice && (App.isCodebuddyDevice(state.sessionDevice || "") || App.isCodebuddyDevice(App.runtime.current || ""));
      var computerRuntime = App.isRemote() && !cbRuntime;
      if (computerRuntime) payload.workspace_id = App.remoteWorkspaceId();
      created = (computerRuntime && !payload.workspace_id
        ? Promise.reject(new Error(App.t("请先选择电脑上的工作区")))
        : call("session.create", { payload: payload })).then(function (row) {
        state.sessionId = Number(row.id);
        state.sessionTitle = row.name || text.slice(0, 40);
        App.syncChatTitle();
        params.sessionId = state.sessionId;
        // agent reads the profile from each chat.send; this phone keeps it on the session.
        if (!computerRuntime) delete params.agentId;
        App.noteScreen();
      });
    }
    created.then(function () {
      App.rememberDeviceAgent(state.sessionDevice || App.runtime.current, state.agentKind);
      return call("chat.send", params, function (event) {
      // After a stop the rest of the stream is ignored, except where the chat now lives.
      if (state.stopped && event.type !== "routed") return;
      if (event.type === "routed") {
        if (event.agentId === "operator") return;
        if (event.sessionId != null) { state.sessionId = Number(event.sessionId); App.noteScreen(); }
        if (state.routerPending) {
          state.routerPending = false;
          $("router-status").classList.add("hidden");
          App.openPage("chat");
        }
        state.agentKind = event.agentId === "main" ? "chat" : event.agentId;
        App.rememberDeviceAgent(state.sessionDevice || App.runtime.current, state.agentKind);
        if (event.agentId !== "main") {
          state.agentNames[event.agentId] = App.t(event.name) || event.agentId;
          App.rememberAgentName(state.sessionDevice || App.runtime.current, event.agentId, state.agentNames[event.agentId]);
        }
        state.sessionTitle = text.slice(0, 40);
        App.syncChatTitle();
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
        if (seq > 0) freshAssistant(seq);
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
        var thinkSeg = ensureTextSegment();
        if (!thinkSeg.thinkStart) thinkSeg.thinkStart = Date.now();
        if (!state.phase || state.phase.kind !== "think") { App.setPhase("think"); App.scheduleRender(); }
        thinkSeg.thought += deltaText(event.delta);
        App.scheduleRender();
        return;
      }
      if (event.type === "system-prompt") {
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
      if (event.type === "tool_call") {
        // A call starts running. mobile-agent announced it in tool_calls
        // already; agent sends only this event, so add it when missing.
        var tc = findTurnToolCall(event.id);
        if (!tc) {
          // A tool call starts a new segment when the current one is closed
          // by an earlier tool call: each segment = text + following tools.
          if (assistant.toolCalls.length > 0) freshAssistant(0);
          var args = typeof event.arguments === "string" ? event.arguments : JSON.stringify(event.arguments || {});
          tc = { id: event.id, name: event.name, arguments: args, result: "", state: "wait" };
          assistant.toolCalls.push(tc);
          endThinking(assistant);
        }
        if (event.name) tc.name = event.name;
        if (event.arguments) tc.arguments = event.arguments;
        if (event.inputAvailable) {
          tc.inputAvailable = true;
          tc.inputSeq = event.seq;
          tc.sessionId = event.sessionId || tc.sessionId;
        }
        if (event.resultAvailable) {
          tc.resultAvailable = true;
          tc.resultSeq = event.seq;
          tc.sessionId = event.sessionId || tc.sessionId;
        }
        tc.state = "on";
        App.setPhase("tool", tc && tc.name);
        App.scheduleRender();
        return;
      }
      if (event.type === "tool_result") {
        var tc2 = findTurnToolCall(event.id);
        if (tc2) {
          tc2.state = "over";
          if (event.content != null) tc2.result = event.content;
          if (event.resultAvailable) {
            tc2.resultAvailable = true;
            tc2.resultSeq = event.seq;
            tc2.sessionId = event.sessionId || tc2.sessionId;
          }
        }
        App.setPhase("wait");
        App.scheduleRender();
        return;
      }
      var textSeg = ensureTextSegment();
      endThinking(textSeg);
      if (!state.phase || state.phase.kind !== "write") App.setPhase("write");
      textSeg.content += deltaText(event.delta);
      App.scheduleRender();
    }, callId); }).then(function (result) {
      if (result && result.last_user_message_id != null) {
        for (var u = state.messages.length - 1; u >= 0; u--) {
          if (state.messages[u].role === "user") { state.messages[u].id = result.last_user_message_id; break; }
        }
      }
      if (result && result.tail_message_id != null) {
        var tail = state.messages[state.messages.length - 1];
        if (tail && tail.role === "assistant") tail.id = result.tail_message_id;
      }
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
      if (result && result.error) {
        var prefix = assistant.content ? assistant.content + "\n\n" : "";
        assistant.content = prefix + App.t("[调用失败] ") + result.error;
        App.flushRender();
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
      return null;
    }).then(function () {
      // The app manager may have changed settings or agents: pick them up.
      if (state.agentKind === "manager") {
        App.appSettingsReady = null;
        App.loadAppSettings();
        App.loadAgents();
      }
      return App.loadSessions();
    }).catch(function (error) {
      // A computer's turn stops by closing the connection: keep what arrived.
      if (error.code === "cancelled" && state.stopped) { App.flushRender(); return; }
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
      state.resumeTail = false;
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
    if (state.turnCallId) App.stopCall(state.turnCallId).catch(showError);
  }

  // Live estimate until the server's stats event replaces it.
  function endThinking(assistant) {
    if (assistant.thinkStart && assistant.thinkMs == null) assistant.thinkMs = Date.now() - assistant.thinkStart;
  }

  App.regenerate = regenerate;
  App.send = send;
  App.stop = stop;
})(window.App = window.App || {});
