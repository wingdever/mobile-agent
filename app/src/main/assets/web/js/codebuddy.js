// Settings › CodeBuddy: remote codebuddy-service console (status/check-in,
// instances, report history). Conversations with CodeBuddy instances happen
// in the main chat via the CodeBuddy runtime device. Talks to the native
// CodebuddyClient through the Agent JS bridge; the service token and pinned
// certificate stay in the app, never in this page.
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
    proposals: [],
    proposalsError: "",
    proposalDetail: null,
    tab: "instances",
    lastSeq: 0,
    sse: "offline",
    uiLoaded: false,
    subscribed: false,
  };
  var CODEBUDDY_DEVICE = "__codebuddy__";
  var CODEBUDDY_UI_KEY = "ui.codebuddy";
  App.codebuddyTargets = [];
  var adapter = { prompt: null, chatIdByNum: {}, numByChatId: {}, seqByChat: {} };
  var backupHistory = null;

  function persistCodebuddyUI() {
    try {
      window.localStorage.setItem(CODEBUDDY_UI_KEY, JSON.stringify({ tab: state.tab }));
    } catch (e) {}
  }

  function loadSavedCodebuddyUI() {
    if (state.uiLoaded) return;
    state.uiLoaded = true;
    try {
      var raw = window.localStorage.getItem(CODEBUDDY_UI_KEY);
      var saved = raw ? JSON.parse(raw) : null;
      if (saved && (saved.tab === "instances" || saved.tab === "reports" || saved.tab === "proposals")) state.tab = saved.tab;
      else state.tab = "instances";
    } catch (e) { state.tab = "instances"; }
  }

  // Rebuild ordered chat items from the service event stream. An assistant
  // segment = one run of text/reasoning + the tools that follow it; text or a
  // new tool after a tool starts a fresh segment, matching the live renderer.
  function reduceChatEvents(events, sessionId) {
    var items = [];
    var cur = null;
    var closed = false;
    function newSegment() {
      cur = { role: "assistant", text: "", reasoning: "", tools: [], done: true };
      items.push(cur);
      closed = false;
      return cur;
    }
    function segmentForText() {
      if (!cur || closed) newSegment();
      return cur;
    }
    function findToolInTurn(id) {
      for (var i = items.length - 1; i >= 0; i--) {
        var m = items[i];
        if (m.role === "user") break;
        if (m.role !== "assistant") continue;
        for (var j = 0; j < m.tools.length; j++) if (m.tools[j].id === id) return m.tools[j];
      }
      return null;
    }
    (events || []).forEach(function (ev) {
      if (!ev || !ev.kind) return;
      if (ev.kind === "user") {
        items.push({ role: "user", text: ev.text || "" });
        cur = null;
        closed = false;
        return;
      }
      if (ev.kind === "turn_end") { cur = null; closed = false; return; }
      if (ev.kind === "text") { segmentForText().text += ev.text || ""; return; }
      if (ev.kind === "reasoning") { segmentForText().reasoning += ev.text || ""; return; }
      if (ev.kind === "tool_call") {
        var id = String(ev.toolCallId || "");
        var tool = findToolInTurn(id);
        if (!tool) {
          if (!cur || closed || cur.tools.length > 0) newSegment();
          tool = {
            id: id, name: ev.name || "", status: "", arguments: "", result: "", state: "over",
            sessionId: sessionId, inputAvailable: false, resultAvailable: false,
          };
          cur.tools.push(tool);
          closed = true;
        }
        if (ev.name) tool.name = ev.name;
        if (ev.status) tool.status = ev.status;
        if (ev.input) {
          tool.arguments = ev.input.preview || "";
          tool.inputAvailable = true;
          tool.inputSeq = ev.seq;
          tool.sessionId = sessionId;
        }
        if (ev.result) {
          tool.result = ev.result.preview || "";
          tool.resultAvailable = true;
          tool.resultSeq = ev.seq;
          tool.sessionId = sessionId;
        }
      }
    });
    return items;
  }

  function buildTrajectory(events, sessionId) {
    var items = reduceChatEvents(events, sessionId);
    var turns = [];
    var turn = null;
    var stepNo = 0;
    items.forEach(function (item) {
      if (item.role === "user") {
        turn = { steps: [] };
        turns.push(turn);
        turn.steps.push({
          id: "cb-step-" + (stepNo++),
          messages: [{ role: "user", source: "user", content: item.text }],
          calls: [],
        });
        return;
      }
      if (item.role !== "assistant") return;
      if (!item.text && !item.reasoning && !item.tools.length) return;
      if (!turn) { turn = { steps: [] }; turns.push(turn); }
      var msgId = "cb-msg-" + (stepNo++);
      var calls = item.tools.map(function (tool) {
        var call = {
          call_id: tool.id,
          reply_id: msgId,
          name: tool.name,
          arguments: tool.arguments || "",
          result: tool.result || "",
          session_id: sessionId,
        };
        if (tool.inputAvailable) call.input_seq = tool.inputSeq;
        if (tool.resultAvailable) call.result_seq = tool.resultSeq;
        return call;
      });
      turn.steps.push({
        id: "cb-step-" + (stepNo++),
        messages: [{
          id: msgId, role: "assistant", content: item.text || "", thought: item.reasoning || "",
        }],
        calls: calls,
      });
    });
    return turns;
  }

  // Tool payloads live beside the event stream: the event only carries a
  // preview, the full input/result is fetched when the user expands the block.
  function loadCodebuddyToolPayload(tool, sessionId, onChange) {
    if (!tool || !sessionId || tool.payloadLoading) return;
    var jobs = [];
    if (tool.inputAvailable && tool.inputSeq != null && tool.fullInput == null) jobs.push(["input", tool.inputSeq]);
    if (tool.resultAvailable && tool.resultSeq != null && tool.fullResult == null) jobs.push(["result", tool.resultSeq]);
    if (!jobs.length) return;
    tool.payloadLoading = true;
    tool.payloadError = false;
    if (onChange) onChange();
    Promise.all(jobs.map(function (job) {
      return cb("/sessions/" + encodeURIComponent(sessionId) + "/events/" + job[1] + "/payload").then(function (payload) {
        if (payload && typeof payload.input === "string") tool.fullInput = payload.input;
        if (payload && typeof payload.result === "string") tool.fullResult = payload.result;
        if (job[0] === "input" && (!payload || typeof payload.input !== "string")) tool.inputAvailable = false;
        if (job[0] === "result" && (!payload || typeof payload.result !== "string")) tool.resultAvailable = false;
      });
    })).catch(function () {
      tool.payloadError = true;
    }).then(function () {
      tool.payloadLoading = false;
      if (onChange) onChange();
    });
  }
  App.loadCodebuddyToolPayload = loadCodebuddyToolPayload;
  App.loadToolCallPayload = function (call) {
    loadCodebuddyToolPayload(call, call && call.sessionId, function () {
      // Expanding a tool and fetching its payload must keep the view where it is.
      state.holdScroll = true;
      App.scheduleRender();
    });
  };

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

  function render() {
    var body = $("codebuddy-body");
    if (!body) return;
    body.textContent = "";
    if (!hasBridge()) {
      body.appendChild(el("p", "placeholder-note", App.t("CodeBuddy 只能在手机上的应用里连接。")));
      if (App.syncComposer) App.syncComposer();
      return;
    }
    if (!state.configured) {
      renderSetup(body);
      if (App.syncComposer) App.syncComposer();
      return;
    }
    renderConfigured(body);
  }

  function renderSetup(body) {
    var form = el("div", "codebuddy-card codebuddy-setup");
    form.appendChild(el("div", "codebuddy-name", "CodeBuddy"));
    form.appendChild(el("p", "placeholder-note codebuddy-setup-note",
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
    var top = el("div", "codebuddy-card codebuddy-service");
    var head = el("div", "codebuddy-head");
    var info = el("div", "codebuddy-service-info");
    var titleRow = el("div", "codebuddy-service-title");
    titleRow.appendChild(el("span", "codebuddy-name", "CodeBuddy"));
    var badge = el("span", "codebuddy-badge", "");
    badge.id = "cb-conn-badge";
    titleRow.appendChild(badge);
    info.appendChild(titleRow);
    info.appendChild(el("div", "codebuddy-url", state.url));
    info.appendChild(el("div", "codebuddy-fp", shortFp(state.fingerprint)));
    head.appendChild(info);
    var actions = el("div", "codebuddy-head-actions");
    actions.appendChild(button(App.t("刷新"), "ghost", "codebuddy-refresh", function () { refresh(); }));
    actions.appendChild(button(App.t("忘记"), "ghost danger", "codebuddy-forget", function () {
      if (!window.confirm(App.t("忘记 CodeBuddy 服务连接？"))) return;
      bridge("codebuddyForget", []).then(function () {
        state.configured = false;
        state.status = null;
        state.instances = [];
        state.reports = [];
        state.tab = "instances";
        try { window.localStorage.removeItem(CODEBUDDY_UI_KEY); } catch (e) {}
        render();
      }).catch(showError);
    }));
    head.appendChild(actions);
    top.appendChild(head);
    var statusLine = el("div", "codebuddy-status");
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

    if (state.tab !== "reports" && state.tab !== "proposals") state.tab = "instances";
    var tabs = el("div", "codebuddy-tabs");
    [["instances", App.t("实例")], ["reports", App.t("报告")], ["proposals", App.t("提议")]].forEach(function (pair) {
      var tab = button(pair[1], "codebuddy-tab" + (state.tab === pair[0] ? " active" : ""), "codebuddy-tab-" + pair[0], function () {
        state.tab = pair[0];
        persistCodebuddyUI();
        render();
      });
      tabs.appendChild(tab);
    });
    body.appendChild(tabs);

    if (state.tab === "reports") renderReportsPanel(body);
    else if (state.tab === "proposals") renderProposalsPanel(body);
    else renderInstancesPanel(body);

    renderStatus();
    renderCheckin();
    renderInstances();
    renderReports();
    if (App.syncComposer) App.syncComposer();
  }

  function renderStatus() {
    var line = $("cb-status-line");
    if (!line) return;
    var s = state.status;
    var badge = $("cb-conn-badge");
    if (!s) { line.textContent = ""; return; }
    line.textContent = "";
    function chip(text, cls) { line.appendChild(el("span", "cb-chip" + (cls ? " " + cls : ""), text)); }
    if (s.cliVersion) chip("CLI " + s.cliVersion);
    if (s.login) chip(s.login.present ? App.t("已登录") : App.t("未登录"), s.login.present ? "ok" : "danger");
    chip(App.t("实例") + " " + (s.instances != null ? s.instances : state.instances.length));
    var live = state.sse === "connected";
    chip(live ? App.t("实时已连接") : App.t("实时重连中"), live ? "ok" : "warn");
    if (badge) {
      badge.textContent = live ? App.t("在线") : App.t("离线");
      badge.className = "codebuddy-badge " + (live ? "ok" : "offline");
    }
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

  function renderInstances() {
    var list = $("cb-instance-list");
    if (list) {
      list.textContent = "";
      if (!state.instances.length) list.appendChild(el("p", "placeholder-note", App.t("还没有实例")));
      state.instances.forEach(function (w) {
        var item = el("div", "codebuddy-instance-item");
        var info = el("div", "codebuddy-instance-info");
        info.appendChild(el("div", "codebuddy-instance-name", w.name || w.id));
        info.appendChild(el("div", "codebuddy-instance-meta", w.workspace));
        info.appendChild(el("div", "codebuddy-instance-id", w.id));
        item.appendChild(info);
        item.appendChild(button(App.t("删除"), "ghost danger", "codebuddy-instance-delete", function () {
          if (!window.confirm(App.t("删除实例 ") + w.id + "？")) return;
          cb("/instances/" + w.workspace_id + "/" + w.instance, "DELETE").then(refresh).catch(showError);
        }));
        list.appendChild(item);
      });
    }
  }

  function renderReports() {
    var list = $("cb-reports-list");
    if (!list) return;
    list.textContent = "";
    if (!state.reports.length) list.appendChild(el("p", "placeholder-note", App.t("暂无报告")));
    state.reports.forEach(function (r) {
      var item = el("div", "codebuddy-report-item");
      var head = el("div", "codebuddy-report-head");
      var status = String(r.status || "");
      head.appendChild(el("span", "codebuddy-report-status " + (/fail|error|block|denied/i.test(status) ? "bad" : "good"), status || "?"));
      head.appendChild(el("span", "codebuddy-report-id", "#" + r.seq + " · " + r.assignmentId));
      head.appendChild(el("span", "codebuddy-report-time", r.createdAt || ""));
      item.appendChild(head);
      item.appendChild(el("div", "codebuddy-report-summary", r.summary || ""));
      list.appendChild(item);
    });
  }

  // ---- 服务器安全提议（sysmgr 经 /api/sysmgr 代理）：查看、评论、设备签名批准/拒绝 ----

  function loadProposals() {
    if (!state.configured) return Promise.resolve();
    return cb("/api/sysmgr/proposals?limit=100").then(function (data) {
      state.proposals = (data && data.items) || [];
      state.proposalsError = "";
      renderProposals();
    }).catch(function (e) {
      state.proposals = [];
      state.proposalsError = (e && e.message) || App.t("读取提议失败");
      renderProposals();
    });
  }

  function renderProposalsPanel(body) {
    var panel = el("div", "codebuddy-panel");
    var row = el("div", "row");
    row.appendChild(button(App.t("刷新"), "ghost", "codebuddy-proposals-refresh", function () {
      loadProposals().then(function () {
        if (state.proposalDetail) openProposal(state.proposalDetail.id);
      });
    }));
    panel.appendChild(row);
    var list = el("div", "codebuddy-proposal-list");
    list.id = "cb-proposals-list";
    panel.appendChild(list);
    var detail = el("div", "codebuddy-proposal-detail");
    detail.id = "cb-proposal-detail";
    panel.appendChild(detail);
    body.appendChild(panel);
    renderProposals();
    renderProposalDetail();
  }

  function proposalStatusLabel(status) {
    var map = {
      pending: App.t("待议"),
      approved: App.t("已批准"),
      rejected: App.t("已拒绝"),
      executed: App.t("已执行"),
      failed: App.t("执行失败"),
      expired: App.t("已过期"),
      superseded: App.t("已被替代"),
    };
    return map[status] || status || "?";
  }

  function renderProposals() {
    var list = $("cb-proposals-list");
    if (!list) return;
    list.textContent = "";
    if (state.proposalsError) {
      list.appendChild(el("p", "placeholder-note", state.proposalsError));
      return;
    }
    if (!state.proposals.length) {
      list.appendChild(el("p", "placeholder-note", App.t("暂无提议")));
      return;
    }
    state.proposals.forEach(function (p) {
      var item = el("div", "codebuddy-proposal-item");
      var head = el("div", "codebuddy-report-head");
      head.appendChild(el("span", "codebuddy-report-status " + (p.status === "pending" ? "" : /fail|reject|expired/.test(p.status) ? "bad" : "good"), proposalStatusLabel(p.status)));
      head.appendChild(el("span", "codebuddy-report-id", "#" + p.id + " · " + p.action));
      item.appendChild(head);
      item.appendChild(el("div", "codebuddy-report-summary", JSON.stringify(p.args || {}) + (p.analysis ? " — " + p.analysis : "")));
      item.appendChild(button(App.t("查看"), "ghost", "codebuddy-proposal-open", function () { openProposal(p.id); }));
      list.appendChild(item);
    });
  }

  function openProposal(id) {
    return cb("/api/sysmgr/proposals/" + encodeURIComponent(id)).then(function (detail) {
      state.proposalDetail = detail;
      renderProposalDetail();
    }).catch(showError);
  }

  function signProposal(detail, choice) {
    var label = choice === "approve" ? App.t("批准") : App.t("拒绝");
    if (!window.confirm(App.t("确认用本机设备密钥签名并提交「") + label + App.t("」？"))) return;
    if (!window.Agent || !window.Agent.approvalSign) {
      showError(new Error(App.t("当前客户端不支持设备签名")));
      return;
    }
    var expires = String(Date.now() + 10 * 60 * 1000);
    bridge("approvalSign", [String(detail.id), detail.action, JSON.stringify(detail.args || {}), choice, expires])
      .then(function (approval) {
        return cb("/api/sysmgr/proposals/" + detail.id + "/decide", "POST", { approval: approval });
      })
      .then(function (updated) {
        state.proposalDetail = updated;
        renderProposalDetail();
        return loadProposals();
      })
      .catch(showError);
  }

  function commentProposal(detail, text) {
    var body = String(text || "").trim();
    if (!body) return Promise.resolve();
    return cb("/api/sysmgr/proposals/" + detail.id + "/comments", "POST", { author: "mobile-agent", body: body })
      .then(function () { return openProposal(detail.id); })
      .catch(showError);
  }

  function renderProposalDetail() {
    var box = $("cb-proposal-detail");
    if (!box) return;
    box.textContent = "";
    var d = state.proposalDetail;
    if (!d) return;
    box.appendChild(el("div", "codebuddy-subtitle", "#" + d.id + " · " + d.action + " · " + proposalStatusLabel(d.status)));
    box.appendChild(el("div", "codebuddy-proposal-line", App.t("参数") + ": " + JSON.stringify(d.args || {})));
    if (d.analysis) box.appendChild(el("div", "codebuddy-proposal-line", App.t("分析") + ": " + d.analysis));
    if (d.rollback) box.appendChild(el("div", "codebuddy-proposal-line", App.t("回滚") + ": " + d.rollback));
    if (d.result) box.appendChild(el("div", "codebuddy-proposal-line", App.t("结果") + ": " + JSON.stringify(d.result).slice(0, 500)));
    if (d.decisionChoice) box.appendChild(el("div", "codebuddy-proposal-line", App.t("决定") + ": " + d.decisionChoice + " · " + (d.decisionDevice || "")));
    var comments = d.comments || [];
    comments.forEach(function (c) {
      box.appendChild(el("div", "codebuddy-proposal-comment", c.author + ": " + c.body));
    });
    if (d.status === "pending") {
      var row = el("div", "row");
      row.appendChild(button(App.t("批准并签名"), "primary", "codebuddy-proposal-approve", function () { signProposal(d, "approve"); }));
      row.appendChild(button(App.t("拒绝并签名"), "ghost danger", "codebuddy-proposal-reject", function () { signProposal(d, "reject"); }));
      box.appendChild(row);
      var input = el("textarea", "codebuddy-proposal-input");
      input.placeholder = App.t("追加意见…");
      input.rows = 2;
      var send = button(App.t("发意见"), "ghost", "codebuddy-proposal-comment", function () {
        commentProposal(d, input.value).then(function () { input.value = ""; });
      });
      box.appendChild(input);
      box.appendChild(send);
    }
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
      loadProposals(),
    ]).catch(function (e) { showError(e); });
  }

  function handleEvent(frame) {
    if (!frame || !frame.type) return;
    if (frame.type === "sse_state") {
      state.sse = frame.state || "offline";
      renderStatus();
      if (state.sse === "connected") catchUpAdapterPrompt();
      return;
    }
    if (frame.type === "report") {
      if (Number.isFinite(frame.seq) && frame.seq > state.lastSeq) state.lastSeq = frame.seq;
      if (!$("cb-reports-list") || state.tab === "reports") loadReports();
    }
  }

  function openCodebuddyPage() {
    App.openPage("codebuddy");
    if (!hasBridge()) { render(); return Promise.resolve(); }
    return loadState().then(function () {
      loadSavedCodebuddyUI();
      render();
      if (!state.configured) return;
      subscribeIfNeeded();
      refresh();
      ensureTargets();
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
        if (adapter.seqByChat[opened.sessionId] == null) adapter.seqByChat[opened.sessionId] = 0;
        return { id: num, name: payload.name || "" };
      });
    } else if (fn === "session.trajectory") {
      var chatId = chatForNum(params.session_id);
      if (!chatId) return reject(App.t("该对话已不存在"));
      p = cb("/sessions/" + encodeURIComponent(chatId) + "/events").then(function (events) {
        var list = Array.isArray(events) ? events : [];
        var maxSeq = 0;
        list.forEach(function (ev) { if (ev.seq > maxSeq) maxSeq = ev.seq; });
        adapter.seqByChat[chatId] = maxSeq;
        return buildTrajectory(list, chatId);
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
      if (adapter.seqByChat[sendChatId] == null) adapter.seqByChat[sendChatId] = 0;
      adapter.prompt = { chatId: sendChatId, onEvent: onEvent || function () {} };
      p = cb("/sessions/" + encodeURIComponent(sendChatId) + "/prompt", "POST", { text: text }).then(function (answer) {
        // Pull any frames the SSE stream missed before closing this prompt.
        var since = adapter.seqByChat[sendChatId] || 0;
        return cb("/sessions/" + encodeURIComponent(sendChatId) + "/events?since=" + since).then(function (events) {
          (events || []).forEach(function (ev) { applyEventToAdapter(sendChatId, ev); });
        }).catch(function () {}).then(function () {
          if (adapter.prompt && adapter.prompt.chatId === sendChatId) adapter.prompt = null;
          var result = {};
          if (answer && answer.stopped) result.stopped = true;
          return result;
        });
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

  function applyEventToAdapter(chatId, ev) {
    if (!adapter.prompt || adapter.prompt.chatId !== chatId) return;
    if (!ev || !ev.kind) return;
    if (ev.seq != null) {
      var last = adapter.seqByChat[chatId] || 0;
      if (ev.seq <= last) return;
      adapter.seqByChat[chatId] = ev.seq;
    }
    var onEvent = adapter.prompt.onEvent;
    if (ev.kind === "user") return;
    if (ev.kind === "text") { onEvent({ type: "delta", delta: ev.text || "" }); return; }
    if (ev.kind === "reasoning") { onEvent({ type: "reasoning", delta: ev.text || "" }); return; }
    if (ev.kind === "turn_end") { onEvent({ type: "turn-end" }); return; }
    if (ev.kind === "tool_call") {
      if (ev.status === "completed" || ev.status === "failed") {
        onEvent({
          type: "tool_result", id: ev.toolCallId,
          content: ev.result ? ev.result.preview || "" : "",
          resultAvailable: !!ev.result, seq: ev.seq, sessionId: chatId,
        });
      } else {
        onEvent({
          type: "tool_call", id: ev.toolCallId, name: ev.name || "",
          arguments: ev.input ? ev.input.preview || "" : "",
          inputAvailable: !!ev.input, seq: ev.seq, sessionId: chatId,
        });
      }
    }
  }

  function catchUpAdapterPrompt() {
    if (!adapter.prompt) return;
    var chatId = adapter.prompt.chatId;
    var since = adapter.seqByChat[chatId] || 0;
    cb("/sessions/" + encodeURIComponent(chatId) + "/events?since=" + since).then(function (events) {
      (events || []).forEach(function (ev) { applyEventToAdapter(chatId, ev); });
    }).catch(function () {});
  }

  function adapterOnFrame(frame) {
    if (!adapter.prompt) return;
    if (frame.type === "sse_state") return;
    if (frame.sessionId !== adapter.prompt.chatId) return;
    if (frame.type === "chat") {
      if (frame.update) applyEventToAdapter(frame.sessionId, frame.update);
    } else if (frame.type === "chat_end") {
      if (frame.seq != null) {
        var last = adapter.seqByChat[frame.sessionId] || 0;
        if (frame.seq > last) adapter.seqByChat[frame.sessionId] = frame.seq;
        else return;
      }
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
  App.codebuddyCurrentTab = function () { return state.tab; };
  App.refreshCodebuddy = function () { return refresh(); };
  App.codebuddyBack = function () {
    persistCodebuddyUI();
    App.closePage();
  };
  if (hasBridge()) {
    loadState().then(function () {
      if (state.configured) ensureTargets();
    });
  }
})(window.App = window.App || {});
