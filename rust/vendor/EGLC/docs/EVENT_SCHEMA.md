# 事件规范

EGLC 提供存储能力；业务记录什么由宿主决定。下面是对宿主项目的建议规范。

## 两条流

| 流 | 记什么 | 入口 |
|---|---|---|
| `event` | 用户/业务动作：打开、关闭、点击、提交、失败 | `Core::event` / `Core::begin` |
| `diag` | 代码状态：网络耗时、缓存命中、渲染掉帧 | `Core::diag` / `Core::diag_error` |

判断标准：这条记录是给用户/客服/审计看，还是给开发排查看。

## action 命名

`领域.动作`，全小写，点分 2–3 层：`app.start`、`screen.open`、`file.save`、`net.fail`。

- 用动词原形；人名、文件名、id 放 `fields`。
- 同一动作在所有宿主平台保持同名。
- 配对操作使用 `begin` / `finish` / `fail`，不要手算 duration。

## fields

必须是 JSON 对象，键用小写下划线。常用类型：字符串标识、整数计数、`_ms` 耗时、`_bytes` 大小、布尔、错误对象。

禁止写入手机号、身份证、银行卡、token、cookie、明文密码、精确位置。需要关联用户时用不可逆内部 id。写入前可用 `eglc::privacy::filter_fields(&fields, &["count", "status"])` 做 key 白名单；错误用 `Core::diag_error`，只保存 `reason` 分类。

## session

`Core::start_session("import")` 之后，同一线程的 event/diag 自动带 `session`；`begin` 的 start/end 共享开始时捕获的 session。会话守卫不能跨线程移动。导出时用 `Query { session: Some(id), ..Default::default() }` 只取一次问题复现的记录。
