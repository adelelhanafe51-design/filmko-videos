// tools/support_intake.mjs - support chat intake: kind=match|confirm, msg_id.
// Reads adminsupport/main/msgs/<msg_id>, processes, replies sealed, manages pqueue.
// Env: FIREBASE_SA (json), SEAL_KEY (base64 32-byte AES key).
import { writeSync } from 'node:fs';
import { castFor, arr } from './actors.mjs';
import { schemaFields, assertTitleComplete } from './schema.mjs';
import { fsToken, fsClient, sealEnc, sealDec, secretMap, sv, iv, strField, intField } from './fs.mjs';

const KIND = process.argv[2];
const MSG_ID = process.argv[3];
const AUTO = true;   // قرار المستخدم 7:30: تأكيد واحد بس (الكارت) — مفيش كارت ترتيب حلقات تاني للمسلسل؛ كان: process.argv[4] === 'auto'
// (القديم)    // التهيئة: تأكيد واحد بس، والباقي تلقائي (مسلسل كمان)
if (!['match', 'confirm', 'status', 'prep'].includes(KIND) || !MSG_ID) {
  say('usage: node support_intake.mjs match|confirm|status|prep <id> [auto]');
  process.exit(1);
}

const { token, project } = await fsToken(process.env.FIREBASE_SA);
const fs = fsClient(token, project);
const SEAL = process.env.SEAL_KEY;

const say = (m) => { try { writeSync(1, String(m) + '\n'); } catch {} };
const docId = (d) => d.name.split('/').pop();
const newId = (p) => p + Date.now().toString(36) + Math.random().toString(36).slice(2, 8);

async function postMsg(from, inner) {
  const id = newId('m');
  await fs.createDoc('adminsupport/main/msgs', id, {
    from: sv(from), at: iv(Date.now()), _c: sv(sealEnc(SEAL, id, { from, diag: false, att: [], confirm: '', ...inner })),
  });
  return id;
}
async function setIdle() {
  await fs.patchDoc('adminsupport/main', { status: sv('idle'), updated: iv(Date.now()) }, ['status', 'updated']).catch(() => {});
}

// ---- load and validate the triggering message (kind=prep keys off the prepjob instead) ----
let msg = null, inner = {};
if (KIND !== 'prep') {
  msg = await fs.getDoc(`adminsupport/main/msgs/${MSG_ID}`);
  if (!msg || strField(msg, 'from') !== 'admin') {
    say('skip: not an admin message (or missing)');
    process.exit(0);
  }
  inner = sealDec(SEAL, MSG_ID, strField(msg, '_c'));
}

const text = String(inner.text || '');

// ---- kind=status: instant server answer for status questions (no agent involved) ----
if (KIND === 'status') {
  if (!/(حالة|فين|وصل|خلص|لسه|تم\b|status|progress)/i.test(text) || /https?:\/\//i.test(text)) { console.log('status: not a status question'); process.exit(0); }
  const jobs = await fs.listDocs('pqueue', 100).catch(() => []);
  const lines = [];
  for (const j of jobs) {
    const st = strField(j, 'state'); const title = strField(j, 'title') || '؟';
    const ids = (j.fields?.items?.arrayValue?.values || []).map((v) => strField({ fields: v.mapValue.fields }, 'id'));
    let stage = '';
    let sub = '';
    for (const id of ids) { const p = await fs.getDoc(`pjstatus/${id}`).catch(() => null); if (p) { stage = strField(p, 'stage') || stage; sub = strField(p, 'reasonAr') || sub; } }
    const stAr = { queued: 'في الانتظار', running: 'شغال' + (stage ? ' (' + (sub && stage === 'fetch' ? sub : 'مرحلة ' + ({ fetch: 'التحميل والتحويل والرفع', enc: 'التشفير', publish_ext: 'النشر', done: 'الأخيرة' }[stage] || stage)) + ')' : ''), failed: 'وقف بخطأ', done: 'خلص ✅' }[st] || st;
    lines.push(`• ${title}: ${stAr}${ids.length > 1 ? ' (' + ids.length + ' عنصر)' : ''}`);
  }
  await postMsg('assistant', { text: lines.length ? 'حالة المهام دلوقتي:\n' + lines.join('\n') : 'مفيش مهام شغالة دلوقتي.' });
  console.log('status: answered');
  process.exit(0);
}

// ---- TMDb (key from Firestore secrets/tmdb; plain REST, no AI) ----
const kdTmdb = secretMap('secrets/tmdb', await fs.getDoc('secrets/tmdb'), SEAL);
const TMDB = kdTmdb.key || kdTmdb.api_key || kdTmdb.v3;
if (!TMDB) { console.error('secrets/tmdb has no key field'); process.exit(1); }
async function tmdb(path, params) {
  const u = new URL(`https://api.themoviedb.org/3${path}`);
  u.searchParams.set('api_key', TMDB);
  for (const [k, v] of Object.entries(params)) u.searchParams.set(k, v);
  const r = await fetch(u);
  if (!r.ok) throw new Error(`tmdb ${path}: ${r.status}`);
  return r.json();
}

const LINK_RE = /(https?:\/\/[^\s]+|magnet:\?[^\s]+|flk:\/\/[^\s]+)/g;
const links = (text.match(LINK_RE) || []).map((u) => u.replace(/[),.،؛]+$/, ''));
// title text comes before the first link; a standalone 4-digit year is not part of the title
const beforeLink = text.split(LINK_RE)[0] || '';
const yearM = beforeLink.match(/\b(19|20)\d{2}\b/);
const wantYear = yearM ? yearM[0] : '';
const hint = beforeLink.replace(/\b(19|20)\d{2}\b/g, ' ').replace(/\bs\s*\d{1,2}\s*[ex]\s*\d{1,3}\b/gi, ' ').replace(/(?:الموسم|موسم|season|الحلقة|حلقة|episode|ep)\s*\d{1,3}/gi, ' ').replace(/\s+/g, ' ').trim();

