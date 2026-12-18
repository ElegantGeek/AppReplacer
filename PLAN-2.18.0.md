# AppReplacer 2.18.0 Review

日期：2026-11-24

## 一、版本与目标

- 基线：2.17.0 / code 101
- 本版：2.18.0 / code 102（minor +1）
- 目标：把运行日志收回只读；把 123 云盘分享目录接成可检查、可下载、可安装的内置更新源；反馈切到用户给的 WPS 表单。

## 二、日志与反馈

### 1. 运行日志

- `logHead` 原文案“长按操作 · 最近 512 条”改为“最近 512 条”。
- 删除 `logActions` 的刷新 / 导出 / 清空三按钮、`logActionsOpen` 状态和 `logCard.setOnLongClickListener`。
- 删除只被日志动作使用的 `diagActionButton()`，日志卡恢复为普通展示卡。

### 2. 反馈

- `FEEDBACK_URL` 从旧金山文档替换为 `https://yunbiz.wps.cn/c/collect/cWnVfCoOzv4`。
- 诊断管理栏第一格由“刷新”改为“反馈”，`manageAction(0)` 调 `openFeedback()`；导出 / 清空仍可执行。

## 三、123 云盘更新源

### 1. 目录与版本

- 分享页：`https://1817773289.share.123pan.cn/123pan/vzovjv-nT5bh?pwd=geek`
- 结构：`My project` → `AppReplacer` → `versions` → `<版本号>` → `elegantgeek-appreplacer-<版本号>.apk`
- 逐层调用 `GET /api/share/get`，参数含 `shareKey`、`SharePwd`、`ParentFileId`、`limit=100`、分页 `Next`。
- 只接受目录名能解析为数字语义版本的文件夹；取最高版本，与当前 `versionName` 比较，相等或更低直接返回无更新，绝不降级。

### 2. 检查与提示

- `checkOnLaunch()` 启动后台检查，发现更高版本才回调；失败只写日志，不打扰。
- `checkNow()` 手动检查，诊断页“偏好与关于”卡显示当前版本、检查状态和“发现新版本”卡。
- 自动弹卡只在牌堆为空时直接弹；已有卡片时用 Toast 提示，避免覆盖用户当前操作。
- 更新卡展示当前 / 最新版本、APK 大小、下载按钮、网盘入口，并说明首次安装未知来源限制。

### 3. 直链下载与安装

- `POST /api/v2/share/download/info`，请求体：
  `ShareKey / FileID / S3keyFlag / Size / Etag / OrderId=null`
- 直链为 `dispatchList[0].prefix + downloadPath`，临时有效；每次下载前重新获取，不持久化。
- 原生 `HttpURLConnection` 流式下载到 `filesDir/updates/update-<version>.apk`，带 `User-Agent` 和 `Accept: application/octet-stream`；实测 123 云盘直链对无 UA 请求返回 403，带 UA 返回 200。
- 下载后校验：
  - `packageName == com.appreplacer.app`
  - `versionName == 版本目录名`
  - APK 签名证书 SHA-256 == 当前安装包签名
- 任一不一致直接删除文件并拒绝安装。
- `UpdateFileProvider` 只读暴露 `update-*.apk`，通过 `content://com.appreplacer.app.updates/<文件名>` + `FLAG_GRANT_READ_URI_PERMISSION` 交给系统安装器；Android 8+ 未授权时先跳 `ACTION_MANAGE_UNKNOWN_APP_SOURCES`。
- Manifest 新增 `INTERNET`、`REQUEST_INSTALL_PACKAGES` 和只读 Provider。

## 四、测试

全量 70 项 Robolectric 回归通过，0 失败 / 0 错误 / 0 跳过。

新增：

- `diagLogIsReadOnly`：日志区没有“长按操作”，日志卡 `performLongClick()` 返回 false。
- `updateVersionsCompare`：`2.18.0 > 2.17.0`、`2.18 == 2.18.0`、`2.11.1 < 2.17.0`。
- `updateVersionFoldersFromShareJson`：从真实结构 JSON 只提取版本文件夹，过滤 README / 源码包。
- `updateFileProviderServesUpdatesOnly`：通过 `content://` 读取 `filesDir/updates` 的 APK 字节。
- `updateCard`：2.19.0 更新卡截图，检查当前 / 最新 / 大小 / 按钮布局。

真实接口验证（临时探针，不入最终测试）：

- 以 current=`2.10.0` 调真实 `findLatestRelease`，返回 `2.11.1`、FileId `44596959`、Size `151871`、Etag `675c49e8...`。
- 调真实 `resolveDownloadUrl` 得到 123 云盘直链，带 AppReplacer UA 请求返回 HTTP 200，`Content-Length=151871`。

## 五、风险与边界

- 分享目录当前最高 `2.11.1`，低于本版 `2.18.0`，所以本版检查会显示“已是最新”而不是假更新；要看到更新流程，需要把更高版本上传到 `versions/`。
- 上传者仍需把 APK 命名成 `elegantgeek-appreplacer-<版本>.apk`；目录存在但 APK 缺失时检查报错。
- 安装器跳转、未知来源授权和最终覆盖安装必须真机验证；本 VM 没有 Android 设备。
- 私有云 `WEBDAV_PASSWORD` 仍缺失，2.18.0 不自动上传；123 云盘分享链接是只读 guest，也不能由应用代传。
- 该更新源不校验 HTTPS 证书之外的额外签名；APK 签名校验已兜底，但分享目录若被替换成同签名恶意包仍可能通过，需保证 123 云盘账号安全。
