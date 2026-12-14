(function () {
  "use strict";

  var state = { sessionId: null, messages: [], busy: false, pendingPerm: null };
  var pending = {};
  var config = { mode: "local", baseUrl: "", token: "" };
  var transport;
  var $ = function (id) { return document.getElementById(id); };

  function makeId() { return Math.random().toString(36).slice(2); }

  function deltaText(value) {
    return typeof value === "string" ? value : "";
  }

  function setStatus(text, ok) {
    var node = $("connection-status");
    node.textContent = text;
    node.style.color = ok ? "var(--ok)" : "var(--muted)";
  }

  function renderMessages() {
    var box = $("message-list");
    $("empty-state").classList.toggle("hidden", state.messages.length > 0);
    box.querySelectorAll(".message").forEach(function (node) { node.remove(); });
    state.messages.forEach(function (m) {
      if (m.role === "assistant" && m.thought && m.thought !== "null") {
        var thought = document.createElement("div");
        thought.className = "message thought";
        var thoughtRole = document.createElement("div");
        thoughtRole.className = "message-role";
        thoughtRole.textContent = "思考";
        var thoughtContent = document.createElement("div");
        thoughtContent.className = "message-content";
        thoughtContent.textContent = m.thought;
        thought.appendChild(thoughtRole);
        thought.appendChild(thoughtContent);
        box.appendChild(thought);
      }
      var row = document.createElement("div");
      row.className = "message " + (m.role === "user" ? "user" : "assistant");
      var role = document.createElement("div");
      role.className = "message-role";
      role.textContent = m.role === "user" ? "用户" : "助手";
      var content = document.createElement("div");
      content.className = "message-content";
      content.textContent = m.content || "";
      row.appendChild(role);
      row.appendChild(content);
      box.appendChild(row);
    });
    box.scrollTop = box.scrollHeight;
  }

  var renderTimer = null;
  function scheduleRender() {
    if (renderTimer) return;
    renderTimer = window.setTimeout(function () { renderTimer = null; renderMessages(); }, 80);
  }
  function flushRender() {
    if (renderTimer) { window.clearTimeout(renderTimer); renderTimer = null; }
    renderMessages();
  }

  window.__agentEmit = function (id, event) {
    var entry = pending[id];
    if (!entry) return;
    if (event.type === "result" || event.type === "error") delete pending[id];
    entry(event);
  };

  function createBridgeTransport() {
    return {
      call: function (request, onEvent) {
        return new Promise(function (resolve, reject) {
          var id = request.callId;
          pending[id] = function (event) {
            if (event.type === "result") resolve(event.result);
            else if (event.type === "error") reject(new Error(event.error || "调用失败"));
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
            else if (event.type === "error") reject(new Error(event.error || "导入失败"));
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
              else if (event.type === "error") failure = new Error(event.error || "调用失败");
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

  function call(fn, params, onEvent) {
    var request = { fn: fn, params: params || {}, callId: makeId() };
    return transport.call(request, function (event) {
      if (event.type === "approval-request") showPermission(event);
      else if (onEvent) onEvent(event);
    });
  }

  function showPermission(event) {
    state.pendingPerm = event.id;
    $("permission-text").textContent =
      "工具 " + (event.name || "") + " 请求执行，参数 " + (event.arguments || "");
    $("permission-modal").classList.remove("hidden");
  }

  function answerPermission(approved) {
    var id = state.pendingPerm;
    if (!id) return;
    state.pendingPerm = null;
    $("permission-modal").classList.add("hidden");
    call("control.confirm", { confirmationId: id, approved: approved }).catch(showError);
  }

  function showError(error) {
    setStatus("错误: " + error.message, false);
  }

  function formatTime(ms) {
    var date = new Date(Number(ms) || 0);
    if (isNaN(date.getTime())) return "";
    return date.toLocaleString("zh-CN", {
      month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", hour12: false,
    });
  }

  function loadSessions() {
    return call("session.list").then(function (result) {
      var items = (result && result.sessions) || [];
      var list = $("session-list");
      list.textContent = "";
      items.forEach(function (s) {
        var button = document.createElement("button");
        button.className = "session-item";
        button.dataset.id = String(s.sessionId);
        button.dataset.steps = JSON.stringify(s.stepIds || []);
        var name = document.createElement("span");
        name.className = "session-name-label";
        name.textContent = s.title || "未命名会话";
        var updated = document.createElement("span");
        updated.className = "session-updated-label";
        updated.textContent = formatTime(s.updatedAt);
        button.appendChild(name);
        button.appendChild(updated);
        button.onclick = function () {
          openSession(Number(button.dataset.id), JSON.parse(button.dataset.steps || "[]"));
        };
        list.appendChild(button);
      });
    }).catch(showError);
  }

  function openSession(id, stepIds) {
    state.sessionId = id;
    var steps = stepIds || [];
    return Promise.all(steps.map(function (stepId) {
      return call("message.list", { step_id: stepId }).then(function (result) {
        return (result && result.messages) || [];
      });
    })).then(function (groups) {
      var all = [];
      groups.forEach(function (group) { all = all.concat(group); });
      state.messages = all.filter(function (m) {
        return m.role === "user" || m.role === "assistant";
      }).map(function (m) { return { role: m.role, content: m.content, thought: m.thought || "" }; });
      renderMessages();
      $("sidebar").classList.remove("open");
    }).catch(showError);
  }

  function newSession() {
    state.sessionId = null;
    state.messages = [];
    renderMessages();
    $("sidebar").classList.remove("open");
    $("input-textarea").focus();
  }

  function send() {
    if (state.busy) return;
    var text = $("input-textarea").value.trim();
    if (!text) return;
    state.busy = true;
    $("send-btn").disabled = true;
    $("input-textarea").value = "";

    state.messages.push({ role: "user", content: text });
    var assistant = { role: "assistant", content: "", thought: "" };
    state.messages.push(assistant);
    renderMessages();

    // 历史由服务端从本地 surface 重建；H5 只提交本轮输入。
    var params = { messages: [{ role: "user", content: text }] };
    if (state.sessionId) params.sessionId = state.sessionId;

    call("chat.send", params, function (event) {
      if (event.type === "reasoning") {
        assistant.thought += deltaText(event.delta);
        scheduleRender();
        return;
      }
      assistant.content += deltaText(event.delta);
      scheduleRender();
    }).then(function (result) {
      if (result && typeof result.content === "string") assistant.content = result.content;
      flushRender();
      if (state.sessionId) return null;
      return call("session.list").then(function (list) {
        var items = (list && list.sessions) || [];
        if (items.length) state.sessionId = items[0].sessionId;
      });
    }).then(function () {
      return loadSessions();
    }).then(function () {
      setStatus("就绪", true);
    }).catch(function (error) {
      assistant.content = "[调用失败] " + error.message;
      flushRender();
      showError(error);
    }).finally(function () {
      state.busy = false;
      $("send-btn").disabled = false;
    });
  }

  function openPanel(title, name) {
    $("panel-title").textContent = title;
    $("settings-panel").classList.toggle("hidden", name !== "settings");
    $("files-panel").classList.toggle("hidden", name !== "files");
    $("panel-overlay").classList.remove("hidden");
  }

  function closePanel() {
    $("panel-overlay").classList.add("hidden");
  }

  function loadServing() {
    if (config.mode !== "local") return;
    var value;
    try { value = JSON.parse(window.Agent.servingConfig()); }
    catch (e) { return; }
    $("serving-enabled").checked = !!value.enabled;
    $("serving-token").textContent = value.token || "";
    $("serving-base-url").textContent = value.baseUrl || "";
  }

  function toggleServing() {
    var id = makeId();
    pending[id] = function (event) {
      if (event.type === "result") {
        setStatus($("serving-enabled").checked ? "对外服务已开启" : "对外服务已关闭", true);
        loadServing();
      } else if (event.type === "error") showError(new Error(event.error || "操作失败"));
    };
    window.Agent.setServing($("serving-enabled").checked, id);
  }

  function openSettings() {
    loadServing();
    call("config.providers.get").then(function (result) {
      $("providers-input").value = JSON.stringify((result && result.providers) || [], null, 2);
      openPanel("Provider 配置", "settings");
    }).catch(showError);
  }

  function saveConfig() {
    var providers;
    try { providers = JSON.parse($("providers-input").value); }
    catch (e) { showError(new Error("JSON 格式错误")); return; }
    call("config.providers.upsert", { payload: providers })
      .then(function () { setStatus("配置已保存", true); })
      .catch(showError);
  }

  function openFiles() {
    openPanel("Workspace 文件", "files");
  }

  function readFile() {
    call("fs.read", { path: $("file-path-input").value })
      .then(function (result) { $("file-content").value = (result && result.content) || ""; })
      .catch(showError);
  }

  function importFile(event) {
    var file = event.target.files[0];
    if (!file) return;
    var reader = new FileReader();
    reader.onload = function () {
      var data = String(reader.result).split(",")[1] || "";
      transport.importFile(file.name, data)
        .then(function () { setStatus("已导入 " + file.name, true); })
        .catch(showError);
    };
    reader.readAsDataURL(file);
  }

  $("menu-btn").onclick = function () { $("sidebar").classList.toggle("open"); };
  $("new-session-btn").onclick = newSession;
  $("sidebar-close-btn").onclick = function () { $("sidebar").classList.remove("open"); };
  $("send-btn").onclick = send;
  $("input-textarea").onkeydown = function (event) {
    if (event.key === "Enter" && !event.shiftKey) { event.preventDefault(); send(); }
  };
  $("file-btn").onclick = openFiles;
  $("file-read-btn").onclick = readFile;
  $("file-import-input").onchange = importFile;
  $("settings-btn").onclick = openSettings;
  $("save-config-btn").onclick = saveConfig;
  $("serving-enabled").onchange = toggleServing;
  $("panel-close-btn").onclick = closePanel;
  $("panel-overlay").onclick = function (event) {
    if (event.target === $("panel-overlay")) closePanel();
  };
  $("perm-allow-btn").onclick = function () { answerPermission(true); };
  $("perm-deny-btn").onclick = function () { answerPermission(false); };

  renderMessages();
  if (window.__AGENT_CONFIG__ && window.__AGENT_CONFIG__.baseUrl && window.__AGENT_CONFIG__.token) {
    config = {
      mode: "http",
      baseUrl: window.__AGENT_CONFIG__.baseUrl,
      token: window.__AGENT_CONFIG__.token,
    };
    transport = createHttpTransport(config.baseUrl, config.token);
    $("serving-row").classList.add("hidden");
  } else if (window.Agent) {
    transport = createBridgeTransport();
  } else {
    setStatus("运行时不可用", false);
    return;
  }

  call("session.list")
    .then(function () { setStatus("就绪", true); })
    .catch(function () { setStatus("等待服务…", false); });
  loadSessions();
})();