// season/episode hints per link: "S01E05", "موسم 2 حلقة 5", "الحلقة 5", "ep 5" on the same line before the link
function hintFor(line) {
  const a = line.match(/s\s*(\d{1,2})\s*[ex]\s*(\d{1,3})/i);
  if (a) return { s: +a[1], e: +a[2] };
  const e = line.match(/(?:الحلقة|حلقة|ح|ep(?:isode)?\.?|e)\s*(\d{1,3})/i);
  const s = line.match(/(?:الموسم|موسم|season)\s*(\d{1,2})/i);
  return { s: s ? +s[1] : 0, e: e ? +e[1] : 0 };
}
// strict filename patterns only (S01E05, E05, EP05, Episode 5, 1x05); avoids false hits on codec/quality words
function fileHint(u) {
  let f = ''; try { f = decodeURIComponent(new URL(u).pathname.split('/').pop() || ''); } catch { f = ''; }
  const a = f.match(/(?:^|[^a-z0-9])s(\d{1,2})[ ._-]?e(\d{1,3})(?![0-9])/i) || f.match(/(?:^|[^0-9])(\d{1,2})x(\d{2,3})(?![0-9])/i);
  if (a) return { s: +a[1], e: +a[2] };
  const e = f.match(/(?:^|[^a-z0-9])(?:ep(?:isode)?|e)[ ._-]?(\d{1,3})(?![0-9a-z])/i);
  return { s: 0, e: e ? +e[1] : 0 };
}
const linkHints = links.map((u) => {
  const line = text.split(/\r?\n/).find((l) => l.includes(u)) || '';
  const t = hintFor(line.split(u)[0]), f = fileHint(u);
  const conflict = (t.e && f.e && t.e !== f.e) || (t.s && f.s && t.s !== f.s);
  const note = conflict ? `اللينك اسمه فيه S${String(f.s || t.s || 1).padStart(2, '0')}E${String(f.e).padStart(2, '0')} وانت كاتب S${String(t.s || f.s || 1).padStart(2, '0')}E${String(t.e).padStart(2, '0')}، خدت اللي كتبته` : '';
  return { s: t.s || f.s, e: t.e || f.e, n: note };   // text next to the link wins, then the file name
});
const globalSeason = (() => { const m = beforeLink.match(/(?:الموسم|موسم|season)\s*(\d{1,2})/i); return m ? +m[1] : 0; })();

