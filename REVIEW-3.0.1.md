# AppReplacer 3.0.1 全量审核与测试报告

- 日期：2026-12-18（UTC+8）
- 范围：`app/src/main` + `app/src/preview` 全部 Kotlin/Java 源码、两份 AndroidManifest、资源、ProGuard、Gradle 构建脚本、全部单测；外加 3.0.0 已发布 APK 与 3.0.1 新 APK 的静态审计。
- 验证口径（重要）：
  - **代码阅读确认**：4 个分区只读审核共逐行读完 ~13,000 行源码（R1 引擎/服务 26 文件、R2 HomeActivity/配置/反馈、R3 Core/更新/MCP/构建/测试、R4 自绘 UI/浮层/抓取），产出 91 条发现；本报告所有“已修复/未修复”均基于代码阅读 + 对应改动。
  - **单测验证**：`JAVA_HOME=<jdk17> ANDROID_HOME=<android-sdk> ./gradlew :app:testPreviewUnitTest` → **321 tests, 0 failures, 0 errors**（29 个结果文件）。本轮新增 17 例回归（`UpdateHardeningTest` 6、`StoreRobustnessTest` 4、`ConfigTransferTest` +5、`McpInspectTest` +2）。
  - **静态审计**：aapt2 badging/xmltree、apksigner、dexdump/strings 校验 3.0.1 双 APK 的版本、签名、Manifest 组件与 release 剥离结果。
  - **未验证**：真机/模拟器全流程未做（用户已取消模拟器路线，见 `TEST-REPORT-3.0.md`）；后台/HTTP/无障碍/Shizuku/Root/SAF/安装器行为均未在真实 Android 设备跑通。

## 一、结论

1. 3.0.0 的核心替换引擎、规则/标记数据层、诊断基础能力整体可用；没有“阻断”级缺陷，发现 **9 条高、37 条中、1 条低-中、42 条低**（另 2 条为核实/待确认记录，共 91 条索引），高/中问题集中在：存储损坏静默回退、更新校验不全、无障碍节点未回收、服务销毁残留浮层、浮层主线程遍历、配置导入事务与刷新、MCP 无鉴权、EGLC 加载失败连锁异常。
2. 已直接修复其中所有可闭环的高/中项（见第四节），并把依赖设备能力或未真机验证的功能从正式版整块隔离到 preview：**配置导出/导入、内嵌反馈 WebView、控件抓取/活动页记录、命令/广播目标、微信小程序原始 ID、MCP（原本即 preview）**。真实实现不编译进 release；release dex 检索 `ConfigTransfer` / `FeedbackActivity` / `WeChatWxaShortcut` / `LaunchParcel` / `CaptureOverlay` / `CaptureSession` / `ActivityCaptureOverlay` / `McpService` / `wxmp-launch` / `抓取控件` / `抓取活动页` 全部为 0。
3. 3.0.1 正式版保留：自动替换引擎全链路（无标记直达、有标记命中、目标锁与交接、桌面来源重新武装、同包 Activity 目标）、规则管理、应用/活动/链接/Intent 智能识别、文字标记与取字浮球、快捷方式读取/接收/临时桌面、诊断五项权限与高级权限、隐藏最近任务、主题、浏览器缓存/Cookie 清理、更新检查与下载安装、运行日志导出、系统浏览器反馈。旧规则/标记/快捷方式/活动页数据读取兼容，不删除不改写。
4. 结论分级说明：**①稳定可用（代码路径闭合且单测覆盖；真机未验证）** ≠ 真机已验证。依赖真实系统/第三方行为的项目在表中明确标注。

## 二、功能级结论表

