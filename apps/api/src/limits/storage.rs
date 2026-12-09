use super::{busy, Limits};
use crate::{recordings::disk::storage, transcription::ApiError};
use std::{
    collections::{BTreeSet, HashMap},
    path::{Path, PathBuf},
    sync::{
        atomic::{AtomicU64, Ordering},
        Arc, Mutex, Weak,
    },
    time::{Duration, Instant, SystemTime},
};
use tokio::sync::Semaphore;
mod file_identity;

/// A dictation makes several reservations within a few seconds; one walk after
/// the burst covers them all without competing with the saves themselves.
const SETTLE: Duration = Duration::from_secs(2);
/// A save is followed by a background walk only when the last one is older
/// than this, or when the upper bound has come within `headroom` of a limit.
/// Writer's own writes are already in the bound; a walk only finds deletions
/// and growth outside Writer, which is never this urgent with space to spare.
const WALK_INTERVAL: Duration = Duration::from_secs(10 * 60);
/// The desktop's entry cap: far beyond any dictation history, still a bound.
const DESKTOP_ENTRIES: u64 = 2_000_000;
/// Within this much of a byte or entry limit, every save is followed by a
/// background walk, so the bound is re-based long before a save would have to
/// walk in the foreground.
fn headroom(limit: u64, floor: u64) -> u64 {
    (limit / 8).max(floor).min(limit)
}

