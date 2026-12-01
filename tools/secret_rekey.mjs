// tools/secret_rekey.mjs <docPath> [--aad AAD] - re-seal one doc from the current SEAL_KEY to SEAL_KEY_NEW.
// Values are never printed; the run proves itself by reading the new blob back with the new key.
import { fsToken, fsClient, sealEnc, secretMap } from './fs.mjs';
const OLD = process.env.SEAL_KEY;
const NEW = process.env.SEAL_KEY_NEW;
if (!OLD || !NEW) { console.error('SEAL_KEY / SEAL_KEY_NEW missing'); process.exit(1); }
const args = process.argv.slice(2);
const path = args.find((a) => !a.startsWith('--'));
const ai = args.indexOf('--aad');
const aad = ai >= 0 ? args[ai + 1] : path;
if (!path) { console.error('usage: secret_rekey.mjs <docPath> [--aad AAD]'); process.exit(1); }
const { token, project } = await fsToken(process.env.FIREBASE_SA);
const fs = fsClient(token, project);
const doc = await fs.getDoc(path);
if (!doc) { console.error('no doc ' + path); process.exit(1); }
const before = secretMap(aad, doc, OLD);
const names = Object.keys(before);
if (!names.length) { console.error('nothing readable in ' + path + ' (wrong key or empty)'); process.exit(1); }
const plain = Object.keys(doc.fields || {}).filter((k) => k !== '_c');
await fs.patchDoc(path, { _c: { stringValue: sealEnc(NEW, aad, before) } }, ['_c', ...plain]);
const after = await fs.getDoc(path);
const reopened = secretMap(aad, after, NEW);
const same = names.every((k) => JSON.stringify(reopened[k]) === JSON.stringify(before[k]));
const stillPlain = Object.keys(after.fields || {}).filter((k) => k !== '_c');
console.log(`rekeyed ${path} (aad ${aad}) fields ${names.join(',')} | verify ${same ? 'PASS' : 'FAIL'} | plain left ${stillPlain.join(',') || 'none'}`);
process.exit(same && !stillPlain.length ? 0 : 1);
