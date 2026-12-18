# EGLC 最小宿主

```bash
cargo run
```

它只做三件事：打开组件、写一条 `app.start`、按宿主项目名 `MyApp` 导出 JSON 日志。
输出路径应为 `logs/exports/MyApp-<YYYYMMDD>-<HHMMSS>.jsonl`，扩展名是 `.jsonl`（JSON Lines，每行一个 JSON 对象），不是 `.txt`。
