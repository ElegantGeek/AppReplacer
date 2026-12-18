# 2.27.1 小米无障碍与图标比例修正计划

## 问题

### 小米自动替换不触发

2.27.0 日志有 `Engine started`、`Rule saved`、`Manual trigger`、`Mark submitted`，但没有 `Hit`、`Skip`、`Launch failed`。

- 无障碍事件只订阅 `TYPE_WINDOW_STATE_CHANGED` / `TYPE_WINDOW_CONTENT_CHANGED` / `TYPE_VIEW_TEXT_CHANGED`，漏掉 `TYPE_WINDOWS_CHANGED`。
- `foregroundPackage()` 只信 `rootInActiveWindow`，其次只认 `isActive` 窗口；Xiaomi 返回 null 时，旧逻辑把事件全部丢掉。
- 手动触发没有 success / fail 日志，无法判断目标是否启动。
- 没有前台包不符的日志；日志看起来“没有错误”，实际上是静默丢弃。

### 图标

旧版自适应前景主体 300/432，绿色卡 500/1024，后层卡偏移过大；桌面图标出现大块黑底，绿色卡像缩在里面的小贴纸，和参考图接近满幅的视觉重量不一致。

## 改动

- 事件订阅增加 `TYPE_WINDOWS_CHANGED`（XML + `onServiceConnected`）。
- 前台解析：active root → focused / active window → UsageAccess 最近 10 秒 → 上一次已知前台；读取不到时不再直接判死。
- `TYPE_WINDOWS_CHANGED` 用当前前台包，`TYPE_WINDOW_STATE_CHANGED` 优先用事件包名。
- 新增诊断日志：`A11y state/windows`、`Engine started (usage=…)`、`Manual launch ok/failed`。
- 绿色前景卡 800/1024，自适应前景主体 416/432；后层卡只露窄边。
- 保留双向替换箭头，不复制 `E`。

## 版本

`2.27.1` / versionCode `118`；2.27.0 已发给用户，本轮为 bug 修复 / 视觉修正，patch +1。

## 验收

- 97 项单测全绿。
- release 包版本、签名、资源。
- 新图标浅色 / 夜间 / squircle 预览。
- 无 adb 真机，桌面遮罩和真实事件仍需要小米设备实测。
