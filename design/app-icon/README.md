# App 图标

- `background.webp`：没有标题的原画（972×924），做图标背景。
- `title_source.jpg`：带"秘密花园 Mini Garden"标题的原画（2000×2000），只从中抠出标题。
- `make_icon.py`：生成 PICO 三维分层图标。PICO 启动器把图标显示成圆形，所以分两层：
  - 背景层 `icon_3d_layer_0`：`background.webp` 以中间戴头显人物身后的亮框为中心（x≈478）截成正方形，不做压暗。
  - 前景层 `icon_3d_layer_1`：从 `title_source.jpg` 抠出的标题（去掉右下角签名），纯白无阴影，只在正下方，沿圆形下边缘弯成弧形（字底贴着半径 496 的圆、字高 236，约占 103°）；环境变量 `NH` / `RB` / `COPIES` 可改字高、弧的半径和绕圈份数；在启动器里会微微浮起。
  - `icon_3d_sdf_0/1`：两层的形状遮罩；`ic_spatial_launcher` 为合成后的平面图标；`ic_launcher_foreground` 为自适应图标前景。
- 重新生成：`/usr/bin/python3 make_icon.py title_source.jpg <输出目录> background.webp`，再把输出复制到 `app/src/main/res/drawable/`（`ic_spatial_launcher.png` 放 `mipmap-xxxhdpi/`）。
