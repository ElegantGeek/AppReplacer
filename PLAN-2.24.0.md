# 2.24.0 Review

日期：2026-11-24
版本：2.24.0 / versionCode 112
基线：2.23.0 / versionCode 111
发布：私有云 `AppReplacer/versions/2.24.0/`

## D4 版本核对

当前版本 `2.23.0`（code `111`），私有云已发布 `2.21.1`、`2.21.2`、`2.22.0`、`2.23.0`。
本次属于用户可感知的转跳行为修复 + 标记浮窗交互重做，minor +1，定为 `2.24.0`，新 code `112`，未撞号。
已按此前授权跳过 HTML 预览，直接改原生界面。
发版上传：私有云盘（WebDAV）。

## 转跳引擎

- 新增 `SwitchGate`，按 `ruleKey / sourcePkg / targetPkg / targetSeen` 管理拉起；`sourceValue` 不再直接当包名。
- 桌面 / 最近任务事件立即 re-arm；目标包到前台后压住同一规则；目标回源 2 秒内视为回弹，超过 2 秒允许真实返回。
- 源侧 3 秒、目标未知 15 秒释放；不再固定死等 15 秒。
- `SwapService` 同时接收 `TYPE_WINDOW_STATE_CHANGED`、`TYPE_WINDOW_CONTENT_CHANGED`、`TYPE_VIEW_TEXT_CHANGED`；内容 / 文字事件只跑带标记的规则。

## 标记识别

- 首次窗口事件读不到标记时 600ms 后重扫，仍未命中再等 800ms，最多 3 次；重扫前确认前台仍是该包，并重新取 UsageAccess 的活动类名。
- 页面文字优先读源应用 `rootInActiveWindow`，被输入法 / 弹窗占住时遍历 `windows` 找源应用根，再补 `event.text / contentDescription`；深度 50、上限 20000 字符。
- 新增 `MarkMatch` 纯对象，过滤禁用 / 空标记，大小写不敏感。

## 目标安全

- 新增 `Actions.targetPackage`，统一解析 app / activity / intent / broadcast 目标包名。
- `LaunchTargets` 新增 `homePackages / homeActivities / isHomePackage / isHomeActivity`。
- 目标侧拒绝自有包、桌面包、桌面 Activity、`exported=false` 的 Activity；`canResolve` 和 `launch` 两处都拦。
- 目标应用选择器过滤桌面包和自己的包；目标活动选择器过滤桌面 Activity 和未导出 Activity；来源侧保持全部活动。

## 标记悬浮球

- `MarkBallView` 从青绿轨道 + 绿星改为白色圆形智能按钮 + 黑色四芒星，与用户提供的图一致；中性极淡收边，暗色模式白星。
- `MarkOverlay.ensureBall` 用 `TOP|START` 绝对坐标；`OnTouchListener` 按住拖动，`ACTION_UP` 按水平中线吸附左 / 右边缘，边距 14dp，纵向 24dp 安全区。
- `ballX/ballY` 在本次会话内保存，面板关闭 / 提交后球回到拖拽后的位置。

## 取标记面板

- 每次 `openPanel` 都重新 `scanWords()`，`picked.clear()`；移除 `refresh` 里的旧列表兜底，面板内切换选择不重新扫描。
- `scanWords` 返回 `WordScan(fixed, scrollable)`：遍历时用 `isScrollable` 和常见滚动类名标记子树，固定项与滚动项分开。
- 固定项放在列表上方的横向 chip 条，绿色、置顶、不随下方列表滚动；可滑动项在下方 `ScrollView` 灰阶显示，不置顶但可选。
- 面板打开时 `SwapService` 的替换规则不跑；提交后球回来，下次点击重新扫描。

## 验证

- 全量 87 项测试通过，0 failure / 0 error。
- `EngineTest` 覆盖桌面快速 re-arm、目标回弹、目标离开到第三方、目标始终不出现、未知目标长冷却、标记过滤 / 大小写。
- `targetPackageParsesActivitiesAndLinks` 从纯 JVM `EngineTest` 移到 Robolectric `States`，避免 Android `Intent` stub 假失败。
- `mark-ball` 截图验证白色圆球 + 黑色四芒星。

## 限制

- 本机 `adb devices` 为空，未做真机覆盖安装。
- 无障碍 content/text 事件、延迟重扫、悬浮球拖拽 / 贴边、目标选择器过滤后的实际列表需要真机点按验收。
- AGSL 液态玻璃真机观感仍以 2.23.0 的未验证状态为准。
