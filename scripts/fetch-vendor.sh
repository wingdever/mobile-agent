#!/usr/bin/env bash
# 下载前端第三方库到 assets/web/vendor/。该目录被 .gitignore 忽略，不占仓库空间。
# 首次构建或换机后执行：bash scripts/fetch-vendor.sh
set -euo pipefail
cd "$(dirname "$0")/.."

dest="app/src/main/assets/web/vendor"
mkdir -p "$dest"

fetch() {
  local url="$1" name="$2"
  if [ -f "$dest/$name" ]; then
    echo "[vendor] skip $name (exists)"
    return
  fi
  echo "[vendor] fetching $name"
  curl -fsSL --max-time 180 "$url" -o "$dest/$name"
}

fetch "https://cdn.jsdelivr.net/npm/marked@18.1.2/lib/marked.umd.js" "marked.umd.js"
fetch "https://cdn.jsdelivr.net/npm/dompurify@3.4.17/dist/purify.min.js" "purify.min.js"
fetch "https://cdn.jsdelivr.net/npm/mermaid@10.9.1/dist/mermaid.min.js" "mermaid.min.js"

echo "[vendor] ready: $dest"
