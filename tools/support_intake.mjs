// tools/support_intake.mjs - support chat intake: kind=match|confirm, msg_id.
// Reads adminsupport/main/msgs/<msg_id>, processes, replies sealed, manages pqueue.
// Env: FIREBASE_SA (json), SEAL_KEY (base64 32-byte AES key).
import { fsToken, fsClient, sealEnc, sealDec, sv, iv, strField, intField } from './fs.mjs';

const KIND = process.argv[2];
const MSG_ID = process.argv[3];
if (!['match', 'confirm'].includes(KIND) || !MSG_ID) {
  console.error('usage: node support_intake.mjs match|confirm <msg_id>');
  process.exit(1);
}

const { token, project } = await fsToken(process.env.FIREBASE_SA);
const fs = fsClient(token, project);
const SEAL = process.env.SEAL_KEY;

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

// ---- load and validate the triggering message ----
const msg = await fs.getDoc(`adminsupport/main/msgs/${MSG_ID}`);
if (!msg || strField(msg, 'from') !== 'admin') {
  console.log('skip: not an admin message (or missing)');
  process.exit(0);
}
const inner = sealDec(SEAL, MSG_ID, strField(msg, '_c'));
const text = String(inner.text || '');

// ---- TMDb (key from Firestore secrets/tmdb; plain REST, no AI) ----
const tmdbDoc = await fs.getDoc('secrets/tmdb');
const TMDB = strField(tmdbDoc, 'key') || strField(tmdbDoc, 'api_key') || strField(tmdbDoc, 'v3');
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
  return { s: t.s || f.s, e: t.e || f.e };   // text next to the link wins, then the file name
});
const globalSeason = (() => { const m = beforeLink.match(/(?:الموسم|موسم|season)\s*(\d{1,2})/i); return m ? +m[1] : 0; })();

if (KIND === 'match') {
  let card = null;
  if (hint) {
    const pick = (r) => ({
      tmdbId: r.id,
      type: r.media_type === 'tv' ? 'tv' : 'movie',
      title: r.original_language === 'ar' ? (r.original_title || r.original_name || r.title || r.name) : (r.title || r.name),   // الأفلام العربي بعنوانها الأصلي
      year: String(r.release_date || r.first_air_date || '').slice(0, 4),
      poster: r.poster_path ? `https://image.tmdb.org/t/p/w500${r.poster_path}` : '',
      rd: String(r.release_date || r.first_air_date || '').slice(0, 10),
    });
    const search = async (q) => {
      const res = await tmdb('/search/multi', { query: q, include_adult: 'false' });
      let hits = (res.results || []).filter((r) => r.media_type === 'movie' || r.media_type === 'tv');
      if (wantYear) {
        const same = hits.filter((r) => String(r.release_date || r.first_air_date || '').slice(0, 4) === wantYear);
        if (same.length) hits = [...same, ...hits.filter((r) => !same.includes(r))];
      }
      return hits;
    };
    let hits = await search(hint);
    if (!hits.length) {
      const short = hint.split(' ').slice(0, 3).join(' ');
      if (short && short !== hint) hits = await search(short);
    }
    if (hits.length) {
      card = { cid: newId('c'), ...pick(hits[0]), alts: hits.slice(1, 3).map(pick), links: links.map((u, i) => ({ s: linkHints[i].s || globalSeason, e: linkHints[i].e, u })) };
    }
  }
  if (card) {
    await postMsg('assistant', { text: 'لقيت دول - أكّد اللي تقصده:', card });
    console.log(`match: card ${card.cid} "${card.title}" (${card.year}), ${card.links.length} link(s)`);
  } else {
    await postMsg('assistant', { text: hint ? 'مش لاقي الاسم ده في TMDb - ابعتلي اسم الفيلم/المسلسل صح.' : 'ابعت اللينك ومعاه اسم الفيلم أو المسلسل.' });
    console.log('match: no tmdb hit, asked for name');
  }
  await setIdle();
  process.exit(0);
}

