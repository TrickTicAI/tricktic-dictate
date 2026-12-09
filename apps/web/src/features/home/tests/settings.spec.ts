import { expect, test } from '@playwright/test';
test.beforeEach(async ({ page }) => {
  await page.route('http://tauri.localhost/**', async route => {
    const response = await route.fetch({ url: route.request().url().replace('http://tauri.localhost', 'http://127.0.0.1:15193') });
    await route.fulfill({ response });
  });
  await page.addInitScript(() => {
    Object.defineProperty(navigator, 'platform', { value: 'Win32', configurable: true });
    const calls: { command: string; args: unknown }[] = [];
    Object.assign(window, { writerCanDeleteHistory: () => !sessionStorage.getItem('busyOwner'), nativeFixture: calls, __TAURI__: { core: { invoke: async (command: string, args: { settings?: unknown; changed?: string }) => {
      calls.push({ command, args });
      if (command === 'data_location') return { root: 'C:\\WriterData' };
      const limitGb = Number(sessionStorage.getItem('limitGb') || 5);
      if (command === 'storage_status') return { data_bytes: 3 * 1024 ** 3, data_limit_bytes: limitGb * 1024 ** 3, audio_bytes: 3 * 1024 ** 3 - 1024 ** 2, state_bytes: 1024 ** 2, models_bytes: 2 * 1024 ** 3,
        ...JSON.parse(sessionStorage.getItem('usage') || '{}') };
      const limit = () => ({ limit_bytes: Number(sessionStorage.getItem('limitGb') || 5) * 1024 ** 3, default_bytes: 5 * 1024 ** 3,
        fixed_by_environment: !!sessionStorage.getItem('limitFixed'), free_bytes: Number(sessionStorage.getItem('freeGb') || 400) * 1024 ** 3 });
      if (command === 'storage_limit') return limit();
      if (command === 'storage_limit_set') { sessionStorage.setItem('limitGb', String((args as unknown as { gigabytes: number }).gigabytes)); return limit(); }
      if (command === 'storage_preview' && sessionStorage.getItem('slowReview')) {
        return new Promise((_, reject) => Object.assign(window, { cancelReviewFixture: () => reject('Review canceled.') }));
      }
      if (command === 'storage_preview' && sessionStorage.getItem('failReview')) throw 'Saved recordings unavailable.';
      if (command === 'storage_preview_cancel') { (window as unknown as { cancelReviewFixture?: () => void }).cancelReviewFixture?.(); return; }
      if (command === 'storage_preview') return { id: 'confirmed-preview', recordings: 2, jobs: 3, history: (args as unknown as { history: boolean }).history, before_ms: (args as unknown as { beforeMs: number | null }).beforeMs };
      if (command === 'storage_clear') {
        if (!sessionStorage.getItem('allowDelete')) throw 'Wait for transcription to finish before clearing storage.';
        return { recording_ids: ['old-recording'], history: sessionStorage.getItem('deleteText') === 'yes' };
      }
      if (command === 'history_delete') {
        if (sessionStorage.getItem('allowDelete')) return { deleted_recordings: 1, deleted_jobs: 1 };
        throw 'Stop recording before deleting history.';
      }
      const retention = () => JSON.parse(sessionStorage.getItem('retention') || '{"enabled":true,"days":30,"last_run":null}');
      if (command === 'audio_retention_get') return { retention: retention(), error: null, default_days: 30, max_days: 3650 };
      if (command === 'audio_retention_set') {
        const next = { ...retention(), ...(args as unknown as { enabled: boolean; days: number }) };
        sessionStorage.setItem('retention', JSON.stringify(next));
        return { retention: next, error: null, default_days: 30, max_days: 3650 };
      }
      if (command === 'history_resume' && sessionStorage.getItem('failResume')) throw 'Resume unavailable';
      if (command === 'system_settings_get') return JSON.parse(sessionStorage.getItem('system') || '{"launch_at_login":false,"sounds":false,"duck_audio":false}');
      if (command === 'system_settings_save') { if (sessionStorage.getItem('refuseLogin')) throw 'Approve TrickTic Dictate in Login Items.'; sessionStorage.setItem('system', JSON.stringify(args.settings)); return; }
    } } } });
  });
});
const nativeCalls = (page: import('@playwright/test').Page) =>
  page.evaluate(() => (window as unknown as { nativeFixture: { command: string; args: { beforeMs: number | null; history: boolean } }[] }).nativeFixture);
