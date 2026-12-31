// Settings › Connect › SysMgr: server security proposals managed by sysmgr.
//
// Proposals live in sysmgr on the server; the phone reaches them through the
// codebuddy-service console channel (/api/sysmgr/* proxy, same pinned HTTPS
// connection and token as Connect › CodeBuddy). Signing is done locally with
// the remote-access device key (Approval via Agent.approvalSign).
(function (App) {
  "use strict";
  var $ = App.$, makeId = App.makeId, pending = App.pending, showError = App.showError;
  var state = {
    configured: false,
    proposals: [],
    error: "",
    detail: null,
  };

  function hasBridge() {
    return !!(window.Agent && window.Agent.codebuddyRequest);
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

  function req(path, method, body) {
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
    node.dataset.ui = ui;
    node.onclick = onClick;
    return node;
  }

  function loadState() {
    return new Promise(function (resolve) {
      try {
        var saved = JSON.parse(window.Agent.codebuddyState());
        state.configured = !!(saved && saved.configured);
      } catch (e) {
        state.configured = false;
      }
      resolve();
    });
  }

  function render() {
    var body = $("sysmgr-body");
    if (!body) return;
    body.textContent = "";
    if (!hasBridge()) {
      body.appendChild(el("p", "placeholder-note", App.t("SysMgr 只能在手机上的应用里访问。")));
      return;
    }
    if (!state.configured) {
      body.appendChild(el("p", "placeholder-note", App.t("请先在 设置 › 连接 › CodeBuddy 连接服务器控制台（SysMgr 提议经该服务的 /api/sysmgr 通道访问）。")));
      return;
    }
    var panel = el("div", "codebuddy-panel");
    var row = el("div", "row");
    row.appendChild(button(App.t("刷新"), "ghost", "sysmgr-refresh", function () {
      loadProposals().then(function () {
        if (state.detail) openProposal(state.detail.id);
      });
    }));
    panel.appendChild(row);
    var list = el("div", "codebuddy-proposal-list");
    list.id = "sysmgr-proposals-list";
    panel.appendChild(list);
    var detail = el("div", "codebuddy-proposal-detail");
    detail.id = "sysmgr-proposal-detail";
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

  function loadProposals() {
    if (!state.configured) return Promise.resolve();
    return req("/api/sysmgr/proposals?limit=100").then(function (data) {
      state.proposals = (data && data.items) || [];
      state.error = "";
      renderProposals();
    }).catch(function (e) {
      state.proposals = [];
      state.error = (e && e.message) || App.t("读取提议失败");
      renderProposals();
    });
  }

  function renderProposals() {
    var list = $("sysmgr-proposals-list");
    if (!list) return;
    list.textContent = "";
    if (state.error) {
      list.appendChild(el("p", "placeholder-note", state.error));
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
      item.appendChild(button(App.t("查看"), "ghost", "sysmgr-proposal-open", function () { openProposal(p.id); }));
      list.appendChild(item);
    });
  }

  function openProposal(id) {
    return req("/api/sysmgr/proposals/" + encodeURIComponent(id)).then(function (detail) {
      state.detail = detail;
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
        return req("/api/sysmgr/proposals/" + detail.id + "/decide", "POST", { approval: approval });
      })
      .then(function (updated) {
        state.detail = updated;
        renderProposalDetail();
        return loadProposals();
      })
      .catch(showError);
  }

  function commentProposal(detail, text) {
    var body = String(text || "").trim();
    if (!body) return Promise.resolve();
    return req("/api/sysmgr/proposals/" + detail.id + "/comments", "POST", { author: "mobile-agent", body: body })
      .then(function () { return openProposal(detail.id); })
      .catch(showError);
  }

  function renderProposalDetail() {
    var box = $("sysmgr-proposal-detail");
    if (!box) return;
    box.textContent = "";
    var d = state.detail;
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
      row.appendChild(button(App.t("批准并签名"), "primary", "sysmgr-proposal-approve", function () { signProposal(d, "approve"); }));
      row.appendChild(button(App.t("拒绝并签名"), "ghost danger", "sysmgr-proposal-reject", function () { signProposal(d, "reject"); }));
      box.appendChild(row);
      var input = el("textarea", "codebuddy-proposal-input");
      input.placeholder = App.t("追加意见…");
      input.rows = 2;
      var send = button(App.t("发意见"), "ghost", "sysmgr-proposal-comment", function () {
        commentProposal(d, input.value).then(function () { input.value = ""; });
      });
      box.appendChild(input);
      box.appendChild(send);
    }
  }

  function openSysmgrPage() {
    App.openPage("sysmgr");
    if (!hasBridge()) { render(); return Promise.resolve(); }
    return loadState().then(function () {
      render();
      if (!state.configured) return;
      return loadProposals();
    });
  }

  App.openSysmgrPage = openSysmgrPage;
  App.sysmgrBack = function () { App.closePage(); };
})(window.App = window.App || {});
