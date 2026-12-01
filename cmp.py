import json, os, time, urllib.request, urllib.parse, urllib.error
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
SRC, DST = 'filmko-main', 'filmko-alt'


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


def cols(p):
    s, j = call('POST', (B % p) + ':listCollectionIds', {'pageSize': 100})
    return j.get('collectionIds', []) if s == 200 else []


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


def norm(v):
    if 'mapValue' in v:
        return {k: norm(x) for k, x in (v['mapValue'].get('fields') or {}).items()}
    if 'arrayValue' in v:
        return [norm(x) for x in v['arrayValue'].get('values', [])]
    for k in ('stringValue', 'integerValue', 'doubleValue', 'booleanValue', 'timestampValue', 'referenceValue', 'nullValue'):
        if k in v:
            return v[k]
    return list(v.keys())[0]


def diff(a, b, path=''):
    out = []
    if isinstance(a, dict) and isinstance(b, dict):
        for k in set(a) | set(b):
            if k not in a:
                out.append(path + '/' + k + ' only-in-alt')
            elif k not in b:
                out.append(path + '/' + k + ' only-in-primary')
            else:
                out += diff(a[k], b[k], path + '/' + k)
    elif isinstance(a, list) and isinstance(b, list):
        if len(a) != len(b):
            out.append(path + ' len %d vs %d' % (len(a), len(b)))
        else:
            for i, (x, y) in enumerate(zip(a, b)):
                out += diff(x, y, path + '[%d]' % i)
    elif str(a) != str(b):
        out.append(path + ' differs')
    return out


report = {}
for cid in sorted(cols(SRC)):
    s, d = all_docs(SRC, cid), all_docs(DST, cid)
    miss = sorted(set(s) - set(d))
    extra = sorted(set(d) - set(s))
    bad = []
    for did in set(s) & set(d):
        df = diff(s[did], d[did])
        if df:
            bad.append((did, df[:4]))
    report[cid] = {'primary': len(s), 'alt': len(d), 'missing': len(miss), 'extra': len(extra), 'differing': len(bad)}
    print('%-14s primary=%-4d alt=%-4d missing=%-3d extra=%-3d differing=%-3d' % (cid, len(s), len(d), len(miss), len(extra), len(bad)))
    for did, df in bad[:3]:
        print('    %s -> %s' % (did, '; '.join(df)))
    if miss[:3]:
        print('    missing ids: %s' % ', '.join(miss[:3]))

allok = all(v['missing'] == 0 and v['extra'] == 0 and v['differing'] == 0 for v in report.values())
print('FIELD-BY-FIELD: ' + ('PASS' if allok else 'DIFFERENCES FOUND'))
json.dump(report, open('cmp.json', 'w'), ensure_ascii=False, indent=1)
