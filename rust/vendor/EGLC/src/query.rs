//! Query filter and page encoding. The page is returned as JSON so every
//! platform binding can decode it with its own native JSON parser.

use std::path::Path;

use crate::format::format_iso;
use crate::index;
use crate::reader::{format_cursor, list_segments, read_block, visit, Stats};
use crate::record::{Kind, Level, Record};

#[derive(Clone, Copy, Debug, PartialEq, Eq, Default)]
pub enum Order {
    /// Oldest first; cursor is a byte offset. Best for export and chronological views.
    #[default]
    OldestFirst,
    /// Newest first; cursor is `rev:<ts_ns>:<seq>`. Best for a log viewer's first screen.
    NewestFirst,
}

#[derive(Clone, Debug)]
pub struct Query {
    /// `None` = both streams.
    pub kind: Option<Kind>,
    pub min_level: Option<Level>,
    pub max_level: Option<Level>,
    /// 0 = unbounded.
    pub from_ns: u64,
    /// 0 = unbounded.
    pub to_ns: u64,
    /// Case-sensitive prefix match on the action name (`screen.` catches the whole screen lifecycle).
    pub action_prefix: String,
    /// Case-insensitive substring over action, message, fields and file.
    pub keyword: String,
    /// Exact session correlation id. `None` = all sessions.
    pub session: Option<String>,
    pub cursor: Option<String>,
    pub limit: usize,
    /// Page direction. Default oldest-first.
    pub order: Order,
}

impl Default for Query {
    fn default() -> Self {
        Query {
            kind: None,
            min_level: None,
            max_level: None,
            from_ns: 0,
            to_ns: 0,
            action_prefix: String::new(),
            keyword: String::new(),
            session: None,
            cursor: None,
            limit: 200,
            order: Order::OldestFirst,
        }
    }
}

pub struct Page {
    pub items: Vec<Record>,
    pub next_cursor: Option<String>,
    pub has_more: bool,
}

impl Page {
    pub fn to_json(&self) -> String {
        let mut s = String::with_capacity(64 + self.items.len() * 160);
        s.push_str("{\"items\":[");
        for (i, r) in self.items.iter().enumerate() {
            if i > 0 {
                s.push(',');
            }
            record_json(&mut s, r);
        }
        s.push_str("],\"has_more\":");
        s.push_str(if self.has_more { "true" } else { "false" });
        s.push_str(",\"next_cursor\":");
        match &self.next_cursor {
            Some(c) => {
                s.push('"');
                crate::json::escape_into(&mut s, c);
                s.push('"');
            }
            None => s.push_str("null"),
        }
        s.push_str(",\"count\":");
        s.push_str(&self.items.len().to_string());
        s.push('}');
        s
    }
}

pub(crate) fn record_json(s: &mut String, r: &Record) {
    s.push_str("{\"seq\":");
    s.push_str(&r.seq.to_string());
    s.push_str(",\"ts_ns\":");
    s.push_str(&r.ts_ns.to_string());
    s.push_str(",\"ts\":\"");
    s.push_str(&format_iso(r.ts_ns));
    s.push_str("\",\"kind\":\"");
    s.push_str(r.kind.as_str());
    s.push_str("\",\"level\":\"");
    s.push_str(r.level.as_str());
    s.push_str("\",\"phase\":\"");
    s.push_str(r.phase.as_str());
    s.push_str("\",\"action\":\"");
    crate::json::escape_into(s, &r.action);
    s.push_str("\",\"message\":\"");
    crate::json::escape_into(s, &r.message);
    s.push_str("\",\"fields\":");
    if crate::json::looks_like_object(&r.fields) {
        s.push_str(&r.fields);
    } else {
        s.push_str("{\"_raw\":\"");
        crate::json::escape_into(s, &r.fields);
        s.push_str("\"}");
    }
    s.push_str(",\"session\":\"");
    crate::json::escape_into(s, &r.session);
    s.push_str("\",\"file\":\"");
    crate::json::escape_into(s, &r.file);
    s.push_str("\",\"line\":");
    s.push_str(&r.line.to_string());
    s.push_str(",\"thread\":");
    s.push_str(&r.thread_id.to_string());
    s.push_str(",\"duration_ns\":");
    s.push_str(&r.duration_ns.to_string());
    s.push('}');
}

fn contains_ci(hay: &str, needle: &str) -> bool {
    let h = hay.as_bytes();
    let n = needle.as_bytes();
    if n.is_empty() {
        return true;
    }
    if n.len() > h.len() {
        return false;
    }
    'outer: for i in 0..=(h.len() - n.len()) {
        for j in 0..n.len() {
            if h[i + j].to_ascii_lowercase() != n[j] {
                continue 'outer;
            }
        }
        return true;
    }
    false
}

pub(crate) struct Matcher<'a> {
    q: &'a Query,
    needle: String,
}

impl<'a> Matcher<'a> {
    pub(crate) fn new(q: &'a Query) -> Self {
        Matcher {
            q,
            needle: q.keyword.to_ascii_lowercase(),
        }
    }

