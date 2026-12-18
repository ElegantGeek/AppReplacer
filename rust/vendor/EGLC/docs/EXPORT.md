# 导出文件命名与格式（通用规则）

这条规则对所有宿主、所有绑定一致：Android/JNI、Rust、Web/WASM 或以后新增的平台，都调用同一个命名函数，不各自拼字符串。

## 日志文件

```text
<project>-<YYYYMMDD>-<HHMMSS>.jsonl
```

- `<project>`：宿主项目名，来自宿主传入的 host 参数（建议直接使用 `Config.app_id`）。不是组件名，不能写 `EGLC`。
- `<YYYYMMDD>`：导出时刻，宿主配置的本地时区，例如 `20261130`。
- `<HHMMSS>`：导出时刻的本地时分秒，24 小时制，例如 `153000`。
- `.jsonl`：JSON Lines，UTF-8、无 BOM、LF；每行一个合法 JSON 对象。
- 同一秒内重复导出不覆盖：第二个文件自动变为 `<project>-<YYYYMMDD>-<HHMMSS>-2.jsonl`。
- 项目名只保留字母、数字、`-`、`_`；其他字符折叠为 `-`，最长 48 字符；空名降级为 `app`。

示例：

```text
MyApp-20261130-153000.jsonl
QQ空间-20261130-153000.jsonl
HostLab-20261130-153000-2.jsonl
```

## 固定接口

```rust
use eglc::{export_file_name, sanitize_project};

let name = export_file_name("MyApp", eglc::now_ns(), 480);
// MyApp-YYYYMMDD-HHMMSS.jsonl
```

`Core::export_default` 默认写到 `<Config.dir>/exports`，`Core::export_named` 写到指定目录；两者都使用上面的命名规则，并返回实际路径，宿主 UI 应显示这个路径。

## 哪些 TXT 不是日志

- `EG-<slug>-SHA256SUMS-v<version>.txt`：发布校验单，不是运行日志。
- `export_bundle` 目录里的 `environment.txt`：宿主环境摘要，不含记录内容，不是日志正文。
- `export_bundle` 目录里的 `scope.txt`：查询范围摘要，不写关键字原文，不是日志正文。

support bundle 的日志正文固定叫 `logs.jsonl`；它是 JSON Lines，不是 TXT。宿主如果要压缩，压缩的是整个 support 目录，不是把 `.jsonl` 改名成 `.txt`。
