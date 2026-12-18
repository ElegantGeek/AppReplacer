# 2.19.0 Review

## 范围

在 2.18.0 / 102 基础上做一轮规则编辑入口收敛、隐藏最近任务语义修正和诊断权限折叠，不改包名、签名、通知渠道。

## 规则编辑

- 来源只剩「应用」一个入口：右侧显示已选应用，点击直接进应用选择器，不再出现活动二级选择。
- 旧 `sourceKind = activity` 进入编辑时取包名归回应用层，保存写回 `app`。
- 替换为两个按钮：「应用」直接选应用；「智能解析」打开原有智能卡。旧 `activity` 目标同样归回应用层。
- 取消应用选择时保留原目标，不会把已有智能目标清空。
- 「智能解析」文案替换「智能识别」，识别逻辑和四类教程不变。

## 隐藏最近任务

- 语义从“隐藏被替换应用”纠正为“隐藏替换应用自己的系统最近任务卡片”。
- 新增 `RecentsVisibility`：`onResume`、启动后和开关切换时，遍历 `ActivityManager.appTasks` 调 `setExcludeFromRecents()`。
- `Actions.start()` 不再读取 `Store.hideRecents()`，目标 Intent 只补 `NEW_TASK`，不再加 `EXCLUDE_FROM_RECENTS / MULTIPLE_TASK / CLEAR_TASK`。
- 设置卡文案改为只影响本应用卡片，明确不影响目标任务和返回栈。

## 诊断权限

- 常用权限保留无障碍、允许后台运行、使用情况访问。
- Root / Shizuku 收进“高级权限”一行，默认折叠；行尾“不常用 / 展开”，点击原地展开两张卡，再点收起。
- 就绪计数仍按 5 项计算。

## 启动检查

- 删除“启动时检查更新 / 默认开启”选项行；启动检查仍是固定默认行为，更新源说明和手动检查入口保留。

## 验证

- 全量 71 项 Robolectric 测试：0 失败 / 0 错误。
- 截图：`s-rule-editor-only-app.png`、`s-diag.png`、`s-diag-advanced-open.png`、`s-diag-settings.png`。
- APK：`com.appreplacer.app`，`versionName 2.19.0`，`versionCode 103`，正式签名 SHA-256 `91f8bb74...cc71` 未变。
- 包内无 preview HTML、无 WebView 加载本地页面。

## 未验证 / 限制

- 本 VM 无 adb 设备，未做真机安装器跳转、未知来源授权、覆盖安装和实际最近任务卡片隐藏验证。
- `WEBDAV_PASSWORD` 未配置，未上传私有云 `AppReplacer/versions/2.19.0/`；交付以本地 APK、源码包和 CHANGELOG 为准。
- 123 云盘只读分享目录 `versions` 当前最高仍是 `2.11.1`，本版检查更新会显示“已是最新”。
