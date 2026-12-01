// tools/actors_sync.mjs [titleId] - for every title with a tmdbId (or one title): write actors/* and set Arabic cast + castIds on the title.
import { fsToken, fsClient, strField, intField, secretMap } from './fs.mjs';
import { makeTmdb, castFor, arr } from './actors.mjs';
import { sv, iv } from './fs.mjs';
const { token, project } = await fsToken(process.env.FIREBASE_SA);
const fs = fsClient(token, project);
const kd = secretMap('secrets/tmdb', await fs.getDoc('secrets/tmdb'), process.env.SEAL_KEY);
const tmdb = makeTmdb(kd.key || kd.api_key || kd.v3);
const only = process.argv[2] || '';
const titles = (await fs.listDocs('titles', 300)).filter((d) => !only || d.name.endsWith('/' + only));
const fb = [];
for (const d of titles) {
  const id = d.name.split('/').pop(); const tid = intField(d, 'tmdbId');
  if (!tid) { console.log(`skip ${id}: no tmdbId`); continue; }
  const type = strField(d, 'type') === 'series' ? 'tv' : 'movie';
  const r = await castFor(tmdb, fs, type, tid);
  if (!r.cast.length) { console.log(`skip ${id}: no cast`); continue; }
  await fs.patchDoc(`titles/${id}`, { cast: arr(r.cast, sv), castIds: arr(r.ids, iv) }, ['cast', 'castIds']);
  fb.push(...r.fallbacks);
  console.log(`title ${id}: ${r.cast.length} actors${r.fallbacks.length ? ' (original-name fallback: ' + r.fallbacks.length + ')' : ''}`);
}
console.log('fallback names:', fb.join(', ') || 'none');
