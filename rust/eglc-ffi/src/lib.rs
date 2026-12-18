//! JNI surface for EGLC. Every export catches panics, converts UTF-8 strings
//! at the boundary, and shares one handle table behind a mutex.

use std::cell::RefCell;
use std::collections::HashMap;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::PathBuf;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};

use eglc::{Config, Core, Kind, Level, Order, Phase, Query, Session};
use jni::objects::{JClass, JString};
use jni::sys::{jint, jlong, jstring};
use jni::JNIEnv;

/// Set from the vendored EGLC manifest by build.rs.
const EGLC_VERSION: &str = env!("EGLC_CRATE_VERSION");

static NEXT_HANDLE: AtomicI64 = AtomicI64::new(1);
static LAST_ERROR: Mutex<String> = Mutex::new(String::new());

// EGLC 0.10.0 picks export names with an exists() check and then truncates the
// file (src/lib.rs:320-348 + export.rs File::create). Two threads exporting in
// the same second can therefore pick the same path. The FFI serialises all
// exports in this process to close that window; separate processes must also
// use separate log directories.
static EXPORT_LOCK: Mutex<()> = Mutex::new(());

// EGLC 0.10.0 sessions are deliberately thread-local (Session is !Send). A JNI
// call may only end the session that was started on the same native thread;
// anything else returns "no active session on this thread" instead of
// pretending success.
thread_local! {
    static SESSIONS: RefCell<HashMap<i64, Vec<Session>>> = RefCell::new(HashMap::new());
}

fn registry() -> &'static Mutex<HashMap<i64, Arc<Core>>> {
    static REGISTRY: OnceLock<Mutex<HashMap<i64, Arc<Core>>>> = OnceLock::new();
    REGISTRY.get_or_init(|| Mutex::new(HashMap::new()))
}

fn set_error(message: impl Into<String>) {
    let mut slot = LAST_ERROR.lock().unwrap_or_else(|e| e.into_inner());
    *slot = message.into();
}

fn clear_error() {
    let mut slot = LAST_ERROR.lock().unwrap_or_else(|e| e.into_inner());
    slot.clear();
}

fn last_error() -> String {
    LAST_ERROR
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .clone()
}

fn read_string(env: &mut JNIEnv, value: &JString) -> String {
    match env.get_string(value) {
        Ok(text) => text.into(),
        Err(_) => String::new(),
    }
}

fn fields_or_empty(raw: String) -> String {
    if raw.trim().is_empty() {
        "{}".to_string()
    } else {
        raw
    }
}

fn json_escape(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    for ch in text.chars() {
        match ch {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if (c as u32) < 0x20 => {
                out.push_str(&format!("\\u{:04x}", c as u32));
            }
            c => out.push(c),
        }
    }
    out
}

fn error_json(message: &str) -> String {
    format!("{{\"error\":\"{}\"}}", json_escape(message))
}

fn core_for(handle: jlong) -> Option<Arc<Core>> {
    let map = registry().lock().unwrap_or_else(|e| e.into_inner());
    map.get(&handle).cloned()
}

fn require_core(handle: jlong) -> Result<Arc<Core>, String> {
    core_for(handle).ok_or_else(|| format!("invalid handle: {handle}"))
}

fn optional_level(text: &str) -> Result<Option<Level>, String> {
    if text.trim().is_empty() {
        return Ok(None);
    }
    Level::parse(text).map(Some).ok_or_else(|| format!("invalid level: {text}"))
}

fn respond(env: &mut JNIEnv, err_as_json: bool, result: Result<Option<String>, String>) -> jstring {
    let payload = match result {
        Ok(None) => return std::ptr::null_mut(),
        Ok(Some(text)) => text,
        Err(message) => {
            set_error(&message);
            if err_as_json {
                error_json(&message)
            } else {
                message
            }
        }
    };
    match env.new_string(payload) {
        Ok(text) => text.into_raw(),
        Err(err) => {
            set_error(err.to_string());
            std::ptr::null_mut()
        }
    }
}

