//! The automatic audio cleanup's background pass and its Settings commands.
//! The rule, the setting and the batching are in `crate::audio_retention`;
//! the selection is the API's `select_expired_audio`, and each step deletes
//! through the storage cleanup's own audio-only path.
use super::*;
use crate::audio_retention::{self as rule, LastRun, Outcome, Retention, Stop};

/// The first pass waits until launch and the first dictation are done with
/// the disk; later passes run every few hours.
const FIRST: Duration = Duration::from_secs(180);
const EVERY: Duration = Duration::from_secs(6 * 3_600);
/// After a pass stopped for a dictation or a failure.
const RETRY: Duration = Duration::from_secs(600);
/// Between steps, so other work on the stores gets its turn.
const BREATHE: Duration = Duration::from_millis(50);

/// Serializes Settings and the pass writing the one settings file.
#[derive(Default)]
pub struct Control {
    file: Mutex<()>,
}

pub(super) fn start(app: &tauri::AppHandle) {
    let app = app.clone();
    tauri::async_runtime::spawn(async move {
        let mut wait = FIRST;
        loop {
            tokio::time::sleep(wait).await;
            if app.state::<Shell>().quitting.load(Ordering::Acquire) {
                break;
            }
            wait = pass(&app).await;
        }
    });
}

/// Nothing a dictation, a manual cleanup or an import holds, and cleanup still on.
fn ready(state: &Shell) -> std::result::Result<(), Stop> {
    if state.quitting.load(Ordering::Acquire)
        || storage_controls::idle(state).is_err()
        || state.maintenance.try_lock().is_err()
    {
        return Err(Stop::Busy);
    }
    // Turned off in Settings while the pass runs: stop at once.
    match rule::load(&state.root) {
        Ok(retention) if retention.enabled => Ok(()),
        _ => Err(Stop::Busy),
    }
}

/// One pass; returns how long to wait before the next.
async fn pass(app: &tauri::AppHandle) -> Duration {
    let state = app.state::<Shell>();
    let Ok(retention) = rule::load(&state.root) else {
        return EVERY;
    };
    let started = storage::now();
    let Some(before_ms) = rule::plan(&retention, started, rule::start_of_today_ms()) else {
        return EVERY;
    };
    if ready(&state).is_err() {
        return RETRY;
    }
    let Ok(pipeline) = metrix_writer_api::jobs::runtime().await else {
        return RETRY;
    };
    let due = match pipeline.select_expired_audio(before_ms).await {
        Ok(expired) => expired.audio,
        Err(e) => {
            record(
                app,
                LastRun {
                    at_ms: storage::now(),
                    before_ms,
                    recordings: 0,
                    bytes: 0,
                    remaining: 0,
                    outcome: Outcome::Failed,
                    message: Some(e.message),
                },
            );
            return RETRY;
        }
    };
    let done = rule::delete_in_batches(
        &due,
        || ready(&state),
        |ids: Vec<uuid::Uuid>| {
            let (pipeline, capture) = (pipeline.clone(), state.capture.clone());
            async move {
                pipeline
                    .clear_selected_storage(&ids, false)
                    .await
                    .map_err(|e| Stop::Failed(e.message))?;
                // The native capture journals of the same dictations.
                tauri::async_runtime::spawn_blocking(move || -> Result<()> {
                    for id in ids {
                        if capture.get(id)?.is_some() {
                            capture.delete(id)?;
                        }
                    }
                    Ok(())
                })
                .await
                .map_err(|_| Stop::Failed("Native audio cleanup stopped.".into()))?
                .map_err(Stop::Failed)?;
                tokio::time::sleep(BREATHE).await;
                Ok(())
            }
        },
    )
    .await;
    let outcome = done.outcome;
    record(
        app,
        LastRun {
            at_ms: storage::now(),
            before_ms,
            recordings: done.recordings,
            bytes: done.bytes,
            remaining: done.remaining,
            outcome,
            message: done.message,
        },
    );
    startup_log::mark(
        &state.root,
        &format!(
            "audio cleanup {outcome:?}: {} removed, {} remaining, {} ms",
            done.recordings,
            done.remaining,
            storage::now().saturating_sub(started)
        ),
    );
    if outcome == Outcome::Complete {
        EVERY
    } else {
        RETRY
    }
}

/// Keeps the last run with the user's current choice, which may have changed
/// while the pass ran, and tells an open Settings page.
fn record(app: &tauri::AppHandle, last_run: LastRun) {
    let state = app.state::<Shell>();
    let _file = state.audio_retention.file.lock().unwrap();
    let Ok(mut retention) = rule::load(&state.root) else {
        return;
    };
    retention.last_run = Some(last_run);
    if rule::save(&state.root, &retention).is_ok() {
        let _ = app.emit_to("main", "writer-audio-retention", view(Ok(retention)));
    }
}

fn view(retention: std::result::Result<Retention, String>) -> Value {
    let (retention, error) = match retention {
        Ok(retention) => (Some(retention), None),
        Err(error) => (None, Some(error)),
    };
    json!({
        "retention": retention,
        "error": error,
        "default_days": rule::DEFAULT_DAYS,
        "max_days": rule::MAX_DAYS,
    })
}

#[tauri::command]
pub fn audio_retention_get(window: WebviewWindow, state: tauri::State<'_, Shell>) -> Result<Value> {
    main_only(&window)?;
    Ok(view(rule::load(&state.root)))
}

/// Saves the switch and the age. It applies from the next pass; nothing is
/// deleted at the moment of the change.
#[tauri::command]
pub fn audio_retention_set(
    window: WebviewWindow,
    state: tauri::State<'_, Shell>,
    enabled: bool,
    days: u32,
) -> Result<Value> {
    main_only(&window)?;
    let _file = state.audio_retention.file.lock().unwrap();
    let last_run = rule::load(&state.root).ok().and_then(|r| r.last_run);
    let retention = Retention {
        enabled,
        days,
        last_run,
    };
    rule::save(&state.root, &retention)?;
    Ok(view(Ok(retention)))
}
