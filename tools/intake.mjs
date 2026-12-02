// tools/intake.mjs - مدخل سلسلة ريلزكم. بيانات الفيلم هي المدخل الوحيد، والباقي بيتعمل لوحده.
//
// الوضع الأول (اسم الفيلم بس):
//   node tools/intake.mjs --name "اسم الفيلم"
//   بيدوّر على الفيلم في TMDb، بيتأكد من الاسم والبوستر، ويرجّع runId + title + year + tmdbId + poster.
//   الصف بيتسجل في runs بحالة need_link، والتطبيق بيستخدم اللي رجع عشان يفتح الموقع ويجيب اللينك.
//
// الوضع الثاني (الاسم + اللينك اللي التطبيق لقطه + البوستر اللي التطبيق لقطه):
//   node tools/intake.mjs --run <runId> --link "<url>" [--poster "<url>"] [--dv]
//   بيتأكد إن اللينك شكله لينك، وإن الاسم/البوستر مطابقين للتعريف، وبعدها بيعمل صف prepjobs (state=found).
//   من هنا السلسلة بتكمل لوحدها: فحص اللينك، الكارت، التنزيل، التشفير، الرفع، الميرور، النشر.
//
// لو الاسم أو البوستر مش متأكد منهم: الوظيفة بتتوقف بسبب واضح بالعربي، ومفيش أي نشر.
// Env: FIREBASE_SA, SEAL_KEY (لمفتاح TMDb), TMDB_API_KEY (اختياري).
import { fsToken, fsClient, secretMap, sv, iv } from './fs.mjs';
import { makeTmdb } from './actors.mjs';

const arg = (n) => { const i = process.argv.indexOf('--' + n); return i > 0 ? (process.argv[i + 1] || '') : ''; };
const flag = (n) => process.argv.includes('--' + n);
const out = (o) => console.log(JSON.stringify(o, null, 1));

const name = arg('name').replace(/\s+/g, ' ').trim();
const link = arg('link').trim();
const posterIn = arg('poster').trim();
const runIn = arg('run').trim();
const dv = flag('dv');
const runId = runIn || ('r' + Date.now().toString(36) + Math.random().toString(36).slice(2, 7));

const { token, project } = await fsToken(process.env.FIREBASE_SA);
const fs = fsClient(token, project);

async function putRun(fields) {
  const d = await fs.getDoc(`runs/${runId}`).catch(() => null);
  if (d) await fs.patchDoc(`runs/${runId}`, fields, Object.keys(fields));
  else await fs.createDoc('runs', runId, { at: iv(Date.now()), ...fields });
}
const stop = async (reasonAr, extra = {}) => {
  await putRun({ state: sv('stopped'), reasonAr: sv(reasonAr), ...extra });
  out({ ok: false, runId, stopped: reasonAr });
  process.exit(0);
};

const norm = (s) => String(s || '').toLowerCase()
  .replace(/[أإآ]/g, 'ا').replace(/ى/g, 'ي').replace(/ة/g, 'ه')
  .replace(/[^\p{L}\p{N}\s]/gu, ' ').replace(/\s+/g, ' ').trim();
const score = (a, b) => {
  const A = new Set(norm(a).split(' ').filter(Boolean));
  const B = new Set(norm(b).split(' ').filter(Boolean));
  if (!A.size || !B.size) return 0;
  let hit = 0; for (const w of A) if (B.has(w)) hit++;
  return hit / Math.max(A.size, B.size);
};

const kd = secretMap('secrets/tmdb', await fs.getDoc('secrets/tmdb'), process.env.SEAL_KEY);
const tmdb = makeTmdb(process.env.TMDB_API_KEY || kd.key || kd.api_key || kd.v3);

