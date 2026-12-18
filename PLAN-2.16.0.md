# 2.16.0 Review 档案

日期：2026-11-23

## 这轮用户反馈拆成 6 条

1. 来源和“替换为”共用同一套“应用 → 活动页面”选择窗口。
2. 应用选择器列出全部 / 第三方 / 系统；系统应用不加后缀；搜索在顶部，搜索时显示包名，可按应用名或包名搜。
3. 选完应用后进入活动选择；默认启动页永远置顶、预先选中；点默认入口等于直接使用整个应用，选其他活动才精确到页面；单选项、点选即确认，不要添加按钮。
4. 增加“使用情况访问”的权限识别与授权入口。
5. 智能识别取消广播，只保留链接、微信/支付宝小程序、Intent、命令四类；一键粘贴 / 一键识别、自动归类、附获取教程。
6. 直接改原生并出包。

## 根因与改法

### R1 来源只有应用，无法精确到活动

根因：旧数据模型只存 `sourceKind = app`，来源编辑把旧活动来源归并成应用；用户无法表达“只在某个 Activity 上触发”。

改法：
- `openRuleEditor` 新增 `sk / sAct / sActLabel`；来源点击应用后立即写应用，再打开活动选择。
- 默认入口回调包名，写回 `app`；其他 Activity 回写 `包名/完整类名`。
- `Rule.sourceKind` 支持 `activity`；`SwapService` 用 `pkg/activityClass` 匹配，并优先用 UsageStats 当前 Activity，拿不到再回退无障碍类名。

验收：旧活动来源仍能显示；默认入口 = `app`；选其他活动 = `activity`；`ActivityTarget` 覆盖 `.Activity` / 完整类名。

### R2 应用选择器信息层级和滚动不对

根因：旧卡片里应用列表挂了固定 420dp 的内层 `ScrollView`；搜索在滚动容器外，列表是第二层滚动；系统应用行尾带“· 系统”。

改法：
- 删除内层固定高度 ScrollView，列表直接挂到卡片外层唯一 `ScrollView`。
- 搜索框与筛选固定在列表上方；搜索状态非空时，应用行改成“应用名 + 包名”两行，非搜索状态只显示应用名。
- 删除“· 系统”后缀；筛选仍保留“全部 / 第三方 / 系统”。
- 仍按应用名 / 包名过滤，最多 300 项。

验收：`s-app-picker.png` 中搜索、筛选、空态层级正常；Robolectric 没有可枚举应用，所以截图显示空列表，真机列表需安装后确认。

### R3 活动选择器默认入口、确认方式与滚动

根因：旧实现把默认启动页当普通活动，允许不选活动跳过；列表还有固定高度内层滚动，且没有“默认入口永远置顶”的语义。

改法：
- 用 `LaunchTargets.forPackage(pm, pkg)?.component` 找默认启动 Activity；找不到时回退 launcher 集合第一个。
- 默认入口固定第一组，永远绿色加粗、带 `✓`，不参与搜索过滤；点击回调包名。
- 其他活动按“桌面入口优先、再按名称”排序；点击即回调 `包名/完整类名` 并关窗。
- 删除 `onSkip` 重载、“直接使用应用”按钮和“添加”按钮。
- 搜索框固定在标题下方；只有一个外层滚动容器。

验收：`s-activity-optional.png` 默认入口置顶、绿色选中、其他活动在下；`activityPickerHasSingleScrollContainer` 断言只有一个滚动容器。

### R4 活动页来源需要知道当前 Activity

根因：无障碍事件 `className` 经常是容器类，不一定是 Activity；只在部分窗口事件里稳定。

改法：
- Manifest 增加 `PACKAGE_USAGE_STATS`。
- 新增 `UsageAccess.kt`：`AppOps` 检查授权、打开系统使用情况访问设置、查最近 60 秒 `MOVE_TO_FOREGROUND` 的 `className`。
- 诊断页权限从 4 项变 5 项，标题 `x/5 就绪`；活动选择器未授权时显示提示和“去开启”。
- 有活动来源时优先 UsageStats，拿不到再回退无障碍类名。

验收：`s-settings.png` 显示“使用情况访问”；`diagnosisShowsUsageAccessPermission` 断言 5 项；真机授权与 UsageEvents 行为未验证。

### R5 智能识别太杂，广播无意义

根因：旧 `TargetDetect` 同时产出 app / activity / url / wxmp / cmd / broadcast / intent；广播不产生前台页面，对“替换到页面”没有意义；显式组件被误当成独立类型。

改法：
- 广播不再作为智能识别类型；`am broadcast` 归 `cmd`；显式组件、裸 action、`intent:` 归 `intent`；纯包名仍归 `app` 兼容。
- 新增 `MiniPrograms.kt`：微信 `com.tencent.mm`、支付宝 `com.eg.android.AlipayGphone`；识别微信 URL Scheme / URL Link、支付宝 URL Scheme。
- `#小程序://` 识别为小程序但校验拒绝，提示是聊天口令；小程序码说明为图片，不能文本粘贴。
- `Actions` 新增 `alimp`、微信 URL Link / URL Scheme、支付宝 Scheme 分支；微信 URL Link 走系统浏览器 H5 中转，URL Scheme 指定微信包名。
- 智能卡改成原生卡片：一键粘贴 / 一键识别、自动归类徽标、教程、使用识别结果。

验收：`s-smart-input.png` 显示顶部两个按钮与教程；`smartTargetHasFourTutorialsAndNoBroadcast` 断言四类教程且不含“广播”。

### R6 Intent 校验

根因：教程承诺“打不开的 Intent 不写入”，但旧保存逻辑没有解析校验。

改法：
- `Actions.canResolve()` 统一解析 app / activity / intent / url / 小程序。
- `validate()` 对 `app / activity / intent` 校验；智能卡“使用识别结果”同样校验。
- `ActivityTarget.matches` 负责 `.Activity`、完整类名、包名比较。

验收：`intentMustResolveToActivity`、`activityTargetNormalizesDotAndPackage` 通过；全量 64 项测试。

## 验收

- 全量 64 项 Robolectric 通过。
- `s-app-picker.png`：应用卡搜索 / 筛选 / 空态。
- `s-activity-optional.png`：默认入口置顶、绿色选中。
- `s-smart-input.png`：一键粘贴 / 一键识别、教程。
- `s-settings.png`：使用情况访问、1/5 就绪。
- 真机仍需确认：应用列表与包名展示、UsageStats 授权与活动类名、微信 URL Scheme / URL Link、支付宝 Scheme、隐藏最近任务。
- 构建：`2.16.0` / code `100`，正式签名证书 SHA-256 `91f8bb74ebcd2535c3462eec5c31e021d82bf4701c4207c7fd39d0ac72a5cc71`。
