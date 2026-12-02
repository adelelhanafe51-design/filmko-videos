// tools/intake.mjs - مدخل السلسلة: لينك واحد داخل، والباقي بيتعمل لوحده.
// الاستخدام: node tools/intake.mjs --link "<url>" [--page-title "..."] [--poster "<url>"] [--dv] [--run <id>]
//
// اللي بيحصل هنا (بدون أي حاجة من المستخدم):
//   1) اللينك بيتفحص شكله.
//   2) الاسم اللي هيتبني عليه التعريف: عنوان الصفحة اللي التطبيق قراه وقت النسخ، وإلا آخر جزء من اللينك.
//   3) التعريف من TMDb: الاسم لازم يطابق بدرجة كافية، والبوستر لازم يكون موجود فعلاً ويرد كصورة.
//   4) لو الاسم أو البوستر مش متأكد منهم -> الوظيفة بتتوقف بسبب واضح ومفيش أي نشر.
//   5) لو تمام -> صف في prepjobs (state=found) + صف في runs للتطبيق. الباقي (فحص اللينك، الكارت،
//      التنزيل، التشفير، الرفع، الميرور، النشر) بيكمله prep_auto/support_intake/publish_ext لوحده.
// Env: FIREBASE_SA, SEAL_KEY (لمفتاح TMDb), TMDB_API_KEY (اختياري لو المفتاح في البيئة).
import { fsToken, fsClient, strField, intField, secretMap, sv, iv } from './fs.mjs';
import { makeTmdb } from './actors.mjs';

const arg = (n) => { const i = process.argv.indexOf('--' + n); return i > 0 ? (process.argv[i + 1] || '') : ''; };
const flag = (n) => process.argv.includes('--' + n);
const say = (m) => console.log(m);

const link = arg('link').trim();
const pageTitle = arg('page-title').trim();
const posterIn = arg('poster').trim();
const dv = flag('dv');
const runId = arg('run') || ('r' + Date.now().toString(36) + Math.random().toString(36).slice(2, 7));

const { token, project } = await fsToken(process.env.FIREBASE_SA);
const fs = fsClient(token, project);

const stop = async (reasonAr, extra = {}) => {
  await fs.createDoc('runs', runId, {
    state: sv('stopped'), reasonAr: sv(reasonAr), link: sv(link), at: iv(Date.now()),
    stage: sv('verify'), ...extra,
  }).catch(async () => {
    await fs.patchDoc(`runs/${runId}`, { state: sv('stopped'), reasonAr: sv(reasonAr), stage: sv('verify'), ...extra }).catch(() => {});
  });
  say('STOPPED: ' + reasonAr);
  process.exit(0);
};

