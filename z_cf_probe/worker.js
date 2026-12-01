// قراءة فقط: Worker بهويته الطبيعية (من غير أي User-Agent مزيف) بيجيب صفحة بحث cimanow ويرجّع الحالة والعنوان بس.
export default {
  async fetch(req) {
    const out = [];
    for (const u of ['https://cimanow.cc/?s=%D8%A7%D9%84%D8%B9%D9%86%D9%83%D8%A8%D9%88%D8%AA', 'https://cimanow.cc/robots.txt']) {
      try {
        const r = await fetch(u, { redirect: 'follow' });
        const t = await r.text();
        const m = t.match(/<title>([^<]{0,60})/);
        out.push({ u, status: r.status, title: m ? m[1] : '', hits: (t.match(/%d8%a7%d9%84%d8%b9%d9%86%d9%83%d8%a8%d9%88%d8%aa/gi) || []).length, len: t.length });
      } catch (e) { out.push({ u, error: String(e).slice(0, 80) }); }
    }
    return new Response(JSON.stringify(out), { headers: { 'content-type': 'application/json' } });
  },
};
