# device-link 实现规划

mobile-agent 端实现设备互联。本规划只管手机侧代码落地与验证；桌面侧实现见 agent 的账目，规格演进见 agent-specs 的账目。

## 当前阶段

协议层、命令层、adb 通道 TCP server 已实现并编译通过；经 adb forward 与桌面端到端联通，握手成功，桌面可读到本机的 `device.info` 与 provider 配置。

## 链路

手机 app 在 loopback TCP 端口监听，桌面经 `adb forward tcp:<local> tcp:<phone>` 连入，跑 device-link 帧协议。`DeviceLinkTcpServer` 复用 `DeviceProtocol`（长度前缀分帧）与 `DeviceCommandRouter`，手机为被动 responder（应答 `hello`）。采用 adb 通道是因本机（LineageOS / Redmi K30S Ultra）不执行 AOA accessory 切换。

## 前置依赖

- 手机开启 USB 调试；adb 可连接。
- 应用需处于运行状态以维持 TCP 监听。

## 任务

- 协议与命令：`DeviceProtocol` 帧编解码；`DeviceCommandRouter` 独立命令面（`device.info`、`device.config.providers.get/upsert/sync`），复用 `ProviderRegistry`。
- 链路：`DeviceLinkTcpServer` 在 loopback 监听，收帧→路由→回帧；MainActivity 启动时拉起。
- 文件：`device.fs.*`（list/read/write/remove + readChunk/writeChunk）带 `root` 参数，四根与 mobile-agent 文件组织对齐：`app`（filesDir）、`dedicated`（SAF 绑定目录树，DocumentFile/ContentResolver）、`managed`（设备目录集合的当前项）、`db`（`databases/` 只读导出 `agent.db`）。`device.storage.status`/`activate` 查询状态与切换 managed 当前项。二进制走 base64 分片，单片 ≤48KiB 受 64KiB 帧上限约束（见 `agent-specs/docs/v1/device-link/files.md`）。
- UI：`device.ui.tree`/`act` 读本 App 的 H5 DOM 树并做语义操作（经 `H5UiBridge` + `device-ui.js`，无需无障碍权限）。

## 约束

- 命令面独立于 ui-core RPC，不进 `RpcRegistry` 登记的命令集。
- 文件边界按 `root` 分四根，各根拒绝解析到本根之外；`dedicated` 未绑定时报错，`managed` 未设当前项时报错；`db` 根仅读，写命令返回错误。
- 协议帧与事件形状按 agent-specs v2 device-link 对齐。

## 验收

- 构建与静态检查通过，完成一次 assembleDebug。
- 契约单测覆盖命令参数与结果、三类信封帧、事件类型、UI 树字段的关键形状。
- 真机交互由用户验收：已确认经 adb 通道握手，桌面可读到本机 device.info 与 provider 配置。
