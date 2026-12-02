// tools/play_test.mjs - اختبار تشغيل حقيقي بعد النشر: بنقرا الفيلم زي ما المشغل بيقراه ونتأكد إنه مبيقطعش.
// node tools/play_test.mjs --title <id> | --all
// اللي بيحصل: بناخد روابط التشغيل flk:// من مستند العنوان، بنجيب مراياها من vmirrors، بنحل المرايا
// غير المباشرة من الووركر بتوكن مستخدم مجهول (زي التطبيق بالظبط)، وبعدين بنطلب الملف على قطع متسلسلة
// من أول بايت لآخر بايت. أي قطعة مش بترد 206 أو بترجع HTML أو الملف بيقف قبل الآخر = الفيلم متقطع.
// Env: FB_KEY (مفتاح الويب) أو FB_KEY_FILE. اختياري: WORKER (افتراضيًا ووركر filmko-cron), CHUNK_MB (افتراضي 4).
const KEY = process.env.FB_KEY || 'AIzaSyDlEh6-H-kMIFcMGPmw-KTml1LMVAy1-FU';
const PROJECT = process.env.FB_PROJECT || 'filmko-main';
const WORKER = (process.env.WORKER || 'https://filmko-cron.maser0000000.workers.dev').replace(/\/$/, '');
const CHUNK = Math.max(1, Number(process.env.CHUNK_MB || 4)) * 1024 * 1024;
const arg = (n) => { const i = process.argv.indexOf('--' + n); return i > 0 ? (process.argv[i + 1] || '') : ''; };
const BASE = `https://firestore.googleapis.com/v1/projects/${PROJECT}/databases/(default)/documents`;

let TOK = '';
const getDoc = async (p) => {
  const h = TOK ? { Authorization: 'Bearer ' + TOK } : {};
  const r = await fetch(`${BASE}/${p}?key=${KEY}`, { headers: h });
  if (!r.ok) return null;
  return r.json();
};
const listDocs = async (c) => {
  const r = await fetch(`${BASE}/${c}?pageSize=300&key=${KEY}`);
  if (!r.ok) return [];
  return (await r.json()).documents || [];
};

// نفس شكل الرابط المحايد اللي التطبيق بيقبله
const RX = /^flk:\/\/([a-z0-9]+)\/([A-Za-z0-9._-]+)\.flk$/;

async function anonToken() {
  try {
    const r = await fetch(`https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=${KEY}`, {
      method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ returnSecureToken: true }),
    });
    const j = await r.json();
    return j.idToken || '';
  } catch { return ''; }
}

