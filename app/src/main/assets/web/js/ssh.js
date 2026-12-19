// Settings › SSH: one host on a few tight lines, the phone's key, and the way into the SSH chat.
// Part of the H5 app: scripts load in order and share window.App (see index.html).
(function (App) {
  "use strict";
  // From core.js (loaded first).
  var makeId = App.makeId, pending = App.pending, setStatus = App.setStatus, showError = App.showError;

  // Bridge calls answer through pending[id] with {type, result | error}.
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

  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
  }

  function input(type, value, ui, placeholder) {
    var node = el("input", "field");
    node.type = type;
    node.value = value == null ? "" : value;
    node.placeholder = placeholder || "";
    node.setAttribute("aria-label", placeholder || ui);
    node.dataset.ui = ui;
    node.setAttribute("data-ui-protected", "");
    node.autocomplete = "off";
    node.autocapitalize = "off";
    node.spellcheck = false;
    return node;
  }

  function button(text, className, ui, onClick) {
    var node = el("button", className, text);
    node.dataset.ui = ui;
    node.setAttribute("data-ui-protected", "");
    node.onclick = onClick;
    return node;
  }

  function line(parent, className) {
    var row = el("div", "ssh-line" + (className ? " " + className : ""));
    parent.appendChild(row);
    return row;
  }

  function busy(btn, promise) {
    btn.disabled = true;
    return promise.then(function (value) { btn.disabled = false; return value; },
      function (error) { btn.disabled = false; throw error; });
  }

  function renderSshSettings(body) {
    if (!window.Agent || !window.Agent.sshConfig) {
      body.appendChild(el("p", "placeholder-note", App.t("SSH 只能在手机上的应用里设置。")));
      return;
    }
    var status = {};
    try { status = JSON.parse(window.Agent.sshConfig()); } catch (e) { showError(e); }
    var form = el("div", "ssh-form");
    body.appendChild(form);

    // user @ host : port
    var addr = line(form);
    var user = input("text", status.user, "ssh-user", App.t("用户"));
    var host = input("text", status.host, "ssh-host", App.t("主机"));
    var port = input("number", status.port || 22, "ssh-port", App.t("端口"));
    user.classList.add("ssh-user");
    port.classList.add("ssh-port");
    addr.appendChild(user);
    addr.appendChild(el("span", "ssh-sep", "@"));
    addr.appendChild(host);
    addr.appendChild(el("span", "ssh-sep", ":"));
    addr.appendChild(port);

    // Key | Password  [password]
    var authLine = line(form);
    var seg = el("div", "ssh-seg");
    var authKey = button(App.t("密钥"), "", "ssh-auth", function () { setAuth("key"); });
    var authPassword = button(App.t("密码"), "", "ssh-auth", function () { setAuth("password"); });
    authKey.dataset.uiKey = "key";
    authPassword.dataset.uiKey = "password";
    seg.appendChild(authKey);
    seg.appendChild(authPassword);
    authLine.appendChild(seg);
    var password = input("password", "", "ssh-password", App.t("密码"));
    authLine.appendChild(password);

    // public key  [Copy] [Import] [New]
    var keyLine = line(form, "ssh-key-line");
    var publicKey = el("code", "ssh-key");
    keyLine.appendChild(publicKey);
    var copyKey = button(App.t("复制"), "ssh-mini", "ssh-copy-key", function () { App.copyText(status.publicKey || ""); });
    var importKey = button(App.t("导入"), "ssh-mini", "ssh-import-key", function () {
      importBox.classList.toggle("hidden");
      if (!importBox.classList.contains("hidden")) importText.focus();
    });
    var genKey = button(App.t("新建"), "ssh-mini", "ssh-generate-key", function () {
      var go = function () {
        busy(genKey, bridge("sshGenerateKey")).then(function (next) {
          render(next);
          setStatus(App.t("已生成新密钥"), true);
        }).catch(showError);
      };
      if (!status.publicKey) { go(); return; }
      App.confirmAction(App.t("旧密钥将不能再登录，需要把新公钥重新加到服务器。"), go, App.t("重新生成密钥？"), App.t("重新生成"));
    });
    keyLine.appendChild(copyKey);
    keyLine.appendChild(importKey);
    keyLine.appendChild(genKey);
    var keyHint = el("p", "ssh-hint", App.t("把公钥加到服务器的 ~/.ssh/authorized_keys；私钥只在手机里，已加密。"));
    form.appendChild(keyHint);

    var importBox = el("div", "ssh-import hidden");
    var importText = el("textarea", "field ssh-import-text");
    importText.rows = 4;
    importText.placeholder = App.t("粘贴私钥（-----BEGIN … PRIVATE KEY-----），不支持口令");
    importText.dataset.ui = "ssh-import-text";
    importText.setAttribute("data-ui-protected", "");
    importText.spellcheck = false;
    importBox.appendChild(importText);
    var importRow = line(importBox);
    var importGo = button(App.t("使用这把私钥"), "ghost", "ssh-import-go", function () {
      busy(importGo, bridge("sshImportKey", [importText.value])).then(function (next) {
        importText.value = "";
        importBox.classList.add("hidden");
        render(next);
        setStatus(App.t("已导入私钥"), true);
      }).catch(showError);
    });
    importRow.appendChild(importGo);
    form.appendChild(importBox);

    // Host key fingerprint  [Forget]
    var hostLine = line(form, "ssh-host-line");
    var hostKey = el("span", "ssh-hint");
    var forget = button(App.t("忘记"), "ssh-mini", "ssh-forget-host-key", function () {
      busy(forget, bridge("sshForgetHostKey")).then(function (next) {
        render(next);
        setStatus(App.t("已忘记主机密钥，下次连接时重新记住"), true);
      }).catch(showError);
    });
    hostLine.appendChild(hostKey);
    hostLine.appendChild(forget);

    // [Save & test] [Terminal & chat]
    var actions = line(form, "ssh-actions");
    var save = button(App.t("保存并测试"), "ghost", "ssh-save", function () {
      var config = { host: host.value.trim(), port: Number(port.value) || 22, user: user.value.trim(), auth: auth };
      if (password.value) config.password = password.value;
      busy(save, bridge("saveSsh", [JSON.stringify(config)]).then(function (next) {
        password.value = "";
        render(next);
        return bridge("sshTest");
      })).then(function (result) {
        render(result.status);
        setStatus(App.t("连接成功"), true);
      }).catch(function (e) {
        try { render(JSON.parse(window.Agent.sshConfig())); } catch (ignored) { /* keep what is shown */ }
        showError(e);
      });
    });
    var open = button(App.t("终端与对话"), "primary", "ssh-chat", function () { App.newAgentSession("ssh"); });
    actions.appendChild(save);
    actions.appendChild(open);

    var auth = status.auth || "key";
    function setAuth(next) {
      auth = next;
      authKey.classList.toggle("active", auth === "key");
      authPassword.classList.toggle("active", auth === "password");
      password.classList.toggle("hidden", auth !== "password");
      keyLine.classList.toggle("hidden", auth !== "key");
      keyHint.classList.toggle("hidden", auth !== "key");
      if (auth !== "key") importBox.classList.add("hidden");
    }

    function render(next) {
      status = next || status;
      password.placeholder = status.hasPassword ? App.t("密码已保存，留空不改") : App.t("密码");
      publicKey.textContent = status.publicKey || App.t("还没有密钥：新建或导入");
      publicKey.classList.toggle("empty", !status.publicKey);
      copyKey.classList.toggle("hidden", !status.publicKey);
      hostKey.textContent = status.fingerprint
        ? App.t("主机密钥 ") + status.fingerprint
        : App.t("首次连接时记住主机密钥，之后变了会拒绝连接");
      forget.classList.toggle("hidden", !status.fingerprint);
    }
    setAuth(auth);
    render(status);
  }

  App.renderSshSettings = renderSshSettings;
  App.sshBridge = bridge;
})(window.App = window.App || {});
