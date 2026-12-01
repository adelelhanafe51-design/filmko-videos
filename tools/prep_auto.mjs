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
// فحص "الملف بيظهر فعلًا" (طلب 6:10): مش كفاية status — لازم المحتوى يكون فيديو/ملف حقيقي مش صفحة HTML
// ولا ملف مزيف صغير. لو الفحص فشل السيرفر يتخطى للتالي في السلسلة (jetload <- vk <- reva).
async function alive(u) {
  for (const method of ['GET']) {
    try {
      const r = await fetch(u, { method, headers: { Range: 'bytes=0-1', 'User-Agent': 'Mozilla/5.0', Referer: 'https://cimanow.cc/' }, redirect: 'follow', signal: AbortSignal.timeout(12000) });
      if (r.status >= 400) continue;
      const ct = (r.headers.get('content-type') || '').toLowerCase();
      const cr = r.headers.get('content-range') || '';
      const total = cr.includes('/') ? Number(cr.split('/').pop()) : Number(r.headers.get('content-length') || 0);
      try { await r.body?.cancel(); } catch {}
      if (ct.includes('text/html')) { console.log('probe reject (html page, not a file)', u.slice(0, 90)); continue; }
      // ملف الفيديو الحقيقي بيبقى بمئات الميجا على الأقل؛ أصغر من 10 ميجا = مزيف/صفحة خطأ
      if (total && total < 10 * 1024 * 1024) { console.log('probe reject (decoy size ' + total + ')', u.slice(0, 90)); continue; }
      if (!(ct.includes('video') || ct.includes('octet-stream') || ct.includes('mp4') || !ct)) { console.log('probe reject (ct ' + ct.slice(0, 40) + ')', u.slice(0, 90)); continue; }
      return true;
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
  // srv = server tag from the relay harvest (jetload|vk|reva|other). سلسلة التفضيل (قرار 5:43 + 6:09):
  // jetload المحلول طازجًا أولًا، ثم vk الثابت، ثم reva، ثم الباقي. الريلي يتحقق من كل سيرفر
  // (بالبايت أو بالمدة/ffprobe) قبل التسليم، ولو سيرفر فشل ينزل للتالي في السلسلة.
  const SRV_RANK = { jetload: 0, vk: 1, reva: 2 };
  const srvRank = (x) => (x in SRV_RANK ? SRV_RANK[x] : 3);
  const links = (j.fields?.links?.arrayValue?.values || []).map((v) => {
    const f = v.mapValue.fields;
    const u = strField({ fields: f }, 'u');
    let srv = strField({ fields: f }, 'srv');
    if (!srv) srv = /jetload/i.test(u) ? 'jetload' : /vk\.(ru|com)|vkuser/i.test(u) ? 'vk' : /reva\./i.test(u) ? 'reva' : 'other';
    return { u, q: intField({ fields: f }, 'q') || 0, s: intField({ fields: f }, 's') || 0, e: intField({ fields: f }, 'e') || 0, n: '', srv };
  });
  // تكميل المواسم (6:12): وظيفة الموسم بتحمل رقم الموسم — أي لينك جاي من غير موسم ياخد موسم الوظيفة
  const jobSeason = intField(j, 'season') || 0;
  if (jobSeason) for (const l of links) if (!l.s) l.s = jobSeason;
  const note = (st, extra = {}) => fs.patchDoc(`prepjobs/${jid}`, { state: sv(st), ...extra }, ['state', ...Object.keys(extra)]);

  if (!tmdbId) { await note('failed', { note: sv('مفيش تعريف TMDb — اكتب الاسم تاني من القسم') }); continue; }

  // compare + verify: keep only links that answer, best quality first.
  // dv=true means the DEVICE already verified them (signed CDN tokens are IP-bound to the device,
  // so a server-side probe would 403 them even when they play) -> trust the device check.
  // dv=true: الجهاز نفسه فحص. vb=true: اتفحصت بمتصفح حقيقي من الريلي (طلب Range بالـReferer + مطابقة الحجم) —
  // لينكات زي reva بترجع ملف مزيف صغير بدون Referer فالفحص السيرفري العادي بيعمل false-pass، وجetload بيعمل 403 للسيرفرات
  const devVerified = j.fields?.dv?.booleanValue === true || j.fields?.vb?.booleanValue === true;
  const checked = [];
  if (devVerified) { checked.push(...links.slice(0, 40)); console.log(jid, 'device/browser-verified links: skip server probe'); }
  else { for (const l of links.slice(0, 40)) if (await alive(l.u)) checked.push(l); }
  if (!checked.length) { await note('failed', { note: sv('كل اللينكات اللي لقاها مش شغالة') }); console.log(jid, 'no live links'); continue; }
  checked.sort((a, b) => b.q - a.q);

  // التهيئة منتج نقي: تنظّم وتسلّم بس — قرارات "موجود في المكتبة؟ يتخطّى؟ يضيف على مسلسل؟ ينشئ جديد؟" كلها في المهام (support_intake)
  let pick;
  if (ctype === 'tv') {
    // لينك واحد لكل حلقة: أعلى جودة، والترتيب مسلسل <- موسم <- حلقة
    const byEp = new Map();
    for (const l of checked) {
      const k = l.s + ':' + l.e;
      const cur = byEp.get(k);
      // لينك واحد لكل حلقة: أعلى جودة أولًا، وعند التساوي ترتيب سلسلة السيرفرات (jetload <- vk <- reva <- الباقي)
      if (!cur || l.q > cur.q || (l.q === cur.q && srvRank(l.srv) < srvRank(cur.srv))) byEp.set(k, l);
    }
    pick = [...byEp.values()].sort((a, b) => (a.s - b.s) || (a.e - b.e));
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
