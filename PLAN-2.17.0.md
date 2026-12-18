# AppReplacer 2.17.0 Review

日期：2026-11-23

## 一、版本与目标

- 基线：2.16.0 / code 100
- 本版：2.17.0 / code 101（minor +1）
- 目标：修掉 2.16.0 上暴露的三处交互问题，并直接出正式包。

## 二、问题与根因

### 1. 选择器搜索 / 筛选跟着列表滚走

2.16.0 为了满足“只保留一个滚动容器”，把应用 / 活动选择器整张卡交给 `pushCard` 外层 `ScrollView`，标题、搜索框、筛选行都在同一个滚动内容里。手指拖列表时，系统滚动的就是整张卡，头部自然一起被划走。

活动选择器同样把搜索框、使用情况访问提示和活动列表放在同一个外层滚动内容里。

### 2. 右滑牌堆方向不对

2.16.0 的右滑准备只是把上一张从牌堆底部移到倒数第二层，`renderDeck` 里又只给 `-16%` 的偏出位置。视觉结果就是“下一张被拿走，上一张躲在下面露一条边”，而不是上一张整卡从屏幕左侧回来。

### 3. 隐藏最近任务不生效

2.15.3 判断 `MULTIPLE_TASK` 会让 `CLEAR_TASK` 只清新任务、旧任务仍留在最近任务，于是去掉了 `MULTIPLE_TASK`，改成 `NEW_TASK + CLEAR_TASK + EXCLUDE_FROM_RECENTS`。

但 `EXCLUDE_FROM_RECENTS` 只对新建任务根可靠；普通复用旧任务时，系统不会重新标记该任务的排除状态。2.15.3 的改法在真机上表现为“完全没生效”。2.15.0 用的 `MULTIPLE_TASK + CLEAR_TASK + EXCLUDE_FROM_RECENTS` 才是用户反馈“之前能生效”的路径。

## 三、实现

### 1. 固定头部选择器

- `pushCard(body, primary, scrollBody)` 增加 `scrollBody` 参数：
  - `true`：原有行为，整张卡包一层 `ScrollView`。
  - `false`：`body` 直接以 `match_parent` 放进 `GlassPanel`，不再套外层滚动。
- `pushAppPicker`：
  - 标题、搜索框、筛选行按顺序加到 `body`。
  - 新建 `listScroll`，只包 `listBox`，用 `LinearLayout.LayoutParams(-1, 0, 1f)` 占满剩余高度。
  - `pushCard(body, scrollBody = false)`。
- `pushActivityPicker`：
  - 标题、搜索、使用情况访问提示固定。
  - `listBox` 放进内层 `listScroll`，同样权重 1 占满剩余高度。
  - `pushCard(body, scrollBody = false)`。
- 结果：应用 / 活动卡片各只有一个 `ScrollView`，但它只承载列表；搜索和筛选是它的兄弟节点，不参与滚动。

### 2. 右滑整卡回拖

- `prepareDeckForRight()`：
  - 从 `deckBackStack` 取栈顶上一张。
  - 把它从原位置移出，`cards.add(prev)` 提到最上层。
  - 记 `deckRightPrepared = true`，不再提前 `renderDeck`。
- `renderDeck()`：
  - `rightPrevView` 只在 `deckRightPrepared && progress < 0` 时取上一张。
  - 给上一张最高层专属姿态：`x = -width * 1.06 * (1 - abs(progress))`、`y = 0`、`scale = 1`、`alpha = 1`、`z = 120`。progress 为 -1 时正好回到前卡位。
  - 旧当前卡留在原位，只向右让 `4%` 宽、缩放 `0.98`、透明度 `0.90`，形成“被上一张压回来”的层次，不整张抽走。
  - 可点击性只在 `rel == 0 && abs(progress) < 0.03` 时成立，拖动中不误触内容。
- `commitDeck(-1)`：
  - `rightWasPrepared` 时不再交换尾两张，保持 prepare 后的层级，弹出返回栈。
  - 未 prepare 的兜底路径保留。
- `cancelDeckRight` 仍然把上一张插回原索引，保证未达阈值时牌堆恢复。

### 3. 隐藏最近任务

- `RecentsLaunch` 恢复 `HIDDEN_TASK_FLAGS = NEW_TASK | MULTIPLE_TASK`，`HIDDEN_FLAGS` 再加 `EXCLUDE_FROM_RECENTS`。
- `apply(i, hide, clearTask)`：
  - 始终加 `NEW_TASK`。
  - hide 时加 `EXCLUDE_FROM_RECENTS`。
  - `clearTask` 时再加 `MULTIPLE_TASK + CLEAR_TASK`，先清旧任务，再建可标排除的新任务根。
- 显式 app / activity / 组件目标走 `clearTask = true`；隐式 action、链接、微信 / 支付宝小程序走 `clearTask = false`，不误清浏览器 / 微信任务。
- 设置卡文案从“个别 singleTask 仍可能受系统复用限制”改为说明“会清空旧任务、返回栈重置”的代价。

## 四、测试

全量 66 项 Robolectric 回归通过，0 失败 / 0 错误 / 0 跳过。

新增或加强：

- `appPickerHeaderStaysWhileListScrolls`：注入 40 个应用，打开选择器，滚动 600px，断言搜索框屏幕 Y 不变、列表内容 Y 位移 600px、`scrollY == 600`。
- `activityPickerHasSingleScrollContainer`：活动卡片只有一个 `ScrollView`；搜索框向上遍历父链不能出现 `ScrollView`。
- `appPickerScrolled`：深色主题、40 个应用、滚动 900px 的截图，用于人工确认头部固定。
- `hideRecentsLaunchFlags`：显式目标必须带 `MULTIPLE_TASK`，且 `HIDDEN_FLAGS` 全量匹配。
- `deckSwipeLeftThenRight`：开局右滑不换卡，左滑两次后右滑逐级回到第二张、第一张。
- `deckMidRight`：右滑中段截图，确认上一张整卡从左侧进入、旧当前卡只轻微让位。

## 五、构建与包校验

- `:app:assembleRelease` 通过。
- 包名 `com.appreplacer.app`，versionCode `101`，versionName `2.17.0`。
- 包大小 174,267 bytes，与 2.16.0（约 171 KB）同量级。
- 签名证书 SHA-256 `91f8bb74ebcd2535c3462eec5c31e021d82bf4701c4207c7fd39d0ac72a5cc71`，与 2.16.0 一致。
- `unzip -l` 未发现 `preview`、`.html` 或 `assets/` 条目。
- APK SHA-256 `231e0d41c19c2fd984a963c9f3cd7b9d545e04b9eab262a449af78df349a5cdc`。

## 六、风险与未验证

1. **隐藏最近任务仍无真机验证**：本环境无 Android 设备，`adb devices` 为空。只能确认启动 flag 与旧版可用路径一致，不能确认具体 ROM 的最近任务行为。
2. **singleTask / 系统定制限制**：`MULTIPLE_TASK` 强制新任务在 AOSP 语义下成立，但部分 OEM 可能改写任务复用逻辑。
3. **链接 / 小程序目标**：为了不误清浏览器标签页或微信聊天任务，`clearTask = false`，隐藏最近任务对它们不生效。
4. **私有云未上传**：`WEBDAV_PASSWORD` 缺失，无法列 `AppReplacer/versions/`、无法上传 2.17.0 三件套；本地包和源码包已生成。
5. **选择器内层滚动的手感**：Robolectric 只能验证布局和位移，真实滚动惯性、键盘顶起后的可用高度仍需真机看。
