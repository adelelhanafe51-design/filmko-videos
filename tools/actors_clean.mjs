// tools/actors_clean.mjs - normalise place + bio on all existing actors/* docs (no TMDb calls). Idempotent.
import { fsToken, fsClient, strField, sv } from './fs.mjs';
import { arPlace, arBio } from './actors.mjs';
const { token, project } = await fsToken(process.env.FIREBASE_SA);
const fs = fsClient(token, project);
let n = 0, unknown = [];
for (const d of await fs.listDocs('actors', 1000)) {
  const id = d.name.split('/').pop();
  const place = strField(d, 'place') || '', bio = strField(d, 'bio') || '';
  const np = arPlace(place), nb = arBio(bio);
  if (np && !/[\u0600-\u06FF]/.test(np)) unknown.push(`${id}: ${np}`);
  const f = {}, m = [];
  if (np !== place) { f.place = sv(np); m.push('place'); }
  if (nb !== bio) { f.bio = sv(nb); m.push('bio'); }
  if (m.length) { await fs.patchDoc(`actors/${id}`, f, m); n++; }
}
console.log(`cleaned ${n}; unknown places: ${unknown.join(' | ') || 'none'}`);
