"use strict";
// device-link: read this app's own H5 DOM as a text tree and run semantic
// actions on it. No AccessibilityService needed — it is our own page.
// Called by Kotlin via WebView.evaluateJavascript; returns JSON strings.
(function () {
  function visible(el) {
    if (!el || el.nodeType !== 1) return false;
    var tag = el.tagName.toLowerCase();
    if (tag === "script" || tag === "style" || tag === "svg") return false;
    var st = window.getComputedStyle(el);
    return st.display !== "none" && st.visibility !== "hidden";
  }

  function elementChildren(el) {
    return Array.prototype.filter.call(el.children || [], visible);
  }

  function ownText(el) {
    var text = "";
    for (var i = 0; i < el.childNodes.length; i++) {
      var n = el.childNodes[i];
      if (n.nodeType === 3) text += n.nodeValue || "";
    }
    return text.trim();
  }

  function typeOf(el) {
    var tag = el.tagName.toLowerCase();
    if (tag === "button" || el.getAttribute("role") === "button") return "button";
    if (tag === "input" || tag === "textarea") return "edit";
    if (tag === "select") return "list";
    if (tag === "a") return "button";
    if (tag === "img") return "text";
    if (el.getAttribute("role") === "checkbox" || (tag === "input" && el.type === "checkbox")) return "checkbox";
    if (tag === "ul" || tag === "ol" || tag === "table") return "list";
    return "container";
  }

  function flagsOf(el) {
    var tag = el.tagName.toLowerCase();
    var clickable = tag === "button" || tag === "a" || el.onclick != null ||
      window.getComputedStyle(el).cursor === "pointer";
    var focusable = tag === "button" || tag === "a" || tag === "input" ||
      tag === "textarea" || tag === "select" || (el.tabIndex >= 0);
    var editable = (tag === "input" || tag === "textarea") && !el.disabled && !el.readOnly;
    var checked = el.checked === true || el.getAttribute("aria-checked") === "true";
    return {
      clickable: !!clickable,
      focusable: !!focusable,
      editable: !!editable,
      scrollable: el.scrollHeight > el.clientHeight + 2,
      checked: !!checked,
      enabled: el.disabled !== true && el.getAttribute("aria-disabled") !== "true",
      selected: el.selected === true || el.getAttribute("aria-selected") === "true",
    };
  }

  function buildNode(el, path, store) {
    store[path] = el;
    var rect = el.getBoundingClientRect();
    var children = elementChildren(el).map(function (child, i) {
      return buildNode(child, path + "/" + i, store);
    });
    return {
      id: path,
      type: typeOf(el),
      text: ownText(el),
      desc: el.getAttribute("aria-label") || el.getAttribute("title") ||
        el.getAttribute("placeholder") || "",
      bounds: [Math.round(rect.left), Math.round(rect.top), Math.round(rect.width), Math.round(rect.height)],
      flags: flagsOf(el),
      children: children,
    };
  }

  var nodeStore = Object.create(null);

  window.__deviceUiTree = function () {
    var root = document.body;
    if (!root) return JSON.stringify({ ui: {}, enabled: false });
    nodeStore = Object.create(null);
    var tree = buildNode(root, "0", nodeStore);
    return JSON.stringify({ ui: tree, enabled: true });
  };

  window.__deviceUiAct = function (nodeId, action, value) {
    var el = nodeStore[nodeId];
    if (!el) throw new Error("node not found: " + nodeId);
    if (action === "click" || action === "toggle") {
      el.click();
    } else if (action === "setText") {
      if (el.value !== undefined) {
        el.value = value == null ? "" : String(value);
        el.dispatchEvent(new Event("input", { bubbles: true }));
        el.dispatchEvent(new Event("change", { bubbles: true }));
      } else {
        throw new Error("node is not editable");
      }
    } else if (action === "scroll") {
      if (value === "up") window.scrollBy(0, -300);
      else if (value === "left") window.scrollBy(-300, 0);
      else if (value === "right") window.scrollBy(300, 0);
      else el.scrollIntoView({ block: "nearest" });
    } else if (action === "focus") {
      if (typeof el.focus === "function") el.focus();
    } else if (action === "select") {
      if (el.tagName === "SELECT") el.selectedIndex = Math.max(0, el.selectedIndex);
      else el.click();
    } else {
      throw new Error("unknown action: " + action);
    }
    return window.__deviceUiTree();
  };
})();
