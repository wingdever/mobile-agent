// Multi-UI sync for remote sessions: list changes are subscribed only while
// that device's session list is visible; the open session is subscribed only
// while it is open. Both streams reconnect with bounded backoff.
(function () {
  var LIST_DWELL_MS = 1000;
  var browseDevice = "";
  var runtimeDevice = "";
  var listCall = null;
  var sessionCall = null;
  var sessionId = null;
  var chatTimer = null;
  var listDwell = null;
  var listRetry = null;
  var sessionRetry = null;
  var listAttempt = 0;
  var sessionAttempt = 0;
  var refreshing = false;

  var LIVE_TYPES = {
    message: true, token: true, reasoning: true, "step-start": true,
    "step-done": true, "turn-end": true, tool_call: true, tool_result: true,
    "tool_calls": true, stats: true, "system-prompt": true
  };

  function cancel(call) {
    if (call && call.callId && window.Agent.remoteCancel) window.Agent.remoteCancel(call.callId);
  }

  function clearTimer(timer) {
    if (timer) clearTimeout(timer);
    return null;
  }

  function isViewingList() {
    var pane = document.getElementById("sidebar-agents");
    return !!(App.state.sidebarOpen && pane && !pane.classList.contains("hidden"));
  }

  function listChanged(session) {
    if (!session || session.id == null) return false;
    var old = null;
    (App.sessionListRows || []).forEach(function (row) {
      if (String(row.id) === String(session.id)) old = row;
    });
    if (session.deleted_at != null) return !!old;
    if (!old) return true;
    return String(old.updated_at) !== String(session.updated_at)
      || String(old.name) !== String(session.name)
      || String(old.workspace_id) !== String(session.workspace_id)
      || String(old.deleted_at || "") !== String(session.deleted_at || "");
  }

  function scheduleChatRefresh(immediate) {
    var target = App.state.sessionId;
    if (target == null || !App.runtime.current || !App.openSessionById) return;
    if (chatTimer) return;
    chatTimer = setTimeout(function () {
      chatTimer = null;
      if (refreshing) return;
      refreshing = true;
      sessionAttempt = 0;
      App.openSessionById(target).catch(function () {}).then(function () { refreshing = false; });
    }, immediate ? 0 : 250);
  }

  function onEvent(evt) {
    if (!evt || !evt.type) return;
    listAttempt = 0;
    sessionAttempt = 0;
    if (evt.type === "session.upsert") {
      if (isViewingList() && listChanged(evt.session) && App.applySessionUpsert) {
        App.applySessionUpsert(evt.session);
      }
      return;
    }
    if (evt.type === "approval-resolved") {
      if (App.resolvePermissionCard) App.resolvePermissionCard(evt.id);
      return;
    }
    if (evt.type === "sync-snapshot") { scheduleChatRefresh(true); return; }
    if (LIVE_TYPES[evt.type]) scheduleChatRefresh(false);
  }

  function connectList() {
    var device = browseDevice;
    var call = App.callOnDevice("session.subscribe", {}, device, onEvent);
    listCall = call;
    if (App.loadSessions) App.loadSessions().catch(function () {}); // baseline after subscribe
    setTimeout(function () { if (listCall === call) listAttempt = 0; }, 5000);
    call.catch(function () {}).then(function () {
      if (listCall !== call || browseDevice !== device || !isViewingList()) return;
      listCall = null;
      listRetry = clearTimer(listRetry);
      var delay = Math.min(8000, 500 * Math.pow(2, listAttempt++));
      listRetry = setTimeout(function () {
        listRetry = null;
        if (browseDevice === device && isViewingList()) connectList();
      }, delay);
    });
  }

  function connectSession(id, device) {
    var call = App.callOnDevice("session.subscribe", { session_id: id }, device, onEvent);
    sessionCall = call;
    setTimeout(function () { if (sessionCall === call) sessionAttempt = 0; }, 5000);
    call.catch(function () {}).then(function () {
      if (sessionCall !== call || runtimeDevice !== device || String(sessionId) !== String(id)) return;
      sessionCall = null;
      sessionRetry = clearTimer(sessionRetry);
      var delay = Math.min(8000, 500 * Math.pow(2, sessionAttempt++));
      sessionRetry = setTimeout(function () {
        sessionRetry = null;
        if (runtimeDevice === device && String(sessionId) === String(id)) connectSession(id, device);
      }, delay);
    });
  }

  function updateListSubscription() {
    if (browseDevice && isViewingList()) {
      if (!listCall && !listRetry && !listDwell) {
        listDwell = setTimeout(function () {
          listDwell = null;
          if (browseDevice && isViewingList() && !listCall && !listRetry) {
            listAttempt = 0;
            connectList();
          }
        }, LIST_DWELL_MS);
      }
    } else {
      listDwell = clearTimer(listDwell);
      cancel(listCall);
      listCall = null;
      listRetry = clearTimer(listRetry);
      listAttempt = 0;
    }
  }

  function startSessionSubscription(id, device) {
    cancel(sessionCall);
    sessionCall = null;
    sessionRetry = clearTimer(sessionRetry);
    sessionAttempt = 0;
    sessionId = id;
    if (!device || id == null) return;
    connectSession(id, device);
  }

  App.remoteSync = {
    setBrowseDevice: function (fingerprint) {
      browseDevice = fingerprint || "";
      updateListSubscription();
    },
    setDevice: function (fingerprint) {
      runtimeDevice = fingerprint || "";
      startSessionSubscription(App.state.sessionId, runtimeDevice);
    },
    setSession: function (id) {
      if (String(sessionId) === String(id)) return;
      startSessionSubscription(id, runtimeDevice);
    },
    updateListSubscription: updateListSubscription,
    refresh: function () {
      if (App.loadSessions) App.loadSessions().catch(function () {});
      if (runtimeDevice && App.state.sessionId != null && App.openSessionById) {
        App.openSessionById(App.state.sessionId).catch(function () {});
      }
      updateListSubscription();
    }
  };
})();
