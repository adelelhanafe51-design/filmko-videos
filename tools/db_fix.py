import json, os, sys, time, urllib.request, urllib.parse, urllib.error, re
import jwt

SA = json.loads(os.environ['FIREBASE_SA'])
now = int(time.time())
claim = {'iss': SA['client_email'], 'scope': 'https://www.googleapis.com/auth/datastore',
         'aud': 'https://oauth2.googleapis.com/token', 'iat': now, 'exp': now + 3600}
body = urllib.parse.urlencode({'grant_type': 'urn:ietf:params:oauth:grant-type:jwt-bearer',
                               'assertion': jwt.encode(claim, SA['private_key'], algorithm='RS256')}).encode()
T = json.load(urllib.request.urlopen(urllib.request.Request('https://oauth2.googleapis.com/token', data=body), timeout=30))['access_token']
H = {'Authorization': 'Bearer ' + T, 'Content-Type': 'application/json'}
B = 'https://firestore.googleapis.com/v1/projects/%s/databases/(default)/documents'
MAIN, ALT = 'filmko-main', 'filmko-alt'
RX = re.compile(r'^flk://([a-z0-9]+)/')
MODE = sys.argv[1] if len(sys.argv) > 1 else 'all'


def call(method, u, data=None):
    try:
        r = urllib.request.urlopen(urllib.request.Request(u, data=json.dumps(data).encode() if data is not None else None, headers=H, method=method), timeout=60)
        raw = r.read()
        return r.status, (json.loads(raw) if raw else {})
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.load(e)
        except Exception:
            return e.code, {}


def all_docs(p, cid):
    out, page = {}, None
    while True:
        u = (B % p) + '/' + cid + '?pageSize=300' + ('&pageToken=' + urllib.parse.quote(page) if page else '')
        s, j = call('GET', u)
        if s != 200:
            break
        for d in j.get('documents', []):
            out[d['name'].split('/')[-1]] = d.get('fields') or {}
        page = j.get('nextPageToken')
        if not page:
            break
    return out


def get_doc(p, cid, did):
    s, j = call('GET', (B % p) + f'/{cid}/{urllib.parse.quote(did)}')
    return (j.get('fields') or {}) if s == 200 else None


def put(p, cid, did, fields):
    return call('PATCH', (B % p) + f'/{cid}/{urllib.parse.quote(did)}', {'fields': fields})[0] == 200


def qn_of(fields):
    return int((fields or {}).get('qn', {}).get('integerValue') or 0)


# ---------- 1) the title that exists only on the alternate: bring it to the primary ----------
if MODE in ('all', 'copy'):
    src = get_doc(ALT, 'titles', 'mx4xms6zxkep')
    have = get_doc(MAIN, 'titles', 'mx4xms6zxkep')
    if src is None:
        print('copy: nothing on the alternate to copy')
    elif have is not None:
        print('copy: already on the primary, left alone')
    else:
        ok = put(MAIN, 'titles', 'mx4xms6zxkep', src)
        print('copy: mx4xms6zxkep -> primary', 'OK' if ok else 'FAILED')
        print('copy: fields', sorted(src.keys()))

# ---------- 2) short link numbers: give every title on the primary one, never reusing a number ----------
if MODE in ('all', 'qn'):
    titles = all_docs(MAIN, 'titles')
    used = {qn_of(f) for f in titles.values() if qn_of(f)}
    nxt = max(used or {0}) + 1
    fixed = []
    for tid in sorted(titles):
        if qn_of(titles[tid]):
            continue
        while nxt in used:
            nxt += 1
        ok = put(MAIN, 'titles', tid, {**titles[tid], 'qn': {'integerValue': str(nxt)}})
        if ok:
            fixed.append((tid, nxt))
            used.add(nxt)
            nxt += 1
    print(f'qn: had {len([t for t in titles if qn_of(titles[t])])} of {len(titles)} numbered; assigned {len(fixed)} -> {fixed}')
    print('qn: numbers now in use', sorted(used))

# ---------- 3) the update gate on the alternate must equal the primary ----------
if MODE in ('all', 'altcfg'):
    m = get_doc(MAIN, 'config', 'app') or {}
    a = get_doc(ALT, 'config', 'app') or {}
    keys = ['latestCode', 'latestName', 'minCode', 'apkSize', 'apkSha256', 'certSha256', 'notesAr', 'notesInternal', 'apkUrl', 'apkUrl2', 'apkUrls']
    diff = [k for k in keys if json.dumps(m.get(k), sort_keys=True) != json.dumps(a.get(k), sort_keys=True)]
    print('altcfg: differs in', diff)
    if diff:
        patch = {k: m[k] for k in diff if k in m}
        ok = put(ALT, 'config', 'app', {**a, **patch})
        after = get_doc(ALT, 'config', 'app') or {}
        same = all(json.dumps(after.get(k), sort_keys=True) == json.dumps(m.get(k), sort_keys=True) for k in keys if k in m)
        print('altcfg: write', 'OK' if ok else 'FAILED', '| now equal:', same)
        print('altcfg: alt latestCode', (after.get('latestCode') or {}).get('integerValue'), 'minCode', (after.get('minCode') or {}).get('integerValue'))

