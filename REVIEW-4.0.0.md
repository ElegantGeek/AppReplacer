# AppReplacer 4.0.0 复核报告

- 日期：2026-12-18（UTC+8）
- 范围：小程序/广播/文字标记删除、识别库与规则重构、控件抓取/匹配审计修复、包名迁移、GitHub 更新源、双通道构建与发布。
- 证据来源：全量源码静态复核、`review-notes/R5-capture.md` 只读审计、`./gradlew testPreviewUnitTest` 316 项单测、双 APK 构建与 `aapt2` / `apksigner` / dex 检索。
- 说明：本轮未做真机 / 模拟器 UI 验证；涉及无障碍窗口、So 探针、浮层交互的结论为静态与单测口径。

## 一、删除与隔离清单

| 项目 | release | preview | 核对 |
|---|---|---|---|
| 微信/支付宝小程序（`MiniPrograms.kt`、`WeChatWxaShortcut.kt`、`com/tencent/mm` 影子类、`IPrivilegedLauncher.aidl`、`ShizukuIntentLauncher`/`ShizukuLauncherService`、`Actions`/`Core`/`HomeActivity`/`SwapService` 分支、`WeChatParcelTest`） | 已删 | 已删 | 源码 grep 0 处可执行引用；旧 `wxmp/alimp` 规则由 `Rule.isSupported` 过滤；dex 无旧类 |
| 广播 `broadcast` 目标与入口 | 已删 | 已删 | `TargetDetect` / `Actions` / 编辑器均无入口；`am broadcast ...` 仅按 `cmd` 处理 |
| 独立文字标记（`KIND_TEXT`/`KIND_BOTH`、`markKind`、`MarkMatch` 文字路径、`MarkOverlay` 文字取字、识别页筛选） | 已删 | 已删 | `Mark` 仅保留 `selector`；`isValid` 要求 `selector.isUsable()`；旧无 selector 标记读取/导入过滤 |
| 控件标记 / 抓取 / 活动页识别 | 保留 | 保留 | 识别库重构见下 |
| `cmd` Shell 命令 | preview-only | preview-only | `BuildConfig.PREVIEW` gating；release 无创建/执行入口 |
| `ConfigTransfer` / `FeedbackActivity` / MCP | 无（dex 命中 0） | 有 | 3.0.1 的通道隔离继续生效 |

## 二、识别库与规则重构

- 识别页：每个应用下分「控件 · N」「活动页 · N」两组，组头可折叠 / 展开（`collapsedControlGroups` / `collapsedActivityGroups`），支持管理态多选与删除；删除控件同步清理引用，删除活动页同步更新规则 `activityIds`。
- 规则编辑器：「页面识别」改为从识别库同时多选控件与活动页（`openMarkPicker` 双段列表，无全部/文字/节点筛选）；按钮显示「页面识别 · 控件 x · 活动页 y」；保存写 `Rule.activityIds`。
- 活动页匹配：`ReplacementEngine` 新增 `activityPageIds` / `activityRuleHit`。无活动页条件的规则始终 eligible；有活动页条件的规则仅在前台 Activity 命中时参与；`jump-activity-matched` 直接放行整组 eligible 规则；无匹配返回 `WAIT(activity-not-matched)`。
- 目标类型：`TargetRules`、`TargetDetect`、`Actions`、规则编辑器仅保留 app / url / intent / shortcut / cmd；「活动页面」目标按钮与选择器移除；活动组件 / 活动类名输入返回无法识别。
- 兼容读取：`Rule.normalize` 将旧 `sourceKind=activity` 归一为 `app + activityIds`；配置导入继续支持旧格式字段读取后按 `isSupported` 跳过失效规则，不阻塞整包。

## 三、控件抓取/匹配 bug 审计与修复（R5）

原始 14 条问题、复现依据与建议见 `review-notes/R5-capture.md`。本轮修复 10 条：

