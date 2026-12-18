# 平台矩阵

EGLC 是跨平台 Rust crate，平台矩阵固定七项。当前版本把 Android 与 Web 作为优先适配面；其余平台保留源码路径，按后续迭代补齐宿主接入与演示。

| 平台 | 状态 | 当前交付 |
|---|---|---|
| android | supported | Rust crate 可进入 Android 宿主的 Rust/JNI 构建链；`Config.dir` 使用应用私有文件目录 |
| ios | source-only | 源码与 API 可用；iOS 宿主工程与演示待后续迭代 |
| harmony | source-only | 源码与 API 可用；HarmonyOS 宿主工程与演示待后续迭代 |
| web | supported | `demo.html` 单文件 Web 演示；覆盖记录、查询、统计与 JSONL 导出 |
| windows | source-only | 源码与 API 可用；Windows 宿主适配待后续迭代 |
| macos | source-only | 源码与 API 可用；macOS 宿主适配待后续迭代 |
| linux | source-only | 源码与 API 可用；Linux 宿主适配待后续迭代 |

## 接入差异

- Android：宿主把 crate 放进自己的 Rust/JNI 构建链；`Config.dir` 指向应用私有文件目录，导出目录为 `<Config.dir>/exports`。Android facade 的 `hostName` 必须由宿主传入，输出固定为 `<hostName>-<YYYYMMDD>-<HHMMSS>.jsonl`；不得把 `.jsonl` 改成 `.txt`。
- Web：打开 `demo.html`，使用浏览器内存适配层；导出由浏览器下载目录承接。
- 其他平台：按 `examples/minimal` 接 Rust crate；需要平台安装包时另建 native 组件。