const clean0 = (t) => String(t || '').replace(/(^|\s)(فيلم|مسلسل|film|movie|series)(?=\s|$)/gi, ' ').replace(/\s+/g, ' ').trim();
if (KIND === 'match') {
  // numbered pick: his message is only a number (optionally with link(s)) answering our nearest-titles list
  const numM = text.replace(LINK_RE, ' ').trim().match(/^(?:رقم\s*)?([1-5])$/);
  if (numM) {
    const all = await fs.listDocs('adminsupport/main/msgs', 200);
    const dec = [];
    for (const d of all) { try { dec.push({ id: docId(d), from: strField(d, 'from'), at: intField(d, 'at') || 0, i: sealDec(SEAL, docId(d), strField(d, '_c')) }); } catch { /* skip */ } }
    dec.sort((a, b) => b.at - a.at);
    const lastC = dec.find((m) => m.from === 'assistant' && Array.isArray(m.i.cands) && m.i.cands.length);
    const c = lastC && lastC.i.cands[+numM[1] - 1];
    let useLinks = links;
    if (!useLinks.length && lastC) { const prev = dec.find((m) => m.from === 'admin' && m.at < lastC.at && (String(m.i.text || '').match(LINK_RE) || []).length); useLinks = prev ? (String(prev.i.text).match(LINK_RE) || []).map((u) => u.replace(/[),.،؛]+$/, '')) : []; }
    if (c && useLinks.length) {
      const card = { cid: newId('c'), ...c, alts: [], links: useLinks.map((u) => ({ s: 0, e: 0, u, n: '' })) };
      await postMsg('assistant', { text: 'تمام، اخترت: أكّد اللي تقصده:', card });
      console.log(`pick: ${numM[1]} -> ${c.title}`);
    } else {
      await postMsg('assistant', { text: c ? 'ابعت اللينك مع الرقم.' : 'مفيش قايمة اختيارات قدامي، ابعت اسم الفيلم مع اللينك.' });
    }
    await setIdle();
    process.exit(0);
  }
  let card = null;
  if (hint || links.length) {
    const pick = (r) => ({
      tmdbId: r.id,
      type: r.media_type === 'tv' ? 'tv' : 'movie',
      title: r.original_language === 'ar' ? (r.original_title || r.original_name || r.title || r.name) : (r.title || r.name),   // الأفلام العربي بعنوانها الأصلي
      year: String(r.release_date || r.first_air_date || '').slice(0, 4),
      poster: r.poster_path ? `https://image.tmdb.org/t/p/w500${r.poster_path}` : '',
      rd: String(r.release_date || r.first_air_date || '').slice(0, 10),
    });
    const search = async (q) => {
      let hits = [];
      for (const language of ['ar', 'en-US']) {
        const res = await tmdb('/search/multi', { query: q, include_adult: 'false', language });
        for (const r of (res.results || [])) if ((r.media_type === 'movie' || r.media_type === 'tv') && !hits.some((h) => h.id === r.id)) hits.push(r);
        if (hits.length) break;
      }
      if (wantYear) {
        const same = hits.filter((r) => String(r.release_date || r.first_air_date || '').slice(0, 4) === wantYear);
        if (same.length) hits = [...same, ...hits.filter((r) => !same.includes(r))];
      }
      return hits;
    };
    // query candidates: typed name (without the word film/series), Arabic spelling variants, then the file name of the link
    const clean = (t) => t.replace(/(^|\s)(فيلم|مسلسل|film|movie|series)(?=\s|$)/gi, ' ').replace(/\s+/g, ' ').trim();
    const variants = (t) => { const o = new Set([t]); o.add(t.replace(/إيه|ايه|أيه/g, 'اية')); o.add(t.replace(/\bعلى\b/g, 'علي')); o.add(t.replace(/\bعلى\b/g, 'علية')); o.add(t.replace(/\bعلى\b/g, 'علي').replace(/إيه|ايه/g, 'اية')); o.add(t.replace(/[إأآ]/g, 'ا').replace(/ى/g, 'ي').replace(/ة\b/g, 'ه')); return [...o]; };
    const fromFile = (u) => { let f = ''; try { f = decodeURIComponent(new URL(u).pathname.split('/').pop() || ''); } catch { return ''; } f = f.replace(/\.[a-z0-9]{2,4}$/i, '').replace(/[._\-+]+/g, ' ').replace(/\b(19|20)\d{2}\b.*$/, '').replace(/\b(480p|720p|1080p|2160p|hd|web[ -]?dl|webrip|bluray|x264|x265|hevc|h264)\b.*$/i, '').replace(/\s+/g, ' ').trim(); return f; };
    const qs = []; const base = clean(hint);
    if (base) for (const v of variants(base)) qs.push(v);
    for (const u of links) { const f = fromFile(u); if (f) { qs.push(f); const lat = f.replace(/\bEl\b/gi, '').replace(/\s+/g, ' ').trim(); if (lat !== f) qs.push(lat); } }
    let hits = [];
    for (const q of [...new Set(qs.filter(Boolean))]) { hits = await search(q); if (hits.length) { console.log(`match: query "${q}" -> ${hits.length} hit(s)`); break; } }
    if (!hits.length && base) {
      const short = base.split(' ').slice(0, 3).join(' ');
      if (short && short !== base) hits = await search(short);
    }
    if (hits.length) {
      card = { cid: newId('c'), ...pick(hits[0]), alts: hits.slice(1, 3).map(pick), links: links.map((u, i) => ({ s: linkHints[i].s || globalSeason, e: linkHints[i].e, u, n: linkHints[i].n })) };
    }
  }
  if (card) {
    await postMsg('assistant', { text: 'لقيت دول - أكّد اللي تقصده:', card });
    console.log(`match: card ${card.cid} "${card.title}" (${card.year}), ${card.links.length} link(s)`);
  } else {
    // no exact hit: list the closest TMDb titles (looser queries) so he can answer with the right one
    let near = [];
    try {
      const words = clean0(hint).split(' ').filter((w) => w.length > 1);
      for (const q of [words.slice(0, 2).join(' '), words[0] || '', words.slice(-2).join(' ')].filter(Boolean)) {
        const res = await tmdb('/search/multi', { query: q, include_adult: 'false', language: 'ar' });
        for (const r of (res.results || [])) if ((r.media_type === 'movie' || r.media_type === 'tv') && !near.some((x) => x.id === r.id)) near.push(r);
        if (near.length >= 5) break;
      }
    } catch { /* optional */ }
    near = near.slice(0, 5);
    const lst = near.map((r, i) => `${i + 1}) ${r.title || r.name} (${String(r.release_date || r.first_air_date || '').slice(0, 4) || '؟'})`).join('\n');
    await postMsg('assistant', { cands: near.map((r) => ({ tmdbId: r.id, type: r.media_type === 'tv' ? 'tv' : 'movie', title: r.original_language === 'ar' ? (r.original_title || r.original_name || r.title || r.name) : (r.title || r.name), year: String(r.release_date || r.first_air_date || '').slice(0, 4), poster: r.poster_path ? `https://image.tmdb.org/t/p/w500${r.poster_path}` : '', rd: String(r.release_date || r.first_air_date || '').slice(0, 10) })), text: hint ? (near.length ? 'مش لاقي الاسم ده بالظبط. أقرب نتايج:\n' + lst + '\nابعتلي اسم الصحيح مع اللينك (أو رقمه وأنا هكمل).' : 'مش لاقي الاسم ده في TMDb - ابعتلي اسم الفيلم/المسلسل صح.') : 'ابعت اللينك ومعاه اسم الفيلم أو المسلسل.' });
    console.log('match: no tmdb hit, asked for name');
  }
  await setIdle();
  process.exit(0);
}

