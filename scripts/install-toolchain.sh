#!/usr/bin/env bash
# 安装 Android Kotlin 开发工具链到系统区 /opt/android-toolchain，不做编译。
# 审阅后自行执行：bash /home/wing/Projects/mobile-agent/scripts/install-toolchain.sh
#
# 安装包由脚本从国内镜像下载到 /opt 下临时区，装完即删；不依赖用户区文件。
# 不使用 pacman，不改系统 JDK 与全局 PATH；sudo 仅用于写 /opt。

set -euo pipefail

TOOLCHAIN_ROOT=/opt/android-toolchain
ANDROID_SDK="$TOOLCHAIN_ROOT/android-sdk"
JDK_HOME="$TOOLCHAIN_ROOT/jdk-17"
GRADLE_USER_HOME="$TOOLCHAIN_ROOT/gradle-home"
STAGE="$TOOLCHAIN_ROOT/.stage"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"

say() { printf '\n==> %s\n' "$*"; }
die() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }

[ "$(id -u)" -ne 0 ] || die "请用普通用户执行，脚本在需要时自行调用 sudo。"

fetch() {
  local dest="$1"
  shift
  mkdir -p "$STAGE"
  for url in "$@"; do
    printf '  尝试 %s ... ' "$url"
    if curl -fL --retry 2 -o "$dest" "$url"; then
      echo ok
      return 0
    fi
    echo fail
  done
  die "下载失败：$dest"
}

say "1/6 下载并解压 JDK 17 与 Android cmdline-tools"
sudo install -d -m 755 "$TOOLCHAIN_ROOT" "$ANDROID_SDK/cmdline-tools" "$STAGE"
sudo chown -R "$(id -un):$(id -gn)" "$TOOLCHAIN_ROOT"

if [ ! -x "$JDK_HOME/bin/javac" ]; then
  fetch "$STAGE/jdk17.tar.gz" \
    https://mirrors.huaweicloud.com/openjdk/17.0.2/openjdk-17.0.2_linux-x64_bin.tar.gz \
    https://repo.huaweicloud.com/openjdk/17.0.2/openjdk-17.0.2_linux-x64_bin.tar.gz \
    https://mirrors.tuna.tsinghua.edu.cn/Adoptium/17/jdk/x64/linux/OpenJDK17U-jdk_x64_linux_hotspot_17.0.21.1_2.tar.gz
  mkdir -p "$STAGE/jdk-extract"
  tar -xzf "$STAGE/jdk17.tar.gz" -C "$STAGE/jdk-extract"
  jdk_src="$(find "$STAGE/jdk-extract" -mindepth 1 -maxdepth 1 -type d -print -quit)"
  [ -n "$jdk_src" ] || die "JDK 包解压后未找到目录"
  mv "$jdk_src" "$JDK_HOME"
fi

if [ ! -x "$ANDROID_SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
  fetch "$STAGE/cmdline-tools.zip" \
    https://mirrors.cloud.tencent.com/AndroidSDK/commandlinetools-linux-13114758_latest.zip \
    https://dl.google.com/android/repository/commandlinetools-linux-13114758_latest.zip
  python3 -c 'import zipfile,sys; zipfile.ZipFile(sys.argv[1]).extractall(sys.argv[2])' \
    "$STAGE/cmdline-tools.zip" "$STAGE/cmdline-extract"
  mv "$STAGE/cmdline-extract/cmdline-tools" "$ANDROID_SDK/cmdline-tools/latest"
  chmod +x "$ANDROID_SDK/cmdline-tools/latest/bin/"*
fi

rm -rf "$STAGE"

say "2/6 写入环境文件并校验工具"
cat > "$TOOLCHAIN_ROOT/env.sh" <<EOF
export JAVA_HOME=$JDK_HOME
export ANDROID_HOME=$ANDROID_SDK
export GRADLE_USER_HOME=$GRADLE_USER_HOME
export PATH=\$JAVA_HOME/bin:\$ANDROID_HOME/cmdline-tools/latest/bin:\$ANDROID_HOME/platform-tools:\$PATH
EOF
# shellcheck disable=SC1090
source "$TOOLCHAIN_ROOT/env.sh"
java -version 2>&1 | head -1
javac -version
sdkmanager --version

say "3/6 接受 Android SDK 许可"
set +e
yes | sdkmanager --licenses >/dev/null 2>&1
lic_status=${PIPESTATUS[1]}
set -e
[ "$lic_status" -eq 0 ] || die "sdkmanager --licenses 失败（状态 $lic_status）"

say "4/6 安装 SDK 包（platform-tools / build-tools;34.0.0 / platforms;android-35）"
sdkmanager "platform-tools" "build-tools;34.0.0" "platforms;android-35"

say "5/6 预置 Gradle 8.7 发行版到 wrapper 缓存，绕开 GitHub 慢速下载"
W_HASH=$(python3 - <<'PY'
import hashlib
url = "https://services.gradle.org/distributions/gradle-8.7-bin.zip"
n = int.from_bytes(hashlib.md5(url.encode('utf-8')).digest(), 'big')
digits = '0123456789abcdefghijklmnopqrstuvwxyz'
s = ''
while n:
    n, r = divmod(n, 36)
    s = digits[r] + s
print(s or '0')
PY
)
DIST_DIR="$GRADLE_USER_HOME/wrapper/dists/gradle-8.7-bin/$W_HASH"
mkdir -p "$DIST_DIR"
if [ ! -f "$DIST_DIR/gradle-8.7-bin.zip.ok" ]; then
  got=0
  for url in \
    https://repo.huaweicloud.com/gradle/gradle-8.7-bin.zip \
    https://mirrors.cloud.tencent.com/gradle/gradle-8.7-bin.zip \
    https://services.gradle.org/distributions/gradle-8.7-bin.zip; do
    printf '  尝试 %s ... ' "$url"
    if curl -fL --retry 2 -o "$DIST_DIR/gradle-8.7-bin.zip" "$url"; then
      got=1
      echo ok
      break
    fi
    echo fail
  done
  [ "$got" -eq 1 ] || die "Gradle 8.7 发行版下载失败"
  python3 -c 'import zipfile,sys; zipfile.ZipFile(sys.argv[1]).extractall(sys.argv[2])' \
    "$DIST_DIR/gradle-8.7-bin.zip" "$DIST_DIR"
  chmod +x "$DIST_DIR/gradle-8.7/bin/gradle"
  touch "$DIST_DIR/gradle-8.7-bin.zip.ok"
fi

say "6/6 写入工程本地 SDK 路径"
if [ -f "$PROJECT_DIR/local.properties" ]; then
  echo "  local.properties 已存在，跳过（请手动确认其中的 sdk.dir）"
else
  printf 'sdk.dir=%s\n' "$ANDROID_SDK" > "$PROJECT_DIR/local.properties"
fi

say "安装完成；请接着运行 build-app.sh 进行构建"