/** Picks what to delete and from when in Free up space, then asks to review it. */
async function choose(page: import('@playwright/test').Page, what: 'Audio only' | 'Audio and transcripts', from: 'Before today' | 'Every dictation') {
  await page.getByRole('group', { name: 'What to delete' }).getByRole('button', { name: what, exact: true }).click();
  await page.getByRole('group', { name: 'From' }).getByRole('button', { name: from, exact: true }).click();
  await page.getByRole('button', { name: 'Review what will be deleted…' }).click();
}

test('storage warns past 90% of the limit and says when it is full', async ({ page }) => {
  await page.goto('http://tauri.localhost/src/features/home/tests/settings.html');
  await expect(page.getByText('uses 3.0 GB of its 5.0 GB limit', { exact: false })).toBeVisible();
  await expect(page.getByRole('alert')).toHaveCount(0);
  await page.evaluate(() => sessionStorage.setItem('usage', JSON.stringify({ data_bytes: 4.6 * 1024 ** 3, audio_bytes: 4.5 * 1024 ** 3 })));
  await page.reload();
  await expect(page.getByRole('alert')).toHaveText('Storage is almost full: 4.6 GB of 5.0 GB used. At the limit, new dictations can’t be transcribed. Free space below.');
  await page.evaluate(() => sessionStorage.setItem('usage', JSON.stringify({ data_bytes: 5 * 1024 ** 3, audio_bytes: 4.9 * 1024 ** 3 })));
  await page.reload();
  await expect(page.getByRole('alert')).toHaveText('Storage is full: 5.0 GB of 5.0 GB used. New dictations can’t be transcribed until you free space below.');
});

test('the storage limit applies a choice at once and accepts a whole custom number of GB', async ({ page }) => {
  await page.goto('http://tauri.localhost/src/features/home/tests/settings.html');
  const limit = page.getByRole('group', { name: 'Storage limit' });
  await expect(limit.getByRole('button', { name: '5 GB (default)' })).toHaveAttribute('aria-pressed', 'true');
  await expect(page.getByText('3.0 GB of 5.0 GB used.', { exact: true })).toBeVisible();

  await limit.getByRole('button', { name: '10 GB', exact: true }).click();
  await expect(limit.getByRole('button', { name: '10 GB', exact: true })).toHaveAttribute('aria-pressed', 'true');
  await expect(page.getByText('3.0 GB of 10.0 GB used.', { exact: true })).toBeVisible();
  await expect(page.getByText('uses 3.0 GB of its 10.0 GB limit', { exact: false })).toBeVisible();
  expect((await nativeCalls(page)).filter((call) => call.command === 'storage_limit_set').map((call) => call.args)).toEqual([{ gigabytes: 10 }]);

  // Custom: whole GB from 1 up. Below what is saved, storage simply reads as full.
  await limit.getByRole('button', { name: 'Custom' }).click();
  const custom = page.getByLabel('Custom limit');
  const set = page.getByRole('button', { name: 'Set limit' });
  for (const bad of ['0', '2.5', '']) { await custom.fill(bad); await expect(set).toBeDisabled(); }
  await custom.fill('2');
  await set.click();
  await expect(page.getByText('3.0 GB of 2.0 GB used.', { exact: true })).toBeVisible();
  await expect(page.getByText('This is below what is already saved, so storage reads as full until you free space. Nothing is deleted.')).toBeVisible();
  await expect(page.getByRole('alert')).toHaveText('Storage is full: 2.0 GB of 2.0 GB used. New dictations can’t be transcribed until you free space below.');

  // It is kept: Settings opens on the saved choice.
  await page.reload();
  await expect(page.getByRole('group', { name: 'Storage limit' }).getByRole('button', { name: 'Custom' })).toHaveAttribute('aria-pressed', 'true');
  await expect(page.getByLabel('Custom limit')).toHaveValue('2');
});

