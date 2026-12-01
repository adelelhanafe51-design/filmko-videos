// قراءة فقط: جلسة Chromium حقيقية نضيفة على CI، بدون أي انتحال أو تجاوز. بتسجّل هل الموقع رد بصفحة تحدي ولا بنتايج.
import { chromium } from 'playwright';
const site = 'https://cimanow.cc';
const q = encodeURIComponent('العنكبوت');
const b = await chromium.launch({ headless: true });
const ctx = await b.newContext({ locale: 'ar-EG' });
const p = await ctx.newPage();
const r = await p.goto(`${site}/?s=${q}`, { waitUntil: 'load', timeout: 45000 }).catch((e) => ({ status: () => 'ERR ' + e.message.slice(0, 80) }));
await p.waitForTimeout(8000);
const title = await p.title();
const n = await p.$$eval('a', (as) => as.filter((a) => /%d8%a7%d9%84%d8%b9%d9%86%d9%83%d8%a8%d9%88%d8%aa|العنكبوت/i.test(a.href + a.textContent)).length).catch(() => -1);
const body = (await p.innerText('body').catch(() => '')).slice(0, 120).replace(/\s+/g, ' ');
const challenge = /just a moment|checking your browser|verify you are human|cloudflare|captcha/i.test(title + ' ' + body);
console.log(JSON.stringify({ status: typeof r.status === 'function' ? r.status() : '?', title: title.slice(0, 60), matches: n, challenge }));
await b.close();
