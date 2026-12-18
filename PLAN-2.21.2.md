# 2.21.2 Review

日期：2026-11-24
版本：2.21.2 / versionCode 109
基线：2.21.1 / versionCode 108
发布：私有云 `AppReplacer/versions/2.21.2/`

## 目标

把更新检测链接切到用户提供的新 123 分享：

`https://1817773289.share.123pan.cn/123pan/vzovjv-eF8bh?pwd=ikun`

新分享的目录层级与旧分享不同，必须同时适配，不能只改常量。

## 发现的差异

- 旧分享根目录：`My project / AppReplacer / versions`。
- 新分享根目录：`AppReplacer / versions`，没有 `My project` 这一层。
- 新分享创建时 `versions` 只有 `2.21.1`；私有云上传 `2.21.2` 后，新分享已自动出现 `2.21.2`。

## 实现

- `SHARE_URL`、`SHARE_KEY`、`SHARE_PWD` 改为新分享值。
- `findLatestRelease()` 改为先读根目录：
  - 根目录直接有 `AppReplacer` → 用新层级；
  - 根目录是 `My project` → 再找 `AppReplacer`，保留旧层级兼容。
- 找到 `AppReplacer` 后继续读 `versions`，版本比较、APK 选择、临时直链解析、下载、校验、安装器逻辑不变。
- `Referer` 自动使用新的 `SHARE_URL`，下载接口鉴权不变。

## 验证

- 新分享 API：`code=0`，根目录 `AppReplacer`，`versions` 可读。
- 私有云上传后，新分享 `versions` 出现 `2.21.2`。
- 新分享 `2.21.2` 目录三份文件：APK / 源码 / CHANGELOG。
- 直链实测：192103 bytes，SHA-256 `0adf9d0b…f2b80`，与本地 APK 一致。
- 2.21.2 全量 77 项测试，0 failure / 0 error。
- APK：`com.appreplacer.app`，code 109，versionName 2.21.2，签名证书 `91f8bb74…a5cc71`。
- 源码包无 `keys/`、`keystore.properties`、`build/`、`.gradle/`、APK/JKS；`gradlew` 可执行。
- 私有云三份文件回读 SHA-256 与本地一致。

## 限制

- 本机 `adb devices` 为空，未做真机覆盖安装。
- 新分享在旧版本 App 上的实际检查更新未真机点击验证；接口与直链链路已实测。
- 旧分享目录仍存在，但 App 已不再读取它。