// ---- kind=confirm: "<cid>|<tmdbId>|<type>" in the admin message's sealed confirm ----
const [cid, tmdbId, ctype] = String(inner.confirm || '').split('|');
if (!cid || !tmdbId) { console.log('skip: no confirm payload'); process.exit(0); }

// idempotent on cid: existing pqueue job with this cid?
const existing = await fs.listDocs('pqueue', 100).catch(() => []);
if (existing.some((d) => strField(d, 'cid') === cid)) {
  console.log(`confirm: cid ${cid} already queued - idempotent skip`);
  await setIdle();
  process.exit(0);
}

// find the assistant message holding this card
const msgs = await fs.listDocs('adminsupport/main/msgs', 100);
let card = null, cardMsgId = '';
for (const d of msgs) {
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
const rdFull = String(det.release_date || det.first_air_date || card.rd || '').slice(0, 10);
const year = String(det.release_date || det.first_air_date || '').slice(0, 4) || card.year || '';
const tname = det.original_language === 'ar' ? (det.original_title || det.original_name || det.title || det.name || card.title) : (det.title || det.name || card.title);

// series: attach to an existing title with the same TMDb id (never create a duplicate)
let titleId = '', attached = false;
if (type === 'series') {
  const all = await fs.listDocs('titles', 300).catch(() => []);
  const hit = all.find((d) => intField(d, 'tmdbId') === Number(tmdbId) && strField(d, 'type') === 'series');
  if (hit) { titleId = docId(hit); attached = true; }
}
if (!titleId) titleId = newId('t');

if (!attached) {
  const tFields = {
    name: sv(tname), tmdbId: iv(Number(tmdbId)), type: sv(type), published: { booleanValue: false },
  };
  if (year) tFields.year = sv(year);
  if (rdFull && rdFull.slice(0, 4) === year) tFields.rd = sv(rdFull);
  if (card.poster) tFields.poster = sv(card.poster);
  // القصة دايمًا بالعربي من TMDb (لو مفيش نص عربي بنسيبها فاضية)
  try { const ar = await tmdb(card.type === 'tv' ? `/tv/${tmdbId}` : `/movie/${tmdbId}`, { language: 'ar' }); if (ar.overview) tFields.story = sv(ar.overview); } catch { /* optional */ }
  await fs.patchDoc(`titles/${titleId}`, tFields);
  console.log(`title doc titles/${titleId} written (rd=${rdFull || 'none'})`);
} else console.log(`attached to existing titles/${titleId}`);

// episode numbering (series): explicit hints win; others continue after the last existing/previous episode
let assigned = [];
if (type === 'series') {
  const eps = attached ? await fs.listDocs(`titles/${titleId}/episodes`, 300).catch(() => []) : [];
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
console.log(`pqueue/${jobId} queued: ${items.length} item(s)`);

// trigger the worker immediately, one fetch per item
const GH = process.env.GH_TOKEN;
for (const it of items) {
  const r = await fetch('https://api.github.com/repos/maser0000000-cell/filmko-videos/actions/workflows/fetch.yml/dispatches', {
    method: 'POST',
    headers: { Authorization: `Bearer ${GH}`, Accept: 'application/vnd.github+json', 'Content-Type': 'application/json' },
    body: JSON.stringify({ ref: 'main', inputs: { id: it.id, url: '', job_id: jobId, item_id: it.id, name: tname } }),
  });
  console.log(`dispatch fetch ${it.id}: ${r.status}`);
}
const sum = (() => { if (type !== 'series' || !assigned.length) return ''; const by = {}; for (const l of assigned) (by[l.s] = by[l.s] || []).push(l.e); return Object.entries(by).map(([k, v]) => `موسم ${k}: حلقة ${Math.min(...v)}${v.length > 1 ? ' إلى ' + Math.max(...v) : ''}`).join('، '); })();
await postMsg('assistant', { text: type === 'series' ? `فهمت: «${tname}» ${attached ? '(ضفتها على المسلسل الموجود)' : '(مسلسل جديد)'} - ${sum} (${items.length} حلقة). هجهزهم واحد واحد. لو الأرقام غلط ابعتلي S01E05 جنب كل لينك.` : 'اتسجّل في المهام وهجهزه.' });
await setIdle();
