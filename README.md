# 秘密花园 · Secret Garden（PICO Spatial 应用）

把"地铁开场"和"秘密花园"连成一个完整体验的 PICO Spatial SDK 6.3.4 Stage 应用（Mixed 模式 + 40 m 天空球，效果接近全沉浸；模拟器里对空中拖拽可整体移动场景）。

```
地铁开场（手绘全景车厢 + 车窗反光 + 双手引导 + 绘本第一章）
   │  轻触第一章文字
   ▼
粒子开场过渡（白色散点聚合成鸟门场景，再交给高斯泼溅）
   ▼
秘密花园（Bird + Creek/Brush 两块常驻 + 摇杆自由行走 + 叶子船 + 拾垃圾变花）
```

## 结构

```
app/src/main/java/com/example/secretgarden/
  Main.kt / platform/          应用入口（唯一 DefaultStage）
  AppStage.kt                  唯一的 SpatialView，统一接收点击
  SceneDirector.kt             挂载/卸载各场景根实体、交叉淡化、按 scenes.json 排序
  SceneConfig.kt               读取 assets/scenes.json
  scenes/subway/               地铁开场（原生重做）
    SubwayScene.kt               全景弧面、绘本、第一章投影与发光文字、时间线
    ReflectionHead.kt            车窗反光人物：按头显偏航/俯仰切 7×3 转面图（左右镜像、交叉淡化+轻缩放）
    HandGuide.kt                 手绘双手 + 动捕骨架引导、对齐锁定、方块碎片飘散
    Geo.kt                       面片/材质/变换小工具
  scenes/intro/ParticleIntro.kt 粒子开场（来自花园源项目）
  scenes/garden/               花园（来自花园源项目，tools/sync_garden.sh 同步）
    GardenScene.kt               本仓库新增：天空球 + 读头显 + 启动 BlockLoader
    BlockLoader.kt ChunkStreamer.kt Glows.kt Interact.kt WalkMap.kt Boat.kt
    LegacyGardenStage.kt         源项目 HomeStage.kt 原样保留（不再作为入口）
app/src/main/assets/
  scenes.json                  场景顺序与各段时长（秒）
  subway/  intro/  garden/     按场景分目录的资源
garden-extra/assets_off/       花园源项目里未打包的 spz（留档，不进 APK）
tools/sync_garden.sh           从花园源目录只读同步资源与代码
tools/sync_subway.sh           从地铁源目录只读同步贴图
docs/CHANGELOG.md  docs/captures/  docs/run_log.txt
```

单个 Stage：SDK 6.3.4 一个应用同时只能开一个 Stage，所以场景切换不调用 openStage/closeStage，
而是由 `SceneDirector` 在同一个 SpatialView 里换根实体（地铁根实体整体淡出后销毁，再挂花园）。

## 地铁开场时间线（`assets/scenes.json` 的 `subway` 段）

| 时刻 | 内容 |
|---|---|
| 0 s | 全景车厢；车窗反光人物随头显转头/低头切换转面图 |
| `handsDelay`=4 s | 视线正前方 46 cm、略低 9 cm 出现手绘双手 + 骨架引导（关节点、骨骼线、指尖方框、角框、扫描线） |
| 双手对齐 | 真实掌心（SDK 手部追踪）距画中手心 < 11 cm 保持约 1 s；模拟器上轻触任一只手模拟对齐（`simAlign` 秒） |
| 锁定 `lockDuration`=1.6 s | 转暖色、角框收拢、指尖方框闪光、"✓ 已对齐" |
| 之后 `shatterDuration` | 手绘手拆成方块碎片，从指尖开始飘散 |
| 锁定后 `bookDelayAfterLock`=9 s | 绘本在正中升起（`bookRise`）、翻开（`bookOpen`） |
| 之后 `holoFade` | 第一章投影（只用池塘插画 `ch1_a.jpg`，无小鸟）+ 光束 + 发光文字 |
| 轻触文字/投影 | 地铁整体淡出（`transition.subwayFadeOut`）→ 粒子开场 → 花园 |

## 花园操作

| 操作 | 效果 |
|---|---|
| 双手在身前交替划水 | 向前走，看向哪里走向哪里；坐船时划船，水里是游泳 |
| 只划左手 / 只划右手 | 左转 / 右转（坐船时转船头） |
| 双手掌心朝外推 | 后退 |
| 走到水边继续向前划 | 跳进水里游泳；游到岸边自动上岸 |
| 伸手捏住垃圾 | 拾起，变成花 |
| 左摇杆（设备支持手柄追踪时） | 向头朝的方向走，0.2 m/s |
| 右摇杆左右 | 原地转 30° |
| A / X，或捏一下叶子船 / 船上方的图标 | 上船 / 下船（4 m 内可上船），船速 1.8 m/s，只能在水面上走 |
| 点垃圾 | 垃圾变成花，按 T2 → T4 → T3 → T1 → T6 → T7 → T5 的顺序提示 |

## 构建与运行

```bash
./gradlew assembleDebug
pico-cli emulator start Pico_Emulator_6_3
pico-cli app install app/build/outputs/apk/debug/app-debug.apk --device emulator-5554
pico-cli app launch com.example.secretgarden --device emulator-5554
```

需要 `local.properties`（`sdk.dir`、`spatial.tools.dir`，不进 git）。

调试开关（放在 `/sdcard/Android/data/com.example.secretgarden/files/` 下）：

- `autoplay`：自动模拟双手对齐、第一章出现 6 s 后自动"轻触"，用于模拟器截图
- `start` 内容为 `garden`：跳过地铁直接进粒子开场/花园
- 花园原有的 `blocks`、`perf`、`at`、`s`、`notour`、`nointro`、`nomesh`、`noglow`、`nointeract` 等照旧有效

## 资产来源与同步

| 场景 | 源 | 同步方式 |
|---|---|---|
| 地铁 | 网页版 `scratch-2026-12-05-8b3afa/assets/`（`index.html` 为行为参考，`SubwayStagePreview/content/SubwayScene.kt` 为布局参考） | `tools/sync_subway.sh`（只同步贴图；代码为原生重做，手动对照移植） |
| 粒子开场 | 花园源 `spatial_load_test/app/src/main/assets/entry_particles.bin` + `content/ParticleIntro.kt` | `tools/sync_garden.sh` |
| 花园 | 花园源 `spatial_load_test/app/src/main/assets/*`、`content/*.kt` | `tools/sync_garden.sh`（改包名、asset 路径加 `garden/` 前缀） |

两个源目录只被读取，从不修改。同步后用 `git diff` 审查，再更新 `docs/CHANGELOG.md` 并提交。

## Git / 补丁

- 大资产（spz/usdz/bin/jpg/png 等）走 Git LFS，见 `.gitattributes`。首次克隆前 `brew install git-lfs && git lfs install`。
- 每个补丁一次提交，提交信息写清楚改了哪个场景；在 `docs/CHANGELOG.md` 记一行。
- 远程仓库：GitHub 私有仓库 zhan43000-ops/pico-secret-garden-app-liz。
