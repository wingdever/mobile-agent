// Settings › CodeBuddy: remote codebuddy-service console (status/check-in,
// instances, direct chat with worker sessions, report history). Talks to the
// native CodebuddyClient through the Agent JS bridge; the service token and
// pinned certificate stay in the app, never in this page.
(function (App) {
  "use strict";
  var $ = App.$, makeId = App.makeId, pending = App.pending, showError = App.showError;
  var state = {
    configured: false,
    url: "",
    fingerprint: "",
    status: null,
    checkin: null,
    quota: null,
    instances: [],
    reports: [],
    tab: "chat",
    lastSeq: 0,
    sse: "offline",
    chat: { workspace_id: null, instance: null, sessionId: null, busy: false, messages: [] },
    submitting: false,
    pendingSessionId: null,
    subscribed: false,
  };
  var CODEBUDDY_DEVICE = "__codebuddy__";
  App.codebuddyTargets = [];
  var adapter = { prompt: null, chatIdByNum: {}, numByChatId: {} };
  var backupHistory = null;

  function hasBridge() {
    return !!(window.Agent && window.Agent.codebuddyState);
  }

  function bridge(method, args) {
    return new Promise(function (resolve, reject) {
      var id = makeId();
      pending[id] = function (event) {
        if (event.type === "result") resolve(event.result);
        else if (event.type === "error") reject(new Error(event.error || App.t("操作失败")));
      };
      window.Agent[method].apply(window.Agent, (args || []).concat([id]));
    });
  }

  function cb(path, method, body) {
    return bridge("codebuddyRequest", [path, method || "GET", body === undefined ? "" : JSON.stringify(body)]);
  }

  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
  }

  function button(text, className, ui, onClick) {
    var node = el("button", className, text);
    node.type = "button";
    node.dataset.ui = ui || "codebuddy";
    node.setAttribute("data-ui-protected", "");
    node.onclick = onClick;
    return node;
  }

  function input(type, placeholder, ui) {
    var node = el("input", "field");
    node.type = type;
    node.placeholder = placeholder || "";
    node.dataset.ui = ui || "codebuddy";
    node.setAttribute("data-ui-protected", "");
    node.autocomplete = "off";
    node.autocapitalize = "off";
    node.spellcheck = false;
    return node;
  }

  function shortFp(fp) {
    var bare = String(fp || "").replace(/^SHA256:/, "");
    return bare.length > 12 ? "SHA256:" + bare.slice(0, 6) + "…" + bare.slice(-4) : String(fp || "");
  }

  function selectedInstance() {
    var select = $("cb-instance-select");
    if (!select || !select.value) return null;
    var parts = select.value.split(":");
    return { workspace_id: Number(parts[0]), instance: Number(parts[1]) };
  }

  function render() {
    var body = $("codebuddy-body");
    if (!body) return;
    body.textContent = "";
    if (!hasBridge()) {
      body.appendChild(el("p", "placeholder-note", App.t("CodeBuddy 只能在手机上的应用里连接。")));
      return;
    }
    if (!state.configured) {
      renderSetup(body);
      return;
    }
    renderConfigured(body);
  }

  function renderSetup(body) {
    var form = el("div", "codebuddy-setup");
    body.appendChild(el("p", "placeholder-note",
      App.t("连接服务器上的 codebuddy-service 控制台：填写服务地址与 data/service-token 中的令牌。")));
    var urlInput = input("url", App.t("https://服务器IP:8443"), "codebuddy-url");
    urlInput.value = "https://182.61.14.89:8443";
    var tokenInput = input("password", App.t("服务令牌"), "codebuddy-token");
    form.appendChild(urlInput);
    form.appendChild(tokenInput);
    var err = el("p", "error-text");
    var connect = button(App.t("连接并测试"), "primary", "codebuddy-connect", function () {
      err.textContent = "";
      connect.disabled = true;
      bridge("codebuddyConnect", [urlInput.value.trim(), tokenInput.value.trim()]).then(function () {
        return loadState();
      }).then(function () {
        tokenInput.value = "";
        state.subscribed = false;
        render();
        subscribeIfNeeded();
        refresh();
        ensureTargets();
      }).catch(function (e) {
        err.textContent = e.message;
      }).then(function () { connect.disabled = false; });
    });
    connect.id = "cb-connect-btn";
    form.appendChild(connect);
    form.appendChild(err);
    body.appendChild(form);
  }

  function renderConfigured(body) {
    var top = el("div", "codebuddy-card");
    var head = el("div", "codebuddy-head");
    head.appendChild(el("div", "codebuddy-url", state.url));
    head.appendChild(el("div", "codebuddy-fp", shortFp(state.fingerprint)));
    var actions = el("div", "row");
    actions.appendChild(button(App.t("刷新"), "ghost", "codebuddy-refresh", function () { refresh(); }));
    actions.appendChild(button(App.t("忘记"), "ghost", "codebuddy-forget", function () {
      if (!window.confirm(App.t("忘记 CodeBuddy 服务连接？"))) return;
      bridge("codebuddyForget", []).then(function () {
        state.configured = false;
        state.status = null;
        state.instances = [];
        state.reports = [];
        state.chat = { workspace_id: null, instance: null, sessionId: null, busy: false, messages: [] };
        render();
      }).catch(showError);
    }));
    head.appendChild(actions);
    top.appendChild(head);
    var statusLine = el("p", "codebuddy-status", App.t("连接中…"));
    statusLine.id = "cb-status-line";
    top.appendChild(statusLine);
    var checkinRow = el("div", "codebuddy-checkin-row");
    var checkinText = el("span", "codebuddy-checkin", "");
    checkinText.id = "cb-checkin-text";
    checkinRow.appendChild(checkinText);
    var checkinBtn = button(App.t("签到"), "ghost", "codebuddy-checkin", function () {
      checkinBtn.disabled = true;
      cb("/api/checkin", "POST").then(function (result) {
        state.checkin = result;
        renderCheckin();
        if (result && result.report) App.setStatus(result.report, true);
        return cb("/api/quota").then(function (q) { state.quota = q; renderCheckin(); }).catch(function () {});
      }).catch(showError).then(function () { checkinBtn.disabled = false; });
    });
    checkinBtn.id = "cb-checkin-btn";
    checkinRow.appendChild(checkinBtn);
    top.appendChild(checkinRow);
    body.appendChild(top);

    var tabs = el("div", "codebuddy-tabs");
    [["chat", App.t("对话")], ["instances", App.t("实例")], ["reports", App.t("报告")]].forEach(function (pair) {
      var tab = button(pair[1], "codebuddy-tab" + (state.tab === pair[0] ? " active" : ""), "codebuddy-tab-" + pair[0], function () {
        state.tab = pair[0];
        render();
      });
      tabs.appendChild(tab);
    });
    body.appendChild(tabs);

    if (state.tab === "chat") renderChatPanel(body);
    else if (state.tab === "instances") renderInstancesPanel(body);
    else renderReportsPanel(body);

    renderStatus();
    renderCheckin();
    renderChat();
    renderInstances();
    renderReports();
  }

  function renderStatus() {
    var line = $("cb-status-line");
    if (!line || !state.status) return;
    var s = state.status;
    var parts = [];
    if (s.cliVersion) parts.push("CLI " + s.cliVersion);
    if (s.login) parts.push(s.login.present ? App.t("已登录") : App.t("未登录"));
    parts.push(App.t("实例") + " " + (s.instances != null ? s.instances : state.instances.length));
    line.textContent = parts.join(" · ") + " · " + (state.sse === "connected" ? App.t("实时已连接") : App.t("实时重连中"));
  }

  function renderCheckin() {
    var node = $("cb-checkin-text");
    if (!node) return;
    var q = state.quota;
    var c = state.checkin || (state.status && state.status.checkin);
    var snap = c && c.snapshot;
    if (q && q.ok) {
      var text = App.t("剩余积分") + " " + q.remaining + (q.plan ? "（" + q.plan + "）" : "");
      if (snap) {
        text += " · " + (snap.checked_in ? App.t("今日已签") : App.t("今日未签"))
          + " · " + App.t("连签") + " " + (snap.streak_days != null ? snap.streak_days : "?") + " " + App.t("天");
      }
      node.textContent = text;
      return;
    }
    if (!c) { node.textContent = App.t("签到状态未知"); return; }
    if (snap) {
      node.textContent = (snap.checked_in ? App.t("今日已签") : App.t("今日未签"))
        + " · " + App.t("连签") + " " + (snap.streak_days != null ? snap.streak_days : "?") + " " + App.t("天")
        + " · " + App.t("积分") + " " + (snap.total_credits != null ? snap.total_credits : "?");
    } else {
      node.textContent = c.report || c.result || "";
    }
  }

  function renderChatPanel(body) {
    var panel = el("div", "codebuddy-panel");
    var row = el("div", "row");
    var select = el("select", "field");
    select.id = "cb-instance-select";
    select.dataset.ui = "codebuddy-instance-select";
    select.onchange = function () {
      var target = selectedInstance();
      if (target) { state.chat.workspace_id = target.workspace_id; state.chat.instance = target.instance; }
    };
    row.appendChild(select);
    row.appendChild(button(App.t("打开对话"), "primary", "codebuddy-open-chat", openChat));
    row.appendChild(button(App.t("关闭"), "ghost", "codebuddy-close-chat", closeChat));
    panel.appendChild(row);
    var status = el("p", "codebuddy-chat-status", "");
    status.id = "cb-chat-status";
    panel.appendChild(status);
    var log = el("div", "codebuddy-log");
    log.id = "cb-chat-log";
    panel.appendChild(log);
    var composer = el("div", "codebuddy-composer");
    var ta = el("textarea", "field");
    ta.id = "cb-chat-input";
    ta.rows = 2;
    ta.placeholder = App.t("给 CodeBuddy 发消息…");
    ta.dataset.ui = "codebuddy-chat-input";
    ta.setAttribute("data-ui-protected", "");
    composer.appendChild(ta);
    var send = button(App.t("发送"), "primary", "codebuddy-chat-send", function (ev) {
      if (ev) ev.preventDefault();
      sendChat();
    });
    send.id = "cb-chat-send-btn";
    composer.appendChild(send);
    panel.appendChild(composer);
    body.appendChild(panel);
  }

  function renderInstancesPanel(body) {
    var panel = el("div", "codebuddy-panel");
    var list = el("div", "codebuddy-instance-list");
    list.id = "cb-instance-list";
    panel.appendChild(list);
    var form = el("div", "codebuddy-instance-form");
    form.appendChild(el("div", "codebuddy-subtitle", App.t("新建实例")));
    var wsId = input("number", "workspace_id", "codebuddy-ws-id");
    wsId.id = "cb-ws-id";
    var wsPath = input("text", "/home/agent/Projects/kb-tree", "codebuddy-ws-path");
    wsPath.id = "cb-ws-path";
    var wsName = input("text", App.t("显示名（可选）"), "codebuddy-ws-name");
    wsName.id = "cb-ws-name";
    form.appendChild(wsId);
    form.appendChild(wsPath);
    form.appendChild(wsName);
    var add = button(App.t("新建实例"), "primary", "codebuddy-ws-add", function () {
      add.disabled = true;
      cb("/instances", "POST", {
        workspace_id: Number(wsId.value),
        workspace: wsPath.value.trim(),
        name: wsName.value.trim(),
      }).then(function () {
        wsPath.value = ""; wsName.value = "";
        return refresh();
      }).catch(showError).then(function () { add.disabled = false; });
    });
    form.appendChild(add);
    panel.appendChild(form);
    body.appendChild(panel);
  }

  function renderReportsPanel(body) {
    var panel = el("div", "codebuddy-panel");
    var row = el("div", "row");
    row.appendChild(button(App.t("刷新"), "ghost", "codebuddy-reports-refresh", function () { loadReports(); }));
    panel.appendChild(row);
    var list = el("div", "codebuddy-report-list");
    list.id = "cb-reports-list";
    panel.appendChild(list);
    body.appendChild(panel);
  }

  function renderInstanceSelects() {
    var select = $("cb-instance-select");
    if (!select) return;
    var previous = select.value;
    select.textContent = "";
    state.instances.forEach(function (w) {
      var option = document.createElement("option");
      option.value = w.workspace_id + ":" + w.instance;
      option.textContent = (w.name || w.id) + " · " + w.workspace;
      select.appendChild(option);
    });
    if (previous && Array.prototype.some.call(select.options, function (o) { return o.value === previous; })) {
      select.value = previous;
    }
    var target = selectedInstance();
    if (target && state.chat.sessionId == null) {
      state.chat.workspace_id = target.workspace_id;
      state.chat.instance = target.instance;
    }
  }

  function renderInstances() {
    var list = $("cb-instance-list");
    if (list) {
      list.textContent = "";
      if (!state.instances.length) list.appendChild(el("p", "placeholder-note", App.t("还没有实例")));
      state.instances.forEach(function (w) {
        var item = el("div", "codebuddy-instance-item");
        var info = el("div", "codebuddy-instance-info");
        info.appendChild(el("div", "codebuddy-instance-name", w.name || w.id));
        info.appendChild(el("div", "codebuddy-instance-meta", w.id + " · " + w.workspace));
        item.appendChild(info);
        item.appendChild(button(App.t("删除"), "ghost", "codebuddy-instance-delete", function () {
          if (!window.confirm(App.t("删除实例 ") + w.id + "？")) return;
          cb("/instances/" + w.workspace_id + "/" + w.instance, "DELETE").then(refresh).catch(showError);
        }));
        list.appendChild(item);
      });
    }
    renderInstanceSelects();
  }

  function renderReports() {
    var list = $("cb-reports-list");
    if (!list) return;
    list.textContent = "";
    if (!state.reports.length) list.appendChild(el("p", "placeholder-note", App.t("暂无报告")));
    state.reports.forEach(function (r) {
      var item = el("div", "codebuddy-report-item");
      item.appendChild(el("div", "codebuddy-report-head", r.status + " · #" + r.seq + " · " + r.assignmentId + " · " + (r.createdAt || "")));
      item.appendChild(el("div", "codebuddy-report-summary", r.summary || ""));
      list.appendChild(item);
    });
  }

  function renderChat() {
    var log = $("cb-chat-log");
    if (!log) return;
    log.textContent = "";
    state.chat.messages.forEach(function (msg) {
      var node = el("div", "codebuddy-msg " + msg.role);
      if (msg.role === "system") {
        node.textContent = msg.text;
      } else if (msg.role === "user") {
        node.textContent = msg.text;
      } else {
        if (msg.reasoning) node.appendChild(el("div", "codebuddy-reasoning", msg.reasoning));
        (msg.tools || []).forEach(function (tool) {
          node.appendChild(el("div", "codebuddy-tool", App.t("工具") + " " + tool));
        });
        node.appendChild(el("div", "codebuddy-text", msg.text || (msg.done ? "" : "…")));
      }
      log.appendChild(node);
    });
    log.scrollTop = log.scrollHeight;
    var status = $("cb-chat-status");
    if (status) status.textContent = state.chat.sessionId ? App.t("会话") + " " + state.chat.sessionId : App.t("未打开对话");
    var send = $("cb-chat-send-btn");
    if (send) send.disabled = !state.chat.sessionId || state.chat.busy;
  }

  function openChat() {
    var target = selectedInstance();
    if (!target) { showError(new Error(App.t("先选择或新建实例"))); return; }
    cb("/sessions", "POST", target).then(function (opened) {
      state.chat = {
        workspace_id: target.workspace_id, instance: target.instance,
        sessionId: opened.sessionId, busy: false,
        messages: [{ role: "system", text: App.t("已打开对话") + " · " + opened.sessionId + " · " + opened.cwd }],
      };
      renderChat();
    }).catch(showError);
  }

  function closeChat() {
    if (!state.chat.sessionId) return;
    var id = state.chat.sessionId;
    cb("/sessions/" + encodeURIComponent(id), "DELETE").then(function () {
      state.chat.sessionId = null;
      state.chat.messages.push({ role: "system", text: App.t("对话已关闭") });
      renderChat();
      if (App.browseDevice === CODEBUDDY_DEVICE) App.loadSessions().catch(function () {});
    }).catch(showError);
  }

  function sendChat() {
    if (!state.chat.sessionId || state.chat.busy) return;
    var ta = $("cb-chat-input");
    var text = ta ? ta.value.trim() : "";
    if (!text) return;
    ta.value = "";
    state.chat.messages.push({ role: "user", text: text });
    state.chat.messages.push({ role: "assistant", text: "", reasoning: "", tools: [], done: false });
    state.chat.busy = true;
    renderChat();
    var sessionId = state.chat.sessionId;
    cb("/sessions/" + encodeURIComponent(sessionId) + "/prompt", "POST", { text: text }).then(function (answer) {
      var current = lastAssistant();
      if (current && !current.done) {
        current.done = true;
        if (!current.text && answer && answer.stopReason) current.text = "(" + answer.stopReason + ")";
      }
      state.chat.busy = false;
      renderChat();
      if (App.browseDevice === CODEBUDDY_DEVICE) App.loadSessions().catch(function () {});
    }).catch(function (e) {
      showError(e);
      state.chat.busy = false;
      var current = lastAssistant();
      if (current) current.done = true;
      renderChat();
    });
  }

  function lastAssistant() {
    for (var i = state.chat.messages.length - 1; i >= 0; i--) {
      if (state.chat.messages[i].role === "assistant") return state.chat.messages[i];
    }
    return null;
  }

  function loadState() {
    return new Promise(function (resolve) {
      try {
        var saved = JSON.parse(window.Agent.codebuddyState());
        state.configured = !!(saved && saved.configured);
        state.url = (saved && saved.url) || "";
        state.fingerprint = (saved && saved.fingerprint) || "";
      } catch (e) {
        state.configured = false;
      }
      resolve();
    });
  }

  function loadReports() {
    return cb("/api/reports?limit=100").then(function (rows) {
      state.reports = Array.isArray(rows) ? rows : [];
      renderReports();
    }).catch(function () {});
  }

  function refresh() {
    if (!state.configured) return Promise.resolve();
    return Promise.all([
      cb("/api/status").then(function (s) { state.status = s; renderStatus(); }),
      cb("/api/checkin").then(function (c) { state.checkin = c; renderCheckin(); }).catch(function () {}),
      cb("/api/quota").then(function (q) { state.quota = q; renderCheckin(); }).catch(function () {}),
      cb("/instances").then(function (list) { state.instances = Array.isArray(list) ? list : []; renderInstances(); ensureTargets(); }),
      loadReports(),
    ]).catch(function (e) { showError(e); });
  }

  function handleEvent(frame) {
    if (!frame || !frame.type) return;
    if (frame.type === "sse_state") {
      state.sse = frame.state || "offline";
      renderStatus();
      return;
    }
    if (frame.type === "report") {
      if (Number.isFinite(frame.seq) && frame.seq > state.lastSeq) state.lastSeq = frame.seq;
      if (!$("cb-reports-list") || state.tab === "reports") loadReports();
      return;
    }
    if (frame.type === "chat" || frame.type === "chat_end") {
      if (!state.chat.sessionId || frame.sessionId !== state.chat.sessionId) return;
      var msg = lastAssistant();
      if (!msg) return;
      if (frame.type === "chat_end") {
        msg.done = true;
        renderChat();
        return;
      }
      var update = frame.update || {};
      if (update.kind === "text") msg.text = (msg.text || "") + (update.text || "");
      else if (update.kind === "reasoning") msg.reasoning = (msg.reasoning || "") + (update.text || "");
      else if (update.kind === "tool_call") {
        msg.tools = msg.tools || [];
        msg.tools.push((update.name || "") + " · " + (update.status || ""));
      }
      renderChat();
    }
  }

  function resumeChat(sessionId) {
    return cb("/sessions/" + encodeURIComponent(sessionId) + "/resume", "POST").then(function (info) {
      return cb("/sessions/" + encodeURIComponent(sessionId) + "/messages").then(function (rows) {
        state.tab = "chat";
        state.chat = {
          workspace_id: info.workspace_id, instance: info.instance,
          sessionId: sessionId, busy: false,
          messages: [{ role: "system", text: App.t("会话") + " " + sessionId }].concat((rows || []).map(function (m) {
            if (m.role === "user") return { role: "user", text: m.content };
            return { role: "assistant", text: m.content, reasoning: "", tools: [], done: true };
          })),
        };
        render();
      });
    }).catch(function (e) { showError(e); });
  }

  function openCodebuddyPage() {
    App.openPage("codebuddy");
    if (!hasBridge()) { render(); return Promise.resolve(); }
    return loadState().then(function () {
      render();
      if (!state.configured) return;
      subscribeIfNeeded();
      refresh();
      ensureTargets();
      if (state.pendingSessionId) {
        var id = state.pendingSessionId;
        state.pendingSessionId = null;
        return resumeChat(id);
      }
    });
  }
  function parseTarget(fp) {
    var m = /^__codebuddy__:(\d+):(\d+)$/.exec(String(fp || ""));
    return m ? { workspace_id: Number(m[1]), instance: Number(m[2]) } : null;
  }
  function parseProfile(profileId) {
    var m = /^cb:(\d+):(\d+)$/.exec(String(profileId || ""));
    return m ? { workspace_id: Number(m[1]), instance: Number(m[2]) } : null;
  }
  function profileIdOf(worker) {
    return "cb:" + worker.workspace_id + ":" + worker.instance;
  }
  function ensureTargets() {
    if (!hasBridge()) return Promise.resolve([]);
    return cb("/instances").then(function (rows) {
      var list = (rows || []).map(function (w) {
        return {
          fingerprint: targetOfInstance(w),
          name: "CodeBuddy · " + (w.name || w.id || (w.workspace_id + ":" + w.instance)),
          workspace_id: w.workspace_id,
          instance: w.instance,
          instanceName: w.name || w.id || "",
        };
      });
      App.codebuddyTargets = list;
      if (App.refreshDevicePickers) App.refreshDevicePickers();
      return list;
    }).catch(function () { return App.codebuddyTargets; });
  }
  App.codebuddyTargetsFor = function (fingerprint) {
    return App.codebuddyTargets.filter(function (t) { return t.fingerprint === fingerprint; })[0] || null;
  };
  App.codebuddyParseTarget = parseTarget;
  App.CODEBUDDY_DEVICE = CODEBUDDY_DEVICE;
  App.isCodebuddyDevice = function (fingerprint) {
    return fingerprint === CODEBUDDY_DEVICE || /^__codebuddy__:\d+:\d+$/.test(String(fingerprint || ""));
  };
  App.codebuddyDeviceAvailable = function () {
    if (!hasBridge()) return false;
    try {
      var saved = JSON.parse(window.Agent.codebuddyState());
      return !!(saved && saved.configured);
    } catch (e) { return false; }
  };
  function subscribeIfNeeded() {
    if (!hasBridge() || state.subscribed) return;
    if (!state.configured) return;
    state.subscribed = true;
    try { window.Agent.codebuddySubscribe(state.lastSeq || 0); } catch (_) { state.subscribed = false; }
  }
  App.codebuddySubscribe = subscribeIfNeeded;

  function numForChat(chatId) {
    if (adapter.numByChatId[chatId]) return adapter.numByChatId[chatId];
    var h = 2166136261;
    for (var i = 0; i < chatId.length; i++) {
      h ^= chatId.charCodeAt(i);
      h = Math.imul(h, 16777619);
    }
    var num = (h >>> 0) % 2000000000 + 1;
    while (adapter.chatIdByNum[num] && adapter.chatIdByNum[num] !== chatId) num = num < 1999999999 ? num + 1 : 1;
    adapter.chatIdByNum[num] = chatId;
    adapter.numByChatId[chatId] = num;
    return num;
  }
  function chatForNum(num) {
    return adapter.chatIdByNum[Number(num)] || null;
  }
  function isoToAgentTime(iso) {
    var ms = Date.parse(iso || "");
    if (!ms) return "";
    return new Date(ms).toISOString().slice(0, 23).replace("T", " ");
  }
  function reject(message) {
    var err = new Error(message || App.t("操作失败"));
    return Promise.reject(err);
  }

  function codebuddyCall(request, onEvent, target) {
    var fn = request.fn;
    var params = request.params || {};
    var targetParsed = parseTarget(target) || parseTarget(App.runtime.current);
    var p;
    if (fn === "control.catalog") {
      p = Promise.resolve([
        { name: "session.list", streaming: false, params: { type: "object", properties: {} } },
        { name: "session.create", streaming: false, params: { type: "object", properties: { payload: {} } } },
        { name: "session.trajectory", streaming: false, params: { type: "object", properties: { session_id: {} } } },
        { name: "session.delete", streaming: false, params: { type: "object", properties: { payload: {} } } },
        { name: "chat.send", streaming: true, params: { type: "object", properties: { messages: {}, sessionId: {} } } },
        { name: "chat.stop", streaming: false, params: { type: "object", properties: { payload: {} } } },
        { name: "agent.list", streaming: false, params: { type: "object", properties: {} } },
        { name: "workspace.list", streaming: false, params: { type: "object", properties: {} } },
      ]);
    } else if (fn === "agent.list") {
      p = cb("/instances").then(function (rows) {
        return {
          agents: (rows || []).map(function (w) {
            return {
              id: profileIdOf(w),
              name: w.name || w.id || (w.workspace_id + ":" + w.instance),
              description: w.description || "",
            };
          }),
        };
      });
    } else if (fn === "workspace.list") {
      p = Promise.resolve([]);
    } else if (fn === "session.list") {
      subscribeIfNeeded();
      p = cb("/sessions").then(function (rows) {
        return (rows || []).filter(function (row) {
          return !targetParsed || (row.workspace_id === targetParsed.workspace_id && row.instance === targetParsed.instance);
        }).map(function (row) {
          return {
            id: numForChat(row.sessionId),
            name: row.title || row.instanceName || "CodeBuddy",
            profile_id: profileIdOf(row),
            workspace_path: row.cwd || "",
            workspace_id: null,
            updated_at: isoToAgentTime(row.updatedAt),
          };
        });
      });
    } else if (fn === "session.create") {
      var payload = params.payload || {};
      var created = parseProfile(payload.profile_id) || targetParsed;
      if (!created) return reject(App.t("请先选择 CodeBuddy 实例"));
      p = cb("/sessions", "POST", { workspace_id: created.workspace_id, instance: created.instance }).then(function (opened) {
        var num = numForChat(opened.sessionId);
        return { id: num, name: payload.name || "" };
      });
    } else if (fn === "session.trajectory") {
      var chatId = chatForNum(params.session_id);
      if (!chatId) return reject(App.t("该对话已不存在"));
      p = cb("/sessions/" + encodeURIComponent(chatId) + "/messages").then(function (rows) {
        var turns = [];
        var current = null;
        (rows || []).forEach(function (m) {
          if (m.role === "user") {
            if (current) turns.push(current);
            current = { steps: [{ messages: [{ role: "user", content: m.content || "", source: "user" }] }] };
          } else if (m.role === "assistant") {
            if (!current) current = { steps: [{ messages: [] }] };
            current.steps[0].messages.push({ role: "assistant", content: m.content || "" });
          }
        });
        if (current) turns.push(current);
        return turns;
      });
    } else if (fn === "session.delete") {
      var id = params.payload && params.payload.id;
      var delChatId = chatForNum(id);
      p = delChatId ? cb("/sessions/" + encodeURIComponent(delChatId) + "?forget=1", "DELETE") : Promise.resolve({ ok: true });
    } else if (fn === "chat.send") {
      var sendChatId = chatForNum(params.sessionId);
      if (!sendChatId) return reject(App.t("该对话已不存在"));
      subscribeIfNeeded();
      var msgs = params.messages || [];
      var text = "";
      msgs.forEach(function (m) { if (m.role === "user") text = m.content || ""; });
      adapter.prompt = { chatId: sendChatId, onEvent: onEvent || function () {} };
      p = cb("/sessions/" + encodeURIComponent(sendChatId) + "/prompt", "POST", { text: text }).then(function (answer) {
        if (adapter.prompt && adapter.prompt.chatId === sendChatId) adapter.prompt = null;
        if (answer && answer.stopped) return {};
        var result = {};
        if (answer && typeof answer.text === "string" && answer.text) result.content = answer.text;
        return result;
      }).catch(function (err) {
        if (adapter.prompt && adapter.prompt.chatId === sendChatId) adapter.prompt = null;
        throw err;
      });
    } else if (fn === "chat.stop") {
      var stopId = chatForNum(params.payload && params.payload.session_id);
      p = stopId ? cb("/sessions/" + encodeURIComponent(stopId) + "/cancel", "POST") : Promise.resolve({ ok: true });
    } else {
      return reject("unknown_command: " + fn);
    }
    var promise = p.then(function (result) { return result; });
    promise.callId = request.callId;
    return promise;
  }
  App.codebuddyCall = codebuddyCall;

  App.openCodebuddySession = function (sessionId) {
    state.pendingSessionId = String(sessionId);
    return openCodebuddyPage();
  };
  function adapterOnFrame(frame) {
    if (!adapter.prompt) return;
    if (frame.type === "sse_state") return;
    if (frame.sessionId !== adapter.prompt.chatId) return;
    if (frame.type === "chat") {
      var update = frame.update || {};
      if (update.kind === "text") adapter.prompt.onEvent({ type: "delta", delta: update.text || "" });
      else if (update.kind === "reasoning") adapter.prompt.onEvent({ type: "reasoning", delta: update.text || "" });
      else if (update.kind === "tool_call") {
        if (update.status === "completed" || update.status === "failed") {
          adapter.prompt.onEvent({ type: "tool_result", id: update.toolCallId, content: "" });
        } else {
          adapter.prompt.onEvent({ type: "tool_call", id: update.toolCallId, name: update.name || "", arguments: "" });
        }
      }
    } else if (frame.type === "chat_end") {
      adapter.prompt.onEvent({ type: "turn-end" });
    }
  }

  window.__codebuddyEvent = function (raw) {
    var frame;
    try { frame = JSON.parse(raw); } catch (_) { return; }
    if (frame.type === "sse_state") state.sse = frame.state || "offline";
    adapterOnFrame(frame);
    handleEvent(frame);
  };
  App.openCodebuddyPage = openCodebuddyPage;
  App.refreshCodebuddy = function () { return refresh(); };
  App.codebuddyBack = function () {
    App.closePage();
  };
  if (hasBridge()) {
    loadState().then(function () {
      if (state.configured) ensureTargets();
    });
  }
})(window.App = window.App || {});