fn guarded_string<F>(env: &mut JNIEnv, err_as_json: bool, body: F) -> jstring
where
    F: FnOnce(&mut JNIEnv) -> Result<Option<String>, String>,
{
    let outcome = catch_unwind(AssertUnwindSafe(|| body(env)));
    match outcome {
        Ok(result) => respond(env, err_as_json, result),
        Err(_) => {
            let message = "panic in native code".to_string();
            set_error(&message);
            let payload = if err_as_json { error_json(&message) } else { message };
            match env.new_string(payload) {
                Ok(text) => text.into_raw(),
                Err(_) => std::ptr::null_mut(),
            }
        }
    }
}

fn guarded_long<F>(env: &mut JNIEnv, body: F) -> jlong
where
    F: FnOnce(&mut JNIEnv) -> Result<jlong, String>,
{
    match catch_unwind(AssertUnwindSafe(|| body(env))) {
        Ok(Ok(value)) => value,
        Ok(Err(message)) => {
            set_error(message);
            0
        }
        Err(_) => {
            set_error("panic in native code");
            0
        }
    }
}

fn guarded_void<F>(env: &mut JNIEnv, body: F)
where
    F: FnOnce(&mut JNIEnv) -> Result<(), String>,
{
    match catch_unwind(AssertUnwindSafe(|| body(env))) {
        Ok(Ok(())) => clear_error(),
        Ok(Err(message)) => set_error(message),
        Err(_) => set_error("panic in native code"),
    }
}

#[allow(clippy::too_many_arguments)]
fn open_core(
    dir: String,
    app_id: String,
    process: String,
    min_level: String,
    max_age_days: i64,
    queue_capacity: i64,
    max_total_bytes: i64,
    app_version: String,
    max_file_bytes: i64,
    max_files: i64,
) -> Result<jlong, String> {
    if dir.trim().is_empty() {
        return Err("dir is empty".to_string());
    }
    let level =
        Level::parse(&min_level).ok_or_else(|| format!("invalid min level: {min_level}"))?;
    let max_age_days = max_age_days.clamp(0, u32::MAX as i64) as u32;
    let queue_capacity = queue_capacity.clamp(0, 65_536) as usize;
    let max_total_bytes = max_total_bytes.max(0) as u64;
    let max_file_bytes = if max_file_bytes <= 0 {
        8 * 1024 * 1024
    } else {
        max_file_bytes as u64
    };
    let max_files = if max_files <= 0 { 8 } else { max_files as usize };

    let core = Core::open(Config {
        dir: PathBuf::from(dir),
        app_id: if app_id.trim().is_empty() {
            "app".to_string()
        } else {
            app_id
        },
        app_version: if app_version.trim().is_empty() {
            "unknown".to_string()
        } else {
            app_version
        },
        process_tag: if process.trim().is_empty() {
            "main".to_string()
        } else {
            process
        },
        min_diag_level: level,
        max_age_days,
        queue_capacity,
        max_total_bytes,
        max_file_bytes,
        max_files,
        ..Config::default()
    })
    .map_err(|e| format!("open failed: {e}"))?;

    let handle = NEXT_HANDLE.fetch_add(1, Ordering::Relaxed);
    if handle <= 0 {
        return Err("handle space exhausted".to_string());
    }
    registry()
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .insert(handle, Arc::new(core));
    clear_error();
    Ok(handle)
}

#[no_mangle]
pub extern "system" fn Java_com_elegantgeek_eglc_EgLog_nativeOpen(
    mut env: JNIEnv,
    _class: JClass,
    dir: JString,
    app_id: JString,
    process: JString,
    min_level: JString,
    max_age_days: jlong,
) -> jlong {
    guarded_long(&mut env, |env| {
        open_core(
            read_string(env, &dir),
            read_string(env, &app_id),
            read_string(env, &process),
            read_string(env, &min_level),
            max_age_days,
            0,
            0,
            "unknown".to_string(),
            8 * 1024 * 1024,
            8,
        )
    })
}

