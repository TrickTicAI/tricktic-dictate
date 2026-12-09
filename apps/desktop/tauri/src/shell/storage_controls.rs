//! Fixed local storage choices. Confirmation holds an opaque snapshot, never
//! paths supplied by the WebView. A later recording is outside that snapshot.
use super::*;
use serde::Serialize;
use uuid::Uuid;

#[derive(Serialize, Clone)]
pub struct Preview {
    id: Uuid,
    recordings: usize,
    jobs: usize,
    history: bool,
    before_ms: Option<u64>,
    #[serde(skip)]
    ids: Vec<Uuid>,
}
pub(super) fn idle(state: &Shell) -> Result<()> {
    if state.capture.status()?.active
        || state.pending.lock().unwrap().is_some()
        || state.history_reload.load(Ordering::Acquire)
        || state.snapshot.lock().unwrap().as_ref().is_some_and(|s| {
            matches!(
                s["state"].as_str(),
                Some("requesting" | "capturing" | "saving" | "queued" | "transcribing")
            )
        })
    {
        return Err("Finish recording and transcription before clearing storage.".into());
    }
    Ok(())
}
#[tauri::command]
pub async fn storage_status(
    window: WebviewWindow,
    state: tauri::State<'_, Shell>,
) -> Result<Value> {
    main_only(&window)?;
    let pipeline = metrix_writer_api::jobs::runtime()
        .await
        .map_err(|e| e.message)?;
    let usage = pipeline
        .storage_usage(state.root.join("Models"), state.root.join("State"))
        .await
        .map_err(|e| e.message)?;
    serde_json::to_value(usage).map_err(|_| "Storage usage unavailable.".into())
}
/// Saved dictation data against its limit from the last measurement. Cheap:
/// never walks, so Home can ask after every dictation. Null until measured.
#[tauri::command]
pub async fn storage_budget(window: WebviewWindow) -> Result<Value> {
    main_only(&window)?;
    let pipeline = metrix_writer_api::jobs::runtime()
        .await
        .map_err(|e| e.message)?;
    serde_json::to_value(pipeline.storage_budget()).map_err(|_| "Storage usage unavailable.".into())
}
/// The storage limit for Settings: in force, default, whether the
/// environment fixes it, and free space on the data drive.
#[tauri::command]
pub async fn storage_limit(window: WebviewWindow) -> Result<Value> {
    main_only(&window)?;
    let pipeline = metrix_writer_api::jobs::runtime()
        .await
        .map_err(|e| e.message)?;
    serde_json::to_value(pipeline.storage_limit()).map_err(|_| "Storage limit unavailable.".into())
}
/// Saves a new limit in whole GB; it applies to the next save at once.
#[tauri::command]
pub async fn storage_limit_set(window: WebviewWindow, gigabytes: u64) -> Result<Value> {
    main_only(&window)?;
    let pipeline = metrix_writer_api::jobs::runtime()
        .await
        .map_err(|e| e.message)?;
    let limit = pipeline
        .set_storage_limit(gigabytes)
        .await
        .map_err(|e| e.message)?;
    serde_json::to_value(limit).map_err(|_| "Storage limit unavailable.".into())
}
/// The storage review in progress: its id and the signal that cancels it.
pub struct Review(Uuid, tokio::sync::oneshot::Sender<()>);

