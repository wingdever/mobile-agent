// Features the user can turn off (Settings › Features; config/Features.kt):
// remote computers, People (identity, contacts, groups, relay, Talk,
// notifications), SSH, ADB, serving, files. Off means hidden and idle, never
// deleted. Elements of a feature carry data-feature="<name>"; a body class
// feature-off-<name> hides them (styles.css), so they leave the device-ui
// tree too.
// Part of the H5 app: scripts load in order and share window.App (see index.html).
(function (App) {
  "use strict";
  var $ = App.$;
  var NAMES = ["remote", "people", "ssh", "adb", "serving", "files"];
  var features = {};

  function load() {
    var f = {};
    try { if (window.Agent && window.Agent.featuresGet) f = JSON.parse(window.Agent.featuresGet()); } catch (e) { f = {}; }
    apply(f);
  }

  // Without a bridge (a browser preview) everything is on.
  function featureOn(name) { return features[name] !== false; }

  function apply(f) {
    features = f || {};
    NAMES.forEach(function (name) { document.body.classList.toggle("feature-off-" + name, !featureOn(name)); });
    App.featureListeners.forEach(function (fn) { try { fn(features); } catch (e) { /* keep going */ } });
  }

  /* ---------- Settings › Features ---------- */

  function rows() {
    return [
      ["people", App.t("人与群"), App.t("身份、联系人、群组、中继、交流与通知；关掉后不再连中继、不在后台取件")],
      ["remote", App.t("电脑"), App.t("让配对的电脑运行智能体；关掉后侧栏不再有「本机 / 添加电脑」，对话回到本机")],
      ["ssh", "SSH", App.t("连到服务器的终端与 SSH 智能体")],
      ["files", App.t("文件"), App.t("应用内存储、专用目录与设备目录")],
      ["adb", "ADB", App.t("电脑经 adb 读取和操作本应用（开发用）；关掉后停止监听")],
      ["serving", App.t("对外服务"), App.t("本机其他应用经 HTTP 调用智能体；关掉后停止服务")],
    ];
  }

  function renderFeatures(body) {
    var ui = App.identityUi, el = ui.el, bridge = ui.bridge;
    var root = el("div", "identity-page");
    body.appendChild(root);
    root.appendChild(el("p", "identity-lead",
      App.t("用不到的功能可以关掉，界面会更清爽。关掉只是隐藏并停止运行，数据和设置都还在，再打开就回来。")));
    var box = el("div", "features-list");
    root.appendChild(box);
    function draw(f) {
      apply(f);
      box.textContent = "";
      rows().forEach(function (r) {
        var row = el("label", "row notify-row");
        var text = el("span", "notify-text");
        text.appendChild(el("span", "notify-name", r[1]));
        text.appendChild(el("span", "contact-sub", r[2]));
        row.appendChild(text);
        var input = el("input");
        input.type = "checkbox";
        input.setAttribute("role", "switch");
        input.dataset.ui = "feature-" + r[0];
        // Only the person holding the phone decides what the app does (AGENTS.md).
        input.setAttribute("data-ui-protected", "");
        input.checked = featureOn(r[0]);
        input.onchange = function () {
          var patch = {};
          patch[r[0]] = input.checked;
          input.disabled = true;
          bridge("featuresSet", [JSON.stringify(patch)]).then(draw).catch(function (e) {
            input.disabled = false;
            input.checked = !input.checked;
            App.showError(e);
          });
        };
        row.appendChild(input);
        box.appendChild(row);
      });
    }
    draw(features);
  }

  App.featureListeners = [];
  App.featureOn = featureOn;
  App.renderFeatures = renderFeatures;
  load();
})(window.App);
