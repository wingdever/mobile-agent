# 应用私有存储布局规格

## 1. 目标

整理应用私有目录 `filesDir` 下的目录与文件组织：provider 配置归入独立目录，内置工作区改为容器结构，文件命名去掉冗余后缀。配置文件内容与格式不变，仅路径变化。

## 2. 目录布局

### 2.1 结构

```
filesDir/
├── providers/
│   ├── llm.json
│   ├── asr.json
│   ├── t9n.json
│   └── web.json
├── permissions.json
├── memory.json
├── workspaces/
│   └── default/
└── voices/
```

### 2.2 各项职责

- `providers/`：LLM、ASR、T9N、WEB 四份 provider 配置，各自顶层为数组，字段与取值不变。`web.json` 是联网工具用的服务（agent-specs v2 `config/web.md`）；曾短暂命名为 `search.json`，启动时若只有旧文件则改名迁移。
- `memory.json`：跨对话记忆（关于用户的简短事实），顶层为数组。
- `permissions.json`：审批状态文件，保持原位。
- `workspaces/`：内置工作区容器，一级子目录代表一个工作区；当前仅有 `default/`，`Workspace` 实例的根指向它。
- `voices/`：录音文件目录，保持原位。

## 3. 代码改动

### 3.1 AppPaths

`app/src/main/java/com/wing/mobileagent/config/AppConfig.kt` 中的 `AppPaths` 按如下定义：

```kotlin
class AppPaths(context: Context) {
    val files: File = context.filesDir
    val providersDir: File = File(files, "providers")
    val llmProvidersFile: File = File(providersDir, "llm.json")
    val asrProvidersFile: File = File(providersDir, "asr.json")
    val t9nProvidersFile: File = File(providersDir, "t9n.json")
    val webProvidersFile: File = File(providersDir, "web.json")
    val memoryFile: File = File(files, "memory.json")
    val permissionsFile: File = File(files, "permissions.json")
    val workspacesRoot: File = File(files, "workspaces/default")
    val voicesDir: File = File(files, "voices")
}
```

保留 `llmProvidersFile` 等属性名，用途语义不变；`workspaceRoot` 更名为 `workspacesRoot`。

### 3.2 RuntimeHost

`app/src/main/java/com/wing/mobileagent/runtime/RuntimeHost.kt` 中 `Workspace` 的构造使用 `paths.workspacesRoot`，其余注入保持原样。

### 3.3 目录创建

- `Workspace` 初始化时调用 `root.mkdirs()`，连带创建 `workspaces/` 与 `default/`。
- `ProviderRegistry` 写文件前调用 `parentFile?.mkdirs()`，连带创建 `providers/`。

因此不需要新增建目录代码。

## 4. 边界与不变量

- 数据库 schema 不变；内置工作区不写入 `workspaces` 表，会话与工作区的关联逻辑不变。
- `permissions.json`、`voices/`、SharedPreferences `external_storage` 不变。
- 不实现工作区的创建、重命名、删除、切换与配套 UI；`workspaces/` 当前只承载 `default/`。
- `fs.read` 仍限定于当前 `Workspace` 根；`app.storage` 仍以整个 `filesDir` 为根，自动适配新布局。
- provider 配置文件的内容与字段不变，仅文件路径变化。

## 5. 文档同步

以下文档统一写成新路径，不保留旧名：

- `arch.md`：概览图 CFG 节点、存储布局章节的图与说明、命令表中 `fs.read` 与 `app.storage` 的描述、provider 配置拆分约束段。
- `docs/architecture.md`：录音文件路径、provider 配置拆分说明、语音表说明中的文件名。
- `docs/usage.md`：配置保存位置说明、LLM 与 ASR 文件名的字段标题。
- `docs/ui.md`：云盘「应用内存储」子页对 `filesDir` 内容的举例。

## 6. 数据迁移

项目开发者已在实际使用应用，`filesDir` 下存在真实数据，本次变更必须保留这些数据。数据迁移由智能代理在代码改动完成、应用进程停止后，通过已连接的设备手动执行；应用代码中不含迁移逻辑。这样既不破坏用户数据，也不为项目引入一次性迁移代码的技术负债。

执行前确认目标位置没有同名文件。前提：debug 包可用 `run-as`；release 包需要 root 权限。

```sh
adb shell run-as com.wing.mobileagent sh -c '
  cd /data/data/com.wing.mobileagent/files || exit 1
  mkdir -p providers workspaces/default
  for pair in "llm-providers.json:llm.json" "asr-providers.json:asr.json" "t9n-providers.json:t9n.json"; do
    src=${pair%%:*}; dst=${pair#*:}
    [ -f "$src" ] && mv "$src" "providers/$dst"
  done
  if [ -d workspace ]; then
    for f in workspace/* workspace/.[!.]*; do
      [ -e "$f" ] && mv "$f" workspaces/default/
    done
    rmdir workspace
  fi
'
```

`permissions.json` 与 `voices/` 无需迁移。

## 7. 验收

- 构建通过：`JAVA_HOME=/opt/android-toolchain/jdk-17 ./gradlew assembleDebug --offline --console=plain`。
- 静态检查：全仓搜索旧路径 `llm-providers.json`、`asr-providers.json`、`t9n-providers.json`、`workspace/`，除本文迁移命令外不再出现。
- 交互验收由用户在设备上完成：应用内存储页可见 `providers/` 与 `workspaces/default/`，provider 配置读写与工作区文件读写正常。