// ---------- the film's identity: name -> TMDb (poster comes from there when the app has none) ----------
let meta = null;
if (runIn) {
  const d = await fs.getDoc(`runs/${runId}`).catch(() => null);
  if (d) {
    const f = d.fields || {};
    const t = f.title?.stringValue || '';
    if (t) meta = {
      name: f.name?.stringValue || t, title: t,
      year: Number(f.year?.integerValue || 0), id: Number(f.tmdbId?.integerValue || 0),
      type: f.type?.stringValue || 'movie', poster: f.poster?.stringValue || '',
    };
  }
}
if (!meta) {
  if (!name) await stop('مفيش اسم فيلم أدور عليه');
  let best = null;
  for (const type of ['movie', 'tv']) {
    let r;
    try { r = await tmdb(`/search/${type}`, { query: name, language: 'ar', include_adult: 'false' }); }
    catch (e) { console.log('tmdb ' + type + ' err: ' + e.message); continue; }
    for (const m of (r.results || []).slice(0, 8)) {
      const nm = m.title || m.name || '';
      const s = Math.max(score(name, nm), score(name, m.original_title || m.original_name || ''));
      if (!best || s > best.s) best = { s, type, id: m.id, name: nm, year: Number(String(m.release_date || m.first_air_date || '').slice(0, 4)) || 0, poster: m.poster_path || '' };
    }
  }
  if (!best || best.s < 0.5) await stop(`مش لاقي الفيلم «${name}» بشكل واضح`, { name: sv(name) });
  if (!best.poster) await stop(`مفيش بوستر متأكد لـ«${best.name}»`, { name: sv(best.name) });
  meta = { name, title: best.name, year: best.year, id: best.id, type: best.type, poster: 'https://image.tmdb.org/t/p/w500' + best.poster };
}

// poster must actually answer as an image before anything is published with it
const poster = (posterIn || meta.poster || '').trim();
if (!/^https:\/\//.test(poster)) await stop('مفيش بوستر صالح', { name: sv(meta.title) });
try {
  const pr = await fetch(poster, { headers: { Range: 'bytes=0-2047', 'User-Agent': 'filmko-intake' }, signal: AbortSignal.timeout(15000) });
  const ct = (pr.headers.get('content-type') || '').toLowerCase();
  try { await pr.body?.cancel(); } catch {}
  if (pr.status >= 400 || !ct.startsWith('image/')) await stop(`البوستر مش صورة صالحة (${pr.status} ${ct || 'بدون نوع'})`, { name: sv(meta.title) });
} catch (e) { await stop('البوستر مش راد: ' + String(e.message).slice(0, 60), { name: sv(meta.title) }); }

// ---------- mode 1: identity only -> the app goes and gets the link ----------
if (!link) {
  await putRun({
    state: sv('need_link'), stage: sv('identity'), name: sv(meta.name), title: sv(meta.title),
    year: iv(meta.year), tmdbId: iv(meta.id), type: sv(meta.type), poster: sv(poster),
  });
  out({ ok: true, runId, need: 'link', title: meta.title, year: meta.year, tmdbId: meta.id, type: meta.type, poster });
  process.exit(0);
}

// ---------- mode 2: link arrives with the captured poster -> the job is created here ----------
if (!/^https?:\/\/[^\s"'<>]+$/i.test(link) || link.length > 2000) await stop('اللينك مش شكله لينك صالح', { name: sv(meta.title) });

const jobId = 'p' + Date.now().toString(36) + Math.random().toString(36).slice(2, 8);
const fields = {
  state: sv('found'),
  name: sv(meta.name),
  title: sv(meta.title),
  year: iv(meta.year),
  tmdbId: iv(meta.id),
  type: sv(meta.type),
  poster: sv(poster),
  links: { arrayValue: { values: [{ mapValue: { fields: { u: sv(link), q: iv(0) } } }] } },
  runId: sv(runId),
  src: sv('app'),
  at: iv(Date.now()),
};
if (dv) fields.dv = { booleanValue: true };
await fs.createDoc('prepjobs', jobId, fields);
await putRun({ state: sv('queued'), stage: sv('queue'), link: sv(link), name: sv(meta.title), poster: sv(poster), tmdbId: iv(meta.id), jobId: sv(jobId) });
out({ ok: true, runId, jobId, title: meta.title, year: meta.year, tmdbId: meta.id, type: meta.type, poster });
