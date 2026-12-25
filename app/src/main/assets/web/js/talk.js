// Talk (ledger/plans/relay.md §7.2): people, not agents. One list of public
// groups and direct chats with contacts, newest first, with the relay's
// default group pinned; each opens in the talk-chat page.
// Part of the H5 app: scripts load in order and share window.App (see index.html).
//
// On the bridge only (window.Agent.talk*, group*), never RPC: the agents get
// no tools for Talk, and its send and join controls are data-ui-protected, so
// the UI assistant and device-link can look, not press.
(function (App) {
  "use strict";
  var $ = App.$, state = App.state, setStatus = App.setStatus, showError = App.showError;
  var ui = App.identityUi, bridge = ui.bridge, el = ui.el, button = ui.button, busy = ui.busy, shortId = ui.shortId;

  function available() { return !!(window.Agent && window.Agent.talkList); }

  function onTalkTab() { return !state.page && state.tab === "talk"; }

  function onChat(key) { return state.page === "talk-chat" && state.talkItem === key; }

  function when(at) {
    if (!at) return "";
    var d = new Date(at);
    if (isNaN(d.getTime())) return "";
    var now = new Date();
    var pad = function (n) { return (n < 10 ? "0" : "") + n; };
    if (d.toDateString() === now.toDateString()) return pad(d.getHours()) + ":" + pad(d.getMinutes());
    return (d.getMonth() + 1) + "/" + d.getDate();
  }

  /* ---------- Unread badge (sidebar) ---------- */

  function setBadge(n) {
    var badge = $("talk-badge");
    if (!badge) return;
    badge.textContent = n > 99 ? "99+" : String(n || "");
    badge.classList.toggle("hidden", !n);
  }

  function refreshBadge() {
    if (!available() || !window.Agent.talkUnread) return;
    bridge("talkUnread").then(function (r) { setBadge(r.unread); }).catch(function () {});
  }

  /* ---------- Sidebar: Agents | People ---------- */

  // The sidebar shows agent chats or people (groups and direct chats); the
  // choice is remembered. People opens a conversation straight in the main area.
  var MODE_KEY = "sidebarMode";

  function sidebarMode() {
    try { return localStorage.getItem(MODE_KEY) === "people" ? "people" : "agents"; } catch (e) { return "agents"; }
  }

  function setSidebarMode(mode) {
    if (!App.featureOn("people")) mode = "agents"; // People turned off: the switch is hidden, its side kept
    else try { localStorage.setItem(MODE_KEY, mode); } catch (e) { /* private mode */ }
    var people = mode === "people";
    $("sidebar-mode-agents").classList.toggle("active", !people);
    $("sidebar-mode-people").classList.toggle("active", people);
    $("sidebar-mode-agents").setAttribute("aria-selected", String(!people));
    $("sidebar-mode-people").setAttribute("aria-selected", String(people));
    $("sidebar-agents").classList.toggle("hidden", people);
    $("sidebar-people").classList.toggle("hidden", !people);
    if (people) loadPeople();
    if (App.remoteSync) App.remoteSync.updateListSubscription();
  }

  function peopleShown() { return state.sidebarOpen && App.featureOn("people") && sidebarMode() === "people"; }

  function loadPeople() {
    var box = $("sidebar-people-list");
    if (!available()) {
      box.textContent = "";
      box.appendChild(el("p", "placeholder-note", App.t("此版本不支持交流")));
      return;
    }
    bridge("talkList").then(renderPeople).catch(function (e) {
      box.textContent = "";
      box.appendChild(el("p", "placeholder-note", e.message));
    });
  }

  function renderPeople(r) {
    var box = $("sidebar-people-list");
    box.textContent = "";
    setBadge(r.unread);
    if (!r.canSign || !r.hasRelay) {
      box.appendChild(el("p", "placeholder-note", !r.canSign ? App.t("先创建身份，才能和别人交流。") : App.t("要和不在身边的人交流，先填一个中继地址。")));
      box.appendChild(button(!r.canSign ? App.t("创建身份") : App.t("设置中继"), "ghost small", "sidebar-people-setup", function () {
        App.toggleSidebar(false);
        App.openSettingsItem(!r.canSign ? "identity" : "relay");
      }, true));
      if (!r.canSign) return;
    }
    if (r.suggestDefault) {
      var row = el("button", "talk-row talk-suggest");
      row.dataset.ui = "people-default";
      row.appendChild(el("span", "talk-avatar", "#"));
      var text = el("span", "talk-text");
      text.appendChild(el("span", "talk-name", App.t("你的中继有默认群组")));
      text.appendChild(el("span", "talk-last", App.t("去看看？只读加入，之后可申请发帖")));
      row.appendChild(text);
      row.onclick = function () {
        busy(row, bridge("talkOpenDefault")).then(function (res) {
          App.toggleSidebar(false);
          openTalkChat("group:" + res.group.id);
        }).catch(showError);
      };
      box.appendChild(row);
    }
    var items = r.conversations || [];
    if (!items.length && !r.suggestDefault) box.appendChild(el("p", "placeholder-note", App.t("还没有会话")));
    items.forEach(function (c) {
      var row = convRow(c, "people-conversation");
      if (state.page === "talk-chat" && state.talkItem === c.key) row.classList.add("active");
      row.onclick = function () {
        App.toggleSidebar(false);
        openTalkChat(c.key);
      };
      box.appendChild(row);
    });
  }

  /* ---------- List ---------- */

  function loadTalk() {
    var body = $("talk-body");
    if (!available()) {
      body.textContent = "";
      body.appendChild(el("p", "placeholder-note", App.t("此版本不支持交流")));
      return;
    }
    bridge("talkList").then(function (r) { if (onTalkTab()) renderList(r); }).catch(showError);
  }

  function refresh(btn) {
    var p = bridge("talkRefresh").then(function (r) {
      if (r.errors && r.errors.length) setStatus(App.t("有问题：") + r.errors.join("；"), false);
      else if (r.received) setStatus(App.t("收到 ") + r.received + App.t(" 条新消息"), true);
      if (onTalkTab()) renderList(r);
      return r;
    });
    return (btn ? busy(btn, p) : p).catch(showError);
  }

  function renderList(r) {
    var body = $("talk-body");
    body.textContent = "";
    setBadge(r.unread);
    if (!r.canSign) {
      body.appendChild(el("p", "identity-hint talk-hint", App.t("先创建身份，才能和别人交流。")));
      body.appendChild(button(App.t("创建身份"), "primary", "talk-identity", function () { App.openSettingsItem("identity"); }, true));
      return;
    }
    if (!r.hasRelay) {
      body.appendChild(el("p", "identity-hint talk-hint", App.t("要和不在身边的人交流，先填一个中继地址。")));
      body.appendChild(button(App.t("设置中继"), "ghost", "talk-relay", function () { App.openSettingsItem("relay"); }, true));
    }
    // The relay's default group, offered but never joined without asking (§6.2.1).
    if (r.suggestDefault) {
      var row = el("button", "talk-row talk-suggest");
      row.dataset.ui = "talk-default";
      row.appendChild(el("span", "talk-avatar", "#"));
      var text = el("span", "talk-text");
      text.appendChild(el("span", "talk-name", App.t("你的中继有默认群组")));
      text.appendChild(el("span", "talk-last", App.t("去看看？只读加入，之后可申请发帖")));
      row.appendChild(text);
      row.onclick = function () {
        busy(row, bridge("talkOpenDefault")).then(function (res) {
          openTalkChat("group:" + res.group.id);
        }).catch(showError);
      };
      body.appendChild(row);
    }
    var list = el("div", "talk-list");
    list.dataset.ui = "talk-list";
    var items = r.conversations || [];
    if (!items.length) {
      list.appendChild(el("p", "placeholder-note", App.t("还没有会话。点「＋」开始私聊或加入群组。")));
    }
    items.forEach(function (c) { list.appendChild(convRow(c)); });
    body.appendChild(list);
  }

  function convRow(c, uiName) {
    var row = el("button", "talk-row" + (c.pinned ? " talk-pinned" : ""));
    row.dataset.ui = uiName || "talk-conversation";
    row.dataset.uiKey = c.key;
    row.appendChild(el("span", "talk-avatar" + (c.kind === "group" ? " talk-avatar-group" : ""),
      c.kind === "group" ? "#" : (Array.from(c.name)[0] || "?")));
    var text = el("span", "talk-text");
    var top = el("span", "talk-top");
    top.appendChild(el("span", "talk-name", c.name));
    if (c.bot) top.appendChild(App.botTag());
    if (c.kind === "group") top.appendChild(el("span", "talk-tag", c.pinned ? App.t("默认 · 公开") : App.t("公开")));
    top.appendChild(el("span", "talk-time", when(c.at)));
    text.appendChild(top);
    text.appendChild(el("span", "talk-last", c.last || (c.kind === "dm" ? App.t("已连通，还没有消息") : App.t("还没有帖子"))));
    row.appendChild(text);
    if (c.unread) row.appendChild(el("span", "talk-unread", c.unread > 99 ? "99+" : String(c.unread)));
    row.onclick = function () { openTalkChat(c.key); };
    return row;
  }

  /* ---------- New ---------- */

  function pickContact() {
    bridge("contactList").then(function (r) {
      var body = $("talk-body");
      body.textContent = "";
      body.appendChild(el("p", "identity-hint talk-hint", App.t("选一个联系人。只有经中继连通的才能私聊。")));
      var list = el("div", "talk-list");
      (r.contacts || []).forEach(function (c) {
        var row = el("button", "talk-row");
        row.dataset.ui = "talk-pick-contact";
        row.dataset.uiKey = c.id;
        var name = c.petname || c.nickname;
        row.appendChild(el("span", "talk-avatar", Array.from(name)[0] || "?"));
        var text = el("span", "talk-text");
        text.appendChild(el("span", "talk-name", name));
        text.appendChild(el("span", "talk-last", shortId(c.id)));
        row.appendChild(text);
        row.onclick = function () { openTalkChat("dm:" + c.id); };
        list.appendChild(row);
      });
      if (!(r.contacts || []).length) list.appendChild(el("p", "placeholder-note", App.t("还没有联系人")));
      body.appendChild(list);
      body.appendChild(button(App.t("返回会话列表"), "ghost", "talk-pick-cancel", loadTalk, true));
    }).catch(showError);
  }

  /* ---------- One conversation ---------- */

  function openTalkChat(key) {
    if (!key) return;
    state.talkItem = key;
    App.openPage("talk-chat");
    $("talk-chat-title").textContent = "";
    $("talk-messages").textContent = "";
    $("talk-notice").classList.add("hidden");
    $("talk-input").value = "";
    loadChat(key, true);
  }

  function loadChat(key, scroll) {
    var kind = key.slice(0, key.indexOf(":"));
    var id = key.slice(key.indexOf(":") + 1);
    var p = kind === "dm" ? bridge("talkDirect", [id]) : bridge("groupGet", [id]);
    return p.then(function (r) {
      if (onChat(key)) render(key, kind, r, scroll);
      refreshBadge();
      return r;
    }).catch(function (e) {
      if (!onChat(key)) return;
      $("talk-messages").textContent = "";
      $("talk-messages").appendChild(el("p", "placeholder-note", e.message));
    });
  }

  function render(key, kind, r, scroll) {
    var box = $("talk-messages");
    var input = $("talk-input");
    var notice = $("talk-notice");
    var composer = $("talk-composer");
    var items, canSend, hint;
    box.textContent = "";
    notice.textContent = "";
    notice.classList.add("hidden");
    if (kind === "dm") {
      $("talk-chat-title").textContent = r.contact.name;
      items = (r.messages || []).map(function (m) { return { id: m.id, mine: m.mine, text: m.text, at: m.at }; });
      canSend = r.connected;
      hint = App.t("端到端加密，只有对方能读");
      if (!r.connected) {
        showNotice(r.hasRelay ? App.t("还没和对方连通：先在联系人页发送连接邀请。")
          : App.t("先在设置 › 中继填写你的中继地址。"),
        r.hasRelay ? App.t("打开联系人") : App.t("设置中继"), function () {
          App.openSettingsItem(r.hasRelay ? "contact:" + r.contact.id : "relay");
        });
      }
    } else {
      var g = r.group;
      $("talk-chat-title").textContent = g.name;
      items = (r.posts || []).map(function (p) {
        return { id: p.id, mine: p.mine, bot: p.bot, text: p.text, at: p.at, name: p.name + (p.contact ? "" : " · " + shortId(p.from)) };
      });
      canSend = g.canPost;
      hint = App.t("公开：任何人都能看到");
      if (!g.canPost) {
        showNotice(App.t("你在这个群组只读。要发帖，群主需是你经中继连通的联系人。"), App.t("申请发帖"), function (btn) {
          busy(btn, bridge("groupJoin", [g.id, ""])).then(function () {
            setStatus(App.t("已向群主申请，同意后同步一次即可发帖"), true);
          }).catch(showError);
        });
      }
    }
    composer.classList.toggle("hidden", !canSend);
    input.placeholder = hint;
    if (!items.length) box.appendChild(el("p", "placeholder-note", kind === "dm" ? App.t("还没有消息") : App.t("还没有帖子，下拉或点「刷新」取一次")));
    items.forEach(function (m) {
      var bubble = el("div", "talk-msg" + (m.mine ? " talk-msg-mine" : ""));
      bubble.dataset.ui = "talk-message";
      bubble.dataset.uiKey = m.id;
      if (m.name && !m.mine) {
        var who = el("div", "talk-msg-name", m.name);
        if (m.bot) who.appendChild(App.botTag());
        bubble.appendChild(who);
      }
      bubble.appendChild(el("div", "talk-msg-text", m.text));
      bubble.appendChild(el("div", "talk-msg-time", when(m.at)));
      box.appendChild(bubble);
    });
    if (scroll) box.scrollTop = box.scrollHeight;

    function showNotice(text, label, action) {
      notice.appendChild(el("span", null, text));
      var b = button(label, "ghost small", "talk-notice-action", function () { action(b); });
      notice.appendChild(b);
      notice.classList.remove("hidden");
    }
  }

  function send() {
    var key = state.talkItem;
    if (!key) return;
    var input = $("talk-input");
    var text = input.value;
    if (!text.trim()) return;
    var kind = key.slice(0, key.indexOf(":"));
    var id = key.slice(key.indexOf(":") + 1);
    var btn = $("talk-send-btn");
    var p = kind === "dm" ? bridge("talkDirectSend", [id, text]) : bridge("groupPost", [id, text]);
    busy(btn, p).then(function (r) {
      input.value = "";
      autosize();
      if (onChat(key)) render(key, kind, r, true);
    }).catch(showError);
  }

  // Pull the latest: private queues and the group, then show it again.
  function refreshChat() {
    var key = state.talkItem;
    if (!key) return;
    var kind = key.slice(0, key.indexOf(":"));
    var id = key.slice(key.indexOf(":") + 1);
    var p = kind === "dm" ? bridge("relaySync") : bridge("groupRefresh", [id]);
    p.then(function () { return loadChat(key, true); }).catch(showError);
  }

  function info() {
    var key = state.talkItem;
    if (!key) return;
    var id = key.slice(key.indexOf(":") + 1);
    App.openSettingsItem(key.indexOf("dm:") === 0 ? "contact:" + id : "group:" + id);
  }

  function autosize() {
    var input = $("talk-input");
    input.style.height = "auto";
    input.style.height = Math.min(input.scrollHeight, 140) + "px";
  }

  /* ---------- Real time (RelayWatch) ---------- */

  // A conversation changed while the app is open: show it where it is on screen,
  // or a short note when the user is elsewhere.
  function changed(key) {
    if (!App.featureOn("people")) return;
    refreshBadge();
    if (peopleShown()) loadPeople();
    if (onChat(key)) { loadChat(key, true); return; }
    if (onTalkTab()) { loadTalk(); return; }
    bridge("talkList").then(function (r) {
      var c = (r.conversations || []).filter(function (x) { return x.key === key; })[0];
      if (c && c.unread && c.last) setStatus(c.name + ": " + c.last, true);
    }).catch(function () {});
  }

  // A tapped notification: open its conversation (or the group's management page).
  function openPending() {
    if (!window.Agent || !window.Agent.talkPendingOpen || !App.featureOn("people")) return;
    var key = window.Agent.talkPendingOpen();
    if (!key) return;
    if (key.indexOf("manage:") === 0) { App.openSettingsItem(key.slice(7)); return; }
    setSidebarMode("people");
    openTalkChat(key);
  }

  /* ---------- Notifications (bell) ---------- */

  function renderNotify(body) {
    var root = el("div", "identity-page");
    body.appendChild(root);
    if (!window.Agent || !window.Agent.notifyGet) {
      root.appendChild(el("p", "placeholder-note", App.t("此版本不支持通知")));
      return;
    }
    root.appendChild(el("p", "identity-lead",
      App.t("应用开着时实时收消息；关着时约每 15 分钟在后台查一次并通知，只收不发。")));
    var box = el("div", "notify-list");
    root.appendChild(box);
    var rows = [
      ["enabled", App.t("通知"), App.t("关掉后后台不再取件")],
      ["direct", App.t("私聊"), App.t("联系人发来的消息")],
      ["groups", App.t("我发帖的群组"), App.t("我建的或能发帖的群组")],
      ["readOnlyGroups", App.t("只读的群组"), App.t("公开群组往往很热闹，默认不通知")],
      ["requests", App.t("加入申请"), App.t("有人申请在我的群组发帖")],
      ["hideText", App.t("不显示内容"), App.t("通知里只写谁发来、几条，不写正文")],
    ];
    function draw(s) {
      box.textContent = "";
      if (s.enabled && !s.permitted) {
        box.appendChild(el("p", "identity-warn", App.t("系统未允许通知：去系统设置打开，或把上面的开关关了再开。")));
      }
      rows.forEach(function (r) {
        var row = el("label", "row notify-row");
        var text = el("span", "notify-text");
        text.appendChild(el("span", "notify-name", r[1]));
        text.appendChild(el("span", "contact-sub", r[2]));
        row.appendChild(text);
        var input = el("input");
        input.type = "checkbox";
        input.setAttribute("role", "switch");
        input.dataset.ui = "notify-" + r[0];
        input.checked = !!s[r[0]];
        input.disabled = r[0] !== "enabled" && !s.enabled;
        input.onchange = function () {
          var patch = {};
          patch[r[0]] = input.checked;
          bridge("notifySet", [JSON.stringify(patch)]).then(draw).catch(showError);
        };
        row.appendChild(input);
        box.appendChild(row);
      });
    }
    root.appendChild(el("p", "identity-hint", App.t("单个群组可在群组页静音。")));
    bridge("notifyGet").then(draw).catch(showError);
  }

  /* ---------- Wiring ---------- */

  function init() {
    if (!$("talk-tab")) return;
    $("talk-refresh-btn").onclick = function (e) { refresh(e.currentTarget); };
    $("talk-new-btn").onclick = function () { $("talk-new-menu").classList.toggle("hidden"); };
    $("talk-new-dm").onclick = function () { $("talk-new-menu").classList.add("hidden"); pickContact(); };
    $("talk-new-group").onclick = function () { $("talk-new-menu").classList.add("hidden"); App.openSettingsItem("groups"); };
    $("talk-join-group").onclick = function () { $("talk-new-menu").classList.add("hidden"); App.openSettingsItem("groups"); };
    document.addEventListener("click", function (event) {
      if (!event.target.closest("#talk-new-menu") && !event.target.closest("#talk-new-btn")) $("talk-new-menu").classList.add("hidden");
    });
    $("talk-chat-back-btn").onclick = App.closePage;
    $("talk-chat-info-btn").onclick = info;
    $("talk-send-btn").onclick = send;
    $("talk-input").addEventListener("input", autosize);
    // Pull down at the top of the messages to fetch new ones.
    var startY = null;
    var box = $("talk-messages");
    box.addEventListener("touchstart", function (e) { startY = box.scrollTop <= 0 ? e.touches[0].clientY : null; }, { passive: true });
    box.addEventListener("touchend", function (e) {
      if (startY != null && e.changedTouches[0].clientY - startY > 80) refreshChat();
      startY = null;
    }, { passive: true });
    $("sidebar-mode-agents").onclick = function () { setSidebarMode("agents"); };
    $("sidebar-mode-people").onclick = function () { setSidebarMode("people"); };
    $("sidebar-people-all").onclick = function () { App.toggleSidebar(false); App.showTab("talk"); };
    $("sidebar-people-refresh").onclick = function (e) {
      busy(e.currentTarget, bridge("talkRefresh")).then(function (r) {
        if (r.errors && r.errors.length) setStatus(App.t("有问题：") + r.errors.join("；"), false);
        renderPeople(r);
      }).catch(showError);
    };
    // Opening the sidebar on People shows the latest list.
    App.onSidebarToggle = function (open) {
      if (open && peopleShown()) loadPeople();
      if (App.remoteSync) App.remoteSync.updateListSubscription();
    };
    // The switch shows the remembered side; with People off, Agents (and People
    // is remembered for when it comes back).
    App.featureListeners.push(function () {
      var people = App.featureOn("people") && sidebarMode() === "people";
      $("sidebar-mode-agents").classList.toggle("active", !people);
      $("sidebar-mode-people").classList.toggle("active", people);
      $("sidebar-agents").classList.toggle("hidden", people);
      $("sidebar-people").classList.toggle("hidden", !people);
    });
    setSidebarMode(sidebarMode());
    refreshBadge();
    window.__talkChanged = changed;
    window.__talkOpenPending = openPending;
    var bell = $("notification-btn");
    if (bell) bell.onclick = function () { App.openSettingsItem("notify"); };
    setTimeout(openPending, 600);
  }

  App.renderNotify = renderNotify;
  App.loadTalk = loadTalk;
  App.openTalkChat = openTalkChat;
  App.refreshTalkBadge = refreshBadge;
  init();
})(window.App);
