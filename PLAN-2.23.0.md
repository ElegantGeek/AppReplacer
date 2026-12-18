# 2.23.0 Review

日期：2026-11-24
版本：2.23.0 / versionCode 111
基线：2.22.0 / versionCode 110
发布：私有云 `AppReplacer/versions/2.23.0/`

## D4 版本核对

当前版本 `2.22.0`（code `110`），私有云已发布 `2.21.1`、`2.21.2`、`2.22.0`。
本次属于用户可感知的界面和选择逻辑升级，minor +1，建议升到 `2.23.0`，新 code `111`，未撞号。
已按授权跳过 HTML 预览，直接改原生界面。
发版上传：私有云盘（WebDAV）。

## 液态玻璃

- `Blur.kt`：删除 RGB 各 +18 的提亮矩阵。旧实现把白底直接抬成死白，模糊背景的层次全丢；现在只保留 0.94 饱和度。
- `LiquidGlass.kt`：折射采样由 `fragCoord + dir * refraction * edge` 改为 `-`，透镜向卡片中心折。旧实现采到卡片 backdrop 裁片外，被 CLAMP 拉出一圈灰边，高级权限空长条最明显。
- 折射 11dp → 5.5dp；色散 0.8dp → 0.35dp；镜面高光、整卡内缘提亮、底部压暗全部收窄。
- `Ui.kt`：
  - 白天玻璃底色 88% → 77%，夜间 75% → 74%。
  - 内层 tint 不再强制抬到 47% 黑，按真实 alpha 走，最低兜 12%，设置卡内层不再像一排水泥条。
  - 基础渐变底 `#F3F5F8` → `#F7F8FA`，减少下半截发灰。
  - Android P+ 关闭 ambient shadow，只留 8% 向下的 spot shadow，去掉四周硬黑边。
  - 页面卡 elevation 4dp → 2dp。
- `HomeActivity.cropBackdrop`：改用 `content` 的尺寸和屏幕原点换算，不再按 `displayMetrics` 错位。

## 规则选择

- 来源和「替换为」都走同一条：点应用值行 → 应用选择器 → 活动页面选择器。
- 活动选择器不再按 `exported` 过滤，未导出页面也列出；默认入口始终第一行、代表整个应用，即使系统没返回任何 `ActivityInfo` 也保留。
- 默认入口写 `app`；其他活动写 `activity`，值为 `包名/完整活动类名`，标签显示“应用 · 页面”。
- 旧活动来源 / 目标编辑时保留具体页面，不再降级为 `app`。
- 目标选到不可直接打开的未导出页面时，保存校验拦截；来源不受影响，因为无障碍只做观察。

## 验证

- 全量 78 项 Robolectric 测试通过，0 failure / 0 error。
- 新增 `ruleEditorPreservesActivityPages` / `s-rule-editor-activity`。
- `activityPickerDefaultFirst` 断言未导出 `FeedbackActivity` 可见。
- 高级权限截图 `s-advanced-longpress`：高度、内边距、标题对齐仍与普通权限卡一致；页面卡阴影已减淡。
- 设置卡截图 `s-diag-settings`：版本 2.23.0，浏览器区、检查更新仍在单屏内。
- APK：194KB 量级，签名证书不变，可直接覆盖 2.22.0。

## 限制

- 本机 `adb devices` 为空，未做真机覆盖安装。
- AGSL 液态玻璃真机视觉、折射边缘和系统阴影颜色未在手机上点按验收；Robolectric 截图只验证布局与降级路径。
