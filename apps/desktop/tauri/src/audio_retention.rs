//! Automatic cleanup of old saved audio.
//!
//! The maintainer's rule (2026-12-09): delete only the audio of old dictations,
//! on by default, after 30 days unless another age is chosen in Settings, with a
//! switch to turn it off. Transcripts, attempts, mode results and history all
//! stay. The pass never runs during a dictation, never touches today's audio
//! and never the audio of a dictation whose transcription failed or has not
//! finished (that rule lives with the stores, in the API's `expired_audio`).
//!
//! This module holds the setting, the age cutoff and the batching; the shell
//! supplies the clock, the idle check and the deletion itself.
#![cfg_attr(not(any(windows, target_os = "macos")), allow(dead_code))]
use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};
use uuid::Uuid;

pub const DEFAULT_DAYS: u32 = 30;
pub const MAX_DAYS: u32 = 3_650;
pub const DAY_MS: u64 = 86_400_000;
/// Recordings per deletion step. Each step holds the stores' deletion locks
/// briefly; the idle check runs again before every step, so a dictation that
/// starts meanwhile waits at most one step and stops the pass.
pub const BATCH: usize = 50;

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(default, deny_unknown_fields)]
pub struct Retention {
    pub enabled: bool,
    /// Audio older than this many days is deleted.
    pub days: u32,
    pub last_run: Option<LastRun>,
}
impl Default for Retention {
    fn default() -> Self {
        Self {
            enabled: true,
            days: DEFAULT_DAYS,
            last_run: None,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Outcome {
    /// Everything due was deleted (possibly nothing).
    Complete,
    /// A dictation started or Writer is closing; the rest waits for the next pass.
    Paused,
    /// A deletion step failed; the rest waits for the next pass.
    Failed,
}

/// What the last pass did, for Settings.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct LastRun {
    /// When the pass ended, Unix ms.
    pub at_ms: u64,
    /// Audio made before this moment was due, Unix ms.
    pub before_ms: u64,
    /// Dictations whose audio was deleted.
    pub recordings: usize,
    /// Bytes of recording audio deleted, as the recordings recorded them.
    pub bytes: u64,
    /// Dictations still due when the pass stopped early.
    pub remaining: usize,
    pub outcome: Outcome,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub message: Option<String>,
}

pub fn path(root: &Path) -> PathBuf {
    root.join("State").join("audio-retention.json")
}

/// A missing file is the default: on, 30 days. An unreadable one is an error,
/// and no pass runs until Settings saves a choice again: a choice to keep
/// audio must never be lost to a damaged file.
pub fn load(root: &Path) -> Result<Retention, String> {
    let bytes = match std::fs::read(path(root)) {
        Ok(bytes) => bytes,
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(Retention::default()),
        Err(_) => return Err(UNREADABLE.into()),
    };
    let retention: Retention = serde_json::from_slice(&bytes).map_err(|_| UNREADABLE)?;
    if !valid_days(retention.days) {
        return Err(UNREADABLE.into());
    }
    Ok(retention)
}
const UNREADABLE: &str =
    "The automatic audio cleanup setting could not be read, so cleanup is paused. Choose it again.";

pub fn save(root: &Path, retention: &Retention) -> Result<(), String> {
    if !valid_days(retention.days) {
        return Err(format!("Choose an age from 1 to {MAX_DAYS} days."));
    }
    std::fs::create_dir_all(root.join("State"))
        .map_err(|_| "Could not save the audio cleanup setting.")?;
    crate::storage::atomic_json(&path(root), retention)
        .map_err(|_| "Could not save the audio cleanup setting.".into())
}

pub fn valid_days(days: u32) -> bool {
    (1..=MAX_DAYS).contains(&days)
}

/// Audio made before this moment is due: `days` before `now_ms`, and never
/// later than the start of today, so today's dictations always stay.
pub fn cutoff(days: u32, now_ms: u64, start_of_today_ms: u64) -> u64 {
    now_ms
        .saturating_sub(u64::from(days) * DAY_MS)
        .min(start_of_today_ms)
}

/// Local midnight today in Unix ms. `None` when the local calendar cannot say
/// (a midnight skipped by a clock change): then nothing is due today.
pub fn start_of_today_ms() -> Option<u64> {
    use chrono::{Local, TimeZone};
    let midnight = Local::now().date_naive().and_hms_opt(0, 0, 0)?;
    let at = Local.from_local_datetime(&midnight).earliest()?;
    u64::try_from(at.timestamp_millis()).ok()
}

/// The cutoff for a pass at `now_ms`, or `None` when cleanup is off or the
/// start of today is unknown.
pub fn plan(retention: &Retention, now_ms: u64, start_of_today: Option<u64>) -> Option<u64> {
    if !retention.enabled || !valid_days(retention.days) {
        return None;
    }
    Some(cutoff(retention.days, now_ms, start_of_today?))
}

/// Why a pass stopped before deleting everything due.
pub enum Stop {
    /// A dictation is active or Writer is closing.
    Busy,
    Failed(String),
}

/// What [`delete_in_batches`] did.
pub struct Deleted {
    pub recordings: usize,
    pub bytes: u64,
    pub remaining: usize,
    pub outcome: Outcome,
    pub message: Option<String>,
}

/// Deletes `due` (id and bytes, oldest first) in steps of [`BATCH`].
/// `ready` runs before every step and stops the pass when it says no;
/// `delete` deletes one step's audio.
pub async fn delete_in_batches<F>(
    due: &[(Uuid, u64)],
    mut ready: impl FnMut() -> Result<(), Stop>,
    mut delete: impl FnMut(Vec<Uuid>) -> F,
) -> Deleted
where
    F: std::future::Future<Output = Result<(), Stop>>,
{
    let mut done = Deleted {
        recordings: 0,
        bytes: 0,
        remaining: due.len(),
        outcome: Outcome::Complete,
        message: None,
    };
    for step in due.chunks(BATCH) {
        let stopped = match ready() {
            Ok(()) => delete(step.iter().map(|(id, _)| *id).collect()).await,
            Err(stop) => Err(stop),
        };
        match stopped {
            Ok(()) => {
                done.recordings += step.len();
                done.bytes += step.iter().map(|(_, bytes)| bytes).sum::<u64>();
                done.remaining -= step.len();
            }
            Err(Stop::Busy) => {
                done.outcome = Outcome::Paused;
                break;
            }
            Err(Stop::Failed(message)) => {
                done.outcome = Outcome::Failed;
                done.message = Some(message);
                break;
            }
        }
    }
    done
}

#[cfg(test)]
mod tests {
    use super::*;

    const NOW: u64 = 1_800_000_000_000;

    fn root() -> tempfile::TempDir {
        tempfile::tempdir().unwrap()
    }

    #[test]
    fn on_by_default_after_30_days() {
        let dir = root();
        let retention = load(dir.path()).unwrap();
        assert_eq!(retention, Retention::default());
        assert!(retention.enabled);
        assert_eq!(retention.days, 30);
        assert_eq!(
            plan(&retention, NOW, Some(NOW - 1_000)),
            Some(NOW - 30 * DAY_MS)
        );
    }

    #[test]
    fn the_off_switch_stops_every_pass() {
        let retention = Retention {
            enabled: false,
            ..Retention::default()
        };
        assert_eq!(plan(&retention, NOW, Some(NOW - 1_000)), None);
        let dir = root();
        save(dir.path(), &retention).unwrap();
        let loaded = load(dir.path()).unwrap();
        assert!(!loaded.enabled);
        assert_eq!(plan(&loaded, NOW, Some(NOW - 1_000)), None);
    }

    #[test]
    fn the_age_is_the_users_choice_and_never_reaches_today() {
        let today = NOW - 5 * 3_600_000;
        let week = Retention {
            days: 7,
            ..Retention::default()
        };
        assert_eq!(plan(&week, NOW, Some(today)), Some(NOW - 7 * DAY_MS));
        // One day back from just after midnight is still yesterday; the start
        // of today bounds it even on a 25-hour day.
        let day = Retention {
            days: 1,
            ..Retention::default()
        };
        assert_eq!(cutoff(1, NOW, NOW - 3_600_000), NOW - DAY_MS);
        assert_eq!(
            cutoff(1, NOW, NOW - DAY_MS - 3_600_000),
            NOW - DAY_MS - 3_600_000
        );
        assert_eq!(plan(&day, NOW, Some(today)), Some(NOW - DAY_MS));
        // Unknown start of today: nothing is due.
        assert_eq!(plan(&week, NOW, None), None);
        let (midnight, now) = (start_of_today_ms().unwrap(), crate::storage::now());
        assert!(midnight <= now && now - midnight < 25 * 3_600_000);
    }

    #[test]
    fn ages_outside_the_range_are_refused_and_a_damaged_file_pauses_cleanup() {
        let dir = root();
        for days in [0, MAX_DAYS + 1] {
            let retention = Retention {
                days,
                ..Retention::default()
            };
            assert!(save(dir.path(), &retention).is_err());
            assert_eq!(plan(&retention, NOW, Some(NOW)), None);
        }
        std::fs::create_dir_all(dir.path().join("State")).unwrap();
        std::fs::write(path(dir.path()), b"{not json").unwrap();
        assert!(load(dir.path()).is_err());
        std::fs::write(path(dir.path()), br#"{"enabled":true,"days":0}"#).unwrap();
        assert!(load(dir.path()).is_err());
    }

    #[test]
    fn the_last_run_is_kept_with_the_choice() {
        let dir = root();
        let retention = Retention {
            enabled: true,
            days: 60,
            last_run: Some(LastRun {
                at_ms: NOW,
                before_ms: NOW - 60 * DAY_MS,
                recordings: 12,
                bytes: 3_456,
                remaining: 0,
                outcome: Outcome::Complete,
                message: None,
            }),
        };
        save(dir.path(), &retention).unwrap();
        assert_eq!(load(dir.path()).unwrap(), retention);
    }

    fn due(count: usize) -> Vec<(Uuid, u64)> {
        (0..count).map(|_| (Uuid::new_v4(), 10)).collect()
    }

    #[tokio::test]
    async fn deletes_everything_due_in_steps() {
        let due = due(BATCH * 2 + 3);
        let mut steps = Vec::new();
        let done = delete_in_batches(
            &due,
            || Ok(()),
            |ids: Vec<Uuid>| {
                steps.push(ids);
                std::future::ready(Ok(()))
            },
        )
        .await;
        assert_eq!(done.outcome, Outcome::Complete);
        assert_eq!(done.recordings, due.len());
        assert_eq!(done.bytes, 10 * due.len() as u64);
        assert_eq!(done.remaining, 0);
        assert_eq!(steps.len(), 3);
        assert!(steps.iter().all(|s| s.len() <= BATCH));
        let flat: Vec<_> = steps.concat();
        assert_eq!(flat, due.iter().map(|(id, _)| *id).collect::<Vec<_>>());
    }

    #[tokio::test]
    async fn a_dictation_that_starts_stops_the_pass_before_the_next_step() {
        let due = due(BATCH * 3);
        let mut checks = 0;
        let mut deleted = 0;
        let done = delete_in_batches(
            &due,
            || {
                checks += 1;
                // A dictation starts during the first step.
                if checks > 1 {
                    Err(Stop::Busy)
                } else {
                    Ok(())
                }
            },
            |ids: Vec<Uuid>| {
                deleted += ids.len();
                std::future::ready(Ok(()))
            },
        )
        .await;
        assert_eq!(done.outcome, Outcome::Paused);
        assert_eq!(deleted, BATCH);
        assert_eq!(done.recordings, BATCH);
        assert_eq!(done.remaining, BATCH * 2);
    }

    #[tokio::test]
    async fn an_active_dictation_means_nothing_is_deleted() {
        let due = due(5);
        let done = delete_in_batches(
            &due,
            || Err(Stop::Busy),
            |_: Vec<Uuid>| -> std::future::Ready<Result<(), Stop>> {
                panic!("deleted during a dictation")
            },
        )
        .await;
        assert_eq!(done.outcome, Outcome::Paused);
        assert_eq!(done.recordings, 0);
        assert_eq!(done.remaining, 5);
    }

    #[tokio::test]
    async fn a_failed_step_stops_the_pass_and_says_why() {
        let due = due(BATCH + 1);
        let done = delete_in_batches(
            &due,
            || Ok(()),
            |_: Vec<Uuid>| std::future::ready(Err(Stop::Failed("disk".into()))),
        )
        .await;
        assert_eq!(done.outcome, Outcome::Failed);
        assert_eq!(done.message.as_deref(), Some("disk"));
        assert_eq!(done.recordings, 0);
        assert_eq!(done.remaining, BATCH + 1);
    }
}
