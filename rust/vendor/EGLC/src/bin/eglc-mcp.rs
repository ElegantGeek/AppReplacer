//! `eglc-mcp`: MCP stdio server over an EGLC log directory.
//!
//! This binary is read-only. It points at the directory a host app writes and
//! lets an MCP client (Claude, Cursor, VS Code, ...) read the newest records.
//! `connect` prints ready-to-use client artifacts with absolute paths.

use std::path::{Path, PathBuf};
use std::process::ExitCode;

const USAGE: &str = "\
eglc-mcp - MCP stdio server for an EGLC log directory

USAGE:
    eglc-mcp --dir <log-dir>
    eglc-mcp connect --dir <log-dir> [--client all|claude|cursor|vscode|json]

OPTIONS:
    --dir <path>     Host app's EGLC directory. Defaults to $EGLC_LOG_DIR.
    --client <name>  connect output: all (default), claude, cursor, vscode, json.
    --version        Print the version.
    -h, --help       Print this help.

Connect:
    Prints a Claude Code command, a Cursor deeplink, a VS Code link and a JSON
    block, all with absolute paths. Open a link on the machine that runs
    eglc-mcp; the JSON works with any client that reads mcpServers.
";

fn main() -> ExitCode {
    let mut dir = std::env::var("EGLC_LOG_DIR").ok();
    let mut client = "all".to_string();
    let mut connect = false;
    let mut args = std::env::args().skip(1);
    while let Some(arg) = args.next() {
        match arg.as_str() {
            "connect" => connect = true,
            "--dir" => match args.next() {
                Some(value) => dir = Some(value),
                None => return usage("--dir needs a value"),
            },
            "--client" => match args.next() {
                Some(value) => client = value,
                None => return usage("--client needs a value"),
            },
            "--version" => {
                println!("eglc-mcp {}", env!("CARGO_PKG_VERSION"));
                return ExitCode::SUCCESS;
            }
            "--help" | "-h" => {
                print!("{USAGE}");
                return ExitCode::SUCCESS;
            }
            other => return usage(&format!("unknown argument: {other}")),
        }
    }
    let Some(dir) = dir else {
        return usage("--dir is required");
    };
    if connect {
        return print_connect(&dir, &client);
    }
    match eglc::mcp::serve_stdio(eglc::mcp::Options::new(dir)) {
        Ok(()) => ExitCode::SUCCESS,
        Err(error) => {
            eprintln!("eglc-mcp: {error}");
            ExitCode::FAILURE
        }
    }
}

fn print_connect(dir: &str, client: &str) -> ExitCode {
    let exe = std::env::current_exe().unwrap_or_else(|_| PathBuf::from("eglc-mcp"));
    let links = eglc::mcp::connect(&exe, Path::new(dir));
    let text = match client {
        "all" => links.render(),
        "json" => format!("{}\n", links.json),
        "claude" => format!("{}\n", links.claude),
        "cursor" => format!("{}\n", links.cursor),
        "vscode" => format!("{}\n", links.vscode),
        other => return usage(&format!("unknown client: {other}")),
    };
    print!("{text}");
    ExitCode::SUCCESS
}

fn usage(message: &str) -> ExitCode {
    eprintln!("eglc-mcp: {message}\n\n{USAGE}");
    ExitCode::from(2)
}