// ---- kind=prep: التهيئة auto-queue. The only approval trusted here is the admin's own tap,
// recorded by the app as prepjobs/<id>.approvedAt. Nothing is taken from a chat message.
let prepCardMsg = '';
if (KIND === 'prep') {
  const pj = await fs.getDoc(`prepjobs/${MSG_ID}`);
  const approvedAt = pj ? Number(pj.fields?.approvedAt?.integerValue || 0) : 0;
  if (!pj) { say('skip: prepjob missing'); process.exit(0); }
  // قاعدة المستخدم (5:29): المحتوى الجديد يتنشر تلقائي بدون ضغطة. هذا المسار لا يكتب إلا محتوى
  // جديدًا بالفعل: الحلقات المنشورة تتخطّى في فلتر الحلقات بالأسفل، والاستبدال له مسار confirm
  // الخاص الذي ما زال يشترط approvedAt. فغياب الضغطة هنا لا يفتح باب تعديل منشور.
  if (!approvedAt) say(`prep: no tap on ${MSG_ID} -> auto new-content path (published items are skipped below, replacements still need the tap)`);
  else say(`prep: approved prepjob ${MSG_ID} (approvedAt ${approvedAt})`);
  prepCardMsg = strField(pj, 'card');
}

// ---- kind=confirm: "<cid>|<tmdbId>|<type>" in the admin message's sealed confirm ----
let [cid, tmdbId, ctype] = KIND === 'prep' ? [] : String(inner.confirm || '').split('|');
if (KIND !== 'prep' && (!cid || !tmdbId)) { say('skip: no confirm payload'); process.exit(0); }

// kind=prep: the card comes from the prepjob itself (posted by the assistant when links were found)
let card = null, cardMsgId = '';
if (KIND === 'prep' && prepCardMsg) {
  const m = await fs.getDoc(`adminsupport/main/msgs/${prepCardMsg}`);
  if (m) {
    const di = sealDec(SEAL, prepCardMsg, strField(m, '_c'));
    if (di.card) { card = di.card; cardMsgId = prepCardMsg; cid = di.card.cid; tmdbId = di.card.tmdbId; ctype = di.card.type; }
  }
  if (!card) { say('skip: prepjob card missing'); process.exit(0); }
}

