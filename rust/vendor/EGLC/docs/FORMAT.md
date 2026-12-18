# 文件格式与恢复

## 分段文件

`.lgc` 分段以时间戳、分段号、app_id、进程标签和 pid 组成名称；同一进程的写入由 `Core` 串行化。

## 记录帧

帧格式为 LGC1 v2。每帧带 CRC32；payload 前缀的第四个 `u16` 是 `session_len`，session 字节紧跟在文件名字段之后。v1 旧帧的该字段固定为 0，同一读取器仍可读取，不需要迁移。

读取端遇到 magic/version/CRC 不匹配时停止，保留此前已写入的数据；进程被杀只会丢尾部未完成帧。

## 轮转与清理

`max_file_bytes` 控制分段大小，`max_files` 控制保留数量，`max_age_days` 控制按天清理，`max_total_bytes` 控制目录总字节预算；每次新建分段、重开与统计时执行裁剪。`clear(before_ns)` 删除早于边界的整段。

panic 记录写入独立的 `*-crash-*.lgc` 分段，和普通记录使用同一帧格式，因此仍可被 `query` / `export` 读取；它不经过普通写入器锁。

## 导出

JSONL：UTF-8、无 BOM、LF，一行一个对象。记录字段见 `schema/eglc-log.schema.json`。