| 功能名 | 入口 | 结论 | 证据（文件:行号 + 单测/代码路径） | 严重度 | 处置 |
|---|---|---|---|---|---|
| 自动替换：无标记直达 | 规则页保存 → 无障碍服务 | ① | `engine/ReplacementEngine.kt`、`SwapService.kt:360-445`；`EngineTest` / `ReplacementEngineTest` 全绿；修复 R1-01/02/05 | 中→已修 | 保留 release |
| 自动替换：有标记命中 | 标记页 + 服务 `MarkOverlay` | ① | `ReplacementEngine.kt` 标记分支、`NodeMatcher`、`MarkStore`；单测覆盖；节点回收/销毁清理已修 R4-01/02 | 高→已修 | 保留 release |
| 自动替换：目标锁与交接 | 引擎状态机 | ① | `ReplacementEngine.kt` 目标锁/2s 交接；`ReplacementEngineTest`；并发与锁粒度修复 R1-02 | 中→已修 | 保留 release |
| 自动替换：桌面来源重新武装 | HOME 来源规则 | ① | `ReplacementEngine.kt` HOME re-arm 分支；`ReplacementEngineTest` | 低 | 保留 release |
| 自动替换：同包 Activity 目标 | 同包规则 | ① | `ReplacementEngine.kt` 同包交接静默；`ReplacementEngineTest` | 低 | 保留 release |
| 规则新建/编辑/启停/管理态 | 首页规则卡/星芒球长按 | ① | `HomeActivity.kt` 规则卡与编辑器、`Store.saveRules`；`HomeTest`/`States` 截图测试；R2-06 选择器主线程 PM 查询为残余性能项 | 中（残余） | 保留 release（R2-06 待修） |
| 智能识别：应用/活动/链接/Intent | 识别页智能识别卡 | ① | `TargetDetect.kindOf/resolve`、`HomeActivity.kt` smart card；`States.kt` 大量 `TargetDetect` 用例 | 低 | 保留 release |
| 智能识别：命令 | 识别页输入框 | ④ 实现不成立/依赖设备能力 | `TargetDetect.resolve` `cmd` 分支、`Actions.runShell`（`su` 等待 1.5s）；R1-03；release 已拒绝识别与执行 | 中 | **仅 preview**；release 移除创建+执行，旧数据保留 |
| 小程序原始 ID（`gh_...`/`wxmp`） | 识别页输入框 / 旧规则 | ④ | `MiniPrograms`、`WeChatWxaShortcut`、`ShizukuIntentLauncher`、`LaunchParcel`；依赖微信私有 Parcelable/Shizuku 反射（R1-12）；release 跳过 | 中 | **仅 preview**；修复 R1-04 异步假成功 |
| 标记与取字浮球 | 识别页标记 | ① | `MarkOverlay.kt:556`、`MarkPick`；节点遍历回收 R4-01、服务销毁 R4-02 已修；`MarkSessionTest`/`MarkOverlayStyleTest`；主线程遍历（R4-03）只影响抓取会话而非取字面板，残余待真机 | 高→已修 | 保留 release |
| 快捷方式识别：读取已有/接收创建/临时桌面 | 识别页/诊断设置卡 | ①（依赖 HOME 角色） | `Shortcuts.kt`、`PinRequestActivity`、`ShortcutActivity`、`HomeActivity` 角色回调；`ShortcutStaleTest`；R2-13 刷新修复、R1-03 异步化；R1-06 导出组件风险残余（只能触发已存规则合法目标） | 中（残余） | 保留 release |
| 诊断页五项权限（无障碍/后台/使用情况/Root/Shizuku） | 诊断页权限卡 | ① | `HomeActivity` 诊断卡、`RootCheck`、Shizuku 回调；`RootCheckTest`；R1-07 UsageEvents 同步查询残余 | 中（残余） | 保留 release |
| 隐藏最近任务 | 星芒球短按设置卡 | ① | `RecentsVisibility.kt`；设置读写与 `States` 覆盖 | 低 | 保留 release |
| 主题切换 | 星芒球短按设置卡 | ① | `Store.setThemeMode`、`HomeActivity` 主题 chips；R2-12 `recreate()` 重置卡片栈为残余低项 | 低（残余） | 保留 release |
| 浏览器缓存与 Cookie 清理 | 星芒球短按设置卡 | ① | `HomeActivity.clearAppCache` 调 WebView/CookieManager；R2-10 主线程建 WebView 残余 | 中（残余） | 保留 release（后续移后台） |
| 配置导出/导入 | 星芒球短按设置卡「配置」 | ② 有 bug 已修，但未真机验证 | `preview/kotlin/.../ConfigTransfer.kt`、`ConfigTransferFacade.kt`、`HomeActivity` SAF；`ConfigTransferTest` 15 例；R2-01/02/03/04/05/14 已修 | 高→已修 | **仅 preview**（真实实现不进 release） |
| 检查更新与下载安装 | 设置卡「检查更新」/启动检查 | ⑤ 当前内置更新源失效（二轮实测）；代码加固+单测已过 | `Update.kt`；`UpdateChannelTest` 12 例、`UpdateHardeningTest` 6 例；修复 R3-04/05/11/12/24 与 R3-08/09。二轮实测内置 123pan 分享接口返回 5103「此分享不存在」/5107「分享已被取消」，端到端无法工作；见第六节第 6 项 | 外源失效（未修）；代码项已修 | 保留 release；需重建分享并替换 `SHARE_KEY/SHARE_URL` |
| 反馈 | 星芒球长按管理栏 | release ① 系统浏览器；preview 内嵌 WebView ②/⑤ | release `HomeActivity.openFeedback` 改 `ACTION_VIEW`；preview `FeedbackActivity`；R2-07/08 随 preview 隔离 | 中 | release 只留系统浏览器；WebView **仅 preview** |
| 运行日志导出 | 星芒球长按管理栏 | ① | `Log`/`EgLog` 内存缓存兜底（R3-03 已修）、`HomeActivity.exportLog` 写 MediaStore；R2-19 主线程拼接为残余低项 | 高→已修 | 保留 release |
| preview MCP 服务 | preview 诊断页 MCP 卡 | ①（仅 preview） | `preview/kotlin/.../McpServer.kt`、`McpService.kt`；`McpInspectTest` 11 例；R3-02 令牌鉴权、R3-06 onDestroy 已修 | 高→已修 | **仅 preview**（原本即隔离，release dex 命中 0） |
| 控件抓取 / 活动页记录 | 识别页「抓取控件」「抓取活动页」 | ④/③ 依赖无障碍树与主线程性能未验证 | `CaptureSession.kt`、`CaptureOverlay.kt`、`ActivityCaptureOverlay.kt`；R4-03 主线程遍历、R4-04 乐观返回、R4-14 ticker 未真机验证 | 高 | **仅 preview**；release 无入口且三个类被 R8 整体移除；旧节点标记/活动页数据仍可读可匹配 |

## 三、缺陷清单（全量 91 条索引，按严重度排序）

统计：高 **9** 条（R2-01/02/03、R3-01/02/03、R4-01/02/03），低-中 **1** 条（R3-12），中 **37** 条，低 **42** 条；另有 R2-24「requestCode 无冲突（已核实）」、R2-25「BuildConfig.DEBUG 门控待确认」2 条记录（均已处理/排除）。完整触发条件、代码片段、修复建议见 `review-notes/R1-engine-service.md`、`R2-home.md`、`R3-core.md`、`R4-visual.md`（共 1,412 行）。下表给出全部条目、位置与后果速览：

