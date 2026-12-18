//! Minimal MCP (Model Context Protocol) server over an EGLC log directory.
//!
//! Gated behind the `mcp` feature. It speaks newline-delimited JSON-RPC on
//! stdio and never opens a writer, so it can read a directory while the host
//! process keeps appending to the same segments. Every tool is read-only;
//! `share_logs` returns JSONL text by default; `mode:"file"` writes into `<dir>/exports/`.
//!
//! Run it as `eglc-mcp --dir <log-dir>` and point an MCP client at it.

use std::collections::HashMap;
use std::fs;
use std::io::{self, BufRead, Write};
use std::path::{Path, PathBuf};

use crate::export::export as export_jsonl;
use crate::format::format_iso;
use crate::json::{escape_into, object_entries, value_i64, value_string, value_u64};
use crate::query::{query as run_query, Order, Page, Query};
use crate::reader::{collect_stats, list_segments, segment_bytes};
use crate::unique_export_path;
use crate::{Kind, Level, Phase, Record};

/// Newest protocol revision this server implements.
pub const PROTOCOL_VERSION: &str = "2025-06-18";

const MAX_MESSAGE_CHARS: usize = 1024;
const MAX_FIELDS_CHARS: usize = 512;
const MAX_SHARE_CHARS: usize = 40_000;
const TRIAGE_WINDOW: usize = 2000;

/// Server configuration. `dir` is the host application's EGLC directory.
#[derive(Clone, Debug)]
pub struct Options {
    pub dir: PathBuf,
}

impl Options {
    pub fn new(dir: impl Into<PathBuf>) -> Options {
        Options { dir: dir.into() }
    }
}

/// Serves MCP over stdio until EOF. Only protocol messages go to stdout;
/// diagnostics go to stderr.
/// Ready-to-use connection artifacts for common MCP clients.
pub struct Connect {
    /// `mcpServers` JSON for any client that reads a config file.
    pub json: String,
    /// Claude Code CLI one-liner.
    pub claude: String,
    /// Cursor install deeplink.
    pub cursor: String,
    /// VS Code install link.
    pub vscode: String,
}

impl Connect {
    /// Human- and AI-readable rendering with one labeled block per client.
    pub fn render(&self) -> String {
        format!(
            "EGLC MCP · one-click connect\n\n\
             [1] Claude Code\n{}\n\n\
             [2] Cursor (open on this machine)\n{}\n\n\
             [3] VS Code (open on this machine)\n{}\n\n\
             [4] Any client (JSON)\n{}\n",
            self.claude, self.cursor, self.vscode, self.json
        )
    }
}

/// Builds absolute-path artifacts so the output can be pasted or clicked as-is.
pub fn connect(exe: &Path, dir: &Path) -> Connect {
    let exe = absolute(exe).display().to_string();
    let dir = absolute(dir).display().to_string();
    let json = format!(
        "{{\"mcpServers\":{{\"eglc\":{{\"command\":{},\"args\":[\"--dir\",{}]}}}}}}",
        quoted(&exe),
        quoted(&dir)
    );
    let server = format!(
        "{{\"command\":{},\"args\":[\"--dir\",{}]}}",
        quoted(&exe),
        quoted(&dir)
    );
    let cursor = format!(
        "cursor://anysphere.cursor-deeplink/mcp/install?name=eglc&config={}",
        percent_encode(&base64(server.as_bytes()))
    );
    let vscode_cfg = format!(
        "{{\"name\":\"eglc\",\"type\":\"stdio\",\"command\":{},\"args\":[\"--dir\",{}]}}",
        quoted(&exe),
        quoted(&dir)
    );
    let vscode = format!("vscode:mcp/install?{}", percent_encode(&vscode_cfg));
    let claude = format!(
        "claude mcp add eglc -- {} --dir {}",
        quoted(&exe),
        quoted(&dir)
    );
    Connect {
        json,
        claude,
        cursor,
        vscode,
    }
}

/// Existing paths are canonicalized; missing ones are anchored to the cwd.
fn absolute(path: &Path) -> PathBuf {
    match fs::canonicalize(path) {
        Ok(resolved) => strip_verbatim(resolved),
        Err(_) if path.is_absolute() => path.to_path_buf(),
        Err(_) => std::env::current_dir()
            .map(|cwd| cwd.join(path))
            .unwrap_or_else(|_| path.to_path_buf()),
    }
}

/// Windows canonicalization adds a `\\?\` prefix that client configs reject.
fn strip_verbatim(path: PathBuf) -> PathBuf {
    let text = path.to_string_lossy();
    if let Some(rest) = text.strip_prefix(r"\\?\UNC\") {
        return PathBuf::from(format!(r"\\{rest}"));
    }
    if let Some(rest) = text.strip_prefix(r"\\?\") {
        return PathBuf::from(rest);
    }
    path
}

