# AppReplacer 发布规范（RELEASE.md）

本文件是 AppReplacer 项目的唯一发布规范，云端路径 `/webdav/RELEASE.md`，GitHub 仓库 `ElegantGeek/AppReplacer` 根目录 `RELEASE.md`，本地仓库内同路径 `RELEASE.md`。
**与通用 EGR（V10 及任何后续版本）规则冲突时，一律以本文件为准。** 通用规则只在未被本文件覆盖的部分参考。

最后更新：2026-12-18　适用版本：3.0.0 起

---

## 1. 效力与覆盖声明（与 EGR 的差异）

| 项目 | 通用 EGR | 本项目规范（以此为准） |
|---|---|---|
| 校验单格式 | `<SHA-256>  <字节数>  <文件名>` 三列 | **两列** `<SHA-256>  <文件名>`（两个空格分隔），不写字节数 |
| 包名 / 标识 | 默认 `com.elegantgeek.<项目>`，identity 含 `elegantgeek` | **保持 `com.appreplacer.app`（release）与 `com.appreplacer.app.preview`（preview）**，不改名、不迁 `com.elegantgeek.*`；EGR 配置里的 `identity` 应写 `com.appreplacer.app` |
| 产物命名 | `<prefix>-Artifact-v<版本>-<目标>.<ext>` | `<prefix>-<版本>-android.apk`（沿用项目现状，不带 `Artifact-v`） |
| 通道模型 | 单一产物 | **release / preview 双通道**，每版各出一个包；**不再出 debug 包** |
| 版本号 | 按改动涨幅顺延 | 由本文件第 4 节定义，本次跨代为 `3.0.0` 与 `3.0.0-preview.1` |
| 发布目的地 | 仅私有云 WebDAV | **私有云 WebDAV + GitHub Releases**（仓库 `ElegantGeek/AppReplacer`，见 5.1 节） |

除上表外，其余沿用通用 EGR 的发布原则（版本目录只增不删、源码包必须干净、校验单最后生成最后上传、上传后回读校验、密码不落盘）。

---

## 2. 项目标识与签名（红线）

- 应用名：替换应用（release）/ **替换应用 Preview**（preview）
- 包名：release `com.appreplacer.app`；preview `com.appreplacer.app.preview`。**两者不得再改。**
- 签名：两个通道**共用同一正式签名证书**（`keys/release.jks`，alias `appreplacer`，`keystore.properties` 提供密码）。
  - 证书 SHA-256：`91f8bb74ebcd2535c3462eec5c31e021d82bf4701c4207c7fd39d0ac72a5cc71`
  - 任何情况下不得更换包名或签名证书。`keystore.properties`、`keys/`、`*.jks`、`*.keystore` 永不进源码包、不进云端、不写进文档。
- 口令、WebDAV 密码只在会话或环境变量（`WEBDAV_PASSWORD`）中传递，不写进命令行参数明文、不写入仓库与云端文件。

---

## 3. 双通道模型

| 维度 | release（正式通道） | preview（预览通道，合并原 debug） |
|---|---|---|
| 包名 | `com.appreplacer.app` | `com.appreplacer.app.preview` |
| buildType / 源码集 | `release` / `app/src/release`、`app/src/main` | `preview` / `app/src/preview`（由原 `app/src/debug` 整体迁入）、`app/src/main` |
| 签名 | 正式 keystore | 同一正式 keystore |
| 混淆 / 资源裁剪 | 开启（minify + shrinkResources，同 2.39.0） | 不开启（保持原 debug 行为，便于调试） |
| 可调试 | 否 | 是（`debuggable = true`） |
| 原生库 | `app/src/release/jniLibs/*/libeglc_ffi.so`（不带 MCP） | `app/src/preview/jniLibs/*/libeglc_ffi.so`（带 MCP） |
| MCP 调试源码 | **不包含**（无 `Mcp*` 类、无 8765 端口的 `McpService`） | 包含 `McpBridge.kt` / `McpServer.kt` / `McpService.kt` 与清单声明 |
| 图标 / 名称区分 | 「替换应用」 | 「替换应用 Preview」 |
| 功能范围 | **只放稳定功能** | 放**实验功能**与调试能力 |
| 版本名 | `x.y.z`（纯三段） | `x.y.z-preview.N`（N 从 1 递增） |
| 旧 debug 包 | — | **不再发布**；原 debug 通道的一切由 preview 承接 |

