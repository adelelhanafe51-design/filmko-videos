// قراءة فقط: جلسة Chromium حقيقية نضيفة على CI لكل موقع، بدون أي انتحال أو تجاوز. بتسجّل هل الموقع رد بتحدي ولا بنتايج.
import { chromium } from 'playwright';
const sites = (process.env.SITES || 'https://cimanow.cc,https://arabcima.net,https://getcima.net,https://cimamix.net,https://mazya.tv').split(',');
const q = encodeURIComponent(process.env.Q || 'العنكبوت');
const b = await chromium.launch({ headless: process.env.HEADLESS !== 'false' });
for (const site of sites) {
  const ctx = await b.newContext({ locale: 'ar-EG' });
  const p = await ctx.newPage();
  let status = '?';
  try {
    const r = await p.goto(`${site}/?s=${q}`, { waitUntil: 'load', timeout: 40000 });
    status = r ? r.status() : 'none';
    await p.waitForTimeout(8000);
    const title = (await p.title()).slice(0, 50);
    const body = (await p.innerText('body').catch(() => '')).slice(0, 100).replace(/\s+/g, ' ');
    const n = await p.$$eval('a', (as) => as.filter((a) => /العنكبوت|%d8%a7%d9%84%d8%b9%d9%86%d9%83%d8%a8%d9%88%d8%aa/i.test(decodeURIComponent(a.href).toLowerCase() + a.href + a.textContent)).length);
    const ch = Number(status) >= 400 || /لحظة|just a moment|checking|verify|captcha|cloudflare/i.test(title + body);
    console.log('PROBE ' + JSON.stringify({ site, status, title, matches: n, challenge: ch, body: body.slice(0, 60) }));
  } catch (e) {
    console.log('PROBE ' + JSON.stringify({ site, status, error: String(e.message).slice(0, 80) }));
  }
  await ctx.close();
}
await b.close();
