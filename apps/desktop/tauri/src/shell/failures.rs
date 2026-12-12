//! A local record of every dictation that did not end in pasted text: refused
//! at the start, failed while recording, saving, importing or transcribing,
//! canceled, or not pasted. `State/dictation-failures.json` keeps the newest
//! few, like `last-delivery.json` keeps the last delivery, so a lost dictation
//! can be explained from the profile afterwards. Non-content only: stage,
//! error code or application message, the retained audio's place and size,
//! and the monotonic stage trace. Never a transcript, window title or path
//! outside the profile.
use serde::{Deserialize, Serialize};
use std::{
    path::Path,
    sync::Mutex,
    time::{SystemTime, UNIX_EPOCH},
};

/// Receipts kept; the oldest is dropped first.
pub(super) const RETAINED: usize = 64;
const FILE: &str = "State/dictation-failures.json";
/// Longest reason kept. Reasons are error codes and application messages.
const REASON_CHARS: usize = 240;
static DISK: Mutex<()> = Mutex::new(());

#[derive(Default, Serialize, Deserialize)]
pub(super) struct Receipts {
    pub version: u32,
    pub failures: Vec<Receipt>,
}

#[derive(Clone, Serialize, Deserialize)]
pub(super) struct Receipt {
    pub at_ms: u64,
    pub session_id: String,
    /// Where it stopped: start, capture, saving, import, transcription,
    /// delivery or canceled.
    pub stage: String,
    pub reason: String,
    /// The native recording this dictation left, if any, relative to the
    /// profile root. Its audio is never deleted by a failure.
    pub audio: Option<Audio>,
    /// The non-content stage trace, as in `last-delivery.json`.
    pub stages: serde_json::Value,
    /// The microphone the recording was made with, when the recorder named it.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub microphone: Option<String>,
}

#[derive(Clone, Serialize, Deserialize)]
pub(super) struct Audio {
    pub folder: String,
    pub bytes: u64,
    pub duration_ms: u64,
}

/// The stage a dictation was in when the owner reported it failed.
pub(super) fn stage_from(previous: Option<&str>) -> &'static str {
    match previous {
        None | Some("idle" | "requesting") => "start",
        Some("capturing") => "capture",
        Some("saving") => "saving",
        Some("saved" | "queued") => "import",
        Some("transcribing") => "transcription",
        Some("success") => "delivery",
        Some(_) => "unknown",
    }
}

/// Appends one receipt. Best effort: a receipt never fails a dictation.
pub(super) fn record(
    root: &Path,
    session: &str,
    stage: &str,
    reason: &str,
    capture: Option<&crate::capture::Capture>,
) {
    let id = uuid::Uuid::parse_str(session).ok();
    let audio = id.zip(capture).and_then(|(id, capture)| {
        // Through the recorder, which never repairs a journal it is writing.
        let metadata = capture.get(id).ok().flatten()?;
        Some(Audio {
            folder: format!("Data/native-recordings/{id}"),
            bytes: metadata.byte_length,
            duration_ms: metadata.duration_ms,
        })
    });
    let receipt = Receipt {
        at_ms: SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map_or(0, |d| d.as_millis() as u64),
        session_id: id.map_or_else(|| "unknown".into(), |id| id.to_string()),
        stage: stage.chars().take(32).collect(),
        reason: reason.chars().take(REASON_CHARS).collect(),
        audio,
        stages: id.map_or(
            serde_json::Value::Null,
            metrix_writer_api::latency::snapshot,
        ),
        microphone: id
            .zip(capture)
            .and_then(|(id, capture)| crate::capture::microphone_of(&capture.store, id)),
    };
    append(root, receipt);
}

fn append(root: &Path, receipt: Receipt) {
    let Ok(_guard) = DISK.lock() else {
        return;
    };
    let path = root.join(FILE);
    let mut receipts: Receipts = std::fs::read(&path)
        .ok()
        .and_then(|bytes| serde_json::from_slice(&bytes).ok())
        .unwrap_or_default();
    receipts.version = 1;
    receipts.failures.push(receipt);
    if receipts.failures.len() > RETAINED {
        let excess = receipts.failures.len() - RETAINED;
        receipts.failures.drain(..excess);
    }
    let _ = crate::storage::atomic_json(&path, &receipts);
}

#[cfg(test)]
mod tests {
    use super::*;

    fn read(root: &Path) -> Receipts {
        serde_json::from_slice(&std::fs::read(root.join(FILE)).unwrap()).unwrap()
    }

    #[test]
    fn a_failure_is_recorded_with_its_stage_reason_and_audio() {
        let root = std::env::temp_dir().join(format!("writer-failures-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(root.join("State")).unwrap();
        let store = crate::storage::Store::open(root.join("Data/native-recordings")).unwrap();
        let capture = crate::capture::Capture::new(store);
        let id = uuid::Uuid::new_v4();
        // A recording the microphone sent nothing to: a header and no samples.
        let journal = capture.store.create(id, "en".into(), 48_000, 2).unwrap();
        drop(journal);
        metrix_writer_api::latency::mark(id, "capture_started");
        metrix_writer_api::latency::mark(id, "stop_accepted");
        record(
            &root,
            &id.to_string(),
            "saving",
            "audio_missing",
            Some(&capture),
        );
        let receipts = read(&root);
        assert_eq!(receipts.failures.len(), 1);
        let receipt = &receipts.failures[0];
        assert_eq!(receipt.stage, "saving");
        assert_eq!(receipt.reason, "audio_missing");
        let audio = receipt.audio.as_ref().unwrap();
        assert_eq!(audio.folder, format!("Data/native-recordings/{id}"));
        assert_eq!(audio.bytes, 0);
        assert_eq!(receipt.stages["events"][1]["stage"], "stop_accepted");
        assert!(root
            .join("Data/native-recordings")
            .join(id.to_string())
            .exists());
        std::fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn receipts_are_bounded_and_keep_the_newest() {
        let root = std::env::temp_dir().join(format!("writer-failures-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(root.join("State")).unwrap();
        for i in 0..RETAINED + 5 {
            record(&root, "not-a-uuid", "start", &format!("busy-{i}"), None);
        }
        let receipts = read(&root);
        assert_eq!(receipts.failures.len(), RETAINED);
        assert_eq!(receipts.failures[0].reason, "busy-5");
        assert_eq!(
            receipts.failures.last().unwrap().reason,
            format!("busy-{}", RETAINED + 4)
        );
        assert_eq!(receipts.failures[0].session_id, "unknown");
        record(&root, "x", "delivery", &"m".repeat(1000), None);
        assert_eq!(
            read(&root).failures.last().unwrap().reason.len(),
            REASON_CHARS
        );
        std::fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn the_failed_stage_follows_the_state_before_the_error() {
        assert_eq!(stage_from(Some("requesting")), "start");
        assert_eq!(stage_from(Some("capturing")), "capture");
        assert_eq!(stage_from(Some("saving")), "saving");
        assert_eq!(stage_from(Some("queued")), "import");
        assert_eq!(stage_from(Some("transcribing")), "transcription");
    }
}