// idempotent on cid: existing pqueue job with this cid?
const existing = await fs.listDocs('pqueue', 100).catch(() => []);
if (existing.some((d) => strField(d, 'cid') === cid)) {
  say(`confirm: cid ${cid} already queued - idempotent skip`);
  await setIdle();
  process.exit(0);
}

// find the assistant message holding this card
const msgs = KIND === 'prep' ? [] : await fs.listDocs('adminsupport/main/msgs', 100);
if (!card) for (const d of msgs) {
  if (strField(d, 'from') !== 'assistant') continue;
  try {
    const di = sealDec(SEAL, docId(d), strField(d, '_c'));
    if (di.card && di.card.cid === cid) { card = di.card; cardMsgId = docId(d); break; }
  } catch { /* not ours / undecodable */ }
}
if (!card) {
  await postMsg('assistant', { text: 'مش لاقي الكارت ده - ابعت اللينك تاني.' });
  await setIdle();
  process.exit(0);
}

const type = ctype === 'tv' || card.type === 'tv' ? 'series' : 'movie';
const det = await tmdb(card.type === 'tv' ? `/tv/${tmdbId}` : `/movie/${tmdbId}`, {});
const arDet = await tmdb(card.type === 'tv' ? `/tv/${tmdbId}` : `/movie/${tmdbId}`, { language: 'ar' }).catch(() => null);
const rdFull = String(det.release_date || det.first_air_date || card.rd || '').slice(0, 10);
const year = String(det.release_date || det.first_air_date || '').slice(0, 4) || card.year || '';
// نفس قاعدة التطبيق: الاسم الأصلي أولًا، والعربي المتسوّق باسم إنجليزي (المعرب في TMDb ترجمة مش الاسم) يعرض الإنجليزي
const origT = det.original_title || det.original_name || '';
const enT = det.title || det.name || '';
const locT = arDet ? (arDet.title || arDet.name || '') : '';
const tname = det.original_language === 'ar'
  ? (origT && locT && origT !== locT ? (enT || origT) : (origT || locT || enT || card.title))
  : (origT || enT || card.title);

// series: attach to an existing title with the same TMDb id (never create a duplicate)
let titleId = '', attached = false;
if (type === 'series') {
  const all = await fs.listDocs('titles', 300).catch(() => []);
  const hit = all.find((d) => intField(d, 'tmdbId') === Number(tmdbId) && strField(d, 'type') === 'series');
  if (hit) { titleId = docId(hit); attached = true; }
}
// movie (وظائف التهيئة): نفس tmdbId موجود = الفيلم في المكتبة أصلًا — القرار هنا في المهام
if (type !== 'series' && KIND === 'prep') {
  const all = await fs.listDocs('titles', 300).catch(() => []);
  const hit = all.find((d) => intField(d, 'tmdbId') === Number(tmdbId) && strField(d, 'type') === 'movie');
  if (hit) {
    console.log('jobs: movie already in library (tmdbId ' + tmdbId + ') — skipping');
    await fs.patchDoc(`prepjobs/${MSG_ID}`, { state: sv('failed'), note: sv('موجود في المكتبة أصلًا') }, ['state', 'note']).catch(() => {});
    await setIdle();
    process.exit(0);
  }
}
if (!titleId) titleId = newId('t');

// series stage 1: compute the mapping and ask for a second tap; nothing is created or queued yet
if (type === 'series' && (card.links || []).length && !card.stage && !AUTO) {
  const eps1 = attached ? await fs.listDocs(`titles/${titleId}/episodes`, 300).catch(() => []) : [];
  const mx = {};
  for (const d of eps1) { const m = docId(d).match(/^s(\d+)e(\d+)$/i); if (m) mx[+m[1]] = Math.max(mx[+m[1]] || 0, +m[2]); }
  const defS = (card.links || []).map((l) => l.s || 0).find((x) => x) || (Object.keys(mx).length ? Math.max(...Object.keys(mx).map(Number)) : 1);
  let cs = 0, ce = 0; const plan = [];
  for (const l of card.links) { const S = l.s || defS; let E = l.e || 0; if (!E) E = (S === cs && ce ? ce : (mx[S] || 0)) + 1; cs = S; ce = E; mx[S] = Math.max(mx[S] || 0, E); plan.push({ ...l, s: S, e: E }); }
  const cid2 = 'z' + cid;
  if (!msgs.some((d) => { try { return sealDec(SEAL, docId(d), strField(d, '_c')).card?.cid === cid2; } catch { return false; } })) {
    const lines = plan.map((l, i) => `${i + 1}) S${String(l.s).padStart(2, '0')}E${String(l.e).padStart(2, '0')}  ←  ${(() => { try { return decodeURIComponent(new URL(l.u).pathname.split('/').pop() || '').slice(0, 40); } catch { return 'لينك'; } })()}${l.n ? '\n   ⚠ ' + l.n : ''}`);
    const card2 = { ...card, cid: cid2, stage: 2, alts: [], links: plan };
    await postMsg('assistant', { text: `«${tname}» ${attached ? '(هتتضاف على المسلسل الموجود)' : '(مسلسل جديد)'}\nدي الحلقات اللي فهمتها، اتأكد وأكّد:\n` + lines.join('\n'), card: card2 });
  }
  console.log(`series stage1: mapping card ${cid2}, ${plan.length} link(s)`);
  await setIdle();
  process.exit(0);
}