test('a limit beyond the free disk space warns but is still applied', async ({ page }) => {
  await page.goto('http://tauri.localhost/src/features/home/tests/settings.html');
  await page.evaluate(() => sessionStorage.setItem('freeGb', '40'));
  await page.reload();
  const limit = page.getByRole('group', { name: 'Storage limit' });
  await limit.getByRole('button', { name: '20 GB', exact: true }).click();
  await expect(page.getByText('free, so it may fill up', { exact: false })).toHaveCount(0);
  await limit.getByRole('button', { name: '50 GB', exact: true }).click();
  await expect(limit.getByRole('button', { name: '50 GB', exact: true })).toHaveAttribute('aria-pressed', 'true');
  await expect(page.getByRole('status').filter({ hasText: 'free' })).toHaveText('This drive has only 40.0 GB free, so it may fill up before this limit.');
});

test('a limit set in the environment is shown read-only', async ({ page }) => {
  await page.goto('http://tauri.localhost/src/features/home/tests/settings.html');
  await page.evaluate(() => { sessionStorage.setItem('limitFixed', '1'); sessionStorage.setItem('limitGb', '8'); });
  await page.reload();
  const limit = page.getByRole('group', { name: 'Storage limit' });
  await expect(page.getByText('3.0 GB of 8.0 GB used.', { exact: true })).toBeVisible();
  await expect(page.getByText('Set by WRITER_DEVICE_STORAGE_BYTES on this computer, so it can’t be changed here.')).toBeVisible();
  for (const name of ['5 GB (default)', '10 GB', '100 GB', 'Custom']) await expect(limit.getByRole('button', { name, exact: true })).toBeDisabled();
  await expect(page.getByLabel('Custom limit')).toHaveCount(0);
});

test('automatic audio cleanup is on after 30 days by default, adjustable, can be turned off and says what it removed', async ({ page }) => {
  await page.goto('http://tauri.localhost/src/features/home/tests/settings.html');
  const toggle = page.getByRole('switch', { name: 'Delete old audio automatically' });
  const age = page.getByRole('group', { name: 'Older than' });
  await expect(toggle).toHaveAttribute('aria-checked', 'true');
  await expect(age.getByRole('button', { name: '30 days (default)' })).toHaveAttribute('aria-pressed', 'true');
  await expect(page.getByText('Deletes the recorded audio of dictations older than 30 days. Transcripts, polished text and their history stay.', { exact: false })).toBeVisible();
  await expect(page.getByText('Has not run yet.', { exact: false })).toBeVisible();

  await age.getByRole('button', { name: '60 days', exact: true }).click();
  await expect(age.getByRole('button', { name: '60 days', exact: true })).toHaveAttribute('aria-pressed', 'true');
  await expect(page.getByText('older than 60 days', { exact: false })).toBeVisible();

  // Custom: whole days from 1 to 3650.
  await age.getByRole('button', { name: 'Custom' }).click();
  const custom = page.getByLabel('Custom age');
  const set = page.getByRole('button', { name: 'Set age' });
  for (const bad of ['0', '2.5', '3651', '']) { await custom.fill(bad); await expect(set).toBeDisabled(); }
  await custom.fill('45');
  await set.click();
  await expect(page.getByText('older than 45 days', { exact: false })).toBeVisible();

  // Off: the age is kept but cannot be changed until it is on again.
  await toggle.click();
  await expect(toggle).toHaveAttribute('aria-checked', 'false');
  await expect(page.getByText('Automatic cleanup is off. Old audio stays until you delete it below.')).toBeVisible();
  for (const name of ['7 days', '30 days (default)', 'Custom']) await expect(age.getByRole('button', { name, exact: true })).toBeDisabled();
  const calls = await nativeCalls(page);
  expect(calls.filter((call) => call.command === 'audio_retention_set').map((call) => call.args)).toEqual([
    { enabled: true, days: 60 }, { enabled: true, days: 45 }, { enabled: false, days: 45 },
  ]);
  // A change only saves the choice: nothing is reviewed or deleted on the click.
  expect(calls.some((call) => ['storage_preview', 'storage_clear', 'history_delete'].includes(call.command))).toBe(false);
  await page.reload();
  await expect(page.getByRole('switch', { name: 'Delete old audio automatically' })).toHaveAttribute('aria-checked', 'false');
  await expect(page.getByLabel('Custom age')).toHaveCount(0);
  await expect(page.getByRole('alert')).toHaveCount(0);
});