# ---------- 4) unreferenced mirror ids: do the files still exist? (read-only) ----------
if MODE in ('all', 'orphans'):
    for proj in (MAIN, ALT):
        titles = all_docs(proj, 'titles')
        ids = set()
        for tid, f in titles.items():
            for v in f.values():
                m2 = RX.match(v.get('stringValue', '') or '')
                if m2:
                    ids.add(m2.group(1))
            eps = all_docs(f'{proj}/titles/{tid}/episodes'.replace(proj + '/', ''), 'episodes') if False else {}
        vm = all_docs(proj, 'vmirrors')
        orphan = sorted(set(vm) - ids)
        live = 0; dead = 0; unknown = 0; samples = []
        for oid in orphan:
            urls = []
            for k, v in (vm[oid] or {}).items():
                for s in v.get('arrayValue', {}).get('values', []):
                    u = s.get('stringValue', '')
                    if u.startswith('http'):
                        urls.append(u)
            if not urls:
                unknown += 1
                continue
            ok = False
            for u in urls[:2]:
                try:
                    r = urllib.request.urlopen(urllib.request.Request(u, headers={'Range': 'bytes=0-0', 'User-Agent': 'filmko-audit'}), timeout=20)
                    if r.status in (200, 206):
                        ok = True
                    r.close()
                except Exception:
                    pass
            if ok:
                live += 1
                if len(samples) < 5:
                    samples.append((oid, urls[0][:70]))
            else:
                dead += 1
        print(f'orphans {proj}: {len(orphan)} unreferenced | file still there: {live} | file gone: {dead} | no direct url: {unknown}')
        for s in samples:
            print('   live sample', s)

# ---------- 5) prune: delete ONLY mirror entries whose files are confirmed gone ----------
if MODE == 'prune':
    for proj in (MAIN, ALT):
        titles = all_docs(proj, 'titles')
        ids = set()
        for f in titles.values():
            for v in f.values():
                m2 = RX.match(v.get('stringValue', '') or '')
                if m2:
                    ids.add(m2.group(1))
        vm = all_docs(proj, 'vmirrors')
        orphan = sorted(set(vm) - ids)
        dead, live = [], []
        for oid in orphan:
            urls = [s.get('stringValue', '') for v in (vm[oid] or {}).values() for s in v.get('arrayValue', {}).get('values', []) if s.get('stringValue', '').startswith('http')]
            ok = False
            for u in urls[:2]:
                try:
                    r = urllib.request.urlopen(urllib.request.Request(u, headers={'Range': 'bytes=0-0', 'User-Agent': 'filmko-audit'}), timeout=20)
                    if r.status in (200, 206):
                        ok = True
                    r.close()
                except Exception:
                    pass
            (live if ok else dead).append(oid)
        print(f'prune {proj}: unreferenced {len(orphan)} | confirmed gone {len(dead)} | still live {len(live)}')
        print(f'prune {proj}: kept (file still there): {live}')
        removed = 0
        for oid in dead:
            if call('DELETE', (B % proj) + f'/vmirrors/{urllib.parse.quote(oid)}')[0] == 200:
                removed += 1
        print(f'prune {proj}: deleted {removed} of {len(dead)} dead mirror entries (vkeys left untouched)')

# ---------- 6) prune keys: delete vkeys only for ids with no mirror entry and no title reference ----------
if MODE == 'prunekeys':
    for proj in (MAIN, ALT):
        titles = all_docs(proj, 'titles')
        ids = set()
        for f in titles.values():
            for v in f.values():
                m2 = RX.match(v.get('stringValue', '') or '')
                if m2:
                    ids.add(m2.group(1))
        vm = set(all_docs(proj, 'vmirrors'))
        vk = all_docs(proj, 'vkeys')
        dead = sorted([k for k in vk if k not in vm and k not in ids])
        kept = sorted([k for k in vk if k not in dead])
        print(f'prunekeys {proj}: vkeys {len(vk)} | dead (no mirror, no title) {len(dead)} | kept {len(kept)}')
        print(f'prunekeys {proj}: kept ids {kept}')
        removed = 0
        for k in dead:
            if call('DELETE', (B % proj) + f'/vkeys/{urllib.parse.quote(k)}')[0] == 200:
                removed += 1
        print(f'prunekeys {proj}: deleted {removed} of {len(dead)} key records')

