// tools/secret_check.mjs <docPath> - read a secret doc the same way the tools do (plain or sealed)
// and prove it still works: for secrets/tmdb, a live TMDb call. Prints no secret values, only lengths.
import { fsToken, fsClient, secretMap } from './fs.mjs';
const path = process.argv[2];
if (!path) { console.error('usage: secret_check.mjs <docPath>'); process.exit(1); }
const { token, project } = await fsToken(process.env.FIREBASE_SA);
const fs = fsClient(token, project);
const doc = await fs.getDoc(path);
if (!doc) { console.error('no doc ' + path); process.exit(1); }
const plainFields = Object.keys(doc.fields || {}).filter((k) => k !== '_c');
const m = secretMap(path, doc, process.env.SEAL_KEY);
const names = Object.keys(m);
console.log(`doc ${path} | sealed: ${!!doc.fields?._c} | plain fields left: ${plainFields.join(',') || 'none'}`);
console.log('opened: ' + names.map((k) => `${k}(${String(m[k] ?? '').length})`).join(' '));

// key parity: a doc the APP sealed must open with this SEAL_KEY, else the two keys differ
let parity = 'skip';
try {
  const sp = await fs.getDoc('config/support');
  if (sp?.fields?._c) {
    const opened = secretMap('support', sp, process.env.SEAL_KEY);
    parity = Object.keys(opened).length ? 'PASS' : 'FAIL';
  }
} catch { parity = 'skip'; }
console.log('app-key parity (config/support): ' + parity);

let ok = parity !== 'FAIL';
if (path === 'secrets/tmdb') {
  const key = m.key || m.api_key || m.v3 || '';
  if (!key) { console.log('TMDb: FAIL (no key)'); process.exit(1); }
  const v4 = key.length > 40 || key.startsWith('eyJ');
  const u = `https://api.themoviedb.org/3/search/movie?language=ar&query=${encodeURIComponent('Inception')}` + (v4 ? '' : `&api_key=${key}`);
  const r = await fetch(u, { headers: v4 ? { Authorization: `Bearer ${key}` } : {} });
  const j = r.ok ? await r.json() : null;
  const n = j?.results?.length ?? 0;
  console.log(`TMDb live call: HTTP ${r.status} | results ${n}`);
  ok = ok && r.status === 200 && n > 0;
}
console.log('SECRET-CHECK: ' + (ok ? 'PASS' : 'FAIL'));
process.exit(ok ? 0 : 1);
