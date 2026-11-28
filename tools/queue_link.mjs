// tools/queue_link.mjs <job_id> <item_id> - resolve a queue item to its source link.
// Prints ONE line: the URL. Links live only inside the sealed chat card.
// Env: FIREBASE_SA, SEAL_KEY.
import { fsToken, fsClient, sealDec, sv, strField } from './fs.mjs';

const [jobId, itemId] = process.argv.slice(2);
if (!jobId || !itemId) { console.error('usage: queue_link.mjs <job_id> <item_id>'); process.exit(1); }

const { token, project } = await fsToken(process.env.FIREBASE_SA);
const fs = fsClient(token, project);

const job = await fs.getDoc(`pqueue/${jobId}`);
if (!job) { console.error('no such job'); process.exit(1); }
const items = job.fields?.items?.arrayValue?.values || [];
const item = items.map((v) => v.mapValue.fields).find((f) => strField({ fields: f }, 'id') === itemId);
if (!item) { console.error('no such item in job'); process.exit(1); }
const season = Number(item.season?.integerValue || 0);
const number = Number(item.number?.integerValue || 0);

const cardMsg = strField(job, 'cardMsg');
if (!cardMsg) { console.error('job has no cardMsg'); process.exit(1); }
const msg = await fs.getDoc(`adminsupport/main/msgs/${cardMsg}`);
if (!msg) { console.error('card message gone'); process.exit(1); }
const inner = sealDec(process.env.SEAL_KEY, cardMsg, strField(msg, '_c'));
const links = inner.card?.links || [];
const pick = links.find((l) => (l.s || 0) === season && (l.e || 0) === number) || links[0];
if (!pick?.u) { console.error('no link for this item'); process.exit(1); }

// mark the item running (best-effort)
fs.patchDoc(`pqueue/${jobId}`, { state: sv('running') }, ['state']).catch(() => {});
console.log(pick.u);
