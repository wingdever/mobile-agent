# 移动客户端选型

## 决策

移动端有两类客户端：Kotlin 本地客户端先行，Flutter 远程控制客户端随后。本地客户端采用 Kotlin 极简原生壳：Activity 承载 WebView 自绘 H5，前台 Service 运行自包含 loopback HTTP 服务，Room 持久化；不引入 Compose、JS Bridge、PTY、内置浏览器与 MCP stdio。

## 背景与约束

pg-micro 无 Android 二进制；H5 已承担跨端层；WebView、SAF 与前台服务在 Android 原生下是一等公民。

## 取舍

- 不把 Flutter 作为首个客户端：会引入 Dart 且仍需 Kotlin 平台层。
- 不采用 Compose：UI 在 H5 中。
- 不采用 Ktor：改用自包含 HTTP 服务，避免在此环境无法验证第三方 API。
- 不采用嵌入式 Node：pg-micro 与原生模块编译构成阻塞。

## 后果与边界

契约由 agent-specs 维护，mobile-agent 不共用代码。Flutter 客户端的形态与仓库落点尚未确定。
