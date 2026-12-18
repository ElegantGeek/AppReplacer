# AppReplacer 2.15.0 详细开发文档（逐条修复与 Review 清单）

> 基线：`2.14.0` / versionCode `95`  
> 目标：`2.15.0` / versionCode `96`（用户可感知的交互调整，minor +1）  
> 本文档先于代码修改编写；每完成一项，把对应复选框改为 `[x]`，并在“验证证据”里写测试名或截图路径。  
> HTML 只作视觉/交互参照，不进入 APK、不进源码包、不上云。

## 0. 不可破坏的既有不变量

- [ ] 原生 View 实现，不引入 WebView、不加载 preview HTML。
- [ ] 包名 `com.appreplacer.app`、签名 `keys/release.jks` 不变。
- [ ] 三页导航仍为规则 / 标记 / 诊断；星芒球仍在右侧。
- [ ] 卡片只从星芒球位置原地放大，不从左侧或顶部出现。
- [ ] 卡片内部纵向滚动优先；横向类型条拖动只滚类型条，不换卡。
- [ ] 删除仍只在管理态执行；长按规则/标记只切换启用状态。
- [ ] 不删除已发布版本目录，不覆盖旧包。

## 1. M1 活动选择列表显示不全、无法继续上滑

### 1.1 现象与根因

`pushActivityPicker()` 在卡片内部又放了一个固定高度 `dp(450)` 的 `ScrollView`，而外层 `pushCard()` 本身已经把整个 `body` 放进卡片 `ScrollView`。这是“ScrollView 套 ScrollView”：

1. 内层列表高度固定 450dp，加上标题、搜索框、可选活动出口后总高度超过卡片可视高度。
2. 卡片底部把内层列表裁掉，用户看到最后一行显示不完整。
3. 内外两层都可滚动时，手势先被内层吃掉；内层到底后，外层不一定继续接收，表现为“滑不动了”。

### 1.2 改法

- [ ] 删除活动列表的内层 `ScrollView` 与 `listH/visibleRows` 计算。
- [ ] `listBox` 直接加入 `body`（`-1, -2`），由卡片外层唯一 `ScrollView` 负责整页滚动。
- [ ] 列表底部增加 12dp 余量，最后一行不贴卡片底边。
- [ ] 搜索框保留在列表上方；搜索变化只重绘 `listBox`，不改变卡片高度。
- [ ] 活动行保持 38dp 图标 + 两行文字，最大 300 条，超长列表也由外层滚动承载。

### 1.3 验收

- [ ] 活动数量大于 6 时，第一项到“应用内可调起页”最后一项全部可达。
- [ ] 从列表顶部连续上滑能到最底部，最后一行完整显示。
- [ ] 列表滚动不会触发牌堆横滑。
- [ ] 截图：`s-activity-picker-scroll.png`。

## 2. M2 “替换为”收敛成两个按钮：应用选择 / 智能识别

### 2.1 目标交互

顶层只保留两个按钮：

- **应用选择**：选应用，再弹“活动（可选）”；选活动跳活动，直接使用应用跳应用。
- **智能识别**：只出现一个输入入口，粘贴/输入链接、命令、小程序、广播、Intent、包名/活动；保存时自动写入正确的 `targetKind`。

不再显示“链接 / 小程序 / 命令 / 广播 / Intent”五个横向类型按钮。

### 2.2 识别规则（纯函数，便于单测）

`TargetDetect.kindOf(raw, fallback)`：

- [ ] `weixin://`、`wxaurl.cn`、`weixin.qq.com` → `wxmp`
- [ ] `intent:` / `intent://` → `intent`
- [ ] `http://`、`https://`、`content://`、`market://` 等任意 `scheme://` → `url`
- [ ] 以 `su `、`sh `、`pm `、`am `（但 `am broadcast` 除外）、`settings `、`cmd ` 开头 → `cmd`
- [ ] `am broadcast`、`broadcast:`、`action|package` → `broadcast`
- [ ] `包名/活动类名` 或 `包名/.活动类名` → `activity`
- [ ] 其余非空文本：含 `://` → `url`，看起来像 action（含 `.` 且全大写段）→ `broadcast`，否则回退 `url`
- [ ] 空文本保留 fallback，不擅自清空旧类型