fn base64(input: &[u8]) -> String {
    const TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity(input.len().div_ceil(3) * 4);
    for chunk in input.chunks(3) {
        let b = [
            chunk[0],
            *chunk.get(1).unwrap_or(&0),
            *chunk.get(2).unwrap_or(&0),
        ];
        let n = ((b[0] as u32) << 16) | ((b[1] as u32) << 8) | b[2] as u32;
        out.push(TABLE[(n >> 18 & 63) as usize] as char);
        out.push(TABLE[(n >> 12 & 63) as usize] as char);
        out.push(if chunk.len() > 1 {
            TABLE[(n >> 6 & 63) as usize] as char
        } else {
            '='
        });
        out.push(if chunk.len() > 2 {
            TABLE[(n & 63) as usize] as char
        } else {
            '='
        });
    }
    out
}

/// Percent-encodes everything outside the URL unreserved set.
fn percent_encode(s: &str) -> String {
    const HEX: &[u8; 16] = b"0123456789ABCDEF";
    let mut out = String::with_capacity(s.len() * 2);
    for byte in s.bytes() {
        match byte {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'.' | b'_' | b'~' => {
                out.push(byte as char)
            }
            _ => {
                out.push('%');
                out.push(HEX[(byte >> 4) as usize] as char);
                out.push(HEX[(byte & 15) as usize] as char);
            }
        }
    }
    out
}

pub fn serve_stdio(opts: Options) -> io::Result<()> {
    let stdin = io::stdin();
    let mut stdout = io::stdout().lock();
    for line in stdin.lock().lines() {
        let line = line?;
        if line.trim().is_empty() {
            continue;
        }
        if let Some(resp) = handle(&opts, &line) {
            stdout.write_all(resp.as_bytes())?;
            stdout.write_all(b"\n")?;
            stdout.flush()?;
        }
    }
    Ok(())
}

/// Handles one JSON-RPC message. Returns `None` for notifications.
pub fn handle(opts: &Options, raw: &str) -> Option<String> {
    // `object_entries` reports byte ranges into the trimmed text; trim once
    // here so every later slice lines up.
    let raw = raw.trim();
    let entries = match object_entries(raw) {
        Some(e) => e,
        None => return Some(error_response("null", -32700, "parse error")),
    };
    let id = field(raw, &entries, "id");
    let method = field(raw, &entries, "method").and_then(value_string);
    let Some(method) = method else {
        return id.map(|id| error_response(id, -32600, "missing method"));
    };
    match method.as_str() {
        "initialize" => id.map(|id| {
            let result = initialize_result(field(raw, &entries, "params"));
            ok_response(id, &result)
        }),
        "notifications/initialized" | "notifications/cancelled" => None,
        "ping" => id.map(|id| ok_response(id, "{}")),
        "tools/list" => id.map(|id| ok_response(id, &format!("{{\"tools\":{TOOLS}}}"))),
        "tools/call" => {
            let id = id?;
            match call_tool(opts, field(raw, &entries, "params")) {
                Ok(text) => Some(ok_response(id, &tool_result(&text, false))),
                Err(ToolError::Rpc(code, msg)) => Some(error_response(id, code, &msg)),
                Err(ToolError::Tool(msg)) => Some(ok_response(id, &tool_result(&msg, true))),
            }
        }
        other => id.map(|id| error_response(id, -32601, &format!("method not found: {other}"))),
    }
}

fn field<'a>(
    raw: &'a str,
    entries: &[(String, std::ops::Range<usize>)],
    key: &str,
) -> Option<&'a str> {
    entries
        .iter()
        .find(|(k, _)| k == key)
        .map(|(_, r)| &raw[r.clone()])
}

fn initialize_result(params: Option<&str>) -> String {
    let args = Args::new(params.unwrap_or("{}"));
    let version = args
        .string("protocolVersion")
        .unwrap_or_else(|| PROTOCOL_VERSION.to_string());
    format!(
        r#"{{"protocolVersion":{},"capabilities":{{"tools":{{"listChanged":false}}}},"serverInfo":{{"name":"eglc","version":{}}},"instructions":"Read-only EGLC log interfaces over a host app's log directory; MCP is only the transport. Call triage first when something just failed; use query_logs for follow-up."}}"#,
        quoted(&version),
        quoted(env!("CARGO_PKG_VERSION"))
    )
}

