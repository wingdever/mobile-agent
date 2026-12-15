# 本机存储规格

## 1. 概念与边界

### 1.1 专用目录

由用户选定、应用独占绑定的目录，作为本机存储唯一的根。绑定关系持久保存，全应用仅一个。应用不负责新建目录，只绑定用户在系统选择器中选中的目录；重新选择会替换绑定并释放旧 URI 权限。浏览、查看、导入均以该根为起点，通过 SAF（`ACTION_OPEN_DOCUMENT_TREE` + `DocumentFile`）完成。

### 1.2 设备目录

用户设备上现有的多个目录，交由应用统一管理。列表维护绑定关系，可设「当前」、可移除；当前目录支持浏览、查看、导入。每个条目是一个绝对路径，通过「所有文件访问权限」用 File API 直接访问，不依赖 SAF 授权。默认预置条目为 Download。

### 1.3 默认管理目录

设备目录默认预置条目为 Download 本身（公共下载目录 `Environment.getExternalStoragePublicDirectory(DIRECTORY_DOWNLOADS)`），不是其下的子目录。应用通过 File API 直接读取该目录；不将该目录伪装成 SAF 目录树，也不新建任何替代子目录。

## 2. 权限

### 2.1 所有文件访问权限

应用声明 `MANAGE_EXTERNAL_STORAGE`。用 `Environment.isExternalStorageManager()` 检测。进入设备目录页时若未授予，页面顶部常驻授权引导条（说明 + 「去开启」按钮），不让用户在功能缺失状态下无提示地使用；目录列表仍可见。点「去开启」跳 `Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION` 对应本应用的设置页；从设置返回后重新检测，已授权则隐藏引导条。目录条目的会话下拉在未授权时不提供「新建会话」，只提示需先授权。绑定设备目录的会话在新建或打开时先检测授权，未授权不进入会话，切到设备目录页显示引导；授权后用户自行决定下一步，不做自动回跳。

API 30 以下由 `READ_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE` 运行时权限兜底；应用以 targetSdk 35 构建，主路径为 API 30+ 的「所有文件访问权限」。

### 2.2 专用目录权限

专用目录仍走 SAF：绑定时 `takePersistableUriPermission` 持久化读写 URI 权限，重新绑定或解除时 `releasePersistableUriPermission`。该权限与「所有文件访问权限」互不依赖。

## 3. 数据模型

### 3.1 专用目录

持久化在 SharedPreferences `external_storage`：

- `tree_uri`：绑定目录的 tree URI 字符串。
- `root_name`：显示名。

### 3.2 设备目录

同一 SharedPreferences 内新增：

- `managed_initialized`：是否已初始化，防止初始化后被清空误判为首次。
- `managed_entries`：目录条目列表，每项含 `id`（本地生成、稳定）、`path`（绝对路径）、`name`（目录名）。
- `managed_active_id`：当前目录的 `id`。

首次初始化（既无 `managed_initialized` 且 `managed_entries` 为空）时写入 Download 条目并设为当前；此后即使用户移除全部条目也不再自动回填。

### 3.3 路径解析

两类目录分别解析，不混用：

- 专用目录：以 tree URI 为根，按 `/` 分段用 `DocumentFile.findFile` 逐级查找，拒绝 `..` 越界；读取经 `ContentResolver.openInputStream`。
- 设备目录：以 `managed_active_id` 对应条目的绝对路径为根，用 `java.io.File` 逐级拼接，规范化后校验目标仍在根内，拒绝越界；读取经 `FileInputStream`。

两者都产出统一的 `entries`（name/isDirectory/size）与文本读取结果，导入复用现有 workspace 导入链路。

## 4. 接口

### 4.1 Bridge

- `pickStorageDir(callbackId)`：打开 `ACTION_OPEN_DOCUMENT_TREE`，仅用于专用目录；选中后绑定并持久化 URI 权限，回调 `ok` 与目录名。
- `openManageStorageSettings(callbackId)`：跳转「所有文件访问权限」设置页；回调返回检测后的授权状态。

### 4.2 storage.access

`op` 列表：

| op | 参数 | 说明 |
|---|---|---|
| `status` | `scope` | `dedicated` 返回授权状态与目录名；`managed` 返回授权状态、条目列表与当前项 |
| `list` | `scope`, `path` | 列出当前根下目录内容，返回 `entries` |
| `read` | `scope`, `path` | 读取文本，超长截断并返回 `truncated` |
| `import` | `scope`, `path` | 导入到 workspace |
| `managed.browse` | `path` | 从外部存储根（path 为空时）列出子目录，返回 `root` 与 `entries`（含绝对路径） |
| `managed.add` | `path` | 按绝对路径加入条目 |
| `managed.activate` | `id` | 设当前目录 |
| `managed.remove` | `id` | 移除条目 |
| `dedicated.reset` | — | 清除专用目录绑定并释放 URI 权限 |

专用目录的绑定通过 `pickStorageDir` 完成；设备目录的新增通过内置浏览器选路径后调 `managed.add`，不走 SAF。

## 5. 界面

### 5.1 云盘入口

云盘子页切换栏为「应用内存储 / 专用目录 / 设备目录 / SSH / ADB」。

### 5.2 专用目录子页

- 未绑定：状态提示 + 「选择目录」按钮（`pickStorageDir`）。
- 已绑定：显示目录名；目录浏览器（路径栏、返回上级、文件列表、内容查看、导入）；「重新选择」与「解除绑定」按钮。

### 5.3 设备目录子页

- 目录列表：每项显示名称、绝对路径、「当前」标记、移除按钮；点击条目设为当前。首次即含 Download 条目。
- 当前目录浏览器，复用与专用目录相同的浏览、查看、导入控件。
- 「添加目录」按钮：打开内置目录浏览器，从外部存储根起用 File API 浏览，选中目录后调用 `managed.add`。
- 列表为空时显示空态，保留「添加目录」入口。
- 未授权时页面顶部常驻授权引导条（说明 + 「去开启」），目录列表仍可见；会话下拉不提供新建会话，提示需先授权。

## 6. 生命周期

- 专用目录权限随绑定/解绑获取与释放；重启后校验 URI 权限是否仍有效，失效则回到未绑定态。
- 设备目录条目只存路径，不存权限；每次操作前检测「所有文件访问权限」是否仍在，失效则回到解锁态。
- 不申请 `MANAGE_EXTERNAL_STORAGE` 以外的提权；API 30 以下按 2.1 的运行时权限处理。

## 7. 验收

- 专用目录：未绑定时给出提示；选择后持久化，重启仍有效；重新选择释放旧权限；解除绑定后回到未绑定态。
- 设备目录：首次进入即预置 Download 并设为当前；可添加多个目录、切换当前、移除；重启后列表与当前项保持。
- 通过 File API 能浏览、查看 Download 及其子目录，并导入文件到 workspace；路径越界被拒绝。
- 未授予「所有文件访问权限」时进入设备目录页即显示常驻引导条与「去开启」；会话下拉不提供新建会话，绑定设备目录的会话无法进入而切回设备目录页；开启并返回后引导条消失、会话可用。
- 两类目录均可浏览、查看、导入；应用内存储、SSH、ADB 三个子页行为不变。
- 设备目录每个条目可下拉会话表、新建会话；新会话自动绑定该目录 workspace，同一目录多会话共享。
- 绑定 workspace 的会话能用 `fs.*` 工具管理该目录（新建/移动/删除/搜索/统计），路径越界与非空目录删除被拒绝；删除 challenge 显示清单与不可恢复警示，写删逐次审批、读免审。
- 设备目录移除后保留其会话历史，绑定会话提示重新绑定。
