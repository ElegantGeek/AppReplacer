# 2.21.2

2026-11-24

更新源切换到新的 123 云盘分享链接，并适配新的分享目录层级。

## 更新源

- `Update.SHARE_URL` 改为 `https://1817773289.share.123pan.cn/123pan/vzovjv-eF8bh?pwd=ikun`。
- `SHARE_KEY` / `SHARE_PWD` 同步更新为新分享的 key 与提取密码。
- 目录解析不再写死 `My project / AppReplacer / versions`：优先识别根目录直接是 `AppReplacer` 的新分享，也保留旧分享 `My project / AppReplacer / versions` 的兼容。
- 仍然逐层读取版本目录、取最高语义版本；发现更高版本后走 `POST /api/v2/share/download/info` 抓临时直链，应用内下载、校验、交给系统安装器。
- 已实测新分享：`AppReplacer / versions / 2.21.1` 可读，APK 直链下载回来 192019 bytes，SHA-256 `49907eb3…b17f91` 与本地一致。

## 兼容

- 版本 2.21.2 / code 109，可从 2.21.1 直接覆盖安装。
- 包名、签名、通知渠道和数据模型不变。
