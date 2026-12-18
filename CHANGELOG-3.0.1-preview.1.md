# AppReplacer 3.0.1-preview.1（预览通道）

发布日期：2026-12-18
通道：preview（预览，合并原 debug）　包名：`com.appreplacer.app.preview`　versionCode：171　versionName：`3.0.1-preview.1`
签名证书 SHA-256：`91f8bb74ebcd2535c3462eec5c31e021d82bf4701c4207c7fd39d0ac72a5cc71`

> 本轮未做真机/模拟器验证（用户已取消模拟器路线），验证口径为全量代码审核 + 静态审计 + 321 项 JVM 单测。

## 本版改动

### 与正式版共有的修复

- 存储损坏隔离备份 + 规则/标记整表读写锁；更新语义化版本比较、严格选包、https + `123pan.cn` 域名白名单、逐跳重定向校验、字节数与 `SHA256SUMS` 哈希校验、残包清理；无障碍节点回收与服务销毁清理；浮层 Handler 队列清空与 Blur 防御；`launchRule` 锁外启动与失败退避；`ShortcutActivity` / 手动命令异步化；`EgLog` 加载失败降级；签名材料缺失构建期失败；ProGuard 收紧。
- 版本号升至 `3.0.1` / `3.0.1-preview.1`，`versionCode = 171`。

### 预览专属能力（相对正式版保留）

- **配置导出 / 导入**（本轮重点修复）：
  - 文件读取、JSON 解析与写入全部放工作线程，读取上限 2 MB；
  - 导入成功后重建页面，修复“导入完还显示旧规则/旧主题”；
  - 严格条目校验：类型、来源/目标枚举、重复 id、重复快捷方式 key、重复活动页、节点标记必须带选择器、快捷方式来源仅「读取 / 接收」；
  - 事务回滚改用 `commit()` 同步落盘；快捷方式桌面固定放在所有本地写入成功之后，用 pin 返回结果把未确认条目标 stale，不再出现“回滚后桌面残留新图标”；
  - 回滚时若活动页键原本不存在则 `remove` 而不是写空数组。
- **内嵌反馈 WebView**：`FeedbackActivity` 保留在 preview 源码集与 preview Manifest。
- **控件抓取与活动页记录**：`CaptureSession` / `CaptureOverlay` / `ActivityCaptureOverlay`、识别页「抓取控件」「抓取活动页」入口在 preview 保留，继续修主线程遍历与轮询后再考虑进正式版。
- **命令 / 广播 / 微信小程序原始 ID**：`cmd`、`broadcast`、`wxmp`（`gh_...`）在 preview 仍可创建与执行；修复了 `launchWxmp` 立即返回 true 导致失败仍武装会话锁的问题（等待 worker 最多 2.5s 返回真实结果）。
- **MCP 调试服务**（安全加固）：
  - 每次启动生成随机 32 位 hex Bearer 令牌，`/mcp` 无/错令牌返回 401；诊断卡展示 `Authorization: Bearer ...`；
  - `McpService.onDestroy` 调 `McpServer.stop()` 停止 socket、清空令牌与状态；
  - 请求头重复 `Content-Length` 返回 400；通知文案不再写死 8765 端口；
  - 仍仅监听 `127.0.0.1`，仍不进入正式版。

## 产物信息

| 文件 | 字节数 | SHA-256 |
|---|---|---|
| `elegantgeek-appreplacer-3.0.1-preview.1-android.apk` | 2,971,014 | `3c2034e5df1407b94b63f95bc6958890a2853157a6ca042ecdc77ff216c99d49` |

## 测试结果

- `./gradlew :app:testPreviewUnitTest`：321 个测试，0 失败，0 错误（含 previewTest 的 MCP 令牌用例）。
- 新增回归与正式版共用；配置严格校验、Store 隔离、更新加固、MCP 鉴权均有测试覆盖。

## 包内容校验（preview APK）

- 包名 `com.appreplacer.app.preview`，versionName `3.0.1-preview.1`，versionCode `171`，应用名「替换应用 Preview」，`debuggable = true`。
- 签名证书 SHA-256 与正式证书一致。
- dex 含 `ConfigTransfer` / `FeedbackActivity` / `McpServer` / `WeChatWxaShortcut` / `CaptureSession` 等预览专属类。

## 已知风险与未验证项

- 真机全部未验证：配置 SAF 导入导出、WebView 表单提交、抓取会话、微信小程序拉起、MCP 本地实连、更新真实下载安装、无障碍与 Shizuku / Root 链路。
- 抓取会话仍在主线程遍历无障碍树，活动页记录仍有 1s 主线程 ticker，未做真机性能测量。
- 应用/活动选择器主线程查询 PackageManager；主题切换 `recreate()` 重置卡片栈；历史旧包签名口令泄露待用户决定是否轮换证书。