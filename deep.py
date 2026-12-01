import json, os, time, urllib.request, urllib.parse
import jwt
sa = json.loads(os.environ['FIREBASE_SA']); now = int(time.time())
claim = {'iss': sa['client_email'], 'scope': 'https://www.googleapis.com/auth/datastore',
         'aud': 'https://oauth2.googleapis.com/token', 'iat': now, 'exp': now + 3600}
body = urllib.parse.urlencode({'grant_type': 'urn:ietf:params:oauth:grant-type:jwt-bearer',
                               'assertion': jwt.encode(claim, sa['private_key'], algorithm='RS256')}).encode()
tok = json.load(urllib.request.urlopen(urllib.request.Request('https://oauth2.googleapis.com/token', data=body), timeout=30))['access_token']
P = sa['project_id']
BASE = "https://firestore.googleapis.com/v1/projects/%s/databases/(default)/documents" % P
H = {'Authorization': 'Bearer ' + tok, 'Content-Type': 'application/json'}
def call(u, data=None):
    r = urllib.request.Request(u, data=json.dumps(data).encode() if data is not None else None, headers=H)
    return json.load(urllib.request.urlopen(r, timeout=40))
def val(v):
    if 'stringValue' in v:
        s = v['stringValue']; return s[:80] + ('...' if len(s) > 80 else '')
    for k in ('integerValue', 'doubleValue', 'booleanValue'):
        if k in v: return v[k]
    if 'timestampValue' in v: return v['timestampValue']
    if 'nullValue' in v: return None
    if 'arrayValue' in v: return "[arr %d]" % len(v['arrayValue'].get('values', []))
    if 'mapValue' in v: return {kk: val(vv) for kk, vv in list((v['mapValue'].get('fields') or {}).items())[:6]}
    if 'referenceValue' in v: return 'ref:' + v['referenceValue'].split('/documents/')[-1]
    return list(v.keys())[0]
def docs(cid, limit=60):
    out = []; page = None
    while True:
        u = "%s/%s?pageSize=100" % (BASE, cid) + ("&pageToken=" + urllib.parse.quote(page) if page else "")
        j = call(u)
        for d in j.get('documents', []):
            out.append({'id': d['name'].split('/')[-1], 'f': {k: val(v) for k, v in (d.get('fields') or {}).items()}})
        page = j.get('nextPageToken')
        if not page or len(out) >= limit: break
    return out
res = {}
for c in ('config', 'hub', 'cm', 'stats', 'adminsupport', 'chat', 'reports', 'pjstatus', 'prepjobs', 'secrets'):
    try: res[c] = docs(c, 40)
    except Exception as e: res[c] = [{'error': str(e)[:80]}]
for c in ('vkeys', 'vmirrors'):
    try: res[c + '_sample'] = docs(c, 2)
    except Exception as e: res[c + '_sample'] = [{'error': str(e)[:60]}]
try:
    t = docs('titles', 12)
    res['titles'] = [{'id': x['id'], 'name': x['f'].get('name'), 'type': x['f'].get('type'),
                      'published': x['f'].get('published'), 'has1080': bool(x['f'].get('dl1080')),
                      'has720': bool(x['f'].get('dl720'))} for x in t]
except Exception as e: res['titles'] = [{'error': str(e)[:60]}]
try:
    u = docs('users', 300)
    res['users_n'] = len(u)
    res['users_with_token'] = sum(1 for x in u if x['f'].get('token'))
    res['users_sample'] = u[:2]
except Exception as e: res['users'] = str(e)[:80]
open('deep.json', 'w').write(json.dumps(res, ensure_ascii=False, indent=1))
print('ok', {k: (len(v) if isinstance(v, list) else v) for k, v in res.items()})