### 2.3 UI 改法

- [ ] `TARGET_KINDS` 改为 `app -> 应用选择`、`input -> 智能识别`。
- [ ] 删除 `inputStrip/inputKindBar` 及其 `renderKinds`。
- [ ] 智能识别值行占位文案：`粘贴链接、命令、小程序、广播或 Intent，自动识别`。
- [ ] 值行点击仍打开输入框；输入完成后调用 `TargetDetect.kindOf`，刷新类型徽标与 label。
- [ ] 应用选择的链路保持：应用 → 活动（可选）→ 直接使用应用。
- [ ] 旧规则如果 `targetKind` 非 app，进入编辑器默认落在“智能识别”并显示实际识别类型。

### 2.4 验收

- [ ] 新建规则时顶层只有“应用选择 / 智能识别”两个按钮。
- [ ] 输入 `https://example.com` 保存后 `targetKind=url`。
- [ ] 输入 `weixin://dl/business/?t=abc` 保存后 `targetKind=wxmp`。
- [ ] 输入 `com.tencent.mm/.ui.LauncherUI` 保存后 `targetKind=activity`。
- [ ] 输入 `su -c "input keyevent 3"` 保存后 `targetKind=cmd`。
- [ ] 截图：`s-target-two-buttons.png`、`s-smart-input.png`。

## 3. M3 关闭全部卡片后，切页不能强制重新打开

### 3.1 现象与根因

`go(i)` 只判断 `cards.isNotEmpty()`：`collapseAll()` 把牌堆 GONE 后卡片仍留在列表里，切页时 `restoreCards()` + `ensurePageCard()` 会强制把牌堆恢复并打开本页主卡。用户要求“全部隐藏后，切页也不再自动显示，只有主动点球才恢复”。

### 3.2 改法

- [ ] 新增 `deckDismissed` 状态。
- [ ] `collapseAll()` 成功收起后置 `deckDismissed = true`。
- [ ] `go(i)` 在 `renderPage()` 后若 `deckDismissed` 为真，直接返回，不 `restoreCards()`、不 `ensurePageCard()`。
- [ ] `restoreCards()` 与 `ballTapped()` 主动恢复时置 `false`。
- [ ] `closeAll()`（保存规则等主动清空）也置 `true`，避免下一次切页凭空长卡；球短按仍可重新打开。
- [ ] `pushCard()` 在用户主动新建卡时置 `false`，保证状态一致。
- [ ] 关闭单张卡但仍有剩余卡时，不设置 `deckDismissed`；切页仍按原逻辑恢复牌堆。

### 3.3 验收

- [ ] 点空白收起全部卡 → 切规则/标记/诊断 → 三页都不自动出现任何卡。
- [ ] 收起后点星芒球 → 当前页主卡正常展开。
- [ ] 收起后从诊断切到标记再点球 → 只出现标记主卡，旧规则/诊断卡不被强制置顶。
- [ ] 单测：`dismissedDeckStaysHiddenAcrossPages`。

## 4. M4 隐藏最近任务未生效

### 4.1 现象与根因

当前 `Actions.start()` 只加：

- `FLAG_ACTIVITY_NEW_TASK`
- `FLAG_ACTIVITY_MULTIPLE_TASK`
- `FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS`

问题在于：目标应用若已经有任务，或目标 Activity 声明 `singleTask/singleInstance`，系统会复用旧任务，旧任务根 Activity 没有 `EXCLUDE_FROM_RECENTS`，所以开关看似无效。

### 4.2 改法

