// Settings pages, providers and serving.
// Part of the H5 app: scripts load in order and share window.App (see index.html).
(function (App) {
  "use strict";
  // From core.js (loaded first).
  var $ = App.$, applyTheme = App.applyTheme, call = App.call, clone = App.clone,
    confirmAction = App.confirmAction, confirmDelete = App.confirmDelete,
    formatTime = App.formatTime, makeId = App.makeId, nativeCall = App.nativeCall,
    pending = App.pending, placeholder = App.placeholder, setStatus = App.setStatus,
    showError = App.showError, state = App.state;

  function renderTrash(body) {
    call("trash.list").then(function (result) {
      if (state.currentItem !== "trash") return;
      var note = body.querySelector(".placeholder-note");
      body.textContent = "";
      var items = (result && result.sessions) || [];
      if (!items.length) {
        var empty = document.createElement("p");
        empty.className = "placeholder-note";
        empty.textContent = App.t("回收站是空的");
        body.appendChild(empty);
      }
      items.forEach(function (s) {
        var row = document.createElement("div");
        row.className = "trash-item";
        row.dataset.ui = "trashed";
        row.dataset.uiKey = String(s.sessionId);
        var title = document.createElement("div");
        title.className = "router-item-text";
        title.textContent = s.title || App.t("未命名会话");
        var meta = document.createElement("div");
        meta.className = "router-item-meta";
        meta.textContent = (App.agentTitle(s.agentId === "main" ? "chat" : s.agentId) || App.t("对话")) +
          " · " + formatTime(Number(s.expiresAt)) + App.t(" 自动清除");
        var actions = document.createElement("div");
        actions.className = "row trash-actions";
        var purge = document.createElement("button");
        purge.className = "ghost";
        purge.dataset.ui = "purge";
        purge.textContent = App.t("彻底删除");
        purge.onclick = function () {
          confirmDelete(App.t("彻底删除对话「") + (s.title || App.t("未命名会话")) + App.t("」？此操作不可恢复。"), function () {
            call("trash.purge", { sessionId: s.sessionId }).then(function () { renderTrash(body); }).catch(showError);
          });
        };
        var restore = document.createElement("button");
        restore.className = "primary";
        restore.dataset.ui = "restore";
        restore.textContent = App.t("恢复");
        restore.onclick = function () {
          call("trash.restore", { sessionId: s.sessionId }).then(function () {
            placeholder(App.t("已恢复"));
            App.loadSessions();
            renderTrash(body);
          }).catch(showError);
        };
        actions.appendChild(purge);
        actions.appendChild(restore);
        row.appendChild(title);
        row.appendChild(meta);
        row.appendChild(actions);
        body.appendChild(row);
      });
      if (note) body.appendChild(note);
    }).catch(showError);
  }

  /* Language: English or Chinese; each option is named in its own language. */
  function renderLanguageSettings(body) {
    var head = document.createElement("div");
    head.className = "agent-tool-group";
    head.textContent = App.t("界面语言");
    body.appendChild(head);
    [["en", "English"], ["zh", "中文"]].forEach(function (option) {
      var button = document.createElement("button");
      button.className = "theme-option" + (App.lang() === option[0] ? " active" : "");
      button.dataset.ui = "language";
      button.dataset.uiKey = option[0];
      button.innerHTML = '<span></span><svg class="icon small theme-check"><use href="#i-check"/></svg>';
      button.firstChild.textContent = option[1];
      button.onclick = function () {
        if (option[0] === App.lang()) return;
        call("config.set", { payload: { ui: { language: option[0] } } })
          .then(function () { App.setLanguage(option[0]); })
          .catch(showError);
      };
      body.appendChild(button);
    });
  }

  /* 记忆: what every agent knows about the user, across chats. */
  function renderMemorySettings(body) {
    Promise.all([call("config.get", {}), call("memory.list", {})]).then(function (results) {
      if (state.currentItem !== "memory") return;
      var enabled = !(results[0] && results[0].memory && results[0].memory.enabled === false);
      var items = (results[1] && results[1].items) || [];
      var note = body.querySelector(".placeholder-note");
      body.textContent = "";

      var onRow = document.createElement("label");
      onRow.className = "theme-option";
      var onText = document.createElement("span");
      onText.textContent = App.t("跨对话记忆");
      var on = document.createElement("input");
      on.type = "checkbox";
      on.checked = enabled;
      on.dataset.ui = "memory-enabled";
      on.setAttribute("aria-label", App.t("跨对话记忆"));
      on.onchange = function () {
        call("config.set", { payload: { memory: { enabled: on.checked } } })
          .then(function () { placeholder(on.checked ? App.t("已开启记忆") : App.t("已关闭记忆（已记住的内容保留）")); })
          .catch(showError);
      };
      onRow.appendChild(onText);
      onRow.appendChild(on);
      body.appendChild(onRow);

      var head = document.createElement("div");
      head.className = "agent-tool-group";
      head.textContent = items.length ? App.t("已记住 ") + items.length + App.t(" 条（点一条可修改）") : App.t("还没有记住任何内容");
      body.appendChild(head);

      items.forEach(function (item) {
        var row = document.createElement("div");
        row.className = "memory-item";
        row.dataset.ui = "memory";
        row.dataset.uiKey = String(item.id);
        var text = document.createElement("div");
        text.className = "memory-text";
        text.textContent = item.text;
        text.onclick = function () { editMemory(body, item); };
        var remove = document.createElement("button");
        remove.className = "provider-remove";
        remove.dataset.ui = "delete";
        remove.setAttribute("aria-label", App.t("删除这条记忆"));
        remove.innerHTML = '<svg class="icon small"><use href="#i-delete"/></svg>';
        remove.onclick = function () {
          call("memory.delete", { id: item.id }).then(function () { renderMemorySettings(body); }).catch(showError);
        };
        row.appendChild(text);
        row.appendChild(remove);
        body.appendChild(row);
      });

      var addRow = document.createElement("div");
      addRow.className = "row memory-add";
      var input = document.createElement("input");
      input.className = "field";
      input.type = "text";
      input.maxLength = 200;
      input.placeholder = App.t("手动添加，如：我喜欢简短的回答");
      input.dataset.ui = "memory-input";
      var add = document.createElement("button");
      add.className = "primary";
      add.dataset.ui = "memory-add";
      add.textContent = App.t("添加");
      add.onclick = function () {
        if (!input.value.trim()) return;
        call("memory.add", { text: input.value }).then(function () { renderMemorySettings(body); }).catch(showError);
      };
      addRow.appendChild(input);
      addRow.appendChild(add);
      body.appendChild(addRow);

      if (items.length) {
        var clear = document.createElement("button");
        clear.className = "ghost";
        clear.dataset.ui = "memory-clear";
        clear.textContent = App.t("全部清除");
        clear.onclick = function () {
          confirmDelete(App.t("清除全部 ") + items.length + App.t(" 条记忆？此操作不可恢复。"), function () {
            call("memory.clear", {}).then(function () { renderMemorySettings(body); }).catch(showError);
          }, App.t("清除记忆"));
        };
        body.appendChild(clear);
      }
      if (note) body.appendChild(note);
    }).catch(showError);
  }

  function editMemory(body, item) {
    var row = body.querySelector("[data-ui='memory'][data-ui-key='" + item.id + "']");
    if (!row || row.querySelector("input")) return;
    var input = document.createElement("input");
    input.className = "field";
    input.type = "text";
    input.maxLength = 200;
    input.value = item.text;
    input.dataset.ui = "memory-edit";
    function save() {
      var text = input.value.trim();
      if (!text || text === item.text) { renderMemorySettings(body); return; }
      call("memory.update", { id: item.id, text: text }).then(function () { renderMemorySettings(body); }).catch(showError);
    }
    input.onkeydown = function (e) {
      if (e.key === "Enter") save();
      if (e.key === "Escape") renderMemorySettings(body);
    };
    input.onblur = save;
    row.replaceChild(input, row.firstChild);
    input.focus();
  }

  function renderNewChatSettings(body) {
    App.loadUiAssistant().then(function () {
      if (state.currentItem !== "newChat") return;
      var note = body.querySelector(".placeholder-note");
      body.textContent = "";
      var head = document.createElement("div");
      head.className = "agent-tool-group";
      head.textContent = App.t("新对话的第一条消息交给");
      body.appendChild(head);
      [["auto", App.t("自动选择：先判断该交给哪个智能体（多一次模型调用）")], ["main", App.t("对话：直接用通用对话智能体")]].forEach(function (option) {
        var button = document.createElement("button");
        button.className = "theme-option" + (App.chatSettings.newAgent === option[0] ? " active" : "");
        button.dataset.ui = "new-agent";
        button.dataset.uiKey = option[0];
        button.innerHTML = '<span></span><svg class="icon small theme-check"><use href="#i-check"/></svg>';
        button.firstChild.textContent = option[1];
        button.onclick = function () {
          body.querySelectorAll("[data-ui='new-agent']").forEach(function (node) {
            node.classList.toggle("active", node === button);
          });
          call("config.set", { payload: { chat: { newAgent: option[0] } } }).then(function (config) {
            if (config && config.chat) App.applyChatSettings(config.chat);
          }).catch(showError);
        };
        body.appendChild(button);
      });
      if (note) body.appendChild(note);
    });
  }

  function renderUiAssistantSettings(body) {
    App.loadUiAssistant().then(function () {
      if (state.currentItem !== "uiAssistant") return;
      var note = body.querySelector(".placeholder-note");
      body.textContent = "";
      fillUiAssistantSettings(body);
      if (note) body.appendChild(note);
    });
  }

  function fillUiAssistantSettings(body) {
    function section(text) {
      var head = document.createElement("div");
      head.className = "agent-tool-group";
      head.textContent = text;
      body.appendChild(head);
    }
    var showRow = document.createElement("label");
    showRow.className = "theme-option";
    var showText = document.createElement("span");
    showText.textContent = App.t("显示悬浮按钮");
    var show = document.createElement("input");
    show.type = "checkbox";
    show.checked = !!App.uiAssistant.fab;
    show.dataset.ui = "show-fab";
    show.setAttribute("aria-label", App.t("显示悬浮按钮"));
    show.onchange = function () { App.saveUiAssistant({ fab: show.checked }); };
    showRow.appendChild(showText);
    showRow.appendChild(show);
    body.appendChild(showRow);

    section(App.t("轻点悬浮按钮时"));
    [["sheet", App.t("打开指令面板（输入或按住说话）")], ["listen", App.t("直接开始听，再点一下结束")]].forEach(function (option) {
      var button = document.createElement("button");
      button.className = "theme-option" + (App.uiAssistant.tap === option[0] ? " active" : "");
      button.dataset.ui = "tap";
      button.dataset.uiKey = option[0];
      button.innerHTML = '<span></span><svg class="icon small theme-check"><use href="#i-check"/></svg>';
      button.firstChild.textContent = option[1];
      button.onclick = function () {
        App.saveUiAssistant({ tap: option[0] });
        body.querySelectorAll("[data-ui='tap']").forEach(function (node) {
          node.classList.toggle("active", node === button);
        });
      };
      body.appendChild(button);
    });

    var row = document.createElement("div");
    row.className = "row";
    var reset = document.createElement("button");
    reset.className = "ghost";
    reset.dataset.ui = "reset-position";
    reset.textContent = App.t("重置按钮位置");
    reset.onclick = function () { App.saveUiAssistant({ side: null, y: null }); placeholder(App.t("已重置")); };
    var open = document.createElement("button");
    open.className = "primary";
    open.dataset.ui = "open-assistant";
    open.textContent = App.t("打开界面助手");
    open.onclick = App.openCommandSheet;
    row.appendChild(reset);
    row.appendChild(open);
    body.appendChild(row);
  }

  /* ---------- 设置 ---------- */

  function openSettingsPage() {
    App.toggleSidebar(false);
    App.openPage("settings");
  }

  function openSettingsItem(name, sub) {
    state.currentItem = name;
    // Rows keyed by an id (provider/serving/roadmap) show their label, not the key.
    var row = document.querySelector('.settings-row[data-item="' + name + '"]');
    $("settings-item-title").textContent = row ? row.textContent.trim() : name;
    var body = $("settings-item-body");
    body.textContent = "";
    var note = document.createElement("p");
    note.className = "placeholder-note";
    if (name === "provider") {
      $("danger-menu").classList.add("hidden");
      if (sub) state.providerSub = sub;
      App.openPage("settings-item");
      loadProviders().then(function () {
        if (state.page === "settings-item" && state.currentItem === "provider") renderProviderForm();
      }).catch(showError);
      return;
    } else if (name === "serving") {
      var servingButton = document.createElement("button");
      servingButton.className = "primary";
      servingButton.dataset.ui = "manage-serving";
      servingButton.textContent = App.t("管理对外服务");
      servingButton.onclick = function () { App.openPanel("settings-panel"); loadServing(); };
      body.appendChild(servingButton);
      note.textContent = App.t("开启后可通过 HTTP/SSE 对外提供运行时");
    } else if (name === "trash") {
      renderTrash(body);
      note.textContent = App.t("应用管家删除的对话会先放进回收站，到期自动清除；你在对话菜单里直接删除的对话不经过回收站。");
    } else if (name === "语言") {
      renderLanguageSettings(body);
      note.textContent = App.t("切换后界面会重新加载");
    } else if (name === "memory") {
      renderMemorySettings(body);
      note.textContent = App.t("开启后，每个智能体在每次回答时都能看到这些内容，并会在你透露称呼、偏好等信息或说「记住…」时自动记下。关闭后不再读写，已记住的内容保留。");
    } else if (name === "newChat") {
      renderNewChatSettings(body);
      note.textContent = App.t("从智能体卡片进入、或在空对话里点标题选定的智能体不受此影响；绑定了设备目录的对话直接交给「对话」。");
    } else if (name === "uiAssistant") {
      renderUiAssistantSettings(body);
      note.textContent = App.t("界面助手按你的指令操作本应用；工具审批等受保护的按钮只能由你本人点击。");
    } else if (name === "roadmap") {
      var callEntry = document.createElement("button");
      callEntry.className = "primary";
      callEntry.dataset.ui = "call";
      callEntry.textContent = App.t("语音通话（开发中）");
      callEntry.onclick = function () { App.openPage("call"); };
      body.appendChild(callEntry);
      note.textContent = App.t("开发路线图：语音/视频通话、智能体与创作能力规划中；通话入口暂置于此。");
    } else if (name === "背景") {
      var options = [["system", App.t("跟随系统")], ["light", App.t("浅色模式")], ["dark", App.t("深色模式")]];
      options.forEach(function (option) {
        var optionButton = document.createElement("button");
        optionButton.className = "theme-option" + (App.themeSetting === option[0] ? " active" : "");
        optionButton.dataset.ui = "theme";
        optionButton.dataset.uiKey = option[0];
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
      note.textContent = App.t("选择应用的显示背景");
    } else {
      note.textContent = name + App.t("（该项设置内容）");
    }
    body.appendChild(note);
    $("danger-menu").classList.add("hidden");
    App.openPage("settings-item");
  }

  function backFromSettingsItem() {
    $("settings-item-page").classList.add("hidden");
    $("settings-page").classList.remove("hidden");
    state.page = "settings";
    $("danger-menu").classList.add("hidden");
    App.persistUI();
  }

  var PROVIDER_TYPES = [
    { type: "llm", label: App.t("LLM Provider（对话）"), note: App.t("模型每行一个：名称,是否启用；调用 <base_url>/chat/completions") },
    { type: "asr", label: App.t("ASR Provider（语音转写）"), note: App.t("示例：name=free-asr，base_url=https://api.siliconflow.cn/v1，model=FunAudioLLM/SenseVoiceSmall，language 留空；调用 <base_url>/audio/transcriptions") },
    { type: "t9n", label: App.t("T9N Provider（翻译，配置占位）"), note: App.t("翻译调用暂未接入，先保存配置：name/base_url/api_key/model") },
    { type: "web", label: App.t("WEB Provider（联网服务）"), note: App.t("model 填接口类型：bocha / tavily / brave / searxng（自建，可不填 Key）；对话里打开「智能搜索」后使用") },
  ];

  var PROVIDER_PLACEHOLDER_TABS = [
    { type: "tts", subtitle: App.t("语音合成（占位）"), empty: App.t("语音合成暂未接入"), icon: "i-speaker" },
  ];
  var PROVIDER_TABS = PROVIDER_TYPES.concat(PROVIDER_PLACEHOLDER_TABS);

  function loadProviders() {
    return Promise.all(PROVIDER_TYPES.map(function (kind) {
      return Promise.all([
        call("config.providers.get", { type: kind.type }),
        call("config.providers.presets", { type: kind.type }),
      ]).then(function (results) {
        return {
          providers: clone((results[0] && results[0].providers) || []),
          presets: clone((results[1] && results[1].presets) || []),
        };
      });
    })).then(function (groups) {
      state.providerDraft = {};
      state.providerPresets = {};
      PROVIDER_TYPES.forEach(function (kind, i) {
        state.providerDraft[kind.type] = groups[i].providers;
        state.providerPresets[kind.type] = groups[i].presets;
      });
      return state.providerDraft;
    });
  }

  function presetFor(type, name) {
    var list = state.providerPresets[type] || [];
    for (var i = 0; i < list.length; i++) if (list[i].name === name) return list[i];
    return null;
  }

  function providerFieldLabel(text) {
    var label = document.createElement("label");
    label.textContent = text;
    return label;
  }

  function providerInput(value, placeholder) {
    var input = document.createElement("input");
    input.className = "field";
    input.type = "text";
    input.value = value || "";
    if (placeholder) input.placeholder = placeholder;
    return input;
  }

  function switchProviderSub(type) {
    state.providerSub = type;
    PROVIDER_TABS.forEach(function (kind) {
      var page = $("provider-subpage-" + kind.type);
      if (page) page.classList.toggle("hidden", kind.type !== type);
    });
    var saveBar = $("provider-save-bar");
    if (saveBar) saveBar.classList.toggle("hidden", type === "tts");
    var tabs = document.querySelectorAll(".provider-subtab");
    for (var i = 0; i < tabs.length; i++) {
      tabs[i].classList.toggle("active", tabs[i].dataset.sub === type);
    }
  }

  var PROVIDER_SUBTITLES = { llm: App.t("对话模型"), asr: App.t("语音识别"), t9n: App.t("翻译（配置占位）"), web: App.t("联网服务（智能搜索用）") };
  var PROVIDER_EMPTY = { llm: App.t("还没有大语言模型供应商"), asr: App.t("还没有语音识别供应商"), t9n: App.t("还没有翻译供应商"), web: App.t("还没有联网服务") };
  var PROVIDER_ICONS = { llm: "i-sparkle", asr: "i-mic", t9n: "i-globe", web: "i-search" };

  function renderProviderForm() {
    var body = $("settings-item-body");
    body.textContent = "";
    var draft = state.providerDraft;

    function statusBadge(item) {
      var configured = !!(item.api_key && item.api_key.trim());
      var badge = document.createElement("span");
      badge.className = "provider-badge " + (configured ? "configured" : "pending");
      badge.textContent = configured ? App.t("已配置") : App.t("待填 Key");
      return badge;
    }

    function infoTag(label, value) {
      var tag = document.createElement("div");
      tag.className = "provider-info-tag";
      var k = document.createElement("span");
      k.className = "provider-info-key";
      k.textContent = label;
      var v = document.createElement("span");
      v.textContent = value || "—";
      tag.appendChild(k);
      tag.appendChild(v);
      return tag;
    }

    function providerCard(item, type, index) {
      var card = document.createElement("div");
      card.className = "provider-card";
      card.dataset.ui = "provider";
      card.dataset.uiKey = item.name || String(index);
      var preset = presetFor(type, item.name);
      var display = (preset && preset.displayName) || item.name || (App.t("供应者 ") + (index + 1));

      var title = document.createElement("div");
      title.className = "provider-card-title";
      var nameWrap = document.createElement("div");
      nameWrap.className = "provider-name-wrap";
      var label = document.createElement("span");
      label.textContent = display;
      nameWrap.appendChild(label);
      nameWrap.appendChild(statusBadge(item));
      title.appendChild(nameWrap);
      var remove = document.createElement("button");
      remove.className = "provider-remove";
      remove.setAttribute("aria-label", App.t("删除该 provider"));
      remove.dataset.ui = "delete";
      remove.innerHTML = '<svg class="icon small"><use href="#i-delete"/></svg>';
      remove.onclick = function () {
        draft[type].splice(index, 1);
        renderProviderForm();
      };
      title.appendChild(remove);
      card.appendChild(title);

      var info = document.createElement("div");
      info.className = "provider-info";
      info.appendChild(infoTag(App.t("接口"), item.base_url));
      var modelText = type === "llm"
        ? (item.models || []).map(function (m) { return m.name; }).join(App.t("、"))
        : (item.model || "");
      info.appendChild(infoTag(type === "web" ? App.t("类型") : App.t("模型"), modelText));
      card.appendChild(info);

      var keySection = document.createElement("div");
      keySection.className = "provider-key-section";
      keySection.appendChild(providerFieldLabel("API Key"));
      var keyWrap = document.createElement("div");
      keyWrap.className = "apikey-row";
      var apiKey = providerInput(item.api_key || "", App.t("填写 API Key"));
      apiKey.type = "password";
      apiKey.dataset.ui = "api-key";
      apiKey.setAttribute("data-ui-secret", "");
      apiKey.oninput = function () { item.api_key = apiKey.value; };
      keyWrap.appendChild(apiKey);

      function iconButton(iconId, label, onClick) {
        var btn = document.createElement("button");
        btn.className = "apikey-icon-btn";
        btn.dataset.ui = iconId.replace(/^i-/, "") + "-key";
        btn.type = "button";
        btn.setAttribute("aria-label", label);
        btn.title = label;
        btn.innerHTML = '<svg class="icon small"><use href="#' + iconId + '"/></svg>';
        btn.onclick = onClick;
        return btn;
      }

      var eyeBtn = iconButton("i-eye", App.t("显示"), function () {
        if (apiKey.type === "password") {
          apiKey.type = "text";
          eyeBtn.querySelector("use").setAttribute("href", "#i-eye-off");
          eyeBtn.title = App.t("隐藏");
        } else {
          apiKey.type = "password";
          eyeBtn.querySelector("use").setAttribute("href", "#i-eye");
          eyeBtn.title = App.t("显示");
        }
      });
      var editBtn = iconButton("i-edit", App.t("编辑"), function () { apiKey.focus(); apiKey.select(); });
      var pasteBtn = iconButton("i-paste", App.t("粘贴"), function () {
        var reading;
        if (window.Agent && window.Agent.getClipboard) {
          reading = nativeCall("getClipboard")().then(function (r) { return r && r.ok ? r.text : null; });
        } else if (navigator.clipboard && navigator.clipboard.readText) {
          reading = navigator.clipboard.readText().catch(function () { return null; });
        } else {
          reading = Promise.resolve(null);
        }
        reading.then(function (text) {
          if (!text) { placeholder(App.t("剪贴板为空或读取失败")); return; }
          confirmAction(
            App.t("确定使用剪贴板信息覆盖密钥？"),
            function () {
              apiKey.value = text;
              item.api_key = apiKey.value;
              placeholder(App.t("已粘贴"));
            },
            App.t("粘贴 API Key"),
            App.t("覆盖"),
          );
        }).catch(function () { placeholder(App.t("粘贴失败")); });
      });
      var copyBtn = iconButton("i-copy", App.t("复制"), function () { App.copyText(apiKey.value); });
      // Copying the key would let a controller move it somewhere readable.
      copyBtn.setAttribute("data-ui-protected", "");

      var actions = document.createElement("div");
      actions.className = "apikey-actions";
      actions.appendChild(editBtn);
      actions.appendChild(eyeBtn);
      actions.appendChild(pasteBtn);
      actions.appendChild(copyBtn);
      keyWrap.appendChild(actions);
      keySection.appendChild(keyWrap);
      card.appendChild(keySection);

      return card;
    }

    function openAdvanced(type) {
      $("provider-type-select").value = type;
      fillProviderJson();
      App.openPanel("settings-panel");
    }

    function startChoosing(type) {
      state.providerChoosing = state.providerChoosing === type ? null : type;
      renderProviderForm();
    }

    function addButton(type) {
      var add = document.createElement("button");
      add.className = "primary provider-add-btn";
      add.dataset.ui = "add-provider";
      add.textContent = App.t("+ 添加供应商");
      add.onclick = function () { startChoosing(type); };
      return add;
    }

    // 子页切换栏（仿云盘）
    var subtabs = document.createElement("div");
    subtabs.id = "provider-subtabs";
    PROVIDER_TABS.forEach(function (kind) {
      var tab = document.createElement("button");
      tab.className = "provider-subtab";
      tab.dataset.ui = "subtab";
      tab.dataset.uiKey = kind.type;
      tab.dataset.sub = kind.type;
      tab.textContent = kind.type.toUpperCase();
      tab.onclick = function () { switchProviderSub(kind.type); };
      subtabs.appendChild(tab);
    });
    body.appendChild(subtabs);

    // 配置类子页容器
    PROVIDER_TYPES.forEach(function (kind) {
      var page = document.createElement("div");
      page.className = "provider-subpage";
      page.id = "provider-subpage-" + kind.type;

      var subhead = document.createElement("div");
      subhead.className = "provider-subhead";
      var subtitle = document.createElement("span");
      subtitle.textContent = PROVIDER_SUBTITLES[kind.type];
      subhead.appendChild(subtitle);
      var advancedLink = document.createElement("button");
      advancedLink.className = "provider-advanced-link";
      advancedLink.dataset.ui = "advanced-json";
      advancedLink.textContent = App.t("高级 JSON");
      advancedLink.onclick = function () { openAdvanced(kind.type); };
      subhead.appendChild(advancedLink);
      page.appendChild(subhead);

      if (state.providerChoosing === kind.type) {
        var chooser = document.createElement("div");
        chooser.className = "provider-chooser";
        var presets = state.providerPresets[kind.type] || [];
        if (!presets.length) chooser.appendChild(document.createTextNode(App.t("暂无可用供应商预设")));
        presets.forEach(function (preset) {
          var option = document.createElement("button");
          option.className = "provider-chooser-item";
          option.dataset.ui = "preset";
          option.dataset.uiKey = preset.name;
          option.textContent = preset.displayName + App.t("（") + preset.model + App.t("）");
          option.onclick = function () {
            var fresh = { name: preset.name, base_url: preset.base_url, api_key: "", model: preset.model };
            if (kind.type === "llm") {
              fresh.models = [{ name: preset.model, fee: "unknown", enabled: true }];
              fresh.reasoning_param = null;
            } else if (kind.type === "asr") {
              fresh.language = preset.language || "";
            }
            draft[kind.type].push(fresh);
            state.providerChoosing = null;
            renderProviderForm();
          };
          chooser.appendChild(option);
        });
        var cancelChoose = document.createElement("button");
        cancelChoose.className = "ghost";
        cancelChoose.dataset.ui = "cancel";
        cancelChoose.textContent = App.t("取消");
        cancelChoose.onclick = function () { state.providerChoosing = null; renderProviderForm(); };
        chooser.appendChild(cancelChoose);
        page.appendChild(chooser);
      } else if (!draft[kind.type].length) {
        var empty = document.createElement("div");
        empty.className = "provider-empty";
        var icon = document.createElement("div");
        icon.className = "provider-empty-icon";
        icon.innerHTML = '<svg class="icon"><use href="#' + PROVIDER_ICONS[kind.type] + '"/></svg>';
        var text = document.createElement("div");
        text.className = "provider-empty-text";
        text.textContent = PROVIDER_EMPTY[kind.type];
        empty.appendChild(icon);
        empty.appendChild(text);
        empty.appendChild(addButton(kind.type));
        page.appendChild(empty);
      } else {
        draft[kind.type].forEach(function (item, i) { page.appendChild(providerCard(item, kind.type, i)); });
        page.appendChild(addButton(kind.type));
      }
      body.appendChild(page);
    });

    PROVIDER_PLACEHOLDER_TABS.forEach(function (kind) {
      var page = document.createElement("div");
      page.className = "provider-subpage";
      page.id = "provider-subpage-" + kind.type;
      var subhead = document.createElement("div");
      subhead.className = "provider-subhead";
      var subtitle = document.createElement("span");
      subtitle.textContent = kind.subtitle;
      subhead.appendChild(subtitle);
      page.appendChild(subhead);
      var empty = document.createElement("div");
      empty.className = "provider-empty";
      var icon = document.createElement("div");
      icon.className = "provider-empty-icon";
      icon.innerHTML = '<svg class="icon"><use href="#' + kind.icon + '"/></svg>';
      var text = document.createElement("div");
      text.className = "provider-empty-text";
      text.textContent = kind.empty;
      empty.appendChild(icon);
      empty.appendChild(text);
      page.appendChild(empty);
      body.appendChild(page);
    });

    // 统一保存按钮（吸底）
    var saveBar = document.createElement("div");
    saveBar.id = "provider-save-bar";
    saveBar.className = "provider-save-bar";
    var save = document.createElement("button");
    save.className = "primary";
    save.dataset.ui = "save";
    // Provider config holds keys and endpoints: only the user saves it.
    save.setAttribute("data-ui-protected", "");
    save.textContent = App.t("保存配置");
    save.onclick = saveProviderForm;
    saveBar.appendChild(save);
    body.appendChild(saveBar);

    switchProviderSub(state.providerSub);
  }

  function fillProviderJson() {
    var type = $("provider-type-select").value;
    $("providers-input").value = JSON.stringify(state.providerDraft[type] || [], null, 2);
  }

  function saveProviderForm() {
    var draft = state.providerDraft;
    var jobs = PROVIDER_TYPES.map(function (kind) {
      var payload = draft[kind.type].filter(function (p) { return p.name && p.name.trim(); });
      return call("config.providers.upsert", { type: kind.type, payload: payload });
    });
    Promise.all(jobs).then(function () {
      setStatus(App.t("配置已保存"), true);
      return loadProviders();
    }).then(function () {
      renderProviderForm();
    }).catch(showError);
  }

  function saveConfig() {
    var type = $("provider-type-select").value;
    var parsed;
    try { parsed = JSON.parse($("providers-input").value); }
    catch (e) { showError(new Error(App.t("JSON 格式错误"))); return; }
    if (!Array.isArray(parsed)) { showError(new Error(App.t("必须是 provider 数组"))); return; }
    call("config.providers.upsert", { type: type, payload: parsed })
      .then(function () {
        setStatus(App.t("配置已保存"), true);
        return loadProviders();
      })
      .then(function () { renderProviderForm(); })
      .catch(showError);
  }

  function loadServing() {
    if (App.config.mode !== "local") return;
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
        setStatus($("serving-enabled").checked ? App.t("对外服务已开启") : App.t("对外服务已关闭"), true);
        loadServing();
      } else if (event.type === "error") showError(new Error(event.error || App.t("操作失败")));
    };
    window.Agent.setServing($("serving-enabled").checked, id);
  }

  App.backFromSettingsItem = backFromSettingsItem;
  App.fillProviderJson = fillProviderJson;
  App.openSettingsItem = openSettingsItem;
  App.openSettingsPage = openSettingsPage;
  App.saveConfig = saveConfig;
  App.toggleServing = toggleServing;
})(window.App = window.App || {});