/// 0.10.0 open with the full `Config` surface. Same positional prefix as
/// `nativeOpen`, then queue capacity, total byte budget, app version, segment
/// size and segment count.
#[no_mangle]
pub extern "system" fn Java_com_elegantgeek_eglc_EgLog_nativeOpenV2(
    mut env: JNIEnv,
    _class: JClass,
    dir: JString,
    app_id: JString,
    process: JString,
    min_level: JString,
    max_age_days: jlong,
    queue_capacity: jlong,
    max_total_bytes: jlong,
    app_version: JString,
    max_file_bytes: jlong,
    max_files: jlong,
) -> jlong {
    guarded_long(&mut env, |env| {
        open_core(
            read_string(env, &dir),
            read_string(env, &app_id),
            read_string(env, &process),
            read_string(env, &min_level),
            max_age_days,
            queue_capacity,
            max_total_bytes,
            read_string(env, &app_version),
            max_file_bytes,
            max_files,
        )
    })
}

#[no_mangle]
pub extern "system" fn Java_com_elegantgeek_eglc_EgLog_nativeLastError(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    guarded_string(&mut env, false, |_env| Ok(Some(last_error())))
}

#[no_mangle]
pub extern "system" fn Java_com_elegantgeek_eglc_EgLog_nativeEvent(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    action: JString,
    phase: JString,
    message: JString,
    fields_json: JString,
) -> jstring {
    guarded_string(&mut env, false, |env| {
        let core = require_core(handle)?;
        let action = read_string(env, &action);
        if action.trim().is_empty() {
            return Err("action is empty".to_string());
        }
        let phase_text = read_string(env, &phase);
        let phase = Phase::parse(&phase_text)
            .ok_or_else(|| format!("invalid phase: {phase_text}"))?;
        let message = read_string(env, &message);
        let fields = fields_or_empty(read_string(env, &fields_json));
        core.event(&action, phase, &message, &fields)
            .map_err(|e| format!("event failed: {e}"))?;
        Ok(None)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_elegantgeek_eglc_EgLog_nativeDiag(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    level: JString,
    target: JString,
    message: JString,
    fields_json: JString,
) -> jstring {
    guarded_string(&mut env, false, |env| {
        let core = require_core(handle)?;
        let level_text = read_string(env, &level);
        let level = Level::parse(&level_text)
            .ok_or_else(|| format!("invalid level: {level_text}"))?;
        let mut target = read_string(env, &target);
        if target.trim().is_empty() {
            target = "app".to_string();
        }
        let message = read_string(env, &message);
        let fields = fields_or_empty(read_string(env, &fields_json));
        core.diag(level, &target, &message, &fields)
            .map_err(|e| format!("diag failed: {e}"))?;
        Ok(None)
    })
}

#[allow(clippy::too_many_arguments)]
fn build_query(
    env: &mut JNIEnv,
    kind: &JString,
    min_level: &JString,
    max_level: &JString,
    from_ns: jlong,
    to_ns: jlong,
    action_prefix: &JString,
    keyword: &JString,
    session: &JString,
    cursor: &JString,
    limit: jint,
    order: &JString,
) -> Result<Query, String> {
    let kind_text = read_string(env, kind);
    let kind = match kind_text.trim().to_ascii_lowercase().as_str() {
        "" | "all" | "both" => None,
        "event" | "events" => Some(Kind::Event),
        "diag" | "diagnostics" => Some(Kind::Diag),
        other => return Err(format!("invalid kind: {other}")),
    };
    let min_level = optional_level(&read_string(env, min_level))?;
    let max_level = optional_level(&read_string(env, max_level))?;
    let from_ns = if from_ns <= 0 { 0 } else { from_ns as u64 };
    let to_ns = if to_ns <= 0 { 0 } else { to_ns as u64 };
    let action_prefix = read_string(env, action_prefix);
    let keyword = read_string(env, keyword);
    let session_text = read_string(env, session);
    let session = if session_text.trim().is_empty() {
        None
    } else {
        Some(session_text)
    };
    let cursor_text = read_string(env, cursor);
    let cursor = if cursor_text.trim().is_empty() {
        None
    } else {
        Some(cursor_text)
    };
    let limit = if limit <= 0 { 200usize } else { limit as usize };
    let order_text = read_string(env, order);
    let order = match order_text.trim().to_ascii_lowercase().as_str() {
        "" | "oldest" | "oldest_first" | "asc" => Order::OldestFirst,
        "newest" | "newest_first" | "desc" => Order::NewestFirst,
        other => return Err(format!("invalid order: {other}")),
    };
    Ok(Query {
        kind,
        min_level,
        max_level,
        from_ns,
        to_ns,
        action_prefix,
        keyword,
        session,
        cursor,
        limit,
        order,
    })
}

#[no_mangle]
pub extern "system" fn Java_com_elegantgeek_eglc_EgLog_nativeQuery(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    kind: JString,
    min_level: JString,
    max_level: JString,
    from_ns: jlong,
    to_ns: jlong,
    action_prefix: JString,
    keyword: JString,
    cursor: JString,
    limit: jint,
    order: JString,
) -> jstring {
    guarded_string(&mut env, true, |env| {
        let core = require_core(handle)?;
        let query = build_query(
            env,
            &kind,
            &min_level,
            &max_level,
            from_ns,
            to_ns,
            &action_prefix,
            &keyword,
            &JString::default(),
            &cursor,
            limit,
            &order,
        )?;
        let page = core
            .query(&query)
            .map_err(|e| format!("query failed: {e}"))?;
        Ok(Some(page.to_json()))
    })
}

/// Session-scoped page query: the exact-session filter that `nativeQuery`
/// (0.9.1 signature) does not carry.
#[no_mangle]
pub extern "system" fn Java_com_elegantgeek_eglc_EgLog_nativeQuerySession(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    session: JString,
    limit: jint,
    order: JString,
) -> jstring {
    guarded_string(&mut env, true, |env| {
        let core = require_core(handle)?;
        let session_text = read_string(env, &session);
        if session_text.trim().is_empty() {
            return Err("session id is empty".to_string());
        }
        let limit = if limit <= 0 { 200usize } else { limit as usize };
        let order_text = read_string(env, &order);
        let order = match order_text.trim().to_ascii_lowercase().as_str() {
            "" | "oldest" | "oldest_first" | "asc" => Order::OldestFirst,
            "newest" | "newest_first" | "desc" => Order::NewestFirst,
            other => return Err(format!("invalid order: {other}")),
        };
        let page = core
            .query(&Query {
                session: Some(session_text),
                limit,
                order,
                ..Query::default()
            })
            .map_err(|e| format!("query failed: {e}"))?;
        Ok(Some(page.to_json()))
    })
}

#[no_mangle]
pub extern "system" fn Java_com_elegantgeek_eglc_EgLog_nativeExport(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    host_name: JString,
) -> jstring {
    guarded_string(&mut env, true, |env| {
        let core = require_core(handle)?;
        let host = read_string(env, &host_name);
        let host = if host.trim().is_empty() {
            "Host".to_string()
        } else {
            host
        };
        let _serial = EXPORT_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        let (path, count) = core
            .export_default(&Query::default(), &host)
            .map_err(|e| format!("export failed: {e}"))?;
        let path = json_escape(&path.to_string_lossy());
        Ok(Some(format!("{{\"path\":\"{path}\",\"count\":{count}}}")))
    })
}

#[no_mangle]
pub extern "system" fn Java_com_elegantgeek_eglc_EgLog_nativeStats(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jstring {
    guarded_string(&mut env, true, |_env| {
        let core = require_core(handle)?;
        let stats = core.stats().map_err(|e| format!("stats failed: {e}"))?;
        Ok(Some(format!(
            "{{\"records\":{},\"bytes\":{},\"segments\":{},\"dropped\":{},\"oldest_ns\":{},\"newest_ns\":{}}}",
            stats.records, stats.bytes, stats.segments, stats.dropped, stats.oldest_ns, stats.newest_ns
        )))
    })
}

/// 0.10.0 health counters: queue depth, dropped records, failed writes and the
/// last stable failure label. In sync mode `queued` stays 0.
#[no_mangle]
pub extern "system" fn Java_com_elegantgeek_eglc_EgLog_nativeHealth(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jstring {
    guarded_string(&mut env, true, |_env| {
        let core = require_core(handle)?;
        let health = core.health();
        Ok(Some(format!(
            "{{\"queued\":{},\"dropped\":{},\"failed_writes\":{},\"last_failure\":\"{}\",\"last_failure_ns\":{}}}",
            health.queued,
            health.dropped,
            health.failed_writes,
            json_escape(health.last_failure),
            health.last_failure_ns
        )))
    })
}

/// 0.10.0 environment report (plain text). Contains no record contents and no
/// caller field values; safe to attach to a support ticket.
#[no_mangle]
pub extern "system" fn Java_com_elegantgeek_eglc_EgLog_nativeEnvironment(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jstring {
    guarded_string(&mut env, false, |_env| {
        let core = require_core(handle)?;
        let report = core
            .environment()
            .map_err(|e| format!("environment failed: {e}"))?;
        Ok(Some(report))
    })
}

/// 0.10.0 support bundle: `logs.jsonl` + `environment.txt` + `scope.txt` in one
/// directory. `out_dir` empty means `<log dir>/support`.
#[no_mangle]
pub extern "system" fn Java_com_elegantgeek_eglc_EgLog_nativeExportBundle(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    host_name: JString,
    out_dir: JString,
    kind: JString,
    min_level: JString,
    max_level: JString,
    from_ns: jlong,
    to_ns: jlong,
    action_prefix: JString,
    keyword: JString,
    session: JString,
    order: JString,
) -> jstring {
    guarded_string(&mut env, true, |env| {
        let core = require_core(handle)?;
        let host = read_string(env, &host_name);
        let host = if host.trim().is_empty() {
            "Host".to_string()
        } else {
            host
        };
        let out_dir_text = read_string(env, &out_dir);
        let out_dir = if out_dir_text.trim().is_empty() {
            core.dir().join("support")
        } else {
            PathBuf::from(out_dir_text)
        };
        let query = build_query(
            env,
            &kind,
            &min_level,
            &max_level,
            from_ns,
            to_ns,
            &action_prefix,
            &keyword,
            &session,
            &JString::default(),
            0,
            &order,
        )?;
        let bundle = {
            let _serial = EXPORT_LOCK.lock().unwrap_or_else(|e| e.into_inner());
            core.export_bundle(&query, &out_dir, &host)
                .map_err(|e| format!("export bundle failed: {e}"))?
        };
        Ok(Some(format!(
            "{{\"dir\":\"{}\",\"logs\":\"{}\",\"environment\":\"{}\",\"scope\":\"{}\",\"records\":{}}}",
            json_escape(&bundle.dir.to_string_lossy()),
            json_escape(&bundle.log_path.to_string_lossy()),
            json_escape(&bundle.environment_path.to_string_lossy()),
            json_escape(&bundle.scope_path.to_string_lossy()),
            bundle.records
        )))
    })
}

/// Starts a thread-local EGLC session. The returned id must be ended on the
/// same native thread; a different thread gets an explicit error.
#[no_mangle]
pub extern "system" fn Java_com_elegantgeek_eglc_EgLog_nativeStartSession(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    label: JString,
) -> jstring {
    guarded_string(&mut env, true, |env| {
        let core = require_core(handle)?;
        let mut label = read_string(env, &label);
        if label.trim().is_empty() {
            label = "session".to_string();
        }
        let session = core.start_session(&label);
        let id = session.id().to_string();
        SESSIONS.with(|sessions| {
            sessions
                .borrow_mut()
                .entry(handle)
                .or_default()
                .push(session);
        });
        Ok(Some(format!(
            "{{\"session\":\"{}\",\"label\":\"{}\"}}",
            json_escape(&id),
            json_escape(&label)
        )))
    })
}

/// Ends the most recent session started on this thread for this handle.
#[no_mangle]
pub extern "system" fn Java_com_elegantgeek_eglc_EgLog_nativeEndSession(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jstring {
    guarded_string(&mut env, true, |_env| {
        let core = require_core(handle)?;
        let session = SESSIONS.with(|sessions| {
            sessions
                .borrow_mut()
                .get_mut(&handle)
                .and_then(|stack| stack.pop())
        });
        let session = session.ok_or_else(|| {
            "no active session on this thread; start and end must run on the same thread"
                .to_string()
        })?;
        let id = session.id().to_string();
        session
            .finish()
            .map_err(|e| format!("session finish failed: {e}"))?;
        let _ = core;
        Ok(Some(format!(
            "{{\"session\":\"{}\",\"ended\":true}}",
            json_escape(&id)
        )))
    })
}

/// Forces buffered records out to disk. A host that writes a Fatal record
/// before letting the process die must call this; `Core::diag(Fatal)` uses the
/// normal writer, the crash sink is only wired to the panic hook.
#[no_mangle]
pub extern "system" fn Java_com_elegantgeek_eglc_EgLog_nativeFlush(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jstring {
    guarded_string(&mut env, false, |_env| {
        let core = require_core(handle)?;
        core.flush().map_err(|e| format!("flush failed: {e}"))?;
        Ok(None)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_elegantgeek_eglc_EgLog_nativeClear(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    before_ns: jlong,
) -> jlong {
    guarded_long(&mut env, |_env| {
        let core = require_core(handle)?;
        let before_ns = if before_ns <= 0 { 0 } else { before_ns as u64 };
        let removed = core
            .clear(before_ns)
            .map_err(|e| format!("clear failed: {e}"))?;
        Ok(removed as jlong)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_elegantgeek_eglc_EgLog_nativeClose(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    guarded_void(&mut env, |_env| {
        // Drop sessions started on this thread for this handle; their guards
        // write a final `session.end` before the core itself is released.
        SESSIONS.with(|sessions| {
            sessions.borrow_mut().remove(&handle);
        });
        let mut map = registry().lock().unwrap_or_else(|e| e.into_inner());
        if map.remove(&handle).is_some() {
            Ok(())
        } else {
            Err(format!("invalid handle: {handle}"))
        }
    });
}

#[no_mangle]
pub extern "system" fn Java_com_elegantgeek_eglc_EgLog_nativeVersion(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    guarded_string(&mut env, false, |_env| Ok(Some(EGLC_VERSION.to_string())))
}

/// Debug-only MCP bridge. The feature gate keeps this symbol out of release
/// builds entirely; there is deliberately no stub when `mcp` is off.
#[cfg(feature = "mcp")]
#[no_mangle]
pub extern "system" fn Java_com_appreplacer_app_McpBridge_nativeMcpHandle(
    mut env: JNIEnv,
    _class: JClass,
    dir: JString,
    request: JString,
) -> jstring {
    let payload = catch_unwind(AssertUnwindSafe(|| {
        let dir = read_string(&mut env, &dir);
        let request = read_string(&mut env, &request);
        let opts = eglc::mcp::Options::new(PathBuf::from(dir));
        eglc::mcp::handle(&opts, &request).unwrap_or_default()
    }))
    .unwrap_or_default();
    match env.new_string(payload) {
        Ok(text) => text.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}
