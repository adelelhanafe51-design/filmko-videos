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
const hint = beforeLink.replace(/\b(19|20)\d{2}\b/g, ' ').replace(/\s+/g, ' ').trim();

if (KIND === 'match') {
  let card = null;
  if (hint) {
    const pick = (r) => ({
      tmdbId: r.id,
      type: r.media_type === 'tv' ? 'tv' : 'movie',
      title: r.title || r.name,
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
      card = { cid: newId('c'), ...pick(hits[0]), alts: hits.slice(1, 3).map(pick), links: links.map((u) => ({ s: 0, e: 0, u })) };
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
const titleId = newId('t');

// title doc with TMDb meta incl rd
const det = await tmdb(card.type === 'tv' ? `/tv/${tmdbId}` : `/movie/${tmdbId}`, {});
const rdFull = String(det.release_date || det.first_air_date || card.rd || '').slice(0, 10);
const year = String(det.release_date || det.first_air_date || '').slice(0, 4) || card.year || '';
const tFields = {
  name: sv(det.title || det.name || card.title),
  tmdbId: iv(Number(tmdbId)),
  type: sv(type),
  published: { booleanValue: false },
};
if (year) tFields.year = sv(year);
if (rdFull && rdFull.slice(0, 4) === year) tFields.rd = sv(rdFull);
if (card.poster) tFields.poster = sv(card.poster);
await fs.patchDoc(`titles/${titleId}`, tFields);
console.log(`title doc titles/${titleId} written (rd=${rdFull || 'none'})`);

// queue job: one item per link/episode; ids are the fetch/pjstatus item ids
const items = (card.links && card.links.length ? card.links : []).map((l) => ({
  id: newId('mx'), season: l.s || 0, number: l.e || 0,
}));
if (!items.length) items.push({ id: newId('mx'), season: 0, number: 0 });
const jobId = newId('j');
await fs.patchDoc(`pqueue/${jobId}`, {
  owner: sv('server'),
  cid: sv(cid),
  type: sv(type),
  tmdbId: iv(Number(tmdbId)),
  title: sv(det.title || det.name || card.title),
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
    body: JSON.stringify({ ref: 'main', inputs: { id: it.id, url: '', job_id: jobId, item_id: it.id, name: det.title || det.name || card.title } }),
  });
  console.log(`dispatch fetch ${it.id}: ${r.status}`);
}
await postMsg('assistant', { text: type === 'series' ? `اتسجّل في المهام: ${items.length} حلقة. هجهزهم واحد واحد.` : 'اتسجّل في المهام وهجهزه.' });
await setIdle();
