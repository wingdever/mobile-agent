// Remote: a paired computer's agent as the runtime (ledger/plans/remote-agent.md).
// The sidebar switch, the runtime sheet, Settings › Connect › Remote with
// pairing, the workspace chip for a computer's new chats, and the banner when
// the computer cannot be reached. Which calls go to the computer is decided
// in core.js (App.runsRemotely); what a computer offers, by control.catalog.
// Part of the H5 app: scripts load in order and share window.App (see index.html).
(function (App) {
  "use strict";
  var $ = App.$, state = App.state, makeId = App.makeId, pending = App.pending;
  var setStatus = App.setStatus, showError = App.showError;

  // ---- bridge ----

  function bridge(method, args) {
    return new Promise(function (resolve, reject) {
      var id = makeId();
      pending[id] = function (event) {
        if (event.type === "result") resolve(event.result);
        else if (event.type === "error") {
          var error = new Error(event.error || App.t("操作失败"));
          error.code = event.code || "internal";
          reject(error);
        }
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

  function button(text, className, ui, onClick) {
    var node = el("button", className, text);
    node.dataset.ui = ui;
    node.setAttribute("data-ui-protected", "");
    node.onclick = onClick;
    return node;
  }

  // "SHA256:piWvTkBh…" in groups of four, for comparing by eye.
  function groupedFingerprint(fp) {
    return String(fp || "").replace(/^SHA256:/, "").replace(/(.{4})/g, "$1 ").trim();
  }

  function shortFingerprint(fp) {
    var bare = String(fp || "").replace(/^SHA256:/, "");
    return "SHA256:" + bare.slice(0, 4) + "…" + bare.slice(-4);
  }

  // ---- runtime state ----

  function applyState(s) {
    var hosts = (s && s.hosts) || [];
    var current = (s && s.current) || "";
    var host = hosts.filter(function (h) { return h.fingerprint === current; })[0];
    App.runtime = {
      current: host ? current : "",
      name: host ? host.name : "",
      hosts: hosts,
      deviceName: (s && s.deviceName) || "",
      fingerprint: (s && s.fingerprint) || "",
    };
    document.body.classList.toggle("remote", App.isRemote());
    syncComposer();
  }

  function loadRuntime() {
    if (!window.Agent || !window.Agent.remoteState) return;
    try { applyState(JSON.parse(window.Agent.remoteState())); } catch (e) { applyState(null); }
  }

  // Everything that depends on the runtime is read again; the open chat
  // belonged to the old runtime, so a fresh one starts.
  function switchRuntime(fingerprint) {
    return bridge("remoteUse", [fingerprint || ""]).then(function (s) {
      applyState(s);
      hideBanner();
      App.catalog = null;
      App.remoteWorkspaces = [];
      return App.loadCatalog().then(function () {
        if (App.isRemote() && !App.catalog) App.catalog = {}; // unreachable: offer nothing
        return Promise.all([App.loadAgents(), App.loadSessions(), App.isRemote() ? loadWorkspaces() : null]);
      }).then(function () {
        App.newSession();
        App.toggleSidebar(false);
      });
    });
  }

  // ---- runtime / workspace picker (shares #agent-picker with agent selection) ----

  function openRuntimeSheet(title) {
    App.closeOverlay();
    $("agent-picker-title").textContent = title || App.t("选择运行端");
    $("agent-picker").classList.remove("hidden");
  }

  function closeRuntimeSheet() {
    $("agent-picker").classList.add("hidden");
  }

  function openSheet() {
    App.closeOverlay();
    renderRuntimeOptions();
    openRuntimeSheet();
  }

  function renderRuntimeOptions() {
    $("agent-picker-title").textContent = App.t("选择运行端");
    var list = $("agent-picker-list");
    list.textContent = "";
    var options = [{ fingerprint: "", name: App.t("本机"), local: true }].concat(App.runtime.hosts);
    options.forEach(function (h) {
      var row = button("", "runtime-option", "runtime-option", function () {
        closeRuntimeSheet();
        if ((h.fingerprint || "") === App.runtime.current) return;
        switchRuntime(h.fingerprint).catch(showError);
      });
      row.dataset.uiKey = h.local ? "local" : h.name;
      if ((h.fingerprint || "") === App.runtime.current) row.classList.add("active");
      var icon = document.createElementNS("http://www.w3.org/2000/svg", "svg");
      icon.setAttribute("class", "icon small");
      var use = document.createElementNS("http://www.w3.org/2000/svg", "use");
      use.setAttribute("href", h.local ? "#i-phone" : "#i-desktop");
      icon.appendChild(use);
      row.appendChild(icon);
      row.appendChild(el("span", "runtime-option-name", h.name));
      list.appendChild(row);
    });
    list.appendChild(button(App.t("＋ 添加电脑"), "runtime-option runtime-add", "runtime-add", function () {
      closeRuntimeSheet();
      openSettings();
      renderManual();
    }));
  }

  function ping(fingerprint) {
    return bridge("remotePing", [fingerprint]).then(function (r) { return !!(r && r.online); }, function () { return false; });
  }

  // ---- workspaces (a computer's agent keeps every session in one) ----

  App.remoteWorkspaces = [];

  function loadWorkspaces() {
    return App.call("workspace.list").then(function (rows) {
      App.remoteWorkspaces = rows || [];
      App.filterConversations();
      syncChip();
    }).catch(function () {});
  }

  function workspaceKey() { return "remote.workspace." + App.runtime.current; }

  App.remoteWorkspaceId = function () {
    var saved = null;
    try { saved = Number(localStorage.getItem(workspaceKey())); } catch (e) {}
    var list = App.remoteWorkspaces;
    if (saved && list.some(function (w) { return Number(w.id) === saved; })) return saved;
    return list.length ? Number(list[0].id) : null;
  };

  App.remoteWorkspaceName = function (id) {
    var w = App.remoteWorkspaces.filter(function (x) { return Number(x.id) === Number(id); })[0];
    return w ? (w.folder_name || w.name || w.folder_path || "") : "";
  };

  function openWorkspaceSheet() {
    var list = $("agent-picker-list");
    list.textContent = "";
    if (!App.remoteWorkspaces.length) list.appendChild(el("p", "placeholder-note", App.t("电脑上还没有工作区")));
    var current = App.remoteWorkspaceId();
    App.remoteWorkspaces.forEach(function (w) {
      var row = button("", "runtime-option", "workspace-option", function () {
        try { localStorage.setItem(workspaceKey(), String(w.id)); } catch (e) {}
        closeRuntimeSheet();
        syncChip();
      });
      row.dataset.uiKey = w.folder_name || String(w.id);
      if (Number(w.id) === current) row.classList.add("active");
      row.appendChild(el("span", "runtime-option-name", w.folder_name || w.name || String(w.id)));
      row.appendChild(el("span", "runtime-option-status", w.absolute_path || w.folder_path || ""));
      list.appendChild(row);
    });
    openRuntimeSheet(App.t("电脑上的工作区"));
  }

  // The chip in the chat header says where this chat runs: the computer and
  // its workspace. Only a new chat can change the workspace.
  function syncChip() {
    var chip = $("remote-chip");
    if (!chip) return;
    chip.classList.toggle("hidden", !App.isRemote());
    if (!App.isRemote()) return;
    var session = state.sessionId && App.findSession ? App.findSession(state.sessionId) : null;
    var workspaceId = session ? session.workspaceId : App.remoteWorkspaceId();
    var name = App.remoteWorkspaceName(workspaceId);
    $("remote-chip-text").textContent = App.runtime.name + (name ? " · " + name : "");
    chip.disabled = !!state.sessionId;
  }
  App.syncRemoteChip = syncChip;

  // composer.js sets the placeholder (it names the computer when remote).
  function syncComposer() {
    if (App.syncComposer) App.syncComposer();
    syncChip();
  }

  // ---- banner: the computer cannot be reached, or is not the paired one ----

  function showBanner(error) {
    var banner = $("runtime-banner");
    if (!banner) return;
    var changed = error.code === "host_changed";
    banner.classList.toggle("danger", changed);
    $("runtime-banner-text").textContent = changed
      ? App.runtime.name + App.t(" 的身份已改变")
      : App.runtime.name + App.t(" 未连接");
    var action = $("runtime-banner-action");
    action.textContent = changed ? App.t("重新配对") : App.t("重试");
    action.onclick = changed ? openSettings : function () {
      ping(App.runtime.current).then(function (online) {
        if (online) { hideBanner(); App.loadSessions(); }
        else setStatus(App.t("仍然连不上"), false);
      });
    };
    banner.classList.remove("hidden");
    syncComposer();
  }

  function hideBanner() {
    var banner = $("runtime-banner");
    if (banner) banner.classList.add("hidden");
    syncComposer();
  }

  App.onRemoteFailure = function (error) {
    if (error.code === "offline" || error.code === "host_changed") showBanner(error);
  };
  App.onRemoteSuccess = hideBanner;

  // ---- Settings › Connect › Remote ----

  function openSettings() {
    App.openSettingsPage();
    App.openSettingsItem("remote");
  }

  function body() { return $("settings-item-body"); }

  function section(parent, title) {
    if (title) parent.appendChild(el("div", "settings-section-title", title));
    var group = el("div", "settings-group remote-group");
    parent.appendChild(group);
    return group;
  }

  function icon(name) {
    var svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
    svg.setAttribute("class", "icon small");
    var use = document.createElementNS("http://www.w3.org/2000/svg", "use");
    use.setAttribute("href", "#" + name);
    svg.appendChild(use);
    return svg;
  }

  function iconAction(actionIcon, actionTitle, onAction) {
    var btn = el("button", "remote-icon-btn", "");
    btn.dataset.ui = "remote-action";
    btn.dataset.uiKey = actionIcon.replace(/^i-/, "");
    btn.setAttribute("data-ui-protected", "");
    btn.title = actionTitle;
    btn.setAttribute("aria-label", actionTitle);
    btn.appendChild(icon(actionIcon));
    btn.onclick = onAction;
    return btn;
  }

  function renderSettings(container) {
    loadRuntime();
    var root = container || body();
    root.textContent = "";
    var me = section(root, App.t("本机"));
    var selfCard = el("div", "remote-host");
    var selfHead = el("div", "remote-host-head");
    selfHead.appendChild(icon("i-phone"));
    selfHead.appendChild(el("span", "remote-host-name", App.runtime.deviceName));
    selfHead.appendChild(el("span", "runtime-option-status", App.t("本机")));
    selfCard.appendChild(selfHead);
    var selfMeta = el("div", "remote-host-meta");
    selfMeta.appendChild(el("span", "remote-host-fp", App.t("指纹") + " " + shortFingerprint(App.runtime.fingerprint)));
    selfCard.appendChild(selfMeta);
    var selfActions = el("div", "remote-host-actions");
    selfActions.appendChild(iconAction("i-edit", App.t("修改"), function () {
      var name = window.prompt(App.t("配对时告诉电脑的名字"), App.runtime.deviceName);
      if (name == null) return;
      bridge("remoteSetDeviceName", [name]).then(function (s) { applyState(s); renderSettings(); }).catch(showError);
    }));
    selfActions.appendChild(iconAction("i-copy", App.t("复制"), function () {
      copy(App.runtime.fingerprint);
    }));
    selfCard.appendChild(selfActions);
    me.appendChild(selfCard);

    var computers = section(root, App.t("电脑"));
    if (!App.runtime.hosts.length) {
      var empty = el("div", "remote-empty");
      empty.appendChild(el("p", "remote-empty-text", App.t("还没有配对的电脑")));
      computers.appendChild(empty);
    }
    App.runtime.hosts.forEach(function (h) {
      var card = el("div", "remote-host");
      var isCurrent = h.fingerprint === App.runtime.current;
      if (isCurrent) card.classList.add("current");
      var head = el("div", "remote-host-head");
      head.appendChild(icon("i-desktop"));
      head.appendChild(el("span", "remote-host-name", h.name));
      var status = el("span", "runtime-option-status", App.t("检查中…"));
      head.appendChild(status);
      card.appendChild(head);
      var meta = el("div", "remote-host-meta");
      meta.appendChild(el("span", "remote-host-url", h.url.replace(/^https:\/\//, "")));
      meta.appendChild(el("span", "remote-host-fp", App.t("主机指纹 ") + shortFingerprint(h.fingerprint)));
      card.appendChild(meta);
      var actions = el("div", "remote-host-actions");
      var useBtn = button(isCurrent ? App.t("当前") : App.t("设为当前"), "ghost", "remote-use", function () {
        if (!isCurrent) switchRuntime(h.fingerprint).then(function () { renderSettings(); }).catch(showError);
      });
      if (isCurrent) useBtn.disabled = true;
      actions.appendChild(useBtn);
      actions.appendChild(button(App.t("重命名"), "ghost", "remote-rename", function () {
        var name = window.prompt(App.t("电脑名称"), h.name);
        if (name == null) return;
        bridge("remoteRename", [h.fingerprint, name]).then(function (s) { applyState(s); renderSettings(); }).catch(showError);
      }));
      actions.appendChild(button(App.t("忘记"), "ghost danger", "remote-forget", function () {
        App.confirmAction(App.t("忘记这台电脑后需要重新配对才能再连接。"), function () {
          var wasCurrent = h.fingerprint === App.runtime.current;
          bridge("remoteForget", [h.fingerprint]).then(function (r) {
            applyState(r.state);
            if (!r.revoked) setStatus(App.t("电脑上仍保留授权，可在电脑上移除"), true);
            if (wasCurrent) return switchRuntime("");
          }).then(function () { renderSettings(); }).catch(showError);
        }, App.t("忘记 ") + h.name, App.t("忘记"));
      }));
      card.appendChild(actions);
      computers.appendChild(card);
      ping(h.fingerprint).then(function (online) {
        status.textContent = online ? App.t("在线") : App.t("离线");
        status.classList.toggle("online", online);
      });
    });

    var add = el("div", "remote-add");
    add.appendChild(button(App.t("扫码添加"), "primary", "remote-scan", scan));
    add.appendChild(button(App.t("手动输入地址"), "ghost", "remote-manual", function () { renderManual(); }));
    root.appendChild(add);
    root.appendChild(el("p", "placeholder-note remote-add-hint", App.t("在电脑上打开 agent 的 设置 › 远程访问 › 添加手机，扫它显示的二维码。")));
  }

  function copy(text) {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(text).then(function () { setStatus(App.t("已复制"), true); }, function () { setStatus(text, true); });
    } else setStatus(text, true);
  }

  // ---- pairing ----

  // The QR code agent shows: {v, url, host, code}.
  function parseCode(text) {
    var data;
    try { data = JSON.parse(text); } catch (e) { return null; }
    if (!data || !data.url || !/^SHA256:/.test(data.host || "") || !data.code) return null;
    return data;
  }

  function scan() {
    bridge("remoteScan").then(function (r) {
      if (!r || !r.text) return;
      var data = parseCode(r.text);
      if (!data) { setStatus(App.t("这不是 agent 的配对二维码"), false); return; }
      pairWith(data.url, data.host, data.code);
    }).catch(showError);
  }
  App.remoteScan = scan;

  function page(title) {
    App.openSettingsPage();
    App.openSettingsItem("remote");
    var root = body();
    root.textContent = "";
    var box = el("div", "remote-pair");
    box.appendChild(el("h3", "remote-pair-title", title));
    root.appendChild(box);
    return box;
  }

  function waiting(box, text, onCancel) {
    var row = el("div", "remote-pair-wait");
    row.appendChild(el("span", "spinner"));
    row.appendChild(el("span", "", text));
    box.appendChild(row);
    if (onCancel) box.appendChild(button(App.t("取消"), "ghost", "remote-cancel", onCancel));
    return row;
  }

  function pairWith(url, hostFingerprint, code) {
    var box = page(code ? App.t("正在配对") : App.t("等待电脑允许"));
    var cancelled = false;
    var countdown = null;
    if (code) waiting(box, App.t("连接 ") + url.replace(/^https:\/\//, "") + "…");
    else {
      var wait = waiting(box, App.t("请在电脑上点「允许」"), function () { cancelled = true; clearInterval(countdown); renderSettings(); });
      var left = 120;
      var counter = el("span", "remote-countdown", "120s");
      wait.appendChild(counter);
      countdown = setInterval(function () { left -= 1; counter.textContent = Math.max(0, left) + "s"; }, 1000);
    }
    bridge("remotePair", [url, hostFingerprint, code || ""]).then(function (r) {
      clearInterval(countdown);
      if (cancelled) return;
      applyState(r.state);
      paired(r.name, r.fingerprint);
    }, function (error) {
      clearInterval(countdown);
      if (cancelled) return;
      failed(error, !!code);
    });
  }

  function paired(name, fingerprint) {
    var box = page(App.t("已配对 ") + name);
    box.appendChild(el("p", "remote-pair-text", App.t("以后在侧栏顶部就能切到这台电脑，不用再配对。")));
    box.appendChild(button(App.t("设为当前运行端"), "primary", "remote-use-now", function () {
      switchRuntime(fingerprint).then(function () { App.showTab("chat"); }).catch(showError);
    }));
    box.appendChild(button(App.t("稍后"), "ghost", "remote-later", function () { renderSettings(); }));
  }

  function failed(error, withCode) {
    var box = page(App.t("没有配对成功"));
    var text = error.message;
    if (error.code === "unpaired") text = withCode ? App.t("配对码已过期或不对，请在电脑上重新生成") : App.t("电脑没有允许这次连接");
    else if (error.code === "offline") text = App.t("连不上电脑：确认在同一网络，且电脑开了远程访问");
    box.appendChild(el("p", "remote-pair-text", text));
    if (withCode) box.appendChild(button(App.t("重新扫码"), "primary", "remote-scan", scan));
    box.appendChild(button(App.t("返回"), "ghost", "remote-back", function () { renderSettings(); }));
  }

  // Typed address: show the computer's fingerprint to compare, then wait for "Allow".
  function renderManual() {
    var box = page(App.t("手动添加电脑"));
    var input = el("input", "field");
    input.placeholder = "192.168.1.5:18766";
    input.dataset.ui = "remote-address";
    input.setAttribute("data-ui-protected", "");
    input.autocapitalize = "off";
    input.spellcheck = false;
    box.appendChild(input);
    var go = button(App.t("连接"), "primary", "remote-connect", function () {
      var url = input.value.trim();
      if (!url) return;
      go.disabled = true;
      bridge("remoteProbe", [url]).then(function (r) {
        confirmFingerprint(url, r.fingerprint);
      }, function (error) { go.disabled = false; showError(error); });
    });
    box.appendChild(go);
    box.appendChild(button(App.t("返回"), "ghost", "remote-back", function () { renderSettings(); }));
    input.focus();
  }

  function confirmFingerprint(url, fingerprint) {
    var box = page(App.t("核对电脑指纹"));
    box.appendChild(el("p", "remote-pair-text", App.t("请确认与电脑上显示的一致：")));
    box.appendChild(el("div", "remote-fingerprint", groupedFingerprint(fingerprint)));
    box.appendChild(button(App.t("一致，继续"), "primary", "remote-fp-ok", function () { pairWith(url, fingerprint, ""); }));
    box.appendChild(button(App.t("不一致"), "ghost danger", "remote-fp-bad", function () {
      setStatus(App.t("已取消：可能连到了别的电脑"), false);
      renderSettings();
    }));
  }

  // ---- wiring ----

  function bind() {
    if ($("remote-chip")) $("remote-chip").onclick = function () { if (!state.sessionId) openWorkspaceSheet(); };
  }

  App.loadRuntime = loadRuntime;
  App.switchRuntime = switchRuntime;
  // Computers turned off (Settings › Features): back to this phone.
  App.featureListeners.push(function () {
    if (!App.featureOn("remote") && App.runtime && App.isRemote()) switchRuntime("").catch(showError);
  });
  App.renderRemoteSettings = renderSettings;
  App.loadRemoteWorkspaces = loadWorkspaces;
  App.openWorkspaceSheet = openWorkspaceSheet;
  App.openRuntimeSheet = openSheet;
  App.bindRemote = bind;
})(window.App = window.App || {});
