// tools/support_sweep.mjs - safety net for the support chat intake. The app dispatches the intake for link messages only;
// this sweep (ext_watch, every 10 min) also handles admin messages left without an assistant reply:
//   - confirm payloads, messages with a link, and bare numbers (pick from our nearest-titles list).
// Idempotent: a message is skipped once any assistant message newer than it exists (the intake itself is idempotent on cid).
import { spawnSync } from 'node:child_process';
import { fsToken, fsClient, sealDec, strField, intField } from './fs.mjs';
const { token, project } = await fsToken(process.env.FIREBASE_SA);
const fs = fsClient(token, project);
const SEAL = process.env.SEAL_KEY;
if (!SEAL) { console.log('sweep: no SEAL_KEY'); process.exit(0); }
const LINK = /(https?:\/\/|magnet:\?|flk:\/\/)\S+/;
const docs = await fs.listDocs('adminsupport/main/msgs', 300);
const rows = [];
for (const d of docs) {
  const id = d.name.split('/').pop();
  try { rows.push({ id, from: strField(d, 'from'), at: intField(d, 'at') || 0, i: sealDec(SEAL, id, strField(d, '_c')) }); } catch { /* skip */ }
}
rows.sort((a, b) => a.at - b.at);
const lastAssistant = rows.filter((r) => r.from === 'assistant').map((r) => r.at).pop() || 0;
const now = Date.now();
for (const m of rows) {
  if (m.from !== 'admin' || m.at <= lastAssistant || now - m.at < (m.i.confirm || LINK.test(String(m.i.text || '')) ? 4 : 1) * 60_000 || now - m.at > 3 * 3600_000) continue;   // wait 4 min: the app's own dispatch usually answers first
  const t = String(m.i.text || '');
  let kind = '';
  if (m.i.confirm) kind = 'confirm';
  else if (LINK.test(t) || /^\s*(?:رقم\s*)?[1-5]\s*$/.test(t)) kind = 'match';
  else if (/(حالة|فين|وصل|خلص|لسه|status|progress)/i.test(t)) kind = 'status';
  if (!kind) continue;
  console.log(`sweep: ${kind} ${m.id}`);
  const r = spawnSync('node', ['tools/support_intake.mjs', kind, m.id], { stdio: 'inherit', env: process.env });
  if (r.status) console.error(`sweep: intake exit ${r.status}`);
  break;   // one message per run; the next sweep takes the next
}
