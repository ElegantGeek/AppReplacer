//! JSON Lines exporter: one UTF-8 JSON object per line.
//! JSONL is the only external format; every binding writes the same bytes.

use std::fs::File;
use std::io::{self, BufWriter, Write};
use std::path::Path;

use crate::query::{record_json, Matcher, Query};
use crate::reader::visit;

/// Streams matches into `out_path` as JSONL. Returns the number of records.
/// The file is created/truncated; parent directories must already exist.
pub fn export(dir: &Path, q: &Query, out_path: &Path) -> io::Result<u64> {
    let file = File::create(out_path)?;
    let mut w = BufWriter::with_capacity(64 * 1024, file);
    let matcher = Matcher::new(q);
    let mut count: u64 = 0;
    let mut write_err: Option<io::Error> = None;

    visit(dir, None, |rec, _, _| {
        if !matcher.matches(rec) {
            return true;
        }
        let mut line = String::with_capacity(200);
        record_json(&mut line, rec);
        if let Err(e) = writeln!(w, "{}", line) {
            write_err = Some(e);
            return false;
        }
        count += 1;
        true
    })?;

    if let Some(e) = write_err {
        return Err(e);
    }
    w.flush()?;
    Ok(count)
}
