// tools/job_done.mjs <item_id> - after a terminal pjstatus write: roll item state up
// into pqueue and post the result line into the support chat (sealed).
// Env: FIREBASE_SA, SEAL_KEY.
import { fsToken, fsClient, sealEnc, sv, iv, strField } from './fs.mjs';

const itemId = process.argv[2];
if (!itemId) process.exit(0);

const { token, project } = await fsToken(process.env.FIREBASE_SA);
const fs = fsClient(token, project);

const st = await fs.getDoc(`pjstatus/${itemId}`).catch(() => null);
if (!st) process.exit(0);
const jobId = strField(st, 'jobId');
if (!jobId) process.exit(0);
const state = strField(st, 'state');
const stage = strField(st, 'stage');
const reasonAr = strField(st, 'reasonAr') || 'حصل خطأ غير متوقع';

const job = await fs.getDoc(`pqueue/${jobId}`).catch(() => null);
if (!job) process.exit(0);
const items = (job.fields?.items?.arrayValue?.values || []).map((v) => strField({ fields: v.mapValue.fields }, 'id'));

const newId = (p) => p + Date.now().toString(36) + Math.random().toString(36).slice(2, 8);
async function postChat(text) {
  const id = newId('m');
  await fs.createDoc('adminsupport/main/msgs', id, {
    from: sv('assistant'), at: iv(Date.now()),
    _c: sv(sealEnc(process.env.SEAL_KEY, id, { from: 'assistant', text, diag: false, att: [], confirm: '' })),
  }).catch(() => {});
}

if (state === 'failed') {
  await fs.patchDoc(`pqueue/${jobId}`, { state: sv('failed') }, ['state']).catch(() => {});
  await postChat(`وقفت: ${reasonAr}`);
  console.log(`job ${jobId} failed (${reasonAr})`);
  process.exit(0);
}
if (stage === 'done' && state === 'ok') {
  if (strField(job, 'type') === 'series' && strField(job, 'titleId')) await fs.patchDoc(`titles/${strField(job, 'titleId')}`, { published: { booleanValue: true } }, ['published']).catch(() => {});
  // all items done?
  const states = await Promise.all(items.map((i) => fs.getDoc(`pjstatus/${i}`).catch(() => null)));
  const allDone = states.every((s) => s && strField(s, 'stage') === 'done' && strField(s, 'state') === 'ok');
  if (allDone) {
    await fs.patchDoc(`pqueue/${jobId}`, { state: sv('done') }, ['state']).catch(() => {});
    await postChat('تم ✅');
    console.log(`job ${jobId} done`);
  } else {
    console.log(`job ${jobId}: item ${itemId} done, others pending`);
  }
}
