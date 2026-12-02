// tools/release_verify.mjs - التحقق بعد النشر: كل سطح لازم يقدّم نفس النسخة بالظبط، وإلا نفشل بصوت عالي.
// node tools/release_verify.mjs            (يقرا المتوقع من config/app نفسه: أحدث نسخة معلنة)
// node tools/release_verify.mjs --code 103 --name 2.8.19 --sha <hex> --size <bytes>
// Env: FB_KEY (اختياري), GL_TOKEN (اختياري لفحص حزمة GitLab), GL_PROJECT_ID (افتراضي 89597563).
const KEY = process.env.FB_KEY || 'AIzaSyDlEh6-H-kMIFcMGPmw-KTml1LMVAy1-FU';
const PROJECT = process.env.FB_PROJECT || 'filmko-main';
const BASE = `https://firestore.googleapis.com/v1/projects/${PROJECT}/databases/(default)/documents`;
const arg = (n) => { const i = process.argv.indexOf('--' + n); return i > 0 ? (process.argv[i + 1] || '') : ''; };

const cfgRes = await fetch(`${BASE}/config/app?key=${KEY}`);
const cfg = (await cfgRes.json()).fields || {};
const cfgv = (k) => cfg[k]?.stringValue ?? cfg[k]?.integerValue ?? '';

const want = {
  code: arg('code') || String(cfgv('latestCode')),
  name: arg('name') || String(cfgv('latestName')),
  sha: (arg('sha') || String(cfgv('apkSha256'))).toLowerCase(),
  size: Number(arg('size') || cfgv('apkSize') || 0),
};
const CERT = String(cfgv('certSha256')).toLowerCase();

const sha256 = async (buf) => {
  const h = await crypto.subtle.digest('SHA-256', buf);
  return [...new Uint8Array(h)].map((b) => b.toString(16).padStart(2, '0')).join('');
};

const rows = [];
const add = (surface, ok, detail) => { rows.push({ surface, ok, detail }); };

// 1) the update gate: what the app is told to install
const gateOk = String(cfgv('latestCode')) === want.code && String(cfgv('latestName')) === want.name
  && String(cfgv('apkSha256')).toLowerCase() === want.sha && Number(cfgv('apkSize')) === want.size
  && CERT.length === 64;
add('config/app (update gate)', gateOk, `code=${cfgv('latestCode')} name=${cfgv('latestName')} minCode=${cfgv('minCode')} size=${cfgv('apkSize')} sha=${String(cfgv('apkSha256')).slice(0, 12)}… cert=${CERT.slice(0, 12)}…`);
const minOk = Number(cfgv('minCode')) <= Number(want.code);
add('minCode not ahead of latest', minOk, `minCode=${cfgv('minCode')} latest=${want.code}`);

// 2) every URL the app can download from, plus the GitLab package
const urls = new Set();
if (cfgv('apkUrl')) urls.add(String(cfgv('apkUrl')));
if (cfgv('apkUrl2')) urls.add(String(cfgv('apkUrl2')));
for (const v of (cfg.apkUrls?.arrayValue?.values || [])) if (v.stringValue) urls.add(v.stringValue);
// the primary release asset (filmko-videos) is not in config, so it is passed in explicitly
for (const u of (process.env.EXTRA_URLS || '').split(',').map((x) => x.trim()).filter(Boolean)) urls.add(u);
if (process.env.GL_TOKEN) urls.add(`https://gitlab.com/api/v4/projects/${process.env.GL_PROJECT_ID || '89597563'}/packages/generic/filmko-app/${want.name}/filmko.apk`);

for (const u of urls) {
  try {
    const h = { 'User-Agent': 'filmko-release-verify' };
    if (u.includes('gitlab.com/api/')) h['PRIVATE-TOKEN'] = process.env.GL_TOKEN;
    if (u.includes('github.com/') && process.env.GH_TOKEN) h['Authorization'] = 'Bearer ' + process.env.GH_TOKEN;
    const r = await fetch(u, { headers: h, redirect: 'follow', signal: AbortSignal.timeout(180000) });
    if (!r.ok) { add(u, false, 'HTTP ' + r.status); continue; }
    const buf = new Uint8Array(await r.arrayBuffer());
    const s = await sha256(buf);
    const ok = s === want.sha && (!want.size || buf.length === want.size);
    add(u, ok, `${buf.length} bytes sha=${s.slice(0, 12)}…`);
  } catch (e) { add(u, false, String(e.message).slice(0, 80)); }
}

for (const r of rows) console.log(`${r.ok ? 'OK  ' : 'FAIL'}  ${r.surface}\n        ${r.detail}`);
const bad = rows.filter((r) => !r.ok);
console.log(JSON.stringify({ expected: want, surfaces: rows.length, failed: bad.length }));
if (bad.length) { console.error('RELEASE VERIFY FAILED: ' + bad.map((b) => b.surface).join(' | ')); process.exit(1); }
console.log('RELEASE VERIFY PASSED');
