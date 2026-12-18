# EGLC API

> 每个 `capabilities[].entry` 都必须出现在本文件；`egcs check` 用 C-06 核对。

## 入口

| 符号 | 说明 |
|---|---|
| `eglc::Core::open` | 按 `eglc::Config` 打开核心；创建目录并初始化分段写入器 |
| `eglc::Core::event` | 写审计事件：`action`、`Phase`、`message`、JSON `fields`；当前线程会话自动写入 `session` |
| `eglc::Core::begin` | 开始成对操作，返回 `eglc::Op`；finish / fail 自动写 duration，并继承开始时的会话 |
| `eglc::Core::diag` | 写诊断日志：`Level`、target、message、JSON `fields` |
| `eglc::Core::diag_error` | 写诊断错误，只记录 `eglc::error_reason` 的稳定分类，不复制错误消息 |
| `eglc::Core::query` | 按 `eglc::Query` 查询，返回 `eglc::Page` |
| `eglc::Core::export_default` | 默认导出到 `<Config.dir>/exports`，返回 `(PathBuf, u64)` |
| `eglc::Core::export_bundle` | 生成 support 目录：`logs.jsonl` + `environment.txt` + `scope.txt` |
| `eglc::Core::export_named` | 指定目录导出，返回 `(PathBuf, u64)` |
| `eglc::Core::stats` | 返回 `eglc::Stats`（记录数、字节、分段、丢弃、时间范围） |
| `eglc::Core::health` | 返回 `eglc::Health`：队列深度、丢弃、写失败、最近失败原因 |
| `eglc::Core::environment` | 返回不含记录内容的宿主 / 配置 / 健康报告 |
| `eglc::Core::start_session` | 开启线程本地会话，返回 `eglc::Session`；drop 自动写 `session.end` |
| `eglc::Core::current_session` | 当前线程活动会话 id |
| `eglc::filter_fields` | 按 key 白名单裁剪字段对象；实现同 `eglc::privacy::filter_fields` |
| `eglc::Core::clear` | 按 `before_ns` 删除分段；0 清空全部 |
| `eglc::Core::flush` | 立即落盘 |
| `eglc::Core::set_min_diag_level` | 运行期调整诊断门槛 |
| `eglc::Core::install_panic_hook` | 由宿主显式安装进程 panic 捕获 |
| `eglc::export_file_name` | 生成 `<项目名>-<YYYYMMDD>-<HHMMSS>.jsonl` 标准 JSON 日志文件名 |
| `eglc::mcp::serve_stdio` | feature `mcp`：stdio MCP 服务，只读访问日志目录；未启用时不编译 |
| `eglc::mcp::handle` | 处理单条 JSON-RPC 消息，供自定义传输层复用 |

## 类型

| 符号 | 说明 |
|---|---|
| `eglc::Config` | 宿主配置：目录、app_id、app_version、进程标签、轮转、`max_total_bytes` 总预算、`queue_capacity` 写入队列、fsync、级别开关、时区 |
| `eglc::Core` | 可 Clone 的核心句柄；同一进程共享写入器与序号 |
| `eglc::Query` | 流、级别、时间、action 前缀、关键字、`session`、游标、排序与 limit |
| `eglc::Page` | `items` + `next_cursor` + `has_more`，可用 `to_json()` 输出 |
| `eglc::Level` | `trace` / `debug` / `info` / `warn` / `error` / `fatal` |
| `eglc::Phase` | `start` / `end` / `fail` / `info` / `none` |
| `eglc::Kind` | `Event` 审计流 / `Diag` 诊断流 |
| `eglc::Record` | 单条记录模型，含 `session`，导出时编码为 JSONL |
| `eglc::Health` | 异步写入健康计数；`last_failure` 是稳定字符串 |
| `eglc::SupportBundle` | `export_bundle` 返回的目录与文件路径 |
| `eglc::Session` | 线程绑定会话守卫；`finish()` 返回写入结果 |
| `eglc::error_reason` | `io::ErrorKind` 到稳定错误分类的映射 |
| `eglc::Op` | `begin` 返回的守卫；`finish` / `fail` / drop 都会收尾 |
| `eglc::mcp::Options` | MCP 服务配置：`dir` 指向宿主的 EGLC 目录 |

## 最小调用

```rust
use eglc::{Config, Core, Phase, Query};

let core = Core::open(Config {
    dir: "logs".into(),
    app_id: "my_app".into(),
    ..Config::default()
})?;
core.event("app.start", Phase::Start, "cold start", r#"{"version":"0.13.0"}"#)?;
let (path, count) = core.export_default(&Query::default(), "MyApp")?;
println!("{count} records -> {}", path.display());
# Ok::<(), std::io::Error>(())
```

`export_default` 的默认目录是 `<Config.dir>/exports`；`export_named` 用于指定目录。

### 导出文件规则（硬约束）

- 日志正文是 **JSON Lines**，扩展名固定 `.jsonl`，不是 `.txt`。
- 文件名固定为 `<项目名>-<YYYYMMDD>-<HHMMSS>.jsonl`，项目名由宿主传入，不能写 `EGLC`。
- 日期时间按 `tz_offset_min` 的本地时间生成；同一秒重复导出自动追加 `-2`，不覆盖。
- `SHA256SUMS`、`environment.txt`、`scope.txt` 是发布校验或 support 元数据，不是日志正文。
- 详细规则见 `docs/EXPORT.md`。


## 写入模式

`Config.queue_capacity` 默认 `0`，`event` / `diag` 在调用线程同步写入，审计事件不会因队列满而静默丢失。宿主需要把磁盘 I/O 移出 UI 线程时设置正数，例如 `1024`：

```rust
let core = Core::open(Config {
    dir: "logs".into(),
    app_id: "my_app".into(),
    queue_capacity: 1024,
    ..Config::default()
})?;
```

异步模式下 `event` 返回 `Ok` 表示已入队；`flush` / `query` / `stats` / `export` 会先排空队列。队列满时记录被丢弃并计入 `Core::health().dropped`，`last_failure = "queue_full"`。

## 会话与 support bundle

```rust
let session = core.start_session("import");
core.event("import.start", Phase::Start, "begin", "{}")?;
// ... 同一线程的 event/diag 自动带 session id ...
session.finish()?;

let bundle = core.export_bundle(
    &Query { session: Some("s-...".into()), ..Query::default() },
    std::path::Path::new("support"),
    "MyApp",
)?;
```

`export_bundle` 产出目录，不引入 zip 依赖；宿主需要压缩时自行打包。`environment.txt` 不含记录内容，`scope.txt` 不写关键字原文。

## 隐私

`eglc::privacy::filter_fields` 是 key 白名单，不是通用脱敏器：

```rust
let safe = eglc::filter_fields(r#"{"token":"abc","count":3}"#, &["count"]);
assert_eq!(safe, r#"{"count":3}"#);
```

`Core::diag_error` 只保存 `permission_denied`、`timed_out` 等稳定分类，不保存错误消息。
