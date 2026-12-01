// tools/secret_seal.mjs <docPath> [field ...] - seal a secret doc's plain fields into one "_c" blob
// (AES-256-GCM, same seal as the rest of the pipeline) and drop the plain fields.
// Readers accept both shapes (fs.secretMap), so this is safe to run while jobs are moving.
import { fsToken, fsClient, sealEnc, secretMap } from './fs.mjs';
const SEAL = process.env.SEAL_KEY;
if (!SEAL) { console.error('SEAL_KEY missing'); process.exit(1); }
const path = process.argv[2];
if (!path) { console.error('usage: secret_seal.mjs <docPath> [field ...]'); process.exit(1); }
const only = process.argv.slice(3);
const { token, project } = await fsToken(process.env.FIREBASE_SA);
const fs = fsClient(token, project);
const doc = await fs.getDoc(path);
if (!doc) { console.error('no doc ' + path); process.exit(1); }
const all = secretMap(path, doc, SEAL);
const keep = {};
const toSeal = {};
for (const [k, v] of Object.entries(all)) {
  if (k === '_c') continue;
  if (only.length && !only.includes(k)) keep[k] = v;
  else toSeal[k] = v;
}
const names = Object.keys(toSeal);
if (!names.length) { console.log('nothing to seal in ' + path); process.exit(0); }
const fields = { _c: { stringValue: sealEnc(SEAL, path, toSeal) } };
for (const [k, v] of Object.entries(keep)) fields[k] = { stringValue: String(v) };
await fs.patchDoc(path, fields, ['_c', ...names]);
const after = await fs.getDoc(path);
const back = secretMap(path, after, SEAL);
const valuesOk = names.every((k) => String(back[k]) === String(toSeal[k]));
const plainGone = names.every((k) => !after.fields?.[k]);
console.log(`sealed ${names.join(',')} in ${path} | plain gone: ${plainGone} | values: ${valuesOk ? 'PASS' : 'FAIL'}`);
process.exit(valuesOk && plainGone ? 0 : 1);
