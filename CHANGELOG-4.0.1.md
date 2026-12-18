# AppReplacer 4.0.1（正式版）

- 包名：`com.elegantgeek.appreplacer`（versionCode 173）
- APK：`elegantgeek-appreplacer-4.0.1-android.apk`，1,528,162 字节
- SHA-256：`11a0380b42207d693448795c6b4e9929131c6bac122042b919ada1412b9c262a`
- 签名证书 SHA-256：`91f8bb74ebcd2535c3462eec5c31e021d82bf4701c4207c7fd39d0ac72a5cc71`
- 全量 JVM 单测：322 项，0 失败（`./gradlew testPreviewUnitTest`）

## 星芒玻璃球统一

- 新增共享 `StarGlassRenderer` + `StarGlassView`（main 源集），release / preview 共用同一套实现，不做通道分叉。
- 视觉几何：球体直径填满控件 95.4%；星芒尺寸 0.615×控件；四段三次贝塞尔、`K=0.275`，控制点贴近中心十字轴，长针尖 + 深凹弧；中心暖白 `#FFFCF6` → 翼尖冷银灰。
- 玻璃质感全部 Canvas / Shader 代码绘制：冷灰透明底、左上云雾反光、左侧纵向反光带、右下弧面反光、厚玻璃壁外缘高光、内侧柔和折射脊、轻微底雾与内阴影；不使用位图贴图。
- 按压反馈：球体缩放 0.93、星芒缩放 1.08、暗层 16%；阻尼弹簧（球 stiffness 300 / damping 17.5，星芒 460 / 43）；禁用态 45% 透明。
- 主题：夜间模式按参考深灰蓝底冷灰玻璃球；浅色模式保持同一玻璃语言并确保星芒、外缘与折射脊可读。
- 入口替换：`Ui.kt` 的 `Sparkle` 改为纯路径 + 径向渐变并删除 `ic_sparkle_gloss*.png`；`DockView` 底部导航星芒球（保留 manage 态强调色、隐藏/吸入动画）与 `CaptureBallView` 的 `MarkBallView` 抓取悬浮球统一外观和按压反馈。
- 性能：Paint / Path / Shader 按尺寸、主题、tint 缓存，onDraw 不创建新的 Paint / Path。

## 测试与隔离

- 新增 `StarGlassTest` 6 项：几何与按压常量、视觉状态映射、星芒路径（尖端 / 深凹校验）、弹簧收敛与回弹、夜间/浅色/tint/仅星芒渲染、共享 View 与 MarkBallView 测量绘制。
- 全量 JVM 单测 322 项全绿；release dex 无 `Mcp*` / `ConfigTransfer` / `FeedbackActivity` / 旧小程序类，release 资源无 `ic_sparkle_gloss*`。

## 已知边界

- 未做真机 / 模拟器 UI 验证；星芒玻璃球已通过 Robolectric 原生图形渲染快照核对夜间、浅色与按压形态。
- 4.0.0 的已知低优先级审计项保留不变（见 `REVIEW-4.0.0.md`）。