if (!attached) {
  const tFields = {
    name: sv(tname), tmdbId: iv(Number(tmdbId)), type: sv(type), published: { booleanValue: false },
    createdAt: iv(Date.now()), // the app lists titles with orderBy(createdAt): a doc without it never shows up
  };
  if (year) tFields.year = sv(year);
  if (rdFull && rdFull.slice(0, 4) === year) tFields.rd = sv(rdFull);
  // البوستر الأصلي من TMDb لو الكارت ما حملش بوستر (التهيئة ما بتكتبهوش) — عنوان بدون بوستر ممنوع
  if (!card.poster && det.poster_path) card.poster = `https://image.tmdb.org/t/p/w500${det.poster_path}`;
  if (card.poster) tFields.poster = sv(card.poster);
  try { Object.assign(tFields, await schemaFields((path, params = {}) => tmdb(path, params), type, tmdbId)); } catch (e) { console.error('schema fields skipped:', e.message); }
  // القصة دايمًا بالعربي من TMDb (لو مفيش نص عربي بنسيبها فاضية)
  try { if (arDet && arDet.overview) tFields.story = sv(arDet.overview); } catch { /* optional */ }
  try {
    const mk = (path, params = {}) => tmdb(path, params);
    const cr = await castFor(mk, fs, card.type === 'tv' ? 'tv' : 'movie', tmdbId);
    if (cr.cast.length) { tFields.cast = arr(cr.cast, sv); tFields.castIds = arr(cr.ids, iv); }
    if (cr.fallbacks.length) console.log('actor name fallback to original:', cr.fallbacks.join(', '));
  } catch (e) { console.error('cast skipped:', e.message); }
  // بوستر أصلي لكل موسم (قرار المستخدم): بوستر الموسم من TMDb نفسه، مش بوستر المسلسل متكرر
  if (type === 'series') {
    try {
      const sp = {};
      const list = (det.seasons || []).filter((x) => Number(x.season_number) > 0).sort((a, b) => Number(a.season_number) - Number(b.season_number));
      for (const sn of list.slice(0, 30)) {
        const sd = await tmdb(`/tv/${tmdbId}/season/${sn.season_number}`, { language: 'en-US' }).catch(() => null);
        const pp = sd && sd.poster_path;
        if (pp) sp[String(sn.season_number)] = `https://image.tmdb.org/t/p/w500${pp}`;
      }
      if (Object.keys(sp).length) {
        tFields.sp = { mapValue: { fields: Object.fromEntries(Object.entries(sp).map(([k, v]) => [k, sv(v)])) } };
        console.log('season posters:', Object.keys(sp).join(','));
      }
    } catch (e) { console.error('season posters skipped:', e.message); }
  }
  // رقم قصير لكل عنوان جديد: لينك الشكل /<qn>.jpg — الـ QR بيتشفر عليه دايمًا، مش على كويري طويل
  try {
    const all = await fs.listDocs('titles', 500).catch(() => []);
    const max = all.reduce((m, d) => Math.max(m, Number(d.fields?.qn?.integerValue || 0)), 0);
    tFields.qn = iv(max + 1);
    console.log('short link number qn =', max + 1);
  } catch (e) { console.error('qn skipped:', e.message); }
  assertTitleComplete(tFields, titleId); // never write a doc the app cannot show
  await fs.patchDoc(`titles/${titleId}`, tFields);
  console.log(`title doc titles/${titleId} written (rd=${rdFull || 'none'})`);
} else {
  // عنوان قديم من غير رقم قصير: ياخد رقمه وقت أول نشر بعده، فمفيش لينك طويل تاني
  try {
    const cur = await fs.getDoc(`titles/${titleId}`).catch(() => null);
    if (cur && !cur.fields?.qn?.integerValue) {
      const all = await fs.listDocs('titles', 500).catch(() => []);
      const max = all.reduce((m, d) => Math.max(m, Number(d.fields?.qn?.integerValue || 0)), 0);
      await fs.patchDoc(`titles/${titleId}`, { qn: iv(max + 1) });
      console.log(`attached title got short link number qn = ${max + 1}`);
    }
  } catch (e) { console.error('qn skipped:', e.message); }
  console.log(`attached to existing titles/${titleId}`);
}