| 编号 | 严重度 | 位置 | 问题与后果 |
|---|---|---|---|
| R2-01 | 高 | HomeActivity.kt:5980-6001`（handleImportConfig）、`HomeActivity.kt:596-612`（refreshStateUnsafe） | 导入成功后内存列表未刷新，页面仍展示旧配置 |
| R2-02 | 高 | HomeActivity.kt:5936-5948`（exportConfig）、`HomeActivity.kt:5964-5977`（handleExportConfig）、`HomeActivity.kt:5980-6001`（handleImportConfig） | 配置导入/导出的 IO、JSON 解析、落盘全部在主线程，无大小上限 |
| R2-03 | 高 | ConfigTransfer.kt:221-256`（apply / catch 回滚）、`ConfigTransfer.kt:239-243 | 导入回滚不完整：已固定到桌面的快捷方式不会被撤销；回滚写盘是异步 apply |
| R3-01 | 高 | Core.kt:478-496 | 规则/标记 JSON 损坏被静默清空，且后续保存会覆盖坏数据 |
| R3-02 | 高 | preview/kotlin/.../McpServer.kt:41-78,152-206 | MCP 端点无本机应用级鉴权，环回仍可被同机其他应用连接 |
| R3-03 | 高 | EgLog.kt:24-26`、`Core.kt:558-581 | EGLC native 加载失败兜底脆弱：类初始化失败后不重试，后续调用 NoClassDefFoundError |
| R4-01 | 高 | MarkOverlay.kt:562-581 | 无障碍节点（AccessibilityNodeInfo）未 recycle，反复扫描后可能耗尽节点缓存 / 拖垮无障碍服务 |
| R4-02 | 高 | SwapService.kt:180-189 | 服务销毁 / 重启时 MarkOverlay 未回收，遗留孤儿浮层窗口与单例实例 |
| R4-03 | 高 | CaptureOverlay.kt:313-320 | 无障碍节点树遍历在主线程同步执行，复杂目标界面可能卡主线程 / 触发 ANR |
| R1-01 | 中 | SwapService.kt:113`（`seenA11yKeys: HashSet<String>`）、`:139`（`focusLogAtByKey: HashMap<String,Long>`）、`:143`（`diagOnce: HashSet<String>`）、`:148`（`usageDiagSigByP | 并发：诊断/去重集合跨线程使用非线程安全容器 |
| R1-02 | 中 | SwapService.kt:966`（`@Synchronized private fun launchRule`）→ `:1009` `launch(...)` → `Actions.kt:251-263` `launchActivity` → `PrivilegeLaunch.kt:64-80` `launchA | 并发/锁：`launchRule` 持服务锁期间执行特权 shell 启动与等待 |
| R1-03 | 中 | Actions.kt:200`（`"cmd" -> ... runShell(target)`）、`:216-244`（`runShell`：`ProcessBuilder("su","-c",command).start()`，`waitFor(1500ms)`）；主线程入口 `ShortcutActivity.kt | 主线程阻塞：`cmd` 目标在主线程同步执行 `su`，最长 1.5s |
| R1-04 | 中 | Actions.kt:279-319`（`launchWxmp`）：`:288` 起裸 `Thread`，`:296-316` 异步查 token / Shizuku 投递，`:318` `return true`；`SwapService.kt:420-439`：`launched` 非空才 `engine.onLa | 状态误判：gh_ 小程序异步拉起却立即记成功并武装来源会话锁 |
| R1-05 | 中 | SwapService.kt:401-411`（同 key 500ms 去重）、`:420-439`（`launched.isNotEmpty()` 才 `onLaunch`）；启动失败路径见 `Actions.kt:253-262`、`PrivilegeLaunch.kt:76-79`。 | 状态机/重试：整组目标全部启动失败时不武装引擎会话，500ms 节拍反复重试 |
| R1-06 | 中 | AndroidManifest.xml:70-74`（`exported="true"`，无 intent-filter、无权限）；`ShortcutActivity.kt:14-25`（按 `rule_id` 查 `Store.rules` 后 `Actions.launch`）。 | 安全/暴露：`ShortcutActivity` 导出且无调用方校验，外部应用可借 `rule_id` 触发已存规则 |
| R1-07 | 中 | SwapService.kt:813-817`（`handleWindowState`）、`:878-882`（`handleContentChange`）、`:938-942`（`retryMarks`）→ `UsageAccess.kt:118-142`（`currentActivityClass`，`queryE | IPC 阻塞：无障碍回调线程同步查询 180s 窗口 UsageEvents |
| R2-04 | 中 | ConfigTransfer.kt:233-237`、`HomeActivity.kt:5988-5997 | 导入的主题 / 隐藏最近任务偏好写入后，当前界面不刷新 |
| R2-05 | 中 | ConfigTransfer.kt:113-146`（parse）、`ConfigTransfer.kt:154-198`（各 list 读取）、`Core.kt:33-46 / 82-97`（Rule.from/Mark.from）、`Shortcuts.kt:47-57`（SavedShortcut.from）、` | 导入校验只做顶层格式与空值，嵌套条目类型 / 枚举 / 去重未校验 |
| R2-06 | 中 | HomeActivity.kt:3542-3543`（pushAppPicker → loadApps）、`HomeActivity.kt:6249-6287`（loadApps）、`HomeActivity.kt:3652-3669`（pushActivityPicker 主线程 PM 查询） | 应用 / 活动选择器在主线程同步查询 PackageManager |
| R2-07 | 中 | FeedbackActivity.kt:36`（硬编码 FORM_URL）、`FeedbackActivity.kt:112-123`（settings）、`FeedbackActivity.kt:125-131`（shouldOverrideUrlLoading） | 反馈 WebView：JS / DOM 存储 / 数据库 / 混合内容全开，外链未做白名单 |
| R2-08 | 中 | FeedbackActivity.kt:138-145`（onReceivedError）、`FeedbackActivity.kt:162-186`（onShowFileChooser）、`FeedbackActivity.kt:222-232 | 反馈页错误判定把子帧错误当成主帧失败；文件选择结果未做 URI 权限说明 |
| R2-09 | 中 | HomeActivity.kt:6334-6336`（onResume 550ms postDelayed）、`HomeActivity.kt:381-396`（renderPage 280ms postDelayed）、`HomeActivity.kt:4702`（collapseRunnable）、`HomeAct | 生命周期结束后未移除延迟回调，匿名 Runnable 持有 Activity |
| R2-10 | 中 | HomeActivity.kt:5917-5933`（clearAppCache） | 清空缓存时在主线程新建并销毁 WebView |
| R2-11 | 中 | HomeActivity.kt:3543`（`if (appList.isEmpty()) appList = loadApps()`）、`HomeActivity.kt:125`（`appList` 字段） | 应用列表进程内永久缓存，安装/卸载后选择器不刷新 |
| R2-12 | 中 | HomeActivity.kt:5784-5789`（themeChip 点击 → recreate）、`HomeActivity.kt:6393-6396`（onSaveInstanceState 只存 page） | 主题切换直接 `recreate()`，牌堆与编辑器草稿全部丢失 |
| R2-13 | 中 | HomeActivity.kt:6357-6380`（requestHomeRole）、`HomeActivity.kt:6382-6391`（consumeRoleCallback） | 临时桌面角色拒绝授权后回调悬挂 |
| R2-14 | 中 | ConfigTransfer.kt:263-270`（rebindShortcuts）、`Shortcuts.kt:64-69 | 导入时快捷方式 stale 判定依赖 PM，工作资料/离线包可能误标 |
| R3-04 | 中 | Update.kt:257-316,553-567 | 下载/校验链路无单测；仅校验包名+版本名+首签名者，未比对字节数/哈希；中断残包在异常分支不清理 |
| R3-05 | 中 | Update.kt:404-420 | 预发布版本比较非语义化：非数字段被丢弃，preview 序号/rc/多段后缀可能误排 |
| R3-06 | 中 | McpService.kt:17-29`、`McpServer.kt:97-105 | 服务销毁不停 MCP socket，accept 线程泄漏到进程结束 |
| R3-07 | 中 | McpServer.kt:31-33,152-206 | MCP HTTP 层：单 accept 线程串行、请求计数非原子、头解析未做重复头/畸形头兜底 |
| R3-08 | 中 | app/proguard-rules.pro:1 | ProGuard 整包 keep，release 代码混淆与类瘦身基本失效 |
| R3-09 | 中 | app/build.gradle.kts:7-10,24-31 | 签名口令读取失败无显式校验，缺失时以 null 口令进 signingConfig |
| R3-10 | 中 | Core.kt:478-512 | 规则/标记 SP 读写为整表 read-modify-write，无并发锁，交错保存可丢更新 |
| R3-11 | 中 | Update.kt:270-303,504-522 | 下载直链未做 scheme/host 白名单，API 与下载均跟随重定向且不校验目标域 |
| R4-04 | 中 | CaptureOverlay.kt:67-71 | 浮层 showTrigger/showControl 离线程乐观返回 true， posted 重试失败时会话卡死到超时 |
| R4-05 | 中 | CaptureOverlay.kt:36 | CaptureOverlay 自己的 main Handler 队列在 hideAll 时未清空，残留回调可复活旧状态 |
| R4-06 | 中 | Blur.kt:12-29 | Blur 纯 Kotlin 盒式模糊在主线程跑，瞬时内存尖峰 + 三趟全像素循环 |
| R4-07 | 中 | HomeActivity.kt:4141-4173 | 背景位图（小图 / 全图 / 裁片）全程未 recycle，旧位图靠 GC 延迟回收，裁片与全图共享像素导致连带驻留 |
| R4-08 | 中 | Blur.kt:15-17 | Blur.of 未防护 `src.copy` 返回 null / 源已回收，存在未防御的 NPE 路径 |
| R4-09 | 中 | CaptureOverlay.kt:497-525 | 卡片构建期间主线程同步读写 SharedPreferences |
| R4-10 | 中 | DockView.kt:271-277 | DockView 背景纵向映射按"背景高 = 全屏高"换算，内容尺寸背景会纵向偏移 |
| R4-11 | 中 | DockView.kt:96-120 | DockView / MorphView / SwipeEditRow 的动画与延迟 Runnable 缺少 detach 清理，视图被动画/Runnable 间接持有 |
| R4-12 | 中 | SplitGroupView.kt:65-107 | SplitGroupView 分屏 / 窄窗宽度兜底可能量错子项高度；展开 post 回调存在重入窗口 |
| R4-13 | 中 | CaptureOverlay.kt:81-105 | 浮层球的垂直位置按整屏度量夹取，未扣除状态栏 / 导航栏 inset，可能落到系统栏下面 |
| R4-14 | 中 | ActivityCaptureOverlay.kt:52-65 | ActivityCaptureOverlay 每秒 ticker 主线程重读窗口列表，卡片打开期间持续占用主线程 |
| R3-12 | 低-中 | Update.kt:451-453 | 目录内 APK 兜底按后缀匹配，可能误选非本应用安装包 |
| R1-08 | 低 | ShizukuIntentLauncher.kt:26`、`:103-118`（成功分支 `:111-113` 未重置 `lastFailure`）、`:127` `failure()`。 | 健壮性：Shizuku 投递成功后不清空 `lastFailure`，失败原因残留 |
| R1-09 | 低 | PrivilegeLaunch.kt:142-146`（`readShellOutput`）、`:196-200`（`runPrivileged`）：裸 `Thread { runCatching { p.waitFor() } }`，未设 daemon，`join(timeoutMs)` 后不中断。 | 资源/线程：特权 shell 超时后等待线程非 daemon 且残留 |
| R1-10 | 低 | SwapService.kt:211-213`（`foreground == null && eventPkg != null` 时写 `lastForegroundPkg = eventPkg`）、`:1274-1279`（`foregroundPackage` 最终回退 `lastForegroundPkg`）。 | 健壮性（需真机确认）：兜底前台包名可被后台事件包名污染 |
| R1-11 | 低 | PrivilegeLaunch.kt:113-120`（`shizukuShell`）、`:168-177`（`startWithShizuku`）：`getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java | 兼容（需真机确认）：Shizuku `newProcess` 反射调用，版本签名漂移风险 |
| R1-12 | 低 | LaunchParcel.java:24-85`（读序）vs `:88-150`（写序）；`AppBrandStatObject.java:10-30`（读）vs `:33-53`（写）；投递点 `ShizukuLauncherService.kt:21-33`。 | 兼容（需真机确认）：逆向 Parcelable 字段顺序靠推断，微信侧反序列化可能错位 |
| R1-13 | 低 | ActivityPageStore.kt:35-39`（`record`：load → upsert → save）、`:66-79`（decode 损坏返回空）；`Shortcuts.kt:155-160`（`upsert`）、`:162`（`find`）、`:137-147`（load 损坏返回空 list）。 | 数据一致性：SP JSON 读-改-写无并发锁；损坏时静默返回空 |
| R1-14 | 低 | SwapService.kt:332`（20ms 重排）、`:384-388`（`scanPageText`）、`:1119-1152`（`nodeSnapshotFor` 读全树）、`:1242-1250`（`collectText` 深度 50 递归）。 | 性能（需真机确认）：20ms 节拍遍历节点树，无背压与有效性校验 |
| R1-15 | 低 | ActivityProbe.kt:32-33`（COMMAND）、`:165-166`（正则 `ActivityRecord\{…`）、`:137-156`（`parseTopActivity` 按 rank 取）。 | 兼容（需真机确认）：`ActivityProbe` 解析依赖 dumpsys 行格式 |
| R1-16 | 低 | CrashGuard.kt:8-12`。 | 健壮性：`CrashGuard.install` 标志非 volatile，重复安装判定单薄 |
| R2-15 | 低 | Ui.kt:357-364`（GhostButton.onDraw 每次 new Paint）、`Ui.kt:319-328`（AccentButton.onDraw 每帧 `setTextColor(skin.accent)`） | 按钮 onDraw 每帧分配 Paint / 重复 setTextColor |
| R2-16 | 低 | Ui.kt:464-496`（Sparkle.bitmap） | Sparkle 星芒位图静态常驻、不回收、未做采样 |
| R2-17 | 低 | Ui.kt:586-607`（Toggle.onTouchEvent） | Toggle 抬起事件未做控件内命中边界校验 |
| R2-18 | 低 | HomeActivity.kt:763-764`、`HomeActivity.kt:773-774`（`advancedBox.getChildAt(0/1)`） | 高级权限展开测量对子节点数做硬编码假设 |
| R2-19 | 低 | HomeActivity.kt:6196-6247`（exportLog） | 日志导出在主线程全量拼字符串并写 MediaStore |
| R2-20 | 低 | HomeActivity.kt:199`、`HomeActivity.kt:600 | markStale 在 onCreate / refreshState 主线程逐条查 PM |
| R2-21 | 低 | drawable-night/ic_launcher_bg.xml`（#070A09）、`values-night/colors.xml`（splash #FF000000）、`values/strings.xml`（仅 a11y_desc） | 资源一致性：夜间图标底色与夜间开屏底色不一致；字符串资源极少 |
| R2-22 | 低 | 全局（固定 dp 行高 70dp/64dp、`setTextSize` sp、`Gravity.END/START` 混用） | 深色模式 / 大字体 / RTL 未做真机验证 |
| R2-23 | 低 | HomeActivity.kt:329-335`（renderPage try-catch）、`HomeActivity.kt:588-594`（refreshState try-catch） | 页面渲染与刷新异常被静默吞掉，用户看不到兜底空态 |
| R3-13 | 低 | Core.kt:863-875 | Root 探针超时 destroy 进程但未关闭流，只读 stdout 忽略 stderr |
| R3-14 | 低 | rust/eglc-ffi/src/lib.rs:459,629 | FFI 用 `JString::default()` 作 session 占位入参，依赖 jni 0.21 默认构造行为，需构建确认 |
| R3-15 | 低 | rust/eglc-ffi/src/lib.rs:784-790 | MCP native 错误被 `unwrap_or_default()` 吞成空串，Kotlin 侧统一记为 -32603，丢失原生错误细节 |
| R3-16 | 低 | EgLog.kt`、`lib.rs:746-764 | Kotlin 门面从不调用 `nativeClose`，Core 句柄常驻到进程结束 |
| R3-17 | 低 | res/drawable-xxxhdpi/`、`res/drawable-night-xxxhdpi/ | 启动图标前景只在 xxxhdpi 密度桶，无默认密度兜底 |
| R3-18 | 低 | app/build/test-results/.../TEST-com.appreplacer.app.DockProbe.xml | 旧类名测试结果残留，与源码 `DragProbe.kt` 不一致 |
| R3-19 | 低 | App.kt:8-11`、`Core.kt:569 | 多进程注释与实际不符：Manifest 无 `android:process`，进程标签硬编码 `main` |
| R3-20 | 低 | Update.kt:99-117,226-231 | 失败分类落盘但冷却判断不消费 `failureKind`（设计如此，备查） |
| R3-21 | 低 | app/src/{preview,release}/jniLibs/ | 仅打包 arm64-v8a + armeabi-v7a，x86_64/x86 设备无 native 库 |
| R3-22 | 低 | McpServer.kt:45-56 | MCP 启动失败仅写日志，`start()` 静默返回，调用方无感知 |
| R3-23 | 低 | CaptureSession.kt:210-241 | 会话状态机：`cancelNow` 清自己 Handler 全部消息；off-main 分支状态可见性依赖 volatile |
| R3-24 | 低 | Update.kt:407-409 | 版本段解析为空时回退字符串比较，非语义比较 |
| R4-15 | 低 | DockView.kt:377-496 | DockView.onDraw 每帧新建多个 Paint / Shader / Rect，动画期 GC 抖动 |
| R4-16 | 低 | DockView.kt:500-514 | DockView 标签超长文本不裁剪，会溢出到相邻格 |
| R4-17 | 低 | DockView.kt:191 | 极窄宽度下 barWidth 可能为负，镜片矩形宽高为负 |
| R4-18 | 低 | AfterLayout.kt:19-56 | AfterLayout 基础设施在生产代码无调用方（休眠代码），潜在强引用保留风险 |
| R4-19 | 低 | MarkOverlay.kt:503-515 | MarkOverlay 面板入场动画在 removePanel 时未显式取消，detach 视图被动画短暂持有 |
| R4-20 | 低 | MarkOverlay.kt:636-640 | MarkOverlay 单例在服务对象替换时不清理旧实例窗口 |
| R4-21 | 低 | CaptureOverlay.kt:766-771 | NodeDrawView 普通节点描边色硬编码蓝色，未跟随皮肤 |
| R4-22 | 低 | SwipeEditRow.kt:31-40 | 手势行 / 选词面板缺少无障碍语义标注 |
| R4-23 | 低 | SplitGroupView.kt | RTL 语言未做镜像布局，组件默认 LTR 假设 |
| R4-24 | 低 | DockView.kt:268,301 | 异常被 `runCatching` / `catch Throwable` 静默吞掉，仅写日志，无降级提示 |
| R4-25 | 低 | LiquidGlass.kt:59-85 | AGSL 着色器编译失败被吞后回退渐变（设计内降级，但需知晓兼容边界） |
| R4-26 | 低 | CaptureOverlay.kt:308 | 快照复用时可能保留上一目标包的旧节点 |
| R2-24 | 已核实 | HomeActivity.kt:65-68`、`FeedbackActivity.kt:37 | requestCode 无冲突 |
| R2-25 | 待确认 | HomeActivity.kt:1097`、`HomeActivity.kt:1099-1199`、`app/build.gradle.kts:41-51 | MCP 调试卡片门控依赖 BuildConfig.DEBUG，preview 变体取值需构建核实 |

### 处置摘要（逐条状态见第五节）

- **已修复**：R1-01、02、03（异步+release 移除）、04（preview）、05；R2-01、02、03、04、05、09（部分，onDestroy 清队列）、13、14（部分，pin 确认标 stale）、25；R3-01、02、03、04、05、06、08、09、10、11、12、24；R3-07（部分：重复 Content-Length/鉴权）；R4-01、02、05、08、26；R4-03、04、14 随「控件抓取/活动页记录」整块移入 preview；R2-07、08 随 WebView 移入 preview；R1-12 随微信小程序移入 preview。
- **未修复（低/中残余）**：R1-06（ShortcutActivity 导出仍保留，见第五节决策）、07、08、09、10、11、13（ActivityPageStore/ShortcutStore 仍未加锁/隔离）、14、15、16；R2-06、10、11、12、15-23；R3-07（计数非原子）、13-23；R4-06、07、09-13、15-25。
- **设计内/仅提示**：R3-20（failureKind 仅落盘不参与冷却）、R4-24（异常统一写日志降级）、R4-25（AGSL 失败回退渐变）。

## 四、从 release 移除 / 屏蔽的功能及理由

| 功能 | 移除方式（确保不进 release） | 理由 | 恢复条件 |
|---|---|---|---|
| 配置导出/导入 | `ConfigTransfer.kt` 移入 `app/src/preview/kotlin`；新增 `ConfigTransferFacade.kt` 仅 preview；HomeActivity 通过 `BuildConfig.PREVIEW` 门控 + 类名反射桥调用，设置卡「配置」区只在 preview 构建；SAF 回调 release 直接 return | 3.0.0 新增即带 3 高 1 中（主线程 IO 无上限、导入后界面不刷新、回滚漏撤桌面图标+异步回滚、条目校验不足），且 SAF/快捷方式 pin 无真机验证 | preview 真机跑通导出→导入→回滚、大文件、主题刷新、桌面图标一致性后进 release |
| 内嵌反馈 WebView | `FeedbackActivity.kt` 与 Manifest 声明迁入 `preview` 源码集/manifest；release `openFeedback()` 只发 `ACTION_VIEW` 系统浏览器 | WebView 开 JS+DOM Storage+Database+混合内容，非 http(s) scheme 直接 ACTION_VIEW 无白名单；外部 WPS 表单未真机验证 | 限制域名白名单、关混合内容/数据库、处理子帧错误后再评估；当前 release 用系统浏览器已满足反馈需求 |
| 控件抓取控件标记 | 识别页两个 addOption 加 `BuildConfig.PREVIEW` 门控；`beginCapture` release 直接 return；`SwapService` 所有 `CaptureSession/CaptureOverlay/ActivityCaptureOverlay` 调用加 `BuildConfig.PREVIEW`，R8 整块移除（dex 命中 0） | R4-03 主线程遍历无障碍树有 ANR 风险、R4-04 离线程乐观返回可卡死会话、R4-05 队列残留；仅预览版真机跑通主流 ROM/分屏/高 dpi 后再进 | 先改异步遍历/事件驱动、命中坐标适配真机验证 |
| 抓取活动页记录 | 同上，`ActivityCaptureOverlay` 随 `CaptureSession.armActivity` 一并移除 | R4-14 每秒主线程读窗口列表 + prefs；无真机验证 | ticker 改事件驱动 + 真机验证 |
| 命令 / 广播目标 | `TargetDetect.resolve` release 拒绝 `cmd`/`broadcast`；HomeActivity 不显示「命令」教程、保存校验拒绝、手动触发跳过；`Actions.launchOutcome`、`SwapService.launchRule/sourceHit` release 跳过；旧规则数据原样保留 | 依赖 Root；`su -c` 最长 1.5s 等待（已异步化但 release 仍不希望依赖外部 root 能力）；用户明确命令识别属于 ④ | preview 验证多机型 root 授权与超时策略后再考虑 |
| 微信小程序原始 ID 直达 | `Actions.canResolve`/`launchOutcome`、`SwapService.sourceHit` release 跳过；`WeChatWxaShortcut`/`LaunchParcel`/`wxmp-launch` 经 R8 从 release dex 移除（命中 0）；旧 wxmp 规则保留数据 | 依赖微信私有 `LaunchParcel` 字段顺序与 Shizuku `newProcess` 反射，版本漂移概率高（R1-11/12） | 多微信版本真机验证并补失败降级后再评估 |

> 说明：以上均不是“只隐藏入口”。release APK 反编译/字符串核验确认：`ConfigTransfer`、`ConfigTransferFacade`、`FeedbackActivity`、`McpService`、`WeChatWxaShortcut`、`LaunchParcel`、`CaptureOverlay`、`CaptureSession`、`ActivityCaptureOverlay`、`wxmp-launch`、`抓取控件`、`抓取活动页`、`配置已导出` 命中 0。仅 `Actions/SwapService` 中保留的 4 处 `preview-only` 守卫日志字符串与 2 处「预览版提供」提示仍在 dex（用于 release 下给旧规则友好提示），不构成功能实现。

### preview 待修清单（优先级 / 建议修法）

| 优先级 | 条目 | 建议修法 |
|---|---|---|
| P0 | R4-04 离线程 showTrigger/showControl 乐观返回 true | 改为 `post` 后回调/状态机确认，失败即收口；或强制主线程调用并断言 |
| P0 | R4-03 无障碍树主线程遍历 | 将 `captureSnapshot` / `scanWords` 的节点遍历放服务 HandlerThread，结果回主线程；限制耗时与节点数，保留回收 |
| P0 | R1-07 无障碍回调同步查 180s UsageEvents | 缓存上次结果 + 异步查询回填，回调用轻量缓存 |
| P1 | R4-14 ActivityCapture ticker | 改窗口变化/内容变化事件驱动，去掉 1s 轮询 |
| P1 | R4-06/R4-07 Blur 主线程与位图泄漏 | 预缩采样 + RenderEffect（API 31+）/降级纯色；显式 recycle 裁片与旧背景 |
| P1 | R2-06 选择器主线程 PM | 列表查询与 `loadLabel` 移至后台线程并做内存/加载态 |
| P1 | R2-10/R2-11 缓存清理与 app 列表缓存 | 清缓存移后台；app 列表缓存增加包变化失效/刷新按钮 |
| P1 | R2-12 主题切换丢卡片栈 | 保存/恢复卡片栈与编辑草稿，或主题应用不重建（局部换肤） |
| P1 | R1-06 ShortcutActivity 导出无调用方校验 | 在快捷方式 Intent 中带每安装随机 token 并校验（需兼容旧快捷方式迁移） |
| P2 | R3-07 / R3-16 / R4-13 / R4-11 等低项 | 计数原子化、nativeClose 时机、inset、detach 清理动画；见各 review-notes |
| P2 | R1-13 ActivityPageStore/ShortcutStore 并发与损坏隔离 | 复用 Store 的锁 + quarantine 模式 |

## 五、已修复项清单（对应缺陷编号）

1. **存储**（R3-01/10、R1-13 部分）：`Store` 规则/标记读取遇坏 JSON 先隔离备份 `*_quarantine` 再回退；整表读写加 `lock`；单测 `StoreRobustnessTest` 4 例。
2. **更新**（R3-04/05/11/12/24、R3-08/09）：semver 化版本比较（预发布数值段比较、正式高于预览）；`pickApk` 优先 `-android.apk` 并排除 debug/源码包；URL 仅 https+123pan.cn 且逐跳重定向校验；`Content-Length`、`apkSize`、`SHA256SUMS-<ver>.txt` 哈希三重校验，失败删包；`UpdateHardeningTest` 6 例；ProGuard 收紧、签名材料缺失构建期 `GradleException`。
3. **无障碍/浮层**（R4-01/02/05/08/26）：`NodeSnapshot` 与 `MarkOverlay` 遍历后回收原生节点（`RawNode.release()`）；`SwapService.onDestroy` 补 `MarkOverlay.forceDismiss`/`MarkPick.clear`/抓取浮层隐藏；`CaptureOverlay.hideAll`、`ActivityCaptureOverlay.hideAll` 清空 Handler；`Blur.of` 判空；`CaptureSession` 释放探测根节点；快照失败用 `NodeSnapshot.empty()` 不再复用旧包节点。
4. **引擎/服务**（R1-01/02/03/04/05、R2-13、R1-03 相关）：并发集合换 `ConcurrentHashMap`；`launchRule` 锁内仅做 250ms 占位、IPC/启动移锁外；整组失败 500ms→8s 指数退避；`ShortcutActivity` 与手动 cmd 触发改工作线程；preview `launchWxmp` 等待 worker 真实结果；临时桌面授权拒绝时清空 `pendingRoleCallback`。
5. **配置导入导出（preview）**（R2-01/02/03/04/05/14）：后台线程 IO + 2 MB 上限；导入成功 `recreate()` 刷新全部状态与主题；严格条目校验（类型/枚举/重复 id/重复 key/节点标记必须带 selector/快捷方式来源白名单）；回滚 `commit()` 且键不存在时 remove；快捷方式 pin 放到本地写入成功后并用确认结果标 stale。`ConfigTransferTest` 由 10 例扩到 15 例。
6. **MCP（preview）**（R3-02/06/07、R2-25）：每进程随机 Bearer 令牌 + 401；`McpService.onDestroy` 停 socket；重复 Content-Length 返回 400；通知文案去掉写死端口；`BuildConfig.PREVIEW` 显式门控；`McpInspectTest` +2 例（共 11 例）。
7. **原生降级**（R3-03）：`EgLog` 捕获 `loadLibrary` 失败并 `isLoaded()`，`Log.init` 走内存兜底。
8. **生命周期**（R2-09 部分、R2-15? 未）：`HomeActivity.onDestroy` 清 decorView/overlay 回调与 `collapseRunnable`。

## 六、仍未解决 / 需用户决策项

1. **签名证书是否轮换（需用户拍板）**：历史云端源码包 `2.39.0-rc11` 含真实 `keystore.properties` 与口令；按 RELEASE.md 红线“不删旧版本、不换签名证书”本次未删未换。建议：若无法从云端彻底删除旧包，则轮换签名证书并发布新包名/迁移说明，需要用户明确授权破例。
2. **ShortcutActivity 导出组件**（R1-06）：为桌面快捷方式落点必须可从系统启动器唤起；当前 release 已无 cmd/wxmp，外部应用最多触发已保存规则的合法目标，风险中低。彻底修复需给快捷方式 Intent 增加每安装随机 token + 旧快捷方式兼容迁移，建议 preview 先做。
3. **真机验证缺口**：本轮全部结论未做真机（用户取消模拟器）。重点待验证：无障碍服务存活/浮层窗口、节点匹配坐标、Shizuku/Root、桌面 HOME 角色与快捷方式 pin、更新真实下载安装、SAF 导入导出、系统浏览器跳转、厂商 ROM。
4. **残余中低缺陷**：R2-06 选择器主线程 PM、R2-10 清缓存主线程 WebView、R2-11 app 列表缓存、R2-12 主题重建丢卡片栈、R1-07 UsageEvents 同步、R4-06 Blur 主线程内存尖峰、R1-13 ActivityPageStore/ShortcutStore 并发、R4-13 浮层 inset、R4-11 动画清理。
5. **构建环境注意**：当前工作区 FUSE（hpvs_fs）上测试结果目录偶发 `Stale file handle`，本轮用临时 init 脚本把测试结果重定向到 `/tmp` 规避；源码/构建脚本无此改动。
6. **内置更新源已失效（二轮复核新增，外部事实）**：对 `Update.kt` 内置的 123pan 分享 `vzovjv-eF8bh` 实测，`share/get` 返回 `code=5103 此分享不存在`，`share/info` 返回 `code=5107 分享已被取消`。因此在用户重新创建分享并替换 `SHARE_KEY/SHARE_URL` 之前，「检查更新」会走到失败提示，下载/校验/安装无法端到端触发；本轮未改动更新源常量。另：本轮 R3-11 域名白名单收紧为 `https + *.123pan.cn`，若 123pan 下载接口返回的 `dispatchList.prefix` 使用其下载 CDN 域（例如 `cjjd15.com` / `123295.com`，WebDAV 下载已见此类跳转域），会被白名单拒绝，因分享已取消当前无法实测该前缀；恢复分享后需实测，必要时在保留逐跳校验与 SHA256 校验的前提下补充官方 CDN 域名白名单。

## 七、前端重构前置评估（MIUIX / Jetpack Compose）

当前形态：**纯 Kotlin + Android 原生 View 全自绘，零第三方 UI 库**。`HomeActivity.kt` 6,500+ 行直接构建/更新 View；`Ui.kt`（608 行）提供 GlassPanel/AccentButton/GhostButton/Toggle/Sparkle；`LiquidGlass.kt`/`Blur.kt`/`DockView.kt`/`MorphView.kt`/`SplitGroupView.kt`/`SwipeEditRow.kt`/`MarkOverlay.kt`/`CaptureOverlay.kt`/`CaptureCardUi.kt`/`ActivityCaptureOverlay.kt` 为自绘容器、动效、浮层；主题靠 `Skin` 数据类与手绘背景。Miuix 是 **Jetpack Compose** 生态的 MIUI 风格组件库，迁过去不是换皮肤，而是换整套 UI 体系：

- **改造范围**：① Gradle 增加 Compose compiler/plugin、Compose BOM、Miuix 及其依赖，Kotlin/AGP 版本协同；② 主题/材质体系重做（`Skin` 三档主题、液态玻璃背景/模糊/AGSL 透镜、色板/形状/排版映射到 Miuix theme + 自定义 Modifier）；③ 页面与卡片：首页规则卡/识别页/诊断页/设置卡/更新卡/反馈/规则编辑器/应用与活动选择器全部重写为 Composable，`HomeActivity` 6,500 行与自绘 View 类退场或只保留极薄宿主；④ 动效：底部三格胶囊 + 星芒球、Dock/Morph、牌堆卡片入退场、裂开高级权限条、滑动行、抓取球/选词面板（其中浮层位于无障碍服务 `TYPE_ACCESSIBILITY_OVERLAY` 窗口，需要单独保留 View 或 ComposeView + 生命周期方案）；⑤ 测试与截图：`States.kt`/`Shots.kt` 大量按 View 树断言与 Robolectric 截图需迁移 Compose UI Test/Paparazzi/Roborazzi，预计重写大部分 UI 测试；⑥ R8/打包：Compose runtime 增加包体与方法数，需更新 ProGuard 与 release 体积评估。
- **风险**：迁移期双 UI 栈并存导致包体与维护复杂度上升；自绘玻璃/模糊在 Compose 下的性能与 API 26–32 降级需重测；无障碍浮层不能直接复用 Activity 的 Compose 生命周期；大量既有截图测试失效带来回归风险；UI 重写期间业务逻辑容易被误改。
- **本次已做的解耦准备**：配置导入导出与内嵌反馈页已移出 main 到 preview 源码集，业务层 `ConfigTransfer` 与 UI 解耦、可被任何 UI 调用；MCP 保持源码集隔离；`ReplacementEngine` 与各 Store 保持纯 Kotlin/数据层；后续建议先把 `HomeActivity` 各卡片拆成“数据/状态 → 渲染函数”两段（如 `renderXxxCard(state)`），并把卡片渲染集中到独立 builder，避免业务写进自绘 View；再分页面（设置/识别/诊断/规则卡）逐块迁移，保留替换引擎与 Store 不动。

## 八、版本、产物与发布

- 版本：release `3.0.1`（versionCode 171，包名 `com.appreplacer.app`）；preview `3.0.1-preview.1`（versionCode 171，包名 `com.appreplacer.app.preview`）。两通道共用正式签名证书 `91f8bb74ebcd2535c3462eec5c31e021d82bf4701c4207c7fd39d0ac72a5cc71`。
- release APK：`elegantgeek-appreplacer-3.0.1-android.apk`，1,611,122 字节，SHA-256 `42e48bf491fe59ff7d9f36ce3a62eb88d6159e03830a88eb04dac7653763a160`。
- preview APK：`elegantgeek-appreplacer-3.0.1-preview.1-android.apk`，2,971,014 字节，SHA-256 `3c2034e5df1407b94b63f95bc6958890a2853157a6ca042ecdc77ff216c99d49`。
- 私有云：`/webdav/versions/3.0.1/` 与 `/webdav/versions/3.0.1-preview.1/`（各 4 件，旧版本目录保留）。
- GitHub：仓库 https://github.com/ElegantGeek/AppReplacer ；Release https://github.com/ElegantGeek/AppReplacer/releases/tag/v3.0.1 与 https://github.com/ElegantGeek/AppReplacer/releases/tag/v3.0.1-preview.1 。
- 文档：`CHANGELOG-3.0.1.md`、`CHANGELOG-3.0.1-preview.1.md`、根 `README.md` 已同步；`TEST-REPORT-3.0.md` 已改写为「未做真机验证（用户已取消模拟器路线）」。

## 九、二轮复核（发布后）

- **范围**：对照 3.0.1 最终提交 `c98234f`，复核 release 隔离路径、更新校验链路、提交内容与发布一致性；未改动 APK。
- **release 隔离复核（代码阅读 + APK 静态）**：`HomeActivity.PreviewConfigBridge` 仅在 `BuildConfig.PREVIEW=true` 分支执行，release 中为常量假；`openFeedback()` 在 release 直接走系统浏览器；`SwapService`/`CaptureSession`/抓取入口与 `cmd/broadcast/wxmp` 保存校验均有 `!BuildConfig.PREVIEW` 或等价的 release 拒绝；3.0.1 release dex 对 preview 类/字符串命中 0、Manifest 无 `FeedbackActivity`/`McpService`，与 321 项单测结果一致（29 个 XML，0 failures / 0 errors）。
- **发布一致性复核**：私有云两个版本目录各 4 件回读 `sha256sum -c` 全部 OK；根 `/webdav/README.md` 回读与本地新版一致且保留 3.0.0 及更早版本目录；GitHub `v3.0.1`（Latest、非 prerelease）与 `v3.0.1-preview.1`（Pre-release）各 4 资产，`gh release download` 后校验单全部 OK；旧 Release/旧云端目录未删。
- **二轮新增问题 1（外部阻断，需处理）**：内置更新分享已取消（见第六节第 6 项），导致「检查更新与下载安装」在当前状态下不可用；属于外部分享失效而非代码回归，但影响该功能验收，需重建分享/替换常量后再复验。
- **二轮新增问题 2（待验证风险）**：更新下载的 `*.123pan.cn` 白名单可能过窄（123pan 下载 CDN 常为 `cjjd15.com` / `123295.com`），因分享已取消无法实测真实 `prefix`；恢复分享后优先确认。
- **结论**：代码修复与 preview 隔离未见回归；321 项单测全绿、双 APK 与云端/GitHub 资产哈希一致。上述 2 项为二轮复核新增的未闭环项，未阻塞发版，但「检查更新」需在修复外部分享后重新纳入已验证范围。