const resolveRef = async (u, tok) => {
  if (u.startsWith('http')) return u;
  if (!(u.startsWith('tg://') || u.startsWith('kd://') || u.startsWith('mf://'))) return '';
  if (!tok) return '';
  try {
    const r = await fetch(`${WORKER}/resolve?ref=${encodeURIComponent(u)}&t=${encodeURIComponent(tok)}`, { redirect: 'manual' });
    if (r.status >= 300 && r.status < 400) return r.headers.get('location') || '';
    if (r.ok) { const t = await r.text(); return /^https?:\/\//.test(t.trim()) ? t.trim() : ''; }
    return '';
  } catch { return ''; }
};

// لاعب حقيقي: يقرا من أول بايت لآخر بايت بقطع متسلسلة، وبيوقف عند أول قطعة مش رادة
async function streamTest(u) {
  const out = { url: u.slice(0, 90) + (u.length > 90 ? '…' : ''), ok: false, bytes: 0, total: 0, chunks: 0, failAt: null, reason: '' };
  try {
    const r0 = await fetch(u, { headers: { Range: 'bytes=0-0', 'User-Agent': 'filmko-playtest' }, signal: AbortSignal.timeout(20000) });
    const ct0 = (r0.headers.get('content-type') || '').toLowerCase();
    if (ct0.includes('text/html')) { out.reason = 'بيرجع صفحة HTML مش ملف'; return out; }
    if (!(r0.status === 206 || r0.status === 200)) { out.reason = 'الطلب الأول رد ' + r0.status; return out; }
    const cr = r0.headers.get('content-range') || '';
    const total = cr.includes('/') ? Number(cr.split('/').pop()) : Number(r0.headers.get('content-length') || 0);
    try { await r0.body?.cancel(); } catch {}
    if (!total) { out.reason = 'مش معروف حجم الملف (مفيش Content-Range)'; return out; }
    out.total = total;
    for (let off = 0; off < total; off += CHUNK) {
      const end = Math.min(off + CHUNK - 1, total - 1);
      let ok = false, got = 0;
      for (let attempt = 0; attempt < 2 && !ok; attempt++) {
        try {
          const r = await fetch(u, { headers: { Range: `bytes=${off}-${end}`, 'User-Agent': 'filmko-playtest' }, signal: AbortSignal.timeout(45000) });
          if (r.status !== 206 && !(off === 0 && r.status === 200)) { out.reason = `قطعة ${off}: رد ${r.status}`; continue; }
          const buf = new Uint8Array(await r.arrayBuffer());
          got = buf.length;
          if (got !== end - off + 1) { out.reason = `قطعة ${off}: وصل ${got} بدل ${end - off + 1}`; continue; }
          ok = true;
        } catch (e) { out.reason = `قطعة ${off}: ${String(e.message).slice(0, 50)}`; }
      }
      if (!ok) { out.failAt = off; return out; }
      out.bytes += got; out.chunks++;
    }
    out.ok = out.bytes === total;
    if (!out.ok) out.reason = `اتقرا ${out.bytes} من ${total}`;
    return out;
  } catch (e) { out.reason = String(e.message).slice(0, 80); return out; }
}

async function testTitle(tid) {
  const d = await getDoc(`titles/${tid}`);
  if (!d) return { title: tid, ok: false, reason: 'مفيش مستند للعنوان' };
  const f = d.fields || {};
  const name = f.name?.stringValue || tid;
  const refs = [];
  for (const [k, v] of Object.entries(f)) {
    const s = v?.stringValue || '';
    const m = RX.exec(s);
    if (m && (k === 'main' || /^play|^dl/.test(k))) refs.push({ field: k, id: m[1], file: m[2] });
  }
  if (!refs.length) return { title: name, id: tid, ok: false, reason: 'مفيش روابط تشغيل منشورة' };
  const tok = TOK || await anonToken();
  TOK = tok;
  const results = [];
  for (const r of refs.slice(0, 6)) {
    const vm = await getDoc(`vmirrors/${r.id}`);
    const list = vm?.fields?.[r.file.replace(/[^A-Za-z0-9]/g, '_')]?.arrayValue?.values || [];
    const urls = [];
    for (const x of list) { const u = x.stringValue || ''; const d2 = await resolveRef(u, tok); if (d2) urls.push(d2); }
    if (!urls.length) { results.push({ field: r.field, ok: false, reason: 'مفيش مرايا شغالة' }); continue; }
    const t = await streamTest(urls[0]);
    results.push({ field: r.field, ...t });
  }
  const bad = results.filter((x) => !x.ok);
  return { title: name, id: tid, ok: bad.length === 0, checked: results.length, broken: bad, results };
}

const one = arg('title');
const list = one ? [one] : (await listDocs('titles')).map((x) => x.name.split('/').pop());
const report = [];
for (const tid of list) {
  const r = await testTitle(tid);
  report.push(r);
  console.log(JSON.stringify(r));
}
const failed = report.filter((r) => !r.ok);
console.log(JSON.stringify({ summary: { titles: report.length, ok: report.length - failed.length, broken: failed.length, brokenTitles: failed.map((f) => f.title) } }));
process.exit(failed.length ? 1 : 0);