补充约束：

- preview 与 release 是**两个独立安装的应用**（包名不同，可同时安装），不构成覆盖升级关系；同一通道内升级必须保持证书一致。
- 原本只存在于 `debug` 源集的 MCP 调试能力全部归属 preview。MCP 服务**只允许监听 `127.0.0.1`**，不得对外网或局域网开放。
- 不再新增第三个通道；不再产出 `-debug.apk`。

---

## 4. 版本号与 versionCode

- 版本名采用语义化三段 `MAJOR.MINOR.PATCH`；预览版追加 `-preview.N`。
- 本次 3.0 为跨代版本（破坏性/架构性变更：双通道拆分、包名分叉、配置导出导入）：
  - release：`3.0.0`
  - preview：`3.0.0-preview.1`
- 版本号写在 `app/build.gradle.kts`：
  - `defaultConfig.versionName = "3.0.0"`、`defaultConfig.versionCode = 170`
  - preview buildType 用 `versionNameSuffix = "-preview.1"` 得到 `3.0.0-preview.1`
  - 预览号递增时只改 suffix（`-preview.2`、`-preview.3`…）并把 `versionCode` +1。
- `versionCode` 两通道共用同一单调递增序列（本次均 170），每次出包至少 +1，只增不减。
- 已发布版本以云端 `/webdav/versions/` 目录名集合为唯一外部依据；撞号顺延。

---

## 5. 云端目录与发布集

根目录：`/webdav/`

```text
/webdav/
├── README.md          # 总览：分「最新正式版」「最新预览版」，版本列表
├── RELEASE.md         # 本文件
└── versions/
    ├── <历史的版本目录…>        # 一律保留，不删不改
    ├── 3.0.0/
    └── 3.0.0-preview.1/
```

每个版本目录 `/webdav/versions/<versionName>/` 的**发布集固定 4 个文件**（产物 + 源码包 + CHANGELOG + 校验单）：

| 文件 | 命名 | 说明 |
|---|---|---|
| APK 产物 | `elegantgeek-appreplacer-<versionName>-android.apk` | 该版本对应通道的唯一 APK |
| 源码包 | `elegantgeek-appreplacer-src-<versionName>.tar.gz` | 完整可构建源码 |
| 本版说明 | `CHANGELOG-<versionName>.md` | 本版改动、APK 信息（字节数、SHA-256）、测试数、风险 |
| 校验单 | `SHA256SUMS-<versionName>.txt` | 覆盖前三个文件，**最后生成、最后上传** |

命名约定：

- 统一前缀 `elegantgeek-appreplacer`（保持现状）。
- 通道由 `versionName` 区分：正式版纯 `x.y.z`，预览版含 `-preview.N`。**不再出现 `-debug`、`-android-debug` 后缀。**
- 3.0 具体文件名：
  - `versions/3.0.0/`：`elegantgeek-appreplacer-3.0.0-android.apk`、`elegantgeek-appreplacer-src-3.0.0.tar.gz`、`CHANGELOG-3.0.0.md`、`SHA256SUMS-3.0.0.txt`
  - `versions/3.0.0-preview.1/`：`elegantgeek-appreplacer-3.0.0-preview.1-android.apk`、`elegantgeek-appreplacer-src-3.0.0-preview.1.tar.gz`、`CHANGELOG-3.0.0-preview.1.md`、`SHA256SUMS-3.0.0-preview.1.txt`

### 5.1 发布目的地：私有云 WebDAV + GitHub Releases

本项目每版**同时**发布到两处，两处内容必须一致（同一批文件、同一 SHA-256）：

#### A. 私有云 WebDAV（主发布地）

- 地址与目录结构见第 5 节，上传与回读流程见第 9 节。

#### B. GitHub（仓库与 Releases）

