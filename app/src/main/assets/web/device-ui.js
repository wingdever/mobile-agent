"use strict";
// device-link UI surface (agent-specs docs/v1/device-link/ui-tree.md).
// Reads this app's own H5 as a tree that answers three questions for a
// controller (a person or a model):
//   1. structure   — named parts only; unnamed wrappers are flattened and
//                    their text merges into the nearest named ancestor;
//   2. what shows  — `screen` (page, title, busy, layers), covered layers,
//                    offscreen nodes;
//   3. what to do  — per-node `actions` and global `screen.actions`; act only
//                    accepts what is listed.
// Annotations, all optional: data-ui (name; falls back to id), data-ui-key
// (repeated items), data-ui-layer, data-ui-protected, data-ui-actions,
// data-ui-type. App state comes from window.__uiScreen(); an app-defined action
// listed in data-ui-actions runs el.__uiActions[action](value), set by the
// code that renders the element.
// Called by Kotlin via WebView.evaluateJavascript; returns JSON strings.
(function () {
  var FRAME_BUDGET = 60000; // bytes of JSON, under the 64 KiB frame limit
  // Text caps per pass: [onscreen, offscreen]. Later passes shrink until the
  // tree fits; a pass after the first marks screen.truncated.
  var TEXT_PASSES = [[500, 80], [500, 0], [160, 0], [60, 0]];
  var LAYER_RANK = { page: 0, sidebar: 1, overlay: 2, sheet: 2, viewer: 2, modal: 3 };
  var SKIP_TAGS = { script: 1, style: 1, svg: 1, template: 1, noscript: 1 };

  function visible(el) {
    if (!el || el.nodeType !== 1 || SKIP_TAGS[el.tagName.toLowerCase()]) return false;
    var st = window.getComputedStyle(el);
    return st.display !== "none" && st.visibility !== "hidden";
  }

  function intersects(rect, clip) {
    return rect.width > 0 && rect.height > 0 &&
      rect.right > clip.left && rect.bottom > clip.top &&
      rect.left < clip.right && rect.top < clip.bottom;
  }

  function viewport() {
    return { left: 0, top: 0, right: window.innerWidth, bottom: window.innerHeight };
  }

  function narrow(clip, rect) {
    return {
      left: Math.max(clip.left, rect.left), top: Math.max(clip.top, rect.top),
      right: Math.min(clip.right, rect.right), bottom: Math.min(clip.bottom, rect.bottom),
    };
  }

  function isScrollable(el) {
    var st = window.getComputedStyle(el);
    var y = st.overflowY === "auto" || st.overflowY === "scroll";
    return y && el.scrollHeight > el.clientHeight + 2;
  }

  function ownText(el) {
    var text = "";
    for (var i = 0; i < el.childNodes.length; i++) {
      var n = el.childNodes[i];
      if (n.nodeType === 3) text += n.nodeValue || "";
    }
    return text.replace(/\s+/g, " ").trim();
  }

  // data-ui names an element; an empty data-ui="" opts a pure wrapper out of
  // naming even when it has an id.
  function nameOf(el) {
    if (el.hasAttribute("data-ui")) return el.dataset.ui;
    return el.id || "";
  }

  function layerName(el) {
    return el.dataset.uiLayer;
  }

  function layerRank(name) {
    var rank = LAYER_RANK[name.split(":")[0]];
    return rank === undefined ? 2 : rank;
  }

  // Visible layers, bottom to top. A layer counts only when it is on screen,
  // so a slid-out sidebar does not cover the page.
  function visibleLayers() {
    var all = document.querySelectorAll("[data-ui-layer]");
    var out = [];
    for (var i = 0; i < all.length; i++) {
      var el = all[i];
      if (visible(el) && intersects(el.getBoundingClientRect(), viewport())) out.push({ el: el, name: layerName(el), order: i });
    }
    out.sort(function (a, b) { return (layerRank(a.name) - layerRank(b.name)) || (a.order - b.order); });
    return out;
  }

  function isEdit(el) {
    var tag = el.tagName.toLowerCase();
    if (tag === "textarea") return true;
    if (tag !== "input") return false;
    return ["checkbox", "radio", "button", "submit", "file", "hidden", "range", "color"].indexOf(el.type) < 0;
  }

  function isCheckbox(el) {
    return (el.tagName === "INPUT" && (el.type === "checkbox" || el.type === "radio")) ||
      el.getAttribute("role") === "checkbox" || el.getAttribute("role") === "switch";
  }

  function isClickable(el) {
    var tag = el.tagName.toLowerCase();
    if (tag === "button" || tag === "a" || tag === "summary" || el.getAttribute("role") === "button") return true;
    return typeof el.onclick === "function";
  }

  function typeOf(el) {
    if (el.dataset.uiType) return el.dataset.uiType;
    var tag = el.tagName.toLowerCase();
    if (isEdit(el)) return "edit";
    if (isCheckbox(el)) return "checkbox";
    if (el.hasAttribute("aria-pressed")) return "toggle";
    if (tag === "select" || tag === "ul" || tag === "ol" || tag === "table") return "list";
    if (isClickable(el)) return "button";
    return "container";
  }

  function stateOf(el) {
    var state = {};
    if (el.checked === true || el.getAttribute("aria-checked") === "true") state.checked = true;
    if (el.getAttribute("aria-pressed") === "true") state.pressed = true;
    if (el.getAttribute("aria-selected") === "true" || el.classList.contains("active")) state.selected = true;
    if (el.disabled === true || el.getAttribute("aria-disabled") === "true") state.enabled = false;
    return state;
  }

  function actionsOf(el, type, offscreen) {
    var acts = [];
    if (type === "edit") acts.push("setText");
    else if (type === "checkbox" || type === "toggle") acts.push("toggle");
    else if (el.tagName === "SELECT") acts.push("select");
    else if (type === "button" || isClickable(el)) acts.push("click");
    if (isScrollable(el)) acts.push("scroll");
    (el.dataset.uiActions || "").split(/\s+/).forEach(function (a) {
      if (!el.__uiActions || typeof el.__uiActions[a] !== "function") return;
      if (a && acts.indexOf(a) < 0) acts.push(a);
    });
    if (offscreen && acts.length) acts.unshift("reveal");
    return acts;
  }

  // Secrets are writable but never read back: password inputs (even after a
  // "show" toggle flips their type) and anything marked data-ui-secret.
  function isSecret(el) {
    return el.hasAttribute("data-ui-secret") || (el.tagName === "INPUT" && el.type === "password");
  }

  function cap(text, max) {
    if (!text) return "";
    return text.length > max ? text.slice(0, max) + "…" : text;
  }

  // Add text to a node, remembering when it had to be shortened: the node is
  // then flagged `cut`, and device.ui.text reads it in full.
  function addText(node, text, max) {
    if (text && text.trim() && text.length > max) node._cut = true;
    node._text.push(cap(text, max));
  }

  // Walk `el`'s children into `parent` (the nearest named node).
  function walk(el, parent, ctx, inherited) {
    var kids = el.children || [];
    for (var i = 0; i < kids.length; i++) {
      var c = kids[i];
      if (!visible(c) || c.hasAttribute("data-ui-layer")) continue;
      var rect = c.getBoundingClientRect();
      var offscreen = !intersects(rect, inherited.clip);
      var name = nameOf(c);
      var childClip = isScrollable(c) ? narrow(inherited.clip, rect) : inherited.clip;
      var protectedHere = inherited.protected || c.hasAttribute("data-ui-protected");
      if (!name) {
        if (ctx.audit && (isClickable(c) || isEdit(c) || isCheckbox(c) || c.tagName === "SELECT")) {
          ctx.audit.push({
            under: parent._seg, tag: c.tagName.toLowerCase(), cls: c.className && String(c.className),
            text: cap(c.textContent.replace(/\s+/g, " ").trim(), 40),
            desc: c.getAttribute("aria-label") || c.getAttribute("title") || c.getAttribute("placeholder") || "",
          });
        }
        // Unnamed: its own text merges upward; its children keep walking.
        addText(parent, ownText(c), offscreen ? ctx.offText : ctx.onText);
        walk(c, parent, ctx, { clip: childClip, protected: protectedHere, covered: inherited.covered });
        continue;
      }
      var node = makeNode(c, name, rect, offscreen, protectedHere, inherited.covered, ctx);
      parent.children.push(node);
      // A secret keeps its children's text too (e.g. a pasted key file).
      if (node.type !== "edit" && !node.secret) {
        walk(c, node, ctx, { clip: childClip, protected: protectedHere, covered: inherited.covered });
      }
    }
  }

  function makeNode(el, name, rect, offscreen, isProtected, covered, ctx) {
    var type = typeOf(el);
    var key = el.dataset.uiKey;
    var node = {
      _seg: key != null && key !== "" ? name + "[" + key + "]" : name,
      _el: el,
      _text: [],
      name: name,
      type: type,
      children: [],
    };
    var max = offscreen ? ctx.offText : ctx.onText;
    if (isSecret(el)) node.secret = true;
    else if (type === "edit") addText(node, el.value || "", max);
    else addText(node, ownText(el), max);
    var desc = el.getAttribute("aria-label") || el.getAttribute("title") || el.getAttribute("placeholder") || "";
    if (desc) node.desc = desc;
    var state = stateOf(el);
    if (Object.keys(state).length) node.state = state;
    if (offscreen) node.offscreen = true;
    if (isProtected) node.protected = true;
    // Protected nodes list no actions, unless device-link may press them (the user's switch).
    if (!covered && (!isProtected || ctx.allowProtected) && state.enabled !== false) {
      var acts = actionsOf(el, type, offscreen);
      if (acts.length) node.actions = acts;
    }
    if (ctx.bounds) node.bounds = [Math.round(rect.left), Math.round(rect.top), Math.round(rect.width), Math.round(rect.height)];
    return node;
  }

  // Assign named-path ids; same-named siblings without a key get [index].
  function assignIds(node, parentId, store) {
    var counts = {};
    node.children.forEach(function (c) { counts[c._seg] = (counts[c._seg] || 0) + 1; });
    var seen = {};
    node.children.forEach(function (c) {
      var seg = c._seg;
      if (counts[seg] > 1) { seen[seg] = (seen[seg] || 0); seg = seg + "[" + seen[c._seg]++ + "]"; }
      c.id = parentId ? parentId + "/" + seg : seg;
      store[c.id] = { el: c._el, node: c };
      assignIds(c, c.id, store);
    });
  }

  // Drop internal fields and empty defaults; fold collected text.
  function finish(node) {
    var text = node._text.filter(Boolean).join(" ").replace(/\s+/g, " ").trim();
    var out = { id: node.id, name: node.name };
    if (node.type && node.type !== "container") out.type = node.type;
    if (text) out.text = text;
    if (node._cut) out.cut = true;
    ["desc", "actions", "state", "offscreen", "covered", "protected", "secret", "bounds"].forEach(function (k) {
      if (node[k] !== undefined) out[k] = node[k];
    });
    var kids = node.children.map(finish).filter(Boolean);
    if (kids.length) out.children = kids;
    // A named wrapper with nothing to read or do adds only noise.
    var empty = !out.type && !out.text && !out.desc && !out.actions && !out.state && !out.children;
    return empty ? null : out;
  }

  function appScreen() {
    try {
      return typeof window.__uiScreen === "function" ? (window.__uiScreen() || {}) : {};
    } catch (e) {
      return {};
    }
  }

  // Global actions available from the top layer.
  function screenActions(top) {
    var acts = [];
    if (typeof window.__agentBack === "function") acts.push("back");
    if (top && top.name === "page") {
      // Nav lives in the sidebar; its targets stay reachable while it is closed.
      var items = document.querySelectorAll("[data-ui='nav'][data-ui-key]");
      for (var i = 0; i < items.length; i++) {
        var off = items[i].closest("[data-feature]");
        if (off && window.getComputedStyle(off).display === "none") continue; // a feature the user turned off
        acts.push("nav:" + items[i].dataset.uiKey);
      }
    }
    return acts;
  }

  function snapshot(opts, onText, offText) {
    var ctx = { bounds: !!opts.bounds, onText: onText, offText: offText, audit: opts.audit ? [] : null, allowProtected: opts.allowProtected === true };
    var layers = visibleLayers();
    var top = layers[layers.length - 1];
    var root = { name: "root", type: "container", children: [], _text: [], _seg: "root" };
    layers.forEach(function (layer) {
      var covered = layer !== top;
      var node = {
        _seg: layer.name, _el: layer.el, _text: [], name: layer.name, type: "layer", children: [],
      };
      if (covered) node.covered = true;
      walk(layer.el, node, ctx, {
        clip: viewport(),
        protected: layer.el.hasAttribute("data-ui-protected"),
        covered: covered,
      });
      root.children.push(node);
    });
    var store = {};
    root.id = "root";
    assignIds(root, "", store);
    var screen = Object.assign({}, appScreen(), {
      layers: layers.map(function (l) { return l.name; }),
      actions: screenActions(top),
    });
    if (ctx.audit) screen.unnamed = ctx.audit;
    return { screen: screen, ui: finish(root), store: store };
  }

  // The largest tree that fits the frame budget.
  function utf8Length(text) {
    return typeof TextEncoder === "function" ? new TextEncoder().encode(text).length : unescape(encodeURIComponent(text)).length;
  }

  function fittingSnapshot(opts) {
    var snap, json;
    for (var i = 0; i < TEXT_PASSES.length; i++) {
      snap = snapshot(opts, TEXT_PASSES[i][0], TEXT_PASSES[i][1]);
      if (i > 0) snap.screen.truncated = true;
      json = JSON.stringify({ screen: snap.screen, ui: snap.ui, enabled: true });
      if (utf8Length(json) <= FRAME_BUDGET) break;
    }
    return { snap: snap, json: json };
  }

  window.__deviceUiTree = function (optsJson) {
    if (!document.body) return JSON.stringify({ ui: {}, enabled: false });
    var opts = {};
    try { opts = optsJson ? JSON.parse(optsJson) : {}; } catch (e) { opts = {}; }
    return fittingSnapshot(opts).json;
  };

  function runScreenAction(action, screen) {
    if (screen.actions.indexOf(action) < 0) {
      throw new Error("action not allowed on screen: " + action + "; allowed: " + screen.actions.join(", "));
    }
    if (action === "back") {
      window.__agentBack();
      return;
    }
    var tab = action.slice("nav:".length);
    var item = document.querySelector("[data-ui='nav'][data-ui-key='" + tab.replace(/'/g, "") + "']");
    if (!item) throw new Error("nav target not found: " + tab);
    item.click();
  }

  function setValue(el, value) {
    el.value = value == null ? "" : String(value);
    el.dispatchEvent(new Event("input", { bubbles: true }));
    el.dispatchEvent(new Event("change", { bubbles: true }));
  }

  var TEXT_DEFAULT = 20000;
  var TEXT_LIMIT = 100000;

  var BLOCK_DISPLAY = /^(block|flex|grid|list-item|table|table-row|flow-root)$/;

  // All text inside an element, read the way the tree reads it (same
  // visibility rule, so a collapsed <details> body still counts), with line
  // breaks at block boundaries and whitespace kept inside <pre>. Secret
  // elements, and form values other than the node's own, are skipped.
  function fullText(el) {
    if (isEdit(el) || el.tagName === "SELECT") return el.value || "";
    var parts = [];
    (function collect(node, pre) {
      for (var c = node.firstChild; c; c = c.nextSibling) {
        if (c.nodeType === 3) {
          parts.push(pre ? c.nodeValue : c.nodeValue.replace(/\s+/g, " "));
        } else if (c.nodeType === 1 && visible(c) && !isSecret(c)) {
          if (c.tagName === "BR") { parts.push("\n"); continue; }
          if (isEdit(c) || c.tagName === "SELECT") continue;
          var st = window.getComputedStyle(c);
          var block = BLOCK_DISPLAY.test(st.display);
          if (block) parts.push("\n");
          collect(c, pre || /^pre/.test(st.whiteSpace));
          if (block) parts.push("\n");
        }
      }
    })(el, /^pre/.test(window.getComputedStyle(el).whiteSpace));
    return parts.join("").replace(/ *\n */g, "\n");
  }

  // Read one node's whole text (the tree shortens long text and flags it
  // `cut`). Read-only: covered and protected nodes may be read, secrets not.
  window.__deviceUiText = function (nodeId, maxChars) {
    var snap = snapshot({}, 0, 0);
    var entry = snap.store[nodeId];
    if (!entry) throw new Error("node not found: " + nodeId + " (fetch the tree again)");
    if (entry.node.secret) throw new Error("node is secret: " + nodeId);
    var limit = Math.min(TEXT_LIMIT, Math.max(1, Number(maxChars) || TEXT_DEFAULT));
    var text = fullText(entry.el)
      .replace(/\u00a0/g, " ")
      .replace(/[ \t]+\n/g, "\n")
      .replace(/\n{3,}/g, "\n\n")
      .trim();
    return JSON.stringify({
      nodeId: nodeId,
      name: entry.node.name,
      type: entry.node.type || "container",
      text: text.length > limit ? text.slice(0, limit) : text,
      length: text.length,
      truncated: text.length > limit,
    });
  };

  // Validate against the node's listed actions, then run. Ids are named
  // paths, so they are resolved against a fresh tree every time.
  // allowProtected: only device-link, and only while the user's switch in
  // Settings › ADB is on (Kotlin decides); the in-app assistant never passes it.
  window.__deviceUiAct = function (nodeId, action, value, allowProtected) {
    var snap = snapshot({ allowProtected: allowProtected === true }, 0, 0);
    if (nodeId === "screen") {
      runScreenAction(action, snap.screen);
      return JSON.stringify({ ok: true });
    }
    var entry = snap.store[nodeId];
    if (!entry) throw new Error("node not found: " + nodeId + " (fetch the tree again)");
    var node = entry.node;
    var el = entry.el;
    if (node.protected && allowProtected !== true) throw new Error("node is protected: " + nodeId);
    var allowed = node.actions || [];
    if (allowed.indexOf(action) < 0) {
      throw new Error("action not allowed: " + action + " on " + nodeId +
        "; allowed: " + (allowed.length ? allowed.join(", ") : "none"));
    }
    var custom = el.__uiActions && el.__uiActions[action];
    if (typeof custom === "function") {
      custom(value);
    } else if (action === "click" || action === "toggle") {
      el.click();
    } else if (action === "setText") {
      setValue(el, value);
    } else if (action === "select") {
      var values = Array.prototype.map.call(el.options || [], function (o) { return o.value; });
      if (values.indexOf(String(value)) < 0) throw new Error("no such option: " + value + "; options: " + values.join(", "));
      setValue(el, value);
    } else if (action === "scroll") {
      el.scrollBy({ top: (value === "up" ? -1 : 1) * Math.round(el.clientHeight * 0.8) });
    } else if (action === "reveal") {
      el.scrollIntoView({ block: "center" });
    } else {
      throw new Error("no handler for action: " + action);
    }
    return JSON.stringify({ ok: true });
  };
})();
