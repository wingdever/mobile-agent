# 本机存储改造规划

## 目标

把云盘里原本单一的「本机存储」拆成两个语义清晰、互不依赖的功能：**专用目录**与**设备目录**。两者在访问方式、权限模型、生命周期上完全不同，界面上以平级入口明确区分。应用内存储、SSH、ADB 三个子页行为不变。

## 专用目录

### 语义

用户选一个目录，应用把它绑定为本功能唯一的根，全应用仅一个。应用不新建目录，只绑定用户在系统选择器里选中的目录；重新选择会替换绑定并释放旧权限。浏览、查看、导入都以该根为起点。

### 访问方式与权限

SAF：`ACTION_OPEN_DOCUMENT_TREE` + `DocumentFile` + `ContentResolver`。绑定时 `takePersistableUriPermission` 持久化读写 URI 权限，重新绑定或解除时 `releasePersistableUriPermission`。重启后校验 URI 权限是否仍有效，失效则回到未绑定态。

### 接口

- Bridge `pickStorageDir(callbackId)`：打开 `ACTION_OPEN_DOCUMENT_TREE`，选中后绑定并持久化 URI 权限，回调目录名。
- `storage.access` 的 `status`/`list`/`read`/`import`（scope 为 dedicated），以及 `dedicated.reset`。
- 导入走原生：`storage.access` 的 `import` op 读字节 → workspace。

### 持久化（SharedPreferences `external_storage`）

- `tree_uri`：tree URI 字符串。
- `root_name`：显示名。

## 设备目录

### 语义

用户设备上现有的多个目录交由应用统一管理。列表维护绑定关系，可设「当前」、可移除；当前目录支持浏览、查看、导入。每个条目是一个绝对路径。首次初始化即预置 **Download 本身**（公共下载目录 `Environment.getExternalStoragePublicDirectory(DIRECTORY_DOWNLOADS)`），不是其下的子目录，也不新建任何替代目录。即使用户移除全部条目，也不再自动回填。

### 名称

界面入口与所有用户可见文案统一叫「设备目录」。内部实现标识（`managed.*` op、SharedPreferences 的 `managed_*` key）保持不变，不与用户见面，无需跟着改。

### 访问方式与权限

`MANAGE_EXTERNAL_STORAGE` + File API 直接访问绝对路径，不依赖 SAF 授权，只存路径不存 URI 权限。

- 应用声明 `MANAGE_EXTERNAL_STORAGE`，用 `Environment.isExternalStorageManager()` 检测。
- API 30 以下由 `READ_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE` 运行时权限兜底；主路径为 targetSdk 35 下的「所有文件访问权限」。
- 不申请其他提权。

授权引导：进入设备目录子页时若未授予，页面顶部常驻授权引导条（说明 + 「去开启」），目录列表照常显示预置的 Download，不让用户在功能缺失状态下无提示地使用。「去开启」跳 `Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION` 对应本应用的设置页，返回后重新检测，已授权则隐藏引导条。目录条目的会话下拉未授权时不提供新建会话，只提示需先授权。绑定设备目录的会话在新建或打开时先检测授权，未授权不进入会话、切到设备目录页显示引导，授权后用户自行决定下一步。每次操作前重新检测权限是否仍在，失效则回到引导态。

### 接口

- Bridge `openManageStorageSettings(callbackId)`：跳转「所有文件访问权限」设置页，回调检测后的授权状态。
- `storage.access` 的 `status`/`list`/`read`/`import`（scope 为 managed），以及 `managed.add`（按绝对路径加入）、`managed.activate`（设当前）、`managed.remove`（移除）。
- 新增目录不走 SAF：打开内置目录浏览器，从外部存储根 `/sdcard` 起用 File API 浏览，选中目录后调 `managed.add` 传入绝对路径。
- 导入与专用目录一致，走 `storage.access` 的 `import` op，原生读字节 → workspace。

### 持久化（SharedPreferences `external_storage`）

- `managed_initialized`：是否已初始化，防止初始化后被清空误判为首次。
- `managed_entries`：目录条目列表，每项含 `id`（本地生成、稳定）、`path`（绝对路径）、`name`（目录名）。
- `managed_active_id`：当前目录的 `id`。

## 应用内存储（不变）