/// Reviews what a deletion would remove. It takes no maintenance lock and holds
/// nothing a dictation waits on, so recording, import and transcription carry
/// on while it reads a long history. The snapshot is what existed when the
/// review began; storage_clear acts only on these ids and checks idle again.
#[tauri::command]
pub async fn storage_preview(
    window: WebviewWindow,
    state: tauri::State<'_, Shell>,
    before_ms: Option<u64>,
    history: bool,
) -> Result<Preview> {
    main_only(&window)?;
    let started_at = storage::now();
    if before_ms.is_some_and(|date| date == 0 || date > started_at) {
        return Err("Choose a date through yesterday.".into());
    }
    if history && before_ms.is_none() {
        return Err("Use Delete all audio and transcripts for all history.".into());
    }
    idle(&state)?;
    // A recording started from here on is newer than the snapshot boundary.
    let cutoff = before_ms.unwrap_or(started_at).min(started_at);
    let id = Uuid::new_v4();
    let (cancel, canceled) = tokio::sync::oneshot::channel();
    // A new review replaces one still running, so an abandoned review (a
    // closed panel, a reloaded page) never holds the next one up.
    *state.storage_preview.lock().unwrap() = None;
    if let Some(Review(_, previous)) = state
        .storage_review
        .lock()
        .unwrap()
        .replace(Review(id, cancel))
    {
        let _ = previous.send(());
    }
    let finish = |state: &Shell| {
        let mut review = state.storage_review.lock().unwrap();
        if review.as_ref().is_some_and(|r| r.0 == id) {
            *review = None;
        }
    };
    let selection = async {
        let pipeline = metrix_writer_api::jobs::runtime()
            .await
            .map_err(|e| e.message)?;
        let capture = state.capture.clone();
        let native = async move {
            let listed = tauri::async_runtime::spawn_blocking(move || capture.list())
                .await
                .map_err(|_| "Saved recordings unavailable.".to_owned())??;
            Ok::<Vec<(Uuid, u64)>, String>(
                listed
                    .into_iter()
                    .map(|r| (r.id, r.created_at_ms))
                    .collect(),
            )
        };
        pipeline
            .select_storage(native, cutoff, history)
            .await
            .map_err(|e| e.message)
    };
    let selection = tokio::select! {
        selection = selection => selection,
        _ = canceled => Err("Review canceled.".to_owned()),
    };
    let selection = match selection {
        Ok(selection) => selection,
        Err(e) => {
            finish(&state);
            return Err(e);
        }
    };
    let preview = Preview {
        id,
        recordings: selection.ids.len(),
        jobs: selection.jobs,
        history,
        before_ms,
        ids: selection.ids,
    };
    // Publish only while this review is still the current one.
    let mut review = state.storage_review.lock().unwrap();
    if review.as_ref().is_none_or(|r| r.0 != id) {
        return Err("Review canceled.".into());
    }
    *review = None;
    *state.storage_preview.lock().unwrap() = Some(preview.clone());
    Ok(preview)
}
/// Stops a running review. Its result is never offered for confirmation.
#[tauri::command]
pub fn storage_preview_cancel(window: WebviewWindow, state: tauri::State<'_, Shell>) -> Result<()> {
    main_only(&window)?;
    if let Some(Review(_, cancel)) = state.storage_review.lock().unwrap().take() {
        let _ = cancel.send(());
    }
    Ok(())
}
#[tauri::command]
pub async fn storage_clear(
    window: WebviewWindow,
    state: tauri::State<'_, Shell>,
    portable: tauri::State<'_, std::sync::Arc<portable::Portable>>,
    preview_id: Uuid,
) -> Result<Value> {
    main_only(&window)?;
    let _maintenance = state
        .maintenance
        .try_lock()
        .map_err(|_| "Recording or history maintenance is in progress.")?;
    idle(&state)?;
    let preview = state
        .storage_preview
        .lock()
        .unwrap()
        .as_ref()
        .filter(|p| p.id == preview_id)
        .cloned()
        .ok_or("Review storage deletion again before confirming.")?;
    let pipeline = metrix_writer_api::jobs::runtime()
        .await
        .map_err(|e| e.message)?;
    pipeline
        .clear_selected_storage(&preview.ids, preview.history)
        .await
        .map_err(|e| e.message)?;
    let capture = state.capture.clone();
    let ids = preview.ids.clone();
    tauri::async_runtime::spawn_blocking(move || -> Result<()> {
        for id in ids {
            if capture.get(id)?.is_some() {
                capture.delete(id)?;
            }
        }
        Ok(())
    })
    .await
    .map_err(|_| "Local audio cleanup failed. Review and retry deletion.")??;
    if preview.history {
        portable
            .history
            .clear_local_before(preview.before_ms.ok_or("Deletion date unavailable.")?)
            .await
            .map_err(|_| {
                "Local transcript copies could not be cleared. Review and retry deletion."
            })?;
        for id in &preview.ids {
            state.context.forget(Some(id.to_string()))?;
        }
    }
    // Reload while capture is paused so erased audio cannot be imported back
    // from old UI state. For partial history, clear just these cache entries.
    state.history_reload.store(true, Ordering::Release);
    Ok(json!({"recording_ids": preview.ids, "history": preview.history}))
}