- [ ] 抽出 `RecentsLaunch` 纯对象，集中生成“隐藏最近任务”的启动 flags，便于单测。
- [x] 开启时使用 `NEW_TASK | MULTIPLE_TASK | CLEAR_TASK | EXCLUDE_FROM_RECENTS`：先清掉旧任务，再以带 EXCLUDE 的新任务根启动；这是现有权限下“已有任务也能隐藏”的可靠路径。
- [x] 该路径会重置目标页返回栈，已在开关下方明示。
- [x] 日志明确记录“最近任务：强制新任务并隐藏”。
- [x] 对 `singleTask` 目标仍可能受系统复用限制，已在设置卡内小字说明，不伪造全机型成功。
- [ ] 增加纯函数单测：开启时四个 flag 全在；关闭时不添加任何 recents flag。

### 4.3 验收

- [ ] 关闭开关：启动 intent 不带 `EXCLUDE_FROM_RECENTS`。
- [x] 开启开关：启动 intent 带 `NEW_TASK + MULTIPLE_TASK + CLEAR_TASK + EXCLUDE_FROM_RECENTS`。
- [ ] 真机验证至少覆盖一个普通应用和一个 `singleTask` 应用；`singleTask` 若仍复用旧任务，按文档说明限制，不宣称全机型生效。
- [x] 单测：`hideRecentsLaunchFlags`。

## 5. M5 牌堆堆叠与 HTML 参照不一致

### 5.1 HTML 的真实参数（`preview-rule-cards-2026-11-20.html`）

| 槽位 | x | y | rotateY | scale | alpha |
|---|---:|---:|---:|---:|---:|
| 前卡 slot 0 | 0 | 0 | 0° | 1.00 | 1.00 |
| 第二张 slot 1 | 10 | -12 | 7°（原生落地改为 0°） | 0.98 | 0.88 |
| 第三张 slot 2 | 20 | -24 | 14°（原生落地改为 0°） | 0.96 | 0.72 |
| 回到前卡 slot 3 | 0 | 0 | 0° | 1.00 | 1.00 |

前卡左滑离开：`x=-1.06w, rotateY=-30°, scale=.91, alpha=.22`。  
透视：`perspective:1180px`，原点 `50% 47%`。

当前实现把第二、第三张的 `y` 都压成 `-10dp`，`rotationY` 全为 0，第三张没有 `-24dp` 的抬升，所以看起来“平”“堆不起来”，并且旧变换残值会让某张卡高出一截。

### 5.2 改法

- [x] `deckPose(slot)` 按上表逐点还原：`y=-12/-24dp`、`x=10/20dp`、`scale=.98/.96`、`alpha=.88/.72`。
- [x] 原生不直接使用 7°/14° `rotateY`：实测整卡会变成大梯形、顶边看似高出一截；改为后卡顶边锚点缩放，保留同一组 x/y/scale/alpha，视觉层叠与 HTML 一致。
- [ ] slot 3 从 `(20,-24,14°,.96,.72)` 连续回到 `(0,0,0°,1,1)`。
- [ ] 前卡左滑按 HTML 的 `-1.06w / -30° / .91 / .22`；右滑镜像，不突然整卡消失。
- [ ] 卡片设置 `cameraDistance = dp(1180)`，与 HTML 透视一致。
- [ ] `renderDeck` 对 `rel > 2` 的隐藏卡继续归零：translationX/Y、scale、rotationY、alpha、translationZ。
- [ ] `restackCards()` 统一宽高后重新 `renderDeck(0)`；`maxHeightPx` 同步，不留下旧高度。
- [ ] 禁止任何“第三张继续往上垒”的临时写法；所有数值集中在 `deckPose`，不再散落。

### 5.3 验收

