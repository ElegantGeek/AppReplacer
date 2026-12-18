# AppReplacer 4.0.1-preview.1（预览版）

- 包名：`com.elegantgeek.appreplacer.preview`（versionCode 173，debuggable）
- APK：`elegantgeek-appreplacer-4.0.1-preview.1-android.apk`，2,854,915 字节
- SHA-256：`ac22e38bb7993d7b60adce688e82caf97fe38faadb4a7f8aab42ee79aef3472b`
- 签名证书 SHA-256：`91f8bb74ebcd2535c3462eec5c31e021d82bf4701c4207c7fd39d0ac72a5cc71`
- 全量 JVM 单测：322 项，0 失败（`./gradlew testPreviewUnitTest`）

## 星芒玻璃球统一

- 与正式版共用 main 源集的 `StarGlassRenderer` + `StarGlassView`：球体 95.4% 控件、星芒 0.615×控件、四段三次贝塞尔 `K=0.275`、暖白中心 `#FFFCF6` → 冷银灰翼尖。
- 冷灰透明玻璃底、左上云雾反光、左侧纵向反光带、右下弧面反光、厚玻璃壁高光、内侧折射脊、底雾与内阴影全部 Canvas / Shader 绘制，无位图贴图。
- 按压：球体 0.93、星芒 1.08、暗层 16%，弹簧球 300 / 17.5、星芒 460 / 43；禁用 45% 透明；夜间 / 浅色双主题可读。
- `Ui.kt` 的 `Sparkle` 改为纯路径 + 径向渐变，删除 `ic_sparkle_gloss*.png`；`DockView` 导航球与 `MarkBallView` 抓取悬浮球统一渲染与按压反馈，Manage 态强调色、隐藏/吸入动画保留。

## 预览专属能力

- 配置导出 / 导入（`ConfigTransfer`）、内嵌反馈 `FeedbackActivity` 与 MCP 调试服务（仅 127.0.0.1，Bearer 令牌）保留。
- 控件抓取 / 活动页识别、Shell 命令 `cmd` 等 preview-only 能力不变。

## 测试与已知边界

- 新增 `StarGlassTest` 6 项，全量 JVM 单测 322 项全绿。
- 未做真机 / 模拟器 UI 验证；星芒玻璃球已通过 Robolectric 原生图形渲染快照核对夜间、浅色与按压形态。
- 4.0.0 的低优先级审计项保持不变（见 `REVIEW-4.0.0.md`）。