fn ok_response(id: &str, result: &str) -> String {
    format!(r#"{{"jsonrpc":"2.0","id":{id},"result":{result}}}"#)
}

fn error_response(id: &str, code: i32, message: &str) -> String {
    format!(
        r#"{{"jsonrpc":"2.0","id":{id},"error":{{"code":{code},"message":{}}}}}"#,
        quoted(message)
    )
}

fn tool_result(text: &str, is_error: bool) -> String {
    format!(
        r#"{{"content":[{{"type":"text","text":{}}}],"isError":{}}}"#,
        quoted(text),
        is_error
    )
}

fn quoted(s: &str) -> String {
    let mut out = String::with_capacity(s.len() + 2);
    out.push('"');
    escape_into(&mut out, s);
    out.push('"');
    out
}

#[derive(Debug)]
enum ToolError {
    Rpc(i32, String),
    Tool(String),
}

fn read_failed(e: io::Error) -> ToolError {
    ToolError::Tool(format!("read failed: {e}"))
}

fn call_tool(opts: &Options, params: Option<&str>) -> Result<String, ToolError> {
    let p = Args::new(params.unwrap_or("{}"));
    let name = p
        .string("name")
        .ok_or_else(|| ToolError::Rpc(-32602, "missing tool name".to_string()))?;
    let argv = p.value("arguments").unwrap_or("{}");
    match name.as_str() {
        "triage" => tool_triage(opts, argv),
        "query_logs" => tool_query(opts, argv),
        "sessions" => tool_sessions(opts, argv),
        "stats" => tool_stats(opts, argv),
        "share_logs" => tool_share(opts, argv),
        other => Err(ToolError::Rpc(-32602, format!("unknown tool: {other}"))),
    }
}

/// Borrowed view over one JSON object, using the core's validator for keys and
/// value ranges so the server needs no serde.
struct Args<'a> {
    raw: &'a str,
    entries: Vec<(String, std::ops::Range<usize>)>,
}

impl<'a> Args<'a> {
    fn new(raw: &'a str) -> Args<'a> {
        let raw = raw.trim();
        Args {
            raw,
            entries: object_entries(raw).unwrap_or_default(),
        }
    }

    fn value(&self, key: &str) -> Option<&'a str> {
        self.entries
            .iter()
            .find(|(k, _)| k == key)
            .map(|(_, r)| &self.raw[r.clone()])
    }

    fn string(&self, key: &str) -> Option<String> {
        value_string(self.value(key)?)
    }

    fn u64(&self, key: &str) -> Option<u64> {
        value_u64(self.value(key)?)
    }

    fn i64(&self, key: &str) -> Option<i64> {
        value_i64(self.value(key)?)
    }

    fn usize(&self, key: &str) -> Option<usize> {
        self.u64(key).map(|v| v as usize)
    }
}

fn ensure_dir(dir: &Path) -> Result<(), ToolError> {
    if dir.is_dir() {
        Ok(())
    } else {
        Err(ToolError::Tool(format!(
            "log dir not found: {}. Pass --dir with the host app's EGLC directory.",
            dir.display()
        )))
    }
}

/// `last_minutes` shortcut: shared by every tool that builds a `Query`.
fn apply_last_minutes(q: &mut Query, a: &Args) {
    if let Some(minutes) = a.u64("last_minutes") {
        if minutes > 0 {
            q.from_ns = crate::now_ns().saturating_sub(minutes.saturating_mul(60_000_000_000));
        }
    }
}

fn build_query(a: &Args) -> Result<Query, String> {
    let mut q = Query {
        limit: a.usize("limit").unwrap_or(30).clamp(1, 200),
        order: match a.string("order").as_deref() {
            Some("oldest") => Order::OldestFirst,
            _ => Order::NewestFirst,
        },
        ..Query::default()
    };
    if let Some(v) = a.string("kind") {
        q.kind = Some(match v.as_str() {
            "event" => Kind::Event,
            "diag" => Kind::Diag,
            other => return Err(format!("unknown kind: {other}")),
        });
    }
    if let Some(v) = a.string("min_level") {
        q.min_level = Some(Level::parse(&v).ok_or_else(|| format!("unknown level: {v}"))?);
    }
    if let Some(v) = a.string("max_level") {
        q.max_level = Some(Level::parse(&v).ok_or_else(|| format!("unknown level: {v}"))?);
    }
    apply_last_minutes(&mut q, a);
    if let Some(v) = a.u64("from_ns") {
        q.from_ns = v;
    }
    if let Some(v) = a.u64("to_ns") {
        q.to_ns = v;
    }
    q.action_prefix = a.string("action_prefix").unwrap_or_default();
    q.keyword = a.string("keyword").unwrap_or_default();
    q.session = a.string("session").filter(|s| !s.is_empty());
    q.cursor = a.string("cursor").filter(|s| !s.is_empty());
    Ok(q)
}

fn tool_query(opts: &Options, argv: &str) -> Result<String, ToolError> {
    ensure_dir(&opts.dir)?;
    let args = Args::new(argv);
    let q = build_query(&args).map_err(ToolError::Tool)?;
    let mut page = run_query(&opts.dir, &q).map_err(read_failed)?;
    trim_page(&mut page);
    Ok(page.to_json())
}

fn tool_triage(opts: &Options, argv: &str) -> Result<String, ToolError> {
    ensure_dir(&opts.dir)?;
    let args = Args::new(argv);
    let window = args
        .usize("window")
        .unwrap_or(TRIAGE_WINDOW)
        .clamp(100, 10_000);
    let mut q = Query {
        limit: window,
        order: Order::NewestFirst,
        ..Query::default()
    };
    apply_last_minutes(&mut q, &args);
    let page = run_query(&opts.dir, &q).map_err(read_failed)?;
    let segments = list_segments(&opts.dir).map_err(read_failed)?.len();
    let bytes = segment_bytes(&opts.dir).map_err(read_failed)?;
    Ok(render_triage(&opts.dir, &page, segments, bytes))
}