test('automatic audio cleanup shows when it last ran and what it removed', async ({ page }) => {
  await page.goto('http://tauri.localhost/src/features/home/tests/settings.html');
  const run = (last_run: object) => page.evaluate((value) => sessionStorage.setItem('retention', JSON.stringify({ enabled: true, days: 30, last_run: value })), last_run);
  const at_ms = new Date(2026, 11, 9, 17, 5).getTime();
  const when = await page.evaluate((ms) => new Date(ms).toLocaleString(), at_ms);
  await run({ at_ms, before_ms: at_ms - 30 * 86_400_000, recordings: 4812, bytes: 1.4 * 1024 ** 3, remaining: 0, outcome: 'complete' });
  await page.reload();
  await expect(page.getByText(`Last run ${when}: deleted the audio of 4,812 dictations (about 1.4 GB).`)).toBeVisible();
  await run({ at_ms, before_ms: at_ms, recordings: 0, bytes: 0, remaining: 0, outcome: 'complete' });
  await page.reload();
  await expect(page.getByText(`Last run ${when}: no audio was old enough to delete.`)).toBeVisible();
  await run({ at_ms, before_ms: at_ms, recordings: 50, bytes: 5 * 1024 ** 2, remaining: 120, outcome: 'paused' });
  await page.reload();
  await expect(page.getByText(`Last run ${when}: deleted the audio of 50 dictations (about 5.0 MB), then paused for a dictation. 120 dictations wait for the next run.`)).toBeVisible();
  await run({ at_ms, before_ms: at_ms, recordings: 0, bytes: 0, remaining: 3, outcome: 'failed', message: 'An upload is active; retry deletion later.' });
  await page.reload();
  await expect(page.getByText(`Last run ${when}: nothing was deleted, then stopped: An upload is active; retry deletion later. It tries again later.`)).toBeVisible();
});

test('a running storage review says so, can be canceled and never leaves the panel stuck', async ({ page }) => {
  await page.goto('http://tauri.localhost/src/features/home/tests/settings.html');
  await page.evaluate(() => sessionStorage.setItem('slowReview', 'yes'));
  await choose(page, 'Audio only', 'Before today');
  await expect(page.getByRole('status').getByText('Reviewing saved dictations… You can keep dictating meanwhile.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Review what will be deleted…' })).toHaveCount(0);
  await page.getByRole('button', { name: 'Cancel review' }).click();
  await expect(page.getByRole('button', { name: 'Review what will be deleted…' })).toBeEnabled();
  await expect(page.getByRole('alert')).toHaveCount(0);
  expect((await nativeCalls(page)).some((call) => call.command === 'storage_preview_cancel')).toBe(true);
  // A failed review reports why and offers the review again.
  await page.evaluate(() => { sessionStorage.removeItem('slowReview'); sessionStorage.setItem('failReview', 'yes'); });
  await page.getByRole('button', { name: 'Review what will be deleted…' }).click();
  await expect(page.getByRole('alert')).toHaveText('Saved recordings unavailable.');
  await expect(page.getByRole('button', { name: 'Review what will be deleted…' })).toBeEnabled();
  await expect(page.getByRole('button', { name: 'Cancel review' })).toHaveCount(0);
});

