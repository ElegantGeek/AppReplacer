# AppReplacer 4.0.0-preview.1（预览版）

- 包名：`com.elegantgeek.appreplacer.preview`（versionCode 172，debuggable）
- APK：`elegantgeek-appreplacer-4.0.0-preview.1-android.apk`，3,369,783 字节
- SHA-256：`19c13c02a857950db6241c2d234c57063b8d5a09a6729d9074577517019c2502`
- 签名证书 SHA-256：`91f8bb74ebcd2535c3462eec5c31e021d82bf4701c4207c7fd39d0ac72a5cc71`
- 全量 JVM 单测：316 项，0 失败（`./gradlew testPreviewUnitTest`）

## 破坏性变更

- 包名由 `com.appreplacer.app.preview` 迁至 `com.elegantgeek.appreplacer.preview`，不能覆盖安装旧预览版；旧版可用导出 / 导入迁移（导入时自动过滤失效规则与纯文字标记）。
- 彻底移除微信 / 支付宝小程序原始 ID、影子 Parcel 类、Shizuku 特权启动与快捷方式拉起分支。
- 彻底移除广播 `broadcast` 目标。
- 彻底移除独立文字标记：`KIND_TEXT` / `KIND_BOTH`、`markKind`、文字匹配、文字标记展示与识别页筛选；旧纯文字标记读取 / 导入时失效过滤。

## 识别库、规则与控件修复

- 与正式版 4.0.0 相同：识别库每应用「控件 / 活动页」双组折叠与多选管理；规则「页面识别」同时多选控件与活动页并真正参与匹配；移除活动页面目标类型与控件文字筛选。
- 与正式版 4.0.0 相同：控件抓取 / 匹配修复 10 条（Activity 校验、快照刷新、不可用选择器拒绝、去重保存、活动类名归一与容器过滤、内容变化缓存刷新等），新增回归单测。
- `cmd` Shell 命令目标保留 preview-only。

## 更新源

- 默认 GitHub Releases；preview 通道只认 prerelease（如 `v4.0.0-preview.1`），要求精确 APK 与 SHA256SUMS 资产，强制校验 SHA-256 / 包名 / versionName / 签名与 GitHub 域名白名单。
- 设置卡新增「更新源」可切换到 123 分享源：切换到新链接 `https://1817773289.share.123pan.cn/123pan/vzovjv-LTfbh?pwd=geek`（分享码 `vzovjv-LTfbh`，提取码 `geek`），新增链接解析/主机校验、新 shareKey/pwd 请求、业务码 5112/5113/5103 映射与官方 CDN 白名单；失效或额度不足时优雅提示切回 GitHub。

## 预览专属能力

- 配置导出 / 导入（`ConfigTransfer`）：新增 `activityIds` 校验；旧 wxmp / alimp / broadcast / activity 目标与无 selector 的纯文字标记读取时跳过，不阻塞其余配置迁移；重复保留项 id 仍拒绝。
- 内嵌反馈页 `FeedbackActivity` 与 MCP 调试服务保留（仅 127.0.0.1，带 Bearer 令牌）。

## 已知边界

- 未做真机 / 模拟器 UI 验证。
- 保留低优先级审计项：节点树主线程构建、异步浮层乐观返回、快照过滤分支 parent/depth 标注、文本包含单向策略；详见 `REVIEW-4.0.0.md`。