# ---------- 7) status: what both databases hold right now ----------
if MODE == 'status':
    for proj in (MAIN, ALT):
        titles = all_docs(proj, 'titles')
        vm = all_docs(proj, 'vmirrors')
        vk = all_docs(proj, 'vkeys')
        ids = set()
        for f in titles.values():
            for v in f.values():
                m2 = RX.match(v.get('stringValue', '') or '')
                if m2:
                    ids.add(m2.group(1))
        q = get_doc(proj, 'titles', 'mx4xms6zxkep')
        nums = sorted(int((f.get('qn') or {}).get('integerValue') or 0) for f in titles.values() if (f.get('qn') or {}).get('integerValue'))
        print(f'status {proj}: titles {len(titles)} | vmirrors {len(vm)} | vkeys {len(vk)} | referenced ids {len(ids)} | القصص present: {q is not None}')
        print(f'status {proj}: numbered {nums}')

# ---------- 8) posters: every stored poster must be an absolute url that actually answers ----------
if MODE == 'poster':
    for proj in (MAIN, ALT):
        titles = all_docs(proj, 'titles')
        fixed, bad, okc, empty = [], [], 0, 0
        for tid, f in sorted(titles.items()):
            p = (f.get('poster') or {}).get('stringValue', '') or ''
            if not p:
                empty += 1
                continue
            new = p
            if not p.lower().startswith('http'):
                new = ('https://image.tmdb.org/t/p' + p) if p.startswith('/') else ('https://' + p.lstrip('/'))
            ok = False
            try:
                r = urllib.request.urlopen(urllib.request.Request(new, headers={'Range': 'bytes=0-1023', 'User-Agent': 'filmko-audit'}), timeout=20)
                ct = (r.headers.get('content-type') or '').lower()
                ok = r.status in (200, 206) and ct.startswith('image/')
                r.close()
            except Exception:
                ok = False
            if not ok:
                bad.append((tid, new[:60]))
            elif new != p:
                if put(proj, 'titles', tid, {**f, 'poster': {'stringValue': new}}):
                    fixed.append((tid, new[:60]))
                else:
                    bad.append((tid, 'write failed'))
            else:
                okc += 1
        print(f'poster {proj}: titles {len(titles)} | already absolute and loading {okc} | repaired {len(fixed)} | no poster {empty} | still bad {len(bad)}')
        for x in fixed:
            print('   repaired', x)
        for x in bad:
            print('   bad', x)

# ---------- 9) watch: follow the live task queue step by step ----------
if MODE == 'watch':
    for coll in ('prepjobs', 'pqueue', 'pjstatus'):
        docs = all_docs(MAIN, coll)
        print(f'watch {coll}: {len(docs)} document(s)')
        for did, f in list(docs.items())[-6:]:
            flat = {k: (v.get('stringValue') or v.get('integerValue') or v.get('booleanValue') or '...') for k, v in f.items() if k in ('state', 'stage', 'name', 'title', 'note', 'reasonAr', 'type', 'jobId', 'item', 'card', 'queuedAt', 'at')}
            print('   ', did, json.dumps(flat, ensure_ascii=False)[:300])

# ---------- 10) job detail: why did a prepjob stop ----------
if MODE == 'jobdetail':
    docs = all_docs(MAIN, 'prepjobs')
    for did, f in docs.items():
        flat = {k: (v.get('stringValue') or v.get('integerValue') or v.get('booleanValue') or '...') for k, v in f.items()}
        links = f.get('links', {}).get('arrayValue', {}).get('values', [])
        print('job', did, json.dumps({k: v for k, v in flat.items() if k != 'links'}, ensure_ascii=False)[:600])
        print('    links:', len(links), [(l.get('mapValue', {}).get('fields', {}).get('u', {}) or {}).get('stringValue', '')[:60] for l in links[:3]])

# ---------- 11) cleanjobs: remove failed prepjob runs (failed runs, not content) ----------
if MODE == 'cleanjobs':
    for proj in (MAIN, ALT):
        docs = all_docs(proj, 'prepjobs')
        failed = [d for d, f in docs.items() if (f.get('state') or {}).get('stringValue') == 'failed']
        print(f'cleanjobs {proj}: prepjobs {len(docs)} | failed {len(failed)}')
        removed = 0
        for d in failed:
            if call('DELETE', (B % proj) + f'/prepjobs/{urllib.parse.quote(d)}')[0] == 200:
                removed += 1
        left = all_docs(proj, 'prepjobs')
        print(f'cleanjobs {proj}: deleted {removed} | prepjobs now {len(left)} | states {sorted({(f.get("state") or {}).get("stringValue","") for f in left.values()})}')

