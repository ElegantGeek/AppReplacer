# 2.33.0

2026-11-25 · 平台：Android

删除「替换为」里的活动选择器，把活动、链接、Intent、Shell 命令全部并入智能识别；识别层自动补全活动组件和链接 scheme，并修复开屏日间 / 夜间底色。

- 「替换为」只保留「选择应用」和「智能识别」两个入口；应用入口只代表整个应用，活动页不再单独弹选择器。来源入口同步收为只选应用，旧活动来源仍保留读取与显示。
- 新增 `TargetResolution` / `TargetDetect.resolve()`：识别层一次完成归类、补全、说明和错误提示；输入活动类名、`包名/类名`、`包名/.类名`、完整类名都会补成 `包名/完整类名`。
- 活动补全优先查已安装 Activity 的真实声明包，短类名先找来源应用、再找全机唯一同名活动；补不齐且有来源应用时按来源包兜底，保存后交给三级启动链验证。
- 链接自动补全：缺 scheme 默认补 `https://`，原有 `http://` 保留；`http:/`、`https:/`、`https//`、`//host`、`host:port` 修正为完整链接；`mailto:` 等自定义 scheme 保持原样。
- 识别库扩展：支持 `activity:` / `component:` / `action:` / `shell:` / `命令:` 前缀；Shell 命令覆盖 `su / sh / adb / am / pm / settings / input / screencap / screenrecord / appops / svc / media / uiautomator` 等；残缺 `包名/` 或小写类名归活动并报错，不再落成链接。
- Activity 保存校验只校验组件格式和目标包存在，`exported / enabled` 不再一票否决；普通 `startActivity` → Shizuku `am start` → Root `su -c am start` 的真实结果决定成败。
- 修复开屏底色：日间模式 `windowBackground` / Android 12 splash 遮罩为白色 `#FFFFFF`，夜间模式为黑色 `#000000`；系统栏图标同步按日夜切换。
- 全量 121 项单测通过；无 adb 真机，QQ / Shizuku 实际启动与真实日夜开屏仍待设备验收。
