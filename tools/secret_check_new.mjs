// tools/secret_check_new.mjs <docPath> <aad> - read a doc back with SEAL_KEY_NEW only.
// Prints field names and value lengths, never the values.
import { fsToken, fsClient, secretMap } from './fs.mjs';
const path = process.argv[2];
const aad = process.argv[3] || path;
const NEW = process.env.SEAL_KEY_NEW;
if (!path || !NEW) { console.error('usage: secret_check_new.mjs <docPath> [aad] (needs SEAL_KEY_NEW)'); process.exit(1); }
const { token, project } = await fsToken(process.env.FIREBASE_SA);
const fs = fsClient(token, project);
const doc = await fs.getDoc(path);
if (!doc) { console.error('no doc ' + path); process.exit(1); }
const m = secretMap(aad, doc, NEW);
const names = Object.keys(m);
const ok = names.length > 0 && !!doc.fields?._c && !Object.keys(doc.fields).some((k) => k !== '_c');
console.log(`${path} (aad ${aad}) | new key opens: ${names.map((k) => k + '(' + String(m[k] ?? '').length + ')').join(' ') || 'NOTHING'} | only _c: ${!!doc.fields?._c} | NEW-KEY-CHECK: ${ok ? 'PASS' : 'FAIL'}`);
process.exit(ok ? 0 : 1);
