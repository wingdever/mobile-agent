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
    showEnded: false,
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

  function fmtTime(ms) {
    if (!ms) return "";
    try {
      var d = new Date(ms);
      var pad = function (n) { return String(n).padStart(2, "0"); };
      return (d.getMonth() + 1) + "/" + d.getDate() + " " + pad(d.getHours()) + ":" + pad(d.getMinutes());
    } catch (e) {
      return "";
    }
  }

  function shortFp(fp) {
    var s = String(fp || "");
    return s.length > 24 ? s.slice(0, 16) + "…" + s.slice(-6) : s;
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

  function statusClass(status) {
    if (status === "pending") return "pending";
    if (status === "executed" || status === "approved") return "ok";
    if (status === "failed" || status === "rejected") return "bad";
    return "muted";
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
    var wrap = el("div", "sysmgr-wrap");
    var bar = el("div", "sysmgr-toolbar");
    var summary = el("div", "sysmgr-summary");
    summary.id = "sysmgr-summary";
    bar.appendChild(summary);
    bar.appendChild(button(App.t("刷新"), "ghost sysmgr-refresh", "sysmgr-refresh", function () {
      loadProposals().then(function () {
        if (state.detail) openProposal(state.detail.id);
      });
    }));
    wrap.appendChild(bar);
    var detail = el("div", "sysmgr-detail-slot");
    detail.id = "sysmgr-proposal-detail";
    wrap.appendChild(detail);
    var list = el("div", "sysmgr-list");
    list.id = "sysmgr-proposals-list";
    wrap.appendChild(list);
    body.appendChild(wrap);
    renderSummary();
    renderProposals();
    renderProposalDetail();
  }

  function renderSummary() {
    var node = $("sysmgr-summary");
    if (!node) return;
    node.textContent = "";
    var counts = { pending: 0, done: 0, failed: 0 };
    state.proposals.forEach(function (p) {
      if (p.status === "pending") counts.pending++;
      else if (p.status === "executed" || p.status === "approved") counts.done++;
      else if (p.status === "failed" || p.status === "rejected") counts.failed++;
    });
    function chip(label, value, cls) {
      var c = el("span", "sysmgr-chip " + cls);
      c.appendChild(el("strong", null, String(value)));
      c.appendChild(el("span", null, " " + label));
      return c;
    }
    node.appendChild(chip(App.t("待议"), counts.pending, "pending"));
    node.appendChild(chip(App.t("已执行"), counts.done, "ok"));
    node.appendChild(chip(App.t("执行失败"), counts.failed, "bad"));
  }

  function loadProposals() {
    if (!state.configured) return Promise.resolve();
    return req("/api/sysmgr/proposals?limit=100").then(function (data) {
      state.proposals = (data && data.items) || [];
      state.error = "";
      renderSummary();
      renderProposals();
    }).catch(function (e) {
      state.proposals = [];
      state.error = (e && e.message) || App.t("读取提议失败");
      renderSummary();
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
    var active = state.proposals.filter(function (p) { return p.status === "pending"; });
    var ended = state.proposals.filter(function (p) { return p.status !== "pending"; });

    if (!active.length) {
      list.appendChild(el("p", "sysmgr-empty-center", App.t("没有待议提议")));
    }
    active.forEach(function (p) { list.appendChild(renderProposalItem(p)); });

    if (ended.length) {
      var toggle = button(
        (state.showEnded ? App.t("隐藏已结束") : App.t("显示已结束")) + " (" + ended.length + ")",
        "ghost sysmgr-ended-toggle",
        "sysmgr-ended-toggle",
        function () {
          state.showEnded = !state.showEnded;
          renderProposals();
        }
      );
      list.appendChild(toggle);
      if (state.showEnded) ended.forEach(function (p) { list.appendChild(renderProposalItem(p)); });
    }
  }

  function isRunning(d) {
    return d.status === "approved" && d.executor === "codebuddy" && !!d.executorRef && !d.pausedAt;
  }
  function isPaused(d) {
    return d.status === "approved" && d.executor === "codebuddy" && !!d.pausedAt;
  }
  function displayStatus(d) {
    if (isRunning(d)) return { label: App.t("执行中"), cls: "running" };
    if (isPaused(d)) return { label: App.t("已暂停"), cls: "paused" };
    return { label: proposalStatusLabel(d.status), cls: statusClass(d.status) };
  }

  function renderProposalItem(p) {
    var st = displayStatus(p);
    var cls = "sysmgr-item status-" + st.cls;
    if (state.detail && state.detail.id === p.id) cls += " selected";
    var card = el("article", cls);
    card.dataset.ui = "sysmgr-proposal";
    card.onclick = function () { openProposal(p.id); };

    var top = el("div", "sysmgr-item-top");
    top.appendChild(el("span", "sysmgr-id", "#" + p.id));
    top.appendChild(el("span", "sysmgr-action", p.action));
    top.appendChild(el("span", "sysmgr-pill " + st.cls, st.label));
    card.appendChild(top);

    var args = JSON.stringify(p.args || {});
    if (args && args !== "{}") card.appendChild(el("div", "sysmgr-args", args));
    if (p.analysis) card.appendChild(el("p", "sysmgr-excerpt", p.analysis));

    var foot = el("div", "sysmgr-item-foot");
    var meta = [];
    if (p.source) meta.push(p.source);
    meta.push(fmtTime(p.createdAt));
    foot.appendChild(el("span", "sysmgr-meta", meta.join(" · ")));
    foot.appendChild(el("span", "sysmgr-arrow", "›"));
    card.appendChild(foot);
    return card;
  }

  function openProposal(id) {
    return req("/api/sysmgr/proposals/" + encodeURIComponent(id)).then(function (detail) {
      state.detail = detail;
      renderProposals();
      renderProposalDetail();
      if (isRunning(detail)) return refreshProgress(detail);
    }).catch(showError);
  }

  function refreshProgress(detail) {
    return req("/api/sysmgr/proposals/" + detail.id + "/progress").then(function (updated) {
      state.detail = updated;
      renderProposalDetail();
      return loadProposals();
    }).catch(showError);
  }

  function interruptProposal(detail) {
    confirmDecision(detail, "reject", "interrupt").then(function (ok) {
      if (!ok) return null;
      return req("/api/sysmgr/proposals/" + detail.id + "/interrupt", "POST", {}).then(function (updated) {
        state.detail = updated;
        renderProposalDetail();
        return loadProposals();
      }).catch(showError);
    });
  }

  function resumeProposal(detail) {
    return req("/api/sysmgr/proposals/" + detail.id + "/resume", "POST", {}).then(function (updated) {
      state.detail = updated;
      renderProposalDetail();
      return loadProposals();
    }).catch(showError);
  }

  function closeDetail() {
    state.detail = null;
    renderProposals();
    renderProposalDetail();
  }

  function executorLabel(detail) {
    return detail.executor === "codebuddy" ? "CodeBuddy" : App.t("SysMgr 助手");
  }

  /** 自定义确认弹层：展示被签名的提议摘要，确认后 resolve(true)。revoke=true 时为撤销批准文案。 */
  function confirmDecision(detail, choice, mode) {
    return new Promise(function (resolve) {
      var approve = choice === "approve";
      var revoke = mode === "revoke";
      var interrupt = mode === "interrupt";
      var backdrop = el("div", "sysmgr-modal-backdrop");
      backdrop.dataset.ui = "sysmgr-confirm";
      var sheet = el("div", "sysmgr-modal " + (approve ? "approve" : "reject"));
      sheet.setAttribute("role", "dialog");
      sheet.setAttribute("aria-modal", "true");

      var grip = el("div", "sysmgr-modal-grip");
      sheet.appendChild(grip);

      var head = el("div", "sysmgr-modal-head");
      head.appendChild(el("span", "sysmgr-modal-dot " + (approve ? "ok" : "bad")));
      var titles = el("div", "sysmgr-modal-titles");
      titles.appendChild(
        el(
          "div",
          "sysmgr-modal-title",
          interrupt ? App.t("打断执行") : revoke ? App.t("撤销批准") : approve ? App.t("批准并签名") : App.t("拒绝并签名")
        )
      );
      titles.appendChild(
        el(
          "div",
          "sysmgr-modal-sub",
          interrupt
            ? App.t("取消当前 CodeBuddy 执行，保留进度以便恢复")
            : revoke
              ? App.t("用本机设备密钥签名，撤回刚才的批准")
              : App.t("用本机设备密钥签名并把决定提交给 sysmgr")
        )
      );
      head.appendChild(titles);
      sheet.appendChild(head);

      var card = el("div", "sysmgr-modal-card");
      function row(label, valueNode, mono) {
        var line = el("div", "sysmgr-modal-row");
        line.appendChild(el("span", "sysmgr-modal-label", label));
        if (typeof valueNode === "string") line.appendChild(el("span", mono ? "sysmgr-modal-value mono" : "sysmgr-modal-value", valueNode));
        else line.appendChild(valueNode);
        card.appendChild(line);
      }
      row(App.t("提议"), "#" + detail.id + " · " + detail.action, false);
      row(App.t("参数"), JSON.stringify(detail.args || {}), true);
      row(App.t("执行者"), executorLabel(detail), false);
      sheet.appendChild(card);

      sheet.appendChild(
        el(
          "p",
          "sysmgr-modal-note",
          interrupt
            ? App.t("打断后已做的步骤不会回滚，可在详情里恢复执行。")
            : revoke
              ? App.t("撤销后提议将变为已拒绝，不会交给执行者。")
              : App.t("签名有效期 10 分钟；批准后按执行者移交执行，拒绝则直接结束该提议。")
        )
      );

      var actions = el("div", "sysmgr-modal-actions");
      var cancelBtn = button(App.t("取消"), "ghost sysmgr-modal-cancel", "sysmgr-confirm-cancel", function () { close(false); });
      var confirmLabel = interrupt
        ? App.t("确认打断")
        : revoke
          ? App.t("确认撤销")
          : approve
            ? App.t("确认批准")
            : App.t("确认拒绝");
      var confirmBtn = button(confirmLabel, (approve ? "primary" : "danger-fill") + " sysmgr-modal-confirm", "sysmgr-confirm-ok", function () { close(true); });
      actions.appendChild(cancelBtn);
      actions.appendChild(confirmBtn);
      sheet.appendChild(actions);

      function close(result) {
        document.removeEventListener("keydown", onKey);
        if (backdrop.parentNode) backdrop.parentNode.removeChild(backdrop);
        resolve(!!result);
      }
      function onKey(event) {
        if (event.key === "Escape") close(false);
      }
      backdrop.onclick = function (event) {
        if (event.target === backdrop) close(false);
      };
      document.addEventListener("keydown", onKey);
      backdrop.appendChild(sheet);
      document.body.appendChild(backdrop);
      try { confirmBtn.focus(); } catch (e) {}
    });
  }

  function signProposal(detail, choice) {
    if (!window.Agent || !window.Agent.approvalSign) {
      showError(new Error(App.t("当前客户端不支持设备签名")));
      return;
    }
    confirmDecision(detail, choice).then(function (ok) {
      if (!ok) return null;
      var expires = String(Date.now() + 10 * 60 * 1000);
      return bridge("approvalSign", [String(detail.id), detail.action, JSON.stringify(detail.args || {}), choice, expires])
        .then(function (approval) {
          return req("/api/sysmgr/proposals/" + detail.id + "/decide", "POST", { approval: approval });
        })
        .then(function (updated) {
          state.detail = updated;
          renderProposalDetail();
          return loadProposals();
        })
        .catch(showError);
    });
  }

  function revokeProposal(detail) {
    if (!window.Agent || !window.Agent.approvalSign) {
      showError(new Error(App.t("当前客户端不支持设备签名")));
      return;
    }
    confirmDecision(detail, "reject", "revoke").then(function (ok) {
      if (!ok) return null;
      var expires = String(Date.now() + 10 * 60 * 1000);
      // 撤销 = 对同一提议再签一个 reject（绑定同一提议/动作/参数）
      return bridge("approvalSign", [String(detail.id), detail.action, JSON.stringify(detail.args || {}), "reject", expires])
        .then(function (approval) {
          return req("/api/sysmgr/proposals/" + detail.id + "/revoke", "POST", { approval: approval });
        })
        .then(function (updated) {
          state.detail = updated;
          renderProposalDetail();
          return loadProposals();
        })
        .catch(showError);
    });
  }

  function canRevoke(d) {
    return d.status === "approved" && d.executor === "codebuddy" && !d.executorRef;
  }

  function commentProposal(detail, text) {
    var body = String(text || "").trim();
    if (!body) return Promise.resolve();
    return req("/api/sysmgr/proposals/" + detail.id + "/comments", "POST", { author: "mobile-agent", body: body })
      .then(function () { return openProposal(detail.id); })
      .catch(showError);
  }

  function kvRow(label, valueNode) {
    var row = el("div", "sysmgr-kv-row");
    row.appendChild(el("dt", null, label));
    var dd = el("dd");
    if (typeof valueNode === "string") dd.textContent = valueNode;
    else if (valueNode) dd.appendChild(valueNode);
    row.appendChild(dd);
    return row;
  }

  function renderProgressCard(d, paused) {
    var box = el("div", "sysmgr-progress" + (paused ? " paused" : ""));
    var head = el("div", "sysmgr-progress-head");
    head.appendChild(el("span", "sysmgr-progress-title", paused ? App.t("已暂停，可恢复执行") : App.t("执行中（CodeBuddy）")));
    if (d.progressAt) head.appendChild(el("span", "sysmgr-progress-time", fmtTime(d.progressAt)));
    box.appendChild(head);
    if (d.executorRef) box.appendChild(el("div", "sysmgr-progress-ref", App.t("派工") + "：" + d.executorRef));

    var prog = d.progress;
    if (prog && typeof prog === "object") {
      if (prog.lastTool && prog.lastTool.name) {
        box.appendChild(
          el("div", "sysmgr-progress-tool", App.t("最近工具") + "：" + prog.lastTool.name + (prog.lastTool.status ? " · " + prog.lastTool.status : ""))
        );
      }
      if (prog.text) {
        var tail = String(prog.text);
        if (tail.length > 600) tail = "…" + tail.slice(-600);
        box.appendChild(el("div", "sysmgr-progress-text", tail));
      } else if (prog.state === "running") {
        box.appendChild(el("p", "sysmgr-empty", App.t("暂无文本进展")));
      }
      if (Array.isArray(prog.tools) && prog.tools.length) {
        var steps = prog.tools.map(function (t) { return t.name + (t.status ? "(" + t.status + ")" : ""); }).join(" → ");
        box.appendChild(el("div", "sysmgr-progress-tools", steps));
      }
    } else if (!paused) {
      box.appendChild(el("p", "sysmgr-empty", App.t("暂无进度，点刷新进度查看")));
    }

    var row = el("div", "sysmgr-progress-actions");
    if (paused) {
      row.appendChild(button(App.t("恢复执行"), "primary sysmgr-resume", "sysmgr-proposal-resume", function () { resumeProposal(d); }));
    } else {
      row.appendChild(button(App.t("刷新进度"), "ghost sysmgr-refresh-progress", "sysmgr-proposal-progress", function () { refreshProgress(d); }));
      row.appendChild(button(App.t("打断执行"), "ghost danger sysmgr-interrupt", "sysmgr-proposal-interrupt", function () { interruptProposal(d); }));
    }
    box.appendChild(row);
    return box;
  }

  function renderProposalDetail() {
    var slot = $("sysmgr-proposal-detail");
    if (!slot) return;
    slot.textContent = "";
    var d = state.detail;
    if (!d) return;

    var dst = displayStatus(d);
    var card = el("section", "sysmgr-detail status-" + dst.cls);
    var head = el("div", "sysmgr-detail-head");
    var title = el("div", "sysmgr-detail-title");
    title.appendChild(el("span", "sysmgr-id", "#" + d.id));
    title.appendChild(el("span", "sysmgr-action", d.action));
    head.appendChild(title);
    head.appendChild(el("span", "sysmgr-pill " + dst.cls, dst.label));
    head.appendChild(button(App.t("收起"), "ghost sysmgr-close", "sysmgr-proposal-close", closeDetail));
    card.appendChild(head);

    var kv = el("dl", "sysmgr-kv");
    var argsCode = el("code", "sysmgr-code", JSON.stringify(d.args || {}));
    kv.appendChild(kvRow(App.t("参数"), argsCode));
    kv.appendChild(kvRow(App.t("执行者"), executorLabel(d)));
    if (d.analysis) kv.appendChild(kvRow(App.t("分析"), d.analysis));
    if (d.rollback) kv.appendChild(kvRow(App.t("回滚"), d.rollback));
    if (d.result) {
      var res = el("pre", "sysmgr-pre", (d.result.ok ? "OK" : "FAILED") +
        (d.result.error ? " — " + d.result.error : "") +
        (d.result.stderr ? "\n" + d.result.stderr : "") +
        (d.result.stdout ? "\n" + d.result.stdout : ""));
      kv.appendChild(kvRow(App.t("结果"), res));
    }
    if (d.decisionChoice) {
      kv.appendChild(kvRow(App.t("决定"), d.decisionChoice + " · " + shortFp(d.decisionDevice)));
    }
    var meta = [];
    if (d.source) meta.push(d.source);
    meta.push(App.t("创建") + " " + fmtTime(d.createdAt));
    meta.push(App.t("过期") + " " + fmtTime(d.expiresAt));
    kv.appendChild(kvRow(App.t("来源"), meta.join(" · ")));
    card.appendChild(kv);

    if (d.status === "pending") {
      var actions = el("div", "sysmgr-actions");
      actions.appendChild(button(App.t("批准并签名"), "primary sysmgr-approve", "sysmgr-proposal-approve", function () { signProposal(d, "approve"); }));
      actions.appendChild(button(App.t("拒绝并签名"), "ghost danger sysmgr-reject", "sysmgr-proposal-reject", function () { signProposal(d, "reject"); }));
      card.appendChild(actions);
    }
    if (canRevoke(d)) {
      var grace = el("div", "sysmgr-grace");
      grace.appendChild(
        el(
          "div",
          "sysmgr-grace-text",
          App.t("已批准，等待移交执行者") + (d.dispatchAt ? "（" + fmtTime(d.dispatchAt) + "）" : "") + " · " + App.t("缓冲期内可撤销")
        )
      );
      grace.appendChild(button(App.t("撤销批准"), "ghost danger sysmgr-revoke", "sysmgr-proposal-revoke", function () { revokeProposal(d); }));
      card.appendChild(grace);
    } else if (isRunning(d)) {
      card.appendChild(renderProgressCard(d, false));
    } else if (isPaused(d)) {
      card.appendChild(renderProgressCard(d, true));
    }

    var comments = d.comments || [];
    var section = el("div", "sysmgr-comments");
    section.appendChild(el("div", "sysmgr-section-title", App.t("意见") + " (" + comments.length + ")"));
    if (!comments.length) section.appendChild(el("p", "sysmgr-empty", App.t("暂无意见")));
    comments.forEach(function (c) {
      var bubble = el("div", "sysmgr-comment");
      var chead = el("div", "sysmgr-comment-head");
      chead.appendChild(el("strong", null, c.author));
      chead.appendChild(el("span", "sysmgr-comment-time", fmtTime(c.createdAt)));
      bubble.appendChild(chead);
      bubble.appendChild(el("div", "sysmgr-comment-body", c.body));
      section.appendChild(bubble);
    });
    if (d.status === "pending") {
      var input = el("textarea", "sysmgr-input");
      input.placeholder = App.t("追加意见…");
      input.rows = 2;
      var send = button(App.t("发意见"), "ghost sysmgr-send", "sysmgr-proposal-comment", function () {
        commentProposal(d, input.value).then(function () { input.value = ""; });
      });
      var form = el("div", "sysmgr-comment-form");
      form.appendChild(input);
      form.appendChild(send);
      section.appendChild(form);
    }
    card.appendChild(section);
    slot.appendChild(card);
    try { slot.scrollIntoView({ block: "nearest", behavior: "smooth" }); } catch (e) {}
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
