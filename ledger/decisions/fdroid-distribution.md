# F-Droid 分发与仓库接口边界

## 决策

本项目把 F-Droid 作为发布与分发通道：应用由 F-Droid 从 git tag 构建并以 F-Droid 自己的密钥签名，仓库内维护提交所需的元数据与构建契约。应用内不内置 F-Droid 客户端，也不把 F-Droid 仓库作为 agent 工具的数据源；架构上为将来消费 F-Droid 仓库预留独立的功能模块边界。

`app/build.gradle.kts` 中的 `versionCode` 与 `versionName` 是仓库内唯一的版本来源，`versionCode` 逐版递增，`versionName` 与 git tag `v<versionName>` 一致；GitHub Actions 与 F-Droid 读取同一来源，构建不依赖外部注入的版本变量。干净检出执行 `./gradlew assembleRelease` 不联网、不依赖仓库外文件。

应用内仓库消费的接口位分三层：仓库源由用户配置的仓库 URL 列表构成，属于受保护的用户设置；索引先验仓库签名，APK 再与索引哈希比对；安装经系统 PackageInstaller 由用户逐次确认。三层独立于 agent RPC 契约、device-link 与远程控制面，受「设置 › 应用 › 功能」的功能开关控制。

## 背景与约束

项目是 MIT 许可的离线优先 Android 客户端，依赖均为自由软件；前端第三方库随仓库入库，构建不联网。主发布由 GitHub Actions 签名后上传到 GitHub Release，F-Droid 则独立从 tag 构建并用自己的密钥签名，两条通道共用同一份源码与版本号，但 APK 签名身份不同。

对话与联网搜索使用用户自选的模型 API 与搜索 API，商店元数据中声明 `NonFreeNet` AntiFeature。应用已有功能开关、受保护控件（`data-ui-protected`）与设置页的组织方式，可作为仓库接口位的宿主。

## 取舍

- 不内置 F-Droid 客户端：本项目的主线是 agent 客户端与 device-link 设备端，包管理与仓库浏览不是主线，内置会带来索引解析、签名密钥库与安装权限的长期维护；独立的 F-Droid 客户端已覆盖该需求。
- 不把 F-Droid 仓库接入 agent 工具：安装 APK 是高影响操作，由模型触发会放大供应链风险。接口位限定为独立模块，不经 `RpcRouter`、device-link 或远程控制面调用。
- 不按 tag 数量推算 `versionCode`：F-Droid 构建不执行 GitHub Actions 的版本注入，按 tag 数量推算会让两条发布通道的版本号分叉，破坏更新链。
- 不引入 Google Play 服务或闭源 SDK：F-Droid 只收录自由依赖，二维码扫描已采用纯 Java 方案，`dependenciesInfo` 已关闭以不在 APK 中写入 Google 加密依赖列表。

## 后果与边界

- 每次发版同步维护 `app/build.gradle.kts` 的版本号、git tag、`fastlane/metadata/android` 中两种语言的变更日志与图片，以及 `docs/fdroid/com.wing.mobileagent.yml` 的 `Builds`、`CurrentVersion`、`CurrentVersionCode` 与 `AntiFeatures`。
- 两条通道的 APK 签名不同，同一设备不能在两条通道间直接覆盖安装；用户身份密钥文件需自行备份后迁移。
- 应用内仓库接口位目前只有边界约定，没有实现。启用前需确定 Android 安装权限与仓库签名校验策略，并补齐功能开关与 `docs/ui.md` 的控件契约。
