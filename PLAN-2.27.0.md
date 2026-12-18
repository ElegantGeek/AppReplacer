# 2.27.0 图标与夜间自适应计划

## 目标

替换 AppReplacer 应用图标，采用用户参考图的扁平、半透明叠卡、薄荷绿玻璃语言；不复制参考项目的 E 字形和固定摆位。同时提供浅色 / 夜间两套 Android adaptive icon 资源。

## 设计

- 两块不同大小、方向相反的薄荷绿半透明应用卡。
- 一块前景饱和绿色圆角卡，白色双向替换箭头，右上角四角星。
- 无 3D、投影、发光、描边；极细横向玻璃纹理。

## 资源

- `drawable/ic_launcher_bg.xml`：`#F8F9F5`。
- `drawable-night/ic_launcher_bg.xml`：`#050607`。
- `drawable-xxxhdpi/ic_launcher_mark.webp`：浅色透明前景。
- `drawable-night-xxxhdpi/ic_launcher_mark.webp`：夜间透明前景。
- 现有 `mipmap-anydpi-v26/ic_launcher.xml` 和 `ic_launcher_round.xml` 不改结构，由 Android 按 `night` 资源自动选择。
- `artwork/app-icon-1024.png`、`app-icon-night-1024.png`、`app-icon-foreground-1024.png`、`adaptive-preview-light.png`、`adaptive-preview-night.png` 为源素材与预览，不进 APK。

## 版本

`2.27.0` / versionCode `117`。用户可感知的视觉改动，minor +1；2.26.1 / 116 已发给用户；公开云盘可见最高 2.23.0，无撞号。

## 验收

- 构建 release，校验包名 `com.appreplacer.app`、版本号、构建号、正式签名、包体大小。
- 检查 APK 内资源含浅色 / 夜间两套前景和背景，`artwork` 不进 APK。
- 97 项单测沿用。
- 无 adb 真机：桌面遮罩、图标缓存、夜间系统切换未实测。
