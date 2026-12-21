#!/usr/bin/env bash
# 下载前端第三方库到 assets/web/vendor/（已入库，F-Droid 从干净检出构建时不联网）。
# 升级版本：改下面的版本号，删掉旧文件，再执行 bash scripts/fetch-vendor.sh，并更新 vendor/README.md
set -euo pipefail
cd "$(dirname "$0")/.."

dest="app/src/main/assets/web/vendor"
mkdir -p "$dest/xterm"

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

fetch "https://cdn.jsdelivr.net/npm/@xterm/xterm@6.0.0/lib/xterm.js" "xterm/xterm.js"
fetch "https://cdn.jsdelivr.net/npm/@xterm/xterm@6.0.0/css/xterm.css" "xterm/xterm.css"
fetch "https://cdn.jsdelivr.net/npm/@xterm/xterm@6.0.0/LICENSE" "xterm/LICENSE"
fetch "https://cdn.jsdelivr.net/npm/@xterm/addon-fit@0.11.0/lib/addon-fit.js" "xterm/addon-fit.js"

echo "[vendor] ready: $dest"
