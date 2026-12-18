# 2.26.0 组条分裂与单左滑编辑计划

## 目标

把已确认的原生预览交互套进主工程：规则 / 标记收起态只保留一条大组条，点击后大组条消失、子项裂成独立玻璃卡；子卡状态点统一左侧，点击只收起，长按只启停单条，只有左滑编辑，右滑没有任何动作。

## 版本

- `versionName = "2.26.0"`，`versionCode = 115`。
- 依据：用户可感知的界面 / 交互改动，minor +1；工作区基线 2.25.0 / 114；公开 `AppReplacer/versions/` 可见最高 2.23.0，无 2.26.0 撞号。

## 实现

- `SwipeEditRow.kt`：子卡手势壳；点击只回调收起；长按只切单条；左滑露出绿色「编辑」；右滑不位移、不动作。
- `SplitGroupView.kt`：70dp 组头 + 子卡容器；点击组头后组头高度 70→0、alpha 1→0，子卡容器 0→full；展开后组头 GONE，不保留大组状态点；收起反向。
- `HomeActivity.kt`：`groupHeader()` 删除条数 / 包名 / 启用计数副标题；`ruleGroupCard()` / `markAppCard()` 返回 `SplitGroupView`；新增 `ruleChildCard()` / `markChildCard()`；管理态强制收起、组条整组选择、`selectionWash()` 保持。
- 子卡左侧状态点与组头点同 x：组头 paddingLeft 18dp、点 8dp；子卡 paddingLeft 18dp、点 9dp；图标 40dp 顺延。

## 测试

- 新增 `childTapCollapsesSplitGroup`、`leftSwipeChildOpensRuleEditor`、`rightSwipeChildHasNoDeleteOrAction`。
- 保留原组条展开、单条长按、整组长按、管理态选择、诊断 / 编辑器截图。
- 全量 94 项，0 失败，0 跳过。
- 截图：规则 / 标记展开、点击收起、左滑编辑、右滑无动作、管理态选中、整组禁用。

## 出包

- `assembleRelease` 正式签名。
- 校验：包名 `com.appreplacer.app`、versionCode 115 / versionName 2.26.0、签名 SHA-256 `91f8bb74...`、无 preview HTML、包体 209,615 bytes。
- 源码 tar.gz 排除 key / build / gradle 缓存 / preview。
- 私有云 WebDAV 密码从 `WEBDAV_PASSWORD` 取；当前为空，不声称已上传。

## 未验证

- 无 adb 真机：安装、启动、分裂动画、真实左滑 / 长按手感、真实应用图标、无障碍未验收。
- 规则子卡右侧保留「触发」按钮，预览版没有；如用户要求纯应用卡，再讨论移除并转移手动触发入口。
- 展开后子卡 backdrop 是否需要在动画结束后重新裁 `pageGlass`，需真机看玻璃观感。
