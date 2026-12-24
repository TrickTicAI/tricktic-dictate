// Fails when the Firestore rules live in a project differ from this checkout's
// infra/firebase/firestore.rules (MW-127). Run it before every release that can
// sync, and after every rules deployment. Read-only: two GET requests.
//
// Auth: the owner's firebase-tools login from the pinned test tooling
// (`npm ci --prefix infra/firebase/emulator`, then `firebase login`).
//
//   pnpm check:firestore-rules [--project metrix-writer]
//
// Exit codes: 0 same, 1 drift, 2 could not check. Neither 1 nor 2 is a pass.
import { createHash } from 'node:crypto';
import { existsSync, readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { join, resolve } from 'node:path';
import { pathToFileURL } from 'node:url';

const root = resolve(import.meta.dirname, '../../..');
const RULES = 'infra/firebase/firestore.rules';
export const sha256 = bytes => createHash('sha256').update(bytes).digest('hex');

/** The rules enforced now for Cloud Firestore. `get(path)` returns a JSON body. */
export async function liveRules(get, project) {
  const release = await get(`/v1/projects/${project}/releases/cloud.firestore`);
  const name = release?.rulesetName;
  if (typeof name !== 'string' || !name.startsWith(`projects/${project}/rulesets/`)) throw new Error('No live Firestore ruleset was returned');
  const ruleset = await get(`/v1/${name}`);
  const files = ruleset?.source?.files;
  if (files?.length !== 1 || typeof files[0].content !== 'string') throw new Error('The live ruleset is not one rules file');
  return { ruleset: name.split('/').at(-1), deployed: release.updateTime ?? null, sha256: sha256(Buffer.from(files[0].content, 'utf8')) };
}

export async function compare(get, project, local) {
  const live = await liveRules(get, project);
  const repository = sha256(local);
  return { project, same: live.sha256 === repository, repository, live };
}

async function client() {
  const lib = join(root, 'infra/firebase/emulator/node_modules/firebase-tools/lib');
  if (!existsSync(lib)) throw new Error('Run `npm ci --prefix infra/firebase/emulator` first');
  const require = createRequire(import.meta.url);
  const { configstore } = require(join(lib, 'configstore'));
  const { requireAuth } = require(join(lib, 'requireAuth'));
  const { Client } = require(join(lib, 'apiv2'));
  if (!configstore.get('user')) throw new Error('Run the pinned `firebase login` first');
  await requireAuth({ user: configstore.get('user'), tokens: configstore.get('tokens') });
  const api = new Client({ urlPrefix: 'https://firebaserules.googleapis.com', auth: true });
  return async path => {
    const res = await api.request({ method: 'GET', path, responseType: 'json', resolveOnHTTPError: true });
    if (res.status !== 200) throw new Error(`Firebase Rules API answered ${res.status}`);
    return res.body;
  };
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  try {
    const at = process.argv.indexOf('--project');
    const project = at < 0 ? 'metrix-writer' : process.argv[at + 1];
    if (!/^[a-z][a-z0-9-]{4,28}[a-z0-9]$/.test(project ?? '')) throw new Error('invalid --project');
    const result = await compare(await client(), project, readFileSync(join(root, RULES)));
    console.log(JSON.stringify(result, null, 2));
    if (!result.same) {
      console.error(`DRIFT: the live rules in ${project} are not this checkout's ${RULES}. Do not release until they match; see infra/firebase/README.md.`);
      process.exitCode = 1;
    }
  } catch (error) {
    console.error(`Could not check the live Firestore rules: ${error.message}`);
    process.exitCode = 2;
  }
}