fn render_triage(dir: &Path, page: &Page, segments: usize, bytes: u64) -> String {
    let mut out = String::new();
    out.push_str("EGLC triage\n");
    out.push_str(&format!("dir: {}\n", dir.display()));
    if page.items.is_empty() {
        out.push_str("records: none in the scan window\n");
        out.push_str(
            "verdict: no readable records; check --dir and that the host is writing here.\n",
        );
        return out;
    }
    out.push_str(&format!(
        "segments: {segments}  bytes: {}  window: {} records\n",
        human_bytes(bytes),
        page.items.len()
    ));
    let newest = page.items[0].ts_ns;
    let oldest = page.items.last().map(|r| r.ts_ns).unwrap_or(newest);
    out.push_str(&format!(
        "window span: {} .. {}\n",
        format_iso(oldest),
        format_iso(newest)
    ));

    let mut fatal = 0usize;
    let mut error = 0usize;
    let mut warn = 0usize;
    let mut fatal_lines = Vec::new();
    let mut error_lines = Vec::new();
    for r in &page.items {
        match r.level {
            Level::Fatal => {
                fatal += 1;
                if fatal_lines.len() < 5 {
                    fatal_lines.push(short(r, 300));
                }
            }
            Level::Error => {
                error += 1;
                if error_lines.len() < 8 {
                    error_lines.push(short(r, 300));
                }
            }
            Level::Warn => warn += 1,
            _ => {}
        }
    }
    out.push_str(&format!(
        "levels: fatal={fatal} error={error} warn={warn}\n"
    ));

    if let Some(r) = page.items.iter().find(|r| !r.session.is_empty()) {
        let errs = page
            .items
            .iter()
            .filter(|x| x.session == r.session && x.level >= Level::Error)
            .count();
        out.push_str(&format!(
            "latest session: {} (errors in window: {errs})\n",
            r.session
        ));
    }

    if !fatal_lines.is_empty() {
        out.push_str("\n-- fatal --\n");
        for line in &fatal_lines {
            out.push_str(line);
            out.push('\n');
        }
    }
    if !error_lines.is_empty() {
        out.push_str("\n-- errors (newest first) --\n");
        for line in &error_lines {
            out.push_str(line);
            out.push('\n');
        }
    }
    out.push('\n');
    let verdict = if fatal > 0 {
        "fatal records present; read those first, then the session that produced them."
    } else if error > 0 {
        "no fatal, but errors present; inspect the newest error and its session."
    } else {
        "no fatal or error in the window; widen window or last_minutes, or query_logs with a keyword."
    };
    out.push_str(&format!("verdict: {verdict}\n"));
    out
}

fn tool_sessions(opts: &Options, argv: &str) -> Result<String, ToolError> {
    ensure_dir(&opts.dir)?;
    let args = Args::new(argv);
    let limit = args.usize("limit").unwrap_or(20).clamp(1, 100);
    let mut q = Query {
        limit: (limit * 40).clamp(200, 4000),
        order: Order::NewestFirst,
        ..Query::default()
    };
    apply_last_minutes(&mut q, &args);
    let page = run_query(&opts.dir, &q).map_err(read_failed)?;

    #[derive(Default)]
    struct Agg {
        label: String,
        start: u64,
        end: u64,
        last: u64,
        records: u64,
        errors: u64,
    }

    let mut map: HashMap<String, Agg> = HashMap::new();
    for r in &page.items {
        if r.session.is_empty() {
            continue;
        }
        let agg = map.entry(r.session.clone()).or_default();
        agg.records += 1;
        if r.level >= Level::Error {
            agg.errors += 1;
        }
        agg.last = agg.last.max(r.ts_ns);
        if r.action == "session.start" {
            agg.label = r.message.clone();
            agg.start = r.ts_ns;
        } else if r.action == "session.end" {
            agg.end = r.ts_ns;
        }
    }

    let mut list: Vec<(String, Agg)> = map.into_iter().collect();
    list.sort_by_key(|entry| std::cmp::Reverse(entry.1.last));
    list.truncate(limit);

    let mut out = String::from("{\"sessions\":[");
    for (i, (id, agg)) in list.iter().enumerate() {
        if i > 0 {
            out.push(',');
        }
        out.push_str(&format!(
            "{{\"id\":{},\"label\":{},\"start\":{},\"end\":{},\"last\":{},\"records\":{},\"errors\":{},\"duration_ms\":{}}}",
            quoted(id),
            quoted(&agg.label),
            ts_json(agg.start),
            ts_json(agg.end),
            ts_json(agg.last),
            agg.records,
            agg.errors,
            if agg.end > agg.start { (agg.end - agg.start) / 1_000_000 } else { 0 }
        ));
    }
    out.push_str(&format!("],\"scanned\":{}}}", page.items.len()));
    Ok(out)
}

