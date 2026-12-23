// 待办列表与编辑页。
// Part of the H5 app: scripts load in order and share window.App (see index.html).
(function (App) {
  "use strict";
  var $ = App.$, call = App.call, confirmDelete = App.confirmDelete,
    formatRecordTime = App.formatRecordTime, placeholder = App.placeholder,
    showError = App.showError, state = App.state;

  function openTodosPage() {
    App.openPage("todos");
    loadTodos();
  }

  function loadTodos() {
    return call("todo.list", {}).then(function (result) {
      renderTodos((result && result.todos) || []);
    }).catch(function () { renderTodos([]); });
  }

  function closeRevealedTodos() {
    var nodes = document.querySelectorAll(".todos-item.revealed");
    for (var i = 0; i < nodes.length; i++) {
      nodes[i].classList.remove("revealed");
      var inner = nodes[i].querySelector(".todos-item-inner");
      if (inner) inner.style.transform = "";
    }
  }

  function renderTodos(items) {
    var list = $("todos-list");
    list.textContent = "";
    $("todos-empty").classList.toggle("hidden", items.length > 0);
    items.forEach(function (todo) {
      var item = document.createElement("div");
      item.className = "todos-item" + (todo.done ? " done" : "");
      item.dataset.ui = "todo";
      item.dataset.uiKey = String(todo.id);

      var reveal = document.createElement("div");
      reveal.className = "todos-delete-reveal";
      var remove = document.createElement("button");
      remove.className = "todos-reveal-btn";
      remove.setAttribute("aria-label", App.t("删除待办"));
      remove.dataset.ui = "delete";
      remove.innerHTML = '<svg class="icon"><use href="#i-delete"/></svg>';
      remove.onclick = function () {
        confirmDelete(
          App.t("确定删除这条待办吗？此操作不可恢复。"),
          function () {
            call("todo.delete", { id: todo.id }).then(loadTodos).catch(showError);
          },
          App.t("删除待办"),
        );
      };
      reveal.appendChild(remove);

      var inner = document.createElement("div");
      inner.className = "todos-item-inner";
      var row = document.createElement("div");
      row.className = "todos-row";
      var check = document.createElement("button");
      check.className = "todos-check";
      check.setAttribute("aria-label", todo.done ? App.t("取消完成") : App.t("标记完成"));
      check.dataset.ui = "check";
      check.innerHTML = '<svg class="icon small"><use href="#i-todo"/></svg>';
      check.onclick = function (event) {
        event.stopPropagation();
        call("todo.update", { id: todo.id, done: !todo.done }).then(loadTodos).catch(showError);
      };
      var text = document.createElement("div");
      text.className = "todos-text";
      text.textContent = todo.text || "";
      var edit = document.createElement("button");
      edit.className = "todos-edit";
      edit.setAttribute("aria-label", App.t("编辑待办"));
      edit.dataset.ui = "edit";
      edit.innerHTML = '<svg class="icon small"><use href="#i-edit"/></svg>';
      edit.onclick = function (event) { event.stopPropagation(); openTodoEditor(todo.id); };
      row.appendChild(check);
      row.appendChild(text);
      row.appendChild(edit);
      var time = document.createElement("div");
      time.className = "todos-time";
      time.textContent = formatRecordTime(todo.createdAt);
      inner.appendChild(row);
      inner.appendChild(time);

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
          closeRevealedTodos();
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

  function openTodoEditor(id) {
    state.todoEditId = id ? Number(id) : null;
    $("todo-editor-title").textContent = id ? App.t("编辑待办") : App.t("新建待办");
    $("todo-text-input").value = "";
    $("todo-created-label").textContent = App.t("创建于 ") + formatRecordTime(Date.now()) + App.t("（不可修改）");
    if (id) {
      call("todo.get", { id: id }).then(function (result) {
        var todo = result && result.todo;
        if (!todo) return;
        $("todo-text-input").value = todo.text || "";
        $("todo-created-label").textContent = App.t("创建于 ") + formatRecordTime(todo.createdAt) + App.t("（不可修改）");
      }).catch(showError);
    }
    App.openPage("todo-editor");
  }

  function saveTodo() {
    var text = $("todo-text-input").value.trim();
    if (!text) { placeholder(App.t("待办不能为空")); return; }
    var params = { text: text };
    var request = "todo.add";
    if (state.todoEditId) {
      request = "todo.update";
      params.id = state.todoEditId;
    }
    call(request, params).then(function () {
      state.todoEditId = null;
      openTodosPage();
    }).catch(showError);
  }

  App.closeRevealedTodos = closeRevealedTodos;
  App.openTodoEditor = openTodoEditor;
  App.openTodosPage = openTodosPage;
  App.saveTodo = saveTodo;
})(window.App = window.App || {});