| 编号 | 严重度 | 问题 / 复现依据 | 修复点 | 测试 |
|---|---|---|---|---|
| R5-01 | 中 | `selector.activity` 只写不读，同包不同 Activity 同名控件跨页误命中（`NodeMatcher.match` 无 activity 比较） | `NodeSelector.activityKey()` 归一；`NodeMatcher.match(..., currentActivity)` 不一致返回 null，旧数据空 activity 放宽；`SwapService` 传入当前前台类名 | `selectorActivityKeyNormalizesAllFormats`、`nodeMatcherRejectsSamePackageDifferentActivity` |
| R5-02 | 中 | 抓取快照只在打开/开始抓取采一次，picking 中滚动刷新后点按用旧 bounds 错位（`CaptureOverlay.hitTest`/`resumePicking`） | `resumePicking` 与 `hitTest` 点按瞬间重新 `captureSnapshot` 并替换快照、重绘 | 静态复核；快照提供器不可在 JVM 单测注入，未做 UI 单测 |
| R5-03 | 中 | 不可用选择器（无 viewId/text/desc 且无完整 bounds）仍落库，永不命中（`confirmMark` 无守卫，`Mark.isValid` 仅判非空） | `confirmMark` 校验 `selector.isUsable()` 拒绝并提示；`Mark.isValid()` 纳入 `selector.isUsable()`，读取时过滤死标记 | `unusableSelectorIsInvalidAndRejected` |
| R5-04 | 中 | Activity 规范化只拦 `android.`，`androidx.*`/容器 View 被记录为 Activity（`SwapService.normalizeCaptureActivity`、`CaptureSession` 事件回退） | 扩充框架/容器前缀与 `*View/*Layout/*Container/*Window/*Panel/*DecorView` 后缀过滤；事件回退类名同样走归一函数 | `captureActivityNormalizationRejectsContainerAndAllowsActivity` |
| R5-05 | 中 | 确认保存无去重，同一控件重复生成多条 Mark | 新增 `NodeSelector.fingerprint()` 与 `CaptureResult.sameSelector()`；`confirmMark` 命中既有选择器跳过并提示 | `sameSelectorFingerprintDetectsDuplicateCaptures` |
| R5-06 | 中低 | 活动页记录按原始字符串去重，`.Main` 与完整类名双写 | `ActivityPageStore.normalizeCls()`，`record`/`remove`/`upsert`/`replaceAll` 统一归一后比较存储 | `activityPageStoreNormalizesShortAndFullClassToSingleEntry` |
| R5-07 | 中低 | 不可见节点二次兜底可能选中离屏 / 过期控件 | 二次兜底仅接受 `clickable` 节点 | 静态复核；未做 UI 单测 |
| R5-09 | 低 | `beginPicking` 取根失败回退旧快照，继续用过期树 | 改为失败清空快照、toast 并阻止进入 picking | 静态复核；未做 UI 单测 |
| R5-10 | 低 | 快照缓存只响应窗口状态事件，内容变化复用旧树 | `TYPE_WINDOW_CONTENT_CHANGED` 也清缓存，150ms 限流防动画每帧重建 | 静态复核；无仪器化设备验证 |
| R5-13 | 低 | `selector.activity` 同时存在全类名与 `pkg/cls` 格式，校验会误判 | 读写统一归一为完整类名（`fromSnapshot`/`fromNode` 调 `normalizeActivity`）；比较用 `activityKey()` | `selectorActivityKeyNormalizesAllFormats` |

未修（保留低优先级并记录）：

- R5-08：快照过滤分支 parent/depth 指向被过滤祖先；当前扁平匹配不依赖该字段，改动涉及树结构，留待后续。
- R5-11：浮层离线程 show 乐观返回 true，极端失败要靠会话超时收口；当前点击链路都在主线程。
- R5-12：节点树在主线程同步遍历，复杂页面掉帧风险；上后台线程涉及会话状态重排，留待真机专项。
- R5-14：文本包含策略单向，长句被截短可能落空；双向包含有误命中风险，暂保守保留。

## 四、4.0.0 包名与更新源