fn tool_stats(opts: &Options, _argv: &str) -> Result<String, ToolError> {
    ensure_dir(&opts.dir)?;
    let st = collect_stats(&opts.dir, 0).map_err(read_failed)?;
    Ok(format!(
        "{{\"dir\":{},\"records\":{},\"bytes\":{},\"segments\":{},\"oldest\":{},\"newest\":{}}}",
        quoted(&opts.dir.display().to_string()),
        st.records,
        st.bytes,
        st.segments,
        ts_json(st.oldest_ns),
        ts_json(st.newest_ns)
    ))
}

/// Default is `share`: return the records themselves as copy-ready JSONL, so
/// the caller never has to locate a file. `mode:"file"` keeps the optional
/// export into `<dir>/exports/` for callers that want an artifact on disk.
fn tool_share(opts: &Options, argv: &str) -> Result<String, ToolError> {
    ensure_dir(&opts.dir)?;
    let args = Args::new(argv);
    match args.string("mode").as_deref().unwrap_or("share") {
        "share" => share_inline(opts, &args),
        "file" => export_file(opts, &args),
        other => Err(ToolError::Tool(format!(
            "unknown mode: {other}; use share or file"
        ))),
    }
}

fn share_inline(opts: &Options, a: &Args) -> Result<String, ToolError> {
    let mut q = build_query(a).map_err(ToolError::Tool)?;
    q.limit = a.usize("limit").unwrap_or(200).clamp(1, 1000);
    if a.string("order").is_none() {
        q.order = Order::OldestFirst;
    }
    q.cursor = None;
    let page = run_query(&opts.dir, &q).map_err(read_failed)?;

    let mut body = String::new();
    let mut used = 0usize;
    let mut emitted = 0usize;
    for r in &page.items {
        let mut line = String::with_capacity(256);
        crate::query::record_json(&mut line, r);
        line.push('\n');
        let width = line.chars().count();
        if used + width > MAX_SHARE_CHARS && emitted > 0 {
            break;
        }
        used += width;
        body.push_str(&line);
        emitted += 1;
    }
    let truncated = emitted < page.items.len() || page.has_more;
    let cursor = if page.has_more {
        page.next_cursor.as_deref().map(quoted)
    } else {
        None
    };
    let mut out = format!(
        "{{\"_meta\":{{\"tool\":\"share_logs\",\"records\":{emitted},\"matched\":{},\"has_more\":{},\"next_cursor\":{},\"truncated\":{}}}}}\n",
        page.items.len(),
        page.has_more,
        cursor.unwrap_or_else(|| "null".to_string()),
        truncated
    );
    out.push_str(&body);
    Ok(out)
}

fn export_file(opts: &Options, args: &Args) -> Result<String, ToolError> {
    // Export streams every match; EGLC's paging limit does not apply here.
    let q = build_query(args).map_err(ToolError::Tool)?;

    let exports = opts.dir.join("exports");
    fs::create_dir_all(&exports)
        .map_err(|e| ToolError::Tool(format!("cannot create exports dir: {e}")))?;
    let host = args.string("host").unwrap_or_else(|| "eglc".to_string());
    let tz = args.i64("tz_offset_min").unwrap_or(0).clamp(-1440, 1440) as i32;
    let base = crate::export_file_name(&host, crate::now_ns(), tz);
    let path = unique_export_path(&exports, &base);
    let records = export_jsonl(&opts.dir, &q, &path)
        .map_err(|e| ToolError::Tool(format!("export failed: {e}")))?;
    let bytes = fs::metadata(&path).map(|m| m.len()).unwrap_or(0);
    Ok(format!(
        "{{\"mode\":\"file\",\"path\":{},\"records\":{records},\"bytes\":{bytes}}}",
        quoted(&path.display().to_string())
    ))
}

fn trim_page(page: &mut Page) {
    for r in &mut page.items {
        truncate(&mut r.message, MAX_MESSAGE_CHARS);
        cap_fields(&mut r.fields, MAX_FIELDS_CHARS);
    }
}

/// Splits `s` after `max` chars; `None` means it already fits.
fn cut_chars(s: &str, max: usize) -> Option<(String, usize)> {
    let total = s.chars().count();
    (total > max).then(|| (s.chars().take(max).collect(), total - max))
}

/// Keeps oversized `fields` valid JSON: truncating raw text would turn a
/// structured object into `_raw`, so the cap is wrapped in an explicit marker.
fn cap_fields(s: &mut String, max: usize) {
    if let Some((kept, extra)) = cut_chars(s, max) {
        let mut out = String::from("{\"_truncated\":\"");
        escape_into(&mut out, &kept);
        out.push_str(&format!("...(+{extra} chars)\"}}"));
        *s = out;
    }
}

fn truncate(s: &mut String, max: usize) {
    if let Some((kept, extra)) = cut_chars(s, max) {
        *s = format!("{kept}...(+{extra} chars)");
    }
}

