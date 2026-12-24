import assert from 'node:assert/strict';
import test from 'node:test';
import { compare, sha256 } from './rules-drift.mjs';

const project = 'demo-metrix-writer';
const api = (content, files = [{ name: 'firestore.rules', content }]) => async path => ({
  [`/v1/projects/${project}/releases/cloud.firestore`]: { rulesetName: `projects/${project}/rulesets/abc`, updateTime: '2026-12-02T18:34:00Z' },
  [`/v1/projects/${project}/rulesets/abc`]: { source: { files } },
})[path];

test('identical live rules pass', async () => {
  const result = await compare(api('rules שלום\n'), project, Buffer.from('rules שלום\n'));
  assert.equal(result.same, true);
  assert.deepEqual(result.live, { ruleset: 'abc', deployed: '2026-12-02T18:34:00Z', sha256: result.repository });
});

test('any difference is drift, a trailing newline included', async () => {
  const result = await compare(api('rules'), project, Buffer.from('rules\n'));
  assert.equal(result.same, false);
  assert.equal(result.live.sha256, sha256('rules'));
});

test('an unexpected answer is an error, never a pass', async () => {
  await assert.rejects(compare(async () => ({}), project, Buffer.from('')), /No live Firestore ruleset/);
  await assert.rejects(compare(api('', []), project, Buffer.from('')), /not one rules file/);
});
