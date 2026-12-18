# AppReplacer 3.0.1（正式通道）

发布日期：2026-12-18
通道：release（正式）　包名：`com.appreplacer.app`　versionCode：171　versionName：`3.0.1`
签名证书 SHA-256：`91f8bb74ebcd2535c3462eec5c31e021d82bf4701c4207c7fd39d0ac72a5cc71`

> 本轮未做真机/模拟器验证（用户已取消模拟器路线），验证口径为：全量代码审核（91 条发现）+ 静态审计（Manifest / 资源 / 构建 / dex）+ 单测（321 例全绿）。

## 本版改动

### 正式版移除 / 隔离的功能（真实实现不进 release APK）

- **配置导出 / 导入**：`ConfigTransfer` 与导入导出处理代码迁入 preview 源码集，正式版设置卡不再出现该区；主工程仅保留通过类名的预览桥调用（release 经 R8 剥离，dex 检索 `ConfigTransfer` 命中 0）。原因：3.0.0 新增功能存在主线程 IO、导入后界面不刷新、回滚不完整、条目校验不足等 4 项高/中缺陷且无真机 SAF 验证；preview 保留并修复。
- **内嵌反馈 WebView**：`FeedbackActivity` 及其 Manifest 声明迁入 preview 源码集；正式版「反馈」改用系统浏览器 `ACTION_VIEW` 打开固定 WPS 表单。原因：WebView 开 JS / DOM 存储 / 数据库 / 混合内容、外链无白名单，且无真机验证；dex 检索 `FeedbackActivity` 命中 0。
- **命令 / 广播目标**：正式版不再在智能识别里提供「命令」说明、保存校验拒绝 `cmd` / `broadcast`、引擎与手动触发跳过这两类旧规则（旧规则数据原样保留，切回 preview 可用）；dex 检索相关执行代码已随门控剥离。
- **微信小程序原始 ID（`gh_...` / `wxmp`）**：正式版 `canResolve` 返回 false、执行与来源命中全部跳过；依赖微信私有 `LaunchParcel` 反序列化与 Shizuku 代理的代码只保留在 preview 可执行路径，release dex 中 `WeChatWxaShortcut` / `LaunchParcel` / `wxmp-launch` 命中 0。
- **控件抓取会话与活动页记录会话**：正式版识别页不再展示「抓取控件」「抓取活动页」，`CaptureSession` / `CaptureOverlay` / `ActivityCaptureOverlay` 在 release dex 中整体被 R8 移除（检索命中 0）；已有节点标记、活动页数据继续读取、展示并参与引擎匹配，不被删除或改写。

### 修复（正式版与预览版同步）

- **存储可靠性**：`Store.rules/marks` 遇坏 JSON 时先把原始串写入 `rules_json_quarantine` / `marks_json_quarantine`（附时间戳）再回退空表，不再静默丢数据；规则/标记整表读写加锁消除交错保存丢更新。
- **更新安全**：版本比较改为语义化（支持 `-preview.N` 数值段、正式版高于同核预览版）；APK 选包优先 `elegantgeek-appreplacer-<ver>-android.apk` 并排除 debug/源码包；下载直链与 API 仅允许 `https` + `123pan.cn` 域名，手动跟随重定向逐跳校验；校验 `Content-Length` 与实际写入字节数、`apkSize`；下载后拉取同目录 `SHA256SUMS-<ver>.txt` 比对 SHA-256，不匹配/缺校验单/残包均删除并拒绝安装。
- **无障碍与浮层**：`MarkOverlay.scanWords` 与 `NodeSnapshot` 遍历后回收 `AccessibilityNodeInfo`；`SwapService.onDestroy` 补 `MarkOverlay.forceDismiss`、`MarkPick.clear` 与抓取浮层关闭；`CaptureOverlay.hideAll` / `ActivityCaptureOverlay.hideAll` 清理各自 Handler 队列；`Blur.of` 对已回收/空位图与 `copy` 返回 null 做防御。
- **替换引擎 / 服务**：诊断去重集合改为并发容器；`launchRule` 不再持服务锁做 Shizuku/Root 启动，仅锁内做 250ms 规则级占位；整组目标全失败时按 500ms→8s 指数退避，避免 500ms 重试风暴；`ShortcutActivity` 与手动命令触发改工作线程，不再阻塞主线程；预览版 `launchWxmp` 等待 worker 返回真实结果，不再先把失败当成功武装会话锁。
- **原生加载降级**：`EgLog` 类初始化捕获 `loadLibrary` 失败并提供 `isLoaded()`，`Log.init` 在无 native 库 ABI 上直接走内存缓存兜底，不再抛 `ExceptionInInitializerError` / `NoClassDefFoundError`。
- **构建与签名**：release/preview 增加 `BuildConfig.PREVIEW` 开关；`keystore.properties` 或 `keys/release.jks` 缺失时构建期直接失败并给出明确提示；ProGuard 由整包 keep 收紧为仅保留 Manifest 入口组件公开/保护成员、Shizuku 与 EGLC JNI 门面，R8 可正常裁剪未用类。