- `namespace` / `applicationId`：release `com.elegantgeek.appreplacer`，preview `com.elegantgeek.appreplacer.preview`；源码目录、manifest 组件、测试包名、`Update.channelOf` 等同步迁移；`versionCode 172`，`versionName 4.0.0` / `4.0.0-preview.1`。
- 更新源：`UpdateSource` 默认 `GITHUB`，`getSource` / `setSource` 持久化且不清冷却；GitHub API 拉取 releases，按通道筛选（draft 忽略；release 只选 `!prerelease` 且正式 tag；preview 只选 `prerelease` 且 `-preview` tag；取最高语义版本）；精确资产 APK + `SHA256SUMS-<version>.txt` 均必需；GitHub 域名白名单（`github.com`/`api.github.com`/`*.githubusercontent.com`，含 objects/release-assets）逐跳校验；403/429 限流与 404 明确报错。
- 下载校验强制：SHA-256（缺校验单直接拒绝）、包名（与当前安装包一致）、versionName、正式签名证书一致后才交系统安装器。123 分享源已切换为新分享 `https://1817773289.share.123pan.cn/123pan/vzovjv-LTfbh?pwd=geek`（分享码 `vzovjv-LTfbh` / 提取码 `geek`）：`parseShareLink` 校验 https + `*.123pan.cn` 主机与 `/123pan/<key>` 路径并解析提取码；`shareGetUrl` / `shareDownloadInfoBody` 使用新 key/pwd；`parseShareFolder` 解析目录与 Next；`parseShareDownloadUrl` 解析 dispatch prefix + downloadPath 并过白名单；业务码 5112/5113/5103 等映射为可读错误并提示切换 GitHub Releases。白名单扩展 123 官方 CDN `*.123295.com` / `*.cjjd15.com`。实网探测：新分享 `share/get` 列表接口可正常读取 `AppReplacer/versions/<版本>`（含 5 个历史版本目录），`download/info` 返回 5112（分享方下载流量/登录付费限制，客户端无法绕过），App 会明确提示切回 GitHub；GitHub 仍为默认源。
- 设置卡新增「更新源」切换 UI，选中态与说明文案随来源更新；切换后重建设置卡。

## 五、测试与构建结果

- 全量单测：`./gradlew testPreviewUnitTest`，28 个测试类、316 项，0 失败 / 0 错误。
  - 新增 / 调整：`GitHubUpdateTest`（15 项，JSON 解析、通道筛选、资产严格匹配、sums 校验、GitHub 白名单、限流/404 分类、来源持久化）、`ShareUpdateTest`（11 项，新分享链接解析/主机校验、请求 key/pwd、目录解析、下载直链与 CDN 白名单、5112/5113/5103 错误映射）、`EngineTest` / `ReplacementEngineTest`（活动页条件与节点门控）、`NodeCoreTest`（R5 修复回归）、`MarkStoreCompatTest`（旧纯文字过滤 / 控件选择器往返）、`ConfigTransferTest`（旧规则/旧文字标记跳过、`activityIds` 往返）等。
- 构建：`:app:assembleRelease` 与 `:app:assemblePreview` 成功。
  - release APK：包名 `com.elegantgeek.appreplacer`，versionName `4.0.0`，versionCode `172`，应用名「替换应用」，1,611,126 字节，SHA-256 `59b3c973a1abd526a6dda9eafda47e4e1eb900d17a82b726bc0e24ae54566a99`。
  - preview APK：包名 `com.elegantgeek.appreplacer.preview`，versionName `4.0.0-preview.1`，versionCode `172`，应用名「替换应用 Preview」，3,369,783 字节，SHA-256 `19c13c02a857950db6241c2d234c57063b8d5a09a6729d9074577517019c2502`。
  - 两包证书 SHA-256 均为 `91f8bb74ebcd2535c3462eec5c31e021d82bf4701c4207c7fd39d0ac72a5cc71`；ABI `arm64-v8a` + `armeabi-v7a`。
  - release dex 检索 `McpService` / `ConfigTransfer` / `FeedbackActivity` / `MiniPrograms` / `WeChatWxa` / `com/tencent/mm` 均 0 命中；preview dex 含 `McpService` 与 `ConfigTransfer`。

## 六、未验证项 / 风险

- 无真机验证：活动页识别探针、抓取浮层刷新、无障碍节点树主线程性能、Shizuku/Root 权限链路、系统安装器实际拉起。
- 123 分享源仍可能受 CDN 白名单与既有分享失效影响；GitHub 源默认，无需依赖该分享。
- 包名变更导致无法覆盖升级旧 3.x；旧 release 无导出迁移能力，需重新配置或手动记录规则。
- Git 仓库/源码包不含 `keys/`、`keystore.properties`、口令或构建产物，发布前另行自检。
