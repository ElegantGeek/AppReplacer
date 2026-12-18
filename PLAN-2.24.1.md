# 2.24.1 Review

日期：2026-11-24
版本：2.24.1 / versionCode 113
基线：2.24.0 / versionCode 112（已先发给用户，未上传私有云）
发布：私有云 `AppReplacer/versions/2.24.1/`

## 根因

2.24.0 为了防止“目标选成桌面导致源应用看起来闪退”，把“所有声明 `CATEGORY_HOME` 的应用”都当成桌面：

- `LaunchTargets.homePackages()` 返回所有 HOME 应用，包含 Niagara / NIA 这类第三方 Launcher。
- `HomeActivity.pushAppPicker(asTarget = true)` 用 `homePackages + packageName` 直接屏蔽目标应用。
- `pushActivityPicker(asTarget = true)` 用 `homeActivities` 屏蔽目标活动。
- `Actions.isUnsafeTarget()` 在保存和启动两处都拒绝所有 HOME 包。
- `loadApps()` 把 HOME 应用一律标成系统应用，第三方筛选里也看不到。
- `Actions` 的 `app` 目标只用 `getLaunchIntentForPackage`，只有 HOME 入口的 Launcher 被判不可启动。

这是把“系统桌面”扩大成了“所有 Launcher”，属于过度规避。

## 2.24.1 修改

- `HomeActivity.pushAppPicker`：目标侧 `blocked = emptySet()`；项目自身包仍由 `loadApps()` 不进入列表。
- `loadApps()`：HOME 应用按真实 `FLAG_SYSTEM / FLAG_UPDATED_SYSTEM_APP` 分组，第三方 Launcher 归第三方。
- `pushActivityPicker`：`blockedHomeActs = emptySet()`；取消桌面 / Launcher 首页屏蔽，保留 `exported` 技术校验。
- `Actions`：删除 `isUnsafeTarget` 及 app / activity / intent 的类型拦截。
- `Actions.canResolve("app")` / `Actions.launch("app")`：改用 `LaunchTargets.forPackage()`，支持只有 HOME 入口的 Launcher。
- `LaunchTargets`：删除未使用的 home 过滤辅助，只保留 `forPackage` 的 HOME 兜底。
- `SwitchGate`：删除 `onForeground`、`sourcePkg`、`targetPkg`、`targetSeen`、15 秒状态；只保留同规则 1 秒去重。
- `SwapService`：删除 `gate.onForeground`、home package 缓存、窗口事件 700ms `lastWindowKey` 去重；内容事件去重保留。
- 转跳判定：来源应用前台 + 来源命中；带 `markIds` 的规则必须标记命中才拉起，不命中跳过并延迟重扫。

## 验证

- 全量 85 项测试通过，0 failure / 0 error。
- `EngineTest` 改为 1 秒同规则去重、跨规则不拦、去重后允许再次拉起、`clear()` 释放。
- `intentMustResolveToActivity` 不再断言自己的包不能作为目标，只保留不存在组件拦截。
- `mark-ball` 截图继续验证白色圆球 + 黑色四芒星。

## 限制

- 本机 `adb devices` 为空，未做真机覆盖安装。
- 未安装 Niagara Launcher，第三方 Launcher 的 HOME Activity 启动、前台识别、标记命中需要在用户真机上验收。
- 目标应用列表仍排除替换应用自身；这不是按应用类型屏蔽。
