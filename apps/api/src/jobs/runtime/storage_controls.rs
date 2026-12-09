use super::*;
use serde::Serialize;
use uuid::Uuid;

#[derive(Serialize)]
pub struct StorageUsage {
    pub data_bytes: u64,
    pub data_limit_bytes: u64,
    pub audio_bytes: u64,
    pub models_bytes: u64,
    pub state_bytes: u64,
}
/// Saved dictation data against its limit, from the storage budget's last
/// measurement: cheap enough to ask after every dictation.
#[derive(Serialize)]
pub struct StorageBudgetStatus {
    pub used_bytes: u64,
    pub limit_bytes: u64,
}
/// What a storage deletion review selected: the recording ids a confirmed
/// clear may act on, and how many saved jobs belong to them.
pub struct StorageSelection {
    pub ids: Vec<Uuid>,
    pub jobs: usize,
}
/// Reads each store once, concurrently, under no lock that an import, upload
/// or job submission waits on. `native` lists the host's own captures as
/// (id, created_at_ms). Only recordings created before `cutoff_ms` are
/// selected, so a dictation made while the review runs is never in it. With
/// `history`, a recording whose audio was already deleted is still selected
/// through its jobs by the date its retained metadata gives.
pub(crate) async fn select_storage(
    recordings: &crate::recordings::FileRecordingStore,
    jobs: &crate::jobs::disk::FileJobStore,
    native: impl std::future::Future<Output = Result<Vec<(Uuid, u64)>, String>>,
    cutoff_ms: u64,
    history: bool,
) -> Result<StorageSelection, ApiError> {
    let native = async {
        native
            .await
            .map_err(|e| crate::recordings::disk::error(ErrorCode::StorageFailed, &e, true))
    };
    let (native, saved, all) = tokio::try_join!(native, recordings.committed(), jobs.all())?;
    let eligible = |date: u64| date < cutoff_ms;
    let mut ids = std::collections::HashSet::new();
    ids.extend(
        native
            .into_iter()
            .filter(|(_, date)| eligible(*date))
            .map(|(id, _)| id),
    );
    let mut dated = std::collections::HashMap::with_capacity(saved.len());
    for recording in saved {
        let metadata = recording.metadata;
        if matches!(recording.audio, AudioState::Saved {}) && eligible(metadata.created_at_ms) {
            ids.insert(metadata.id);
        }
        dated.insert(metadata.id, metadata.created_at_ms);
    }
    if history {
        // Audio may already have been deleted. Its retained metadata still
        // gives the original date; never classify by a later retry's date.
        for job in &all {
            let id = job.request.recording_id;
            if dated.get(&id).is_some_and(|date| eligible(*date)) {
                ids.insert(id);
            }
        }
    }
    let jobs = all
        .iter()
        .filter(|j| ids.contains(&j.request.recording_id))
        .count();
    let mut ids: Vec<_> = ids.into_iter().collect();
    ids.sort();
    Ok(StorageSelection { ids, jobs })
}
/// Audio the automatic cleanup may delete, oldest first: each recording id
/// with the bytes of audio it saved.
pub struct ExpiredAudio {
    pub audio: Vec<(Uuid, u64)>,
}
impl ExpiredAudio {
    pub fn ids(&self) -> Vec<Uuid> {
        self.audio.iter().map(|(id, _)| *id).collect()
    }
    pub fn bytes(&self) -> u64 {
        self.audio.iter().map(|(_, bytes)| bytes).sum()
    }
}
/// The automatic cleanup's rule. A recording's audio expires only when it was
/// made before `cutoff_ms`, is saved and complete, and its latest
/// transcription attempt succeeded with none queued or running. The audio of
/// a dictation that failed, was interrupted or was never transcribed stays,
/// so it can still be transcribed again. Jobs and every other record stay.
pub(crate) fn expired_audio(saved: Vec<Recording>, jobs: &[Job], cutoff_ms: u64) -> ExpiredAudio {
    // Per recording: whether an attempt is still queued or running, and the
    // latest attempt by (created, id) with whether it succeeded.
    let mut attempts: std::collections::HashMap<Uuid, (bool, (u64, Uuid), bool)> =
        std::collections::HashMap::new();
    for job in jobs {
        let pending = matches!(
            job.status,
            JobStatus::Queued {} | JobStatus::Transcribing {}
        );
        let succeeded = matches!(job.status, JobStatus::Succeeded { .. });
        let key = (job.created_at_ms, job.id);
        attempts
            .entry(job.request.recording_id)
            .and_modify(|(any_pending, latest, latest_ok)| {
                *any_pending |= pending;
                if key > *latest {
                    *latest = key;
                    *latest_ok = succeeded;
                }
            })
            .or_insert((pending, key, succeeded));
    }
    let mut expired: Vec<_> = saved
        .into_iter()
        .filter(|r| {
            let m = &r.metadata;
            matches!(r.audio, AudioState::Saved {})
                && matches!(m.capture_state, CaptureState::Complete)
                && m.created_at_ms < cutoff_ms
                && attempts
                    .get(&m.id)
                    .is_some_and(|(pending, _, succeeded)| !pending && *succeeded)
        })
        .map(|r| {
            (
                r.metadata.created_at_ms,
                r.metadata.id,
                r.metadata.byte_length,
            )
        })
        .collect();
    expired.sort_unstable();
    ExpiredAudio {
        audio: expired
            .into_iter()
            .map(|(_, id, bytes)| (id, bytes))
            .collect(),
    }
}
/// The storage limit as Settings shows it.
#[derive(Serialize)]
pub struct StorageLimit {
    pub limit_bytes: u64,
    pub default_bytes: u64,
    /// WRITER_DEVICE_STORAGE_BYTES sets it; the choice is read-only.
    pub fixed_by_environment: bool,
    /// Free space on the drive holding saved data, when the system says.
    pub free_bytes: Option<u64>,
}
impl Pipeline {
    /// Desktop only: applies the profile's saved storage limit, unless the
    /// environment fixes it, and lets the user change it from then on. The
    /// aggregate cap follows the device limit up on the desktop.
    pub(crate) async fn use_storage_setting(&self, setting: crate::limits::setting::LimitSetting) {
        let budget = &self.recordings.budget;
        let saved = if setting.fixed_by_environment {
            None
        } else {
            setting.load().await
        };
        budget.set_device_limit(saved.unwrap_or(budget.limits.device_storage_bytes), true);
        let _ = self.storage_setting.set(setting);
    }
    pub fn storage_limit(&self) -> StorageLimit {
        let budget = &self.recordings.budget;
        StorageLimit {
            limit_bytes: budget.device_limit(),
            default_bytes: budget.limits.device_storage_bytes,
            fixed_by_environment: self
                .storage_setting
                .get()
                .is_none_or(|s| s.fixed_by_environment),
            free_bytes: self
                .preview_root
                .parent()
                .and_then(crate::limits::setting::free_bytes),
        }
    }
    /// Saves and applies a new limit in whole GB. Takes effect for the next
    /// admission; nothing is deleted when it is below current usage.
    pub async fn set_storage_limit(&self, gigabytes: u64) -> Result<StorageLimit, ApiError> {
        let setting = self.storage_setting.get().ok_or_else(|| {
            crate::recordings::disk::error(
                ErrorCode::InvalidRequest,
                "The storage limit can only be changed in the desktop app.",
                false,
            )
        })?;
        let bytes = gigabytes.saturating_mul(crate::limits::setting::GIB);
        setting.save(bytes).await?;
        self.recordings.budget.set_device_limit(bytes, true);
        Ok(self.storage_limit())
    }
    /// `None` until the startup measurement has finished. Never walks.
    pub fn storage_budget(&self) -> Option<StorageBudgetStatus> {
        let data = self.preview_root.parent()?;
        let budget = &self.recordings.budget;
        Some(StorageBudgetStatus {
            used_bytes: budget.cached_usage(data)?,
            limit_bytes: budget.device_limit(),
        })
    }
    pub async fn storage_usage(
        &self,
        models: PathBuf,
        state: PathBuf,
    ) -> Result<StorageUsage, ApiError> {
        let data = self.preview_root.parent().unwrap().to_owned();
        let (data_bytes, audio_bytes, models_bytes, state_bytes) =
            crate::limits::storage::usage(data, models, state).await?;
        Ok(StorageUsage {
            data_bytes,
            audio_bytes,
            models_bytes,
            state_bytes,
            data_limit_bytes: self.recordings.budget.device_limit(),
        })
    }
    /// The review step of a storage deletion; see [`select_storage`].
    pub async fn select_storage(
        &self,
        native: impl std::future::Future<Output = Result<Vec<(Uuid, u64)>, String>>,
        cutoff_ms: u64,
        history: bool,
    ) -> Result<StorageSelection, ApiError> {
        select_storage(&self.recordings, &self.jobs, native, cutoff_ms, history).await
    }
    /// The automatic cleanup's selection; see [`expired_audio`]. Like the
    /// review, it reads each store once under no lock a dictation waits on.
    pub async fn select_expired_audio(&self, cutoff_ms: u64) -> Result<ExpiredAudio, ApiError> {
        let (saved, all) = tokio::try_join!(self.recordings.committed(), self.jobs.all())?;
        Ok(expired_audio(saved, &all, cutoff_ms))
    }
    pub async fn clear_selected_storage(
        &self,
        ids: &[Uuid],
        history: bool,
    ) -> Result<Vec<Uuid>, ApiError> {
        let batches = self.batch_service().await?;
        let _batch_guard = batches.begin_deletion().await?;
        let setup = crate::desktop_settings::global()
            .ok()
            .filter(|s| self.mode_root == s.layout.state_dir.join("modes"));
        let _maintenance = setup
            .as_ref()
            .map(|s| s.runtime.maintenance())
            .transpose()?;
        let modes = self.mode_service().await?;
        let processing = modes.begin_history_deletion().await?;
        let _preview = crate::local_stt::pause_previews()?;
        let jobs = self
            .jobs
            .delete_selected(&self.recordings, ids, history)
            .await?;
        if history {
            batches.clear_selected(ids).await?;
            processing.commit_selected(ids, &jobs).await?;
            self.references.delete_selected(ids).await?;
        }
        for provider in &self.providers {
            provider.clear_preview();
        }
        self.recordings.budget.remeasure();
        Ok(jobs)
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    use crate::jobs::disk::FileJobStore;
    use crate::recordings::FileRecordingStore;
    use std::sync::{atomic::Ordering, Arc};

    const CUTOFF: u64 = 1_800_000_000_000;

    struct Profile {
        root: PathBuf,
        recordings: Arc<FileRecordingStore>,
        jobs: FileJobStore,
        /// Ids created before CUTOFF, by whether their audio is still saved.
        old_saved: Vec<Uuid>,
        old_deleted: Vec<Uuid>,
    }
    impl Drop for Profile {
        fn drop(&mut self) {
            let _ = std::fs::remove_dir_all(&self.root);
        }
    }
    fn catalog() -> ContractCatalog {
        serde_json::from_str(include_str!(
            "../../../../../packages/contracts/examples.json"
        ))
        .unwrap()
    }
    /// `count` recordings with one finished job each, the shape of a long
    /// Windows history: half from before CUTOFF, one old one in ten with its
    /// audio already deleted. Written directly, as the stores would leave them.
    async fn profile(count: usize) -> Profile {
        let root = std::env::temp_dir().join(format!("writer-storage-review-{}", Uuid::new_v4()));
        let recordings = Arc::new(
            FileRecordingStore::open(root.join("recordings"), 1_000_000)
                .await
                .unwrap(),
        );
        let jobs = FileJobStore::open(root.join("jobs"), recordings.clone())
            .await
            .unwrap();
        let fixture = catalog();
        let (mut old_saved, mut old_deleted) = (Vec::new(), Vec::new());
        for n in 0..count {
            let mut recording = fixture.recording.data.clone();
            recording.metadata.id = Uuid::new_v4();
            let old = n % 2 == 0;
            recording.metadata.created_at_ms = if old {
                CUTOFF - 1 - n as u64
            } else {
                CUTOFF + n as u64
            };
            if old && n % 10 == 0 {
                recording.audio = AudioState::Deleted {};
                old_deleted.push(recording.metadata.id);
            } else if old {
                old_saved.push(recording.metadata.id);
            }
            let dir = root
                .join("recordings")
                .join(recording.metadata.id.to_string());
            std::fs::create_dir_all(&dir).unwrap();
            std::fs::write(
                dir.join("recording.json"),
                serde_json::to_vec(&recording).unwrap(),
            )
            .unwrap();
            if matches!(recording.audio, AudioState::Saved {}) {
                std::fs::write(dir.join("audio"), b"audio").unwrap();
            }
            let mut job = fixture.job.data.clone();
            job.id = Uuid::new_v4();
            job.request.recording_id = recording.metadata.id;
            job.request.idempotency_key = Uuid::new_v4();
            // A retry long after the recording: never the date that classifies it.
            job.created_at_ms = CUTOFF + 10_000_000 + n as u64;
            std::fs::write(
                root.join("jobs").join(format!("{}.json", job.id)),
                serde_json::to_vec(&job).unwrap(),
            )
            .unwrap();
        }
        Profile {
            root,
            recordings,
            jobs,
            old_saved,
            old_deleted,
        }
    }

    /// One recording and its attempts for the automatic cleanup's rule.
    struct Dictation {
        created_at_ms: u64,
        capture: CaptureState,
        audio: AudioState,
        /// Attempt statuses, oldest first.
        attempts: Vec<JobStatus>,
    }
    fn dictations(cases: &[Dictation]) -> (Vec<Uuid>, Vec<Recording>, Vec<Job>) {
        let fixture = catalog();
        let succeeded = fixture.job.data.status.clone();
        assert!(matches!(succeeded, JobStatus::Succeeded { .. }));
        let (mut ids, mut recordings, mut jobs) = (Vec::new(), Vec::new(), Vec::new());
        for case in cases {
            let mut recording = fixture.recording.data.clone();
            recording.metadata.id = Uuid::new_v4();
            recording.metadata.created_at_ms = case.created_at_ms;
            recording.metadata.byte_length = 1_000;
            recording.metadata.capture_state = case.capture.clone();
            recording.audio = case.audio.clone();
            for (n, status) in case.attempts.iter().enumerate() {
                let mut job = fixture.job.data.clone();
                job.id = Uuid::new_v4();
                job.request.recording_id = recording.metadata.id;
                job.created_at_ms = case.created_at_ms + n as u64;
                job.status = status.clone();
                jobs.push(job);
            }
            ids.push(recording.metadata.id);
            recordings.push(recording);
        }
        (ids, recordings, jobs)
    }
    fn succeeded() -> JobStatus {
        catalog().job.data.status
    }
    fn failed() -> JobStatus {
        JobStatus::Failed {
            error: crate::recordings::disk::error(ErrorCode::ProviderUnavailable, "down", true),
        }
    }

    #[test]
    fn expired_audio_is_only_old_saved_audio_of_succeeded_dictations() {
        let old = CUTOFF - 1;
        let complete = || CaptureState::Complete;
        let saved = || AudioState::Saved {};
        let case = |created_at_ms, capture, audio, attempts| Dictation {
            created_at_ms,
            capture,
            audio,
            attempts,
        };
        let (ids, recordings, jobs) = dictations(&[
            // 0: expires.
            case(old - 5, complete(), saved(), vec![succeeded()]),
            // 1: failed, then retried successfully: expires.
            case(old - 4, complete(), saved(), vec![failed(), succeeded()]),
            // 2: at the cutoff, not before it: stays.
            case(CUTOFF, complete(), saved(), vec![succeeded()]),
            // 3: transcription failed: stays for a retry.
            case(old, complete(), saved(), vec![failed()]),
            // 4: succeeded once, the latest retry failed: stays.
            case(old, complete(), saved(), vec![succeeded(), failed()]),
            // 5: never transcribed (unfinished): stays.
            case(old, complete(), saved(), vec![]),
            // 6: queued: stays.
            case(
                old,
                complete(),
                saved(),
                vec![succeeded(), JobStatus::Queued {}],
            ),
            // 7: transcribing: stays.
            case(old, complete(), saved(), vec![JobStatus::Transcribing {}]),
            // 8: interrupted capture: stays.
            case(old, CaptureState::Interrupted, saved(), vec![succeeded()]),
            // 9: audio already deleted: nothing to delete.
            case(old, complete(), AudioState::Deleted {}, vec![succeeded()]),
            // 10: still uploading: stays.
            case(
                old,
                complete(),
                AudioState::Uploading { received_bytes: 1 },
                vec![succeeded()],
            ),
        ]);
        let expired = expired_audio(recordings, &jobs, CUTOFF);
        // Oldest first, so a pass that stops early has removed the oldest.
        assert_eq!(expired.ids(), vec![ids[0], ids[1]]);
        assert_eq!(expired.bytes(), 2_000);
    }

    #[test]
    fn expired_audio_follows_the_age_cutoff() {
        let day = 86_400_000;
        let (ids, recordings, jobs) = dictations(&[40, 31, 30, 29, 1].map(|days_ago| Dictation {
            created_at_ms: CUTOFF - days_ago * day,
            capture: CaptureState::Complete,
            audio: AudioState::Saved {},
            attempts: vec![succeeded()],
        }));
        // "Older than 30 days" at CUTOFF: made strictly before CUTOFF - 30 days.
        let expired = expired_audio(recordings.clone(), &jobs, CUTOFF - 30 * day);
        assert_eq!(expired.ids(), vec![ids[0], ids[1]]);
        let expired = expired_audio(recordings, &jobs, CUTOFF - 7 * day);
        assert_eq!(expired.ids(), ids[..4].to_vec());
    }

    #[tokio::test]
    async fn automatic_cleanup_removes_audio_and_keeps_jobs() {
        let p = profile(200).await;
        let pipeline_jobs = p.jobs.all().await.unwrap();
        let saved = p.recordings.committed().await.unwrap();
        let expired = expired_audio(saved, &pipeline_jobs, CUTOFF);
        let mut expected = p.old_saved.clone();
        expected.sort();
        let mut selected = expired.ids();
        selected.sort();
        assert_eq!(selected, expected);
        p.jobs
            .delete_selected(&p.recordings, &expired.ids(), false)
            .await
            .unwrap();
        // Every job and recording record stays; only the audio is tombstoned.
        assert_eq!(p.jobs.all().await.unwrap().len(), 200);
        let after = p.recordings.committed().await.unwrap();
        assert_eq!(after.len(), 200);
        for recording in after {
            let gone = expected.contains(&recording.metadata.id);
            assert_eq!(
                matches!(recording.audio, AudioState::Deleted {}),
                gone || p.old_deleted.contains(&recording.metadata.id)
            );
        }
        // A second pass finds nothing more.
        let again = expired_audio(
            p.recordings.committed().await.unwrap(),
            &p.jobs.all().await.unwrap(),
            CUTOFF,
        );
        assert!(again.audio.is_empty());
    }

    #[tokio::test]
    async fn large_history_review_reads_each_store_once() {
        let p = profile(6_000).await;
        let native = Uuid::new_v4();
        for history in [false, true] {
            let reads = p.jobs.reads.load(Ordering::Relaxed);
            let started = std::time::Instant::now();
            let selection = select_storage(
                &p.recordings,
                &p.jobs,
                async { Ok::<_, String>(vec![(native, CUTOFF - 1), (Uuid::new_v4(), CUTOFF)]) },
                CUTOFF,
                history,
            )
            .await
            .unwrap();
            // Recorded for the card; the assertion is on store reads, not time.
            eprintln!(
                "storage review, 6000 recordings and 6000 jobs, history={history}: {} ms",
                started.elapsed().as_millis()
            );
            assert_eq!(p.jobs.reads.load(Ordering::Relaxed), reads + 1);
            let mut expected: Vec<_> = p.old_saved.iter().copied().chain([native]).collect();
            if history {
                expected.extend(&p.old_deleted);
            }
            expected.sort();
            assert_eq!(selection.ids, expected);
            // One job each, none for the native-only capture.
            assert_eq!(selection.jobs, expected.len() - 1);
        }
    }

    #[tokio::test]
    async fn capture_import_completes_while_a_review_is_running() {
        let p = profile(200).await;
        let source_dir = p.root.join("capture");
        std::fs::create_dir_all(&source_dir).unwrap();
        std::fs::write(source_dir.join("capture.wav"), b"new dictation").unwrap();
        let mut metadata = catalog().recording.data.metadata;
        metadata.id = Uuid::new_v4();
        metadata.byte_length = 13;
        metadata.capture_state = CaptureState::Complete;
        // Made while the review runs: after the moment it selects up to.
        metadata.created_at_ms = CUTOFF + 1;
        let source = crate::providers::SavedAudio {
            metadata: metadata.clone(),
            path: source_dir.join("capture.wav"),
            prepared: None,
        };
        // The review cannot finish until the import has: had the review held
        // anything the import needs, this would never complete.
        let (release, gate) = tokio::sync::oneshot::channel::<()>();
        let review = select_storage(
            &p.recordings,
            &p.jobs,
            async move {
                gate.await.unwrap();
                Ok::<_, String>(Vec::new())
            },
            CUTOFF,
            true,
        );
        let import = async {
            let imported = p.recordings.import_native(source).await;
            release.send(()).unwrap();
            imported
        };
        let (selection, imported) =
            tokio::time::timeout(std::time::Duration::from_secs(120), async {
                tokio::join!(review, import)
            })
            .await
            .expect("import waited on the storage review");
        imported.unwrap();
        let selection = selection.unwrap();
        assert!(!selection.ids.contains(&metadata.id));
        assert!(p.recordings.audio(metadata.id).await.is_ok());
    }

    #[tokio::test]
    async fn deleting_thousands_reads_the_job_store_once() {
        let p = profile(6_000).await;
        let mut ids = p.old_saved.clone();
        ids.extend(&p.old_deleted);
        let reads = p.jobs.reads.load(Ordering::Relaxed);
        let deleted = p
            .jobs
            .delete_selected(&p.recordings, &ids, true)
            .await
            .unwrap();
        assert_eq!(deleted.len(), ids.len());
        assert_eq!(p.jobs.reads.load(Ordering::Relaxed), reads + 1);
        // The index was rebuilt from what was read: the next submission does not rescan.
        let remaining = p.jobs.recording_ids().await.unwrap();
        assert_eq!(p.jobs.reads.load(Ordering::Relaxed), reads + 1);
        assert_eq!(remaining.len(), 3_000);
        assert!(ids.iter().all(|id| !remaining.contains(id)));
        assert_eq!(p.jobs.all().await.unwrap().len(), 3_000);
        assert_eq!(p.recordings.committed().await.unwrap().len(), 3_000);
        // Audio only: tombstones the remaining saved audio, jobs stay.
        let young: Vec<_> = remaining.into_iter().collect();
        let reads = p.jobs.reads.load(Ordering::Relaxed);
        p.jobs
            .delete_selected(&p.recordings, &young, false)
            .await
            .unwrap();
        assert_eq!(p.jobs.reads.load(Ordering::Relaxed), reads + 1);
        assert!(p.recordings.list().await.unwrap().is_empty());
        assert_eq!(p.jobs.all().await.unwrap().len(), 3_000);
    }
}