- [ ] 三张卡静态时顶边依次为 `0 / -12dp / -24dp`，不是 `0 / -10 / -10`。
- [x] 原生实现第二/第三张 `rotationY=0°`（保留 HTML 的 x/y/scale/alpha 层级）；前卡 0°。
- [ ] 前卡左滑时透明度下降、轻微缩小，后卡连续补位，不跳帧。
- [ ] 反复切页、反复开关卡后，三张卡高度与顶边仍为同一组值；单测 `threePageCardsGeometryAndReuse` 全绿。
- [ ] 截图：`s-deck-html-stack.png`；序列：`deck-seq/`。

## 6. M6 诊断页与智能识别按键

### 6.1 诊断智能卡

- [ ] 诊断页主卡只保留“偏好与关于”：隐藏最近任务、主题、版本、检查更新。
- [ ] 权限诊断、运行日志、刷新/导出/清空只留在诊断页本体，不混入卡片。
- [ ] 日志卡长按就地展开“刷新 / 导出 / 清空”；再次长按收起。
- [ ] 诊断页不再因切页被 `collapseAll()` 特判。

### 6.2 星芒球“智能识别按键”语义

- [ ] 短按：若 `deckDismissed`，恢复牌堆并置顶/创建本页主卡；否则只置顶当前页主卡。
- [ ] 长按：切换管理态；不打开卡片、不清空牌堆。
- [ ] 在收起动画期间点球：先取消延迟隐藏，再恢复，避免新卡被 GONE。
- [ ] 日志卡长按：只展开日志动作，不触发牌堆拖动或球管理态。

## 7. 代码落点

| 项 | 文件 | 关键方法 |
|---|---|---|
| 活动列表 | `HomeActivity.kt` | `pushActivityPicker()` |
| 两个替换入口 / 智能识别 | `HomeActivity.kt`、`Core.kt` | `openRuleEditor()`、`TARGET_KINDS`、`TargetDetect` |
| 牌堆隐藏状态 | `HomeActivity.kt` | `go()`、`ballTapped()`、`collapseAll()`、`restoreCards()`、`closeAll()`、`pushCard()` |
| 隐藏最近任务 | `Actions.kt`、`Core.kt` | `RecentsLaunch.flags()`、`Actions.start()` |
| 牌堆堆叠 | `HomeActivity.kt` | `deckPose()`、`renderDeck()`、`restackCards()` |
| 诊断卡 / 日志长按 | `HomeActivity.kt` | `diagSettingsCard()`、`diagPage()` |
| 测试 | `States.kt` | 新增 6 个回归测试 |

## 8. 测试与 Review 顺序

1. [ ] 纯函数测试先绿：`TargetDetect`、`RecentsLaunch`。
2. [ ] 状态测试：`dismissedDeckStaysHiddenAcrossPages`、`threePageCardsHtmlPose`。
3. [ ] 布局截图：活动列表、两个替换按钮、智能输入、诊断卡、牌堆三张静态。
4. [ ] 全量 `:app:testDebugUnitTest` 全绿，不允许 `@Ignore`。
5. [ ] `:app:compileDebugKotlin`、`:app:assembleRelease` 成功。
6. [ ] APK 校验：包名、versionName、versionCode、签名、无 preview HTML。
7. [ ] 出 APK + 源码包；私有云有密码才上传，无密码明确写“未上传”。

## 9. Review 记录（完成后填写）

- [ ] M1 活动列表：根因是嵌套 ScrollView 固定高度；已改为单层滚动。
- [ ] M2 替换入口：顶层只留“应用选择 / 智能识别”；识别规则可单测。
- [ ] M3 隐藏牌堆：`deckDismissed` 贯穿 go/ball/collapse/restore/closeAll/pushCard。
- [ ] M4 最近任务：flags 抽出并补充文档限制，不伪造全机型成功。
- [ ] M5 牌堆：y/x/rotate/scale/alpha 与 HTML 表格逐点对齐。
- [ ] M6 诊断：卡只留偏好与关于；日志长按动作保留。
- [ ] 测试全绿；APK 2.15.0 / code 96 已出。
- [ ] 私有云：`WEBDAV_PASSWORD` 缺失则记录未上传。
