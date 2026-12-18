# 2.21.1 Review

日期：2026-11-24
版本：2.21.1 / versionCode 108
基线：2.20.2 / versionCode 106
发布：私有云 `AppReplacer/versions/2.21.1/`

## 目标

1. 反馈不再跳外部浏览器，改为应用内系统 WebView 打开 WPS 表单，并能在应用内提交。
2. 更新检测继续使用 123 云盘只读分享目录；发现新版本后直接抓临时直链，在应用内下载并交给系统安装器。
3. 不引入 HTML 预览套壳，不把任何本地 HTML 打进 APK。

## 实现

### 反馈

- 新增 `FeedbackActivity`，在 Manifest 注册，`android:exported=false`。
- `HomeActivity.openFeedback()` 从 `Intent.ACTION_VIEW` 改为启动 `FeedbackActivity`。
- `WebView` 开启 JavaScript、DOM Storage、Cookie、文件选择器；支持 WPS 表单登录、附件上传、返回键。
- 顶栏使用原生 View 与 `Skin` token；加载进度条、失败重试都是原生控件。
- `pageError` 防止 `onReceivedError` 的错误层被 `onPageFinished` 覆盖；主页面 4xx / 5xx 也显示重试。

### 更新

- `Update.findLatestRelease()` 逐层读取 `My project / AppReplacer / versions`，取最高语义版本。
- `Update.resolveDownloadUrl()` 调 `POST /api/v2/share/download/info`，取 `dispatchList[0].prefix + downloadPath` 临时直链。
- `Update.download()` 用 `HttpURLConnection` 流式下载到 `filesDir/updates`，显示进度；校验包名、版本名、签名后由 `Update.install()` 打开系统安装器。
- 更新卡删除「去网盘查看」外部入口，只保留「下载并安装」；新增进度条。

## 验证

- 2.21.1 全量 77 项 Robolectric 测试，0 failure / 0 error。
- APK：`com.appreplacer.app`，versionCode 108，versionName 2.21.1，签名证书 SHA-256 `91f8bb74…a5cc71`，192019 bytes。
- APK 解包：无 preview HTML，无 `assets/`、`res/raw/`、`www/` 内的本地页面；`FeedbackActivity` 在 Manifest 中可见。
- 源码包：`elegantgeek-appreplacer-src-2.21.1.tar.gz`，1757908 bytes；无 `keys/`、`keystore.properties`、`build/`、`.gradle/`、APK/JKS。
- 私有云回读：APK / 源码 / CHANGELOG 三份 SHA-256 与本地一致。
- 123 分享目录当前最新为 `2.21.1`；2.21.1 APK 直链实测下载回来 192019 bytes，SHA-256 一致。

## 限制

- 本机 `adb devices` 为空，未做真机覆盖安装。
- WPS 表单最终提交、WebView 登录态、系统安装器回调未在真机验收；代码和网络链路已验证。
- 2.21.0 已先上传，2.21.1 是其错误页修复版；不删除 2.21.0 目录。