# ---------- 12) flow: full read of the live task chain ----------
if MODE == 'flow':
    def flat(f):
        out = {}
        for k, v in f.items():
            for t in ('stringValue', 'integerValue', 'booleanValue', 'doubleValue'):
                if t in v:
                    out[k] = v[t]
        return out
    for proj in (MAIN, ALT):
        pj = all_docs(proj, 'prepjobs')
        print(f'flow {proj} prepjobs {len(pj)}')
        for d, f in pj.items():
            print('   job', d, json.dumps(flat(f), ensure_ascii=False)[:600])
        st = all_docs(proj, 'pjstatus')
        print(f'flow {proj} pjstatus {len(st)}')
        rows = sorted(st.items(), key=lambda kv: str(flat(kv[1]).get('at') or ''), reverse=True)
        for d, f in rows[:12]:
            print('   st', d, json.dumps(flat(f), ensure_ascii=False)[:400])
        pq = all_docs(proj, 'pqueue')
        print(f'flow {proj} pqueue {len(pq)}')
        for d, f in pq.items():
            print('   q', d, json.dumps(flat(f), ensure_ascii=False)[:300])
    tt = all_docs(MAIN, 'titles')
    print(f'flow titles {len(tt)}')
    for d, f in tt.items():
        x = flat(f)
        keep = {k: x.get(k) for k in ('name', 'nameAr', 'published', 'created', 'createdAt', 'qn', 'poster', 'posterUrl', 'year', 'tmdbId', 'kind') if k in x}
        print('   t', d, json.dumps(keep, ensure_ascii=False)[:300])

# ---------- 13) purgeorphan: one orphan title tree, with a reference check before anything is deleted ----------
if MODE == 'purgeorphan':
    TID = os.environ.get('TID') or 'tmx45s8r8dh6ill'
    JOB = os.environ.get('JOB') or 'jmx45se067m5ggt'
    real = os.environ.get('PURGE') == '1'
    print(f'purge target titles/{TID} job {JOB} mode ' + ('DELETE' if real else 'DRY RUN'))
    ids, eps = set(), {}
    for proj in (MAIN, ALT):
        e = all_docs(proj, f'titles/{TID}/episodes')
        eps[proj] = e
        print(f'purge {proj}: episodes under {TID} = {len(e)} -> {sorted(e)}')
        for f in e.values():
            for v in f.values():
                m = RX.match(v.get('stringValue') or '')
                if m:
                    ids.add(m.group(1))
    print('purge item ids in those episodes:', len(ids), sorted(ids))
    ref = set()
    for proj in (MAIN, ALT):
        for tid, f in all_docs(proj, 'titles').items():
            if tid == TID:
                continue
            for v in f.values():
                m = RX.match(v.get('stringValue') or '')
                if m and m.group(1) in ids:
                    ref.add((proj, 'titles/' + tid, m.group(1)))
            for ed, ef in all_docs(proj, f'titles/{tid}/episodes').items():
                for v in ef.values():
                    m = RX.match(v.get('stringValue') or '')
                    if m and m.group(1) in ids:
                        ref.add((proj, f'titles/{tid}/episodes/{ed}', m.group(1)))
    print('purge references from other titles/episodes:', len(ref))
    for r in sorted(ref)[:30]:
        print('   ref', r)
    if ref:
        print('STOP: still referenced elsewhere - nothing deleted')
    else:
        for proj in (MAIN, ALT):
            vm = all_docs(proj, 'vmirrors')
            vk = all_docs(proj, 'vkeys')
            st = all_docs(proj, 'pjstatus')
            hit_vm = sorted(ids & set(vm))
            hit_vk = sorted(ids & set(vk))
            job_rows = [d for d, f in st.items() if (f.get('jobId') or {}).get('stringValue') == JOB]
            urls = []
            for i in hit_vm:
                for v in (vm.get(i) or {}).values():
                    for sv2 in v.get('arrayValue', {}).get('values', []):
                        u = sv2.get('stringValue') or ''
                        if u.startswith('http'):
                            urls.append((i, u))
            print(f'purge {proj} before: episodes {len(eps[proj])} | vmirrors hit {len(hit_vm)} | vkeys hit {len(hit_vk)} | pjstatus rows for job {len(job_rows)}')
            print(f'purge {proj}: mirror ids {hit_vm}')
            print(f'purge {proj}: storage urls {len(urls)}')
            for i, u in urls:
                print('   url', i, u)
            if real:
                d_ep = d_st = d_vm = d_vk = 0
                for did in eps[proj]:
                    if call('DELETE', (B % proj) + f'/titles/{TID}/episodes/{urllib.parse.quote(did)}')[0] == 200:
                        d_ep += 1
                for did in job_rows:
                    if call('DELETE', (B % proj) + f'/pjstatus/{urllib.parse.quote(did)}')[0] == 200:
                        d_st += 1
                for i in hit_vm:
                    if call('DELETE', (B % proj) + f'/vmirrors/{urllib.parse.quote(i)}')[0] == 200:
                        d_vm += 1
                for i in hit_vk:
                    if call('DELETE', (B % proj) + f'/vkeys/{urllib.parse.quote(i)}')[0] == 200:
                        d_vk += 1
                after_ep = len(all_docs(proj, f'titles/{TID}/episodes'))
                after_st = len(all_docs(proj, 'pjstatus'))
                after_vm = len(all_docs(proj, 'vmirrors'))
                after_vk = len(all_docs(proj, 'vkeys'))
                print(f'purge {proj} after: deleted episodes {d_ep} pjstatus {d_st} vmirrors {d_vm} vkeys {d_vk} || now episodes {after_ep} pjstatus {after_st} vmirrors {after_vm} vkeys {after_vk}')

