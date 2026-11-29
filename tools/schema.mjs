// tools/schema.mjs - the complete title-doc schema the app expects (same fields the phone editor / AutoPilot write).
// The app lists titles by orderBy(createdAt) and groups the home rows by `section` (ar_movie | fo_movie | ar_series | fo_series).
import { sv, iv } from './fs.mjs';
const LANGS = { ar: 'العربية', en: 'الإنجليزية', hi: 'الهندية', tr: 'التركية', ko: 'الكورية', ja: 'اليابانية', fr: 'الفرنسية', es: 'الإسبانية', de: 'الألمانية', it: 'الإيطالية', zh: 'الصينية', ru: 'الروسية', pt: 'البرتغالية', fa: 'الفارسية', ur: 'الأردية' };
const regionAr = (c) => { try { return new Intl.DisplayNames(['ar'], { type: 'region' }).of(c) || c; } catch { return c; } };
export async function schemaFields(tmdb, type, tmdbId) {
  const tv = type === 'series' || type === 'tv';
  const j = await tmdb(`/${tv ? 'tv' : 'movie'}/${tmdbId}`, { language: 'ar' });
  const lc = j.original_language || '';
  const codes = (tv ? j.origin_country : (j.production_countries || []).map((c) => c.iso_3166_1)) || [];
  const section = `${lc === 'ar' ? 'ar' : 'fo'}_${tv ? 'series' : 'movie'}`;
  const f = {
    section: sv(section),
    genre: sv((j.genres || []).map((g) => g.name).filter(Boolean).join('، ')),
    country: sv(codes.filter(Boolean).slice(0, 2).map(regionAr).join('، ')),
    language: sv(LANGS[lc] || lc),
    rating: { doubleValue: Math.round((j.vote_average || 0) * 10) / 10 },
    seasons: iv(tv ? (j.number_of_seasons || 0) : 0),
    quality: sv(''),
    qrOff: { booleanValue: false }, dlOff: { booleanValue: false },
  };
  if (j.overview) f.story = sv(j.overview);
  return f;
}
