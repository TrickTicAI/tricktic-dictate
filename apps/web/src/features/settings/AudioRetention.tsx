import { useEffect, useState } from 'react';
import { invoke, listen } from '../desktop-session/runtime/native';
import { Row, Toggle } from './controls';
import { size } from './storageBudget';

interface LastRun { at_ms: number; before_ms: number; recordings: number; bytes: number; remaining: number; outcome: 'complete' | 'paused' | 'failed'; message?: string }
interface Retention { enabled: boolean; days: number; last_run: LastRun | null }
/** What the shell reports: the choice, or why it could not be read. */
export interface RetentionView { retention: Retention | null; error: string | null; default_days: number; max_days: number }
export const AGE_CHOICES = [7, 14, 30, 60, 90, 180, 365];

const dictations = (n: number) => `${n.toLocaleString()} dictation${n === 1 ? '' : 's'}`;

/** What the last automatic pass did, in one sentence. */
export function lastRunText(run: LastRun | null): string {
  if (!run) return 'Has not run yet. The first cleanup runs a few minutes after the app starts.';
  const when = new Date(run.at_ms).toLocaleString();
  const removed = run.recordings === 0 ? 'nothing was deleted' : `deleted the audio of ${dictations(run.recordings)} (about ${size(run.bytes)})`;
  if (run.outcome === 'paused') return `Last run ${when}: ${removed}, then paused for a dictation. ${dictations(run.remaining)} wait for the next run.`;
  if (run.outcome === 'failed') return `Last run ${when}: ${removed}, then stopped: ${(run.message ?? 'cleanup failed').replace(/[.\s]+$/, '')}. It tries again later.`;
  return run.recordings === 0 ? `Last run ${when}: no audio was old enough to delete.` : `Last run ${when}: ${removed}.`;
}

/*
 * Automatic cleanup of old audio, on by default after 30 days. Only audio is
 * deleted; transcripts and history stay. The shell runs it in the background
 * a few minutes after launch and every few hours, never while dictating, and
 * a change here applies from the next run: nothing is deleted on the click.
 */
export function AudioRetention() {
  const [view, setView] = useState<RetentionView>();
  const [custom, setCustom] = useState(false);
  const [draft, setDraft] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  useEffect(() => {
    let unlisten: (() => void) | undefined;
    let gone = false;
    invoke<RetentionView | undefined>('audio_retention_get').then((value) => {
      if (!value || gone) return;
      setView(value);
      if (value.retention && !AGE_CHOICES.includes(value.retention.days)) { setCustom(true); setDraft(String(value.retention.days)); }
    }).catch(() => setError('The automatic cleanup setting could not be read.'));
    // A run that finishes while Settings is open updates the line below.
    try {
      void listen<RetentionView>('writer-audio-retention', (value) => setView(value))
        .then((stop) => { if (gone) stop(); else unlisten = stop; }).catch(() => {});
    } catch { /* No native events: the line updates the next time Settings opens. */ }
    return () => { gone = true; unlisten?.(); };
  }, []);
  if (!view) return error ? <p className="notice alert" role="alert">{error}</p> : null;

  const retention = view.retention;
  const enabled = retention?.enabled ?? false;
  const days = retention?.days ?? view.default_days;
  async function save(next: { enabled: boolean; days: number }) {
    setBusy(true); setError('');
    try { setView(await invoke<RetentionView>('audio_retention_set', next)); }
    catch (cause) { setError(typeof cause === 'string' ? cause : 'The automatic cleanup setting could not be saved. Try again.'); }
    finally { setBusy(false); }
  }
  const typed = Number(draft);
  const validDraft = /^\d+$/.test(draft.trim()) && typed >= 1 && typed <= view.max_days;

  return (
    <div className="storage-free">
      <Row title="Delete old audio automatically"
        detail={`Deletes the recorded audio of dictations older than ${days} days. Transcripts, polished text and their history stay. Audio from today, and of dictations that failed or are still being transcribed, is kept. It never runs while you dictate.`}>
        <Toggle label="Delete old audio automatically" checked={enabled} disabled={busy} onChange={(on) => void save({ enabled: on, days })} />
      </Row>
      <div className="storage-choice">
        <span id="audio-retention-age">Older than</span>
        <div className={`segmented${enabled ? '' : ' disabled'}`} role="group" aria-labelledby="audio-retention-age">
          {AGE_CHOICES.map((choice) => (
            <button key={choice} type="button" aria-pressed={!custom && days === choice} disabled={!enabled || busy}
              onClick={() => { setCustom(false); if (days !== choice) void save({ enabled, days: choice }); }}>
              {choice} days{choice === view.default_days ? ' (default)' : ''}
            </button>
          ))}
          <button type="button" aria-pressed={custom} disabled={!enabled || busy} onClick={() => { setCustom(true); setDraft(String(days)); }}>Custom</button>
        </div>
      </div>
      {custom && enabled && (
        <form className="storage-choice" onSubmit={(event) => { event.preventDefault(); if (validDraft) void save({ enabled, days: typed }); }}>
          <label htmlFor="audio-retention-custom">Custom age</label>
          <input id="audio-retention-custom" type="number" min={1} max={view.max_days} step={1} inputMode="numeric" value={draft} disabled={busy}
            onChange={(event) => setDraft(event.target.value)} aria-describedby="audio-retention-unit" />
          <span id="audio-retention-unit">days</span>
          <button type="submit" className="button" disabled={busy || !validDraft || typed === days}>Set age</button>
        </form>
      )}
      {!enabled && <p className="storage-note">Automatic cleanup is off. Old audio stays until you delete it below.</p>}
      {(enabled || retention?.last_run) && <p className="storage-note">{lastRunText(retention?.last_run ?? null)}</p>}
      {view.error && <p className="notice alert" role="alert">{view.error}</p>}
      {error && <p className="notice alert" role="alert">{error}</p>}
    </div>
  );
}
