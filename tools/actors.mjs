// tools/actors.mjs - actor profiles from TMDb, cached in Firestore actors/<tmdbPersonId>.
// Names are always Arabic when TMDb has an Arabic form (name or also_known_as); else the original name (nameFallback=true).
import { sv, iv } from './fs.mjs';

const AR = /[\u0600-\u06FF]/;
export function makeTmdb(key) {
  return async (path, params = {}) => {
    const u = new URL(`https://api.themoviedb.org/3${path}`);
    u.searchParams.set('api_key', key);
    for (const [k, v] of Object.entries(params)) u.searchParams.set(k, v);
    const r = await fetch(u);
    if (!r.ok) throw new Error(`tmdb ${path}: ${r.status}`);
    return r.json();
  };
}
const short = (t, n = 650) => {
  t = String(t || '').trim();
  if (t.length <= n) return t;
  const cut = t.slice(0, n); const i = Math.max(cut.lastIndexOf('. '), cut.lastIndexOf('۔'), cut.lastIndexOf('؟ '), cut.lastIndexOf('. '));
  return (i > 200 ? cut.slice(0, i + 1) : cut.replace(/\s+\S*$/, '')) + (i > 200 ? '' : '…');
};

// ---- Arabic cleanup (place of birth + bio typography) ----
const PLACES = { egypt: 'مصر', cairo: 'القاهرة', giza: 'الجيزة', alexandria: 'الإسكندرية', dakahlia: 'الدقهلية', sharqia: 'الشرقية', gharbia: 'الغربية', menoufia: 'المنوفية', qalyubia: 'القليوبية', beheira: 'البحيرة', 'kafr el-sheikh': 'كفر الشيخ', damietta: 'دمياط', 'port said': 'بورسعيد', ismailia: 'الإسماعيلية', suez: 'السويس', fayoum: 'الفيوم', 'beni suef': 'بني سويف', minya: 'المنيا', asyut: 'أسيوط', assiut: 'أسيوط', sohag: 'سوهاج', qena: 'قنا', luxor: 'الأقصر', aswan: 'أسوان', mansoura: 'المنصورة', tanta: 'طنطا', zagazig: 'الزقازيق', 'el mahalla el kubra': 'المحلة الكبرى', 'al mahallah al kubra': 'المحلة الكبرى', london: 'لندن', 'united kingdom': 'المملكة المتحدة', uk: 'المملكة المتحدة', 'united states': 'الولايات المتحدة', usa: 'الولايات المتحدة', 'new york': 'نيويورك', 'los angeles': 'لوس أنجلوس', california: 'كاليفورنيا', paris: 'باريس', france: 'فرنسا', lebanon: 'لبنان', beirut: 'بيروت', syria: 'سوريا', damascus: 'دمشق', jordan: 'الأردن', amman: 'عمان', iraq: 'العراق', baghdad: 'بغداد', kuwait: 'الكويت', 'saudi arabia': 'السعودية', riyadh: 'الرياض', morocco: 'المغرب', tunisia: 'تونس', algeria: 'الجزائر', palestine: 'فلسطين', sudan: 'السودان', italy: 'إيطاليا', germany: 'ألمانيا', canada: 'كندا', 'united arab emirates': 'الإمارات', dubai: 'دبي' };
export function arPlace(pl) {
  const t = String(pl || '').trim(); if (!t || AR.test(t)) return t;
  const parts = t.split(',').map((x) => x.trim().replace(/\s+(governorate|province|city)$/i, '')).filter(Boolean);
  const out = parts.map((x) => PLACES[x.toLowerCase()]);
  if (out.every(Boolean)) return out.join('، ');
  return t;   // unknown place: keep original rather than guess
}
const TITLE_FIX = [[/عالأصل دور/g, 'ع الأصل دور'], [/العرضحالجى/g, 'العرضحالجي'], [/إسماعيلية رايح جاى/g, 'إسماعيلية رايح جاي'], [/بخيت و عديلة/g, 'بخيت وعديلة'], [/بخيت و عديله/g, 'بخيت وعديلة']];
export function arBio(b) {
  let t = String(b || '').replace(/\s+،/g, '،').replace(/،(?=\S)/g, '، ').replace(/ {2,}/g, ' ').replace(/\s+\./g, '.').trim();
  for (const [re, to] of TITLE_FIX) t = t.replace(re, to);
  return t;
}

// fetch + write one actor doc; returns {id, name, fallback}
export async function ensureActor(tmdb, fs, personId, force = false) {
  const path = `actors/${personId}`;
  if (!force) {
    const ex = await fs.getDoc(path).catch(() => null);
    if (ex && ex.fields?.name?.stringValue && Number(ex.fields?.v?.integerValue || 0) >= 1 && Date.now() - Number(ex.fields?.at?.integerValue || 0) < 30 * 86400000) {
      return { id: personId, name: ex.fields.name.stringValue, fallback: ex.fields?.nameFallback?.booleanValue === true };
    }
  }
  const p = await tmdb(`/person/${personId}`, { language: 'ar' });
  const en = p.name || '';
  let name = AR.test(p.name || '') ? p.name : (p.also_known_as || []).find((n) => AR.test(n)) || '';
  let fallback = false;
  if (!name) { name = en; fallback = true; }
  // best portrait: highest vote, then resolution; portrait aspect only
  let photo = '';
  try {
    const im = await tmdb(`/person/${personId}/images`);
    const prof = (im.profiles || []).filter((x) => x.width >= 300 && x.height / x.width > 1.2 && x.height / x.width < 1.8)
      .sort((a, b) => (b.vote_average - a.vote_average) || (b.vote_count - a.vote_count) || (b.height - a.height));
    if (prof[0]) photo = `https://image.tmdb.org/t/p/h632${prof[0].file_path}`;
  } catch { /* optional */ }
  if (!photo && p.profile_path) photo = `https://image.tmdb.org/t/p/h632${p.profile_path}`;
  const fields = {
    name: sv(name), nameOrig: sv(en), nameFallback: { booleanValue: fallback },
    photo: sv(photo), bio: sv(arBio(short(p.biography))), birth: sv(p.birthday || ''), place: sv(arPlace(p.place_of_birth || '')),
    death: sv(p.deathday || ''), v: iv(1), at: iv(Date.now()),
  };
  await fs.patchDoc(path, fields);
  return { id: personId, name, fallback };
}

// top cast of a movie/tv -> ensure actors -> { cast: [names], ids: [ids], fallbacks: [names] }
export async function castFor(tmdb, fs, type, tmdbId, limit = 12) {
  const c = await tmdb(`/${type === 'tv' || type === 'series' ? 'tv' : 'movie'}/${tmdbId}/credits`);
  const top = (c.cast || []).slice(0, limit);
  const cast = [], ids = [], fallbacks = [];
  for (const m of top) {
    try { const a = await ensureActor(tmdb, fs, m.id); cast.push(a.name); ids.push(m.id); if (a.fallback) fallbacks.push(a.name); } catch (e) { console.error('actor', m.id, e.message); }
  }
  return { cast, ids, fallbacks };
}
export const arr = (xs, f) => ({ arrayValue: { values: xs.map(f) } });