`app.storage` 的 `list`/`read`，根为应用私有 `filesDir`，用 `java.io.File` 直接访问，无需额外权限。导入链路不同：前端文件 input 读成 base64 → Bridge `Agent.importFile` → workspace。

## 接口分流与共同点

- RPC 命令分两家：应用内存储用 `app.storage`；专用目录与设备目录共用 `storage.access`，靠 `scope` 参数分流。
- `storage.access` 的 `list`/`read`/`import` 对两类目录产出相同形状：`entries`（name/isDirectory/size）与文本读取结果（content/truncated）。
- 路径解析按 scope 分流、不混用：专用目录以 tree URI 为根用 `DocumentFile.findFile` 逐级查找；设备目录以当前条目的绝对路径为根用 `java.io.File` 拼接，规范化后校验目标仍在根内。两者都拒绝 `..` 越界。

## 关键约束

- 应用 targetSdk 35，Android 11+ 明确禁止 `ACTION_OPEN_DOCUMENT_TREE` 选中 Download 根目录（这正是用户最初遇到的报错）。因此设备目录必须走 `MANAGE_EXTERNAL_STORAGE` + File API，不能靠 SAF 授权拿到 Download 根。
- 界面不承诺直接通过 SAF 绑定 Download 根；系统对该目录的拒绝提示由系统给出，应用只做引导，不绕过。

## 界面

### 云盘入口

子页切换栏由「应用内存储 / 本机存储 / SSH / ADB」调整为「应用内存储 / 专用目录 / 设备目录 / SSH / ADB」。

### 专用目录子页

- 未绑定：状态提示 + 「选择专用目录」按钮（`pickStorageDir`）。
- 已绑定：显示目录名与路径；目录浏览器（路径栏、返回上级、文件列表、内容查看、导入）；「重新选择」与「解除绑定」按钮。

### 设备目录子页

- 目录列表：每项显示名称、绝对路径、「当前」标记、移除按钮；点击条目设为当前。首次即含 Download 条目。
- 当前目录浏览器，复用与专用目录相同的浏览、查看、导入控件。
- 「添加目录」按钮：打开内置目录浏览器（从 `/sdcard` 起，File API），选中目录后调用 `managed.add`。
- 列表为空时显示空态，保留「添加目录」入口。
- 未授权时页面顶部常驻授权引导条（说明 + 「去开启」），目录列表仍可见；会话下拉不提供新建会话，绑定设备目录的会话无法进入。

## 实现改动清单

- `app/src/main/AndroidManifest.xml`：声明 `MANAGE_EXTERNAL_STORAGE`。
- `app/src/main/java/com/wing/mobileagent/rpc/RpcRouter.kt`：`ALLOWED_PARAMS` 中 `storage.access` 白名单从 `op`/`path` 扩为 `op`/`path`/`scope`/`id`；`validate` 的 `when` 分支补新 op 必填参数校验（如 `managed.activate`/`managed.remove` 要求 `id`）；`storageAccess` 按 scope 分流并实现 `managed.*`/`dedicated.reset`。
- `app/src/main/java/com/wing/mobileagent/storage/StorageAccess.kt`：保留 SAF 单根逻辑；新增基于绝对路径的 File API 解析与设备目录条目管理，或另起一个类承载。
- `app/src/main/java/com/wing/mobileagent/bridge/AgentBridge.kt`：`pickStorageDir` 保持；新增 `openManageStorageSettings`。
- `app/src/main/java/com/wing/mobileagent/MainActivity.kt`：目录选择器保持；按需处理的授权状态回传。
- `app/src/main/assets/web/index.html`：云盘子页拆为专用目录与设备目录两个 subpage。
- `app/src/main/assets/web/app.js`：两个子页各自状态与事件，scope 传参，设备目录的常驻授权引导与会话入口拦截。
- 文档同步：`docs/local-storage.md`、`docs/ui.md`、`docs/architecture.md`。

## 验收

- 专用目录：未绑定提示；选择后持久化、重启有效；重新选择释放旧权限；解除绑定回到未绑定态。
- 设备目录：首次进入预置 Download 并设为当前；可添加多个、切换当前、移除；重启后列表与当前项保持；未授权时常驻授权引导条、不提供新建会话、绑定会话无法进入，开启权限后引导条消失且会话可用。
- 两类目录都能浏览、查看 Download 及其子目录并导入到 workspace；路径越界被拒绝。
- 应用内存储、SSH、ADB 三个子页行为不变。