test('storage shows what takes the space and reviews a deletion from local midnight first', async ({ page }) => {
  await page.goto('http://tauri.localhost/src/features/home/tests/settings.html');
  const usage = page.getByRole('img', { name: /^Recordings/ });
  await expect(usage).toHaveAttribute('aria-label', 'Recordings 3.0 GB, Transcripts and settings 2.0 MB, Downloaded models 2.0 GB');
  await expect(page.getByText('used by TrickTic Dictate on this PC', { exact: false })).toBeVisible();
  await expect(page.getByText('uses 3.0 GB of its 5.0 GB limit', { exact: false })).toBeVisible();

  // Audio only, before today: the defaults.
  await page.getByRole('button', { name: 'Review what will be deleted…' }).click();
  await expect(page.getByText(/^Delete the audio of 2 dictations from before /)).toBeVisible();
  const preview = (await nativeCalls(page)).find((call) => call.command === 'storage_preview')!;
  expect(preview.args.history).toBe(false);
  expect(await page.evaluate((ms) => { const date = new Date(ms!); return [date.getHours(), date.getMinutes(), date.getSeconds(), date.getMilliseconds()]; }, preview.args.beforeMs)).toEqual([0, 0, 0, 0]);
  expect((await nativeCalls(page)).some((call) => call.command === 'storage_clear')).toBe(false);
  await page.getByRole('button', { name: 'Keep them' }).click();
  await expect(page.getByRole('button', { name: 'Delete permanently' })).toHaveCount(0);

  // Each choice says what it deletes and keeps before anything is reviewed.
  await choose(page, 'Audio and transcripts', 'Before today');
  await expect(page.getByText('history sync stops on this device', { exact: false })).toBeVisible();
  await expect(page.getByText(/^Delete 2 dictations and 3 transcription attempts from before /)).toBeVisible();
  await page.getByRole('button', { name: 'Delete permanently' }).click();
  await expect(page.getByText('Wait for transcription to finish before clearing storage.', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Delete permanently' })).toBeEnabled();
});

test('deleting all audio keeps cached transcripts, and deleting older history removes only those', async ({ page }) => {
  await page.goto('http://tauri.localhost/src/features/home/tests/settings.html');
  await page.evaluate(async () => {
    sessionStorage.setItem('allowDelete', 'yes');
    const request = indexedDB.open('metrix-writer-transcription', 1);
    await new Promise<void>((resolve, reject) => {
      request.onupgradeneeded = () => request.result.createObjectStore('attempts', { keyPath: 'id' });
      request.onerror = () => reject(request.error);
      request.onsuccess = () => {
        const db = request.result; const tx = db.transaction('attempts', 'readwrite');
        tx.objectStore('attempts').put({ id: 'old-recording', transcript: 'yesterday' });
        tx.objectStore('attempts').put({ id: 'today-recording', transcript: 'today' });
        tx.oncomplete = () => { db.close(); resolve(); };
      };
    });
  });
  const ids = () => page.evaluate(() => new Promise<string[]>(resolve => {
    const request = indexedDB.open('metrix-writer-transcription', 1);
    request.onsuccess = () => { const db = request.result; const tx = db.transaction('attempts'); const keys = tx.objectStore('attempts').getAllKeys(); tx.oncomplete = () => { db.close(); resolve(keys.result as string[]); }; };
  }));
  await choose(page, 'Audio only', 'Every dictation');
  expect((await nativeCalls(page)).find((call) => call.command === 'storage_preview')!.args.beforeMs).toBeNull();
  await Promise.all([page.waitForEvent('load'), page.getByRole('button', { name: 'Delete permanently' }).click()]);
  expect(await ids()).toEqual(['old-recording', 'today-recording']);
  await page.evaluate(() => sessionStorage.setItem('deleteText', 'yes'));
  await choose(page, 'Audio and transcripts', 'Before today');
  await Promise.all([page.waitForEvent('load'), page.getByRole('button', { name: 'Delete permanently' }).click()]);
  expect(await ids()).toEqual(['today-recording']);
});

test('deleting every recording and transcript is confirmed and surfaces the native busy refusal', async ({ page }) => {
  await page.goto('http://tauri.localhost/src/features/home/tests/settings.html');
  await expect(page.getByText('C:\\WriterData', { exact: true })).toBeVisible();
  await choose(page, 'Audio and transcripts', 'Every dictation');
  await expect(page.getByText('Delete every recording and transcript?')).toBeVisible();
  await page.getByRole('button', { name: 'Keep history' }).click();
  expect((await nativeCalls(page)).some((call) => call.command === 'history_delete' || call.command === 'storage_preview')).toBe(false);
  await page.getByRole('button', { name: 'Review what will be deleted…' }).click();
  await page.getByRole('button', { name: 'Delete permanently' }).click();
  await expect(page.getByText('Stop recording before deleting history.', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Delete permanently' })).toBeEnabled();
  expect((await nativeCalls(page)).filter((call) => call.command.startsWith('history_')).map((call) => call.command)).toEqual(['history_delete', 'history_resume']);
});
test('login and sound settings read and persist through native commands', async ({ page }) => {
  await page.goto('http://tauri.localhost/src/features/home/tests/settings.html?section=system');
  await page.getByRole('switch', { name: 'Launch TrickTic Dictate at login' }).click();
  await expect(page.getByRole('switch', { name: 'Launch TrickTic Dictate at login' })).toHaveAttribute('aria-checked', 'true');
  await page.getByRole('switch', { name: 'Dictation and notification sounds' }).click();
  const saves = await page.evaluate(() => (window as unknown as { nativeFixture: { command: string; args: unknown }[] }).nativeFixture.filter(call => call.command === 'system_settings_save'));
  expect(saves).toHaveLength(2);
  expect(saves[1].args).toEqual({ settings: { launch_at_login: true, sounds: true, duck_audio: false }, changed: 'sounds' });
  await page.getByRole('switch', { name: 'Reduce other audio while dictating' }).click();
  await expect(page.getByRole('switch', { name: 'Reduce other audio while dictating' })).toHaveAttribute('aria-checked', 'true');
});

test('panel visibility and size are three explicit choices and one settled slider', async ({ page }) => {
  await page.goto('http://tauri.localhost/src/features/home/tests/settings.html?section=system');
  const saved = () => page.evaluate(() => (window as unknown as { preferenceSaves: { visibility: string; scale: number }[] }).preferenceSaves);

  await page.getByRole('button', { name: 'Always on screen' }).click();
  expect((await saved()).at(-1)).toMatchObject({ visibility: 'always' });
  await page.getByRole('button', { name: 'Never' }).click();
  expect((await saved()).at(-1)).toMatchObject({ visibility: 'off' });
  // The harness keeps what was saved, as the shell does, and the size of a
  // panel that is never shown is not editable; turn it back on first.
  await page.getByRole('button', { name: 'While dictating' }).click();
  expect((await saved()).at(-1)).toMatchObject({ visibility: 'recording' });

  const size = page.getByRole('slider', { name: 'Panel size' });
  await size.fill('2');
  // The reading follows the drag immediately; the write is settled, so a drag
  // across the range is not dozens of native saves.
  await expect(page.getByText('200%', { exact: true })).toBeVisible();
  await expect.poll(async () => (await saved()).at(-1)?.scale).toBe(2);
  await size.fill('0.75');
  await expect.poll(async () => (await saved()).at(-1)?.scale).toBe(0.75);
});

test('the panel preview is the real panel at its actual size and follows the slider as it moves', async ({ page }) => {
  await page.goto('http://tauri.localhost/src/features/home/tests/settings.html?section=system');
  const preview = page.locator('iframe[title="Floating panel preview"]');
  const frame = page.frameLocator('iframe[title="Floating panel preview"]');
  const width = async () => (await preview.boundingBox())?.width ?? 0;
  // A demonstration runs in it: listening, then processing.
  await expect(frame.locator('body')).toHaveAttribute('data-state', 'capturing');
  await expect(frame.locator('body')).toHaveAttribute('data-state', 'transcribing', { timeout: 6000 });
  expect(await width()).toBeCloseTo(112, 0);

  await page.getByRole('slider', { name: 'Panel size' }).fill('2');
  await expect.poll(width).toBeCloseTo(224, 0);
  await expect.poll(() => frame.locator('html').evaluate((root) => getComputedStyle(root).getPropertyValue('--scale').trim())).toBe('2');

  await page.getByRole('button', { name: 'Top centre' }).click();
  await expect(page.locator('.panel-stage')).toHaveAttribute('data-placement', 'top');
  await page.getByRole('button', { name: 'Never' }).click();
  await expect(page.getByText('The panel is turned off.', { exact: true })).toBeVisible();
  await expect(preview).toBeHidden();
});

test('panel colour presets and the custom pickers save one colour preference and repaint the preview', async ({ page }) => {
  await page.goto('http://tauri.localhost/src/features/home/tests/settings.html?section=system');
  const saves = () => page.evaluate(() => (window as unknown as { preferenceSaves: { panel_colors: unknown }[] }).preferenceSaves);
  const saved = async () => (await saves()).at(-1)?.panel_colors;
  const frame = page.frameLocator('iframe[title="Floating panel preview"]');
  const fill = () => frame.locator('section').evaluate((pill) => getComputedStyle(pill).backgroundColor);
  await expect(page.getByRole('button', { name: 'Match theme' })).toHaveAttribute('aria-pressed', 'true');
  // Paper's elevated surface, which is what the panel paints under that theme.
  await expect.poll(fill).toBe('rgb(253, 251, 247)');

  await page.getByRole('button', { name: 'Dracula' }).click();
  expect(await saved()).toEqual({ background: '#282a36', wave: '#bd93f9' });
  await expect.poll(fill).toBe('rgb(40, 42, 54)');
  await page.getByRole('button', { name: 'Black on white' }).click();
  expect(await saved()).toEqual({ background: '#ffffff', wave: '#000000' });
  await expect(page.getByRole('button', { name: 'Black on white' })).toHaveAttribute('aria-pressed', 'true');

  // Custom opens on the colours in use and writes nothing until one is picked.
  const count = (await saves()).length;
  await page.getByRole('button', { name: 'Custom' }).click();
  await expect(page.getByLabel('Panel background')).toHaveValue('#ffffff');
  expect((await saves()).length).toBe(count);
  await page.getByLabel('Panel background').fill('#123456');
  await expect.poll(fill).toBe('rgb(18, 52, 86)');
  await expect.poll(saved).toEqual({ background: '#123456', wave: '#000000' });
  await page.getByLabel('Voice animation').fill('#ffcc00');
  await expect.poll(saved).toEqual({ background: '#123456', wave: '#ffcc00' });
  await expect.poll(() => frame.locator('section').evaluate((pill) => getComputedStyle(pill).borderTopColor)).toBe('rgba(255, 204, 0, 0.2)');

  await page.getByRole('button', { name: 'Match theme' }).click();
  expect(await saved()).toBeNull();
  await expect.poll(fill).toBe('rgb(253, 251, 247)');
});
test('successful deletion clears cached transcript attempts before reloading', async ({ page }) => {
  await page.goto('http://tauri.localhost/src/features/home/tests/settings.html');
  await page.evaluate(async () => {
    sessionStorage.setItem('allowDelete', 'yes');
    await new Promise<void>((resolve, reject) => {
      const request = indexedDB.open('metrix-writer-transcription', 1);
      request.onupgradeneeded = () => request.result.createObjectStore('attempts', { keyPath: 'id' });
      request.onsuccess = () => {
        const db = request.result;
        const tx = db.transaction('attempts', 'readwrite');
        tx.objectStore('attempts').put({ id: 'old-recording', transcript: 'retained text' });
        tx.oncomplete = () => { db.close(); resolve(); };
        tx.onerror = () => reject(tx.error);
      };
    });
  });
  await choose(page, 'Audio and transcripts', 'Every dictation');
  await Promise.all([
    page.waitForEvent('load'),
    page.getByRole('button', { name: 'Delete permanently' }).click(),
  ]);
  expect(await page.evaluate(() => new Promise<number>((resolve, reject) => {
    const request = indexedDB.open('metrix-writer-transcription', 1);
    request.onsuccess = () => {
      const db = request.result;
      const tx = db.transaction('attempts');
      const count = tx.objectStore('attempts').count();
      tx.oncomplete = () => { db.close(); resolve(count.result); };
      tx.onerror = () => reject(tx.error);
    };
  }))).toBe(0);
});

test('pending owner work prevents native history deletion', async ({ page }) => {
  await page.goto('http://tauri.localhost/src/features/home/tests/settings.html');
  await page.evaluate(() => sessionStorage.setItem('busyOwner', 'yes'));
  // Refused before anything is reviewed, whichever deletion is chosen.
  await choose(page, 'Audio and transcripts', 'Every dictation');
  await expect(page.getByText('Finish recording and transcription before freeing space.', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Delete permanently' })).toHaveCount(0);
  await choose(page, 'Audio only', 'Before today');
  await expect(page.getByText('Finish recording and transcription before freeing space.', { exact: true })).toBeVisible();
  expect((await nativeCalls(page)).some((call) => call.command === 'history_delete' || call.command === 'storage_preview')).toBe(false);
});

test('cache failure requests native resumption and preserves the original error', async ({ page }) => {
  await page.goto('http://tauri.localhost/src/features/home/tests/settings.html');
  await page.evaluate(() => {
    sessionStorage.setItem('allowDelete', 'yes');
    sessionStorage.setItem('failResume', 'yes');
    Object.defineProperty(indexedDB, 'open', { value: () => { throw new Error('Fixture cache failure'); } });
  });
  await choose(page, 'Audio and transcripts', 'Every dictation');
  await page.getByRole('button', { name: 'Delete permanently' }).click();
  await expect(page.getByText('Fixture cache failure', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Delete permanently' })).toBeEnabled();
  expect(await page.evaluate(() => (window as unknown as { nativeFixture: { command: string }[] }).nativeFixture.filter(call => call.command.startsWith('history_')).map(call => call.command))).toEqual(['history_delete', 'history_resume']);
});

test('Mac system settings disable ducking and re-read external Login Items changes', async ({ page }) => {
  await page.addInitScript(() => Object.defineProperty(navigator, 'platform', { value: 'MacIntel', configurable: true }));
  await page.goto('http://tauri.localhost/src/features/home/tests/settings.html?section=system');
  await expect(page.getByRole('switch', { name: 'Reduce other audio while dictating' })).toBeDisabled();
  await expect(page.getByText(/other apps do not expose restorable per-app session volumes/)).toBeVisible();
  const login = page.getByRole('switch', { name: 'Launch TrickTic Dictate at login' });
  await login.click();
  await expect(login).toHaveAttribute('aria-checked', 'true');
  await page.evaluate(() => {
    sessionStorage.setItem('system', JSON.stringify({ launch_at_login: false, sounds: false, duck_audio: false }));
    window.dispatchEvent(new Event('focus'));
  });
  await expect(login).toHaveAttribute('aria-checked', 'false');
  await page.getByRole('switch', { name: 'Dictation and notification sounds' }).click();
  await expect(login).toHaveAttribute('aria-checked', 'false');
  await page.evaluate(() => sessionStorage.setItem('refuseLogin', 'true'));
  await login.click();
  await expect(page.getByText('Approve TrickTic Dictate in Login Items.')).toBeVisible();
  await expect(login).toHaveAttribute('aria-checked', 'false');
});
