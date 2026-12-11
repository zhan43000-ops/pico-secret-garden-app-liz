#!/usr/bin/env bash
# 从地铁开场源目录【只读】同步贴图到 app/src/main/assets/subway/。源目录不会被修改。
# 代码（scenes/subway/*.kt）是原生重做，不自动覆盖；网页版逻辑有变化时请对照 index.html 手动移植。
set -euo pipefail
SRC="${1:-/Users/zhansitong/Library/Application Support/Claude/scratch-workspaces/e59f2933-e394-4fbd-ad80-5c7121c36a82/8366e229-71ab-4eb2-a802-8aeecc2e982e/scratch-2026-12-05-8b3afa}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DST="$ROOT/app/src/main/assets/subway"
mkdir -p "$DST"
for f in pano.jpg refl_head.png hand_l.png hand_r.png ch1_a.jpg book_cover.jpg book_page1.jpg book_page2.jpg; do
  cp -p "$SRC/assets/$f" "$DST/$f"
done
echo "已同步 $(ls "$DST" | wc -l | tr -d ' ') 个地铁贴图，请用 git diff --stat 审查。"