# ---------- 14) support: is the ادعمنا config there and does it hold anything ----------
if MODE == 'support':
    for proj in (MAIN, ALT):
        d = get_doc(proj, 'config', 'support')
        if d is None:
            print(f'support {proj}: config/support MISSING')
        else:
            print(f'support {proj}: fields {sorted(d)} | _c length {len((d.get("_c") or {}).get("stringValue", ""))}')
        a = get_doc(proj, 'config', 'app')
        if a:
            print(f'support {proj}: config/app keys {sorted(a)}')
        else:
            print(f'support {proj}: config/app MISSING')

# ---------- 15) pilot: the AutoPilot job list the app mirrors into hub/pjobs ----------
if MODE == 'pilot':
    for proj in (MAIN, ALT):
        d = get_doc(proj, 'hub', 'pjobs')
        if d is None:
            print(f'pilot {proj}: hub/pjobs MISSING')
            continue
        js = (d.get('json') or {}).get('stringValue', '')
        print(f'pilot {proj}: hub/pjobs json length {len(js)}')
        try:
            jobs = json.loads(js)
        except Exception as e:
            print('pilot: unreadable json', e)
            continue
        for j in (jobs if isinstance(jobs, list) else jobs.get('jobs', [])):
            if 'dogs' not in json.dumps(j, ensure_ascii=False).lower():
                continue
            print('  JOB', json.dumps({k: j.get(k) for k in ('id', 'type', 'query', 'title', 'titleId', 'metaState', 'auto', 'note', 'existing', 'tmdbId')}, ensure_ascii=False)[:400])
            for it in j.get('items', []) or []:
                print('    ITEM', json.dumps(it, ensure_ascii=False)[:400])
        st = all_docs(proj, 'pjstatus')
        print(f'pilot {proj}: pjstatus ids {sorted(st)}')
        pq = all_docs(proj, 'pqueue')
        print(f'pilot {proj}: pqueue ids {sorted(pq)}')
        print(f'pilot {proj}: item mx5eorsqsrh in pjstatus: {("mx5eorsqsrh" in st)} | in pqueue: {("mx5eorsqsrh" in pq)}')

# ---------- 16) cfgdocs: which repo/token the app is pointed at (no secrets printed) ----------
if MODE == 'cfgdocs':
    for proj in (MAIN, ALT):
        sec = all_docs(proj, 'secrets')
        print(f'cfgdocs {proj}: secrets docs {sorted(sec)}')
        for d, f in sorted(sec.items()):
            flat = {}
            for k, v in f.items():
                for t in ('stringValue', 'integerValue', 'booleanValue'):
                    if t in v:
                        val = v[t]
                        if k in ('k', '_c', 'key', 'token', 'pat'):
                            flat[k] = f'<{len(str(val))} chars>'
                        else:
                            flat[k] = val
            print('   ', d, json.dumps(flat, ensure_ascii=False)[:300])
        hub = all_docs(proj, 'hub')
        print(f'cfgdocs {proj}: hub docs {sorted(hub)}')

# ---------- 19) tfix: a title doc missing qrOff/dlOff fails the post-publish self-check ----------
def patch_masked(p, cid, did, fields):
    mask = '&'.join('updateMask.fieldPaths=' + k for k in fields)
    return call('PATCH', (B % p) + f'/{cid}/{urllib.parse.quote(did)}?' + mask, {'fields': fields})[0] == 200


if MODE == 'tfix':
    TID = os.environ.get('TID') or 'mx5eorsr9mtj0'
    from collections import Counter
    for proj in (MAIN, ALT):
        doc = get_doc(proj, 'titles', TID)
        if doc is None:
            print(proj, 'title', TID, 'NOT FOUND')
            continue
        print(proj, 'title', TID, 'keys', len(sorted(doc)))
        for k in ('name', 'type', 'tmdbId', 'published', 'qrOff', 'dlOff'):
            print('   ', k, '=', json.dumps(doc.get(k), ensure_ascii=False) if k in doc else 'MISSING')
        others = all_docs(proj, 'titles')
        c = Counter()
        for did, f in others.items():
            if did == TID:
                continue
            for k in ('qrOff', 'dlOff'):
                v = f.get(k)
                c[k + '=' + (json.dumps(v, ensure_ascii=False) if v else 'MISSING')] += 1
        print(proj, 'other titles', len(others) - 1, dict(c))
        missing = [k for k in ('qrOff', 'dlOff') if k not in doc]
        if not missing:
            print(proj, 'nothing to write')
            continue
        ok = patch_masked(proj, 'titles', TID, {k: {'booleanValue': False} for k in missing})
        after = get_doc(proj, 'titles', TID) or {}
        print(proj, 'WROTE', missing, ok, 'now qrOff=', json.dumps(after.get('qrOff')), 'dlOff=', json.dumps(after.get('dlOff')))
        left = [k for k in ('qrOff', 'dlOff') if k not in after]
        print(proj, 'RESULT', 'OK' if not left else 'STILL MISSING ' + ','.join(left))