- 仓库：`https://github.com/ElegantGeek/AppReplacer`（public，默认分支 `main`）。
- **源码与文档推送**：每次发版后把完整源码与文档（含 `README.md`、`RELEASE.md`、`DEVELOPMENT.md`、`CHANGELOG*.md`、构建脚本、源码、资源、单测、`rust/`）推送到 `main`。
  - **严禁入库**：`keys/`、`keystore.properties`（只保留 `keystore.properties.example` 占位模板）、`*.jks`、`*.keystore`、`local.properties`、`build/`、`.gradle/`、`.kotlin/`、`dist/`、`*.apk`、`*.aab`、`*.tar.gz`、`*.log`、任何密码 / 口令 / 令牌 / 私钥 / `.netrc`。这些由 `.gitignore` 拦截，推送前还必须用 `git status` 与 `git ls-files` 逐项复核，并在仓库文件全文检索真实密码与 WebDAV 口令，命中数必须为 0。
  - 产物（APK、源码包 tar.gz、校验单）只作为 GitHub Release 资产上传，**不进 Git 仓库工作树**。
- **GitHub Release（每个版本一个，正式版与预览版各自独立）**：
  - 正式版：tag `v3.0.0`（`v` + versionName），标题 `AppReplacer 3.0.0`；
  - 预览版：tag `v3.0.0-preview.1`，标题 `AppReplacer 3.0.0-preview.1`，并标注为预发布（prerelease）。
  - Release 正文取该版本 `CHANGELOG-<versionName>.md` 全文。
  - 每个 Release 上传 4 个资产，文件名与私有云版本目录完全一致：
    - `elegantgeek-appreplacer-<versionName>-android.apk`
    - `elegantgeek-appreplacer-src-<versionName>.tar.gz`
    - `CHANGELOG-<versionName>.md`
    - `SHA256SUMS-<versionName>.txt`
  - 资产由 `gh release create <tag> --title ... --notes-file CHANGELOG-<versionName>.md <4 个文件>` 创建（预览版加 `--prerelease`）；已存在同 tag Release 时用 `gh release upload <tag> --clobber` 覆盖同名资产。
- **GitHub 回读核对**：`gh release view <tag> --json url,tagName,isPrerelease,assets` 确认资产恰好 4 个、名称与字节数正确；从 Release 资产 URL 下载（或 `gh release download <tag>`）后比对 SHA-256 与本地一致。
- 根 `README.md` 必须包含 GitHub 仓库入口链接与两个通道最新版本的 Release 链接。

---

## 6. 校验单格式（两列）

```text
<SHA-256 小写十六进制>  <文件名>
```

- 每行两列，之间**两个空格**；不写字节数，不写路径前缀，不写注释。
- 覆盖该版本目录内除校验单自身外的**全部**发布文件（APK、源码包、CHANGELOG）。
- 校验单本身不写自身哈希。
- 校验单**最后生成、最后上传**；上传完成后按校验单逐文件回读 SHA-256 核对一致。

示例（3.0.0）：

```text
<apk 的 sha256>  elegantgeek-appreplacer-3.0.0-android.apk
<tar.gz 的 sha256>  elegantgeek-appreplacer-src-3.0.0.tar.gz
<md 的 sha256>  CHANGELOG-3.0.0.md
```

---

## 7. 源码包规则

- 形式：`tar.gz`，解压后为单一项目根目录（`AppReplacer/`）。
- 保留 `gradlew` 等脚本的可执行权限与空目录（如 `res/mipmap-*`）。
- 必须排除：
  - 构建与缓存：`build/`、`.gradle/`、`.kotlin/`、`rust/target/`、`rust/vendor/EGLC/target/`、`*.iml`
  - 版本与 IDE：`.git/`、`.idea/`、`.DS_Store`
  - 产物目录：根目录 `dist/`、`preview/`（产物目录）、`*.apk`、`*.aab`、`*.zip`
  - 密钥与凭证：`keystore.properties`、`keystore.properties.example` 以外的 `local.properties`、`keys/`、`*.jks`、`*.keystore`、`creds*.json`、`.curlrc-*`、`upload-*.sh`、`*.log`
- **注意**：不得按目录名一刀切排除 `preview`——`app/src/preview` 是 preview 通道的源码集，必须打包；只排除根目录的产物目录。
- 打包后必须自检：
  1. 列出 tar 清单，确认无 `keystore.properties`、无 `*.jks`、无 `*.keystore`、无 `keys/`、无 `build/`、无 `dist/`、无 `.git/`；
  2. 在解压内容里检索真实密码/密钥字样，命中数为 0；
  3. 在解压内容里检索发布时所用的账号密码，命中数为 0。
- 两个版本各自打一份源码包（内容对应各自版本状态），分别命名上传。

---

