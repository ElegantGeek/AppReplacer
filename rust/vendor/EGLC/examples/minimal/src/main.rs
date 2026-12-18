//! EGLC 最小宿主：打开组件、写一条审计事件、按宿主名导出。
//! 逻辑全部在组件 `src/`，这里只做转调。

use eglc::{Config, Core, Phase, Query};

fn main() -> std::io::Result<()> {
    let core = Core::open(Config {
        dir: "logs".into(),
        app_id: "my_app".into(),
        ..Config::default()
    })?;

    core.event(
        "app.start",
        Phase::Start,
        "cold start",
        r#"{"version":"0.11.0"}"#,
    )?;
    core.flush()?;

    let (path, count) = core.export_default(&Query::default(), "MyApp")?;
    println!("{count} records -> {}", path.display());
    Ok(())
}
