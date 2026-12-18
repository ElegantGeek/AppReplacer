# AppReplacer 4.0.0（正式版）

- 包名：`com.elegantgeek.appreplacer`（versionCode 172）
- APK：`elegantgeek-appreplacer-4.0.0-android.apk`，1,611,126 字节
- SHA-256：`59b3c973a1abd526a6dda9eafda47e4e1eb900d17a82b726bc0e24ae54566a99`
- 签名证书 SHA-256：`91f8bb74ebcd2535c3462eec5c31e021d82bf4701c4207c7fd39d0ac72a5cc71`
- 全量 JVM 单测：316 项，0 失败（`./gradlew testPreviewUnitTest`）

## 破坏性变更

- 包名由 `com.appreplacer.app` 迁至 `com.elegantgeek.appreplacer`，不能覆盖安装旧版；历史 3.x 发布保留。
- 彻底移除微信 / 支付宝小程序原始 ID、影子 Parcel 类、Shizuku 特权启动与快捷方式拉起分支；全部小程序入口 / 教程 / 测试清除。
- 彻底移除广播 `broadcast` 目标；`am broadcast ...` 仅作为 preview-only Shell 命令处理。
- 彻底移除独立文字标记：`KIND_TEXT` / `KIND_BOTH`、`markKind`、页面文字匹配、文字标记展示与识别页「全部 / 文字 / 节点」筛选。旧纯文字标记（无 selector）读取 / 导入时失效过滤，不参与匹配。

## 识别库与规则重构

- 抓取控件与识别活动页统一存入对应应用的「识别」库；识别页每应用分「控件 · N」「活动页 · N」两组，可折叠展开、多选管理、删除。
- 规则编辑器「页面识别」可同时多选控件与活动页，按钮显示「控件 x · 活动页 y」。活动页真正接入匹配：前台 Activity 命中即生效（`jump-activity-matched`）；有活动页条件但未命中的规则不参与该页。
- 目标应用选择器只保留「选择应用 / 快捷方式 / 智能识别」；「活动页面」目标类型与入口移除，组件 / 活动类名输入不再识别为目标。
- 选择控件列表去掉文字 / 节点筛选，只列控件与活动页。
- `cmd` Shell 命令目标保留，维持 preview-only。

## 控件抓取 / 匹配 bug 修复

完整 14 条审计与证据见 `review-notes/R5-capture.md`，本轮落地其中 10 条（含 5 条中危）：

- 选择器记录并校验抓取 Activity（`NodeSelector.activityKey` + `NodeMatcher.currentActivity`），同包多 Activity 不再跨页误命中。
- 点按瞬间 / 恢复 picking 时刷新节点树；抓取失败不再沿用旧快照，避免滚动后旧 bounds 错位；二次兜底只接受可点击节点。
- 不可用选择器（无 viewId / text / desc 且无完整 bounds）拒绝落库并提示。
- 确认保存前按选择器指纹去重，避免同一控件重复生成多条标记。
- 活动类名归一：`.Main` / `pkg/.Main` / `Main` 统一完整类名，活动页记录不再双写；过滤 `androidx.*` / 容器 View 类名冒充 Activity。
- 内容变化（`TYPE_WINDOW_CONTENT_CHANGED`，150ms 限流）也刷新节点快照缓存。
- 新增回归单测覆盖活动页 key 归一、跨 Activity 拒绝、不可用选择器、去重指纹、活动页记录归一与容器类名过滤。

## 更新源

- 检查更新默认使用 GitHub Releases：`https://api.github.com/repos/ElegantGeek/AppReplacer/releases?per_page=100`。
- 正式版只选最新非 prerelease；预览版只选 prerelease；忽略 draft，按 tag 解析语义版本，不跨通道、不降级。
- 要求精确资产 `elegantgeek-appreplacer-<versionName>-android.apk` 与 `SHA256SUMS-<versionName>.txt`；下载后强制校验 SHA-256、包名（与当前安装包一致）、versionName 与正式签名；只允许 https 的 GitHub 域名并逐跳校验重定向；403/429 限流与 404 给出明确提示。
- 设置卡新增「更新源」：GitHub Releases（默认）/ 123 分享源（可选），持久化切换不清空冷却记录。123 分享源切换到新链接 `https://1817773289.share.123pan.cn/123pan/vzovjv-LTfbh?pwd=geek`（分享码 `vzovjv-LTfbh`，提取码 `geek`），新增链接解析/主机校验、新 shareKey/pwd 请求、业务码 5112/5113/5103 映射与官方 CDN 白名单；失效或额度不足时优雅提示切回 GitHub。

## 正式版隔离

- 无 `ConfigTransfer`、`FeedbackActivity`、`Mcp*` 类，无 8765 监听相关类（dex 检索命中 0）。
- 配置导出 / 导入、内嵌反馈、MCP 调试服务仅 preview 提供。

## 已知边界

- 未做真机 / 模拟器 UI 验证。
- 保留 3 条低优先级审计项：节点树主线程构建、异步浮层乐观返回、快照过滤分支 parent/depth 标注与文本包含单向策略；见 `REVIEW-4.0.0.md`。