pub(crate) struct StorageBudget {
    root: PathBuf,
    extra_roots: Mutex<Vec<PathBuf>>,
    pub limits: Limits,
    /// The device and aggregate byte limits in force. They start from `limits`
    /// and change at runtime when the desktop user picks a storage limit.
    device_limit: AtomicU64,
    storage_limit: AtomicU64,
    /// Files and folders all roots together may hold, as now in force.
    entry_limit: AtomicU64,
    pub uploads: Arc<Semaphore>,
    admission: tokio::sync::Mutex<()>,
    reserved: Mutex<HashMap<PathBuf, u64>>,
    ledger: Mutex<Ledger>,
    walked: tokio::sync::Notify,
    /// File identities from earlier walks, so a walk opens only new or changed
    /// files instead of every file in the history.
    identities: Arc<Mutex<IdentityCache>>,
}
/// Directory walks cost seconds on a large Windows history (every file is opened
/// for its identity), so a save never waits for one while a measurement exists.
/// Admission decides from the last walk, of any age, plus every active
/// reservation and every write released since that walk began. That total is an
/// upper bound for Writer's own writes; deletions and growth outside Writer
/// (native capture journals, other processes) reach it with the background walk
/// that follows every admission. Only a request this upper bound cannot fit is
/// checked by an exact walk: the budget is then genuinely full, or history was
/// deleted since the last walk. Lock order: `reserved`, then `ledger`, then
/// `extra_roots`.
#[derive(Default)]
struct Ledger {
    /// Every reservation ever released: bytes, and how many.
    released_bytes: u64,
    released: u64,
    walks: u64,
    #[cfg(test)]
    admission_walks: u64,
    samples: HashMap<PathBuf, Sample>,
    refreshing: bool,
    stale: bool,
    /// When the last walk that recorded a measurement began.
    last_walk: Option<Instant>,
}
#[derive(Clone, Copy)]
struct Sample {
    walk: u64,
    bytes: u64,
    entries: usize,
    released_bytes: u64,
    released: u64,
}
#[derive(Clone, Copy)]
struct WalkStart {
    walk: u64,
    released_bytes: u64,
    released: u64,
    at: Instant,
}
impl Ledger {
    fn begin(&mut self) -> WalkStart {
        self.walks += 1;
        self.stale = false;
        WalkStart {
            walk: self.walks,
            released_bytes: self.released_bytes,
            released: self.released,
            at: Instant::now(),
        }
    }
    fn record(&mut self, start: WalkStart, measured: HashMap<PathBuf, (u64, usize)>) {
        self.last_walk = Some(start.at);
        for (path, (bytes, entries)) in measured {
            let sample = Sample {
                walk: start.walk,
                bytes,
                entries,
                released_bytes: start.released_bytes,
                released: start.released,
            };
            let newer = self
                .samples
                .get(&path)
                .is_none_or(|previous| previous.walk < start.walk);
            if newer {
                self.samples.insert(path, sample);
            }
        }
    }
    /// A sample's usage plus everything released since its walk began.
    fn bounded(&self, path: &Path) -> Option<(u64, usize)> {
        let sample = self.samples.get(path)?;
        let released = self.released.saturating_sub(sample.released) as usize;
        Some((
            sample
                .bytes
                .saturating_add(self.released_bytes.saturating_sub(sample.released_bytes)),
            sample.entries.saturating_add(released.saturating_mul(4)),
        ))
    }
}
impl StorageBudget {
    pub fn new(root: PathBuf, limits: Limits) -> Arc<Self> {
        Arc::new(Self {
            root,
            extra_roots: Mutex::new(Vec::new()),
            uploads: Arc::new(Semaphore::new(limits.uploads)),
            device_limit: AtomicU64::new(limits.device_storage_bytes),
            storage_limit: AtomicU64::new(limits.storage_bytes),
            entry_limit: AtomicU64::new(limits.storage_entries as u64),
            limits,
            admission: tokio::sync::Mutex::new(()),
            reserved: Mutex::new(HashMap::new()),
            ledger: Mutex::new(Ledger::default()),
            walked: tokio::sync::Notify::new(),
            identities: Arc::default(),
        })
    }
    pub fn include(self: &Arc<Self>, root: PathBuf) {
        if !root.starts_with(&self.root) {
            let mut roots = self.extra_roots.lock().unwrap();
            if !roots.contains(&root) {
                roots.push(root);
            }
        }
        // Measure once in the background so the first dictation does not walk.
        self.refresh(Duration::ZERO);
    }
    pub async fn reserve(
        self: &Arc<Self>,
        owner: &Path,
        path: PathBuf,
        bytes: u64,
    ) -> Result<Reservation, ApiError> {
        let _guard = self.admission.lock().await;
        if self.admit_cached(owner, &path, bytes)
            || (self.first_walk(owner).await && self.admit_cached(owner, &path, bytes))
        {
            if self.walk_due(owner) {
                self.refresh(SETTLE);
            }
            return Ok(Reservation {
                budget: self.clone(),
                path,
            });
        }
        let extras = self.extra_roots.lock().unwrap().clone();
        let start = {
            let mut ledger = self.ledger.lock().unwrap();
            #[cfg(test)]
            {
                ledger.admission_walks += 1;
            }
            ledger.begin()
        };
        let mut paths = vec![self.root.clone(), owner.to_owned()];
        paths.extend(extras.iter().cloned());
        let measured = measure_cached(paths, &self.identities).await?;
        let (mut used, mut global_entries) = measured[&self.root];
        for root in &extras {
            let (bytes, entries) = measured[root];
            used = used.saturating_add(bytes);
            global_entries = global_entries.saturating_add(entries);
        }
        let (local, entries) = measured[owner];
        let mut reserved = self.reserved.lock().unwrap();
        self.ledger.lock().unwrap().record(start, measured);
        let total: u64 = reserved.values().copied().sum();
        let own: u64 = reserved
            .iter()
            .filter(|(p, _)| p.starts_with(owner))
            .map(|(_, n)| *n)
            .sum();
        // Counting streamed bytes as well as their reservation is conservative.
        if used.saturating_add(total).saturating_add(bytes) > self.storage_limit()
            || local.saturating_add(own).saturating_add(bytes) > self.device_limit()
            || global_entries.saturating_add(reserved.len().saturating_mul(4)) >= self.entry_limit()
            || entries >= self.entry_limit()
        {
            return Err(super::storage_full());
        }
        if reserved.contains_key(&path) {
            return Err(busy(
                "This recording is already uploading; query its ID before retrying.",
            ));
        }
        reserved.insert(path.clone(), bytes);
        Ok(Reservation {
            budget: self.clone(),
            path,
        })
    }
    #[cfg(test)]
    pub(super) fn walks(&self) -> u64 {
        self.ledger.lock().unwrap().walks
    }
    #[cfg(test)]
    pub(super) fn admission_walks(&self) -> u64 {
        self.ledger.lock().unwrap().admission_walks
    }
    #[cfg(test)]
    pub(super) fn refreshing(&self) -> bool {
        self.ledger.lock().unwrap().refreshing
    }
    /// Files whose identity a walk has had to look up (open, on Windows).
    #[cfg(test)]
    pub(super) fn identity_lookups(&self) -> u64 {
        self.identities.lock().unwrap().lookups
    }
    #[cfg(test)]
    pub(super) fn age_last_walk(&self, by: Duration) {
        let mut ledger = self.ledger.lock().unwrap();
        ledger.last_walk = ledger.last_walk.and_then(|at| at.checked_sub(by));
    }
    /// Whether a cached admission should be followed by a background walk:
    /// the last walk is old, or the bound is close enough to a limit that it
    /// should be re-based before a save would have to walk in the foreground.
    fn walk_due(&self, owner: &Path) -> bool {
        let ledger = self.ledger.lock().unwrap();
        if ledger
            .last_walk
            .is_none_or(|at| at.elapsed() >= WALK_INTERVAL)
        {
            return true;
        }
        let extras = self.extra_roots.lock().unwrap().clone();
        let Some((mut used, mut global_entries)) = ledger.bounded(&self.root) else {
            return true;
        };
        for root in &extras {
            let Some((bytes, entries)) = ledger.bounded(root) else {
                return true;
            };
            used = used.saturating_add(bytes);
            global_entries = global_entries.saturating_add(entries);
        }
        let Some((local, entries)) = ledger.bounded(owner) else {
            return true;
        };
        let entry_limit = self.entry_limit() as u64;
        let near = |value: u64, limit: u64, floor: u64| {
            value.saturating_add(headroom(limit, floor)) > limit
        };
        near(used, self.storage_limit(), 256 << 20)
            || near(local, self.device_limit(), 256 << 20)
            || near(global_entries as u64, entry_limit, 2048)
            || near(entries as u64, entry_limit, 2048)
    }
    /// Bytes one owner's saved data may use, as now in force.
    pub(crate) fn device_limit(&self) -> u64 {
        self.device_limit.load(Ordering::Acquire)
    }
    /// Bytes all roots together may use, as now in force.
    pub(crate) fn storage_limit(&self) -> u64 {
        self.storage_limit.load(Ordering::Acquire)
    }
    /// Applies a new device limit to every later admission. On the desktop the
    /// aggregate cap is raised to at least that limit, so a larger choice is
    /// not silently refused by it; a server keeps its configured cap. Lowering
    /// it below usage only makes new writes wait for freed space.
    /// Entries all roots together may hold, as now in force.
    pub(crate) fn entry_limit(&self) -> usize {
        self.entry_limit.load(Ordering::Acquire) as usize
    }
    pub(crate) fn set_device_limit(&self, bytes: u64, desktop: bool) {
        // The entry cap protects a shared server from many tiny files. On a
        // desktop the user's own byte limit is the budget: about eight entries
        // per dictation reached 50,000 after ~6,000 dictations, with half the
        // bytes still free, and every save was then walked and refused. Keep
        // a cap only as a bound on runaway growth, unless one is configured.
        if desktop && std::env::var_os("WRITER_MAX_STORAGE_ENTRIES").is_none() {
            self.entry_limit.store(
                (self.limits.storage_entries as u64).max(DESKTOP_ENTRIES),
                Ordering::Release,
            );
        }
        let aggregate = if desktop {
            self.limits.storage_bytes.max(bytes)
        } else {
            self.limits.storage_bytes
        };
        self.device_limit.store(bytes, Ordering::Release);
        self.storage_limit.store(aggregate, Ordering::Release);
    }
    /// Usage below `owner` from the last walk plus every write released since,
    /// the same upper bound admission uses. Never walks; `None` before the
    /// first walk has finished.
    pub(crate) fn cached_usage(&self, owner: &Path) -> Option<u64> {
        self.ledger
            .lock()
            .unwrap()
            .bounded(owner)
            .map(|(bytes, _)| bytes)
    }
    /// Deletion leaves the cached total too high until the next walk; walk now.
    pub(crate) fn remeasure(self: &Arc<Self>) {
        self.refresh(Duration::ZERO);
    }
    /// Before anything is measured, a save waits for the startup walk that is
    /// already running instead of starting a second walk of the same history.
    /// Returns whether it waited.
    async fn first_walk(&self, owner: &Path) -> bool {
        let walked = self.walked.notified();
        tokio::pin!(walked);
        walked.as_mut().enable();
        {
            let ledger = self.ledger.lock().unwrap();
            let covered =
                owner == self.root || self.extra_roots.lock().unwrap().iter().any(|r| r == owner);
            if !ledger.refreshing || !covered || ledger.samples.contains_key(&self.root) {
                return false;
            }
        }
        walked.await;
        true
    }
    /// Admits from the last walk whenever its upper bound fits every budget.
    /// A first request, a new root or a bound that does not fit walks.
    fn admit_cached(&self, owner: &Path, path: &Path, bytes: u64) -> bool {
        let mut reserved = self.reserved.lock().unwrap();
        if reserved.contains_key(path) {
            return false;
        }
        let ledger = self.ledger.lock().unwrap();
        let extras = self.extra_roots.lock().unwrap().clone();
        let Some((mut used, mut global_entries)) = ledger.bounded(&self.root) else {
            return false;
        };
        for root in &extras {
            let Some((bytes, entries)) = ledger.bounded(root) else {
                return false;
            };
            used = used.saturating_add(bytes);
            global_entries = global_entries.saturating_add(entries);
        }
        let Some((local, entries)) = ledger.bounded(owner) else {
            return false;
        };
        let total: u64 = reserved.values().copied().sum();
        let own: u64 = reserved
            .iter()
            .filter(|(p, _)| p.starts_with(owner))
            .map(|(_, n)| *n)
            .sum();
        // The same checks as the exact path below, against the upper bound.
        let fits = used.saturating_add(total).saturating_add(bytes) <= self.storage_limit()
            && local.saturating_add(own).saturating_add(bytes) <= self.device_limit()
            && global_entries.saturating_add(reserved.len().saturating_add(1).saturating_mul(4))
                < self.entry_limit()
            && entries < self.entry_limit();
        if fits {
            reserved.insert(path.to_owned(), bytes);
        }
        fits
    }
    /// One background walk at a time; a request during a walk queues one more.
    fn refresh(self: &Arc<Self>, delay: Duration) {
        let Ok(runtime) = tokio::runtime::Handle::try_current() else {
            return;
        };
        {
            let mut ledger = self.ledger.lock().unwrap();
            if ledger.refreshing {
                ledger.stale = true;
                return;
            }
            ledger.refreshing = true;
        }
        let budget: Weak<Self> = Arc::downgrade(self);
        runtime.spawn(async move {
            let mut delay = delay;
            loop {
                tokio::time::sleep(delay).await;
                delay = SETTLE;
                let Some(budget) = budget.upgrade() else {
                    return;
                };
                let (start, mut paths) = {
                    let mut ledger = budget.ledger.lock().unwrap();
                    let paths: Vec<PathBuf> = ledger.samples.keys().cloned().collect();
                    (ledger.begin(), paths)
                };
                paths.push(budget.root.clone());
                paths.extend(budget.extra_roots.lock().unwrap().iter().cloned());
                let measured = measure_cached(paths, &budget.identities).await;
                let mut ledger = budget.ledger.lock().unwrap();
                if let Ok(measured) = measured {
                    ledger.record(start, measured);
                }
                budget.walked.notify_waiters();
                if !ledger.stale {
                    ledger.refreshing = false;
                    return;
                }
            }
        });
    }
}
pub(crate) struct Reservation {
    budget: Arc<StorageBudget>,
    path: PathBuf,
}
impl Drop for Reservation {
    fn drop(&mut self) {
        let mut reserved = self.budget.reserved.lock().unwrap();
        if let Some(bytes) = reserved.remove(&self.path) {
            let mut ledger = self.budget.ledger.lock().unwrap();
            ledger.released_bytes = ledger.released_bytes.saturating_add(bytes);
            ledger.released = ledger.released.saturating_add(1);
        }
    }
}
/// Bytes and entries below each path, in one pass: a path inside another is
/// counted while its ancestor is walked. No symlink traversal. Include sidecars,
/// tombstones and incomplete writes.
#[cfg(test)]
pub(super) async fn measure(
    paths: Vec<PathBuf>,
) -> Result<HashMap<PathBuf, (u64, usize)>, ApiError> {
    Ok(measure_detail(paths, None, IdentityCache::default())
        .await?
        .0)
}
/// The same walk, reusing identities a previous walk looked up for files that
/// have not changed since. Only new or changed files are opened.
async fn measure_cached(
    paths: Vec<PathBuf>,
    cache: &Arc<Mutex<IdentityCache>>,
) -> Result<HashMap<PathBuf, (u64, usize)>, ApiError> {
    // A walk running at the same time starts from an empty cache rather than
    // waiting; whichever finishes last leaves its identities for the next.
    let previous = IdentityCache {
        files: std::mem::take(&mut cache.lock().unwrap().files),
        lookups: 0,
        linked_names_only: true,
    };
    let (measured, _, current) = measure_detail(paths, None, previous).await?;
    let mut shared = cache.lock().unwrap();
    shared.files = current.files;
    shared.lookups = shared.lookups.saturating_add(current.lookups);
    Ok(measured)
}
/// File identity by path, valid while the file's size and times are unchanged.
#[derive(Default)]
pub(super) struct IdentityCache {
    files: HashMap<PathBuf, Known>,
    /// How many identities were looked up rather than reused.
    lookups: u64,
    /// Look up only files Writer itself may hard-link into a quota root: the
    /// audio a native import links into history. Any other name counts as its
    /// own bytes, which is what it is. On Windows a lookup opens the file, so
    /// this keeps a walk from opening every metadata file in the history.
    linked_names_only: bool,
}
/// Names `recordings::disk` links from a native journal into history.
const LINKED_NAMES: [&str; 3] = ["audio", "audio.wav", "prepared.pcm"];
struct Known {
    bytes: u64,
    modified: Option<SystemTime>,
    created: Option<SystemTime>,
    identity: Option<file_identity::Identity>,
}
impl IdentityCache {
    fn identity(
        &mut self,
        previous: &mut HashMap<PathBuf, Known>,
        path: &Path,
        metadata: &std::fs::Metadata,
    ) -> Option<file_identity::Identity> {
        if self.linked_names_only
            && !path
                .file_name()
                .and_then(|name| name.to_str())
                .is_some_and(|name| LINKED_NAMES.contains(&name))
        {
            return None;
        }
        let (bytes, modified, created) = (
            metadata.len(),
            metadata.modified().ok(),
            metadata.created().ok(),
        );
        let known = match previous.remove(path) {
            Some(known)
                if known.bytes == bytes
                    && known.modified == modified
                    && known.created == created
                    && modified.is_some() =>
            {
                known
            }
            _ => {
                self.lookups = self.lookups.saturating_add(1);
                Known {
                    bytes,
                    modified,
                    created,
                    identity: file_identity::get(path, metadata),
                }
            }
        };
        let identity = known.identity;
        self.files.insert(path.to_owned(), known);
        identity
    }
}
/// Read-only desktop usage, using the same file identity rules as admission.
pub(crate) async fn usage(
    data: PathBuf,
    models: PathBuf,
    state: PathBuf,
) -> Result<(u64, u64, u64, u64), ApiError> {
    let (totals, audio, _) = measure_detail(
        vec![data.clone(), models.clone(), state.clone()],
        Some(data.clone()),
        IdentityCache::default(),
    )
    .await?;
    Ok((totals[&data].0, audio, totals[&models].0, totals[&state].0))
}
type Measured = (HashMap<PathBuf, (u64, usize)>, u64, IdentityCache);
async fn measure_detail(
    paths: Vec<PathBuf>,
    audio_root: Option<PathBuf>,
    previous: IdentityCache,
) -> Result<Measured, ApiError> {
    tokio::task::spawn_blocking(move || {
        let mut cache = IdentityCache {
            linked_names_only: previous.linked_names_only,
            ..Default::default()
        };
        let mut previous = previous.files;
        let mut audio_bytes = 0_u64;
        let mut audio_seen = HashMap::<file_identity::Identity, u64>::new();
        let paths: BTreeSet<PathBuf> = paths.into_iter().collect();
        let mut totals: HashMap<PathBuf, (u64, usize)> =
            paths.iter().map(|p| (p.clone(), (0, 0))).collect();
        // Native import links the journal's WAV/PCM into the API history. Those
        // names consume entries, but their shared bytes consume storage once.
        // Keep identities per quota root: each owner's allowance remains independent.
        let mut seen: HashMap<PathBuf, HashMap<file_identity::Identity, u64>> =
            paths.iter().map(|p| (p.clone(), HashMap::new())).collect();
        let tops = paths
            .iter()
            .filter(|p| !paths.iter().any(|q| q != *p && p.starts_with(q)));
        for top in tops {
            let mut stack = vec![top.clone()];
            while let Some(path) = stack.pop() {
                let dir = match std::fs::read_dir(&path) {
                    Ok(dir) => dir,
                    Err(e) if e.kind() == std::io::ErrorKind::NotFound => continue,
                    Err(e) => return Err(storage(e)),
                };
                for entry in dir {
                    let entry = entry.map_err(storage)?;
                    let kind = entry.file_type().map_err(storage)?;
                    let path = entry.path();
                    let mut bytes = 0;
                    let mut identity = None;
                    if kind.is_dir() {
                        stack.push(path.clone());
                    } else if kind.is_file() {
                        match entry.metadata() {
                            Ok(m) => {
                                bytes = m.len();
                                identity = cache.identity(&mut previous, &path, &m);
                            }
                            Err(e) if e.kind() == std::io::ErrorKind::NotFound => {}
                            Err(e) => return Err(storage(e)),
                        }
                    }
                    if audio_root.as_ref().is_some_and(|root| {
                        path.strip_prefix(root).ok().is_some_and(|relative| {
                            let parts: Vec<_> = relative.components().collect();
                            parts.len() == 3
                                && matches!(
                                    parts[0].as_os_str().to_str(),
                                    Some("recordings" | "native-recordings")
                                )
                                && matches!(
                                    parts[2].as_os_str().to_str(),
                                    Some("audio" | "audio.wav" | "prepared.pcm")
                                )
                        })
                    }) {
                        let added = if let Some(id) = identity {
                            let previous = audio_seen.entry(id).or_default();
                            let added = bytes.saturating_sub(*previous);
                            *previous = (*previous).max(bytes);
                            added
                        } else {
                            bytes
                        };
                        audio_bytes = audio_bytes.saturating_add(added);
                    }
                    for (root, total) in totals.iter_mut() {
                        // A nested path's own directory belongs to its parent.
                        if path.starts_with(root) && path != *root {
                            let added = if let Some(identity) = identity {
                                let previous =
                                    seen.get_mut(root).unwrap().entry(identity).or_default();
                                // Capture can grow during a walk. Retain the largest
                                // observed size rather than depending on traversal order.
                                let added = bytes.saturating_sub(*previous);
                                *previous = (*previous).max(bytes);
                                added
                            } else {
                                bytes
                            };
                            total.0 = total.0.saturating_add(added);
                            total.1 = total.1.saturating_add(1);
                        }
                    }
                }
            }
        }
        Ok((totals, audio_bytes, cache))
    })
    .await
    .map_err(storage)?
}
