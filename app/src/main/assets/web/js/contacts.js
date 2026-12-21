// Contacts (ledger/plans/user-identity-trust.md §4): people whose signed card
// this phone has. Scan someone's card face to face (verified in person), or
// paste a card they sent (not verified until the id is compared over a channel
// you trust). Pages: settings-item "contacts" and "contact:<id>".
// Part of the H5 app: scripts load in order and share window.App (see index.html).
//
// On the bridge only (window.Agent.contact*), never RPC. Adding, verifying and
// removing are data-ui-protected: the assistants and device-link can look, not press.
(function (App) {
  "use strict";
  var setStatus = App.setStatus, showError = App.showError;
  var ui = App.identityUi, bridge = ui.bridge, el = ui.el, button = ui.button, field = ui.field, busy = ui.busy, shortId = ui.shortId;

  function levelText(level) {
    if (level === "inperson") return App.t("已核验 · 当面");
    if (level === "fingerprint") return App.t("已核验 · 指纹比对");
    return App.t("未核验");
  }

  function available() { return !!(window.Agent && window.Agent.contactList); }

  function displayName(c) { return c.petname || c.nickname; }

  // The "bot" label (relay plan §6.4): the card says so itself.
  App.botTag = function () {
    var tag = el("span", "bot-tag", App.t("机器人"));
    tag.title = App.t("名片自称机器人");
    return tag;
  };

  function avatar(name) {
    var node = el("span", "contact-avatar", Array.from(name)[0] || "?");
    node.setAttribute("aria-hidden", "true");
    return node;
  }

  // Face to face and a compared id are verification; an account proof that
  // still holds shows only when there is nothing stronger (§4, §5.4).
  function badge(c) {
    if (c.verified === "none" && c.proofState === "ok") {
      return el("span", "contact-badge contact-badge-proof", App.t("已核验 · 账户证明"));
    }
    return el("span", "contact-badge contact-badge-" + c.verified, levelText(c.verified));
  }

  // The full id in groups of four, to read out over the phone.
  function groupedId(id) {
    return String(id).replace(/^SHA256:/, "").match(/.{1,4}/g).join(" ");
  }

  function stillHere(item) { return App.state.page === "settings-item" && App.state.currentItem === item; }

  /* ---------- List ---------- */

  function renderContacts(body) {
    var root = el("div", "contacts-page");
    body.appendChild(root);
    if (!available()) {
      root.appendChild(el("p", "placeholder-note", App.t("此版本不支持联系人")));
      return;
    }

    var actions = el("div", "row identity-actions");
    actions.appendChild(button(App.t("扫码添加"), "primary", "contacts-scan", function (event) {
      busy(event.currentTarget, bridge("contactScan")).then(function (r) {
        if (r.cancelled) return;
        added(r);
      }).catch(showError);
    }));
    var pasteBtn = button(App.t("粘贴名片"), "ghost", "contacts-paste-open", function () {
      pasteBox.classList.toggle("hidden");
      if (!pasteBox.classList.contains("hidden")) pasteText.focus();
    }, true);
    actions.appendChild(pasteBtn);
    actions.appendChild(button(App.t("我的名片"), "ghost", "contacts-my-card", function () {
      App.openSettingsItem("identity");
    }, true));
    root.appendChild(actions);

    var pasteBox = el("div", "identity-form hidden");
    var pasteText = field("textarea", "contacts-paste-text", App.t("粘贴对方发来的名片、声明包或公开资料地址"));
    pasteText.rows = 4;
    var pasteAdd = button(App.t("添加"), "primary", "contacts-paste-add", function () {
      busy(pasteAdd, bridge("contactAdd", [pasteText.value])).then(function (r) {
        pasteText.value = "";
        added(r);
      }).catch(showError);
    });
    pasteBox.appendChild(pasteText);
    pasteBox.appendChild(pasteAdd);
    root.appendChild(pasteBox);

    // By GitHub username: their published proof carries the card (§5.3).
    var ghForm = el("div", "row contacts-github");
    var ghUser = field("input", "contacts-github-user", App.t("GitHub 用户名"));
    ghUser.removeAttribute("data-ui-protected");
    var ghFind = button(App.t("按 GitHub 查找"), "ghost", "contacts-github-find", function () {
      busy(ghFind, bridge("contactFindGithub", [ghUser.value])).then(function (r) {
        ghUser.value = "";
        added(r);
      }).catch(showError);
    });
    ghForm.appendChild(ghUser);
    ghForm.appendChild(ghFind);
    root.appendChild(ghForm);

    // My bundle: my card and the statements I chose to share (§8).
    var shareBtn = button(App.t("分享我的名片与声明"), "ghost contacts-share", "contacts-share", function () {
      busy(shareBtn, bridge("contactBundle")).then(function (r) {
        return bridge("shareText", [r.text, App.t("分享我的名片与声明")]).then(function () {
          setStatus(App.t("声明包含名片与 ") + r.count + App.t(" 条声明"), true);
        });
      }).catch(showError);
    }, true);
    root.appendChild(shareBtn);

    // Relay: fetch what contacts sent, send my updates (§7).
    if (App.relayUrl && App.relayUrl()) {
      var syncBtn = button(App.t("经中继同步"), "ghost contacts-share", "contacts-sync", function () {
        App.relaySync(syncBtn).then(function () {
          App.openSettingsItem("contacts");
        }).catch(showError);
      }, true);
      root.appendChild(syncBtn);
    }

    root.appendChild(el("p", "identity-hint",
      App.t("当面扫对方身份页上的二维码，收下的名片标为「已核验 · 当面」。别人发来的名片标为未核验，打电话逐字核对 id 后再标为已核验。")));

    var list = el("div", "contacts-list");
    list.dataset.ui = "contacts-list";
    root.appendChild(list);
    bridge("contactList").then(function (r) {
      if (!stillHere("contacts")) return;
      var items = r.contacts || [];
      if (!items.length) {
        list.appendChild(el("p", "placeholder-note", App.t("还没有联系人")));
        return;
      }
      items.forEach(function (c) { list.appendChild(contactRow(c)); });
    }).catch(showError);
  }

  function contactRow(c) {
    var row = el("button", "contact-row");
    row.dataset.ui = "contact";
    row.dataset.uiKey = c.id;
    row.appendChild(avatar(displayName(c)));
    var text = el("span", "contact-text");
    var line = el("span", "contact-name", displayName(c));
    if (c.bot) line.appendChild(App.botTag());
    text.appendChild(line);
    var sub = (c.petname ? c.nickname + " · " : "") + shortId(c.id);
    text.appendChild(el("span", "contact-sub", sub));
    row.appendChild(text);
    row.appendChild(badge(c));
    row.onclick = function () { App.openSettingsItem("contact:" + c.id); };
    return row;
  }

  function added(r) {
    // A group's address pasted here opens the group.
    if (r.group) { App.openSettingsItem("group:" + r.group.id); return; }
    var name = displayName(r.contact);
    if (r.connected) {
      setStatus(r.replied ? App.t("已经中继连接 ") + name
        : App.t("已收下 ") + name + App.t(" 的连接邀请；在设置 › 中继填好地址后，再同步一次即可回复"), true);
      App.openSettingsItem("contact:" + r.contact.id);
      return;
    }
    if (r.kept != null) {
      setStatus(App.t("已收下 ") + name + App.t(" 的 ") + r.kept + App.t(" 条声明") +
        (r.skipped ? App.t("，跳过 ") + r.skipped + App.t(" 条") : ""), true);
      App.openSettingsItem("contact:" + r.contact.id);
      return;
    }
    var text = r.result === "new" ? App.t("已添加 ") + name
      : r.result === "updated" ? App.t("已更新名片：") + name
        : App.t("已是联系人：") + name;
    setStatus(text, true);
    App.openSettingsItem("contact:" + r.contact.id);
  }

  /* ---------- One contact ---------- */

  function renderContact(body, id) {
    var root = el("div", "contacts-page");
    body.appendChild(root);
    var item = "contact:" + id;
    bridge("contactGet", [id]).then(function (r) {
      if (stillHere(item)) show(root, r.contact);
    }).catch(function (e) {
      root.appendChild(el("p", "placeholder-note", e.message));
    });
  }

  function show(root, c) {
    root.textContent = "";
    var head = el("div", "identity-card");
    head.dataset.ui = "contact-card";
    head.appendChild(avatar(displayName(c)));
    var who = el("div", "identity-who");
    var nick = el("div", "identity-nickname", displayName(c));
    if (c.bot) nick.appendChild(App.botTag());
    who.appendChild(nick);
    if (c.petname) who.appendChild(el("div", "contact-sub", App.t("名片昵称：") + c.nickname));
    if (c.about) who.appendChild(el("div", "contact-sub", c.about));
    who.appendChild(el("div", "identity-short", shortId(c.id)));
    var full = el("code", "identity-id", c.id);
    full.dataset.ui = "contact-id";
    who.appendChild(full);
    who.appendChild(badge(c));
    head.appendChild(who);
    root.appendChild(head);

    // Petname: only on this phone.
    root.appendChild(el("div", "settings-sub-title", App.t("备注名")));
    var petForm = el("div", "identity-form");
    var pet = field("input", "contact-petname", App.t("你给对方起的名字（只存在这台手机）"), c.petname || "");
    pet.removeAttribute("data-ui-protected");
    var petSave = button(App.t("保存"), "ghost", "contact-petname-save", function () {
      busy(petSave, bridge("contactPetname", [c.id, pet.value])).then(function (r) {
        show(root, r.contact);
        setStatus(App.t("已保存"), true);
      }).catch(showError);
    }, true);
    petForm.appendChild(pet);
    petForm.appendChild(petSave);
    root.appendChild(petForm);

    // Verification: is this key really theirs?
    root.appendChild(el("div", "settings-sub-title", App.t("核验")));
    if (c.verified === "none") {
      root.appendChild(el("p", "identity-hint",
        App.t("这张名片不是当面扫的。打电话或用其它你信得过的渠道，请对方读出身份页上的完整 id，与下面逐组核对，全部一致再标为已核验。")));
      var grouped = el("code", "contact-grouped-id", groupedId(c.id));
      grouped.dataset.ui = "contact-grouped-id";
      root.appendChild(grouped);
      var verify = button(App.t("一致，标为已核验"), "primary", "contact-verify", function () {
        busy(verify, bridge("contactVerify", [c.id, "fingerprint"])).then(function (r) {
          show(root, r.contact);
          setStatus(App.t("已标为已核验"), true);
        }).catch(showError);
      });
      root.appendChild(verify);
    } else {
      root.appendChild(el("p", "identity-hint", c.verified === "inperson"
        ? App.t("当面扫码收下：这把钥匙属于你见到的那个人。")
        : App.t("已逐字核对过 id：这把钥匙属于对方。")));
      var unverify = button(App.t("取消核验"), "ghost", "contact-unverify", function () {
        busy(unverify, bridge("contactVerify", [c.id, "none"])).then(function (r) {
          show(root, r.contact);
        }).catch(showError);
      });
      root.appendChild(unverify);
    }

    renderTrust(root, c);
    renderRelay(root, c);
    if (c.proofAccount) renderProof(root, c);

    var actions = el("div", "row identity-actions");
    actions.appendChild(button(App.t("复制名片"), "ghost", "contact-copy-card", function () { App.copyText(c.card); }, true));
    actions.appendChild(button(App.t("复制 id"), "ghost", "contact-copy-id", function () { App.copyText(c.id); }, true));
    root.appendChild(actions);

    root.appendChild(el("div", "settings-sub-title", App.t("移除")));
    var remove = button(App.t("移除联系人"), "ghost danger identity-remove", "contact-remove", function () {
      App.confirmAction(App.t("这台手机将忘记这个联系人、备注名与核验状态。"), function () {
        busy(remove, bridge("contactRemove", [c.id])).then(function () {
          setStatus(App.t("已移除联系人"), true);
          App.goBack();
        }).catch(showError);
      }, App.t("移除联系人？"), App.t("移除"));
    });
    root.appendChild(remove);
  }

  /* ---------- Trust (§6–7) ---------- */

  var RELY = [
    { level: 2, ui: "full" },
    { level: 1, ui: "limited" },
    { level: 0, ui: "none" },
    { level: -1, ui: "distrust" },
  ];

  function relyText(level) {
    if (level === 2) return App.t("完全信赖");
    if (level === 1) return App.t("有限信赖");
    if (level === -1) return App.t("不信任");
    return App.t("未表态");
  }

  function personName(p) { return p.name || shortId(p.id); }

  function renderTrust(root, c) {
    root.appendChild(el("div", "settings-sub-title", App.t("信赖")));
    var t = c.trust;
    if (!c.canSign || !t) {
      root.appendChild(el("p", "identity-hint", App.t("创建身份后，才能签发对别人的信赖。")));
      return;
    }
    root.appendChild(el("p", "identity-hint",
      App.t("信赖是你对这个人判断力的态度，和核验（这把钥匙是不是这个人的）分开。你的选择会以你的私钥签名，默认只存在这台手机。")));

    var direct = t.direct == null ? 0 : t.direct;
    var choices = el("div", "trust-choices");
    choices.setAttribute("role", "radiogroup");
    choices.setAttribute("aria-label", App.t("信赖程度"));
    RELY.forEach(function (r) {
      var b = button(relyText(r.level), "trust-choice" + (r.level === direct ? " active" : ""), "contact-rely-" + r.ui, function () {
        if (r.level === direct) return;
        busy(b, bridge("contactRely", [c.id, r.level])).then(function (res) {
          show(root, res.contact);
          setStatus(App.t("已签发：") + relyText(r.level), true);
        }).catch(showError);
      });
      b.setAttribute("role", "radio");
      b.setAttribute("aria-checked", r.level === direct ? "true" : "false");
      choices.appendChild(b);
    });
    root.appendChild(choices);

    // What it adds up to.
    var result = el("div", "trust-result");
    result.dataset.ui = "contact-trust";
    if (t.direct == null) {
      var tierText = t.tier === "high" ? App.t("推导：较可信")
        : t.tier === "some" ? App.t("推导：有些可信") : App.t("推导：未知");
      result.appendChild(el("div", "trust-tier trust-tier-" + t.tier, tierText +
        (t.tier === "unknown" ? "" : App.t("（") + t.value.toFixed(2) + App.t("）"))));
      if (t.path && t.path.length) {
        var parts = [App.t("你")].concat(t.path.map(function (s) {
          return personName(s) + App.t("（") + relyText(s.level) + App.t("）");
        }));
        result.appendChild(el("div", "trust-path", App.t("因为：") + parts.join(" → ")));
      } else {
        result.appendChild(el("div", "trust-path",
          App.t("你信赖的人里，还没有人对这个人表过态。互换声明之后，这里会显示推导结果。")));
      }
    }
    if (t.distrustedBy && t.distrustedBy.length) {
      result.appendChild(el("div", "identity-warn",
        App.t("有人不信任这个人：") + t.distrustedBy.map(personName).join("、")));
    }
    if (t.vouchedBy && t.vouchedBy.length && c.verified === "none") {
      result.appendChild(el("div", "trust-path",
        App.t("经担保：") + t.vouchedBy.map(personName).join("、") + App.t(" 核验过这把钥匙")));
    }
    if (result.childNodes.length) root.appendChild(result);

    if (t.received) {
      result.appendChild(el("div", "trust-path", App.t("收到这个人的声明 ") + t.received + App.t(" 条，已计入推导。")));
      if (!result.parentNode) root.appendChild(result);
    }

    // Whether my statements about this person go in my bundle.
    if (t.hasStatements) {
      var shared = t.share === "contacts";
      var toggle = button(shared ? App.t("分享给联系人：开") : App.t("分享给联系人：关"),
        "trust-share" + (shared ? " active" : ""), "contact-share", function () {
          busy(toggle, bridge("contactShare", [c.id, shared ? "self" : "contacts"])).then(function (res) {
            show(root, res.contact);
          }).catch(showError);
        });
      toggle.setAttribute("role", "switch");
      toggle.setAttribute("aria-checked", shared ? "true" : "false");
      root.appendChild(toggle);
      root.appendChild(el("p", "identity-hint", shared
        ? App.t("你对这个人的信赖与核验会放进你分享的声明包，收到的人能用它推导。")
        : App.t("你对这个人的信赖与核验只在这台手机。打开后，它们会放进你分享的声明包。")));
    }

    if (t.direct != null) {
      var noteForm = el("div", "identity-form");
      var note = field("input", "contact-trust-note", App.t("为什么（只存在这台手机，不签名、不分享）"), t.note || "");
      note.removeAttribute("data-ui-protected");
      var noteSave = button(App.t("保存"), "ghost", "contact-trust-note-save", function () {
        busy(noteSave, bridge("contactTrustNote", [c.id, note.value])).then(function (res) {
          show(root, res.contact);
          setStatus(App.t("已保存"), true);
        }).catch(showError);
      }, true);
      noteForm.appendChild(note);
      noteForm.appendChild(noteSave);
      root.appendChild(noteForm);
    }
  }

  /* ---------- Relay (relay.md §3) ---------- */

  function renderRelay(root, c) {
    if (!c.canSign) return;
    root.appendChild(el("div", "settings-sub-title", App.t("中继")));
    var state = c.relay === "connected" ? App.t("已连接：名片与你分享的声明会经中继自动送达。")
      : c.relay === "invited" ? App.t("已发出连接邀请，等对方收下。对方收下后同步一次即连接。")
        : App.t("还没有经中继连接。");
    var line = el("p", "identity-hint", state);
    line.dataset.ui = "contact-relay-state";
    root.appendChild(line);
    if (!c.hasRelay) {
      root.appendChild(button(App.t("设置中继"), "ghost", "contact-relay-settings", function () {
        App.openSettingsItem("relay");
      }, true));
      return;
    }
    if (c.relay === "connected") {
      root.appendChild(button(App.t("私聊"), "primary", "contact-chat", function () {
        App.openTalkChat("dm:" + c.id);
      }, true));
      return;
    }
    root.appendChild(el("p", "identity-hint",
      App.t("连接邀请用对方名片里的公钥加密，并由你签名，只有对方打得开；可以经任何聊天软件发给对方，对方贴进「粘贴名片」即可。")));
    var invite = button(c.relay === "invited" ? App.t("再次发送连接邀请") : App.t("发送连接邀请"), "primary", "contact-relay-invite", function () {
      busy(invite, bridge("contactConnect", [c.id])).then(function (r) {
        show(root, r.contact);
        return bridge("shareText", [r.text, App.t("发送连接邀请")]);
      }).catch(showError);
    });
    root.appendChild(invite);
  }

  function renderProof(root, c) {
    root.appendChild(el("div", "settings-sub-title", App.t("账户证明")));
    var row = el("div", "proof-row");
    var link = el("button", "proof-account", "github:" + c.proofAccount);
    link.dataset.ui = "contact-proof-open";
    link.onclick = function () { if (c.proofUrl) App.openUrl(c.proofUrl); };
    row.appendChild(link);
    var state = el("span", "proof-state proof-state-" + c.proofState,
      c.proofState === "ok" ? App.t("证明有效")
        : c.proofState === "gone" ? App.t("证明已撤回") : App.t("指向另一把密钥"));
    row.appendChild(state);
    root.appendChild(row);
    if (c.proofState === "changed") {
      root.appendChild(el("p", "identity-warn",
        App.t("这个 GitHub 账户现在发布的证明指向另一把密钥。可能是对方换了身份，也可能是账户被盗。联系人仍是原来的 id；向对方当面或电话确认之前，不要当作同一个人。")));
    } else {
      root.appendChild(el("p", "identity-hint",
        App.t("账户证明说明这个 GitHub 账户的主人认领了这把钥匙。账户可能被盗，所以它弱于当面核验与 id 比对。")));
    }
    var refresh = button(App.t("重新检查"), "ghost", "contact-proof-refresh", function () {
      busy(refresh, bridge("contactProofRefresh", [c.id])).then(function (r) {
        show(root, r.contact);
        setStatus(App.t("已检查"), true);
      }).catch(showError);
    }, true);
    root.appendChild(refresh);
  }

  App.renderContacts = renderContacts;
  App.renderContact = renderContact;
})(window.App);
