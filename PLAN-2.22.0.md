# 2.22.0 Review

日期：2026-11-24
版本：2.22.0 / versionCode 110
基线：2.21.2 / versionCode 109
发布：私有云 `AppReplacer/versions/2.22.0/`

## 目标

1. 高级权限收起态与普通权限长条视觉一致，不再像单独浮出来的一块。
2. 诊断页智能卡标题从「偏好与关于」改为「设置」。
3. 在设置卡里加入 WebView 浏览器管理，提供清除应用缓存、清除 Cookie；不新建设置页，不引第三方组件。

## 实现

### 高级权限

- 收起态高度 62dp → 70dp，和普通权限卡一致。
- 标题 14sp → 14.5sp；左右内边距、右侧「展开」位置对齐。
- 没有恢复此前的左侧状态点；用 8dp + 12dp 的透明占位对齐标题，既一致又不违反“不显示不常用点”的旧约束。
- 展开 / 合拢动画保留，`rowHeight()` 的兜底值同步改成 70dp。

### 设置卡

- `cardHeader("偏好与关于")` → `cardHeader("设置")`。
- 设置卡结构：偏好 → 浏览器 → 关于；没有新建 Activity 或 Fragment。
- 「清除应用缓存」：`cacheDir` + `externalCacheDir` 清空，调用 `WebView.clearCache(true)`；在后台线程清目录，完成后回主线程 Toast。
- 「清除 Cookie」：`CookieManager.removeAllCookies` → `flush` → `WebStorage.deleteAllData()`；会退出反馈表单登录。
- 所有清理都只调用 Android 系统 API，没有自造缓存层、没有引入第三方浏览器。

## 验证

- 2.22.0 全量 77 项 Robolectric 测试，0 failure / 0 error。
- `s-advanced-longpress.png`：收起态高度、标题字号、左对齐、右侧展开与其他权限条一致。
- `s-diag-settings.png`：标题「设置」，含「浏览器」「清除应用缓存」「清除 Cookie」，版本和检查更新完整显示。
- APK：`com.appreplacer.app`，code 110，versionName 2.22.0，签名证书 `91f8bb74…a5cc71`，194859 bytes。
- 源码包无 `keys/`、`keystore.properties`、`build/`、`.gradle/`、APK/JKS。
- 私有云 `2.22.0` 三份文件回读 SHA-256 与本地一致。
- 新 123 分享已自动出现 `2.22.0`；APK 直链下载回来 194859 bytes，SHA-256 一致。

## 限制

- 本机 `adb devices` 为空，未做真机覆盖安装。
- 清除缓存 / Cookie 的真实系统行为、Toast、WPS 登录退出未在真机点按验收；代码与构建已验证。
