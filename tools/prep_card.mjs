// tools/prep_card.mjs - التهيئة stage 2: for prepjobs in state=confirm without a card yet,
// resolve TMDb identity, skip titles already in the library, post the standard sealed
// assistant card into adminsupport (the existing confirm flow then queues + runs the cycle).
// Env: FIREBASE_SA, SEAL_KEY.
import { fsToken, fsClient, sealEnc, sv, iv, strField, intField } from './fs.mjs';

const { token, project } = await fsToken(process.env.FIREBASE_SA);
const fs = fsClient(token, project);
const SEAL = process.env.SEAL_KEY;
const docId = (d) => d.name.split('/').pop();
const newId = (p) => p + Date.now().toString(36) + Math.random().toString(36).slice(2, 8);

const tmdbDoc = await fs.getDoc('secrets/tmdb');
const TMDB = strField(tmdbDoc, 'key') || strField(tmdbDoc, 'api_key') || strField(tmdbDoc, 'v3');
if (!TMDB) { console.error('no tmdb key'); process.exit(1); }
async function tmdb(path, params) {
  const u = new URL(`https://api.themoviedb.org/3${path}`);
  u.searchParams.set('api_key', TMDB);
  for (const [k, v] of Object.entries(params)) u.searchParams.set(k, v);
  const r = await fetch(u);
  if (!r.ok) throw new Error(`tmdb ${path}: ${r.status}`);
  return r.json();
}

const jobs = await fs.listDocs('prepjobs', 100).catch(() => []);
for (const j of jobs) {
  if (strField(j, 'state') !== 'confirm' || strField(j, 'card')) continue;
  const jid = docId(j);
  const name = strField(j, 'name');
  const kind = strField(j, 'kind') === 'series' ? 'tv' : 'movie';
  const links = (j.fields?.links?.arrayValue?.values || []).map((v) => {
    const f = v.mapValue.fields;
    return { u: strField({ fields: f }, 'u'), q: intField({ fields: f }, 'q') || 0, s: intField({ fields: f }, 's') || 0, e: intField({ fields: f }, 'e') || 0, n: '' };
  });
  if (!links.length) { await fs.patchDoc(`prepjobs/${jid}`, { state: sv('failed'), note: sv('مفيش لينكات') }, ['state', 'note']); continue; }

  // TMDb identity (Arabic first, then English)
  let hit = null;
  for (const language of ['ar', 'en-US']) {
    const res = await tmdb(kind === 'tv' ? '/search/tv' : '/search/movie', { query: name, include_adult: 'false', language });
    hit = (res.results || [])[0];
    if (hit) break;
  }
  if (!hit) { await fs.patchDoc(`prepjobs/${jid}`, { state: sv('failed'), note: sv('مش لاقي العنوان في TMDb') }, ['state', 'note']); console.log(jid, 'no tmdb hit'); continue; }

  // dedupe: already in the library?
  const all = await fs.listDocs('titles', 300).catch(() => []);
  const dup = all.find((d) => intField(d, 'tmdbId') === hit.id && strField(d, 'type') === (kind === 'tv' ? 'series' : 'movie'));
  if (dup && kind !== 'tv') { // series attach to existing; movies must not duplicate
    await fs.patchDoc(`prepjobs/${jid}`, { state: sv('failed'), note: sv('موجود في المكتبة أصلًا') }, ['state', 'note']);
    console.log(jid, 'duplicate movie, skipped');
    continue;
  }

  const title = hit.original_language === 'ar' ? (hit.original_title || hit.original_name || hit.title || hit.name) : (hit.title || hit.name);
  const card = {
    cid: newId('c'), tmdbId: hit.id, type: kind,
    title, year: String(hit.release_date || hit.first_air_date || '').slice(0, 4),
    poster: hit.poster_path ? `https://image.tmdb.org/t/p/w500${hit.poster_path}` : '',
    rd: String(hit.release_date || hit.first_air_date || '').slice(0, 10),
    alts: [], links,
  };
  const mid = newId('m');
  await fs.createDoc('adminsupport/main/msgs', mid, {
    from: sv('assistant'), at: iv(Date.now()),
    _c: sv(sealEnc(SEAL, mid, { from: 'assistant', diag: false, att: [], confirm: '', text: `التهيئة: «${title}» (${links.length} لينك، أعلى جودة ${Math.max(...links.map((l) => l.q))}p) - أكّد عشان تدخل المهام وتشتغل الدورة كلها:`, card })),
  });
  await fs.patchDoc(`prepjobs/${jid}`, { card: sv(mid) }, ['card']);
  console.log(jid, 'card posted', mid, title, links.length);
}
