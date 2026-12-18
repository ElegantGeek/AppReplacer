## [2.26.1] - 2026-11-24

### 修了什么

- 修复无障碍事件里的来源包已经退到后台、替换引擎仍把它当成前台，继续判断标记并重复拉起目标的问题。
- 日志里同一条规则 10 秒内连续 `Hit` 5 次、随后连续 `Skip (marks mismatch 5)`，根因是 `isForegroundPackage` 把任意 interactive window 都算成前台；现在只认 `rootInActiveWindow` 或真正 `isActive` 的窗口。
- 替换顺序固定为：来源包 active 前台 → 来源应用命中（活动来源再匹配当前 Activity）→ 来源规则有标记则等标记命中 → 命中后拉起目标；来源不在前台时完全不进入规则判断。
- 活动来源不再只取 UsageAccess 的单一结果：事件类名先精确匹配，匹配不到再回退 UsageAccess，避免一次过期 Activity 把规则误判。

### 防重复拉起

- 新增 `LaunchGuard`：成功拉起后记录来源包与来源页面，同一前台页面只拉起一次；必须观察到另一个包真正成为 active 前台，才解除。
- 应用来源按包去重；活动来源按 `包名/Activity` 去重，同一应用不同活动页仍可分别触发。
- 目标没有真正起来、或目标包在后台时，不会每秒重复拉起；来源包自己的重复窗口事件也不能解开门闩。
- 标记重扫从单一 `pendingMarkKey` 改为 `pendingMarkAttempts` map，同页多条带标记规则各自保留 600ms → 800ms ×2 重试，不再互相覆盖。

### 日志

- `Hit` 改到 `Actions.launch` 返回成功后再写，避免日志显示命中但实际没有执行。
- 仍保留 `Skip (marks mismatch)` / `Skip (marks still missing)`，但只在来源确认前台且标记确实缺失时出现。

### 测试

- 新增 `launchGuardBlocksSamePageUntilAnotherPackageComesForeground`、`launchGuardAllowsDifferentActivityPages`、`launchGuardClearReleasesEverything`。
- 全量 97 项 Robolectric / 纯 JVM 测试通过，0 失败、0 跳过。
- 没有 adb 真机，未做安装、真实前后台切换、标记识别、目标拉起和无障碍验收。

### 注意

- 当前这条规则是 `com.android.launcher -> bitpit.launcher`，即“桌面换桌面”。如果系统把 HOME 又送回原桌面，目标本身就可能反复回弹；引擎现在会压住同一前台页面的重复拉起，但规则目标最好不要再指向另一个桌面，除非这就是你要的行为。