# ---------- 20) tset: give a title its tmdbId, but only when the name matches what TMDb returned ----------
if MODE == 'tset':
    TID = os.environ.get('TID') or ''
    TMB = int(os.environ.get('TMDBID') or 0)
    GUARD = (os.environ.get('TMDBNAME') or '').strip().lower()
    if not TID or not TMB:
        print('tset needs TID and TMDBID')
    else:
        for proj in (MAIN, ALT):
            doc = get_doc(proj, 'titles', TID)
            if doc is None:
                print(proj, TID, 'NOT FOUND')
                continue
            nm = (doc.get('name') or {}).get('stringValue', '')
            yr = (doc.get('year') or {}).get('integerValue') or (doc.get('year') or {}).get('stringValue') or ''
            cur = (doc.get('tmdbId') or {})
            print(proj, 'name=', json.dumps(nm, ensure_ascii=False), 'year=', yr, 'tmdbId=', json.dumps(cur))
            if cur:
                print(proj, 'already has tmdbId, nothing written')
                continue
            if GUARD and nm.strip().lower() != GUARD:
                print(proj, 'NAME MISMATCH: doc says', json.dumps(nm, ensure_ascii=False), 'guard says', json.dumps(GUARD))
                continue
            ok = patch_masked(proj, 'titles', TID, {'tmdbId': {'integerValue': str(TMB)}})
            after = get_doc(proj, 'titles', TID) or {}
            print(proj, 'WROTE tmdbId', TMB, ok, 'now', json.dumps(after.get('tmdbId')))

# ---------- 21) tdoc: read-only dump of one title doc ----------
if MODE == 'tdoc':
    TID = os.environ.get('TID') or ''
    for proj in (MAIN, ALT):
        doc = get_doc(proj, 'titles', TID)
        if doc is None:
            print(proj, TID, 'NOT FOUND')
            continue
        print(proj, TID, 'fields:')
        for k in sorted(doc):
            v = doc[k]
            val = list(v.values())[0]
            print('   ', k, '=', json.dumps(val, ensure_ascii=False)[:160])

# ---------- 22) tlist: id, name, published, field count for every title ----------
if MODE == 'tlist':
    for proj in (MAIN, ALT):
        docs_ = all_docs(proj, 'titles')
        print(proj, 'titles', len(docs_))
        for did, f in sorted(docs_.items(), key=lambda kv: (kv[1].get('createdAt') or {}).get('integerValue') or ''):
            nm = (f.get('name') or {}).get('stringValue', '')
            pub = (f.get('published') or {}).get('booleanValue')
            print('   ', did, '|', json.dumps(nm, ensure_ascii=False)[:60], '| published', pub, '| fields', len(f))

# ---------- 23) tpub: take a title out of the app (reversible) or put it back ----------
if MODE == 'tpub':
    TID = os.environ.get('TID') or ''
    VAL = (os.environ.get('PUBVAL') or '0') == '1'
    for proj in (MAIN, ALT):
        doc = get_doc(proj, 'titles', TID)
        if doc is None:
            print(proj, TID, 'NOT FOUND')
            continue
        before = (doc.get('published') or {}).get('booleanValue')
        ok = patch_masked(proj, 'titles', TID, {'published': {'booleanValue': VAL}})
        after = (get_doc(proj, 'titles', TID) or {}).get('published') or {}
        print(proj, TID, 'published', before, '->', after.get('booleanValue'), 'ok', ok)

# ---------- 24) tdel: remove a title doc after showing what depends on it (DRY unless PURGE=1) ----------
if MODE == 'tdel':
    TID = os.environ.get('TID') or ''
    REAL = os.environ.get('PURGE') == '1'
    for proj in (MAIN, ALT):
        doc = get_doc(proj, 'titles', TID)
        if doc is None:
            print(proj, TID, 'NOT FOUND')
            continue
        print(proj, 'title', TID, json.dumps((doc.get('name') or {}).get('stringValue'), ensure_ascii=False),
              'published', (doc.get('published') or {}).get('booleanValue'), 'fields', len(doc))
        for cid in ('vmirrors', 'vkeys'):
            d2 = get_doc(proj, cid, TID)
            print('   ', cid, 'present' if d2 else 'absent')
        eps = all_docs(proj, 'titles/%s/episodes' % TID)
        print('   ', 'episodes', len(eps), sorted(eps)[:6])
        refs = []
        for jd, jf in all_docs(proj, 'pjstatus').items():
            if (jf.get('titleId') or {}).get('stringValue') == TID:
                refs.append('pjstatus/' + jd)
        print('   ', 'references', refs[:6], 'total', len(refs))
        if not REAL:
            print(proj, 'DRY (set purge=1 to delete)')
            continue
        st, _ = call('DELETE', (B % proj) + '/titles/' + urllib.parse.quote(TID))
        print(proj, 'DELETE', st, 'still there' if get_doc(proj, 'titles', TID) else 'gone')

