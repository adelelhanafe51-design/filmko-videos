// tools/title_audit.mjs - post-publish self-check. Every title must have the full schema, sit in a valid home section,
// and must not carry stale GitHub-release mirror urls. Auto-fixes what TMDb can derive; alerts (config/alerts) for the rest.
import { fsToken, fsClient, strField, intField, sv, sealDec, secretMap } from './fs.mjs';
import { makeTmdb, castFor, arr } from './actors.mjs';
import { iv } from './fs.mjs';
import { schemaFields, missingTitleFields } from './schema.mjs';
const { token, project } = await fsToken(process.env.FIREBASE_SA);
const fs = fsClient(token, project);
const kd = secretMap('secrets/tmdb', await fs.getDoc('secrets/tmdb'), process.env.SEAL_KEY);
const tmdb = makeTmdb(kd.key || kd.api_key || kd.v3);
const alerts = []; const soft = new Set(); let fixed = 0;
const titles = await fs.listDocs('titles', 300);
for (const d of titles) {
  const id = d.name.split('/').pop(); let f = d.fields || {};
  let miss = missingTitleFields(f);
  if (miss.length) {
    const tid = intField(d, 'tmdbId') || (Number(strField(d, 'tmdbId')) || null);   // some docs carry tmdbId as a string
    if (tid) {
      try {
        const sf = await schemaFields(tmdb, strField(d, 'type') === 'series' ? 'tv' : 'movie', tid);
        const patch = {}; for (const k of miss.map((m) => m.replace(/\(.*/, ''))) if (sf[k] && (!(k in f) || k === 'section')) patch[k] = sf[k];
        if (!('createdAt' in f)) patch.createdAt = { integerValue: String(Date.now()) };
        if (!('published' in f)) patch.published = { booleanValue: false };
        if (Object.keys(patch).length) { await fs.patchDoc(`titles/${id}`, patch); fixed++; console.log(`fixed ${id}: ${Object.keys(patch).join(',')}`); }
        f = { ...f, ...patch }; miss = missingTitleFields(f);
      } catch (e) { console.error(`autofix ${id} failed: ${e.message}`); }
    }
    if (miss.length) {
      // a draft may still be incomplete; a published title must never be. The alert is recorded either way.
      const t = `عنوان «${strField(d, 'name') || id}» ناقص: ${miss.join(', ')}`;
      alerts.push(t);
      if (!f.published?.booleanValue) soft.add(t);
    }
  }
  // every cast member needs an actors/<id> doc with photo or bio (the app shows the avatar and profile card from it)
  try {
    const ids = (f.castIds?.arrayValue?.values || []).map((v) => v.integerValue).filter(Boolean);
    let bad = false;
    for (const aid of ids) { const a = await fs.getDoc(`actors/${aid}`).catch(() => null); if (!a || !(strField(a, 'photo') || strField(a, 'bio'))) { bad = true; break; } }
    if ((!ids.length && f.cast?.arrayValue?.values?.length) || bad) {
      let tid = intField(d, 'tmdbId');
      if (!tid) {
        // no tmdbId: match by exact title + year (strict, so a wrong film never gets another film's cast)
        try {
          const nm = (strField(d, 'name') || '').trim(); const yr = String(intField(d, 'year') || strField(d, 'year') || '').slice(0, 4);
          const kind = strField(d, 'type') === 'series' ? 'tv' : 'movie';
          const norm = (x) => String(x || '').toLowerCase().replace(/[^\p{L}\p{N}]+/gu, '');
          if (nm && /^\d{4}$/.test(yr)) {
            const q = await tmdb(`/search/${kind}`, { query: nm, language: 'ar', ...(kind === 'movie' ? { year: yr } : { first_air_date_year: yr }) });
            const hit = (q.results || []).find((x) => [x.title, x.original_title, x.name, x.original_name].some((n) => norm(n) === norm(nm)) && String(x.release_date || x.first_air_date || '').startsWith(yr));
            if (hit) { tid = hit.id; await fs.patchDoc(`titles/${id}`, { tmdbId: iv(hit.id) }, ['tmdbId']); fixed++; console.log(`matched tmdbId ${hit.id} for ${id}`); }
          }
        } catch (e) { console.error(`tmdb match ${id}: ${e.message}`); }
      }
      if (tid) {
        const r = await castFor(tmdb, fs, strField(d, 'type') === 'series' ? 'tv' : 'movie', tid);
        if (r.cast.length) { await fs.patchDoc(`titles/${id}`, { cast: arr(r.cast, sv), castIds: arr(r.ids, iv) }, ['cast', 'castIds']); fixed++; console.log(`fixed actors for ${id}`); }
        else alerts.push(`«${strField(d, 'name') || id}»: بيانات الممثلين ناقصة وTMDb ما رجعش ممثلين`);
      }
    }
  } catch (e) { console.error(`actors check ${id}: ${e.message}`); }
  if (f.published?.booleanValue) {
    const vm = await fs.getDoc(`vmirrors/${id}`).catch(() => null);
    const s = JSON.stringify(vm?.fields || {});
    if (/github\.com\/[^"]*\/releases\/download/.test(s)) alerts.push(`«${strField(d, 'name') || id}»: مرايا قديمة على GitHub في vmirrors`);
  }
}
// support chat: a message left unanswered (status still "new") for 20+ minutes means the intake or chat path is stuck
try {
  const ms = await fs.listDocs('adminsupport/main/msgs', 300);
  const rows = ms.map((d) => ({ from: strField(d, 'from'), at: intField(d, 'at') || 0 })).sort((x, y) => y.at - x.at);
  // the newest message is from the admin and nothing (system ack or reply) followed it for 20+ minutes
  if (rows[0] && rows[0].from === 'admin' && Date.now() - rows[0].at > 20 * 60_000) alerts.push('رسالة دعم لسه من غير رد بقالها أكتر من 20 دقيقة (فحص الدردشة)');
} catch (e) { alerts.push('تعذر فحص دردشة الدعم: ' + e.message); }
// rules drift probe: the public (unauthenticated) reads the app needs must work; a rolled-back ruleset shows up as 403 here
for (const [path, what] of [['actors/230737', 'actors'], ['config/app', 'config/app']]) {
  try {
    const r = await fetch(`https://firestore.googleapis.com/v1/projects/${project}/databases/(default)/documents/${path}`);
    if (path.startsWith('actors') && r.status === 404) continue;   // doc may not exist; 404 means rules allowed the read
    if (r.status === 403) alerts.push(`قواعد Firestore المنشورة بتمنع قراءة ${what} (ممكن نسخة قديمة اترجّعت): انشر firestore.rules من المصدر`);
  } catch (e) { console.error('rules probe', e.message); }
}
// ad gate health: the sealed config/support link must answer, because the app gate has no timed bypass
try {
  if (process.env.SEAL_KEY) {
    const sd = await fs.getDoc('config/support');
    const cfg = sd && strField(sd, '_c') ? sealDec(process.env.SEAL_KEY, 'support', strField(sd, '_c')) : null;
    if (cfg && cfg.enabled) {
      const urls = (cfg.links || []).map((l) => l.url).filter(Boolean);
      if (!urls.length) alerts.push('بوابة الإعلان مفعّلة بدون أي رابط');
      for (const u of urls) {
        let ok = false;
        for (let i = 0; i < 2 && !ok; i++) {
          try { const r = await fetch(u, { redirect: 'follow', signal: AbortSignal.timeout(15000) }); ok = r.status < 500 && r.status !== 404 && r.status !== 410; } catch { /* retry */ }
        }
        if (!ok) alerts.push('رابط الإعلان مش بيرد: المشاهدين هيفضلوا على التحميل لحد ما يرجع أو تقفل بوابة الإعلانات من لوحة الأدمن');
      }
    }
  }
} catch (e) { console.error('ad health', e.message); }
console.log(`audited ${titles.length} titles, fixed ${fixed}, alerts ${alerts.length}`);
if (alerts.length) {
  const cur = await fs.getDoc('config/alerts').catch(() => null);
  let items = []; try { items = JSON.parse(strField(cur, 'items') || '[]'); } catch {}
  items = items.filter((i) => !String(i.text).startsWith('[audit]'));
  for (const a of alerts) items.push({ level: 'warn', text: `[audit] ${a}`, at: Date.now() });
  await fs.patchDoc('config/alerts', { items: sv(JSON.stringify(items)) });
  const hard = alerts.filter((a) => !soft.has(a));
  console.error(alerts.join('\n'));
  if (hard.length) process.exit(1);
  console.log(`draft-only alerts: ${alerts.length} (nothing published is affected)`);
}