fn short(r: &Record, max: usize) -> String {
    let mut line = format!("{}  {}  ", format_iso(r.ts_ns), r.level.label().trim());
    if r.phase == Phase::None {
        line.push_str(&r.action);
    } else {
        line.push_str(&format!("{}/{}", r.action, r.phase.as_str()));
    }
    if !r.message.is_empty() {
        let mut msg = r.message.clone();
        truncate(&mut msg, max);
        line.push_str("  ");
        line.push_str(&msg);
    }
    if !r.fields.is_empty() && r.fields != "{}" {
        let mut fields = r.fields.clone();
        truncate(&mut fields, 200);
        line.push_str("  ");
        line.push_str(&fields);
    }
    line
}

fn ts_json(ns: u64) -> String {
    if ns == 0 {
        "null".to_string()
    } else {
        quoted(&format_iso(ns))
    }
}

fn human_bytes(n: u64) -> String {
    const UNITS: [&str; 4] = ["B", "KiB", "MiB", "GiB"];
    let mut value = n as f64;
    let mut unit = 0;
    while value >= 1024.0 && unit < UNITS.len() - 1 {
        value /= 1024.0;
        unit += 1;
    }
    if unit == 0 {
        format!("{n} B")
    } else {
        format!("{value:.1} {}", UNITS[unit])
    }
}

const TOOLS: &str = concat!(
    "[",
    r#"{"name":"triage","description":"One-call summary of what just went wrong: newest fatal/panic and error records, the session they belong to, and log coverage. Call this first when the user reports a failure.","inputSchema":{"type":"object","properties":{"last_minutes":{"type":"integer","minimum":0,"description":"Only look at records from the last N minutes. 0 = whole log (default)."},"window":{"type":"integer","minimum":100,"maximum":10000,"description":"How many of the newest records to scan. Default 2000."}},"additionalProperties":false}},"#,
    r#"{"name":"query_logs","description":"Query records with EGLC native filters and a stable cursor. Returns JSON: items, count, has_more, next_cursor. Messages are capped at 1024 chars, fields at 512.","inputSchema":{"type":"object","properties":{"kind":{"type":"string","enum":["event","diag"],"description":"event = audit stream, diag = diagnostics."},"min_level":{"type":"string","enum":["trace","debug","info","warn","error","fatal"]},"max_level":{"type":"string","enum":["trace","debug","info","warn","error","fatal"]},"last_minutes":{"type":"integer","minimum":0,"description":"Shortcut for from_ns = now - N minutes."},"from_ns":{"type":"integer","description":"Inclusive lower bound, unix nanoseconds."},"to_ns":{"type":"integer","description":"Inclusive upper bound, unix nanoseconds."},"action_prefix":{"type":"string","description":"Case-sensitive prefix, e.g. export. or screen."},"keyword":{"type":"string","description":"Case-insensitive substring over action, message, fields and file."},"session":{"type":"string","description":"Exact session id."},"cursor":{"type":"string","description":"next_cursor from the previous page."},"limit":{"type":"integer","minimum":1,"maximum":200,"description":"Records per page. Default 30."},"order":{"type":"string","enum":["newest","oldest"],"description":"Default newest."}},"additionalProperties":false}},"#,
    r#"{"name":"sessions","description":"List recent sessions with record and error counts, newest first. Use it to find which run failed.","inputSchema":{"type":"object","properties":{"limit":{"type":"integer","minimum":1,"maximum":100,"description":"Sessions to return. Default 20."},"last_minutes":{"type":"integer","minimum":0}},"additionalProperties":false}},"#,
    r#"{"name":"stats","description":"Record count, byte size, segment count and time coverage of the log directory. Scans the whole log.","inputSchema":{"type":"object","properties":{},"additionalProperties":false}},"#,
    r#"{"name":"share_logs","description":"Share matching records as JSONL text by default, so the caller never locates a file. mode=file writes into <dir>/exports/ and returns the path.","inputSchema":{"type":"object","properties":{"mode":{"type":"string","enum":["share","file"],"description":"share = return JSONL text (default); file = write into <dir>/exports/."},"limit":{"type":"integer","minimum":1,"maximum":1000,"description":"Share mode record cap, default 200."},"order":{"type":"string","enum":["oldest","newest"],"description":"Share mode direction, default oldest."},"host":{"type":"string","description":"File mode: name stem, default eglc."},"tz_offset_min":{"type":"integer","description":"File mode: UTC offset for the name stamp, default 0."},"kind":{"type":"string","enum":["event","diag"]},"min_level":{"type":"string","enum":["trace","debug","info","warn","error","fatal"]},"max_level":{"type":"string","enum":["trace","debug","info","warn","error","fatal"]},"last_minutes":{"type":"integer","minimum":0},"from_ns":{"type":"integer"},"to_ns":{"type":"integer"},"action_prefix":{"type":"string"},"keyword":{"type":"string"},"session":{"type":"string"}},"additionalProperties":false}}"#,
    "]"
);
#[cfg(test)]
mod tests {
    use super::*;
    use crate::{Config, Core};