// episode numbering (series): explicit hints win; others continue after the last existing/previous episode
let assigned = [];
if (type === 'series') {
  const eps = attached ? await fs.listDocs(`titles/${titleId}/episodes`, 300).catch(() => []) : [];
  // فحص "منشور قبل كده؟" في المهام: الحلقات الموجودة فعلًا بتتخطّى، والناقص بس هو اللي يتنشر
  if (attached && eps.length) {
    const have = new Set();
    for (const d of eps) { const m = docId(d).match(/^s(\d+)e(\d+)$/i); if (m) have.add((+m[1]) + ':' + (+m[2])); }
    const before = (card.links || []).length;
    card.links = (card.links || []).filter((l) => (l.s && l.e) ? !have.has(l.s + ':' + l.e) : true);
    const skipped = before - card.links.length;
    if (skipped > 0) console.log(`jobs: ${skipped} published episode(s) skipped for ${tname}`);
    if (before > 0 && card.links.length === 0) {
      await postMsg('assistant', { text: `«${tname}»: كل الحلقات اللي اتلقت منشورة فعلًا في المكتبة — مفيش جديد يتضاف.` });
      if (KIND === 'prep') await fs.patchDoc(`prepjobs/${MSG_ID}`, { state: sv('queued'), note: sv('كل الحلقات اللي اتلقت منشورة فعلًا — مفيش جديد') }, ['state', 'note']).catch(() => {});
      await setIdle();
      process.exit(0);
    }
  }
  const maxBy = {};
  for (const d of eps) { const m = docId(d).match(/^s(\d+)e(\d+)$/i); if (m) maxBy[+m[1]] = Math.max(maxBy[+m[1]] || 0, +m[2]); }
  const defSeason = (card.links || []).map((l) => l.s || 0).find((x) => x) || (Object.keys(maxBy).length ? Math.max(...Object.keys(maxBy).map(Number)) : 1);
  let curS = 0, curE = 0;
  for (const l of card.links || []) {
    let S = l.s || defSeason, E = l.e || 0;
    if (!E) E = (S === curS && curE ? curE : (maxBy[S] || 0)) + 1;
    curS = S; curE = E; maxBy[S] = Math.max(maxBy[S] || 0, E);
    assigned.push({ ...l, s: S, e: E });
  }
  // persist assigned numbers in the sealed card message (queue_link reads links from it)
  card.links = assigned;
  await fs.patchDoc(`adminsupport/main/msgs/${cardMsgId}`, { _c: sv(sealEnc(SEAL, cardMsgId, { from: 'assistant', text: 'لقيت دول - أكّد اللي تقصده:', diag: false, att: [], confirm: '', card })) }, ['_c']);
  // pre-create episode docs (season/number/createdAt) so the app lists them in order
  for (const l of assigned) {
    await fs.patchDoc(`titles/${titleId}/episodes/s${String(l.s).padStart(2, '0')}e${String(l.e).padStart(3, '0')}`, { season: iv(l.s), number: iv(l.e), createdAt: iv(Date.now()) });
  }
}

// queue job: one item per link/episode; ids are the fetch/pjstatus item ids
const items = type === 'series' && assigned.length
  ? assigned.map((l) => ({ id: newId('mx'), season: l.s, number: l.e }))
  : (card.links && card.links.length ? card.links : []).map((l) => ({ id: newId('mx'), season: l.s || 0, number: l.e || 0 }));
if (!items.length) items.push({ id: newId('mx'), season: 0, number: 0 });
const jobId = newId('j');
await fs.patchDoc(`pqueue/${jobId}`, {
  owner: sv('server'),
  cid: sv(cid),
  type: sv(type),
  tmdbId: iv(Number(tmdbId)),
  title: sv(tname),
  titleId: sv(titleId),
  cardMsg: sv(cardMsgId),
  state: sv('queued'),
  createdAt: iv(Date.now()),
  items: { arrayValue: { values: items.map((i) => ({ mapValue: { fields: { id: sv(i.id), season: iv(i.season), number: iv(i.number) } } })) } },
});
say(`pqueue/${jobId} queued: ${items.length} item(s)`);
if (KIND === 'prep') await fs.patchDoc(`prepjobs/${MSG_ID}`, { jobId: sv(jobId), state: sv('queued') }, ['jobId', 'state']);

