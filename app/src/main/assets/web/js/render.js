// Message rendering: markdown/diagrams, the turn status line and token usage.
// Part of the H5 app: scripts load in order and share window.App (see index.html).
(function (App) {
  "use strict";
  // From core.js (loaded first).
  var $ = App.$, makeId = App.makeId, placeholder = App.placeholder, state = App.state;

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
    view.textContent = App.t("图表渲染中…");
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
        holder.dataset.ui = "diagram";
        var bar = document.createElement("div");
        bar.className = "md-mermaid-bar";
        var view = document.createElement("div");
        view.className = "md-mermaid-view";
        var showingSource = false;

        var toggle = document.createElement("button");
        toggle.title = App.t("切换源码/图表");
        toggle.dataset.ui = "source";
        toggle.innerHTML = '<svg class="icon small"><use href="#i-code"/></svg>';
        var copy = document.createElement("button");
        copy.title = App.t("复制 mermaid 源码");
        copy.dataset.ui = "copy";
        copy.innerHTML = '<svg class="icon small"><use href="#i-copy"/></svg>';
        var expand = document.createElement("button");
        expand.title = App.t("放大查看");
        expand.dataset.ui = "expand";
        expand.innerHTML = '<svg class="icon small"><use href="#i-expand"/></svg>';
        bar.appendChild(toggle);
        bar.appendChild(copy);
        bar.appendChild(expand);
        if (kind === "svg") {
          var replay = document.createElement("button");
          replay.title = App.t("重播动画");
          replay.dataset.ui = "replay";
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
      ["copy", App.t("复制"), function () { copyText(message.content || ""); }],
      ["speaker", App.t("语音播放"), function () { speakText(message.content || ""); }],
      ["like", App.t("点赞"), function () { placeholder(App.t("已记录反馈")); }],
      ["dislike", App.t("点踩"), function () { placeholder(App.t("已记录反馈")); }],
      ["share", App.t("分享"), function () { placeholder(App.t("分享未开放")); }],
      ["token", App.t("查看本轮 token 用量"), function () { openUsage(message); }],
      ["regenerate", App.t("重新生成"), function () { App.regenerate(); }],
    ];
    actions.forEach(function (item) {
      var button = document.createElement("button");
      button.title = item[1];
      button.dataset.ui = item[0];
      if (item[0] === "regenerate") button.classList.add("action-right");
      button.innerHTML = '<svg class="icon small"><use href="#i-' + item[0] + '"/></svg>';
      button.onclick = item[2];
      row.appendChild(button);
    });
    return row;
  }

  function makeBlock(cls, label, body, defaultOpen, onToggle) {
    var details = document.createElement("details");
    details.className = cls;
    details.dataset.ui = cls.replace(/-block$/, "");
    if (defaultOpen) details.open = true;
    var summary = document.createElement("summary");
    summary.dataset.ui = "expand";
    summary.innerHTML = '<svg class="icon small reasoning-chevron"><use href="#i-chevron"/></svg><span></span>';
    summary.querySelector("span").textContent = label;
    // The browser toggles details.open after click, so read the old value now.
    if (onToggle) summary.onclick = function () { onToggle(!details.open); };
    var content = document.createElement("div");
    content.className = "block-content";
    content.textContent = body || "";
    details.appendChild(summary);
    details.appendChild(content);
    return details;
  }

  function renderMessages() {
    var box = $("message-list");
    var prevScrollTop = box.scrollTop;
    var atBottom = box.scrollHeight - prevScrollTop - box.clientHeight < 48;
    var forceBottom = !!state.scrollToBottom;
    state.scrollToBottom = false;
    var holdScroll = !!state.holdScroll;
    state.holdScroll = false;
    var welcome = $("welcome-state");
    if (welcome) welcome.classList.toggle("hidden", state.messages.length > 0);
    box.querySelectorAll(".message").forEach(function (node) { node.remove(); });
    var lastAssistant = -1;
    for (var li = state.messages.length - 1; li >= 0; li--) {
      if (state.messages[li].role === "assistant") { lastAssistant = li; break; }
    }
    state.messages.forEach(function (m, idx) {
      var row = document.createElement("div");
      row.className = "message " + m.role;
      row.dataset.ui = m.role;
      row.dataset.uiKey = String(idx);

      if (m.role === "route") {
        row.className = "message route agent-route-note";
        row.textContent = m.content || "";
        box.appendChild(row);
        return;
      }
      if (m.role === "system") {
        row.appendChild(makeBlock("system-block", App.t("系统提示"), m.content || "", !!m.blockExpanded,
          function (open) { m.blockExpanded = open; }));
        box.appendChild(row);
        return;
      }
      if (m.role === "tool") {
        row.appendChild(makeBlock("tool-result-block", App.t("工具结果"), m.content || "", m.blockExpanded !== false,
          function (open) { m.blockExpanded = open; }));
        box.appendChild(row);
        return;
      }

      var isAssistant = m.role === "assistant";
      if (isAssistant && m.thought && m.thought !== "null") {
        var details = document.createElement("details");
        details.className = "reasoning-block";
        details.dataset.ui = "reasoning";
        details.open = !!m.thoughtExpanded;
        var thinking = state.busy && idx === lastAssistant && m.thinkMs == null && !state.stopped;
        var summary = document.createElement("summary");
        summary.dataset.ui = "expand";
        summary.innerHTML = (thinking && !details.open
          ? '<svg class="icon small reasoning-spinner"><use href="#i-spinner"/></svg>'
          : '<svg class="icon small reasoning-chevron"><use href="#i-chevron"/></svg>') + '<span></span>';
        var label = summary.lastChild;
        if (thinking) {
          label.textContent = App.t("思考中 · ");
          label.appendChild(liveSeconds(m.thinkStart || state.turnStart));
        } else {
          label.textContent = m.thinkMs != null ? App.t("已思考 ") + formatSeconds(m.thinkMs) : App.t("深度思考");
        }
        // 点击时浏览器尚未切换 open（默认行为在 click 之后），读到的是旧值，
        // 故取反立即写入新状态；流式重绘据此重建，展开得以保持。
        summary.onclick = function () { m.thoughtExpanded = !details.open; };

        var content = document.createElement("div");
        content.className = "reasoning-content";
        content.textContent = m.thought;
        details.appendChild(summary);
        details.appendChild(content);
        var collapse = document.createElement("div");
        collapse.className = "reasoning-collapse";
        var collapseBtn = document.createElement("button");
        collapseBtn.type = "button";
        collapseBtn.className = "reasoning-collapse-btn";
        collapseBtn.dataset.ui = "collapse";
        collapseBtn.setAttribute("aria-label", App.t("收起思考"));
        collapseBtn.innerHTML = '<svg class="icon small"><use href="#i-chevron"/></svg>';
        collapseBtn.onclick = function () {
          details.open = false;
          m.thoughtExpanded = false;
        };
        collapse.appendChild(collapseBtn);
        details.appendChild(collapse);
        row.appendChild(details);
      }
      // An assistant step with no text yet (thinking, calling tools) shows no
      // empty bubble; the turn status line below says what is going on.
      if (!isAssistant || m.content) {
        var bubble = document.createElement("div");
        bubble.className = "message-bubble";
        bubble.dataset.ui = "content";
        if (isAssistant) {
          renderMarkdown(bubble, m.content || "");
          renderMermaid(bubble);
        } else {
          bubble.textContent = m.content || "";
        }
        row.appendChild(bubble);
      }
      // 工具调用排在回答之后：每步结构为 思考 → 回答 → 工具。
      if (isAssistant && m.toolCalls && m.toolCalls.length) {
        m.toolCalls.forEach(function (call) {
          row.appendChild(toolCallBlock(call));
        });
      }
      if (isAssistant && m.stopped) {
        var note = document.createElement("div");
        note.className = "stopped-note";
        note.textContent = App.t("已停止");
        row.appendChild(note);
      }
      if (isAssistant && idx === lastAssistant && !state.busy) row.appendChild(actionRow(m));
      box.appendChild(row);
    });
    if (state.busy && !state.stopped) box.appendChild(turnStatusRow());
    if (!holdScroll && (forceBottom || (state.busy && atBottom))) box.scrollTop = box.scrollHeight;
    else box.scrollTop = prevScrollTop;
    if (App.saveChatSnapshot) App.saveChatSnapshot();
  }

  /* ---------- 回合状态：阶段、计时、停止 ---------- */

  // What the running turn is doing: wait | think | tool | write.
  function setPhase(kind, name) {
    state.phase = { kind: kind, name: name || "" };
  }

  function turnStatusRow() {
    var row = document.createElement("div");
    row.className = "message turn-status";
    row.dataset.ui = "status";
    var phase = state.phase || { kind: "wait" };
    var text = phase.kind === "think" ? App.t("思考中") :
      phase.kind === "tool" ? App.t("调用 ") + phase.name :
      phase.kind === "write" ? App.t("生成中") : App.t("等待回复");
    row.innerHTML = '<svg class="icon small reasoning-spinner"><use href="#i-spinner"/></svg><span></span>';
    var label = row.lastChild;
    label.textContent = text + " · ";
    label.appendChild(liveSeconds(state.turnStart));
    return row;
  }

  // A seconds counter the ticker keeps current without a re-render.
  function liveSeconds(since) {
    var span = document.createElement("span");
    span.className = "live-secs";
    span.dataset.since = String(since || Date.now());
    span.textContent = formatSeconds(Date.now() - Number(span.dataset.since));
    return span;
  }

  function formatSeconds(ms) {
    var s = Math.max(0, Math.round(Number(ms) / 1000));
    return s < 60 ? s + App.t(" 秒") : Math.floor(s / 60) + App.t(" 分 ") + (s % 60) + App.t(" 秒");
  }

  var liveTicker = null;
  function startTicker() {
    if (liveTicker) return;
    liveTicker = setInterval(function () {
      var now = Date.now();
      document.querySelectorAll(".live-secs").forEach(function (node) {
        node.textContent = formatSeconds(now - Number(node.dataset.since));
      });
    }, 1000);
  }
  function stopTicker() {
    if (liveTicker) { clearInterval(liveTicker); liveTicker = null; }
  }

  // While the open chat runs, its send button is the stop button.
  function syncSendButton() {
    var busy = state.busy && !state.stopped && App.onChatPage();
    $("composer").classList.toggle("busy", busy);
    $("send-btn").disabled = state.busy && !busy;
    $("send-btn").querySelector("use").setAttribute("href", busy ? "#i-stop" : "#i-send");
    $("send-btn").setAttribute("aria-label", busy ? App.t("停止生成") : App.t("发送"));
  }

  /* ---------- token 用量 ---------- */

  function sumUsage(list) {
    var total = { input: 0, output: 0, reasoning: 0, cached: 0, thinkMs: 0, calls: 0 };
    list.forEach(function (m) {
      if (m.thinkMs != null) total.thinkMs += Number(m.thinkMs);
      if (!m.usage) return;
      total.calls += 1;
      total.input += Number(m.usage.input) || 0;
      total.output += Number(m.usage.output) || 0;
      total.reasoning += Number(m.usage.reasoning) || 0;
      total.cached += Number(m.usage.cached) || 0;
    });
    return total;
  }

  function usageLine(u) {
    var parts = [App.t("输入 ") + fmtNum(u.input), App.t("输出 ") + fmtNum(u.output)];
    if (u.reasoning) parts.push(App.t("其中推理 ") + fmtNum(u.reasoning));
    if (u.cached) parts.push(App.t("缓存命中 ") + fmtNum(u.cached));
    return parts.join(" · ");
  }

  function fmtNum(n) { return String(Math.round(Number(n) || 0)).replace(/\B(?=(\d{3})+(?!\d))/g, ","); }

  // The turn holding this message: every assistant step since its user message.
  function openUsage(message) {
    var at = state.messages.indexOf(message);
    var from = at;
    while (from > 0 && state.messages[from - 1].role !== "user") from--;
    var steps = state.messages.slice(from, at + 1).filter(function (m) { return m.role === "assistant"; });
    var assistants = state.messages.filter(function (m) { return m.role === "assistant"; });
    var turn = sumUsage(steps);
    var session = sumUsage(assistants);
    var body = $("usage-body");
    body.textContent = "";
    function section(title, lines) {
      var h = document.createElement("div");
      h.className = "usage-title";
      h.textContent = title;
      body.appendChild(h);
      lines.forEach(function (text) {
        var p = document.createElement("div");
        p.className = "usage-line";
        p.textContent = text;
        body.appendChild(p);
      });
    }
    if (!turn.calls) {
      section(App.t("本轮"), [App.t("服务商未提供用量数据") + (turn.thinkMs ? App.t("；思考 ") + formatSeconds(turn.thinkMs) : "")]);
    } else {
      section(App.t("本轮（") + steps.length + App.t(" 次模型调用）"), [
        App.t("合计 ") + fmtNum(turn.input + turn.output) + " tokens",
        usageLine(turn),
      ].concat(turn.thinkMs ? [App.t("思考 ") + formatSeconds(turn.thinkMs)] : []));
      if (steps.length > 1) {
        section(App.t("每一步"), steps.map(function (m, i) {
          return (i + 1) + ". " + (m.usage ? usageLine(m.usage) : App.t("未提供")) +
            (m.thinkMs != null ? App.t(" · 思考 ") + formatSeconds(m.thinkMs) : "");
        }));
      }
    }
    if (session.calls) {
      section(App.t("整个对话"), [App.t("合计 ") + fmtNum(session.input + session.output) + " tokens · " + session.calls + App.t(" 次调用"), usageLine(session)]);
    }
    $("usage-modal").classList.remove("hidden");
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
      placeholder(App.t("已复制"));
    } catch (e) { placeholder(App.t("复制失败")); }
  }

  function speakText(text) {
    try {
      if (!window.speechSynthesis) { placeholder(App.t("语音朗读不可用")); return; }
      window.speechSynthesis.cancel();
      window.speechSynthesis.speak(new SpeechSynthesisUtterance(text));
    } catch (e) { placeholder(App.t("语音朗读不可用")); }
  }

  function routeNote(route) {
    var name = App.t(route.name) || route.agentId;
    if (route.routed === false) return App.t("自动选择：未能判断，交给「") + name + App.t("」") + (route.reason ? " · " + route.reason : "");
    return App.t("自动选择：交给「") + name + App.t("」") + (route.reason ? " · " + route.reason : "");
  }

  function findToolCall(assistant, id) {
    for (var i = 0; i < assistant.toolCalls.length; i++) {
      if (assistant.toolCalls[i].id === id) return assistant.toolCalls[i];
    }
    return null;
  }

  function toolCallBody(call) {
    var args = call.fullInput != null ? call.fullInput : (call.arguments || "{}");
    var result = call.fullResult != null ? call.fullResult : (call.result || "");
    var body = App.t("参数：") + args;
    if (result) body += App.t("\n结果：") + result;
    if (call.payloadLoading) body += "\n" + App.t("加载中…");
    else if (call.payloadError) body += "\n" + App.t("（加载失败，点开重试）");
    return body;
  }

  function toolCallBlock(call) {
    var block = makeBlock("tool-call-block state-" + (call.state || "over"), App.t("调用工具 · ") + (call.name || ""),
      toolCallBody(call), !!call.expanded, function (open) {
        call.expanded = open;
        if (open && App.loadToolCallPayload) App.loadToolCallPayload(call);
      });
    return block;
  }

  App.bindMermaidTouch = bindMermaidTouch;
  App.closeMermaidViewer = closeMermaidViewer;
  App.copyText = copyText;
  App.findToolCall = findToolCall;
  App.flushRender = flushRender;
  App.renderMarkdown = renderMarkdown;
  App.renderMessages = renderMessages;
  App.rotateMermaidViewer = rotateMermaidViewer;
  App.routeNote = routeNote;
  App.scheduleRender = scheduleRender;
  App.setPhase = setPhase;
  App.startTicker = startTicker;
  App.stopTicker = stopTicker;
  App.syncSendButton = syncSendButton;
  App.toggleMermaidViewerSource = toggleMermaidViewerSource;
})(window.App = window.App || {});
