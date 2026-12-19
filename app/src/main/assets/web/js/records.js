// 灵感记忆, 日常记录 and 语音转写 pages.
// Part of the H5 app: scripts load in order and share window.App (see index.html).
(function (App) {
  "use strict";
  // From core.js (loaded first).
  var $ = App.$, call = App.call, confirmDelete = App.confirmDelete,
    formatDuration = App.formatDuration, formatRecordTime = App.formatRecordTime,
    formatTime = App.formatTime, nativeCall = App.nativeCall, placeholder = App.placeholder,
    setStatus = App.setStatus, showError = App.showError, state = App.state;

  function openNotesPage() {
    App.openPage("notes");
    loadNotes();
  }

  function loadNotes() {
    return call("note.list", {}).then(function (result) {
      renderNotes((result && result.notes) || []);
    }).catch(function () { renderNotes([]); });
  }

  function closeRevealedNotes() {
    var nodes = document.querySelectorAll(".notes-item.revealed");
    for (var i = 0; i < nodes.length; i++) {
      nodes[i].classList.remove("revealed");
      var inner = nodes[i].querySelector(".notes-item-inner");
      if (inner) inner.style.transform = "";
    }
  }

  function renderNotes(items) {
    var list = $("notes-list");
    list.textContent = "";
    $("notes-empty").classList.toggle("hidden", items.length > 0);
    items.forEach(function (note) {
      var title = note.title || App.t("未命名记忆");
      var item = document.createElement("div");
      item.className = "notes-item";
      item.dataset.ui = "note";
      item.dataset.uiKey = String(note.id);

      var reveal = document.createElement("div");
      reveal.className = "notes-delete-reveal";
      var remove = document.createElement("button");
      remove.className = "notes-reveal-btn";
      remove.setAttribute("aria-label", App.t("删除笔记"));
      remove.dataset.ui = "delete";
      remove.innerHTML = '<svg class="icon"><use href="#i-delete"/></svg>';
      remove.onclick = function () {
        confirmDelete(
          App.t("确定删除「") + title + App.t("」吗？此操作不可恢复。"),
          function () {
            call("note.delete", { id: note.id }).then(loadNotes).catch(showError);
          },
          App.t("删除灵感记忆"),
        );
      };
      reveal.appendChild(remove);

      var inner = document.createElement("div");
      inner.className = "notes-item-inner";
      var heading = document.createElement("div");
      heading.className = "notes-title";
      heading.textContent = title;
      var edit = document.createElement("button");
      edit.className = "notes-edit";
      edit.setAttribute("aria-label", App.t("编辑笔记"));
      edit.dataset.ui = "edit";
      edit.innerHTML = '<svg class="icon small"><use href="#i-edit"/></svg>';
      edit.onclick = function (event) { event.stopPropagation(); openNoteEditor(note.id); };
      heading.appendChild(edit);
      var content = document.createElement("div");
      content.className = "notes-content";
      content.textContent = note.description || "";
      var date = document.createElement("div");
      date.className = "notes-date";
      date.textContent = App.t("记录于 ") + formatTime(note.createdAt) + App.t(" · 修改于 ") + formatTime(note.updatedAt);
      inner.appendChild(heading);
      inner.appendChild(content);
      inner.appendChild(date);

      var startX = 0, startY = 0, baseX = 0, dragging = false, decided = false;
      item.addEventListener("touchstart", function (event) {
        if (event.touches.length !== 1) return;
        startX = event.touches[0].clientX;
        startY = event.touches[0].clientY;
        baseX = item.classList.contains("revealed") ? -64 : 0;
        dragging = true;
        decided = false;
      }, { passive: true });
      item.addEventListener("touchmove", function (event) {
        if (!dragging || event.touches.length !== 1) return;
        var dx = event.touches[0].clientX - startX;
        var dy = event.touches[0].clientY - startY;
        if (!decided) {
          if (Math.abs(dx) < 8 && Math.abs(dy) < 8) return;
          if (Math.abs(dy) > Math.abs(dx)) { dragging = false; return; }
          decided = true;
          closeRevealedNotes();
        }
        if (event.cancelable) event.preventDefault();
        var x = Math.max(-64, Math.min(0, baseX + dx));
        inner.style.transition = "none";
        inner.style.transform = "translateX(" + x + "px)";
      }, { passive: false });
      function finishSwipe() {
        if (!dragging) return;
        dragging = false;
        inner.style.transition = "";
        var match = /translateX\((-?\d+)px\)/.exec(inner.style.transform);
        var x = match ? Number(match[1]) : (item.classList.contains("revealed") ? -64 : 0);
        if (x <= -32) {
          item.classList.add("revealed");
          inner.style.transform = "translateX(-64px)";
        } else {
          item.classList.remove("revealed");
          inner.style.transform = "";
        }
      }
      item.addEventListener("touchend", finishSwipe);
      item.addEventListener("touchcancel", finishSwipe);

      item.appendChild(reveal);
      item.appendChild(inner);
      list.appendChild(item);
    });
  }

  function openNoteEditor(id) {
    state.noteEditId = id || null;
    $("note-editor-title").textContent = id ? App.t("编辑笔记") : App.t("新建笔记");
    $("note-title-input").value = "";
    $("note-description-input").value = "";
    if (id) {
      call("note.get", { id: id }).then(function (result) {
        var note = result && result.note;
        if (!note) return;
        $("note-title-input").value = note.title || "";
        $("note-description-input").value = note.description || "";
      }).catch(showError);
    }
    App.openPage("note-editor");
  }

  function saveNote() {
    var title = $("note-title-input").value.trim();
    var description = $("note-description-input").value.trim();
    if (!description) { placeholder(App.t("内容不能为空")); return; }
    var params = { title: title || App.t("未命名记忆"), description: description };
    var request = "note.create";
    if (state.noteEditId) {
      request = "note.update";
      params.id = state.noteEditId;
    }
    call(request, params).then(function () {
      openNotesPage();
    }).catch(showError);
  }

  function openRecordsPage() {
    App.openPage("records");
    loadRecords();
  }

  function loadRecords() {
    return call("record.list", {}).then(function (result) {
      renderRecords((result && result.records) || []);
    }).catch(function () { renderRecords([]); });
  }

  function closeRevealedRecords() {
    var nodes = document.querySelectorAll(".records-item.revealed");
    for (var i = 0; i < nodes.length; i++) {
      nodes[i].classList.remove("revealed");
      var inner = nodes[i].querySelector(".records-item-inner");
      if (inner) inner.style.transform = "";
    }
  }

  function renderRecords(items) {
    var list = $("records-list");
    list.textContent = "";
    $("records-empty").classList.toggle("hidden", items.length > 0);
    items.forEach(function (record) {
      var item = document.createElement("div");
      item.className = "records-item";
      item.dataset.ui = "record";
      item.dataset.uiKey = String(record.id);

      var reveal = document.createElement("div");
      reveal.className = "records-delete-reveal";
      var remove = document.createElement("button");
      remove.className = "records-reveal-btn";
      remove.setAttribute("aria-label", App.t("删除记录"));
      remove.dataset.ui = "delete";
      remove.innerHTML = '<svg class="icon"><use href="#i-delete"/></svg>';
      remove.onclick = function () {
        confirmDelete(
          App.t("确定删除这条记录吗？此操作不可恢复。"),
          function () {
            call("record.delete", { id: record.id }).then(loadRecords).catch(showError);
          },
          App.t("删除日常记录"),
        );
      };
      reveal.appendChild(remove);

      var inner = document.createElement("div");
      inner.className = "records-item-inner";
      var heading = document.createElement("div");
      heading.className = "records-heading";
      var time = document.createElement("span");
      time.className = "records-time";
      time.textContent = formatRecordTime(record.time);
      var edit = document.createElement("button");
      edit.className = "records-edit";
      edit.setAttribute("aria-label", App.t("编辑记录"));
      edit.dataset.ui = "edit";
      edit.innerHTML = '<svg class="icon small"><use href="#i-edit"/></svg>';
      edit.onclick = function (e) { e.stopPropagation(); openRecordEditor(record.id); };
      heading.appendChild(time);
      heading.appendChild(edit);
      var content = document.createElement("div");
      content.className = "records-content";
      content.textContent = record.event || "";
      inner.appendChild(heading);
      inner.appendChild(content);

      var startX = 0, startY = 0, baseX = 0, dragging = false, decided = false;
      item.addEventListener("touchstart", function (event) {
        if (event.touches.length !== 1) return;
        startX = event.touches[0].clientX;
        startY = event.touches[0].clientY;
        baseX = item.classList.contains("revealed") ? -64 : 0;
        dragging = true;
        decided = false;
      }, { passive: true });
      item.addEventListener("touchmove", function (event) {
        if (!dragging || event.touches.length !== 1) return;
        var dx = event.touches[0].clientX - startX;
        var dy = event.touches[0].clientY - startY;
        if (!decided) {
          if (Math.abs(dx) < 8 && Math.abs(dy) < 8) return;
          if (Math.abs(dy) > Math.abs(dx)) { dragging = false; return; }
          decided = true;
          closeRevealedRecords();
        }
        if (event.cancelable) event.preventDefault();
        var x = Math.max(-64, Math.min(0, baseX + dx));
        inner.style.transition = "none";
        inner.style.transform = "translateX(" + x + "px)";
      }, { passive: false });
      function finishSwipe() {
        if (!dragging) return;
        dragging = false;
        inner.style.transition = "";
        var match = /translateX\((-?\d+)px\)/.exec(inner.style.transform);
        var x = match ? Number(match[1]) : (item.classList.contains("revealed") ? -64 : 0);
        if (x <= -32) {
          item.classList.add("revealed");
          inner.style.transform = "translateX(-64px)";
        } else {
          item.classList.remove("revealed");
          inner.style.transform = "";
        }
      }
      item.addEventListener("touchend", finishSwipe);
      item.addEventListener("touchcancel", finishSwipe);

      item.appendChild(reveal);
      item.appendChild(inner);
      list.appendChild(item);
    });
  }

  function openRecordEditor(id) {
    state.recordEditId = id ? Number(id) : null;
    $("record-editor-title").textContent = id ? App.t("编辑记录") : App.t("新建记录");
    $("record-event-input").value = "";
    $("record-time-label").textContent = App.t("记录于 ") + formatRecordTime(Date.now()) + App.t("（不可修改）");
    if (id) {
      call("record.get", { id: id }).then(function (result) {
        var record = result && result.record;
        if (!record) return;
        $("record-event-input").value = record.event || "";
        $("record-time-label").textContent = App.t("记录于 ") + formatRecordTime(record.time) + App.t("（不可修改）");
      }).catch(showError);
    }
    App.openPage("record-editor");
  }

  function saveRecord() {
    var event = $("record-event-input").value.trim();
    if (!event) { placeholder(App.t("事件不能为空")); return; }
    var params = { event: event };
    var request = "record.add";
    if (state.recordEditId) {
      request = "record.update";
      params.id = state.recordEditId;
    }
    call(request, params).then(function () {
      state.recordEditId = null;
      openRecordsPage();
    }).catch(showError);
  }

  function openVoicePage() {
    App.openPage("voice");
    loadVoiceList();
  }

  function loadVoiceList() {
    return call("voice.list", {}).then(function (result) {
      renderVoiceList((result && result.records) || []);
    }).catch(function () { renderVoiceList([]); });
  }

  function closeRevealedVoices() {
    var nodes = document.querySelectorAll(".voice-item.revealed");
    for (var i = 0; i < nodes.length; i++) {
      nodes[i].classList.remove("revealed");
      var inner = nodes[i].querySelector(".voice-item-inner");
      if (inner) inner.style.transform = "";
    }
  }

  function renderVoiceList(items) {
    var list = $("voice-list");
    list.textContent = "";
    $("voice-empty").classList.toggle("hidden", items.length > 0);
    $("voice-export-all-btn").disabled = items.length === 0;
    items.forEach(function (record) {
      var item = document.createElement("div");
      item.className = "voice-item";
      item.dataset.ui = "voice";
      item.dataset.uiKey = String(record.id);

      var reveal = document.createElement("div");
      reveal.className = "voice-delete-reveal";
      var remove = document.createElement("button");
      remove.className = "voice-reveal-btn";
      remove.setAttribute("aria-label", App.t("删除录音"));
      remove.dataset.ui = "delete";
      remove.innerHTML = '<svg class="icon"><use href="#i-delete"/></svg>';
      remove.onclick = function () {
        confirmDelete(
          App.t("确定删除这条录音吗？音频与文本将被一并删除，不可恢复。"),
          function () {
            call("voice.delete", { id: record.id }).then(loadVoiceList).catch(showError);
          },
          App.t("删除录音"),
        );
      };
      reveal.appendChild(remove);

      var inner = document.createElement("div");
      inner.className = "voice-item-inner";
      var preview = record.correctedText || record.rawText || App.t("未转写");
      var head = document.createElement("div");
      head.className = "voice-item-head";
      head.textContent = formatTime(record.createdAt) + " · " + formatDuration(record.durationMs);
      var body = document.createElement("div");
      body.className = "voice-item-preview";
      body.textContent = preview;
      inner.appendChild(head);
      inner.appendChild(body);

      var startX = 0, startY = 0, baseX = 0, dragging = false, decided = false;
      item.addEventListener("touchstart", function (event) {
        if (event.touches.length !== 1) return;
        startX = event.touches[0].clientX;
        startY = event.touches[0].clientY;
        baseX = item.classList.contains("revealed") ? -64 : 0;
        dragging = true;
        decided = false;
      }, { passive: true });
      item.addEventListener("touchmove", function (event) {
        if (!dragging || event.touches.length !== 1) return;
        var dx = event.touches[0].clientX - startX;
        var dy = event.touches[0].clientY - startY;
        if (!decided) {
          if (Math.abs(dx) < 8 && Math.abs(dy) < 8) return;
          if (Math.abs(dy) > Math.abs(dx)) { dragging = false; return; }
          decided = true;
          closeRevealedVoices();
        }
        if (event.cancelable) event.preventDefault();
        var x = Math.max(-64, Math.min(0, baseX + dx));
        inner.style.transition = "none";
        inner.style.transform = "translateX(" + x + "px)";
      }, { passive: false });
      function finishSwipe() {
        if (!dragging) return;
        dragging = false;
        inner.style.transition = "";
        var match = /translateX\((-?\d+)px\)/.exec(inner.style.transform);
        var x = match ? Number(match[1]) : (item.classList.contains("revealed") ? -64 : 0);
        if (x <= -32) {
          item.classList.add("revealed");
          inner.style.transform = "translateX(-64px)";
        } else {
          item.classList.remove("revealed");
          inner.style.transform = "";
        }
      }
      item.addEventListener("touchend", finishSwipe);
      item.addEventListener("touchcancel", finishSwipe);

      inner.dataset.ui = "open";
      inner.onclick = function () {
        if (item.classList.contains("revealed")) { closeRevealedVoices(); return; }
        openVoiceDetail(record.id);
      };

      item.appendChild(reveal);
      item.appendChild(inner);
      list.appendChild(item);
    });
  }

  function openVoiceDetail(id) {
    state.voiceDetailId = id;
    state.currentItem = String(id);
    state.voicePlaying = false;
    $("voice-corrected-input").value = "";
    $("voice-raw-text").textContent = "";
    $("voice-duration").textContent = "";
    $("voice-retry-row").classList.add("hidden");
    $("voice-play-btn").textContent = App.t("播放");
    call("voice.get", { id: id }).then(function (result) {
      var record = result && result.record;
      if (!record) return;
      $("voice-raw-text").textContent = record.rawText || App.t("（无原始转录）");
      $("voice-corrected-input").value = record.correctedText || "";
      $("voice-duration").textContent = App.t("时长 ") + formatDuration(record.durationMs);
      $("voice-retry-row").classList.toggle("hidden", record.status !== "error");
    }).catch(showError);
    App.openPage("voice-detail");
  }

  function saveVoiceDetail() {
    var id = state.voiceDetailId;
    if (!id) return;
    var text = $("voice-corrected-input").value;
    call("voice.update", { id: id, correctedText: text }).then(function () {
      placeholder(App.t("已保存"));
    }).catch(showError);
  }

  function retryVoiceDetail() {
    var id = state.voiceDetailId;
    if (!id) return;
    call("voice.transcribe", { id: id }).then(function (result) {
      var record = result && result.record;
      if (!record) return;
      $("voice-raw-text").textContent = record.rawText || App.t("（无原始转录）");
      $("voice-corrected-input").value = record.correctedText || "";
      $("voice-retry-row").classList.toggle("hidden", record.status !== "error");
    }).catch(showError);
  }

  function toggleVoicePlay() {
    if (state.voicePlaying) {
      if (window.Agent && window.Agent.stopAudio) window.Agent.stopAudio();
      state.voicePlaying = false;
      $("voice-play-btn").textContent = App.t("播放");
      return;
    }
    if (!state.voiceDetailId) return;
    call("voice.get", { id: state.voiceDetailId }).then(function (result) {
      var record = result && result.record;
      if (!record) return;
      return nativeCall("playAudio")(record.audioPath).then(function () {
        state.voicePlaying = false;
        $("voice-play-btn").textContent = App.t("播放");
      });
    }).then(function () {
      if (!state.voicePlaying) {
        state.voicePlaying = true;
        $("voice-play-btn").textContent = App.t("停止");
      }
    }).catch(showError);
  }

  function exportVoiceRecords(ids) {
    if (!window.Agent || !window.Agent.exportVoice) { placeholder(App.t("当前环境不支持导出")); return; }
    nativeCall("exportVoice")(JSON.stringify(ids)).then(function (result) {
      if (result && result.cancelled) placeholder(App.t("已取消导出"));
      else if (result && result.ok) setStatus(App.t("已导出 ") + (result.name || App.t("导出文件")), true);
    }).catch(showError);
  }

  function deleteVoiceDetail() {
    var id = state.voiceDetailId;
    if (!id) return;
    confirmDelete(App.t("确定删除这条录音吗？音频与文本将被一并删除，不可恢复。"), function () {
      if (state.voicePlaying && window.Agent && window.Agent.stopAudio) window.Agent.stopAudio();
      call("voice.delete", { id: id }).then(function () {
        App.closePage();
        openVoicePage();
      }).catch(showError);
    }, App.t("删除录音"));
  }

  function backFromVoiceDetail() {
    if (state.voicePlaying && window.Agent && window.Agent.stopAudio) window.Agent.stopAudio();
    state.voicePlaying = false;
    openVoicePage();
  }

  App.backFromVoiceDetail = backFromVoiceDetail;
  App.closeRevealedNotes = closeRevealedNotes;
  App.closeRevealedRecords = closeRevealedRecords;
  App.closeRevealedVoices = closeRevealedVoices;
  App.deleteVoiceDetail = deleteVoiceDetail;
  App.exportVoiceRecords = exportVoiceRecords;
  App.openNoteEditor = openNoteEditor;
  App.openNotesPage = openNotesPage;
  App.openRecordEditor = openRecordEditor;
  App.openRecordsPage = openRecordsPage;
  App.openVoiceDetail = openVoiceDetail;
  App.openVoicePage = openVoicePage;
  App.retryVoiceDetail = retryVoiceDetail;
  App.saveNote = saveNote;
  App.saveRecord = saveRecord;
  App.saveVoiceDetail = saveVoiceDetail;
  App.toggleVoicePlay = toggleVoicePlay;
})(window.App = window.App || {});
