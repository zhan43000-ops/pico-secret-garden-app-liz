# 秘密花园 · Mini Garden

![秘密花园 · Mini Garden 主视觉](docs/media/key-visual.jpg)

> 一节普通的通勤列车，一本突然出现的绘本，带你走进一座只属于你的秘密花园，再把花园里收获的美好，带回真实的生活。

## 作品简介

主人公和往常一样，坐在下班的列车上，耳边是车厢的轰鸣，窗外的隧道一闪而过。一本名为《秘密花园》的绘本忽然在眼前打开，两章故事由此展开。

### 第一章 · 走进秘密花园（全沉浸）

- **夜间列车：** 手绘的全景车厢环绕四周，车窗映出戴着头显的"你"。伸出双手对准画中的手，双手锁定后，车厢碎成光片散去，绘本缓缓升起。
- **粒子开场：** 轻触第一章文字后，无数光点从空中聚拢，一点点拼成整座花园，再变成真实可行走的场景。
- **秘密花园：** 在溪流、鸟鸣、钢琴和颂钵声中漫步。双手交替摆动就能往前走；坐上叶子船，双手划桨顺流而下。
- **拾起垃圾，花朵绽放：** 花园里散落着塑料瓶、塑料盒，捏一下就能拾起，原地会长出一束花，整座花园一共可以收获 7 束花。
- **回到列车：** 全部拾完后，字幕提示"列车即将到站"。捏一下回到列车，或者摆摆手再逛一会儿。

### 第二章 · 常常期待，有时收获（增强现实）

- **白天列车：** 回到洒满阳光的列车，窗外风声呼呼，风铃清脆，手里多了一束在花园里收获的花。轻触第二章，故事从绘本走进你身边的真实房间。
- **把花分享到现实里：** 应用识别你所在房间的桌面、床、墙面和地面。
  - 左手捏起一朵花抛出去，落在哪里，哪里就长出一丛花；
  - 轻轻松手，一枝花就插在原处，比如杯子里、屏幕上沿；
  - 右手甩动整束花，一次撒出好几朵。
- **小小的喜悦：** 每次种下花，花上方都会冒出一个开心的表情，伴着一声轻快的钢琴重音。
- **通往花园的漩涡：** 种下几丛花后，房间角落会打开一个花瓣漩涡，越走近，越能听见花园的声音。捏一下就能回到秘密花园，第二章种下的花也会一直留在房间里。

### 捡垃圾教程 · 找不到、捡不起来时看这里

和现实世界一样，把垃圾丢掉是一件非常容易的事，把它捡起来却不是，所以拾取的过程可能会有一点麻烦（之后我们也会继续优化手势交互）。也希望老师们都能把 7 件垃圾找到、捡起，收获美丽的花束，解锁故事的第二章 🫶 感恩！

**教程视频**（约 54 秒、22 MB，点击图片下载观看）：

[![捡垃圾教程视频](docs/media/litter-tutorial-cover.jpg)](https://github.com/zhan43000-ops/pico-secret-garden-app-liz/raw/main/docs/media/litter-tutorial.mp4)

**位置指引**：下图标出了每一件垃圾的位置和实拍样子，数字是推荐的拾取顺序。捡的时候请先走到垃圾跟前（它上方有一团暖色光晕），用手的射线对准它再捏一下；或者直接把手伸到它上方约 35 cm 内捏一下。没反应的话多试几次，换一只手，或者再靠近一点。

![花园里的七件垃圾 · 位置指引](docs/media/litter-guide.png)

## 团队介绍

我们是一支跨专业的大学生团队，成员来自环境设计、国画和舞台灯光三个专业：

- **詹思彤（队长）· 环境设计：** 负责空间叙事与场景规划、花园空间布局和交互动线。
- **邹铭恩 · 国画：** 负责原画与手绘，包括车厢全景、人物、绘本插画，以及应用图标。
- **姚子艺 · 舞台灯光：** 负责光影氛围与情绪节奏，包括车厢明暗、粒子光效、白天与夜晚的转换。

我们希望把各自专业里对"空间"、"笔墨"和"光"的理解，带进空间计算这个新媒介。

## 项目亮点

### 01 创新

- **两种空间体验连成一个故事：** 第一章全沉浸，走进虚构的花园；第二章增强现实，把花带回真实的房间，从"逃离日常"走向"点亮日常"。
- **世界模型构建场景：** 秘密花园由 World Labs 世界模型生成，再用高斯泼溅呈现，用很小的团队做出了大尺度、可自由行走的自然场景。
- **以真实空间为画布：** 第二章识别真实房间的平面和网格，花会长在你的桌上、床上和杯子里。

### 02 界面视觉

- **以手绘原画为底：** 除秘密花园开头场景（已获原作者二次创作授权）外(这里vibe lab简介上有点写错了地铁场景是我们自己画的秘密花园开场一个场景是基于原画作者二创的），所有场景和角色都由团队成员原创设计、手绘完成。统一的绿灰色调营造出通勤的静谧感。
- **光的叙事：** 夜间列车偏冷偏暗，白天列车阳光柔和，粒子聚合、花朵绽放的光点动画贯穿全程。

### 03 交互体验

- **原创剧本，多个环节一气呵成：** 故事为团队原创剧本，剧情和章节都由我们自己设计。体验由夜间列车、粒子开场、秘密花园、白天列车、现实房间几个环节串联而成，在全沉浸和增强现实两种空间之间无缝切换，每个环节有各自的交互方式和空间尺度。
- **全程徒手交互，不需要手柄：** 对齐双手、捏取、抛掷、摆手、划桨、甩花束，每个动作都贴合现实中的直觉。
- **声音层层铺开：** 车厢轰鸣、报站、溪流鸟鸣、钢琴颂钵、窗外风声和种花重音，每种声音都会跟着场景和距离变化，比如走近漩涡，花园的声音会越来越清晰。

### 04 功能设计

- **核心功能有明确的用户价值：** 在每天重复的通勤里，留出几分钟属于自己的放松与脑洞大开。
- **从拾起垃圾到长出花朵：** 用温柔的方式传递环保理念，每个动作都有即时、正向的反馈。
- **"赠人玫瑰，手有余香"：** 第二章把收获的花分享到真实空间，让情绪价值延续到现实。

### 05 完成度

- 两章故事、四个场景（夜间列车、花园、白天列车、现实房间）全流程打通，可以完整体验。
- 所有声音由脚本合成，不使用第三方素材；关键手势附有单元测试。
- **延续性：** 绘本的章节结构可以继续扩展新章节和新花园；第二章种下的花会保留在房间里，下次进入还在。

---

## 技术说明（PICO Spatial 应用）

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
