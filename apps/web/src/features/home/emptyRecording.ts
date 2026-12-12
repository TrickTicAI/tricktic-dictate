import type { Job } from '@metrix-writer/contracts';

/** The microphone sent no sound: the recording is silence from start to end. */
export const SILENT_RECORDING = 'silent_recording';
/** The recording has sound, but no words were heard in it. */
export const NO_SPEECH = 'no_speech';

export type EmptyOutcome = typeof SILENT_RECORDING | typeof NO_SPEECH;

/**
 * A dictation that ended with nothing to transcribe. Neither is a fault: the
 * audio is kept, and they read as a calm notice rather than a failure.
 */
export function emptyOutcome(code: string | null | undefined): EmptyOutcome | null {
  return code === SILENT_RECORDING || code === NO_SPEECH ? code : null;
}

export const emptyOutcomeOfJob = (job: Job | undefined | null): EmptyOutcome | null =>
  job?.status.state === 'failed' ? emptyOutcome(job.status.error.code) : null;

/** A silent recording cannot change on a retry; one without words can, with another model. */
export const retryHelps = (outcome: EmptyOutcome | null) => outcome !== SILENT_RECORDING;

export const EMPTY_TITLE: Record<EmptyOutcome, string> = {
  [SILENT_RECORDING]: 'No sound from your microphone',
  [NO_SPEECH]: 'No speech heard',
};

/** The short form for a history row or the dock. */
export const EMPTY_SHORT: Record<EmptyOutcome, string> = {
  [SILENT_RECORDING]: 'No sound from the microphone',
  [NO_SPEECH]: 'No speech heard',
};

export function emptyDetail(outcome: EmptyOutcome, duration: string, microphone?: string | null): string {
  if (outcome === SILENT_RECORDING) {
    const from = microphone ? ` from ${microphone}` : '';
    return `Your ${duration} recording${from} is silent — the microphone sent no sound. This can happen while a wireless headset is still waking up. Check your microphone and dictate again.`;
  }
  return `Your ${duration} recording has sound, but no words were heard in it. Nothing went wrong — dictate again when you are ready.`;
}