# ---------- 25) vm: which providers actually hold copies right now ----------
if MODE == 'vm':
    from collections import Counter
    def prov(u):
        if u.startswith("kd://") or "infomaniak" in u: return "kdrive"
        if u.startswith("tg://") or "telegram" in u: return "telegram"
        if u.startswith("mf://") or "mediafire" in u: return "mediafire"
        if "cloudinary" in u: return "cloudinary"
        if "pcloud" in u: return "pcloud"
        if "gitlab" in u: return "gitlab"
        if "pixeldrain" in u: return "pixeldrain"
        if "huggingface" in u: return "huggingface"
        return "unknown"
    for proj in (MAIN, ALT):
        docs_ = all_docs(proj, 'vmirrors')
        c = Counter()
        for did, f in docs_.items():
            for k, v in f.items():
                for item in (v.get('arrayValue') or {}).get('values', []):
                    u = item.get('stringValue') or ''
                    if u: c[prov(u)] += 1
        print(proj, 'vmirrors docs', len(docs_), 'copies by provider', dict(c))
        for did, f in sorted(docs_.items()):
            per = Counter()
            for k, v in f.items():
                for item in (v.get('arrayValue') or {}).get('values', []):
                    u = item.get('stringValue') or ''
                    if u: per[prov(u)] += 1
            if per.get('mediafire') or per.get('cloudinary') or per.get('pcloud') or per.get('unknown'):
                print('   ', did, dict(per))
    # with a tid, dump that one doc's copies and the shape of each url, so a delete path can be
    # matched to what is actually stored (mf://<quickkey> vs a mediafire page link).
    TID = os.environ.get('TID') or ''
    if TID:
        for proj in (MAIN, ALT):
            f = get_doc(proj, 'vmirrors', TID)
            print(proj, 'vmirrors', TID, 'present' if f else 'absent')
            for k, v in (f or {}).items():
                for item in (v.get('arrayValue') or {}).get('values', []):
                    u = item.get('stringValue') or ''
                    if u: print('    ', k, prov(u), u)

# ---------- 26) mfdrop: retire mediafire - strip mf:// refs from vmirrors, never below two other copies ----------
if MODE == 'mfdrop':
    from collections import Counter
    real = os.environ.get('PURGE') == '1'
    def prov(u):
        if u.startswith("kd://") or "infomaniak" in u: return "kdrive"
        if u.startswith("tg://") or "telegram" in u: return "telegram"
        if u.startswith("mf://") or "mediafire" in u: return "mediafire"
        if "cloudinary" in u: return "cloudinary"
        if "pcloud" in u: return "pcloud"
        if "gitlab" in u: return "gitlab"
        if "pixeldrain" in u: return "pixeldrain"
        if "huggingface" in u: return "huggingface"
        return "unknown"
    def census(p):
        c = Counter()
        for did, f in all_docs(p, 'vmirrors').items():
            for k, v in f.items():
                for item in (v.get('arrayValue') or {}).get('values', []):
                    u = item.get('stringValue') or ''
                    if u: c[prov(u)] += 1
        return dict(c)
    for proj in (MAIN, ALT):
        before = census(proj)
        print(proj, 'BEFORE', json.dumps(before, sort_keys=True))
        removed = kept = refused = 0
        for did, f in sorted(all_docs(proj, 'vmirrors').items()):
            for k, v in f.items():
                vals = [x.get('stringValue', '') for x in (v.get('arrayValue') or {}).get('values', [])]
                mf = [u for u in vals if u and prov(u) == 'mediafire']
                if not mf: continue
                keep = [u for u in vals if u not in mf]
                if len(keep) < 2:
                    refused += 1
                    print('   REFUSED', did, k, '- dropping would leave', len(keep), 'other copy(ies), needs at least 2')
                    continue
                if real:
                    # the catalog fill writes vmirrors at the same time: re-read this field and skip the
                    # doc if its copies changed since the census, so a copy added mid-run is never lost.
                    now_f = get_doc(proj, 'vmirrors', did) or {}
                    now_vals = [x.get('stringValue', '') for x in (now_f.get(k) or {}).get('arrayValue', {}).get('values', [])]
                    if now_vals != vals:
                        print('   SKIP', did, k, '- copies changed since the census, re-run mfdrop later')
                        continue
                    st, _ = call('PATCH', (B % proj) + f'/vmirrors/{urllib.parse.quote(did)}?updateMask.fieldPaths={urllib.parse.quote(k)}',
                                 {'fields': {k: {'arrayValue': {'values': [{'stringValue': u} for u in keep]}}}})
                    print('   ', did, k, 'PATCH', st, '- removed', len(mf), 'ref(s), kept', len(keep), 'copies:', ', '.join(sorted({prov(u) for u in keep})))
                    if st != 200: continue
                else:
                    print('   ', did, k, 'DRY - would remove', len(mf), 'ref(s), keep', len(keep), 'copies:', ', '.join(sorted({prov(u) for u in keep})))
                removed += len(mf); kept += len(keep)
        after = census(proj) if real else before
        print(proj, 'AFTER', json.dumps(after, sort_keys=True), '| removed', removed, '| refusals', refused)
        if real:
            left = sorted(i for i, f in all_docs(proj, 'vmirrors').items()
                          if any(prov(x.get('stringValue', '')) == 'mediafire'
                                 for v in f.values() for x in (v.get('arrayValue') or {}).get('values', [])))
            print(proj, 'mediafire refs left:', left or 'none')

