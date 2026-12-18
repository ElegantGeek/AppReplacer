## [2.27.0] - 2026-11-24

### 图标

- 重绘应用图标：两块大小为不同、方向相反的薄荷绿半透明应用卡，叠一块饱和度更高的绿色圆角卡；前景中央是白色双向替换箭头，右上角四角星。
- 视觉参考用户提供的另一项目叠卡图标，但只继承扁平、轻玻璃、通透、薄荷绿、细横纹与四角星语言；没有复制 `E` 字符、原图固定摆位或背景拼版。
- 不使用 3D、投影、发光、描边；前景保持透明 Alpha，适配 Android adaptive icon。

### 夜间模式

- 浅色背景：`#F8F9F5`。
- 夜间背景：`#050607`。
- 浅色前景：`drawable-xxxhdpi/ic_launcher_mark.webp`。
- 夜间前景：`drawable-night-xxxhdpi/ic_launcher_mark.webp`。
- 背景资源分别位于 `drawable/ic_launcher_bg.xml` 和 `drawable-night/ic_launcher_bg.xml`；同一 adaptive icon XML 自动按系统夜间模式选资源，不增加运行时切图逻辑。
- `artwork/` 新增浅色展示稿、夜间展示稿、透明前景和圆形 adaptive 预览。

### 测试与限制

- 只改图标资源，不改 Kotlin；沿用 2.26.1 的 97 项测试，0 失败、0 跳过。
- 本机没有 adb 真机，真实桌面遮罩、图标缓存刷新、系统夜间切换和不同桌面形状未验收。
- `artwork/` 只作源素材，不进入 APK；APK 只含 adaptive icon 资源。
