# 2.26.1 来源前台与防重复拉起修复计划

## 问题来源

用户 2.26.0 日志：同一条 `com.android.launcher -> bitpit.launcher` 规则在 18:58:43、45、50、51、53 连续 `Hit` 5 次，随后连续 `Skip (marks mismatch 5)` / `Skip (marks still missing 5)`。

## 根因

- `handleWindowState` / `handleContentChange` 只用 `event.packageName` 判断来源，没有先确认该包真的在 active 前台。
- `isForegroundPackage` 把 `windows.any { root.packageName == pkg }` 当前台，来源退到后台后窗口仍在 `windows` 里，于是继续判标记、继续拉起。
- `SwitchGate` 只有同规则 1 秒去重，目标没有真正起来时每秒都会再次触发。
- 活动来源只取 UsageAccess 一个类名，事件类名没有优先精确匹配；一次过期结果可能误判。
- 多条带标记规则共用 `pendingMarkKey`，同页规则会互相覆盖重扫。

## 修复顺序

1. `foregroundPackage()` 优先 `rootInActiveWindow`，否则只取 `windows.firstOrNull { it.isActive }`；不再遍历所有窗口。
2. 入口先扣前台门闩；来源不等于 active 包直接返回。
3. 来源应用命中；活动来源用事件类名 + UsageAccess 双匹配。
4. 有 `markIds` 才进入页面文字标记检测；`MarkMatch.contains` 任一标记命中。
5. 标记命中后才 `launchRule`，`Actions.launch` 成功才写 `Hit` 并记录 `LaunchGuard`。

## 防重复

`LaunchGuard` 记录 `sourcePkg + pageKey`，同一前台页面只拉起一次；只有观察到另一个包 active 前台才解除。应用来源按包去重，活动来源按 `包名/Activity` 去重。

## 测试

新增 3 个 `LaunchGuard` 测试；全量 97 项，0 失败、0 跳过。

## 版本

`2.26.1` / versionCode `116`；用户可感知 bug 修复，patch +1；2.26.0 已安装，2.26.0 目录未上私有云。

## 未验证

无 adb 真机：真实前后台切换、桌面回弹、标记识别、目标拉起、无障碍未验收。当前规则是桌面换桌面，若 HOME 仍回原桌面，建议更换目标或接受“一次前台会话只拉起一次”。