### 预览版（3.0.1-preview.1）额外修复

- 配置导入：导出/读取/解析/写入全部移到工作线程，读取上限 2 MB；导入成功后重建 Activity 以刷新列表、主题与隐藏最近任务；导入校验新增类型、枚举、重复 id、节点标记必须带选择器、快捷方式来源白名单等；导入事务先写全部本地存储、失败用 `commit()` 回滚，快捷方式固定放到全部本地写入成功之后，并用 pin 确认结果把未固定条目标为 stale。
- MCP：启动生成每进程随机 32 位 hex 令牌，`/mcp` 请求必须带 `Authorization: Bearer <token>`，否则 401；诊断卡展示令牌；`McpService.onDestroy` 调用 `McpServer.stop()` 停止 socket 并清理状态；通知文案不再写死 8765。

## 产物信息

| 文件 | 字节数 | SHA-256 |
|---|---|---|
| `elegantgeek-appreplacer-3.0.1-android.apk` | 1,611,122 | `42e48bf491fe59ff7d9f36ce3a62eb88d6159e03830a88eb04dac7653763a160` |

## 测试结果

- 命令：`JAVA_HOME=<jdk17> ANDROID_HOME=<android-sdk> ./gradlew :app:testPreviewUnitTest`
- 结果：**321 个测试，0 失败，0 错误**（29 个测试结果文件，main 27 个测试文件 + previewTest 1 个）。
- 新增回归：`UpdateHardeningTest` 6 例（semver、选包、域名白名单、校验单解析、SHA-256）、`StoreRobustnessTest` 4 例（坏 JSON 隔离 / 正常读写）、`ConfigTransferTest` +5 例（严格校验）、`McpInspectTest` +2 例（Bearer 令牌、随机 token），共 +17 例。

## 包内容校验（release APK）

- 包名 `com.appreplacer.app`，versionName `3.0.1`，versionCode `171`，应用名「替换应用」，不可调试。
- 签名证书 SHA-256 与正式证书一致。
- dex 检索 `ConfigTransfer` / `FeedbackActivity` / `McpService` / `WeChatWxaShortcut` / `LaunchParcel` / `CaptureOverlay` / `CaptureSession` / `ActivityCaptureOverlay` / `wxmp-launch` / `抓取控件` / `抓取活动页` 全部命中 0。

## 已知风险与未验证项

- **未做真机验证**：安装、启动、无障碍授权、Root/Shizuku、取字浮球、快捷方式角色、系统浏览器跳转、应用内更新真实下载/安装、SAF 导入导出均只经代码阅读与 JVM 单测，未在真机跑通。
- 剩余已知中低风险：`ShortcutActivity` 仍 `exported=true`（桌面快捷方式落点需要；仅能触发已存规则的合法目标，不能注入命令）；取字扫描仍在主线程遍历节点树；应用/活动选择器主线程查询 PackageManager；主题切换 `recreate()` 会重置卡片栈；Blur 主线程盒式模糊在低端机未实测；仅打包 arm64-v8a / armeabi-v7a。
- 历史遗留：旧云端源码包 2.39.0-rc11 含真实 `keystore.properties`，因发布红线不删旧包、不换证书，需用户决定是否轮换签名证书。

## 相对预览通道缺少

- 配置导出 / 导入、内嵌反馈 WebView、控件抓取控件标记、抓取活动页记录、命令/广播目标、微信小程序原始 ID 直达、MCP 调试服务（`McpServer` / `McpService` / `McpBridge`）与可调试能力均仅在 preview。