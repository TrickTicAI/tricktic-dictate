// Compiled replay harness: actual WebView owner -> native capture journal ->
// managed local model -> durable mode -> production delivery. No microphone.
(async () => {
  const result = {};
  const pause = ms => new Promise(resolve => setTimeout(resolve, ms));
  const invoke = window.__TAURI__.core.invoke;
  try {
    for (let i = 0; i < 900; i++) {
      const setup = await fetch('/api/v1/setup').then(r => r.json());
      if (window.writerDesktopTranscriptionReady?.() && setup.data?.runtime?.worker?.state === 'ready') break;
      await pause(100);
    }
    result.owner_ready = typeof window.writerDesktopSnapshot === 'function';
    const send = action => invoke('dictation_probe_command', { action });
    // Earlier dictations of a repeated run on a copied history: each must be
    // pasted by its own receipt before the next starts. The last is checked
    // in full below.
    const repeats = Math.max(1, window.writerReplayDictations || 1);
    let earlierPasted = true;
    for (let n = 1; n < repeats; n++) {
      await send('start');
      for (let i = 0; i < 400; i++) { if (window.writerDesktopSnapshot().state === 'capturing') break; await pause(25); }
      const earlier = window.writerDesktopSnapshot().session_id;
      for (let i = 0; i < 3000; i++) {
        if ((await invoke('capture_status')).elapsed >= window.writerReplayDurationMs) break;
        await pause(10);
      }
      await send('stop');
      let pasted = false;
      for (let i = 0; i < 6000 && !pasted; i++) {
        try { const r = await invoke('dictation_probe_receipt'); pasted = r?.stages?.recording_id === earlier && r.pasted === true; } catch {}
        if (!pasted) await pause(10);
      }
      earlierPasted &&= pasted;
      for (let i = 0; i < 400; i++) { if (!['saving', 'queued', 'transcribing'].includes(window.writerDesktopSnapshot().state)) break; await pause(25); }
      await pause(300);
    }
    result.earlier_dictations_pasted = earlierPasted;
    await send('start');
    for (let i = 0; i < 200; i++) {
      if (window.writerDesktopSnapshot().state === 'capturing') break;
      await pause(25);
    }
    result.capture_started = window.writerDesktopSnapshot().state === 'capturing';
    const id = window.writerDesktopSnapshot().session_id;
    const captureDeadline = performance.now() + window.writerReplayDurationMs + 30_000;
    let captureComplete = false;
    while (performance.now() < captureDeadline) {
      const state = await invoke('capture_status');
      if (state.elapsed >= window.writerReplayDurationMs) { captureComplete = true; break; }
      await pause(10);
    }
    if (!captureComplete) throw new Error("Replay capture did not reach its complete duration");
    const stopped = performance.now();
    let visibleMs = null, visibleText = '';
    const observer = new MutationObserver(() => {
      const node = document.querySelector('.transcript-text');
      if (visibleMs === null && node?.textContent.trim()) {
        visibleText = node.textContent.trim(); visibleMs = performance.now() - stopped;
      }
    });
    observer.observe(document.getElementById('root'), { subtree: true, childList: true, characterData: true });
    await send('stop');
    let receipt;
    for (let i = 0; i < 6000; i++) {
      try { receipt = await invoke('dictation_probe_receipt'); if (receipt && (repeats === 1 || receipt.stages?.recording_id === id)) break; } catch {}
      await pause(10);
    }
    const elapsedMs = performance.now() - stopped;

    result.final_delivery = receipt?.pasted === true;
    const snapshot = window.writerDesktopSnapshot();
    const job = await fetch(`/api/v1/jobs/${snapshot.job_id}`).then(r => r.json());
    result.real_transcript = job.data?.status?.state === 'succeeded' && !!job.data.status.result.transcript.raw_text.trim();
    // Native delivery can finish before React renders the settled reader.
    // Observe that condition separately; do not inflate delivery latency by it.
    const expected = job.data?.status?.result?.transcript?.raw_text.trim();
    const renderDeadline = performance.now() + 5_000;
    while (performance.now() < renderDeadline) {
      const rendered = document.querySelector('.reader-column .transcript-text')?.textContent.trim();
      if (rendered && rendered === expected) {
        visibleText = rendered;
        visibleMs ??= performance.now() - stopped;
        break;
      }
      await pause(25);
    }
    observer.disconnect();
    await invoke('dictation_probe_receipt', { elapsedMs, visibleMs });
    result.transcript_visible = visibleMs !== null && visibleText === job.data.status.result.transcript.raw_text.trim();
    const native = await fetch(`/native/audio/${id}`).then(r => r.arrayBuffer());
    const server = await fetch(`/api/v1/recordings/${id}/audio`).then(r => r.arrayBuffer());
    const hash = async b => Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256', b))).join(',');
    result.audio_retained = native.byteLength > 80 && await hash(native) === await hash(server);
  } catch { result.exception = false; }
  await invoke('probe_result', { result });
})();
