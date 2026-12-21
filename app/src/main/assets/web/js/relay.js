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
        renderBots(bots, r.url ? r.info : null);
        setStatus(r.url ? App.t("已保存中继") : App.t("已清除中继"), true);
      }).catch(showError);
    });
    form.appendChild(url);
    form.appendChild(save);
    root.appendChild(form);
    var info = el("p", "identity-hint");
    info.dataset.ui = "relay-info";
    root.appendChild(info);
    var bots = el("div", "identity-form");
    bots.dataset.ui = "relay-bots";
    root.appendChild(bots);
    if (current() && window.Agent.relayInfo) {
      bridge("relayInfo").then(function (r) {
        if (!r.url) return;
        info.textContent = describe(r.info);
        renderBots(bots, r.info);
      }).catch(function () {});
    }
    if (current()) renderPublic(root);
  }

  // My public profile (relay.md §6.1): card and shared statements in a public slot.
  function renderPublic(root) {
    if (!window.Agent.publicGet) return;
    var box = el("div", "identity-form");
    root.appendChild(el("div", "settings-sub-title", App.t("公开资料")));
    root.appendChild(el("p", "identity-hint",
      App.t("开启后，你的名片与你选择分享的声明放在中继的公开槽里，任何拿到地址的人都能读取并验签；变化时经中继同步自动更新。中继能看到这些内容，也能把它和你的 IP 对上。")));
    root.appendChild(box);
    function draw(r) {
      box.textContent = "";
      var toggle = button(r.on ? App.t("关闭公开资料") : App.t("开启公开资料"), r.on ? "ghost" : "primary", "relay-public-toggle", function () {
        busy(toggle, bridge("publicSet", [!r.on])).then(function (res) {
          draw(res);
          setStatus(res.on ? App.t("已公开") : App.t("已从中继撤下"), true);
        }).catch(showError);
      });
      box.appendChild(toggle);
      if (r.on && r.address) {
        box.appendChild(button(App.t("分享公开资料地址"), "ghost", "relay-public-share", function () {
          bridge("shareText", [r.address, App.t("公开资料地址")]).catch(showError);
        }, true));
      }
    }
    bridge("publicGet").then(draw).catch(showError);
  }

  // The relay's own bots (relay plan §6.4), from /v1/info: added like any public profile.
  function renderBots(box, info) {
    box.textContent = "";
    var list = (info && info.bots) || [];
    if (!list.length) return;
    box.appendChild(el("div", "settings-sub-title", App.t("中继的机器人")));
    box.appendChild(el("p", "identity-hint", App.t("由这个中继的运营者运行；运营者能读到发给它们的内容。")));
    list.forEach(function (b) {
      var row = el("div", "row");
      var name = el("span", "contact-name", b.name || "?");
      name.appendChild(App.botTag());
      row.appendChild(name);
      var add = button(App.t("加为联系人"), "ghost", "relay-bot-add", function () {
        busy(add, bridge("contactAdd", [JSON.stringify(b.address)])).then(function (r) {
          setStatus(App.t("已添加 ") + (r.contact ? (r.contact.petname || r.contact.nickname) : b.name), true);
        }).catch(showError);
      }, true);
      row.appendChild(add);
      box.appendChild(row);
    });
  }

  function describe(i) {
    if (!i) return "";
    return App.t("中继版本 ") + i.version + App.t("，单条上限 ") + Math.round(i.maxMessageBytes / 1024) +
      " KiB" + App.t("，保留 ") + i.retentionDays + App.t(" 天") +
      (i.defaultGroup ? App.t("；有默认群组（我 › 群组）") : "") +
      (i.sendPerMinute ? App.t("；每个发件密钥最多 ") + i.sendPerMinute + App.t(" 条/分钟") : "") +
      (i.botsAllowed === false ? App.t("；不欢迎机器人") : "");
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
