// The SSH chat's terminal: a live shell above the conversation (xterm.js, loaded on first use).
// The shell lives in Kotlin (SshClient) and outlives this page; reopening replays its recent output.
// Part of the H5 app: scripts load in order and share window.App (see index.html).
(function (App) {
  "use strict";
  // From core.js (loaded first).
  var $ = App.$, state = App.state;

  var term = null, fit = null, loading = null;
  var attached = false; // false | "pending" | true

  // Keys a phone keyboard lacks.
  var KEYS = [
    ["Esc", "\x1b"], ["Tab", "\t"], ["Ctrl-C", "\x03"], ["Ctrl-D", "\x04"],
    ["↑", "\x1b[A"], ["↓", "\x1b[B"], ["←", "\x1b[D"], ["→", "\x1b[C"],
  ];

  function available() { return !!(window.Agent && window.Agent.sshShellAttach); }

  function load() {
    if (loading) return loading;
    loading = new Promise(function (resolve, reject) {
      var css = document.createElement("link");
      css.rel = "stylesheet";
      css.href = "vendor/xterm/xterm.css";
      document.head.appendChild(css);
      function script(src, next) {
        var node = document.createElement("script");
        node.src = src;
        node.onload = next;
        node.onerror = function () { loading = null; reject(new Error("cannot load " + src)); };
        document.head.appendChild(node);
      }
      script("vendor/xterm/xterm.js", function () { script("vendor/xterm/addon-fit.js", resolve); });
    });
    return loading;
  }

  /** Shows the terminal on an SSH chat (unless the user folded it away) and hides it elsewhere. */
  function syncTerminal() {
    var show = state.agentKind === "ssh" && available() && !state.terminalHidden;
    $("ssh-terminal").classList.toggle("hidden", !show);
    if (show) start();
  }

  function toggleTerminal() {
    state.terminalHidden = !state.terminalHidden;
    syncTerminal();
  }

  function start() {
    load().then(function () {
      if (!term) build();
      fitNow();
      if (!attached) attach();
    }).catch(App.showError);
  }

  function build() {
    term = new window.Terminal({
      fontSize: 12,
      fontFamily: "ui-monospace, 'Droid Sans Mono', monospace",
      cursorBlink: true,
      scrollback: 5000,
      theme: { background: "#16181d", foreground: "#d8dee9" },
    });
    fit = new window.FitAddon.FitAddon();
    term.loadAddon(fit);
    term.open($("ssh-term"));
    term.onData(function (data) {
      if (attached === true) window.Agent.sshShellWrite(data);
      else if (attached === false && data === "\r") attach(); // Enter on a closed shell reconnects
    });
    new ResizeObserver(fitNow).observe($("ssh-term"));
    var bar = $("ssh-keys");
    KEYS.forEach(function (key) {
      var b = document.createElement("button");
      b.textContent = key[0];
      b.dataset.ui = "ssh-key";
      b.dataset.uiKey = key[0];
      b.setAttribute("data-ui-protected", "");
      // Keep the keyboard up: do not take focus from the terminal.
      b.onmousedown = function (e) { e.preventDefault(); };
      b.onclick = function () { if (attached === true) window.Agent.sshShellWrite(key[1]); term.focus(); };
      bar.appendChild(b);
    });
  }

  function fitNow() {
    if (!term || $("ssh-terminal").classList.contains("hidden")) return;
    var before = term.cols + "x" + term.rows;
    try { fit.fit(); } catch (e) { return; }
    if (attached === true && before !== term.cols + "x" + term.rows) window.Agent.sshShellResize(term.cols, term.rows);
  }

  function attach() {
    attached = "pending";
    term.write("\x1b[2m" + App.t("正在连接…") + "\x1b[0m\r\n");
    App.sshBridge("sshShellAttach", [term.cols, term.rows]).then(function (result) {
      term.reset();
      term.write(result.replay || "");
      attached = true;
    }).catch(function (e) {
      attached = false;
      term.write("\x1b[31m" + e.message + "\x1b[0m\r\n" + App.t("（回车重新连接）") + "\r\n");
    });
  }

  // Kotlin pushes shell output here; null means the shell ended.
  window.__sshShellOutput = function (text) {
    if (!term) return;
    if (text === null) {
      if (attached !== true) return;
      attached = false;
      term.write("\r\n\x1b[2m" + App.t("[会话已结束，回车重新连接]") + "\x1b[0m\r\n");
      return;
    }
    if (attached === true) term.write(text);
  };

  App.syncTerminal = syncTerminal;
  App.toggleTerminal = toggleTerminal;
})(window.App = window.App || {});
