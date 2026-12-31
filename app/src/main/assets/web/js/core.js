// Shared state, transport, RPC calls and small helpers.
// Part of the H5 app: scripts load in order and share window.App (see index.html).
(function (App) {
  "use strict";

  var state = {
    tab: "chat",
    page: null,
    sidebarOpen: false,
    dataReturnToChat: false,
    navGestureActive: false,
    composerMode: "normal",
    sessionId: null,
    sessionTitle: "Mobile Agent",
    agentKind: "chat",
    // agent.list 结果：id → profile 名称；agentKind 里 main 记为 "chat"。
    agents: [],
    agentNames: { ideas: App.t("灵感记忆"), record: App.t("日常记录"), todo: App.t("待办"), workspace: App.t("文件助手"), operator: App.t("界面助手") },
    ideasEditId: null,
    recordEditId: null,
    todoEditId: null,
    renameTargetId: null,
    pendingWorkspacePath: "",
    activeWorkspacePath: "",
    messages: [],
    busy: false,
    stopped: false,
    resumeTail: false,
    pendingPerm: null,
    currentItem: null,
    actionTargetId: null,
    actionTargetTitle: "",
    currentStepSeq: 0,
    currentTurn: 1,
    cloudSub: "storage",
    cloudPath: "",
    dedicatedPath: "",
    devicePath: "",
    deviceAuthorized: false,
    devicePickerPath: "",
    devicePickerRoot: "",
    model: "",
    deepThink: false,
    search: false,
    composerStripCollapsed: true,
    sessionDevice: "",
    sessionAgent: "",
    // null = no pending device; "" = pending switch to this phone.
    pendingDeviceSwitch: null,
    pendingAgentSwitch: "",
    mermaidSource: "",
    mermaidViewerSource: false,
    diagramKind: "mermaid",
    mermaidRotation: 0,
    mermaidScale: 1,
    mermaidPanX: 0,
    mermaidPanY: 0,
    providerDraft: { llm: [], asr: [], t9n: [] },
    providerPresets: { llm: [], asr: [], t9n: [] },
    providerSub: "llm",
    providerChoosing: null,
    voiceDetailId: null,
    voicePlaying: false,
    voiceLongPressTimer: null,
    voiceRecording: false,
    voicePending: null,
    // Who a side page's composer addresses (see sendFromSidePage).
    sideAgent: "auto",
    pendingPageContext: "",
    sideChat: null,
    activeDeviceEntry: null
  };
  var pending = {};
  App.config = { mode: "local", baseUrl: "", token: "" };
  App.transport;
  App.themeSetting = "system";
  var $ = function (id) { return document.getElementById(id); };

  function makeId() { return Math.random().toString(36).slice(2); }

  function deltaText(value) {
    return typeof value === "string" ? value : "";
  }

  // A short popup over whatever page is open; errors (ok false) stay longer.
  var toastTimer = null;

  function setStatus(text, ok) {
    var node = $("toast");
    if (!node || !text) return;
    if (toastTimer) clearTimeout(toastTimer);
    node.textContent = text;
    node.classList.toggle("error", !ok);
    node.classList.remove("hidden", "fading");
    toastTimer = setTimeout(function () {
      node.classList.add("fading");
      toastTimer = setTimeout(function () { node.classList.add("hidden"); toastTimer = null; }, 200);
    }, ok ? 2200 : 4000);
  }

  function placeholder(text) {
    setStatus(text, true);
  }

  function applyTheme(setting) {
    App.themeSetting = setting;
    var dark = setting === "dark" ||
      (setting === "system" && window.matchMedia &&
        window.matchMedia("(prefers-color-scheme: dark)").matches);
    document.documentElement.setAttribute("data-theme", dark ? "dark" : "light");
    try { localStorage.setItem("theme", setting); } catch (e) {}
  }

  function formatTime(ms) {
    var date = new Date(Number(ms) || 0);
    if (isNaN(date.getTime())) return "";
    return date.toLocaleString("zh-CN", {
      month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", hour12: false,
    });
  }

  function formatRecordTime(ms) {
    var d = new Date(Number(ms) || 0);
    if (isNaN(d.getTime())) return "";
    function pad(n) { return (n < 10 ? "0" : "") + n; }
    return d.getFullYear() + "-" + pad(d.getMonth() + 1) + "-" + pad(d.getDate()) +
      " " + pad(d.getHours()) + ":" + pad(d.getMinutes());
  }

  function createBridgeTransport() {
    return {
      call: function (request, onEvent) {
        return new Promise(function (resolve, reject) {
          var id = request.callId;
          pending[id] = function (event) {
            if (event.type === "result") resolve(event.result);
            else if (event.type === "error") reject(rpcError(event, App.t("调用失败")));
            else if (onEvent) onEvent(event);
          };
          window.Agent.call(JSON.stringify(request), id);
        });
      },
      importFile: function (name, data) {
        return new Promise(function (resolve, reject) {
          var id = makeId();
          pending[id] = function (event) {
            if (event.type === "result") resolve(event.result);
            else if (event.type === "error") reject(rpcError(event, App.t("导入失败")));
          };
          window.Agent.importFile(name, data, id);
        });
      },
    };
  }

  function createHttpTransport(baseUrl, token) {
    function call(request, onEvent) {
      return fetch(baseUrl + "/api/call", {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "Authorization": "Bearer " + token,
        },
        body: JSON.stringify(request),
      }).then(function (res) {
        var contentType = res.headers.get("content-type") || "";
        if (contentType.indexOf("application/json") >= 0) {
          return res.json().then(function (data) {
            if (!res.ok) throw new Error(data.error || "HTTP " + res.status);
            return data;
          });
        }
        if (!res.ok) throw new Error("HTTP " + res.status);
        var reader = res.body.getReader();
        var decoder = new TextDecoder();
        var buffer = "";
        var result = null;
        var failure = null;
        function pump() {
          return reader.read().then(function (chunk) {
            if (chunk.done) {
              if (failure) throw failure;
              return result;
            }
            buffer += decoder.decode(chunk.value, { stream: true });
            var index;
            while ((index = buffer.indexOf("\n\n")) !== -1) {
              var block = buffer.slice(0, index);
              buffer = buffer.slice(index + 2);
              var line = block.split("\n").filter(function (l) { return l.indexOf("data:") === 0; })[0];
              if (!line) continue;
              var data = line.slice(5).trim();
              if (!data || data === "[DONE]") continue;
              var event;
              try { event = JSON.parse(data); } catch (e) { continue; }
              if (event.type === "result") result = event.result;
              else if (event.type === "error") failure = rpcError(event, App.t("调用失败"));
              else if (onEvent) onEvent(event);
            }
            return pump();
          });
        }
        return pump();
      });
    }

    function importFile(name, data) {
      var binary = atob(data);
      var bytes = new Uint8Array(binary.length);
      for (var i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
      return fetch(baseUrl + "/api/import", {
        method: "POST",
        headers: {
          "Content-Type": "application/octet-stream",
          "X-File-Name": encodeURIComponent(name),
          "Authorization": "Bearer " + token,
        },
        body: bytes,
      }).then(function (res) {
        if (!res.ok) throw new Error("HTTP " + res.status);
        return res.json();
      });
    }

    return { call: call, importFile: importFile };
  }

  window.__agentEmit = function (id, event) {
    var entry = pending[id];
    if (!entry) return;
    if (event.type === "result" || event.type === "error") delete pending[id];
    entry(event);
  };

  // Where chats run (docs/runtime-switch.md): runtime.current is "" for this
  // phone, otherwise the conversation's computer host fingerprint. browseDevice
  // is the sidebar's session-discovery device and is independent of it.
  App.runtime = { current: "", name: "", hosts: [], deviceName: "", fingerprint: "" };
  App.browseDevice = "";
  App.isRemote = function () { return !!App.runtime.current; };
  App.hasPendingDevice = function () {
    return state.pendingDeviceSwitch !== null && state.pendingDeviceSwitch !== undefined;
  };
  App.pendingDeviceOr = function (fallback) {
    return App.hasPendingDevice() ? state.pendingDeviceSwitch : fallback;
  };

  // Chat-side commands go to the conversation's computer; settings, files, notes,
  // voice and the rest are this phone's and always stay here.
  var REMOTE_FNS = /^(session\.|message\.|turn\.|interactions\.|chat\.(send|stop)$|agent\.(list|get)$|workspace\.list$|control\.(catalog|describe)$)/;
  App.runsRemotely = function (fn) { return App.isRemote() && REMOTE_FNS.test(fn); };

  // An explicit fingerprint targets that computer without changing runtime.current;
  // silent calls (sidebar session discovery) do not toggle the chat's banner.
  function remoteCall(request, onEvent, fingerprint, silent) {
    return new Promise(function (resolve, reject) {
      var id = request.callId;
      pending[id] = function (event) {
        if (event.type === "result") {
          if (!silent && App.onRemoteSuccess) App.onRemoteSuccess();
          resolve(event.result);
        } else if (event.type === "error") {
          var error = rpcError(event, App.t("调用失败"));
          if (!silent && App.onRemoteFailure) App.onRemoteFailure(error);
          reject(error);
        } else if (onEvent) onEvent(event);
      };
      if (fingerprint) window.Agent.remoteCallOn(JSON.stringify(request), fingerprint, id);
      else window.Agent.remoteCall(JSON.stringify(request), id);
    });
  }

  function invoke(request, onEvent, target, silent) {
    var promise;
    if (target && App.isCodebuddyDevice && App.isCodebuddyDevice(target)) {
      promise = App.codebuddyCall(request, onEvent, target);
    } else {
      promise = target
        ? remoteCall(request, onEvent, target, silent === true)
        : App.transport.call(request, onEvent);
    }
    promise.callId = request.callId;
    return promise;
  }

  // Management commands on the computer can return a confirmation challenge;
  // consume it here so every caller receives the final result.
  function confirmControl(result, fn, params, onEvent, target) {
    if (!result || result.status !== "confirmation_required" || !result.confirmationId || fn === "control.confirm") {
      return Promise.resolve(result);
    }
    return new Promise(function (resolve, reject) {
      var ok = $("confirm-ok-btn");
      var cancel = $("confirm-cancel-btn");
      function restore() {
        ok.onclick = null;
        cancel.onclick = function () { $("confirm-modal").classList.add("hidden"); };
      }
      $("confirm-title").textContent = App.t("确认执行");
      var detail = result.preview && result.preview.params ? JSON.stringify(result.preview.params) : "";
      $("confirm-text").textContent = (result.summary || result.command || fn) + (detail ? "\n" + detail : "");
      ok.textContent = App.t("允许");
      ok.onclick = function () {
        $("confirm-modal").classList.add("hidden");
        restore();
        invoke({ fn: "control.confirm", params: { confirmationId: result.confirmationId }, callId: makeId() }, onEvent, target)
          .then(resolve, reject);
      };
      cancel.onclick = function () {
        $("confirm-modal").classList.add("hidden");
        restore();
        reject(new Error(App.t("已取消")));
      };
      $("confirm-modal").classList.remove("hidden");
    });
  }

  App.callOnDevice = function (fn, params, fingerprint, onEvent) {
    var request = { fn: fn, params: params || {}, callId: makeId() };
    var fp = typeof fingerprint === "string" ? fingerprint : "";
    var raw = invoke(request, onEvent, fp, true);
    var promise = raw.then(function (result) {
      return confirmControl(result, fn, params, onEvent, fp);
    });
    promise.callId = raw.callId;
    return promise;
  };

  // callId: pass one to refer to this call later (chat.stop does).
  function call(fn, params, onEvent, callId) {
    var request = { fn: fn, params: params || {}, callId: callId || makeId() };
    var handler = function (event) {
      if (event.type === "approval-request") showPermission(event);
      else if (onEvent) onEvent(event);
    };
    var target = App.runsRemotely(fn) ? App.runtime.current : "";
    var raw = invoke(request, handler, target);
    var promise = raw.then(function (result) {
      return confirmControl(result, fn, params, handler, target);
    });
    promise.callId = raw.callId;
    return promise;
  }

  // Stops a running call: the remote runtime takes chat.stop by session so any
  // UI can stop a turn started by another; this phone's runtime takes callId.
  App.stopCall = function (callId) {
    if (App.isRemote()) {
      return call("chat.stop", { payload: { session_id: App.state.sessionId } });
    }
    return call("chat.stop", { callId: callId });
  };

  function showPermission(event) {
    // agent emits approval-request for every permission decision; only an "ask"
    // carries an id and waits for the user. Auto allow/deny is informational.
    if (event.id == null || event.permission !== "ask" || event.autoDenied) return;
    state.pendingPerm = event.id;
    var text = $("permission-text");
    text.textContent = "";
    if (event.display) {
      var strong = document.createElement("strong");
      strong.textContent = event.display;
      text.appendChild(strong);
      text.appendChild(document.createElement("br"));
    }
    if (event.warning) {
      var warn = document.createElement("span");
      warn.className = "perm-warning";
      warn.textContent = event.warning;
      text.appendChild(warn);
      text.appendChild(document.createElement("br"));
    }
    var detail = document.createElement("span");
    detail.className = "perm-detail";
    var args = event.arguments;
    if (args && typeof args === "object") args = JSON.stringify(args);
    detail.textContent = (App.isRemote() ? App.runtime.name + " · " : "") + App.t("工具 ") + (event.name || "") + App.t("，参数 ") + (args || "");
    text.appendChild(detail);
    $("permission-modal").classList.remove("hidden");
  }

  App.resolvePermissionCard = function resolvePermissionCard(id) {
    if (state.pendingPerm == null || String(state.pendingPerm) !== String(id)) return;
    state.pendingPerm = null;
    $("permission-modal").classList.add("hidden");
  };

  function answerPermission(approved) {
    var id = state.pendingPerm;
    if (id == null) return;
    state.pendingPerm = null;
    $("permission-modal").classList.add("hidden");
    // agent answers approvals with interactions.approve; this phone with control.confirm.
    if (App.offers("interactions.approve")) {
      call("interactions.approve", { payload: { id: id, decision: approved ? "approve" : "deny" } }).catch(showError);
    } else {
      call("control.confirm", { confirmationId: id, approved: approved }).catch(showError);
    }
  }

  function showError(error) {
    setStatus(App.t("错误: ") + error.message, false);
  }

  function confirmAction(message, onConfirm, title, okLabel) {
    $("confirm-title").textContent = title || App.t("删除会话");
    $("confirm-text").textContent = message || App.t("确定删除这个会话吗？此操作不可恢复。");
    $("confirm-ok-btn").textContent = okLabel || App.t("删除");
    $("confirm-modal").classList.remove("hidden");
    $("confirm-ok-btn").onclick = function () {
      $("confirm-modal").classList.add("hidden");
      onConfirm();
    };
  }

  function confirmDelete(message, onConfirm, title) {
    confirmAction(message, onConfirm, title, App.t("删除"));
  }

  function formatDuration(ms) {
    var total = Math.round((Number(ms) || 0) / 1000);
    var m = Math.floor(total / 60);
    var s = total % 60;
    return m + ":" + (s < 10 ? "0" : "") + s;
  }

  // Long-press without stealing the click: a fired long-press swallows the
  // click that follows it. Also exposed to device-link as a longPress action.
  function bindLongPress(node, onLongPress) {
    var timer = null;
    var fired = false;
    var startX = 0, startY = 0;
    function cancel() { if (timer) { clearTimeout(timer); timer = null; } }
    function down(e) {
      fired = false;
      var t = e.touches && e.touches[0];
      startX = t ? t.clientX : e.clientX;
      startY = t ? t.clientY : e.clientY;
      cancel();
      timer = setTimeout(function () { timer = null; fired = true; onLongPress(); }, App.LONG_PRESS_EDIT_MS);
    }
    function move(e) {
      var t = e.touches && e.touches[0];
      var x = t ? t.clientX : e.clientX, y = t ? t.clientY : e.clientY;
      if (Math.abs(x - startX) > 10 || Math.abs(y - startY) > 10) cancel();
    }
    node.addEventListener("touchstart", down, { passive: true });
    node.addEventListener("touchmove", move, { passive: true });
    node.addEventListener("touchend", cancel);
    node.addEventListener("touchcancel", cancel);
    node.addEventListener("contextmenu", function (e) { e.preventDefault(); });
    node.addEventListener("click", function (e) {
      if (fired) { fired = false; e.stopImmediatePropagation(); e.preventDefault(); }
    }, true);
    node.dataset.uiActions = ((node.dataset.uiActions || "") + " longPress").trim();
    node.__uiActions = Object.assign(node.__uiActions || {}, { longPress: onLongPress });
  }

  /* ---------- 智能体编辑 ---------- */

  // Background work a UI-tree reader should wait for (reported as screen.busy).
  function trackBusy(promise) {
    state.pendingWork = (state.pendingWork || 0) + 1;
    return promise.finally(function () { state.pendingWork -= 1; });
  }

  /* ---------- 语音转写 ---------- */

  function nativeCall(method) {
    return function () {
      var args = Array.prototype.slice.call(arguments);
      return new Promise(function (resolve, reject) {
        var id = makeId();
        pending[id] = function (event) {
          if (event.type === "result") resolve(event.result);
          else if (event.type === "error") reject(rpcError(event, App.t("调用失败")));
        };
        args.push(id);
        window.Agent[method].apply(window.Agent, args);
      });
    };
  }

  function clone(value) { return JSON.parse(JSON.stringify(value)); }

  function formatSize(bytes) {
    var n = Number(bytes) || 0;
    if (n < 1024) return n + " B";
    if (n < 1024 * 1024) return Math.round(n / 1024) + " KB";
    return (n / (1024 * 1024)).toFixed(1) + " MB";
  }

  // 历史数据里可能有模型误输出的 "null"/"undefined" 占位文本，渲染前清理。
  function cleanText(value) {
    var text = value == null ? "" : String(value);
    if (text.trim() === "null" || text.trim() === "undefined") return "";
    // 去掉尾部连续拼接的 null/undefined 占位（如「继续移动文件：nullnullnull」）。
    return text.replace(/(?:null|undefined)+$/, "").trimEnd();
  }

  /* ---------- 事件绑定 ---------- */

  function each(selector, handler) {
    var nodes = document.querySelectorAll(selector);
    for (var i = 0; i < nodes.length; i++) {
      nodes[i].onclick = function () { handler(this); };
    }
  }

  App.$ = $;
  App.answerPermission = answerPermission;
  App.applyTheme = applyTheme;
  App.bindLongPress = bindLongPress;
  App.call = call;

  // An error event carries {error, code}: the text is for people, the code
  // (unknown_command, invalid_params, not_found, …) for branching.
  function rpcError(event, fallback) {
    var error = new Error(event.error || fallback);
    error.code = event.code || "internal";
    return error;
  }

  // What the runtime offers (control.catalog): command → parameter names.
  // Until it has loaded, assume this app's own runtime, which has everything.
  App.catalog = null;
  App.loadCatalog = function loadCatalog() {
    return call("control.catalog", { withParams: true }).then(function (list) {
      var map = {};
      (list || []).forEach(function (c) {
        map[c.name] = Object.keys((c.params && c.params.properties) || {});
      });
      App.catalog = map;
    }).catch(function () {});
  };
  App.offers = function offers(fn) { return !App.catalog || !!App.catalog[fn]; };
  App.accepts = function accepts(fn, param) {
    if (!App.catalog) return true;
    var params = App.catalog[fn];
    return !!params && params.indexOf(param) >= 0;
  };
  App.cleanText = cleanText;
  App.clone = clone;
  App.confirmAction = confirmAction;
  App.confirmDelete = confirmDelete;
  App.createBridgeTransport = createBridgeTransport;
  App.createHttpTransport = createHttpTransport;
  App.deltaText = deltaText;
  App.each = each;
  App.formatDuration = formatDuration;
  App.formatRecordTime = formatRecordTime;
  App.formatSize = formatSize;
  App.formatTime = formatTime;
  App.makeId = makeId;
  App.nativeCall = nativeCall;
  App.pending = pending;
  App.placeholder = placeholder;
  App.setStatus = setStatus;
  App.showError = showError;
  App.state = state;
  App.trackBusy = trackBusy;
})(window.App = window.App || {});