// ---- 1) shape of the link ----
if (!/^https?:\/\/[^\s"'<>]+$/i.test(link) || link.length > 2000) await stop('اللينك مش شكله لينك صالح');

// ---- 2) the name to look up ----
function nameFromUrl(u) {
  try {
    const p = new URL(u).pathname;
    const seg = p.split('/').filter(Boolean).pop() || '';
    return decodeURIComponent(seg).replace(/\.(html?|php|mp4|mkv)$/i, '').replace(/[-_+]+/g, ' ').trim();
  } catch { return ''; }
}
const rawName = (pageTitle || nameFromUrl(link) || '').replace(/\s+/g, ' ').trim();
if (!rawName) await stop('مفيش اسم أقدر أتأكد منه من اللينك');

// strip site suffixes and common noise, keep the film name
const cleanName = rawName
  .replace(/\s*[|•·–-]\s*(سيما\s*ناو|سيمانو|Cima\s*Now|Cimanow|مشاهدة|تحميل|فيلم|مسلسل).*$/i, '')
  .replace(/^\s*(مشاهدة|تحميل)\s+(فيلم|مسلسل)\s*/i, '')
  .replace(/\s*(اون لاين|أون لاين|online)\s*$/i, '')
  .trim();
if (!cleanName) await stop('الاسم اللي في اللينك مش واضح');

// ---- 3) TMDb ----
const kd = secretMap('secrets/tmdb', await fs.getDoc('secrets/tmdb'), process.env.SEAL_KEY);
const tmdb = makeTmdb(process.env.TMDB_API_KEY || kd.key || kd.api_key || kd.v3);

const norm = (s) => String(s || '').toLowerCase()
  .replace(/[أإآ]/g, 'ا').replace(/ى/g, 'ي').replace(/ة/g, 'ه')
  .replace(/[^\p{L}\p{N}\s]/gu, ' ').replace(/\s+/g, ' ').trim();

function score(a, b) {
  const A = new Set(norm(a).split(' ').filter(Boolean));
  const B = new Set(norm(b).split(' ').filter(Boolean));
  if (!A.size || !B.size) return 0;
  let hit = 0; for (const w of A) if (B.has(w)) hit++;
  return hit / Math.max(A.size, B.size);
}

let best = null;
for (const type of ['movie', 'tv']) {
  let r;
  try { r = await tmdb(`/search/${type}`, { query: cleanName, language: 'ar', include_adult: 'false' }); } catch (e) { say('tmdb ' + type + ' err: ' + e.message); continue; }
  for (const m of (r.results || []).slice(0, 8)) {
    const name = m.title || m.name || '';
    const s = Math.max(score(cleanName, name), score(cleanName, m.original_title || m.original_name || ''));
    if (!best || s > best.s) best = { s, type, id: m.id, name, year: Number(String(m.release_date || m.first_air_date || '').slice(0, 4)) || 0, poster: m.poster_path || '' };
  }
}
// لازم تطابق واضح: الاسم اللي في اللينك والاسم في TMDb يتشاركوا كلمات كفاية
if (!best || best.s < 0.5) await stop(`مش متأكد من اسم الفيلم: «${cleanName}» مالوش مطابق واضح`, { name: sv(cleanName) });
if (!best.poster) await stop(`مفيش بوستر متأكد لـ«${best.name}»`, { name: sv(best.name) });

const poster = 'https://image.tmdb.org/t/p/w500' + best.poster;
// البوستر لازم يرد فعلًا كصورة قبل ما أي حاجة تتنشر
try {
  const pr = await fetch(poster, { method: 'GET', headers: { Range: 'bytes=0-2047', 'User-Agent': 'filmko-intake' }, signal: AbortSignal.timeout(15000) });
  const ct = (pr.headers.get('content-type') || '').toLowerCase();
  try { await pr.body?.cancel(); } catch {}
  if (pr.status >= 400 || !ct.startsWith('image/')) await stop(`البوستر مش صورة صالحة (${pr.status} ${ct || 'بدون نوع'})`, { name: sv(best.name) });
} catch (e) { await stop('البوستر مش راد: ' + String(e.message).slice(0, 60), { name: sv(best.name) }); }

// ---- 5) enqueue: the system creates the job itself ----
const jobId = 'p' + Date.now().toString(36) + Math.random().toString(36).slice(2, 8);
const fields = {
  state: sv('found'),
  name: sv(cleanName),
  title: sv(best.name),
  year: iv(best.year),
  tmdbId: iv(best.id),
  type: sv(best.type),
  poster: sv(poster),
  links: { arrayValue: { values: [{ mapValue: { fields: { u: sv(link), q: iv(0) } } }] } },
  runId: sv(runId),
  src: sv('app'),
  pageTitle: sv(rawName),
  at: iv(Date.now()),
};
if (dv) fields.dv = { booleanValue: true };
await fs.createDoc('prepjobs', jobId, fields);
await fs.createDoc('runs', runId, {
  state: sv('queued'), stage: sv('queue'), link: sv(link), name: sv(best.name), poster: sv(poster),
  tmdbId: iv(best.id), jobId: sv(jobId), at: iv(Date.now()),
}).catch(() => {});
say(JSON.stringify({ ok: true, runId, jobId, title: best.name, year: best.year, tmdbId: best.id, type: best.type, poster, score: Number(best.s.toFixed(2)) }, null, 1));
