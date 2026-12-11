# 更新记录

## 0.1.0 — 2026-12-11

- 新建合并应用 `com.example.secretgarden`（Spatial SDK 6.3.4，单 Stage，Full 沉浸），以花园项目为底。
- `SceneDirector`：在同一 SpatialView 内按 `assets/scenes.json` 挂载/卸载场景根实体，地铁 → 粒子开场 → 花园，地铁整体淡出后销毁。
- 地铁开场原生重做：全景弧面（沿用 SubwayStagePreview 布局）、车窗反光人物（7×3 转面图按头显角度切换，左右镜像，交叉淡化+轻缩放）、
  双手引导（手绘手 + 21 点骨架、指尖方框、角框、扫描线；SDK 手部追踪对齐，模拟器点击模拟）、锁定确认 1.6 s、方块碎片飘散、
  锁定后 9 s 绘本升起翻开、第一章投影（池塘插画 ch1_a，无小鸟）+ 发光文字，轻触进入下一场景。
- 花园与粒子开场代码、资源从 `spatial_load_test` 只读同步（`tools/sync_garden.sh`），源项目 HomeStage 保留为 `LegacyGardenStage.kt`。
- Git LFS 规则、`.gitignore`、README、同步脚本。
