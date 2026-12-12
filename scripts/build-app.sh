#!/usr/bin/env bash
# 仅做构建：加载系统区工具链环境，运行 assembleDebug。
# 用法：bash /home/wing/Projects/mobile-agent/scripts/build-app.sh

set -euo pipefail

TOOLCHAIN_ROOT=/opt/android-toolchain

if [ ! -f "$TOOLCHAIN_ROOT/env.sh" ]; then
  echo "ERROR: 未找到 $TOOLCHAIN_ROOT/env.sh，请先运行 install-toolchain.sh" >&2
  exit 1
fi

# shellcheck disable=SC1090
source "$TOOLCHAIN_ROOT/env.sh"

cd "$(dirname "${BASH_SOURCE[0]}")/.."

echo "JAVA_HOME=$JAVA_HOME"
echo "ANDROID_HOME=$ANDROID_HOME"
echo "GRADLE_USER_HOME=$GRADLE_USER_HOME"

./gradlew assembleDebug

echo ""
echo "构建产物：$(pwd)/app/build/outputs/apk/debug/app-debug.apk"
