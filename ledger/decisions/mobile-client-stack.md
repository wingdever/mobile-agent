# 移动客户端选型

## 决策

移动端只有一个客户端：本仓库的 Kotlin Android 应用，同时承担本地运行时、远程控制面与 device-link 设备端。不建 Flutter 远程控制客户端（原计划的 flutter-agent 仓库取消）。应用采用 Kotlin 极简原生壳：Activity 承载 WebView 自绘 H5，经 JS Bridge 直连运行时，Room 持久化；对外提供运行时时才起前台 Service 与 HTTP。不引入 Compose、PTY、内置浏览器与 MCP stdio。

## 背景与约束

pg-micro 无 Android 二进制；H5 已承担跨端层；WebView、SAF 与前台服务在 Android 原生下是一等公民。远程控制所需的配对、双向 TLS 与会话交给电脑运行已在本应用实现。

## 取舍

- 不采用 Flutter：AI 辅助编码让按平台写原生客户端的成本足够低，跨端框架省下的重复劳动不再抵得上多一门语言（Dart）、多一个仓库和仍需原生平台层的代价；远程控制面也已在本应用里落地，单独再做一个客户端是重复。若以后需要 iOS，按同一套 agent-specs 约定写原生客户端。
- 不采用 Compose：UI 在 H5 中。
- 不采用 Ktor：改用自包含 HTTP 服务，避免在此环境无法验证第三方 API。
- 不采用嵌入式 Node：pg-micro 与原生模块编译构成阻塞。

## 后果与边界

契约由 agent-specs 维护，mobile-agent 不共用代码。agent 路线图 M7.6 的移动控制面由本仓库实现，不再以 M7.5 令牌入口为前置，改用 agent-specs v2 的配对与认证。
