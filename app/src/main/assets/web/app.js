(function () {
  "use strict";

  var state = {
    tab: "chat",
    page: null,
    sidebarOpen: false,
    composerMode: "normal",
    sessionId: null,
    sessionTitle: "Mobile Agent",
    messages: [],
    busy: false,
    stopped: false,
    pendingPerm: null,
    currentItem: null,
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
    mermaidSource: "",
    mermaidViewerSource: false,
    diagramKind: "mermaid",
    mermaidRotation: 0,
    mermaidScale: 1,
    mermaidPanX: 0,
    mermaidPanY: 0
  };
  var pending = {};
  var config = { mode: "local", baseUrl: "", token: "" };
  var transport;
  var themeSetting = "system";
  var $ = function (id) { return document.getElementById(id); };

  function makeId() { return Math.random().toString(36).slice(2); }

  function deltaText(value) {
    return typeof value === "string" ? value : "";
  }

  function setStatus(text, ok) {
    var node = $("status-row");
    node.textContent = text;
    node.style.color = ok ? "var(--ok)" : "var(--muted)";
  }

  function placeholder(text) {
    setStatus(text, true);
  }

  function applyTheme(setting) {
    themeSetting = setting;
    var dark = setting === "dark" ||
      (setting === "system" && window.matchMedia &&
        window.matchMedia("(prefers-color-scheme: dark)").matches);
    document.documentElement.setAttribute("data-theme", dark ? "dark" : "light");
    try { localStorage.setItem("theme", setting); } catch (e) {}
  }

  function resetSessionToggles() {
    state.deepThink = false;
    state.search = false;
    ["deep-think-toggle", "smart-search-toggle"].forEach(function (id) {
      var node = $(id);
      node.classList.remove("active");
      node.setAttribute("aria-pressed", "false");
    });
  }

  function formatTime(ms) {
    var date = new Date(Number(ms) || 0);
    if (isNaN(date.getTime())) return "";
    return date.toLocaleString("zh-CN", {
      month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", hour12: false,
    });
  }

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

  window.__agentEmit = function (id, event) {
    var entry = pending[id];
    if (!entry) return;
    if (event.type === "result" || event.type === "error") delete pending[id];
    entry(event);
  };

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

  /* ---------- 导航 ---------- */

  function hideAllPages() {
    var pages = document.querySelectorAll(".tab-page, .down-page");
    for (var i = 0; i < pages.length; i++) pages[i].classList.add("hidden");
  }

  function showTab(name) {
    state.tab = name;
    state.page = null;
    hideAllPages();
    var tab = $(name + "-tab");
    if (tab) tab.classList.remove("hidden");
    $("bottom-nav").classList.remove("hidden");
    var items = document.querySelectorAll(".nav-item");
    for (var i = 0; i < items.length; i++) {
      items[i].classList.toggle("active", items[i].dataset.tab === name);
    }
    toggleSidebar(false);
    closeOverlay();
    if (name === "chat") loadSessions();
    if (name === "cloud") loadCloudPath(state.cloudPath);
  }

  function openPage(name) {
    state.page = name;
    hideAllPages();
    var page = $(name + "-page");
    if (page) page.classList.remove("hidden");
    $("bottom-nav").classList.add("hidden");
    closeOverlay();
  }

  function closePage() {
    state.page = null;
    showTab(state.tab);
  }

  function toggleSidebar(open) {
    state.sidebarOpen = open;
    $("app-shell").classList.toggle("sidebar-open", open);
    $("sidebar-scrim").classList.toggle("hidden", !open);
    $("edge-toggle-btn").classList.toggle("hidden", !open);
  }

  /* ---------- 弹层 ---------- */

  var PANELS = ["attachment-menu", "more-menu", "settings-panel", "files-panel"];

  function openPanel(id) {
    $("overlay").classList.remove("hidden");
    PANELS.forEach(function (name) { $(name).classList.add("hidden"); });
    $(id).classList.remove("hidden");
  }

  function closeOverlay() {
    $("overlay").classList.add("hidden");
    PANELS.forEach(function (name) { $(name).classList.add("hidden"); });
  }

  /* ---------- 消息渲染 ---------- */

  var markdownReady = typeof window.marked !== "undefined" && typeof window.DOMPurify !== "undefined";
  var mermaidReady = typeof window.mermaid !== "undefined";
  if (mermaidReady) {
    try {
      var mermaidTheme = document.documentElement.getAttribute("data-theme") === "dark" ? "dark" : "default";
      window.mermaid.initialize({ startOnLoad: false, theme: mermaidTheme, securityLevel: "strict" });
    } catch (e) { mermaidReady = false; }
  }

  function renderMarkdown(el, raw) {
    if (!markdownReady) { el.textContent = raw; return; }
    try {
      var html = window.marked.parse(raw || "", { gfm: true, breaks: true });
      var clean = window.DOMPurify.sanitize(html, {
        USE_PROFILES: { html: true },
        FORBID_ATTR: ["style"],
      });
      el.className = "message-bubble md-body";
      el.innerHTML = clean;
      var links = el.querySelectorAll("a[href]");
      for (var i = 0; i < links.length; i++) {
        links[i].target = "_blank";
        links[i].rel = "noopener noreferrer";
      }
    } catch (e) {
      el.className = "message-bubble";
      el.textContent = raw;
    }
  }

  function paintMermaid(view, source) {
    if (!mermaidReady) { paintMermaidSource(view, source); return; }
    view.textContent = "图表渲染中…";
    window.mermaid.render("mermaid-" + makeId(), source).then(function (result) {
      view.innerHTML = result.svg;
    }).catch(function () {
      paintMermaidSource(view, source);
    });
  }

  function paintSvg(view, source) {
    if (!markdownReady) { view.textContent = source; return; }
    try {
      var clean = window.DOMPurify.sanitize(source, {
        USE_PROFILES: { html: true, svg: true, svgFilters: true },
        ADD_TAGS: ["animate", "animateTransform", "animateMotion", "set"],
        FORBID_TAGS: ["script", "foreignObject"],
      });
      view.innerHTML = clean;
      var svg = view.querySelector("svg");
      if (!svg) { view.textContent = source; return; }
      var animations = svg.querySelectorAll("animate, animateTransform, animateMotion, set");
      for (var i = 0; i < animations.length; i++) {
        var name = (animations[i].getAttribute("attributeName") || "").toLowerCase();
        if (name.indexOf("href") >= 0 || name.indexOf("on") === 0) {
          animations[i].parentNode.removeChild(animations[i]);
        }
      }
      svg.style.display = "block";
      svg.style.maxWidth = "100%";
      svg.style.height = "auto";
      if (!svg.getAttribute("width")) svg.setAttribute("width", "100%");
      scheduleSvgRestart(view);
    } catch (e) {
      view.textContent = source;
    }
  }

  function restartSvgAnimations(view) {
    var svg = view.querySelector("svg");
    if (!svg) return;
    try {
      if (typeof svg.unpauseAnimations === "function") svg.unpauseAnimations();
      if (typeof svg.setCurrentTime === "function") svg.setCurrentTime(0);
      var anims = svg.querySelectorAll("animate, animateTransform, animateMotion, set");
      for (var i = 0; i < anims.length; i++) {
        var anim = anims[i];
        if (anim.getAttribute("begin") === "indefinite" && typeof anim.beginElement === "function") {
          anim.beginElement();
        }
      }
    } catch (e) {}
  }

  function scheduleSvgRestart(view) {
    window.setTimeout(function () { restartSvgAnimations(view); }, 80);
  }

  function paintDiagram(view, source, kind) {
    if (kind === "svg") paintSvg(view, source);
    else paintMermaid(view, source);
  }

  function paintMermaidSource(view, source) {
    view.innerHTML = "";
    var pre = document.createElement("pre");
    pre.textContent = source;
    view.appendChild(pre);
  }

  function renderMermaid(el) {
    if (state.busy) return;
    var blocks = el.querySelectorAll("pre > code.language-mermaid, pre > code.language-svg");
    for (var i = 0; i < blocks.length; i++) {
      (function (code) {
        var kind = code.classList.contains("language-svg") ? "svg" : "mermaid";
        var source = code.textContent;
        var pre = code.parentNode;
        var holder = document.createElement("div");
        holder.className = "md-mermaid";
        var bar = document.createElement("div");
        bar.className = "md-mermaid-bar";
        var view = document.createElement("div");
        view.className = "md-mermaid-view";
        var showingSource = false;

        var toggle = document.createElement("button");
        toggle.title = "切换源码/图表";
        toggle.innerHTML = '<svg class="icon small"><use href="#i-code"/></svg>';
        var copy = document.createElement("button");
        copy.title = "复制 mermaid 源码";
        copy.innerHTML = '<svg class="icon small"><use href="#i-copy"/></svg>';
        var expand = document.createElement("button");
        expand.title = "放大查看";
        expand.innerHTML = '<svg class="icon small"><use href="#i-expand"/></svg>';
        bar.appendChild(toggle);
        bar.appendChild(copy);
        bar.appendChild(expand);
        if (kind === "svg") {
          var replay = document.createElement("button");
          replay.title = "重播动画";
          replay.innerHTML = '<svg class="icon small"><use href="#i-rotate"/></svg>';
          replay.onclick = function () { restartSvgAnimations(view); };
          bar.appendChild(replay);
        }
        holder.appendChild(bar);
        holder.appendChild(view);
        pre.parentNode.replaceChild(holder, pre);

        toggle.onclick = function () {
          showingSource = !showingSource;
          if (showingSource) paintMermaidSource(view, source);
          else paintDiagram(view, source, kind);
        };
        copy.onclick = function () { copyText(source); };
        expand.onclick = function () { openMermaidViewer(source, kind); };
        paintDiagram(view, source, kind);
      })(blocks[i]);
    }
  }

  function applyMermaidTransform() {
    $("mermaid-viewer-content").style.transform =
      "translate(" + state.mermaidPanX + "px," + state.mermaidPanY + "px) " +
      "rotate(" + state.mermaidRotation + "deg) " +
      "scale(" + state.mermaidScale + ")";
  }

  function rotateMermaidViewer() {
    state.mermaidRotation = (state.mermaidRotation + 90) % 360;
    applyMermaidTransform();
  }

  function openMermaidViewer(source, kind) {
    state.mermaidSource = source;
    state.diagramKind = kind || "mermaid";
    state.mermaidViewerSource = false;
    state.mermaidRotation = 0;
    state.mermaidScale = 1;
    state.mermaidPanX = 0;
    state.mermaidPanY = 0;
    $("mermaid-viewer").classList.remove("hidden");
    paintDiagram($("mermaid-viewer-content"), source, state.diagramKind);
    if (state.diagramKind === "svg") scheduleSvgRestart($("mermaid-viewer-content"));
    applyMermaidTransform();
  }

  function toggleMermaidViewerSource() {
    state.mermaidViewerSource = !state.mermaidViewerSource;
    var content = $("mermaid-viewer-content");
    if (state.mermaidViewerSource) paintMermaidSource(content, state.mermaidSource);
    else {
      paintDiagram(content, state.mermaidSource, state.diagramKind);
      if (state.diagramKind === "svg") scheduleSvgRestart(content);
    }
    applyMermaidTransform();
  }

  function closeMermaidViewer() {
    $("mermaid-viewer").classList.add("hidden");
  }

  var mermaidTouch = { mode: "", dist: 0, scale: 1, x: 0, y: 0, panX: 0, panY: 0 };

  function touchDistance(touches) {
    var dx = touches[0].clientX - touches[1].clientX;
    var dy = touches[0].clientY - touches[1].clientY;
    return Math.sqrt(dx * dx + dy * dy);
  }

  function bindMermaidTouch() {
    var body = $("mermaid-viewer-body");
    body.addEventListener("touchstart", function (e) {
      if (e.touches.length === 2) {
        mermaidTouch.mode = "pinch";
        mermaidTouch.dist = touchDistance(e.touches);
        mermaidTouch.scale = state.mermaidScale;
      } else if (e.touches.length === 1 && state.mermaidScale > 1) {
        mermaidTouch.mode = "pan";
        mermaidTouch.x = e.touches[0].clientX;
        mermaidTouch.y = e.touches[0].clientY;
        mermaidTouch.panX = state.mermaidPanX;
        mermaidTouch.panY = state.mermaidPanY;
      } else {
        mermaidTouch.mode = "";
      }
      if (mermaidTouch.mode) e.preventDefault();
    }, { passive: false });

    body.addEventListener("touchmove", function (e) {
      if (mermaidTouch.mode === "pinch" && e.touches.length === 2) {
        var dist = touchDistance(e.touches);
        if (mermaidTouch.dist > 0) {
          state.mermaidScale = Math.max(0.5, Math.min(5, mermaidTouch.scale * dist / mermaidTouch.dist));
          applyMermaidTransform();
        }
        e.preventDefault();
      } else if (mermaidTouch.mode === "pan" && e.touches.length === 1) {
        state.mermaidPanX = mermaidTouch.panX + e.touches[0].clientX - mermaidTouch.x;
        state.mermaidPanY = mermaidTouch.panY + e.touches[0].clientY - mermaidTouch.y;
        applyMermaidTransform();
        e.preventDefault();
      }
    }, { passive: false });

    body.addEventListener("touchend", function (e) {
      if (e.touches.length < 2 && mermaidTouch.mode === "pinch") {
        mermaidTouch.mode = "";
        if (state.mermaidScale <= 1.01) {
          state.mermaidScale = 1;
          state.mermaidPanX = 0;
          state.mermaidPanY = 0;
          applyMermaidTransform();
        }
      }
      if (e.touches.length === 0) mermaidTouch.mode = "";
    });
  }

  function actionRow(message) {
    var row = document.createElement("div");
    row.className = "assistant-actions";
    var actions = [
      ["copy", "复制", function () { copyText(message.content || ""); }],
      ["speaker", "语音播放", function () { speakText(message.content || ""); }],
      ["like", "点赞", function () { placeholder("已记录反馈"); }],
      ["dislike", "点踩", function () { placeholder("已记录反馈"); }],
      ["share", "分享", function () { placeholder("分享未开放"); }],
      ["token", "查看本轮 token 额度消耗", function () { placeholder("本轮 token 消耗统计未开放"); }],
      ["regenerate", "重新生成", function () { regenerate(); }],
    ];
    actions.forEach(function (item) {
      var button = document.createElement("button");
      button.title = item[1];
      if (item[0] === "regenerate") button.classList.add("action-right");
      button.innerHTML = '<svg class="icon small"><use href="#i-' + item[0] + '"/></svg>';
      button.onclick = item[2];
      row.appendChild(button);
    });
    return row;
  }

  function renderMessages() {
    var box = $("message-list");
    var welcome = $("welcome-state");
    if (welcome) welcome.classList.toggle("hidden", state.messages.length > 0);
    box.querySelectorAll(".message").forEach(function (node) { node.remove(); });
    state.messages.forEach(function (m) {
      var row = document.createElement("div");
      row.className = "message " + (m.role === "user" ? "user" : "assistant");
      if (m.role === "assistant" && m.thought && m.thought !== "null") {
        var details = document.createElement("details");
        details.className = "reasoning-block";
        details.open = !!m.thoughtExpanded;
        var summary = document.createElement("summary");
        summary.innerHTML = '<svg class="icon small reasoning-chevron"><use href="#i-chevron"/></svg><span>深度思考</span>';
        summary.onclick = function () { m.thoughtExpanded = details.open; };
        var content = document.createElement("div");
        content.className = "reasoning-content";
        content.textContent = m.thought;
        details.appendChild(summary);
        details.appendChild(content);
        row.appendChild(details);
      }
      var bubble = document.createElement("div");
      bubble.className = "message-bubble";
      if (m.role === "assistant") {
        renderMarkdown(bubble, m.content || "");
        renderMermaid(bubble);
      } else {
        bubble.textContent = m.content || "";
      }
      row.appendChild(bubble);
      if (m.role === "assistant") row.appendChild(actionRow(m));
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

  function copyText(text) {
    try {
      if (navigator.clipboard && navigator.clipboard.writeText) {
        navigator.clipboard.writeText(text);
      } else {
        var area = document.createElement("textarea");
        area.value = text;
        document.body.appendChild(area);
        area.select();
        document.execCommand("copy");
        document.body.removeChild(area);
      }
      placeholder("已复制");
    } catch (e) { placeholder("复制失败"); }
  }

  function speakText(text) {
    try {
      if (!window.speechSynthesis) { placeholder("语音朗读不可用"); return; }
      window.speechSynthesis.cancel();
      window.speechSynthesis.speak(new SpeechSynthesisUtterance(text));
    } catch (e) { placeholder("语音朗读不可用"); }
  }

  /* ---------- 会话 ---------- */

  function renderConversationList(containerId, items) {
    var list = $(containerId);
    list.textContent = "";
    items.forEach(function (s) {
      var button = document.createElement("button");
      button.className = "conversation-item";
      button.dataset.id = String(s.sessionId);
      button.dataset.steps = JSON.stringify(s.stepIds || []);
      button.dataset.title = s.title || "未命名会话";
      var name = document.createElement("span");
      name.className = "conversation-title";
      name.textContent = s.title || "未命名会话";
      var updated = document.createElement("span");
      updated.className = "conversation-time";
      updated.textContent = formatTime(s.updatedAt);
      button.appendChild(name);
      button.appendChild(updated);
      button.onclick = function () {
        openSession(Number(button.dataset.id), JSON.parse(button.dataset.steps || "[]"), button.dataset.title);
      };
      list.appendChild(button);
    });
  }

  function loadSessions() {
    return call("session.list").then(function (result) {
      var items = (result && result.sessions) || [];
      renderConversationList("sidebar-conversation-list", items);
      renderConversationList("main-conversation-list", items);
    }).catch(showError);
  }

  function openSession(id, stepIds, title) {
    resetSessionToggles();
    state.sessionId = id;
    state.sessionTitle = title || "Mobile Agent";
    $("chat-title").textContent = state.sessionTitle;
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
      flushRender();
      toggleSidebar(false);
      openPage("chat");
    }).catch(showError);
  }

  function newSession() {
    resetSessionToggles();
    state.sessionId = null;
    state.sessionTitle = "Mobile Agent";
    state.messages = [];
    $("chat-title").textContent = "Mobile Agent";
    renderMessages();
    toggleSidebar(false);
    openPage("chat");
    $("input-textarea").value = "";
    setComposerMode("normal");
    autoResizeInput();
    $("input-textarea").focus();
  }

  function regenerate() {
    var lastUser = null;
    for (var i = state.messages.length - 1; i >= 0; i--) {
      if (state.messages[i].role === "user") { lastUser = state.messages[i]; break; }
    }
    if (!lastUser) return;
    $("input-textarea").value = lastUser.content;
    updateComposerFromInput();
    send();
  }

  /* ---------- 输入区三态 ---------- */

  function setComposerMode(mode) {
    state.composerMode = mode;
    $("composer").className = "mode-" + mode;
  }

  function autoResizeInput() {
    var area = $("input-textarea");
    area.style.height = "auto";
    area.style.height = Math.max(44, Math.min(area.scrollHeight, 120)) + "px";
  }

  function updateComposerFromInput() {
    var hasText = $("input-textarea").value.trim().length > 0;
    var mode = hasText ? "content" : "normal";
    if (state.composerMode !== mode) setComposerMode(mode);
    autoResizeInput();
  }

  function enterVoiceMode() {
    setComposerMode("voice");
    $("hold-to-talk-btn").focus();
  }

  function exitVoiceMode(text) {
    $("input-textarea").value = text || "";
    updateComposerFromInput();
  }

  function startVoiceInput() {
    var SpeechRecognition = window.SpeechRecognition || window.webkitSpeechRecognition;
    if (!SpeechRecognition) { placeholder("当前环境不支持语音输入"); exitVoiceMode(""); return; }
    try {
      var recognition = new SpeechRecognition();
      recognition.lang = "zh-CN";
      recognition.interimResults = false;
      recognition.onresult = function (event) {
        exitVoiceMode(event.results[0][0].transcript);
      };
      recognition.onerror = function () { exitVoiceMode(""); };
      recognition.onend = function () {
        if (state.composerMode === "voice") exitVoiceMode("");
      };
      recognition.start();
    } catch (e) { placeholder("语音输入启动失败"); exitVoiceMode(""); }
  }

  function renderAttachmentTags() {
    var box = $("attachment-tags");
    box.textContent = "";
  }

  function send() {
    if (state.busy) return;
    var text = $("input-textarea").value.trim();
    if (!text) return;
    state.busy = true;
    state.stopped = false;
    $("send-btn").disabled = true;
    $("stop-btn").classList.remove("hidden");
    $("input-textarea").value = "";
    setComposerMode("normal");
    autoResizeInput();
    renderAttachmentTags();

    state.messages.push({ role: "user", content: text });
    var assistant = { role: "assistant", content: "", thought: "" };
    state.messages.push(assistant);
    renderMessages();

    var params = { messages: [{ role: "user", content: text }] };
    if (state.sessionId) params.sessionId = state.sessionId;
    if (state.model) params.model = state.model;
    if (!state.deepThink) params.effort = "none";
    if (state.search) params.search = true;

    call("chat.send", params, function (event) {
      if (state.stopped) return;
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
      state.stopped = false;
      $("send-btn").disabled = false;
      $("stop-btn").classList.add("hidden");
      renderMessages();
    });
  }

  function stop() {
    if (!state.busy) return;
    state.stopped = true;
    $("stop-btn").classList.add("hidden");
    flushRender();
  }

  /* ---------- 设置 ---------- */

  function openSettingsPage() {
    toggleSidebar(false);
    openPage("settings");
  }

  function openSettingsItem(name) {
    state.currentItem = name;
    $("settings-item-title").textContent = name;
    var body = $("settings-item-body");
    body.textContent = "";
    var note = document.createElement("p");
    note.className = "placeholder-note";
    if (name === "provider") {
      var button = document.createElement("button");
      button.className = "primary";
      button.textContent = "编辑 Provider 配置";
      button.onclick = function () { openPanel("settings-panel"); loadProviders(); };
      body.appendChild(button);
      note.textContent = "配置本地模型服务的 providers.json";
    } else if (name === "serving") {
      var servingButton = document.createElement("button");
      servingButton.className = "primary";
      servingButton.textContent = "管理对外服务";
      servingButton.onclick = function () { openPanel("settings-panel"); loadServing(); };
      body.appendChild(servingButton);
      note.textContent = "开启后可通过 HTTP/SSE 对外提供运行时";
    } else if (name === "roadmap") {
      var callEntry = document.createElement("button");
      callEntry.className = "primary";
      callEntry.textContent = "语音通话（开发中）";
      callEntry.onclick = function () { openPage("call"); };
      body.appendChild(callEntry);
      note.textContent = "开发路线图：语音/视频通话、智能体与创作能力规划中；通话入口暂置于此。";
    } else if (name === "背景") {
      var options = [["system", "跟随系统"], ["light", "浅色模式"], ["dark", "深色模式"]];
      options.forEach(function (option) {
        var optionButton = document.createElement("button");
        optionButton.className = "theme-option" + (themeSetting === option[0] ? " active" : "");
        optionButton.innerHTML = '<span></span><svg class="icon small theme-check"><use href="#i-check"/></svg>';
        optionButton.firstChild.textContent = option[1];
        optionButton.onclick = function () {
          applyTheme(option[0]);
          var opts = body.querySelectorAll(".theme-option");
          for (var i = 0; i < opts.length; i++) opts[i].classList.remove("active");
          optionButton.classList.add("active");
        };
        body.appendChild(optionButton);
      });
      note.textContent = "选择应用的显示背景";
    } else {
      note.textContent = name + "（该项设置内容）";
    }
    body.appendChild(note);
    $("danger-menu").classList.add("hidden");
    openPage("settings-item");
  }

  function backFromSettingsItem() {
    $("settings-item-page").classList.add("hidden");
    $("settings-page").classList.remove("hidden");
    state.page = "settings";
    $("danger-menu").classList.add("hidden");
  }

  function loadProviders() {
    call("config.providers.get").then(function (result) {
      $("providers-input").value = JSON.stringify((result && result.providers) || [], null, 2);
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

  function formatSize(bytes) {
    var n = Number(bytes) || 0;
    if (n < 1024) return n + " B";
    if (n < 1024 * 1024) return Math.round(n / 1024) + " KB";
    return (n / (1024 * 1024)).toFixed(1) + " MB";
  }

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
        note.textContent = "此目录为空";
        list.appendChild(note);
      }
      entries.forEach(function (entry) {
        var child = state.cloudPath ? state.cloudPath + "/" + entry.name : entry.name;
        var button = document.createElement("button");
        button.className = "cloud-file-item";
        var name = document.createElement("span");
        name.className = "cloud-file-name";
        name.textContent = entry.name + (entry.isDirectory ? "/" : "");
        var size = document.createElement("span");
        size.className = "cloud-file-size";
        size.textContent = entry.isDirectory ? "" : formatSize(entry.size);
        button.appendChild(name);
        button.appendChild(size);
        button.onclick = function () {
          if (entry.isDirectory) loadCloudPath(child);
          else call("app.storage", { op: "read", path: child }).then(function (res) {
            $("cloud-content-name").textContent = entry.name;
            $("cloud-content").textContent = ((res && res.content) || "") + (res && res.truncated ? "\n…（内容已截断）" : "");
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
        ? "已绑定：" + ((result && result.rootName) || "")
        : "未绑定，请选择专用目录";
      $("dedicated-browser").classList.toggle("hidden", !authorized);
      $("dedicated-reset-btn").classList.toggle("hidden", !authorized);
      $("dedicated-pick-btn").textContent = authorized ? "重新选择" : "选择目录";
      if (authorized) loadDirPath("dedicated", state.dedicatedPath);
    }).catch(showError);
  }

  function pickStorageDir() {
    var id = makeId();
    pending[id] = function (event) {
      if (event.type === "result") {
        var result = event.result || {};
        if (result.ok) { setStatus("专用目录已绑定", true); refreshDedicated(); }
        else setStatus("未选择目录", true);
      } else if (event.type === "error") showError(new Error(event.error || "绑定失败"));
    };
    window.Agent.pickStorageDir(id);
  }

  function resetDedicated() {
    call("storage.access", { op: "dedicated.reset" })
      .then(function () { state.dedicatedPath = ""; setStatus("已解除绑定", true); refreshDedicated(); })
      .catch(showError);
  }

  function loadDirPath(scope, path) {
    var isDevice = scope === "device";
    if (isDevice && !ensureDeviceAuth()) return;
    var prefix = isDevice ? "device" : "dedicated";
    var current = path || "";
    $(prefix + "-path-label").textContent = "/" + current;
    $(prefix + "-content-wrap").classList.add("hidden");
    return call("storage.access", { op: "list", scope: scope, path: current }).then(function (result) {
      var list = $(prefix + "-file-list");
      list.textContent = "";
      var entries = (result && result.entries) || [];
      if (!entries.length) {
        var note = document.createElement("p");
        note.className = "placeholder-note";
        note.textContent = "此目录为空";
        list.appendChild(note);
      }
      entries.forEach(function (entry) {
        var child = current ? current + "/" + entry.name : entry.name;
        var button = document.createElement("button");
        button.className = "dir-file-item";
        var name = document.createElement("span");
        name.className = "dir-file-name";
        name.textContent = entry.name + (entry.isDirectory ? "/" : "");
        button.appendChild(name);
        if (!entry.isDirectory) {
          var importBtn = document.createElement("button");
          importBtn.className = "dir-import-btn";
          importBtn.textContent = "导入";
          importBtn.onclick = function (event) {
            event.stopPropagation();
            call("storage.access", { op: "import", scope: scope, path: child })
              .then(function () {
                setStatus("已导入 " + entry.name, true);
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
            call("storage.access", { op: "read", scope: scope, path: child }).then(function (res) {
              $(prefix + "-content-name").textContent = entry.name;
              $(prefix + "-content").textContent = ((res && res.content) || "") + (res && res.truncated ? "\n…（内容已截断）" : "");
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
      $("device-status").textContent = "设备目录（" + entries.length + "）";
      renderDeviceEntries(entries, activeId);
      if (state.deviceAuthorized && activeId) {
        var active = null;
        for (var i = 0; i < entries.length; i++) if (entries[i].id === activeId) active = entries[i];
        if (active) {
          $("device-browser").classList.remove("hidden");
          if (!state.devicePath) loadDirPath("device", "");
        }
      } else {
        $("device-browser").classList.add("hidden");
      }
      $("device-picker").classList.add("hidden");
    }).catch(showError);
  }

  function renderDeviceEntries(entries, activeId) {
    var list = $("device-dir-list");
    list.textContent = "";
    if (!entries.length) {
      var note = document.createElement("p");
      note.className = "placeholder-note";
      note.textContent = "暂无设备目录，点「添加目录」新增";
      list.appendChild(note);
      return;
    }
    entries.forEach(function (entry) {
      var item = document.createElement("button");
      item.className = "dir-entry-item" + (entry.id === activeId ? " active" : "");
      var meta = document.createElement("span");
      meta.className = "dir-entry-meta";
      var name = document.createElement("span");
      name.className = "dir-entry-name";
      name.textContent = (entry.name || entry.path) + (entry.id === activeId ? " · 当前" : "");
      var path = document.createElement("span");
      path.className = "dir-entry-path";
      path.textContent = entry.path;
      meta.appendChild(name);
      meta.appendChild(path);
      item.appendChild(meta);
      var remove = document.createElement("button");
      remove.className = "dir-entry-remove";
      remove.textContent = "移除";
      remove.onclick = function (event) {
        event.stopPropagation();
        call("storage.access", { op: "managed.remove", id: entry.id })
          .then(function () { state.devicePath = ""; setStatus("已移除目录", true); refreshDevice(); })
          .catch(showError);
      };
      item.appendChild(remove);
      item.onclick = function () {
        call("storage.access", { op: "managed.activate", id: entry.id })
          .then(function () { state.devicePath = ""; refreshDevice(); })
          .catch(showError);
      };
      list.appendChild(item);
    });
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
      } else if (event.type === "error") showError(new Error(event.error || "打开设置失败"));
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
        note.textContent = "此目录无子目录，可直接选为设备目录";
        list.appendChild(note);
      }
      entries.forEach(function (entry) {
        var button = document.createElement("button");
        button.className = "dir-file-item";
        var name = document.createElement("span");
        name.className = "dir-file-name";
        name.textContent = entry.name + "/";
        button.appendChild(name);
        button.onclick = function () { loadDevicePicker(entry.path); };
        list.appendChild(button);
      });
    }).catch(showError);
  }

  function selectDevicePicker() {
    var current = state.devicePickerPath || state.devicePickerRoot || "/sdcard";
    call("storage.access", { op: "managed.add", path: current })
      .then(function () { $("device-picker").classList.add("hidden"); state.devicePath = ""; setStatus("已添加设备目录", true); refreshDevice(); })
      .catch(showError);
  }

  function switchCloudSub(sub) {
    state.cloudSub = sub;
    ["storage", "dedicated", "device", "ssh", "adb"].forEach(function (name) {
      $("cloud-" + name).classList.toggle("hidden", name !== sub);
    });
    var tabs = document.querySelectorAll(".cloud-subtab");
    for (var i = 0; i < tabs.length; i++) {
      tabs[i].classList.toggle("active", tabs[i].dataset.sub === sub);
    }
    if (sub === "storage") loadCloudPath(state.cloudPath);
    if (sub === "dedicated") refreshDedicated();
    if (sub === "device") refreshDevice();
  }

  function readFile() {
    call("fs.read", { path: $("file-path-input").value })
      .then(function (result) { $("file-content").value = (result && result.content) || ""; })
      .catch(showError);
  }

  function importFileFromInput(event) {
    var file = event.target.files[0];
    if (!file) return;
    var reader = new FileReader();
    reader.onload = function () {
      var data = String(reader.result).split(",")[1] || "";
      transport.importFile(file.name, data)
        .then(function () {
          setStatus("已导入 " + file.name, true);
          if (state.tab === "cloud" && state.cloudSub === "storage") loadCloudPath(state.cloudPath);
        })
        .catch(showError);
    };
    reader.readAsDataURL(file);
  }

  function handleAttachment(kind) {
    closeOverlay();
    if (kind === "file" || kind === "image") {
      $("file-import-input").click();
    } else if (kind === "voice") {
      enterVoiceMode();
    } else if (kind === "camera") {
      placeholder("拍照入口未开放");
    } else {
      placeholder("视频输入未开放");
    }
  }

  /* ---------- 事件绑定 ---------- */

  function each(selector, handler) {
    var nodes = document.querySelectorAll(selector);
    for (var i = 0; i < nodes.length; i++) {
      nodes[i].onclick = function () { handler(this); };
    }
  }

  function bindEvents() {
    each(".fold-btn", function () { toggleSidebar(true); });
    $("edge-toggle-btn").onclick = function () { toggleSidebar(false); };
    $("sidebar-scrim").onclick = function () { toggleSidebar(false); };
    $("sidebar-settings-btn").onclick = openSettingsPage;
    $("profile-settings-btn").onclick = openSettingsPage;
    each(".nav-item", function (node) { showTab(node.dataset.tab); });

    $("home-btn").onclick = function () { showTab("chat"); };
    each(".new-chat-btn", function () { newSession(); });
    $("temp-chat-btn").onclick = function () { newSession(); placeholder("临时对话"); };
    each(".search-btn", function () { placeholder("搜索未开放"); });
    $("scan-btn").onclick = function () { placeholder("扫一扫未开放"); };
    $("footer-scan-btn").onclick = function () { placeholder("扫一扫未开放"); };
    $("notification-btn").onclick = function () { placeholder("通知未开放"); };
    each(".profile-menu-item", function () { placeholder("功能未开放"); });
    each(".agent-category", function (node) {
      each(".agent-category", function (n) { n.classList.remove("active"); });
      node.classList.add("active");
    });
    $("create-agent-btn").onclick = function () { openPage("create-agent"); };
    each(".create-entry", function (node) { placeholder(node.textContent + " 未开放"); });
    each(".cloud-subtab", function (node) { switchCloudSub(node.dataset.sub); });
    $("cloud-up-btn").onclick = function () {
      var parts = state.cloudPath.split("/").filter(function (p) { return p; });
      parts.pop();
      loadCloudPath(parts.join("/"));
    };
    $("cloud-content-close").onclick = function () { $("cloud-content-wrap").classList.add("hidden"); };
    $("cloud-import-btn").onclick = function () { $("file-import-input").click(); };
    $("dedicated-pick-btn").onclick = pickStorageDir;
    $("dedicated-reset-btn").onclick = resetDedicated;
    $("dedicated-up-btn").onclick = function () { goUp("dedicated"); };
    $("dedicated-content-close").onclick = function () { $("dedicated-content-wrap").classList.add("hidden"); };
    $("device-add-btn").onclick = openDevicePicker;
    $("device-unlock-btn").onclick = openManageStorage;
    $("device-up-btn").onclick = function () { goUp("device"); };
    $("device-content-close").onclick = function () { $("device-content-wrap").classList.add("hidden"); };
    $("device-picker-up-btn").onclick = function () {
      var parts = state.devicePickerPath.split("/").filter(function (p) { return p; });
      parts.pop();
      loadDevicePicker(parts.join("/"));
    };
    $("device-picker-select-btn").onclick = selectDevicePicker;
    $("device-picker-cancel-btn").onclick = function () { $("device-picker").classList.add("hidden"); };

    $("chat-title").onclick = function (event) {
      event.stopPropagation();
      $("session-menu").classList.toggle("hidden");
    };
    each(".session-menu-item", function (node) {
      $("session-menu").classList.add("hidden");
      placeholder(node.classList.contains("danger") ? "已删除会话（演示）" : node.textContent + "（未开放）");
    });
    document.addEventListener("click", function (event) {
      if (!event.target.closest("#session-menu") && event.target !== $("chat-title")) {
        $("session-menu").classList.add("hidden");
      }
      if (!event.target.closest("#workstation-menu") && event.target !== $("workstation-btn")) {
        $("workstation-menu").classList.add("hidden");
      }
    });
    $("speak-toggle").onclick = function () { placeholder("语音播报已切换"); };
    $("chat-more-btn").onclick = function () { openPanel("more-menu"); };
    function bindToggle(id, key) {
      var node = $(id);
      node.onclick = function () {
        state[key] = !state[key];
        node.classList.toggle("active", state[key]);
        node.setAttribute("aria-pressed", state[key] ? "true" : "false");
      };
    }
    bindToggle("deep-think-toggle", "deepThink");
    bindToggle("smart-search-toggle", "search");
    each(".suggestion-chip", function (node) {
      $("input-textarea").value = node.textContent;
      updateComposerFromInput();
      send();
    });
    $("workstation-btn").onclick = function (event) {
      event.stopPropagation();
      $("workstation-menu").classList.toggle("hidden");
    };
    each(".workstation-option", function (node) {
      each(".workstation-option", function (n) { n.classList.remove("active"); });
      node.classList.add("active");
      $("workstation-menu").classList.add("hidden");
      placeholder("工作站已切换至" + node.textContent);
    });
    $("project-btn").onclick = function () { $("project-sheet").classList.remove("hidden"); };
    $("project-sheet-close").onclick = function () { $("project-sheet").classList.add("hidden"); };
    $("project-sheet").onclick = function (event) {
      if (event.target === $("project-sheet")) $("project-sheet").classList.add("hidden");
    };
    $("create-project-btn").onclick = function () { placeholder("创建新项目未开放"); };

    $("input-textarea").oninput = updateComposerFromInput;
    $("voice-btn").onclick = enterVoiceMode;
    $("keyboard-btn").onclick = function () { exitVoiceMode(""); };
    $("hold-to-talk-btn").onclick = startVoiceInput;
    $("plus-btn").onclick = function () { openPanel("attachment-menu"); };
    each(".attachment-item", function (node) { handleAttachment(node.dataset.kind); });
    $("send-btn").onclick = send;
    $("stop-btn").onclick = stop;

    each(".settings-row", function (node) { openSettingsItem(node.dataset.item); });
    $("back-btn").onclick = backFromSettingsItem;
    $("more-btn").onclick = function () { $("danger-menu").classList.toggle("hidden"); };
    each(".danger-action", function () { placeholder("风险操作未开放"); $("danger-menu").classList.add("hidden"); });

    $("call-back-btn").onclick = closePage;
    $("agent-back-btn").onclick = closePage;
    $("video-toggle").onclick = function () { placeholder("视频通话未开放"); };
    $("mic-toggle").onclick = function () { placeholder("麦克风已切换"); };
    $("end-call-btn").onclick = closePage;

    $("save-config-btn").onclick = saveConfig;
    $("serving-enabled").onchange = toggleServing;
    $("file-read-btn").onclick = readFile;
    $("file-import-input").onchange = importFileFromInput;
    $("overlay").onclick = function (event) {
      if (event.target === $("overlay")) closeOverlay();
    };
    $("perm-allow-btn").onclick = function () { answerPermission(true); };
    $("perm-deny-btn").onclick = function () { answerPermission(false); };
    $("mermaid-back-btn").onclick = closeMermaidViewer;
    $("mermaid-copy-btn").onclick = function () { copyText(state.mermaidSource); };
    $("mermaid-source-btn").onclick = toggleMermaidViewerSource;
    $("mermaid-rotate-btn").onclick = rotateMermaidViewer;
    document.addEventListener("visibilitychange", function () {
      if (!document.hidden && state.tab === "cloud" && state.cloudSub === "device") refreshDevice();
    });
  }

  function init() {
    bindEvents();
    bindMermaidTouch();
    renderMessages();
    renderAttachmentTags();
    autoResizeInput();
    if (window.requestAnimationFrame) {
      window.requestAnimationFrame(function () { autoResizeInput(); });
    }
    if (window.addEventListener) {
      window.addEventListener("load", function () { autoResizeInput(); });
    }
    try { themeSetting = localStorage.getItem("theme") || "system"; }
    catch (e) { themeSetting = "system"; }
    applyTheme(themeSetting);
    if (window.matchMedia) {
      var media = window.matchMedia("(prefers-color-scheme: dark)");
      var onSystemThemeChange = function () {
        if (themeSetting === "system") applyTheme("system");
      };
      if (media.addEventListener) media.addEventListener("change", onSystemThemeChange);
      else if (media.addListener) media.addListener(onSystemThemeChange);
    }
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
  }

  init();
})();