    pub(crate) fn matches(&self, r: &Record) -> bool {
        if let Some(k) = self.q.kind {
            if r.kind != k {
                return false;
            }
        }
        if let Some(min) = self.q.min_level {
            if r.level < min {
                return false;
            }
        }
        if let Some(max) = self.q.max_level {
            if r.level > max {
                return false;
            }
        }
        if self.q.from_ns > 0 && r.ts_ns < self.q.from_ns {
            return false;
        }
        if self.q.to_ns > 0 && r.ts_ns > self.q.to_ns {
            return false;
        }
        if !self.q.action_prefix.is_empty() && !r.action.starts_with(&self.q.action_prefix) {
            return false;
        }
        if let Some(ref session) = self.q.session {
            if &r.session != session {
                return false;
            }
        }
        if self.needle.is_empty() {
            return true;
        }
        contains_ci(&r.action, &self.needle)
            || contains_ci(&r.message, &self.needle)
            || contains_ci(&r.fields, &self.needle)
            || contains_ci(&r.file, &self.needle)
    }
}

pub fn query(dir: &Path, q: &Query) -> std::io::Result<Page> {
    match q.order {
        Order::OldestFirst => query_oldest(dir, q),
        Order::NewestFirst => query_newest(dir, q),
    }
}

fn query_oldest(dir: &Path, q: &Query) -> std::io::Result<Page> {
    let limit = q.limit.clamp(1, 5000);
    let matcher = Matcher::new(q);
    let mut items: Vec<Record> = Vec::with_capacity(limit);
    let mut last_cursor: Option<String> = None;
    let mut has_more = false;

    visit(dir, q.cursor.as_deref(), |rec, segment, next_off| {
        if !matcher.matches(rec) {
            return true;
        }
        if items.len() < limit {
            items.push(rec.clone());
            last_cursor = Some(format_cursor(segment, next_off));
            true
        } else {
            has_more = true;
            false
        }
    })?;

    Ok(Page {
        items,
        next_cursor: last_cursor,
        has_more,
    })
}

fn parse_rev_cursor(c: &str) -> Option<(u64, u64)> {
    let rest = c.strip_prefix("rev:")?;
    let (ts, seq) = rest.split_once(':')?;
    Some((ts.parse().ok()?, seq.parse().ok()?))
}

/// Newest-first with the sparse index: walk blocks from the newest segment
/// backwards, and only decode the block(s) needed to fill one page. A missing
/// or corrupt index degrades to one block per segment, which is still correct.
fn query_newest(dir: &Path, q: &Query) -> std::io::Result<Page> {
    let limit = q.limit.clamp(1, 5000);
    let matcher = Matcher::new(q);
    let bound = q.cursor.as_deref().and_then(parse_rev_cursor);
    let mut items: Vec<Record> = Vec::with_capacity(limit + 1);

    'segments: for seg in list_segments(dir)?.iter().rev() {
        let len = match std::fs::metadata(&seg.path) {
            Ok(m) if m.len() > 0 => m.len(),
            _ => continue,
        };
        let blocks = index::blocks(&seg.path, len);
        let before_segment = items.len();

        for (start, end) in blocks.iter().rev() {
            let mut chunk = Vec::new();
            if read_block(seg, *start, *end, |rec| {
                if matcher.matches(rec) && older_than(rec, bound) {
                    chunk.push(rec.clone());
                }
                true
            })
            .is_err()
            {
                // A damaged index can point into the middle of a frame. Drop this
                // segment's partial result and rescan it linearly.
                items.truncate(before_segment);
                for rec in scan_segment(seg, len, &matcher, bound)?.into_iter().rev() {
                    items.push(rec);
                    if items.len() > limit {
                        break 'segments;
                    }
                }
                continue 'segments;
            }
            // read_block walks forward; the page needs newest first.
            for rec in chunk.into_iter().rev() {
                items.push(rec);
                if items.len() > limit {
                    break 'segments;
                }
            }
        }
    }

    let has_more = items.len() > limit;
    items.truncate(limit);
    let next_cursor = if has_more {
        items.last().map(|r| format!("rev:{}:{}", r.ts_ns, r.seq))
    } else {
        None
    };
    Ok(Page {
        items,
        next_cursor,
        has_more,
    })
}

fn older_than(rec: &Record, bound: Option<(u64, u64)>) -> bool {
    match bound {
        None => true,
        Some((bts, bseq)) => rec.ts_ns < bts || (rec.ts_ns == bts && rec.seq < bseq),
    }
}

fn scan_segment(
    seg: &crate::reader::SegmentInfo,
    len: u64,
    matcher: &Matcher,
    bound: Option<(u64, u64)>,
) -> std::io::Result<Vec<Record>> {
    let mut chunk = Vec::new();
    read_block(seg, 0, len, |rec| {
        if matcher.matches(rec) && older_than(rec, bound) {
            chunk.push(rec.clone());
        }
        true
    })?;
    Ok(chunk)
}

pub fn stats(dir: &Path, dropped: u64) -> std::io::Result<Stats> {
    crate::reader::collect_stats(dir, dropped)
}
