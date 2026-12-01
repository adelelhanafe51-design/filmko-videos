// tools/prep_auto.mjs - التهيئة auto-queue: prepjobs state=found -> verify links, pick the best,
// post the sealed card (visible, links under "+"), then run the existing confirm path in auto mode
// so the whole cycle (title + episodes + pqueue + fetch/publish) runs with no second confirmation.
// Env: FIREBASE_SA, SEAL_KEY, GH_TOKEN.
import { writeSync } from 'node:fs';
import { fsToken, fsClient, sealEnc, sv, iv, strField, intField } from './fs.mjs';
const say = (m) => { try { writeSync(1, String(m) + '\n'); } catch {} };

const { token, project } = await fsToken(process.env.FIREBASE_SA);
const fs = fsClient(token, project);
const SEAL = process.env.SEAL_KEY;
const docId = (d) => d.name.split('/').pop();
const newId = (p) => p + Date.now().toString(36) + Math.random().toString(36).slice(2, 8);

// a link counts as alive only if it actually answers (range request, 2xx/206/3xx)
async function alive(u) {
  for (const method of ['GET']) {
    try {
      const r = await fetch(u, { method, headers: { Range: 'bytes=0-1', 'User-Agent': 'Mozilla/5.0' }, redirect: 'follow', signal: AbortSignal.timeout(12000) });
      if (r.status < 400) { try { await r.body?.cancel(); } catch {} return true; }
    } catch (e) { console.log('probe err', String(e.message).slice(0, 60), u.slice(0, 90)); }
  }
  return false;
}

const jobs = await fs.listDocs('prepjobs', 100).catch(() => []);
for (const j of jobs) {
  if (strField(j, 'state') !== 'found') continue;
  const t0 = Date.now();
  const jid = docId(j);
  const name = strField(j, 'name');
  const title = strField(j, 'title') || name;
  const tmdbId = intField(j, 'tmdbId');
  const type = strField(j, 'type') || strField(j, 'kind') || 'movie';   // movie|series|tv
  const ctype = type === 'series' || type === 'tv' ? 'tv' : 'movie';
  const links = (j.fields?.links?.arrayValue?.values || []).map((v) => {
    const f = v.mapValue.fields;
    return { u: strField({ fields: f }, 'u'), q: intField({ fields: f }, 'q') || 0, s: intField({ fields: f }, 's') || 0, e: intField({ fields: f }, 'e') || 0, n: '' };
  });
  const note = (st, extra = {}) => fs.patchDoc(`prepjobs/${jid}`, { state: sv(st), ...extra }, ['state', ...Object.keys(extra)]);

  if (!tmdbId) { await note('failed', { note: sv('مفيش تعريف TMDb — اكتب الاسم تاني من القسم') }); continue; }

  // compare + verify: keep only links that answer, best quality first.
  // dv=true means the DEVICE already verified them (signed CDN tokens are IP-bound to the device,
  // so a server-side probe would 403 them even when they play) -> trust the device check.
  const devVerified = j.fields?.dv?.booleanValue === true;
  const checked = [];
  if (devVerified) { checked.push(...links.slice(0, 40)); console.log(jid, 'device-verified links: skip server probe'); }
  else { for (const l of links.slice(0, 40)) if (await alive(l.u)) checked.push(l); }
  if (!checked.length) { await note('failed', { note: sv('كل اللينكات اللي لقاها مش شغالة') }); console.log(jid, 'no live links'); continue; }
  checked.sort((a, b) => b.q - a.q);

  // dedupe (movies must not duplicate an existing title) — لو المكتبة مش متاحة نؤجل الوظيفة للدورة الجاية بدل ما نعمل تكرار
  let all;
  try { all = await fs.listDocs('titles', 300); }
  catch (e) { console.log(jid, 'library unreachable, retry next cycle:', String(e.message).slice(0, 80)); continue; }
  const dup = all.find((d) => intField(d, 'tmdbId') === tmdbId && strField(d, 'type') === (ctype === 'tv' ? 'series' : 'movie'));
  if (dup && ctype !== 'tv') { await note('failed', { note: sv('موجود في المكتبة أصلًا') }); console.log(jid, 'duplicate movie'); continue; }

  let pick;
  if (ctype === 'tv') {
    // لينك واحد لكل حلقة: أعلى جودة، والترتيب مسلسل <- موسم <- حلقة
    const byEp = new Map();
    for (const l of checked) {
      const k = l.s + ':' + l.e;
      const cur = byEp.get(k);
      if (!cur || l.q > cur.q) byEp.set(k, l);
    }
    // فحص "منشور قبل كده؟": الحلقات المنشورة فعلًا في المكتبة بتتخطّى — الحلقات متخزنة في subcollection titles/{id}/episodes بأسماء sXXeYYY
    const have = new Set();
    const exist = all.find((d) => intField(d, 'tmdbId') === tmdbId && strField(d, 'type') === 'series');
    if (exist) {
      let eps;
      try { eps = await fs.listDocs('titles/' + docId(exist) + '/episodes', 500); }
      catch (e) { console.log(jid, 'episodes index unreachable, retry next cycle:', String(e.message).slice(0, 80)); continue; }
      for (const d of eps) { const m = docId(d).match(/^s(\d+)e(\d+)$/i); if (m) have.add((+m[1]) + ':' + (+m[2])); }
    }
    pick = [...byEp.values()].filter((l) => !have.has(l.s + ':' + l.e)).sort((a, b) => (a.s - b.s) || (a.e - b.e));
    const skipped = byEp.size - pick.length;
    if (skipped > 0) console.log(jid, 'already published, skipped:', skipped);
    if (!pick.length) { await note('queued', { note: sv('كل الحلقات اللي اتلقت منشورة فعلًا — مفيش جديد') }); console.log(jid, 'nothing new to publish'); continue; }
  } else {
    pick = [checked[0]];
  }

  const card = { cid: newId('c'), tmdbId, type: ctype, title, year: strField(j, 'year'), poster: strField(j, 'poster'), alts: [], links: pick };
  const mid = newId('m');
  await fs.createDoc('adminsupport/main/msgs', mid, {
    from: sv('assistant'), at: iv(Date.now()),
    _c: sv(sealEnc(SEAL, mid, {
      from: 'assistant', diag: false, att: [], confirm: '',
      text: `التهيئة: «${title}» — ${pick.length} لينك شغال (أعلى جودة ${Math.max(...pick.map((l) => l.q))}p). اتأكد من الكارت مرة واحدة والباقي تلقائي:`,
      card,
    })),
  });
  // one-tap confirm already given in the app -> run the existing confirm path in auto mode
  await fs.patchDoc(`prepjobs/${jid}`, { card: sv(mid) }, ['card']);   // the confirm path reads the card from here
  // no chat message carries the approval: the prepjob itself holds the admin's own tap (approvedAt)
  say('confirm: starting prepjob=' + jid);
  try {
    process.argv = ['node', 'tools/support_intake.mjs', 'prep', jid, 'auto'];
    await import('./support_intake.mjs?run=' + Date.now());
  } catch (e) { say('confirm failed: ' + String(e && e.stack || e).slice(0, 400)); }
  say('confirm: returned');
  const took = Math.round((Date.now() - t0) / 1000);
  try { await note('queued', { card: sv(mid), queuedAt: iv(Date.now()), tookSec: iv(took) }); } catch (e) { say('note failed: ' + String(e.message).slice(0, 200)); }
  say(jid + ' queued in ' + took + ' s: ' + title + ' ' + pick.length + ' link(s)');
}
