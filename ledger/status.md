# 状态账目

## 当前形态

Android 本地客户端，P1 最小可用版本已实现并与 agent-specs 的协议层对齐，源码位于 `app/src/main`。本机未编译验证，构建需 JDK 17 与 Android SDK 35。Kotlin 实现会话/轮次/step 状态机、provider 注册表、OpenAI 兼容流式调用、fs 工具与权限门控；Room 持久化；自绘 H5 经 WebView 呈现。运行时与渲染端传输可替换：默认经 JS Bridge 直连、无 HTTP 与前台服务，按需可开启 HttpAdapter 对外提供运行时；远端命令面与本地一致。审批采用 challenge，provider 配置经独立命令读写，文件面板保留读取与导入。已用 JDK 17 + Android SDK 35 完成一次 assembleDebug。

## 未决问题

- 目录树授权持久化与批量导出。
- 在设备上验证 Bridge 模式对话与对外服务模式。
- Flutter 客户端的实现形态与仓库落点。
- P2 端侧模型的选型、量化、上下文长度与最低内存门槛。
