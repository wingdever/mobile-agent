// Settings › Relay (ledger/plans/relay.md §7): the address of my relay, a
// network-relay server that holds encrypted messages between contacts.
// Part of the H5 app: scripts load in order and share window.App (see index.html).
//
// On the bridge only (window.Agent.relay*), never RPC.
(function (App) {
  "use strict";
  var setStatus = App.setStatus, showError = App.showError;
  var ui = App.identityUi, bridge = ui.bridge, el = ui.el, button = ui.button, field = ui.field, busy = ui.busy;

  function current() {
    try { return JSON.parse(window.Agent.relayGet()).url || ""; } catch (e) { return ""; }
  }

  function renderRelaySettings(body) {
    var root = el("div", "identity-page");
    body.appendChild(root);
    if (!window.Agent || !window.Agent.relayGet) {
      root.appendChild(el("p", "placeholder-note", App.t("此版本不支持中继")));
      return;
    }
    root.appendChild(el("p", "identity-lead",
      App.t("中继替不在同一网络的联系人转交消息。消息由你签名后加密，中继读不到内容，也认不出你是谁。")));
    root.appendChild(el("p", "identity-hint",
      App.t("填你自己运行的 network-relay，或朋友的中继。须为 https 地址；http 只限本机（127.0.0.1，如经 adb reverse）。")));
    var form = el("div", "identity-form");
    var url = field("input", "relay-url", App.t("中继地址，如 https://relay.example.com"), current());
    url.removeAttribute("data-ui-protected");
    url.type = "url";
    var save = button(App.t("检查并保存"), "primary", "relay-save", function () {
      busy(save, bridge("relaySet", [url.value])).then(function (r) {
        info.textContent = r.url ? describe(r.info) : "";
        setStatus(r.url ? App.t("已保存中继") : App.t("已清除中继"), true);
      }).catch(showError);
    });
    form.appendChild(url);
    form.appendChild(save);
    root.appendChild(form);
    var info = el("p", "identity-hint");
    info.dataset.ui = "relay-info";
    root.appendChild(info);
  }

  function describe(i) {
    if (!i) return "";
    return App.t("中继版本 ") + i.version + App.t("，单条上限 ") + Math.round(i.maxMessageBytes / 1024) +
      " KiB" + App.t("，保留 ") + i.retentionDays + App.t(" 天");
  }

  // Fetch, take, send: used by the Contacts page.
  function sync(btn) {
    var p = bridge("relaySync").then(function (r) {
      var text = App.t("收到 ") + r.received + App.t(" 条，发出 ") + r.sent + App.t(" 条");
      if (r.failed || (r.errors && r.errors.length)) text += App.t("；有问题：") + (r.errors || []).join("；");
      setStatus(text, !(r.errors && r.errors.length));
      return r;
    });
    return btn ? busy(btn, p) : p;
  }

  App.renderRelaySettings = renderRelaySettings;
  App.relayUrl = current;
  App.relaySync = sync;
})(window.App);