## 8. 应用内更新与通道筛选

内置版本目录作为唯一更新源（123 分享目录，结构含 `versions/<版本>/`）。检查更新时必须按当前安装包的通道筛选：

- **release 通道**：只接受纯正式版本目录（`x.y.z`），**忽略任何含 `-preview` 的版本目录**（历史 `-rc` 目录同样不作为正式更新候选）；只在正式候选里取语义版本最高者。
- **preview 通道**：**只认预览目录**（目录名含 `-preview` 的版本），只在预览候选里取最高者。
- 通道判定以当前运行包名为准：`com.appreplacer.app.preview` 为 preview，`com.appreplacer.app` 为 release。
- 仍保持语义版本比较、不降级、下载后校验包名 / 版本 / 签名再交系统安装器。

---

## 9. 发版流程（每次照做）

1. 对齐版本：读云端 `versions/` 目录名与项目版本字段，确定新 `versionName` 与 `versionCode`。
2. 代码与测试：改动完成，单元测试全绿。
3. 构建：`./gradlew :app:assembleRelease :app:assemblePreview`（JDK 17；Android SDK `platforms/android-35`、`build-tools/35.0.0`）。分别核对：
   - release APK：包名 `com.appreplacer.app`、versionName `3.0.0`、versionCode `170`、签名证书为正式证书指纹、无 `Mcp*` 类、无 8765 监听相关类；
   - preview APK：包名 `com.appreplacer.app.preview`、versionName `3.0.0-preview.1`、versionCode `170`、同一证书指纹、含 `Mcp*` 类、`debuggable=true`、应用名「替换应用 Preview」。
4. 写 `CHANGELOG-<versionName>.md`：本版改动、APK 字节数与 SHA-256、测试结果、已知风险与未验证项。
5. 打源码包 `elegantgeek-appreplacer-src-<versionName>.tar.gz` 并按第 7 节自检。
6. 生成两列 `SHA256SUMS-<versionName>.txt`（**最后生成**）。
7. 上传到 `/webdav/versions/<versionName>/`：先传 APK、源码包、CHANGELOG，**最后传校验单**。
8. 回读校验：重新下载每个文件比对 SHA-256 与字节数；核对云端目录文件清单恰好 4 件。
9. 推送 GitHub：把源码与文档（含更新后的 `README.md`、`RELEASE.md`、`CHANGELOG-<versionName>.md`）推送到 `ElegantGeek/AppReplacer` 的 `main`；推送前复核暂存/跟踪文件不含 `keys/`、`keystore.properties`、`*.jks`、`*.keystore`、`local.properties`、`dist/`、构建产物及任何密码/令牌。
10. 创建 GitHub Release：正式版 tag `v<versionName>`、预览版 tag `v<versionName>`（`--prerelease`），标题 `AppReplacer <versionName>`，正文取对应 CHANGELOG，上传 APK、源码包、CHANGELOG、校验单 4 个资产；`gh release view` + 下载资产核对字节数与 SHA-256。
11. 更新 `/webdav/README.md`：开头区分「最新正式版」「最新预览版」两栏，写清各自的版本、日期、包名、versionCode、产物文件、SHA-256、要点，并补齐 GitHub 仓库与两个 Release 的链接；保留历史版本列表。上传后回读确认。
12. 汇报只用纯文字：两包路径/版本/versionCode/字节数/SHA-256、云端位置、GitHub 仓库与两个 Release 的 URL、校验结果、未验证项。

---

## 10. 发布红线（任一条违反即不得发布）

- 不改两个包名、不换签名证书。
- 不再产出 debug 包；preview 必须使用正式 keystore 签名。
- MCP 只能监听 `127.0.0.1`；release 包内不得含 MCP 源码或服务。
- 不删、不改任何已发布的旧版本目录；同一版本内部重传只覆盖同名文件。
- 密码、密钥、`keystore.properties` 不得进入源码包、文档、命令行可见参数、任何云端文件或 GitHub 公开仓库（含历史提交）。
- 校验单必须是两列格式、覆盖全部发布文件、最后生成最后上传；上传后必须回读校验并通过。
- 云端根 `README.md` 必须区分最新正式版与最新预览版，并写清 GitHub 入口；两处发布（WebDAV 版本目录、GitHub Release 资产）文件与 SHA-256 必须一致且均回读通过。