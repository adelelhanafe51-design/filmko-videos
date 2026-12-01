import json, os, time, urllib.request, urllib.parse, urllib.error
import jwt

SA = json.loads(os.environ['FIREBASE_SA'])
now = int(time.time())
SRC = 'filmko-main'
DST = 'filmko-alt'


def tok(scope):
    claim = {'iss': SA['client_email'], 'scope': scope,
             'aud': 'https://oauth2.googleapis.com/token', 'iat': now, 'exp': now + 3600}
    body = urllib.parse.urlencode({'grant_type': 'urn:ietf:params:oauth:grant-type:jwt-bearer',
                                   'assertion': jwt.encode(claim, SA['private_key'], algorithm='RS256')}).encode()
    return json.load(urllib.request.urlopen(urllib.request.Request('https://oauth2.googleapis.com/token', data=body), timeout=30))['access_token']


T = tok('https://www.googleapis.com/auth/cloud-platform')
H = {'Authorization': 'Bearer ' + T, 'Content-Type': 'application/json'}


def call(method, u, data=None):
    try:
        r = urllib.request.urlopen(urllib.request.Request(u, data=json.dumps(data).encode() if data is not None else None, headers=H, method=method), timeout=60)
        raw = r.read()
        return r.status, (json.loads(raw) if raw else {})
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.load(e)
        except Exception:
            return e.code, {'raw': e.read()[:300].decode('utf8', 'replace')}


BASE = 'https://firestore.googleapis.com/v1/projects/%s/databases/(default)/documents'


def collections(p):
    s, j = call('POST', BASE % p + ':listCollectionIds', {'pageSize': 100})
    if s != 200:
        print('LIST FAIL', p, s, json.dumps(j)[:300]); return []
    return j.get('collectionIds', [])


def docs(p, cid):
    out, page = [], None
    while True:
        u = (BASE % p) + '/' + cid + '?pageSize=300' + ('&pageToken=' + urllib.parse.quote(page) if page else '')
        s, j = call('GET', u)
        if s != 200:
            print('READ FAIL', p, cid, s, json.dumps(j)[:200]); break
        out += j.get('documents', [])
        page = j.get('nextPageToken')
        if not page:
            break
    return out


src_cols = collections(SRC)
print('SRC collections:', src_cols)
total = 0
report = {}
for cid in src_cols:
    ds = docs(SRC, cid)
    n = 0
    for d in ds:
        did = d['name'].split('/')[-1]
        body = {'fields': d.get('fields', {})}
        s, j = call('PATCH', (BASE % DST) + '/' + cid + '/' + urllib.parse.quote(did), body)
        if s == 200:
            n += 1
        else:
            print('WRITE FAIL', cid, did, s, json.dumps(j)[:200])
    report[cid] = (len(ds), n)
    total += n
    print('copied %-14s %3d/%3d' % (cid, n, len(ds)))
print('TOTAL copied', total)

# verify destination counts
print('--- verify ---')
dst_cols = collections(DST)
for cid in sorted(set(src_cols) | set(dst_cols)):
    s, j = call('GET', (BASE % DST) + '/' + cid + '?pageSize=1')
    print('dst %-14s present=%s' % (cid, s == 200))

# rules
rules_file = 'src/firestore.rules'
if os.path.exists(rules_file):
    content = open(rules_file).read()
    s, j = call('POST', 'https://firebaserules.googleapis.com/v1/projects/%s/rulesets' % DST,
                {'source': {'files': [{'name': 'firestore.rules', 'content': content}]}})
    if s == 200:
        rs = j['name']
        s2, j2 = call('PATCH', 'https://firebaserules.googleapis.com/v1/projects/%s/releases/cloud.firestore' % DST,
                      {'release': {'name': 'projects/%s/releases/cloud.firestore' % DST, 'rulesetName': rs}})
        print('RULES deploy:', s2, rs.split('/')[-1])
    else:
        print('RULES ruleset fail', s, json.dumps(j)[:300])

# anonymous auth
s, j = call('GET', 'https://identitytoolkit.googleapis.com/admin/v2/projects/%s/config' % DST)
anon = (((j.get('signIn') or {}).get('anonymous') or {}).get('enabled')) if s == 200 else None
print('ANON enabled:', anon, 'status', s)
if anon is False:
    s2, j2 = call('PATCH', 'https://identitytoolkit.googleapis.com/admin/v2/projects/%s/config?updateMask=signIn.anonymous.enabled' % DST,
                  {'signIn': {'anonymous': {'enabled': True}}})
    print('ANON enable:', s2, json.dumps(j2)[:200])