    fn tmp(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("eglc-mcp-{}-{}", name, std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        dir
    }

    fn seed(dir: &Path) {
        let core = Core::open(Config {
            dir: dir.to_path_buf(),
            app_id: "t".to_string(),
            ..Config::default()
        })
        .unwrap();
        core.event("app.start", Phase::Start, "boot", "{}").unwrap();
        core.diag(Level::Error, "net", "connect failed", r#"{"code":7}"#)
            .unwrap();
        let session = core.start_session("checkout");
        core.event("export.run", Phase::Start, "export", "{}")
            .unwrap();
        session.finish().unwrap();
    }

    fn call(opts: &Options, body: &str) -> String {
        handle(opts, body).expect("response expected")
    }

    #[test]
    fn initialize_echoes_protocol_and_advertises_tools() {
        let opts = Options::new(tmp("init"));
        let resp = call(
            &opts,
            r#"{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2024-11-05"}}"#,
        );
        assert!(resp.contains(r#""protocolVersion":"2024-11-05""#));
        assert!(resp.contains(r#""tools":{"listChanged":false}"#));
        assert!(resp.contains(r#""name":"eglc""#));
    }

    #[test]
    fn notifications_get_no_response() {
        let opts = Options::new(tmp("note"));
        assert!(handle(
            &opts,
            r#"{"jsonrpc":"2.0","method":"notifications/initialized"}"#
        )
        .is_none());
    }

    #[test]
    fn tools_list_contains_every_tool() {
        let opts = Options::new(tmp("list"));
        let resp = call(&opts, r#"{"jsonrpc":"2.0","id":2,"method":"tools/list"}"#);
        for name in ["triage", "query_logs", "sessions", "stats", "share_logs"] {
            assert!(
                resp.contains(&format!(r#""name":"{name}""#)),
                "missing {name}"
            );
        }
        assert!(json_valid(&format!(r#"{{"t":{TOOLS}}}"#)));
        assert!(json_valid(&resp));
    }

    #[test]
    fn responses_are_single_line() {
        // stdio MCP frames one JSON message per line; a pretty-printed payload
        // would desynchronize every client.
        let opts = Options::new(tmp("line"));
        let resp = call(&opts, r#"{"jsonrpc":"2.0","id":10,"method":"tools/list"}"#);
        assert!(!resp.contains('\n'), "response must stay on one line");
    }

    #[test]
    fn query_logs_reads_seeded_records() {
        let dir = tmp("query");
        seed(&dir);
        let opts = Options::new(&dir);
        let resp = call(
            &opts,
            r#"{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"query_logs","arguments":{"min_level":"error","limit":5}}}"#,
        );
        assert!(resp.contains("connect failed"), "{resp}");
        assert!(resp.contains(r#""isError":false"#));
    }

    #[test]
    fn triage_reports_the_error_and_session() {
        let dir = tmp("triage");
        seed(&dir);
        let opts = Options::new(&dir);
        let resp = call(
            &opts,
            r#"{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"triage","arguments":{}}}"#,
        );
        assert!(resp.contains("error=1"), "{resp}");
        assert!(resp.contains("latest session:"), "{resp}");
        assert!(resp.contains("connect failed"), "{resp}");
    }

    #[test]
    fn sessions_groups_by_id() {
        let dir = tmp("sessions");
        seed(&dir);
        let opts = Options::new(&dir);
        let resp = call(
            &opts,
            r#"{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"sessions","arguments":{}}}"#,
        );
        assert!(resp.contains(r#"\"label\":\"checkout\""#), "{resp}");
        assert!(json_valid(&resp));
    }

    #[test]
    fn stats_counts_seeded_records() {
        let dir = tmp("stats");
        seed(&dir);
        let opts = Options::new(&dir);
        let resp = call(
            &opts,
            r#"{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"stats","arguments":{}}}"#,
        );
        assert!(resp.contains(r#"\"records\":5"#), "{resp}");
    }

    #[test]
    fn share_returns_jsonl_without_writing_files() {
        let dir = tmp("share");
        seed(&dir);
        let opts = Options::new(&dir);
        let text = call_tool(
            &opts,
            Some(r#"{"name":"share_logs","arguments":{"keyword":"connect"}}"#),
        )
        .expect("share result");
        let mut lines = text.lines();
        let head = lines.next().expect("meta line");
        assert!(head.contains(r#""tool":"share_logs""#), "{head}");
        assert!(json_valid(head), "{head}");
        let records: Vec<&str> = lines.collect();
        assert_eq!(records.len(), 1, "{text}");
        assert!(records[0].contains("connect failed"), "{text}");
        assert!(json_valid(records[0]), "{}", records[0]);
        assert!(!dir.join("exports").exists(), "share must not write files");

        let page = call_tool(
            &opts,
            Some(r#"{"name":"share_logs","arguments":{"limit":1}}"#),
        )
        .expect("share page");
        let head = page.lines().next().expect("meta line");
        assert!(head.contains(r#""has_more":true"#), "{head}");
        assert!(head.contains(r#""truncated":true"#), "{head}");
    }

    #[test]
    fn file_mode_writes_inside_log_dir() {
        let dir = tmp("export");
        seed(&dir);
        let opts = Options::new(&dir);
        let resp = call(
            &opts,
            r#"{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"share_logs","arguments":{"mode":"file","keyword":"connect"}}}"#,
        );
        assert!(resp.contains("exports"), "{resp}");
        assert!(resp.contains(r#"\"records\":1"#), "{resp}");
        let exported = fs::read_dir(dir.join("exports"))
            .unwrap()
            .filter_map(|entry| entry.ok())
            .map(|entry| entry.path())
            .find(|path| path.extension().map(|ext| ext == "jsonl").unwrap_or(false))
            .expect("jsonl exported");
        let body = fs::read_to_string(exported).unwrap();
        assert_eq!(body.lines().count(), 1);
        assert!(body.contains("connect failed"));
    }

    #[test]
    fn unknown_tool_is_a_protocol_error() {
        let opts = Options::new(tmp("unknown"));
        let resp = call(
            &opts,
            r#"{"jsonrpc":"2.0","id":8,"method":"tools/call","params":{"name":"nope","arguments":{}}}"#,
        );
        assert!(resp.contains("-32602"), "{resp}");
    }

    #[test]
    fn missing_dir_returns_tool_error() {
        let opts = Options::new(tmp("missing"));
        let resp = call(
            &opts,
            r#"{"jsonrpc":"2.0","id":9,"method":"tools/call","params":{"name":"stats","arguments":{}}}"#,
        );
        assert!(resp.contains(r#""isError":true"#), "{resp}");
        assert!(resp.contains("log dir not found"), "{resp}");
    }

    #[test]
    fn truncate_keeps_char_boundaries() {
        let mut s = "中文日志".repeat(100);
        truncate(&mut s, 10);
        assert!(s.starts_with("中文日志中文日志中文"));
        assert!(s.contains("+"));
    }

    #[test]
    fn capped_fields_stay_valid_json() {
        let mut s = format!("{{\"blob\":\"{}\"}}", "x".repeat(2000));
        cap_fields(&mut s, 100);
        assert!(crate::json::looks_like_object(&s), "{s}");
        assert!(s.contains("_truncated"));
    }

    #[test]
    fn accepts_leading_whitespace() {
        let dir = tmp("space");
        seed(&dir);
        let opts = Options::new(&dir);
        let resp = handle(
            &opts,
            "   {\"jsonrpc\":\"2.0\",\"id\":11,\"method\":\"tools/call\",\"params\":{\"name\":\"stats\",\"arguments\":{}}}",
        )
        .unwrap();
        assert!(resp.contains(r#"\"records\":5"#), "{resp}");
    }

    fn json_valid(s: &str) -> bool {
        crate::json::looks_like_object(s)
    }

    #[test]
    fn base64_matches_rfc4648() {
        assert_eq!(base64(b""), "");
        assert_eq!(base64(b"f"), "Zg==");
        assert_eq!(base64(b"fo"), "Zm8=");
        assert_eq!(base64(b"foo"), "Zm9v");
        assert_eq!(base64(b"foob"), "Zm9vYg==");
    }

    #[test]
    fn percent_encode_keeps_unreserved() {
        assert_eq!(percent_encode("a-b._~"), "a-b._~");
        assert_eq!(percent_encode(r#"{"a":1}"#), "%7B%22a%22%3A1%7D");
        assert_eq!(percent_encode("a b"), "a%20b");
    }

    #[test]
    fn verbatim_prefix_is_stripped() {
        assert_eq!(
            strip_verbatim(PathBuf::from(r"\\?\C:\logs")),
            PathBuf::from(r"C:\logs")
        );
        assert_eq!(
            strip_verbatim(PathBuf::from(r"\\?\UNC\host\share")),
            PathBuf::from(r"\\host\share")
        );
        assert_eq!(
            strip_verbatim(PathBuf::from("/tmp/logs")),
            PathBuf::from("/tmp/logs")
        );
    }

    #[test]
    fn connect_uses_absolute_paths() {
        let dir = tmp("connect");
        fs::create_dir_all(&dir).unwrap();
        let exe = dir.join("eglc-mcp");
        let links = connect(&exe, &dir);
        let dir_s = fs::canonicalize(&dir).unwrap().display().to_string();
        assert!(links.json.contains(&dir_s), "{}", links.json);
        assert!(links.json.contains(r#""args":["--dir","#), "{}", links.json);
        assert!(
            links
                .cursor
                .starts_with("cursor://anysphere.cursor-deeplink/mcp/install?name=eglc&config="),
            "{}",
            links.cursor
        );
        assert!(
            links.vscode.starts_with("vscode:mcp/install?%7B"),
            "{}",
            links.vscode
        );
        assert!(
            links.claude.starts_with("claude mcp add eglc -- \""),
            "{}",
            links.claude
        );
        assert!(links.render().contains("[4] Any client"));
        let payload = links.cursor.split("config=").nth(1).expect("config");
        assert!(
            !payload.contains('+') && !payload.contains('/') && !payload.contains('='),
            "{payload}"
        );
    }
}
