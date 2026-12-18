# 2.20.0 Review

2026-11-24

## 本轮目标

按用户 7 张截图继续精修 2.19.0 界面：去掉多余说明，高级权限做成可分离 / 合拢的动画，规则页选择器改成等宽长条，标记页合并成单一详情卡并保留长按启停。

## 实现结果

- 偏好：`隐藏替换应用的最近任务` 改为 `隐藏最近任务`，删除下方整段说明。
- 关于：删除更新源路径和“当前版本 · 点下面检查”说明，只保留版本号与检查按钮。手动检查失败或无更新走轻提示，不再维护说明 TextView。
- 高级权限：展开时原行淡出缩放，Root / Shizuku 两张卡从上方错峰分离；长按任意一张卡收拢回一行并触感反馈。点击原行仍可展开 / 收起。
- 规则来源：改成与目标应用值一致的长条，只显示应用名 + `›`，不再显示绿色“应用”标签。
- 替换为：`应用 / 智能解析` 改成上下两个整行等宽长条，下方目标值仍为长条。
- 标记：删除旧列表卡；应用组卡点击进入合并后的标记编辑卡。新建卡只有应用选择和唯一 `＋ 添加标记`，无说明；已有卡标题只有绿点 + 应用名，下面只写“标记”，每条绿点 + 文本 + 删除，长按启停，禁用灰点 + 变淡；底部只有 `＋ 添加标记`。
- 标记页短按星芒球进入新建标记；选择应用后点添加跳目标应用取字，不再增加说明。

## 回归

- `:app:testDebugUnitTest` 成功：73 tests / 0 failures / 0 errors。
- 新增 `s-mark-editor`、`s-mark-bound`、`s-mark-disabled` 截图；`s-mark-disabled` 实际长按“聊天”断言切换成功。
- 新增 `advancedLongPressMerges`，实际长按 Root 断言高级权限收起为“展开”。
- 关键截图：
  - `app/build/reports/s-rule-editor-only-app.png`
  - `app/build/reports/s-mark-editor.png`
  - `app/build/reports/s-mark-bound.png`
  - `app/build/reports/s-mark-disabled.png`
  - `app/build/reports/s-diag-settings.png`
  - `app/build/reports/s-diag-advanced-open.png`
  - `app/build/reports/s-advanced-longpress.png`

## APK 校验

- 包名：`com.appreplacer.app`
- versionName：`2.20.0`
- versionCode：`104`
- 签名证书 SHA-256：`91f8bb74ebcd2535c3462eec5c31e021d82bf4701c4207c7fd39d0ac72a5cc71`（与 2.19.0 相同，可直接覆盖安装）
- APK 大小：184063 bytes（2.19.0 为 184451 bytes，变化 -0.2%）
- APK SHA-256：`30d45d4a72623b46e8f956658155fcb8eb988d1316c0059f7d4c704cf021057a`
- `apksigner` 验证：v2 签名通过
- 包内未发现 preview HTML / `assets` / `res/raw` / `www` 页面资源

## 未验证 / 限制

- 本机 `adb devices` 为空，未做真机覆盖安装、启动、未知来源授权、动画手感和标记取字全链路验证；只完成 Robolectric 截图与单测。
- 私有云 `WEBDAV_PASSWORD` 未配置，未上传 `AppReplacer/versions/2.20.0/`。
- 123 云盘只读分享 `versions` 当前最高仍为 `2.11.1`，应用内检查更新会显示已是最新；需另行上传后才会提示 2.20.0。

## 兼容

- 包名、签名、通知渠道未改动，可直接覆盖安装。
- `Mark.enabled` 旧数据继续兼容；禁用标记不会被替换引擎匹配。
