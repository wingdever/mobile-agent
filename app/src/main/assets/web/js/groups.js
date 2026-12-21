// Public groups (ledger/plans/relay.md §6.2): a relay queue anyone can read,
// members post to, and a document signed by the owner saying who may post.
// Pages: settings-item "groups" and "group:<slotId>".
// Part of the H5 app: scripts load in order and share window.App (see index.html).
//
// On the bridge only (window.Agent.group*), never RPC. Posting, creating and
// managing members are data-ui-protected: the assistants and device-link can
// look, not press.
(function (App) {
  "use strict";
  var setStatus = App.setStatus, showError = App.showError;
  var ui = App.identityUi, bridge = ui.bridge, el = ui.el, button = ui.button, field = ui.field, busy = ui.busy, shortId = ui.shortId;

  function available() { return !!(window.Agent && window.Agent.groupList); }

  function stillHere(item) { return App.state.page === "settings-item" && App.state.currentItem === item; }

  function roleText(g) {
    if (g.role === "owner") return App.t("群主");
    if (g.role === "member") return App.t("成员");
    return g.canPost ? App.t("开放发帖") : App.t("只读");
  }

  /* ---------- List ---------- */

  function renderGroups(body) {
    var root = el("div", "contacts-page");
    body.appendChild(root);
    if (!available()) {
      root.appendChild(el("p", "placeholder-note", App.t("此版本不支持群组")));
      return;
    }
    root.appendChild(el("p", "identity-lead",
      App.t("公开群组放在中继上：任何人凭地址能读，群主允许的成员能发。帖子由作者签名、不加密，别在这里写私密内容。")));

    var actions = el("div", "row identity-actions");
    var refresh = button(App.t("刷新"), "ghost", "groups-refresh", function () {
      busy(refresh, bridge("groupRefresh", [""])).then(function (r) {
        report(r);
        App.openSettingsItem("groups");
      }).catch(showError);
    }, true);
    actions.appendChild(refresh);
    actions.appendChild(button(App.t("新建群组"), "ghost", "groups-create-open", function () {
      createBox.classList.toggle("hidden");
    }, true));
    actions.appendChild(button(App.t("按地址加入"), "ghost", "groups-follow-open", function () {
      followBox.classList.toggle("hidden");
    }, true));
    root.appendChild(actions);

    // The relay's default group (§6.2.1), when the operator set one.
    if (App.relayUrl && App.relayUrl()) {
      var def = button(App.t("看看中继的默认群组"), "ghost contacts-share", "groups-default", function () {
        busy(def, bridge("groupDefault")).then(function (r) {
          if (!r.group) { setStatus(App.t("你的中继没有默认群组"), false); return; }
          App.openSettingsItem("group:" + r.group.id);
        }).catch(showError);
      }, true);
      root.appendChild(def);
    }

    var createBox = el("div", "identity-form hidden");
    var name = field("input", "groups-create-name", App.t("群组名称"));
    var about = field("input", "groups-create-about", App.t("简介（可不填）"));
    var openRow = el("label", "row group-open-row");
    var open = el("input");
    open.type = "checkbox";
    open.dataset.ui = "groups-create-open-posting";
    open.setAttribute("data-ui-protected", "");
    openRow.appendChild(open);
    openRow.appendChild(el("span", null, App.t("任何人都能发帖（开放群组）")));
    var create = button(App.t("在我的中继上新建"), "primary", "groups-create", function () {
      busy(create, bridge("groupCreate", [name.value, about.value, open.checked])).then(function (r) {
        setStatus(App.t("已新建群组 ") + r.group.name, true);
        App.openSettingsItem("group:" + r.group.id);
      }).catch(showError);
    });
    [name, about, openRow, create].forEach(function (n) { createBox.appendChild(n); });
    createBox.appendChild(el("p", "identity-hint",
      App.t("想作为中继的默认群组：把群组页上的群组 id 填进中继的 -default-group 参数，名称建议叫 default。")));
    root.appendChild(createBox);

    var followBox = el("div", "identity-form hidden");
    var addr = field("textarea", "groups-follow-text", App.t("粘贴群组地址"));
    addr.rows = 3;
    addr.removeAttribute("data-ui-protected");
    var follow = button(App.t("加入（只读）"), "primary", "groups-follow", function () {
      busy(follow, bridge("contactAdd", [addr.value])).then(function (r) {
        if (!r.group) throw new Error(App.t("这不是群组地址"));
        App.openSettingsItem("group:" + r.group.id);
      }).catch(showError);
    }, true);
    followBox.appendChild(addr);
    followBox.appendChild(follow);
    root.appendChild(followBox);

    var list = el("div", "contacts-list");
    list.dataset.ui = "groups-list";
    root.appendChild(list);
    bridge("groupList").then(function (r) {
      if (!stillHere("groups")) return;
      var items = r.groups || [];
      if (!items.length) {
        list.appendChild(el("p", "placeholder-note", App.t("还没有群组")));
        return;
      }
      items.forEach(function (g) { list.appendChild(groupRow(g)); });
    }).catch(showError);
  }

  function groupRow(g) {
    var row = el("button", "contact-row");
    row.dataset.ui = "group";
    row.dataset.uiKey = g.id;
    var badge = el("span", "contact-avatar", "#");
    badge.setAttribute("aria-hidden", "true");
    row.appendChild(badge);
    var text = el("span", "contact-text");
    text.appendChild(el("span", "contact-name", g.name));
    text.appendChild(el("span", "contact-sub", roleText(g) + " · " + App.t("群主 ") + g.ownerName));
    row.appendChild(text);
    if (g.unread) row.appendChild(el("span", "contact-badge contact-badge-inperson", String(g.unread)));
    row.onclick = function () { App.openSettingsItem("group:" + g.id); };
    return row;
  }

  function report(r) {
    var text = App.t("收到 ") + r.received + App.t(" 条帖子");
    if (r.errors && r.errors.length) text += App.t("；有问题：") + r.errors.join("；");
    setStatus(text, !(r.errors && r.errors.length));
  }

  /* ---------- One group ---------- */

  function renderGroup(body, id) {
    var root = el("div", "contacts-page");
    body.appendChild(root);
    var item = "group:" + id;
    bridge("groupGet", [id]).then(function (r) {
      if (stillHere(item)) show(root, r);
    }).catch(function (e) {
      root.appendChild(el("p", "placeholder-note", e.message));
    });
  }

  function show(root, r) {
    var g = r.group;
    root.textContent = "";
    $title(g.name);
    var head = el("div", "identity-who");
    head.appendChild(el("div", "identity-nickname", g.name));
    if (g.about) head.appendChild(el("div", "contact-sub", g.about));
    var owner = el("div", "contact-sub", roleText(g) + " · " + App.t("群主 ") + g.ownerName + " · " + g.members + App.t(" 位成员"));
    if (g.ownerBot) owner.appendChild(App.botTag());
    head.appendChild(owner);
    root.appendChild(head);

    var actions = el("div", "row identity-actions");
    var refresh = button(App.t("刷新"), "ghost", "group-refresh", function () {
      busy(refresh, bridge("groupRefresh", [g.id]).then(function (res) {
        report(res);
        return bridge("groupGet", [g.id]);
      })).then(function (res) { show(root, res); }).catch(showError);
    }, true);
    actions.appendChild(refresh);
    actions.appendChild(button(App.t("分享地址"), "ghost", "group-share", function () {
      bridge("shareText", [g.address, g.name]).catch(showError);
    }, true));
    if (g.role === "reader") {
      var join = button(App.t("申请发帖"), "ghost", "group-join", function () {
        busy(join, bridge("groupJoin", [g.id, ""])).then(function () {
          setStatus(App.t("已经中继向群主申请；群主同意后同步一次即可发帖"), true);
        }).catch(showError);
      });
      actions.appendChild(join);
    }
    root.appendChild(actions);
    var mute = button(g.muted ? App.t("取消静音") : App.t("静音通知"), "ghost", "group-mute", function () {
      busy(mute, bridge("groupMute", [g.id, !g.muted])).then(function (res) { show(root, res); }).catch(showError);
    }, true);
    actions.appendChild(mute);

    // Posting
    if (g.canPost) {
      var form = el("div", "identity-form");
      var text = field("textarea", "group-post-text", App.t("写点什么（任何人都能看到）"));
      text.rows = 3;
      var send = button(App.t("发帖"), "primary", "group-post", function () {
        busy(send, bridge("groupPost", [g.id, text.value])).then(function (res) {
          show(root, res);
        }).catch(showError);
      });
      form.appendChild(text);
      form.appendChild(send);
      root.appendChild(form);
    } else if (g.role === "reader") {
      root.appendChild(el("p", "identity-hint",
        App.t("你在只读。申请发帖要求群主是你经中继连通的联系人。")));
    }

    // Posts, newest last
    var posts = el("div", "group-posts");
    posts.dataset.ui = "group-posts";
    var items = r.posts || [];
    if (!items.length) posts.appendChild(el("p", "placeholder-note", App.t("还没有帖子，点「刷新」取一次")));
    items.forEach(function (p) {
      var post = el("div", "group-post" + (p.mine ? " group-post-mine" : ""));
      post.dataset.ui = "group-post";
      post.dataset.uiKey = p.id;
      var meta = el("div", "group-post-meta", p.name + (p.contact ? "" : " · " + shortId(p.from)) + " · " + (p.at || "").replace("T", " ").slice(0, 16));
      if (p.bot) meta.appendChild(App.botTag());
      post.appendChild(meta);
      post.appendChild(el("div", "group-post-text", p.text));
      if (g.role === "owner") {
        var del = button(App.t("删除"), "ghost small", "group-post-delete", function () {
          busy(del, bridge("groupDeletePost", [g.id, p.ref])).then(function (res) { show(root, res); }).catch(showError);
        });
        post.appendChild(del);
      }
      posts.appendChild(post);
    });
    root.appendChild(posts);

    if (g.role === "owner") renderOwner(root, r);

    root.appendChild(el("div", "settings-sub-title", App.t("群组 id")));
    var code = el("code", "identity-id", g.id);
    code.dataset.ui = "group-id";
    root.appendChild(code);

    var leave = button(g.role === "owner" ? App.t("删除群组") : App.t("退出群组"), "ghost danger", "group-leave", function () {
      var ask = g.role === "owner" ? App.t("删除后群组与帖子会从中继上清除，确定吗？") : App.t("退出后不再看到这个群组，确定吗？");
      if (!window.confirm(ask)) return;
      busy(leave, bridge("groupLeave", [g.id])).then(function () {
        App.openSettingsItem("groups");
      }).catch(showError);
    });
    root.appendChild(leave);
  }

  function renderOwner(root, r) {
    var g = r.group;
    root.appendChild(el("div", "settings-sub-title", App.t("管理")));
    var toggle = button(g.open ? App.t("改为只有成员能发帖") : App.t("改为任何人都能发帖"), "ghost", "group-open-toggle", function () {
      busy(toggle, bridge("groupSetOpen", [g.id, !g.open])).then(function (res) { show(root, res); }).catch(showError);
    });
    root.appendChild(toggle);
    var people = r.people || [];
    if (!people.length) {
      root.appendChild(el("p", "identity-hint", App.t("还没有人申请。联系人在群组页点「申请发帖」后，经中继同步就会出现在这里。")));
      return;
    }
    people.forEach(function (m) {
      var row = el("div", "row group-person");
      row.dataset.ui = "group-person";
      row.dataset.uiKey = m.id;
      row.appendChild(el("span", "contact-name", m.name + (m.state === "requested" ? App.t("（申请中）") : "")));
      function act(label, action) {
        var b = button(label, "ghost small", "group-person-" + action, function () {
          busy(b, bridge("groupMember", [g.id, m.id, action])).then(function (res) { show(root, res); }).catch(showError);
        });
        row.appendChild(b);
      }
      if (m.state === "requested") {
        act(App.t("同意"), "approve");
        act(App.t("拒绝"), "decline");
      } else {
        act(App.t("移除"), "remove");
      }
      root.appendChild(row);
    });
  }

  function $title(text) {
    var t = document.getElementById("settings-item-title");
    if (t) t.textContent = text;
  }

  App.renderGroups = renderGroups;
  App.renderGroup = renderGroup;
})(window.App);
