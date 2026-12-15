# 秘密花园 / 我本芬芳 · 章节手势 V3

本包替换原 C01、C02 章节提示牌和四组手势。其他部分保持不变。先在本地对照，不改远端，不提交、不推送。

## 预览

用支持 WebGL 的浏览器打开 index.html。chapter1.html、chapter2.html 是独立章节。拖动单个手模可改变视角，双击复位。支持慢放、暂停与拖动进度条。手机端上下排列。

chapter1.svg、chapter2.svg 为透明矢量牌。对应 PNG 已固定中文字体。手势是牌面之外的独立三维动画，不要将截图和网页控件做成 VR 界面贴图。

## 动作

- 第一章《秘密花园》保留双手交替滑动前进、双掌同步外推后退。周期为 3 秒。
- 第二章《我本芬芳》左手以拇指与食指捏合，收手后向前抛出花枝，周期为 6 秒。右手握束左右挥动，周期为 3 秒。
- 动态手模采用 WebXR generic-hand 网格、MRTK 的 Flat、Open、Pinch、Grab 关节姿势。保留源手模骨长与权重，对齐腕部坐标，调整拇指对掌、手指弯曲与手臂长度，镜像为左手。连续轨迹为关键帧编排，不是完整真人动捕。花朵为面向视角的绘制层，花束与手掌的遮挡仅作演示。
- 当前版本是离线 WebGL 设计稿，未连接追踪设备。手势检测与实际动作的响应仍由目标工程处理。

## 模型与许可

- https://github.com/immersive-web/webxr-input-profiles/tree/main/packages/assets/profiles/generic-hand
- https://github.com/microsoft/MixedRealityToolkit-Unity/tree/main/Assets/MRTK/Core/Providers/InputSimulation/ArticulatedHandPoses

source 目录保留原始 GLB、姿势样本和处理脚本。raw.py 和 rig.py 需要 NumPy。hand.js 里的 __DATA__ 在单文件 HTML 中已由 hand.json 的内容替换。动作时序在 movement.js 中。继续使用或分发请保留两份 MIT 许可。
