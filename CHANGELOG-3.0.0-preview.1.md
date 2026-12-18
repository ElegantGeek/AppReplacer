# AppReplacer 3.0.0-preview.1（预览通道）

发布日期：2026-12-18
通道：preview（预览，合并原 debug）　包名：`com.appreplacer.app.preview`　versionCode：170　versionName：`3.0.0-preview.1`
签名证书 SHA-256：`91f8bb74ebcd2535c3462eec5c31e021d82bf4701c4207c7fd39d0ac72a5cc71`

## 本版改动

### 双通道架构（release / preview）

- 由单一产物改为双通道：本包为预览通道 `preview`，承接原 `debug` 通道的全部调试能力，与正式通道 `release` 为两个独立可并存安装的应用，包名互不相同，共用同一正式签名证书。
- 版本号：`versionName` 由基础 `3.0.0` 加后缀 `-preview.1` 得到 `3.0.0-preview.1`，`versionCode = 170`。
- 应用名「替换应用 Preview」；无障碍服务 label 随应用名一起区分。
- preview 构建不混淆、不裁剪资源（保持原 debug 行为，便于调试），`debuggable = true`，使用正式 keystore 签名。

### 预览通道专属的 MCP 调试能力（相对 release 多出）

- 包含 `McpBridge.kt` / `McpServer.kt` / `McpService.kt` 与清单服务声明；`McpService` `exported = false`。
- MCP 服务**只监听回环地址 `127.0.0.1`**（端口 8765），不绑定 `0.0.0.0` / `::`，不对局域网或外网开放；原局域网 / 网卡发现逻辑已移除。
- 原生库使用 `app/src/preview/jniLibs` 下带 MCP 的 `libeglc_ffi.so`。
- 便于调试：未混淆、资源未裁剪、可调试，保留完整符号与源码引用信息。

### 更新通道按安装包筛选

- 更新源目录按当前运行包名判定通道：`com.appreplacer.app.preview` 视为 preview 通道。
- preview 通道只认目录名含 `-preview` 的预览版本，在预览候选中按语义版本取最高者，不降级；不抓取纯正式版本目录。
- 下载安装前的包名、版本名、签名校验按当前安装包动态判定（preview 包名 `com.appreplacer.app.preview`），不再硬编码包名。

### 配置导出 / 导入

- 星芒球短按的设置卡内新增「导出配置」「导入配置」两项，沿用现有液态玻璃卡片风格与中文文案。
- 导出通过系统 SAF（`ACTION_CREATE_DOCUMENT`，`application/json`，默认文件名带日期）写出 JSON；导入通过 `ACTION_OPEN_DOCUMENT` 读取。
- 配置 JSON 带格式版本号：`{"format":1,"version":"3.0.0",...}`，内容覆盖规则、标记、快捷方式记录、活动页面记录与可感知偏好（主题、隐藏最近任务等）。
- 导入前先完整解析并校验格式版本、字段结构、数据类型与条目合法性；校验失败给出明确提示且**不改动现有数据**。校验通过后先备份旧值再整体覆盖落盘，落盘异常回滚。
- 快捷方式记录导入后按目标包重新固定 / 重新绑定；解析不到目标包或宿主权限缺失时保留记录并标记失效，不崩溃。

## 产物信息

| 文件 | 字节数 | SHA-256 |
|---|---|---|
| `elegantgeek-appreplacer-3.0.0-preview.1-android.apk` | 2,957,161 | `e8cb2c16588a0c628b3b0f7195dd07e547530950e2d45ca0964e134e5400b1ea` |

## 测试结果

- 命令：`./gradlew :app:testPreviewUnitTest`（JDK 17，Android SDK platform android-35，build-tools 35.0.0）
- 结果：304 个测试，0 失败，0 错误，0 错误用例（27 个测试结果文件）。
- 新增用例：更新通道筛选 `UpdateChannelTest` 12 例；配置导出 / 导入 `ConfigTransferTest` 10 例；MCP 检查测试 `McpInspectTest` 位于 `previewTest` 源集。

## 包内容校验（preview APK）

- 包名 `com.appreplacer.app.preview`，versionName `3.0.0-preview.1`，versionCode `170`，应用名「替换应用 Preview」，`debuggable = true`。
- 签名证书 SHA-256 与正式证书一致。
- dex 中含 `McpServer` / `McpService` / `McpBridge`、`127.0.0.1:8765`、`eglc-mcp` 引用；原生库为带 MCP 的 preview 版 so；清单声明 `McpService` 且 `exported = false`。

## 已知风险与未验证项

- 无 adb 连接设备，**真机安装、真机运行、真机导出 / 导入流程、MCP 本地实连、无障碍与 Shizuku / Root 授权链路均未在真机验证**，仅完成 JVM 单元测试与包内容静态校验。
- MCP 服务仅在回环地址监听；跨进程 / 跨设备调用 MCP 的场景未实测。
- 预览通道含实验性调试能力，不建议作为日常稳定使用；应用内更新拉取真实目录与 APK 直链的端到端流程未在真机验证。
