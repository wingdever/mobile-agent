// 文件 (Files, Settings › Connect): app storage, dedicated and device folders, folder chats.
// Also the ADB (device-link) settings page.
// Part of the H5 app: scripts load in order and share window.App (see index.html).
(function (App) {
  "use strict";
  // From core.js (loaded first).
  var $ = App.$, call = App.call, formatSize = App.formatSize, makeId = App.makeId,
    pending = App.pending, setStatus = App.setStatus, showError = App.showError, state = App.state;

  function loadCloudPath(path) {
    state.cloudPath = path || "";
    $("cloud-path-label").textContent = "/" + state.cloudPath;
    $("cloud-content-wrap").classList.add("hidden");
    return call("app.storage", { op: "list", path: state.cloudPath }).then(function (result) {
      var list = $("cloud-file-list");
      list.textContent = "";
      var entries = (result && result.entries) || [];
      if (!entries.length) {
        var note = document.createElement("p");
        note.className = "placeholder-note";
        note.textContent = App.t("此目录为空");
        list.appendChild(note);
      }
      entries.forEach(function (entry) {
        var child = state.cloudPath ? state.cloudPath + "/" + entry.name : entry.name;
        var button = document.createElement("button");
        button.className = "cloud-file-item";
        button.dataset.ui = "entry";
        button.dataset.uiKey = entry.name;
        var name = document.createElement("span");
        name.className = "cloud-file-name";
        name.textContent = entry.name;
        var kindIcon = document.createElementNS("http://www.w3.org/2000/svg", "svg");
        kindIcon.setAttribute("class", "icon row-icon");
        kindIcon.innerHTML = '<use href="#' + (entry.isDirectory ? "i-folder" : "i-file") + '"/>';
        button.appendChild(kindIcon);
        var size = document.createElement("span");
        size.className = "cloud-file-size";
        size.textContent = entry.isDirectory ? "" : formatSize(entry.size);
        button.appendChild(name);
        button.appendChild(size);
        button.onclick = function () {
          if (entry.isDirectory) loadCloudPath(child);
          else call("app.storage", { op: "read", path: child }).then(function (res) {
            $("cloud-content-name").textContent = entry.name;
            $("cloud-content").textContent = ((res && res.content) || "") + (res && res.truncated ? App.t("\n…（内容已截断）") : "");
            $("cloud-content-wrap").classList.remove("hidden");
          }).catch(showError);
        };
        list.appendChild(button);
      });
    }).catch(showError);
  }

  function refreshDedicated() {
    return call("storage.access", { op: "status", scope: "dedicated" }).then(function (result) {
      var authorized = !!(result && result.authorized);
      $("dedicated-status").textContent = authorized
        ? App.t("已绑定：") + ((result && result.rootName) || "")
        : App.t("未绑定，请选择专用目录");
      $("dedicated-browser").classList.toggle("hidden", !authorized);
      $("dedicated-reset-btn").classList.toggle("hidden", !authorized);
      $("dedicated-pick-btn").textContent = authorized ? App.t("重新选择") : App.t("选择目录");
      if (authorized) loadDirPath("dedicated", state.dedicatedPath);
    }).catch(showError);
  }

  function pickStorageDir() {
    var id = makeId();
    pending[id] = function (event) {
      if (event.type === "result") {
        var result = event.result || {};
        if (result.ok) { setStatus(App.t("专用目录已绑定"), true); refreshDedicated(); }
        else setStatus(App.t("未选择目录"), true);
      } else if (event.type === "error") showError(new Error(event.error || App.t("绑定失败")));
    };
    window.Agent.pickStorageDir(id);
  }

  function resetDedicated() {
    call("storage.access", { op: "dedicated.reset" })
      .then(function () { state.dedicatedPath = ""; setStatus(App.t("已解除绑定"), true); refreshDedicated(); })
      .catch(showError);
  }

  function loadDirPath(scope, path) {
    var isDevice = scope === "device";
    if (isDevice && !ensureDeviceAuth()) return;
    var prefix = isDevice ? "device" : "dedicated";
    // The backend calls device folders "managed" (the user picks and manages them).
    var rpcScope = isDevice ? "managed" : "dedicated";
    var current = path || "";
    $(prefix + "-path-label").textContent = "/" + current;
    $(prefix + "-content-wrap").classList.add("hidden");
    return call("storage.access", { op: "list", scope: rpcScope, path: current }).then(function (result) {
      var list = $(prefix + "-file-list");
      list.textContent = "";
      var entries = (result && result.entries) || [];
      if (!entries.length) {
        var note = document.createElement("p");
        note.className = "placeholder-note";
        note.textContent = App.t("此目录为空");
        list.appendChild(note);
      }
      entries.forEach(function (entry) {
        var child = current ? current + "/" + entry.name : entry.name;
        var button = document.createElement("button");
        button.className = "dir-file-item";
        button.dataset.ui = "entry";
        button.dataset.uiKey = entry.name;
        var name = document.createElement("span");
        name.className = "dir-file-name";
        name.textContent = entry.name;
        var kindIcon = document.createElementNS("http://www.w3.org/2000/svg", "svg");
        kindIcon.setAttribute("class", "icon row-icon");
        kindIcon.innerHTML = '<use href="#' + (entry.isDirectory ? "i-folder" : "i-file") + '"/>';
        button.appendChild(kindIcon);
        button.appendChild(name);
        if (!entry.isDirectory) {
          var importBtn = document.createElement("button");
          importBtn.className = "dir-import-btn";
          importBtn.dataset.ui = "import";
          importBtn.textContent = App.t("导入");
          importBtn.onclick = function (event) {
            event.stopPropagation();
            call("storage.access", { op: "import", scope: rpcScope, path: child })
              .then(function () {
                setStatus(App.t("已导入 ") + entry.name, true);
                if (state.cloudSub === "storage") loadCloudPath(state.cloudPath);
              })
              .catch(showError);
          };
          button.appendChild(importBtn);
        }
        button.onclick = function () {
          if (entry.isDirectory) {
            if (isDevice) state.devicePath = child; else state.dedicatedPath = child;
            loadDirPath(scope, child);
          } else {
            call("storage.access", { op: "read", scope: rpcScope, path: child }).then(function (res) {
              $(prefix + "-content-name").textContent = entry.name;
              $(prefix + "-content").textContent = ((res && res.content) || "") + (res && res.truncated ? App.t("\n…（内容已截断）") : "");
              $(prefix + "-content-wrap").classList.remove("hidden");
            }).catch(showError);
          }
        };
        list.appendChild(button);
      });
    }).catch(showError);
  }

  function goUp(scope) {
    var isDevice = scope === "device";
    var key = isDevice ? "devicePath" : "dedicatedPath";
    var parts = state[key].split("/").filter(function (p) { return p; });
    parts.pop();
    state[key] = parts.join("/");
    loadDirPath(scope, state[key]);
  }

  function refreshDevice() {
    return call("storage.access", { op: "status", scope: "managed" }).then(function (result) {
      state.deviceAuthorized = !!(result && result.authorized);
      var entries = (result && result.entries) || [];
      var activeId = result && result.activeId;
      $("device-status").textContent = App.t("设备目录（") + entries.length + App.t("）");
      // 未授权时常驻授权引导条（含「去开启」），不让用户在功能缺失状态下无提示地使用。
      $("device-unlock").classList.toggle("hidden", state.deviceAuthorized);
      renderDeviceEntries(entries, activeId);
      if (state.deviceAuthorized && activeId) {
        var active = null;
        for (var i = 0; i < entries.length; i++) if (entries[i].id === activeId) active = entries[i];
        state.activeDeviceEntry = active;
        if (active) {
          $("device-browser").classList.remove("hidden");
          if (!state.devicePath) loadDirPath("device", "");
        }
      } else {
        state.activeDeviceEntry = null;
        $("device-browser").classList.add("hidden");
      }
      $("device-picker").classList.add("hidden");
      App.syncAgentChip();
    }).catch(showError);
  }

  function renderDeviceEntries(entries, activeId) {
    var list = $("device-dir-list");
    list.textContent = "";
    if (!entries.length) {
      var note = document.createElement("p");
      note.className = "placeholder-note";
      note.textContent = App.t("暂无设备目录，点「添加目录」新增");
      list.appendChild(note);
      return;
    }
    entries.forEach(function (entry) {
      var wrap = document.createElement("div");
      wrap.className = "dir-entry";
      wrap.dataset.ui = "dir";
      wrap.dataset.uiKey = String(entry.id);

      var item = document.createElement("div");
      item.className = "dir-entry-item" + (entry.id === activeId ? " active" : "");
      item.dataset.ui = "activate";
      var meta = document.createElement("span");
      meta.className = "dir-entry-meta";
      var name = document.createElement("span");
      name.className = "dir-entry-name";
      name.textContent = (entry.name || entry.path) + (entry.id === activeId ? App.t(" · 当前") : "");
      var path = document.createElement("span");
      path.className = "dir-entry-path";
      path.textContent = entry.path;
      meta.appendChild(name);
      meta.appendChild(path);
      item.appendChild(meta);

      var chatBtn = document.createElement("button");
      chatBtn.className = "dir-entry-chat";
      chatBtn.dataset.ui = "sessions";
      chatBtn.textContent = App.t("会话 ▾");
      item.appendChild(chatBtn);

      var remove = document.createElement("button");
      remove.className = "dir-entry-remove";
      remove.dataset.ui = "remove";
      remove.textContent = App.t("移除");
      remove.onclick = function (event) {
        event.stopPropagation();
        call("storage.access", { op: "managed.remove", id: entry.id })
          .then(function () { state.devicePath = ""; setStatus(App.t("已移除目录"), true); refreshDevice(); })
          .catch(showError);
      };
      item.appendChild(remove);
      item.onclick = function () {
        call("storage.access", { op: "managed.activate", id: entry.id })
          .then(function () { state.devicePath = ""; refreshDevice(); })
          .catch(showError);
      };

      var panel = document.createElement("div");
      panel.className = "dir-entry-sessions hidden";
      chatBtn.onclick = function (event) {
        event.stopPropagation();
        if (panel.classList.contains("hidden")) {
          loadWorkspaceSessions(entry, panel);
          panel.classList.remove("hidden");
          chatBtn.textContent = App.t("会话 ▴");
        } else {
          panel.classList.add("hidden");
          chatBtn.textContent = App.t("会话 ▾");
        }
      };

      wrap.appendChild(item);
      wrap.appendChild(panel);
      list.appendChild(wrap);
    });
  }

  function loadWorkspaceSessions(entry, panel) {
    panel.textContent = "";
    App.listSessions({ workspacePath: entry.path }).then(function (items) {
      items.forEach(function (s) {
        var button = document.createElement("button");
        button.className = "dir-session-item";
        button.dataset.ui = "session";
        button.dataset.uiKey = String(s.sessionId);
        button.textContent = s.title || App.t("未命名会话");
        button.onclick = function (event) {
          event.stopPropagation();
          App.openSession(s.sessionId, s.title, s.workspacePath || entry.path, s.agentKind);
        };
        panel.appendChild(button);
      });
      if (!items.length) {
        var note = document.createElement("p");
        note.className = "placeholder-note";
        note.textContent = App.t("该目录还没有会话");
        panel.appendChild(note);
      }
      if (state.deviceAuthorized) {
        var fresh = document.createElement("button");
        fresh.className = "dir-session-new";
        fresh.dataset.ui = "new-session";
        fresh.textContent = App.t("＋ 新建会话");
        fresh.onclick = function (event) {
          event.stopPropagation();
          newSessionForWorkspace(entry.path, entry.name || entry.path);
        };
        panel.appendChild(fresh);
      } else {
        var hint = document.createElement("p");
        hint.className = "placeholder-note";
        hint.textContent = App.t("需先开启「所有文件访问权限」才能新建会话");
        panel.appendChild(hint);
      }
    }).catch(showError);
  }

  // 绑定设备目录的会话在使用前必须有「所有文件访问权限」；否则切到设备目录页显示授权引导。
  function requireDeviceAuthForSession(workspacePath) {
    if (!workspacePath) return Promise.resolve(true);
    return call("storage.access", { op: "status", scope: "managed" }).then(function (result) {
      var authorized = !!(result && result.authorized);
      state.deviceAuthorized = authorized;
      if (authorized) return true;
      App.showTab("cloud");
      switchCloudSub("device");
      refreshDevice();
      setStatus(App.t("请先开启「所有文件访问权限」再使用设备目录会话"), false);
      return false;
    });
  }

  function newSessionForWorkspace(path, name) {
    return requireDeviceAuthForSession(path).then(function (ok) {
      if (!ok) return;
      App.resetSessionToggles();
      state.dataReturnToChat = false;
      state.sessionId = null;
      state.sessionTitle = "Mobile Agent";
      state.agentKind = "workspace";
      state.returnToRouter = false;
      state.pendingWorkspacePath = path;
      state.messages = [];
      $("chat-title").textContent = App.agentTitle("workspace");
      App.syncAgentChip();
      showWorkspaceBadge(name, false);
      App.renderMessages();
      App.toggleSidebar(false);
      App.openPage("chat");
      $("input-textarea").value = "";
      App.setComposerMode("normal");
      App.autoResizeInput();
      $("input-textarea").focus();
      return true;
    });
  }

  function workspaceNameForPath(path) {
    if (!path) return "";
    var parts = String(path).split("/").filter(function (p) { return p; });
    return parts.length ? parts[parts.length - 1] : path;
  }

  function showWorkspaceBadge(name, invalid) {
    var badge = $("chat-workspace");
    App.syncDataPageButton();
    if (!state.activeWorkspacePath && !state.pendingWorkspacePath) {
      badge.classList.add("hidden");
      return;
    }
    badge.classList.remove("hidden");
    badge.textContent = (invalid ? App.t("目录已移除 · ") : App.t("目录 · ")) + (name || "");
    badge.classList.toggle("invalid", !!invalid);
  }

  function ensureDeviceAuth() {
    if (state.deviceAuthorized) return true;
    $("device-unlock").classList.remove("hidden");
    return false;
  }

  function openManageStorage() {
    var id = makeId();
    pending[id] = function (event) {
      if (event.type === "result") {
        var result = event.result || {};
        if (result.authorized) $("device-unlock").classList.add("hidden");
        refreshDevice();
      } else if (event.type === "error") showError(new Error(event.error || App.t("打开设置失败")));
    };
    window.Agent.openManageStorageSettings(id);
  }

  function openDevicePicker() {
    if (!ensureDeviceAuth()) return;
    $("device-browser").classList.add("hidden");
    $("device-picker").classList.remove("hidden");
    state.devicePickerPath = "";
    loadDevicePicker("");
  }

  function loadDevicePicker(path) {
    state.devicePickerPath = path || "";
    return call("storage.access", { op: "managed.browse", path: state.devicePickerPath }).then(function (result) {
      state.devicePickerRoot = (result && result.root) || state.devicePickerPath || "/sdcard";
      $("device-picker-path-label").textContent = state.devicePickerPath || state.devicePickerRoot;
      var list = $("device-picker-list");
      list.textContent = "";
      var entries = (result && result.entries) || [];
      if (!entries.length) {
        var note = document.createElement("p");
        note.className = "placeholder-note";
        note.textContent = App.t("此目录无子目录，可直接选为设备目录");
        list.appendChild(note);
      }
      entries.forEach(function (entry) {
        var button = document.createElement("button");
        button.className = "dir-file-item";
        button.dataset.ui = "entry";
        button.dataset.uiKey = entry.name;
        var name = document.createElement("span");
        name.className = "dir-file-name";
        name.textContent = entry.name;
        var kindIcon = document.createElementNS("http://www.w3.org/2000/svg", "svg");
        kindIcon.setAttribute("class", "icon row-icon");
        kindIcon.innerHTML = '<use href="#' + (true ? "i-folder" : "i-file") + '"/>';
        button.appendChild(kindIcon);
        button.appendChild(name);
        button.onclick = function () { loadDevicePicker(entry.path); };
        list.appendChild(button);
      });
    }).catch(showError);
  }

  function selectDevicePicker() {
    var current = state.devicePickerPath || state.devicePickerRoot || "/sdcard";
    call("storage.access", { op: "managed.add", path: current })
      .then(function () { $("device-picker").classList.add("hidden"); state.devicePath = ""; setStatus(App.t("已添加设备目录"), true); refreshDevice(); })
      .catch(showError);
  }

  function switchCloudSub(sub) {
    state.cloudSub = sub;
    ["storage", "dedicated", "device"].forEach(function (name) {
      $("cloud-" + name).classList.toggle("hidden", name !== sub);
    });
    var tabs = document.querySelectorAll(".cloud-subtab");
    for (var i = 0; i < tabs.length; i++) {
      tabs[i].classList.toggle("active", tabs[i].dataset.sub === sub);
    }
    if (sub === "storage") loadCloudPath(state.cloudPath);
    if (sub === "dedicated") refreshDedicated();
    if (sub === "device") refreshDevice();
    App.syncAgentChip();
  }

  // Kotlin pushes status changes here via H5UiBridge.emit (no polling).
  window.__deviceLinkStatusChanged = function (result) { renderAdbStatus(result); };

  function renderAdbStatus(result) {
    var box = $("cloud-adb-status");
    var btn = $("cloud-adb-toggle");
    if (!box || !result) return;
    var lines = [
      App.t("监听：") + (result.running ? App.t("运行中（端口 ") + result.port + App.t("）") : App.t("已停止")),
      App.t("对端：") + (result.connected ? App.t("已连接") : App.t("未连接")),
      App.t("协议版本：") + (result.protocolVersion || "—"),
      App.t("对端能力：") + ((result.peerCapabilities || []).join(", ") || "—"),
    ];
    box.textContent = lines.join("\n");
    renderPressProtected(result);
    if (btn) {
      btn.textContent = result.running ? App.t("停止监听") : App.t("启动监听");
      btn.onclick = function () {
        var id = makeId();
        pending[id] = function (event) {
          var payload = event && event.result;
          renderAdbStatus((payload && payload.result) || payload || result);
        };
        window.Agent.setDeviceLink(!result.running, id);
      };
    }
  }

  // Whether the desktop may press protected controls (post, sign, save):
  // for a developer's agent driving the app. On by default; protected itself.
  function renderPressProtected(result) {
    var row = $("cloud-adb-press-protected");
    if (!row || !window.Agent.setDeviceLinkPressProtected) return;
    row.textContent = "";
    var label = document.createElement("label");
    label.className = "theme-option";
    var input = document.createElement("input");
    input.type = "checkbox";
    input.checked = !!result.pressProtected;
    input.setAttribute("data-ui", "cloud-adb-press-protected-toggle");
    input.setAttribute("data-ui-protected", "");
    input.onchange = function () {
      var id = makeId();
      pending[id] = function (event) {
        var payload = event && event.result;
        renderAdbStatus((payload && payload.result) || payload || result);
      };
      window.Agent.setDeviceLinkPressProtected(input.checked, id);
    };
    label.appendChild(input);
    var text = document.createElement("span");
    text.textContent = App.t("允许桌面按受保护的控件");
    label.appendChild(text);
    row.appendChild(label);
    var note = document.createElement("p");
    note.className = "placeholder-note";
    note.textContent = result.pressProtected
      ? App.t("默认开：连着的桌面可以替你发帖、签名、改设置；需屏幕锁的仍要你确认。")
      : App.t("已关：桌面只能看、能按普通控件。");
    row.appendChild(note);
  }

  // Phone access: what a desktop agent may use of this phone. Only the user
  // turns these on (protected from device-link and the UI assistant).
  var PHONE_ACCESS = [
    ["notify", App.t("通知"), App.t("在手机上发一条通知")],
    ["clipboard", App.t("剪贴板"), App.t("把文字放到手机剪贴板（不读取）")],
    ["location", App.t("位置"), App.t("读取手机位置；应用开着时最准")],
    ["calendar", App.t("日历"), App.t("读取手机日历里的日程")],
  ];

  function renderPhoneAccess(status) {
    var list = $("phone-access-list");
    if (!list || !status) return;
    list.textContent = "";
    PHONE_ACCESS.forEach(function (entry) {
      var cap = entry[0], s = status[cap] || {};
      var row = document.createElement("label");
      row.className = "theme-option";
      var text = document.createElement("span");
      text.textContent = entry[1];
      var hint = document.createElement("small");
      hint.className = "phone-access-hint";
      hint.textContent = s.on && !s.permitted ? App.t("未获 Android 授权，关掉再打开可重新申请") : entry[2];
      text.appendChild(document.createElement("br"));
      text.appendChild(hint);
      var box = document.createElement("input");
      box.type = "checkbox";
      box.checked = !!s.on;
      box.dataset.ui = "phone-access";
      box.dataset.uiKey = cap;
      box.setAttribute("data-ui-protected", "");
      box.setAttribute("aria-label", entry[1]);
      box.onchange = function () {
        var id = makeId();
        pending[id] = function (event) {
          var payload = event && event.result;
          renderPhoneAccess((payload && payload.result) || payload);
        };
        window.Agent.setPhoneAccess(cap, box.checked, id);
      };
      row.appendChild(text);
      row.appendChild(box);
      list.appendChild(row);
    });
  }

  // Settings › ADB: device-link status and phone access.
  function renderAdbSettings(body) {
    function panel(title, note) {
      var box = document.createElement("div");
      box.className = "adb-status-panel";
      var h = document.createElement("h4");
      h.textContent = title;
      box.appendChild(h);
      if (note) {
        var p = document.createElement("p");
        p.className = "placeholder-note";
        p.textContent = note;
        box.appendChild(p);
      }
      body.appendChild(box);
      return box;
    }
    var link = panel(App.t("device-link 服务状态"));
    var status = document.createElement("div");
    status.id = "cloud-adb-status";
    status.className = "adb-status-body";
    status.textContent = App.t("读取中…");
    link.appendChild(status);
    var toggle = document.createElement("button");
    toggle.id = "cloud-adb-toggle";
    toggle.className = "primary";
    toggle.setAttribute("data-ui-protected", "");
    link.appendChild(toggle);
    var press = document.createElement("div");
    press.id = "cloud-adb-press-protected";
    link.appendChild(press);
    var hint = document.createElement("p");
    hint.className = "placeholder-note";
    hint.textContent = App.t("桌面经 adb 连入后，可查看本机界面、配置 provider、读写 workspace 文件。");
    link.appendChild(hint);
    var access = panel(App.t("手机能力"), App.t("桌面智能体可用的手机能力，默认全关。"));
    var list = document.createElement("div");
    list.id = "phone-access-list";
    access.appendChild(list);
    refreshAdbStatus();
  }

  function refreshAdbStatus() {
    if (window.Agent.phoneAccess) {
      try { renderPhoneAccess(JSON.parse(window.Agent.phoneAccess())); } catch (e) { /* older host */ }
    }
    if (!window.Agent.deviceLinkStatus) return;
    try { renderAdbStatus(JSON.parse(window.Agent.deviceLinkStatus())); }
    catch (e) {
      var box = $("cloud-adb-status");
      if (box) box.textContent = App.t("状态读取失败：") + e.message;
    }
  }

  function readFile() {
    call("fs.read", { path: $("file-path-input").value })
      .then(function (result) { $("file-content").value = (result && result.content) || ""; })
      .catch(showError);
  }

  App.goUp = goUp;
  App.loadCloudPath = loadCloudPath;
  App.loadDevicePicker = loadDevicePicker;
  App.newSessionForWorkspace = newSessionForWorkspace;
  App.openDevicePicker = openDevicePicker;
  App.openManageStorage = openManageStorage;
  App.pickStorageDir = pickStorageDir;
  App.readFile = readFile;
  App.refreshDevice = refreshDevice;
  App.renderAdbSettings = renderAdbSettings;
  App.requireDeviceAuthForSession = requireDeviceAuthForSession;
  App.resetDedicated = resetDedicated;
  App.selectDevicePicker = selectDevicePicker;
  App.showWorkspaceBadge = showWorkspaceBadge;
  App.switchCloudSub = switchCloudSub;
  App.workspaceNameForPath = workspaceNameForPath;
})(window.App = window.App || {});
