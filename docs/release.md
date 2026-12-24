# GitHub Release 发布

源码在 Gitee，GitHub 是镜像。打 `v*` tag 推到 Gitee，镜像同步到 GitHub 后，
Actions 自动构建、签名，并把 APK 上传到该 tag 的 Release（Assets 中的
`app-release.apk`）。

## 一次性配置

### 签名密钥

release APK 用独立的 upload keystore 签名：

```sh
keytool -genkeypair -v -keystore upload.jks -keyalg RSA -keysize 2048 \
  -validity 10000 -alias upload
base64 -w0 upload.jks
```

keystore 不进仓库（`.gitignore` 已忽略 `*.jks`）。它决定了后续所有更新的签名身份：
丢失后无法用同一密钥发布可覆盖安装的版本。

### GitHub Secrets

在 GitHub 仓库 Settings → Secrets and variables → Actions 配置：

| Secret | 值 |
|---|---|
| `KEYSTORE_BASE64` | keystore 的 base64 输出 |
| `KEYSTORE_PASSWORD` | keystore 密码 |
| `KEY_ALIAS` | `upload` |
| `KEY_PASSWORD` | key 密码 |

## 发版

1. 在 `app/build.gradle.kts` 递增 `versionCode` 与 `versionName`，同步 F-Droid 的元数据与变更日志。
2. 打 tag 并推到 Gitee：`git tag vX.Y.Z && git push origin main --tags`。
3. 等镜像同步到 GitHub，Actions 自动构建并创建 Release，APK 出现在 Assets 中。

`versionCode` 与 `versionName` 定义在 `app/build.gradle.kts`，是仓库内唯一的版本来源；
workflow 与 F-Droid 都从该文件读取，构建不依赖环境变量注入。tag 命名为 `v<versionName>`，
`versionCode` 逐版递增；已发布的 tag 不删除、不重打。

## 构建约束

- JDK 固定 17。默认 JDK 27 会让 Kotlin 编译器解析版本字符串失败
  （`IllegalArgumentException: JavaVersion.parse`）。
- SDK 用 runner 预装的 cmdline-tools 安装 `platforms;android-35` 与
  `build-tools;35.0.0`，不依赖 `android-actions/setup-android`：该 action 会执行
  已废弃的 `sdkmanager tools`，导致构建失败。
- 文件改动只在 Gitee 源仓库提交；GitHub 上的直接改动会被镜像同步覆盖。
- Actions 重跑失败任务使用触发时的提交。workflow 文件本身有问题时，推新提交并打新
  tag，靠重跑旧 tag 不会生效。