// trigger the worker immediately, one fetch per item
const GH = process.env.GH_TOKEN;
for (const it of (process.env.NO_FETCH ? [] : items)) {
  const r = await fetch('https://api.github.com/repos/adelelhanafe51-design/filmko-videos/actions/workflows/fetch.yml/dispatches', {
    method: 'POST',
    headers: { Authorization: `Bearer ${GH}`, Accept: 'application/vnd.github+json', 'Content-Type': 'application/json' },
    body: JSON.stringify({ ref: 'main', inputs: { id: it.id, url: '', job_id: jobId, item_id: it.id } }),
  });
  console.log(`dispatch fetch ${it.id}: ${r.status}`);
}
// تكميل المواسم (قرار المستخدم 5:58 + 6:11): بعد ما الموسم الحالي يتفتح، أي موسم في TMDb لسه
// مالوش حلقات في المكتبة بيتفتح له prepjob مستقل — بالترتيب (2 ثم 3 ثم ...) وبلا سقف. فحص المنشور
// قبل الإنشاء: الموسم اللي حلقاته موجودة يتخطى، والـprepjob المفتوح لنفس الموسم مش بيتكرر.
let seasonOpened = 0;
if (type === 'series') {
  try {
    const seasons = (det.seasons || [])
      .filter((x) => Number(x.season_number) > 0 && Number(x.episode_count) > 0)
      .sort((a, b) => Number(a.season_number) - Number(b.season_number));
    const have = new Set(assigned.map((l) => l.s));
    const existingEp = await fs.listDocs(`titles/${titleId}/episodes`, 300).catch(() => []);
    for (const e of existingEp) { const sn = intField(e, 'season'); if (sn) have.add(sn); }
    const pjs = await fs.listDocs('prepjobs', 100).catch(() => []);
    const opened = new Set(pjs.map((d) => strField(d, 'seasonKey')).filter(Boolean));
    // الموقع من إعدادات hub/prep_sites (قابل للتعديل من الفايرستور، مش مكتوب في الكود)
    let site = 'https://cimanow.cc';
    try {
      const ps = await fs.getDoc('hub/prep_sites');
      const vals = ps?.fields?.sites?.arrayValue?.values || [];
      for (const v of vals) {
        const f = v.mapValue?.fields || {};
        const u = f.u?.stringValue || f.url?.stringValue || '';
        if (u) { site = u.replace(/\/$/, ''); break; }
      }
    } catch { /* default site */ }
    for (const sn of seasons) {
      const n = Number(sn.season_number);
      if (have.has(n)) continue;
      const key = `${tmdbId}|${n}`;
      if (opened.has(key)) continue;
      const id = `auto-s${String(n).padStart(2, '0')}-${tmdbId}`;
      await fs.patchDoc(`prepjobs/${id}`, {
        state: sv('searching'), name: sv(tname), title: sv(tname), tmdbId: iv(Number(tmdbId)),
        type: sv('series'), season: iv(n), seasonKey: sv(key), createdAt: iv(Date.now()),
        query: sv(`${tname} الموسم ${n}`), needsBrowser: sv(site),
        note: sv(`تكميل تلقائي — الموسم ${n} (${sn.episode_count} حلقة في TMDb)`),
      }, ['state', 'name', 'title', 'tmdbId', 'type', 'season', 'seasonKey', 'createdAt', 'query', 'needsBrowser', 'note']);
      seasonOpened++;
      say(`season completion: opened prepjob ${id} (season ${n}, ${sn.episode_count} eps)`);
    }
  } catch (e) { console.log('season completion skipped:', String(e.message).slice(0, 120)); }
}

const sum = (() => { if (type !== 'series' || !assigned.length) return ''; const by = {}; for (const l of assigned) (by[l.s] = by[l.s] || []).push(l.e); return Object.entries(by).map(([k, v]) => `موسم ${k}: حلقة ${Math.min(...v)}${v.length > 1 ? ' إلى ' + Math.max(...v) : ''}`).join('، '); })();
await postMsg('assistant', { text: type === 'series' ? `فهمت: «${tname}» ${attached ? '(ضفتها على المسلسل الموجود)' : '(مسلسل جديد)'} - ${sum} (${items.length} حلقة). هجهزهم واحد واحد. لو الأرقام غلط ابعتلي S01E05 جنب كل لينك.` : 'اتسجّل في المهام وهجهزه.' });
await setIdle();
