// tools/guard.mjs [--set] - tamper guard. Hashes every workflow and tool file in this checkout and compares with the
// baseline kept in Firestore (config/guard.wf). Any difference raises a red alert in config/alerts ("[guard]").
// Legit changes: after pushing them run `FIREBASE_SA=... node tools/guard.mjs --set` to record the new baseline.
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { fsToken, fsClient, strField, sv } from './fs.mjs';
function walk(dir, out = []) {
  for (const n of fs.readdirSync(dir, { withFileTypes: true })) {
    const p = path.join(dir, n.name);
    if (n.isDirectory()) walk(p, out); else out.push(p);
  }
  return out;
}
export function treeHash() {
  const files = [...walk('.github/workflows'), ...walk('tools')].sort();
  const h = crypto.createHash('sha256');
  const names = [];
  for (const f of files) { h.update(f + '\0'); h.update(fs.readFileSync(f)); h.update('\0'); names.push(f); }
  return { hash: h.digest('hex'), count: files.length };
}
const { token, project } = await fsToken(process.env.FIREBASE_SA);
const db = fsClient(token, project);
const { hash, count } = treeHash();
if (process.argv.includes('--set')) {
  await db.patchDoc('config/guard', { wf: sv(hash), at: sv(new Date().toISOString()), files: sv(String(count)) });
  console.log('guard baseline set', hash.slice(0, 12), count, 'files'); process.exit(0);
}
const cur = await db.getDoc('config/guard').catch(() => null);
const base = cur ? strField(cur, 'wf') : null;
const al = await db.getDoc('config/alerts').catch(() => null);
let items = []; try { items = JSON.parse(strField(al, 'items') || '[]'); } catch {}
items = items.filter((i) => !String(i.text).startsWith('[guard]'));
let bad = false;
if (!base) { console.log('guard: no baseline yet'); }
else if (base !== hash) {
  bad = true;
  items.push({ level: 'error', text: '[guard] ملفات الـ workflows أو الأدوات في المستودع اتغيرت عن النسخة المعروفة. راجع آخر commits، ولو التغيير مقصود سجّل نسخة جديدة', at: Date.now() });
}
if (bad || (al && items.length !== JSON.parse(strField(al, 'items') || '[]').length)) await db.patchDoc('config/alerts', { items: sv(JSON.stringify(items)) });
console.log(bad ? 'guard: MISMATCH' : 'guard: ok', hash.slice(0, 12), count);
process.exit(bad ? 1 : 0);