# ---------- 18) prov: the panel reads hub/provider_state; make it match what the app really serves ----------
if MODE == 'prov':
    want = {'telegram': True}
    for pair in (os.environ.get('PROV_SET') or '').split(','):
        if '=' in pair:
            k, v = pair.split('=', 1)
            want[k.strip()] = v.strip().lower() in ('1', 'true', 'yes', 'on')
    # snapshot of hub/provider_state taken at 04:00:51 EET before the first write, for keys that write dropped
    SNAP = {'kdrive': True, 'mediafire': False, 'pcloud': False, 'gitlab': True, 'huggingface': True,
            'cloudinary': True, 'telegram-stream': True, 'pixeldrain': True}
    bad = []
    for proj in (MAIN, ALT):
        before = get_doc(proj, 'hub', 'provider_state') or {}
        fb = {k: list(v.values())[0] for k, v in before.items()}
        print(proj, 'BEFORE', json.dumps(fb, ensure_ascii=False))
        # a PATCH without an update mask replaces the whole document, so carry every existing key over
        fields = dict(before)
        for k, v in SNAP.items():
            if k not in fields:
                fields[k] = {'booleanValue': v}
                print(proj, 'RESTORE', k, '=', v)
        for k, v in want.items():
            fields[k] = {'booleanValue': v}
        ok = put(proj, 'hub', 'provider_state', fields)
        after = get_doc(proj, 'hub', 'provider_state') or {}
        fa = {k: list(v.values())[0] for k, v in after.items()}
        print(proj, 'WRITE', ok, 'AFTER', json.dumps(fa, ensure_ascii=False))
        for k, v in want.items():
            if fa.get(k) is not v:
                bad.append(f'{proj}.{k}={fa.get(k)}')
        for k, v in fb.items():
            if k not in want and fa.get(k) != v:
                bad.append(f'{proj}.{k} lost ({v} -> {fa.get(k)})')
    print('PROV FAILED ' + ','.join(bad) if bad else 'PROV OK')

# ---------- 17) reap: a stage left "running" forever is a dead run, not a live one ----------
if MODE == 'reap':
    import datetime
    TH = int(os.environ.get('REAP_MIN') or 90)
    real = os.environ.get('PURGE') == '1'
    for proj in (MAIN, ALT):
        st = all_docs(proj, 'pjstatus')
        stale = []
        for d, f in st.items():
            if (f.get('state') or {}).get('stringValue') != 'running':
                continue
            at = f.get('at') or {}
            t = None
            if at.get('integerValue'):
                t = int(at['integerValue']) / 1000
            elif at.get('timestampValue'):
                try:
                    t = datetime.datetime.strptime(at['timestampValue'][:19], '%Y-%m-%dT%H:%M:%S').replace(tzinfo=datetime.timezone.utc).timestamp()
                except Exception:
                    t = None
            age = (time.time() - t) / 60 if t else 10 ** 9
            if age > TH:
                stale.append((d, int(age), (f.get('stage') or {}).get('stringValue', '')))
        print(f'reap {proj}: pjstatus {len(st)} | running stale over {TH}m: {len(stale)}')
        for d, age, stage in stale:
            print(f'   stale {d} stage {stage} age {age}m')
        if real and stale:
            n = 0
            for d, age, stage in stale:
                body = {'fields': {
                    'state': {'stringValue': 'failed'},
                    'reason': {'stringValue': 'stale_run'},
                    'reasonAr': {'stringValue': f'المرحلة {stage} وقفت {age} دقيقة من غير ما تخلص — اتقفلت كفشل'},
                }}
                code, _ = call('PATCH', (B % proj) + f'/pjstatus/{urllib.parse.quote(d)}?updateMask.fieldPaths=state&updateMask.fieldPaths=reason&updateMask.fieldPaths=reasonAr', body)
                if code == 200:
                    n += 1
            print(f'reap {proj}: flipped {n} of {len(stale)} stale rows to failed')
        left = [d for d, f in all_docs(proj, 'pjstatus').items() if (f.get('state') or {}).get('stringValue') == 'running']
        print(f'reap {proj}: still running after: {len(left)}')
