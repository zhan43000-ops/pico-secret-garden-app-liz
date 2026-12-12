#!/usr/bin/env bash
# 从花园源项目【只读】同步到本仓库的 garden / intro 场景。源目录不会被修改。
#   资源：<源>/app/src/main/assets/*      -> app/src/main/assets/garden/   (entry_particles.bin -> assets/intro/)
#         <源>/app/src/assets_off/*       -> garden-extra/assets_off/       (不打包，仅留档)
#   代码：<源>/.../content/*.kt           -> scenes/garden/ (ParticleIntro.kt -> scenes/intro/)
#         改包名、asset 路径加 garden/ 前缀、HomeStage.kt 改名 LegacyGardenStage.kt；
#         ParticleIntro 的时长常量改为 var（由 assets/scenes.json 覆盖）。
# 用法：tools/sync_garden.sh [花园源目录]      之后用 git diff 审查再提交。
set -euo pipefail
SRC="${1:-/Users/zhansitong/Claude Code/pico spacial/spatial_load_test}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
A="$ROOT/app/src/main/assets"; K="$ROOT/app/src/main/java/com/example/secretgarden/scenes"
CONTENT="$SRC/app/src/main/java/com/example/gardenloadtest/p3a91c5e2/content"
[ -d "$CONTENT" ] || { echo "找不到花园源目录: $SRC" >&2; exit 1; }
mkdir -p "$A/garden" "$A/intro" "$ROOT/garden-extra/assets_off" "$K/garden" "$K/intro"

# 资源（rsync 只读取源端；--delete 只作用于本仓库的目标目录）
# bird / creekbrush 两块高斯放到 garden-src/，合并精简后才进 App（见 tools/build_garden_merged.py）；
# garden.spz、blocks.json、sky_dome.jpg、trash0[12].bin、entry_particles.bin 由本仓库生成，不从源端覆盖。
# 源端模型（scene_visible.usdz）改了的话，先用 Blender 跑 tools/sample_garden_meshes.py 更新 garden-src/mesh_pts.npz。
mkdir -p "$ROOT/garden-src"
rsync -a "$SRC/app/src/main/assets/bird.spz" "$SRC/app/src/main/assets/creekbrush.spz" "$ROOT/garden-src/"
rsync -a --delete --exclude entry_particles.bin --exclude bird.spz --exclude creek.spz --exclude brush.spz --exclude creekbrush.spz \
  --exclude blocks.json --exclude garden.spz --exclude sky_dome.jpg --exclude 'trash0[12].bin' "$SRC/app/src/main/assets/" "$A/garden/"
python3 "$ROOT/tools/build_garden_merged.py" && python3 "$ROOT/tools/build_garden_extras.py"
[ -d "$SRC/app/src/assets_off" ] && rsync -a "$SRC/app/src/assets_off/" "$ROOT/garden-extra/assets_off/"

# 代码
conv() { # $1 源文件  $2 目标子包  $3 目标文件名
  sed -E \
    -e "s/^package com\.example\.gardenloadtest\.p3a91c5e2\.content/package com.example.secretgarden.scenes.$2/" \
    -e 's/com\.example\.gardenloadtest\.p3a91c5e2\.content\.ParticleIntro/com.example.secretgarden.scenes.intro.ParticleIntro/' \
    -e 's#"asset://#"asset://garden/#g' \
    -e 's#assets\.open\("entry_particles\.bin"\)#assets.open("intro/entry_particles.bin")#g' \
    -e 's#assets\.open\("([^"/]+)"\)#assets.open("garden/\1")#g' \
    -e 's#assets\.open\("garden/intro/#assets.open("intro/#g' \
    "$1" > "$K/$2/$3"
}
for f in "$CONTENT"/*.kt; do
  b="$(basename "$f")"
  case "$b" in
    ParticleIntro.kt) continue ;;   # 本仓库已重写（按顺序出场、后台线程），不从源端覆盖
    ParticleIntro.old) conv "$f" intro ParticleIntro.kt
      sed -i '' -E 's/^    const val (ASSEMBLE|WINDOW|SPLAT_FADE_START|SPLAT_FADE|POINTS_FADE)( |=)/    var \1\2/' "$K/intro/ParticleIntro.kt"
      grep -q "^import com.example.secretgarden.scenes.garden" "$K/intro/ParticleIntro.kt" || \
        sed -i '' 's/^import android.util.Log$/import android.util.Log\nimport com.example.secretgarden.scenes.garden.*/' "$K/intro/ParticleIntro.kt" ;;
    HomeStage.kt) conv "$f" garden LegacyGardenStage.kt
      sed -i '' 's/^fun HomeStage()/fun LegacyGardenStage()/' "$K/garden/LegacyGardenStage.kt" ;;
    *) conv "$f" garden "$b" ;;
  esac
done
# 花园包内引用 ParticleIntro 需要显式 import
for f in "$K/garden"/*.kt; do
  if grep -q "ParticleIntro" "$f" && ! grep -q "import com.example.secretgarden.scenes.intro.ParticleIntro" "$f"; then
    sed -i '' 's/^import android.util.Log$/import android.util.Log\nimport com.example.secretgarden.scenes.intro.ParticleIntro/' "$f"
  fi
done
# 本仓库对花园代码的补丁（拖拽笼平移花园）；上游改动导致打不上时会报错，需要手动合并
( cd "$ROOT" && git apply --3way patches/garden-drag.patch ) || echo "⚠️ patches/garden-drag.patch 未能自动应用，请手动合并" >&2
echo "同步完成：$(ls "$A/garden" | wc -l | tr -d ' ') 个花园资源，$(ls "$CONTENT" | wc -l | tr -d ' ') 个源文件。请用 git diff 审查。"
