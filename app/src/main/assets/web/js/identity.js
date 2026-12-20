// Settings › Identity (ledger/plans/user-identity-trust.md §2): the user's
// identity is one key pair, like an SSH key. Create it or import a key file,
// show the card as a QR code, export the key file. Also fills the Me page
// header and the sidebar's account button.
// Part of the H5 app: scripts load in order and share window.App (see index.html).
//
// Everything here is on the bridge (window.Agent.identity*), never RPC, and
// every control that signs, exports or removes the identity is
// data-ui-protected: the assistants and device-link can look, not press.
(function (App) {
  "use strict";
  var makeId = App.makeId, pending = App.pending, setStatus = App.setStatus, showError = App.showError, $ = App.$;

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

  function available() { return !!(window.Agent && window.Agent.identityState); }

  function readState() {
    if (!available()) return null;
    try { return JSON.parse(window.Agent.identityState()); } catch (e) { showError(e); return null; }
  }

  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
  }

  function button(text, className, ui, onClick, open) {
    var node = el("button", className, text);
    node.dataset.ui = ui;
    if (!open) node.setAttribute("data-ui-protected", "");
    node.onclick = onClick;
    return node;
  }

  function field(tag, ui, placeholder, value) {
    var node = el(tag, "field");
    if (tag === "input") node.type = "text";
    node.value = value || "";
    node.placeholder = placeholder;
    node.setAttribute("aria-label", placeholder);
    node.dataset.ui = ui;
    node.setAttribute("data-ui-protected", "");
    node.autocomplete = "off";
    node.autocapitalize = "off";
    node.spellcheck = false;
    return node;
  }

  function busy(btn, promise) {
    btn.disabled = true;
    return promise.then(function (v) { btn.disabled = false; return v; },
      function (e) { btn.disabled = false; throw e; });
  }

  // "SHA256:3fK9x2Qa…" → "3fK9 x2Qa": the short form people read out.
  function shortId(id) {
    var body = String(id || "").replace(/^SHA256:/, "");
    return body.slice(0, 4) + " " + body.slice(4, 8);
  }

  /* ---------- Me page header ---------- */

  function refreshHeader(state) {
    var s = state || readState();
    var has = !!(s && s.exists);
    var nickname = has ? s.nickname : App.t("用户");
    var initial = has ? (Array.from(s.nickname)[0] || "A") : "A";
    // The Me page header and the sidebar's account button.
    [["profile-name", nickname], ["account-name", nickname], ["profile-avatar", initial], ["account-avatar", initial],
      ["profile-id", has ? shortId(s.id) : (available() ? App.t("创建身份") : "")]].forEach(function (pair) {
      var node = $(pair[0]);
      if (node) node.textContent = pair[1];
    });
  }

  /* ---------- the page ---------- */

  function renderIdentitySettings(body) {
    if (!available()) {
      body.appendChild(el("p", "placeholder-note", App.t("身份只能在手机上的应用里管理。")));
      return;
    }
    var root = el("div", "identity-page");
    body.appendChild(root);
    show(root, readState());
  }

  function show(root, state) {
    root.textContent = "";
    refreshHeader(state);
    if (!state) return;
    if (!state.exists) renderStart(root, state);
    else renderIdentity(root, state);
  }

  function lockWarning(root, state) {
    if (state.secureLock && (!state.exists || state.protected)) return;
    root.appendChild(el("p", "identity-warn", state.exists
      ? App.t("创建身份时这台手机没有屏幕锁，签名不需要确认：拿到手机的人就能以你的身份签名。")
      : App.t("这台手机没有屏幕锁：拿到手机的人就能以你的身份签名。建议先在系统设置里设置屏幕锁。")));
  }

  // No identity yet: create one, or import a key file.
  function renderStart(root, state) {
    root.appendChild(el("p", "identity-lead",
      App.t("身份是一对密钥，和 SSH 密钥一样：公钥写在你的名片里给别人，私钥只在你手里。你的 id 由公钥算出，别人用它确认消息与名片出自你。不需要账号，也不经过服务器。")));
    lockWarning(root, state);

    var form = el("div", "identity-form");
    var nickname = field("input", "identity-nickname", App.t("昵称"));
    var create = button(App.t("创建身份"), "primary", "identity-create", function () {
      busy(create, bridge("identityCreate", [nickname.value])).then(function (r) {
        show(root, r.state);
        setStatus(App.t("已创建身份，记得导出密钥文件备份"), true);
      }).catch(showError);
    });
    form.appendChild(nickname);
    form.appendChild(create);
    root.appendChild(form);

    root.appendChild(el("div", "settings-sub-title", App.t("已有身份")));
    root.appendChild(el("p", "identity-hint", App.t("导入之前导出的密钥文件，在这台设备上使用同一个身份。也可以导入 P-256 的 PEM 私钥。")));
    renderImportForm(root);
  }

  function renderImportForm(root) {
    var form = el("div", "identity-form");
    var file = el("input", "identity-file");
    file.type = "file";
    file.dataset.ui = "identity-import-file";
    file.setAttribute("aria-label", App.t("选择密钥文件"));
    file.setAttribute("data-ui-protected", "");
    var text = field("textarea", "identity-import-text", App.t("或把密钥文件的内容粘贴在这里"));
    text.setAttribute("data-ui-secret", "");
    text.rows = 4;
    file.onchange = function () {
      var picked = file.files && file.files[0];
      if (!picked) return;
      var reader = new FileReader();
      reader.onload = function () { text.value = String(reader.result || ""); };
      reader.onerror = function () { showError(new Error(App.t("读取文件失败"))); };
      reader.readAsText(picked);
    };
    var passphrase = field("input", "identity-import-passphrase", App.t("口令（没有就留空）"));
    passphrase.type = "password";
    var nickname = field("input", "identity-import-nickname", App.t("昵称"));
    var go = button(App.t("导入"), "ghost", "identity-import", function () {
      busy(go, bridge("identityImport", [text.value, passphrase.value, nickname.value])).then(function (r) {
        text.value = "";
        passphrase.value = "";
        show(root, r.state);
        setStatus(App.t("已导入身份"), true);
      }).catch(showError);
    });
    [file, text, passphrase, nickname, go].forEach(function (n) { form.appendChild(n); });
    root.appendChild(form);
  }

  function renderIdentity(root, state) {
    if (state.keyLost) {
      root.appendChild(el("p", "identity-warn",
        App.t("屏幕锁被移除后，Android 已清除这台手机上的私钥。名片还能显示，但不能再签名。导入你的密钥文件即可恢复。")));
      renderImportForm(root);
    }
    lockWarning(root, state);

    // The card: QR code, nickname, id.
    var card = el("div", "identity-card");
    card.dataset.ui = "identity-card";
    var qr = el("div", "identity-qr");
    qr.innerHTML = state.qr || ""; // SVG generated by the app (QrSvg), not from outside
    card.appendChild(qr);
    var who = el("div", "identity-who");
    var nameLine = el("div", "identity-name-line");
    nameLine.appendChild(el("span", "identity-nickname", state.nickname));
    var rename = button(App.t("改昵称"), "ssh-mini", "identity-rename", function () {
      renameBox.classList.toggle("hidden");
      if (!renameBox.classList.contains("hidden")) renameInput.focus();
    }, true);
    if (!state.keyLost) nameLine.appendChild(rename);
    who.appendChild(nameLine);
    who.appendChild(el("div", "identity-short", shortId(state.id)));
    var full = el("code", "identity-id", state.id);
    full.dataset.ui = "identity-id";
    who.appendChild(full);
    card.appendChild(who);
    root.appendChild(card);

    var renameBox = el("div", "identity-form hidden");
    var renameInput = field("input", "identity-rename-input", App.t("新昵称"), state.nickname);
    var renameSave = button(App.t("保存"), "primary", "identity-rename-save", function () {
      busy(renameSave, bridge("identityRename", [renameInput.value])).then(function (r) {
        show(root, r.state);
        setStatus(App.t("已更新名片"), true);
      }).catch(showError);
    });
    renameBox.appendChild(renameInput);
    renameBox.appendChild(renameSave);
    root.appendChild(renameBox);

    root.appendChild(el("p", "identity-hint",
      App.t("二维码是你的名片：昵称与公钥，由你的私钥签名。别人扫码收下后，就能确认之后的消息出自你。")));
    var actions = el("div", "row identity-actions");
    actions.appendChild(button(App.t("复制名片"), "ghost", "identity-copy-card", function () { App.copyText(state.card); }, true));
    actions.appendChild(button(App.t("复制 id"), "ghost", "identity-copy-id", function () { App.copyText(state.id); }, true));
    root.appendChild(actions);

    renderProofs(root, state);

    // The key file: backup, and the way to use this identity on another device.
    if (!state.keyLost) {
      root.appendChild(el("div", "settings-sub-title", App.t("密钥文件")));
      root.appendChild(el("p", "identity-hint",
        App.t("私钥只存在这台手机里。导出密钥文件备份；在别的设备上导入它，就能用同一个身份。设了口令，文件被别人拿到也打不开。")));
      var exportForm = el("div", "identity-form");
      var pass = field("input", "identity-export-passphrase", App.t("口令（建议设置）"));
      pass.type = "password";
      var again = field("input", "identity-export-passphrase2", App.t("再输一次口令"));
      again.type = "password";
      var exportBtn = button(App.t("导出密钥文件"), "ghost", "identity-export", function () {
        if (pass.value !== again.value) { showError(new Error(App.t("两次输入的口令不一样"))); return; }
        busy(exportBtn, bridge("identityExport", [pass.value])).then(function (r) {
          pass.value = "";
          again.value = "";
          if (r.saved) setStatus(App.t("已保存 ") + r.name, true);
        }).catch(showError);
      });
      [pass, again, exportBtn].forEach(function (n) { exportForm.appendChild(n); });
      root.appendChild(exportForm);
    }

    root.appendChild(el("div", "settings-sub-title", App.t("移除")));
    var remove = button(App.t("从这台手机移除"), "ghost danger identity-remove", "identity-remove", function () {
      App.confirmAction(
        App.t("这台手机将忘记你的身份、私钥与你签过的声明。没有导出密钥文件的话，这个身份就再也找不回来了。"),
        function () {
          busy(remove, bridge("identityRemove")).then(function (r) {
            show(root, r.state);
            setStatus(App.t("已移除身份"), true);
          }).catch(showError);
        },
        App.t("移除身份？"), App.t("移除"));
    });
    root.appendChild(remove);
  }

  /* ---------- Account proofs (§5) ---------- */

  // The list of my published proofs, and the manual way to publish one:
  // sign → paste into a public gist → give back the link, which is checked.
  function renderProofs(root, state) {
    root.appendChild(el("div", "settings-sub-title", App.t("账户证明")));
    root.appendChild(el("p", "identity-hint",
      App.t("在你的 GitHub 账户下发布一条由私钥签名的证明，别人就能按 GitHub 用户名找到你的名片，并确认这个账户与你的 id 属于同一个人。证明是公开的。")));
    (state.proofs || []).forEach(function (p) {
      var row = el("div", "proof-row");
      row.dataset.ui = "identity-proof";
      row.dataset.uiKey = String(p.accountId);
      var link = el("button", "proof-account", "github:" + p.account);
      link.dataset.ui = "identity-proof-open";
      link.onclick = function () { App.openUrl(p.url); };
      row.appendChild(link);
      var drop = button(App.t("移除"), "ssh-mini", "identity-proof-remove", function () {
        App.confirmAction(App.t("这台手机将不再列出这条证明。gist 仍在 GitHub 上，要撤回请到 GitHub 删除它。"), function () {
          busy(drop, bridge("identityProofRemove", [String(p.accountId)])).then(function (r) { show(root, r.state); }).catch(showError);
        }, App.t("移除证明？"), App.t("移除"));
      });
      row.appendChild(drop);
      root.appendChild(row);
    });
    if (state.keyLost) return;

    var open = button(App.t("绑定 GitHub"), "ghost", "identity-proof-start", function () {
      box.classList.toggle("hidden");
      if (!box.classList.contains("hidden")) user.focus();
    }, true);
    root.appendChild(open);
    var box = el("div", "identity-form hidden");
    var user = field("input", "identity-proof-account", App.t("GitHub 用户名"));
    user.removeAttribute("data-ui-protected");
    var draft = button(App.t("生成证明"), "primary", "identity-proof-draft", function () {
      busy(draft, bridge("identityProofDraft", [user.value])).then(function (r) {
        text.value = r.text;
        step2.classList.remove("hidden");
        steps.textContent = App.t("1. 复制下面的文本。2. 打开 gist.github.com，以 ") + r.account +
          App.t(" 登录，新建公开 gist（Create public gist），文件名填 mobile-agent-proof.json，内容粘贴进去。3. 创建后把 gist 的链接贴到最下面，点「检查并保存」。");
      }).catch(showError);
    });
    box.appendChild(user);
    box.appendChild(draft);

    var step2 = el("div", "identity-form hidden");
    var steps = el("p", "identity-hint");
    step2.appendChild(steps);
    var text = field("textarea", "identity-proof-text", App.t("证明"));
    text.readOnly = true;
    text.rows = 6;
    text.removeAttribute("data-ui-protected");
    step2.appendChild(text);
    var row = el("div", "row identity-actions");
    row.appendChild(button(App.t("复制"), "ghost", "identity-proof-copy", function () { App.copyText(text.value); }, true));
    row.appendChild(button(App.t("打开 gist.github.com"), "ghost", "identity-proof-gist", function () { App.openUrl("https://gist.github.com/"); }, true));
    step2.appendChild(row);
    var url = field("input", "identity-proof-url", App.t("gist 链接"));
    url.removeAttribute("data-ui-protected");
    step2.appendChild(url);
    var check = button(App.t("检查并保存"), "primary", "identity-proof-check", function () {
      busy(check, bridge("identityProofCheck", [url.value])).then(function (r) {
        show(root, r.state);
        setStatus(App.t("已绑定 github:") + r.account, true);
      }).catch(showError);
    });
    step2.appendChild(check);
    box.appendChild(step2);
    root.appendChild(box);
  }

  App.renderIdentitySettings = renderIdentitySettings;
  // Shared with contacts.js.
  App.identityUi = { bridge: bridge, el: el, button: button, field: field, busy: busy, shortId: shortId };
  App.refreshIdentityHeader = refreshHeader;

  // The Me page header opens Settings › Identity.
  var header = $("profile-header");
  if (header) header.onclick = function () { App.openSettingsItem("identity"); };
  refreshHeader();
})(window.App = window.App || {});
