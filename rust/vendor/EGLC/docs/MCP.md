# EGLC MCP

## 是什么

EGLC 的 MCP 支持交付的是**五个日志接口**：`triage` / `query_logs` / `sessions` / `stats` / `share_logs`。MCP 只是承载这些接口的通道。

已经有 MCP 的用户，直接把这组接口接进现有客户端或网关即可，不需要再装一套 MCP 平台、客户端或服务框架。`eglc-mcp` 是一个很小的本地进程，作用只有一个：把日志目录映射成这五个接口，由你现有的 MCP 宿主按配置拉起。

`mcp` 是可选 feature；不启用时默认构建不包含这段代码，也不增加任何依赖。

## 接口与通道分层

| 层 | 谁提供 | 说明 |
|---|---|---|
| 接口 | EGLC | 五个工具的参数与返回，定义固定 |
| 通道 | 你已有的 MCP | stdio 现在可用；换传输不影响工具定义 |
| 实现 | `eglc-mcp` | 只做协议适配与只读查询，复用核心 query / export / stats |

要新增传输，只需把请求交给 `eglc::mcp::handle` 并写回它的返回值，工具逻辑不复制。

## 启动

```bash
cargo build --features mcp --bin eglc-mcp
./target/debug/eglc-mcp --dir /path/to/logs
```

`--dir` 也可以由环境变量 `EGLC_LOG_DIR` 提供。服务走 stdio，一行一条 JSON-RPC 消息；除协议响应外不向 stdout 写任何内容。

## 客户端配置

```json
{
  "mcpServers": {
    "eglc": {
      "command": "/abs/path/eglc-mcp",
      "args": ["--dir", "/abs/path/logs"]
    }
  }
}
```

支持 `mcpServers` 的客户端（Claude Desktop、Cursor、Codex 等）都用同一段配置。已经跑着 MCP 客户端或自建网关的，只把这一个条目注册进现有配置即可：不换客户端，不部署第二套 MCP。

## 一键连接

```bash
eglc-mcp connect --dir /path/to/logs
```

一次输出四份可直接使用的接入物，路径都已转成绝对路径：

| 输出 | 用法 |
|---|---|
| Claude Code 命令 | 复制执行，等价于 `claude mcp add eglc -- <eglc-mcp> --dir <logs>` |
| Cursor deeplink | 在本机点开，自动写入 Cursor 的 MCP 配置 |
| VS Code 链接 | 在本机点开，走 `vscode:mcp/install` 安装 |
| `mcpServers` JSON | 任何读配置文件的客户端直接粘贴 |

只取其中一种时加 `--client`：

```bash
eglc-mcp connect --dir /path/to/logs --client cursor
eglc-mcp connect --dir /path/to/logs --client json
```

链接里的路径是执行 `connect` 那台机器的绝对路径，所以链接要在同一台机器上打开。

## 工具

| 工具 | 用途 |
|---|---|
| `triage` | 一次调用给出结论：最近 fatal/panic、error、所属 session、日志覆盖范围 |
| `query_logs` | 原生 `Query`：kind、级别区间、时间、action 前缀、关键字、session、游标、排序 |
| `sessions` | 最近会话列表，带记录数与错误数，用来定位哪一次运行坏了 |
| `stats` | 记录数、字节、分段数、时间范围；全量扫描 |
| `share_logs` | 默认把匹配记录作为 JSONL 文本直接返回，复制即用、不用找文件；`mode=file` 才写入 `<dir>/exports/` 并返回路径 |

典型的现场流程：用户说"刚点了导出就闪退了"，AI 先调 `triage` 拿到 fatal 记录和 session id，再调 `query_logs` 拉该 session 的上下文；要贴给别人时调 `share_logs`，记录直接作为文本返回。

## 边界

- 只读：服务不打开 Writer，不写索引，不执行 retention，因此可以和宿主进程同时访问同一目录。
- `share_logs` 默认不写任何文件，记录以 JSONL 文本返回（单次上限 40000 字符，超出置 `truncated` 并给游标）；`mode=file` 才写 `<dir>/exports/`，文件名由 `host` 经 `export_file_name` 清洗，不接受任意路径。
- 拿不到进程内 `health`（队列深度、丢弃计数、写失败），那是 `Core` 的内存状态。外部读者只能看到已落盘记录。
- 单条 `message` 截断到 1024 字符、`fields` 截断到 512 字符；`triage` 里进一步压到 300 / 200。截断处会标注 `...(+N chars)`。
- 默认每页 30 条，最多 200 条；`stats` 会扫全量记录。

## Android 真机

日志在应用私有目录 `/data/data/<pkg>/files/eglc`，普通 shell 读不到。debug 包可以：

```bash
adb exec-out run-as <pkg> tar -c files/eglc | tar -x -C ./pulled
```

然后把 `./pulled/files/eglc` 交给 `--dir`。release 包应在诊断构建里提供导出入口，再导出 JSONL 交给 AI。

## 与核心的边界

MCP 层只做协议适配和只读查询，复用 `eglc::query` 与 `eglc::reader`，不复制写入、轮转、索引或导出命名逻辑。关闭 feature 时，核心 API、导出格式和日志目录布局都不变。
