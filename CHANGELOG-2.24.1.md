# 2.24.1

2026-11-24

撤销 2.24.0 过宽的“桌面 / HOME 应用”过滤。Niagara / NIA 这类第三方 Launcher 不再被隐藏或强制归到系统应用；转跳只看来源应用在前台时是否命中标记。

## 这次到底改错了什么

- 2.24.0 把“所有声明 `CATEGORY_HOME` 的应用”都当成系统桌面：目标应用列表直接屏蔽，活动列表屏蔽 HOME Activity，启动校验也拒绝。Niagara Launcher 这类第三方 Launcher 正好声明 HOME，所以看不到、也启动不了。
- `loadApps` 还把 HOME 应用一律标成“系统应用”，即使它在目标列表里出现，也会落在“系统”分组，不在“第三方”。
- `Actions` 对 `app` 目标只用 `getLaunchIntentForPackage`；只有 HOME、没有普通 LAUNCHER 的第三方 Launcher 会被判为没有启动入口。

## 现在的规则

- 目标应用选择器不再按系统 / 第三方 / 桌面 / Launcher 过滤；项目自身的包仍不进入应用列表。
- HOME 应用按真实 `FLAG_SYSTEM / FLAG_UPDATED_SYSTEM_APP` 分组：第三方 Launcher 归第三方，系统桌面归系统。
- 目标活动选择器不再屏蔽桌面 Activity / Launcher 首页；只保留 `exported` 技术校验。
- `Actions` 删除 `isUnsafeTarget` 和 app / activity / intent 类型拦截；`app` 目标改用 `LaunchTargets.forPackage`，Niagara 这类只有 HOME 入口的应用也能启动。
- `SwitchGate` 简化为同一规则 1 秒去重；不再维护桌面 re-arm、目标前台、回弹窗口、未知目标 15 秒这些状态。
- 窗口事件的 700ms `lastWindowKey` 去重删除，快速从桌面 / 最近任务回到源应用不会再被旧 key 吃掉。
- 带标记的规则：来源应用前台命中规则后，页面文字命中任意启用的标记才拉起目标；标记不命中就跳过并延迟重扫，不转跳。

## 校验

- 全量 85 项测试通过，0 failure / 0 error。
- 本机 `adb devices` 为空，未做真机覆盖安装；第三方 Launcher 的实际前台识别、标记命中和启动仍需真机点按验收。
