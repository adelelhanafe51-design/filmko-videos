// tools/title_audit.mjs - post-publish self-check. Every title must have the full schema, sit in a valid home section,
// and must not carry stale GitHub-release mirror urls. Auto-fixes what TMDb can derive; alerts (config/alerts) for the rest.
import { fsToken, fsClient, strField, intField, sv } from './fs.mjs';
import { makeTmdb, castFor, arr } from './actors.mjs';
import { iv } from './fs.mjs';
import { schemaFields, missingTitleFields } from './schema.mjs';
const { token, project } = await fsToken(process.env.FIREBASE_SA);
const fs = fsClient(token, project);
const kd = await fs.getDoc('secrets/tmdb');
const tmdb = makeTmdb(strField(kd, 'key') || strField(kd, 'api_key') || strField(kd, 'v3'));
const alerts = []; let fixed = 0;
const titles = await fs.listDocs('titles', 300);
for (const d of titles) {
  const id = d.name.split('/').pop(); let f = d.fields || {};
  let miss = missingTitleFields(f);
  if (miss.length) {
    const tid = intField(d, 'tmdbId');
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
    if (miss.length) alerts.push(`عنوان «${strField(d, 'name') || id}» ناقص: ${miss.join(', ')}`);
  }
  // every cast member needs an actors/<id> doc with photo or bio (the app shows the avatar and profile card from it)
  try {
    const ids = (f.castIds?.arrayValue?.values || []).map((v) => v.integerValue).filter(Boolean);
    let bad = false;
    for (const aid of ids) { const a = await fs.getDoc(`actors/${aid}`).catch(() => null); if (!a || !(strField(a, 'photo') || strField(a, 'bio'))) { bad = true; break; } }
    if ((!ids.length && f.cast?.arrayValue?.values?.length) || bad) {
      const tid = intField(d, 'tmdbId');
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
console.log(`audited ${titles.length} titles, fixed ${fixed}, alerts ${alerts.length}`);
if (alerts.length) {
  const cur = await fs.getDoc('config/alerts').catch(() => null);
  let items = []; try { items = JSON.parse(strField(cur, 'items') || '[]'); } catch {}
  items = items.filter((i) => !String(i.text).startsWith('[audit]'));
  for (const a of alerts) items.push({ level: 'warn', text: `[audit] ${a}`, at: Date.now() });
  await fs.patchDoc('config/alerts', { items: sv(JSON.stringify(items)) });
  console.error(alerts.join('\n')); process.exit(1);
}
