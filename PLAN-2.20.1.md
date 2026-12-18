# 2.20.1 Review

2026-11-24

## 本轮修正

- 替换为：删除顶部单独的「应用」按钮；只保留两个互斥入口，应用选择长条在上，智能解析在下。
- 选中应用时只亮应用行；选中智能解析时只亮智能行并显示「智能解析 · 类型」，应用行退回灰色「选择应用」。
- 删除单独的目标值长条，智能解析结果并入智能解析行，不再出现三层入口。
- 高级权限：只有右侧「展开」可点，整行不响应点击。
- 点击展开后「高级权限」行高度收缩到 0 并消失，Root / Shizuku 两张权限卡分离出来；展开态没有高级权限行。
- 长按 Root 或 Shizuku 任意一张卡，两张卡收拢，「高级权限」行重新出现。

## 回归

- `:app:testDebugUnitTest` 成功：74 tests / 0 failures / 0 errors。
- `targetModesAreTwoExclusiveRows` 断言目标区只有 2 行，应用选择行在上。
- `advancedLongPressMerges` 实际点「展开」并长按 Root，断言高级权限行重新出现。
- 截图：
  - `app/build/reports/s-rule-editor-only-app.png`：应用行在上，智能解析在下。
  - `app/build/reports/s-diag-advanced-open.png`：展开后没有「高级权限」行。
  - `app/build/reports/s-advanced-longpress.png`：长按后行重新出现。

## APK 校验

- 包名：`com.appreplacer.app`
- versionName：`2.20.1`
- versionCode：`105`
- 签名证书 SHA-256：`91f8bb74ebcd2535c3462eec5c31e021d82bf4701c4207c7fd39d0ac72a5cc71`（与 2.20.0 / 2.19.0 相同，可覆盖安装）
- APK 大小：185159 bytes（2.20.0 为 184063 bytes，变化 +0.6%）
- APK SHA-256：`f52899123b478cb12bf2a3a9cdf9884bf3105bda54ce90d9c7d619372d098b94`
- `apksigner` 验证：v2 签名通过
- 包内未发现 preview HTML / `assets` / `res/raw` / `www` 页面资源

## 未验证 / 限制

- 本机 `adb devices` 为空，未做真机覆盖安装、启动、动画手感与点击区域验证；只完成 Robolectric 截图与单测。
- 私有云 `WEBDAV_PASSWORD` 未配置，未上传 `AppReplacer/versions/2.20.1/`。
- 123 云盘只读分享 `versions` 当前最高仍为 `2.11.1`，应用内检查更新会显示已是最新。

## 兼容

- 包名、签名、通知渠道未改动，可直接覆盖安装。
- 规则目标类型数据不变；应用目标仍写 `app`，智能解析仍写链接 / 小程序 / Intent / 命令。
