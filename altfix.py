import json, os, time, urllib.request, urllib.parse, urllib.error
import jwt

SA = json.loads(os.environ['FIREBASE_SA'])
now = int(time.time())
claim = {'iss': SA['client_email'], 'scope': 'https://www.googleapis.com/auth/cloud-platform',
         'aud': 'https://oauth2.googleapis.com/token', 'iat': now, 'exp': now + 3600}
body = urllib.parse.urlencode({'grant_type': 'urn:ietf:params:oauth:grant-type:jwt-bearer',
                               'assertion': jwt.encode(claim, SA['private_key'], algorithm='RS256')}).encode()
T = json.load(urllib.request.urlopen(urllib.request.Request('https://oauth2.googleapis.com/token', data=body), timeout=30))['access_token']
H = {'Authorization': 'Bearer ' + T, 'Content-Type': 'application/json'}
B = 'https://firestore.googleapis.com/v1/projects/%s/databases/(default)/documents'


def call(method, u, data=None):
    try:
        r = urllib.request.urlopen(urllib.request.Request(u, data=json.dumps(data).encode() if data is not None else None, headers=H, method=method), timeout=60)
        raw = r.read()
        return r.status, (json.loads(raw) if raw else {})
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.load(e)
        except Exception:
            return e.code, {'raw': e.read()[:200].decode('utf8', 'replace')}


PIN = '59b4ce7c7b5c230472888e229ec6eaf92e1a5ef60e6156b3a70d83458bdff117'
new = {
    'latestCode': {'integerValue': '101'},
    'latestName': {'stringValue': '2.8.17'},
    'apkSize': {'integerValue': '7349402'},
    'apkSha256': {'stringValue': '3cefd6559898fb29d7aa546b95bcec10b38e2f29d9445a970e562a730edce310'},
    'certSha256': {'stringValue': PIN},
    'minCode': {'integerValue': '101'},
}
U = (B % 'filmko-alt') + '/config/app'
s, j = call('GET', U)
print('ALT BEFORE', s, json.dumps({k: list(v.values())[0] for k, v in (j.get('fields') or {}).items() if k in new}, ensure_ascii=False))
mask = '&'.join('updateMask.fieldPaths=' + k for k in new)
s, j = call('PATCH', U + '?' + mask, {'fields': new})
s2, j2 = call('GET', U)
after = {k: list(v.values())[0] for k, v in (j2.get('fields') or {}).items() if k in new}
ok = (after.get('latestCode') == '101' and after.get('minCode') == '101' and after.get('latestName') == '2.8.17'
      and after.get('apkSha256') == new['apkSha256']['stringValue'] and after.get('certSha256', '').lower() == PIN
      and after.get('apkSize') == '7349402')
print('ALT AFTER ', json.dumps(after, ensure_ascii=False))
print('ALT CONFIG: ' + ('PASS' if ok else 'FAIL'))

# actors diagnosis: list both sides, try to write 3 failing docs, print the real error
def docs(p, cid, limit=400):
    out, page = [], None
    while True:
        u = (B % p) + '/' + cid + '?pageSize=300' + ('&pageToken=' + urllib.parse.quote(page) if page else '')
        s, j = call('GET', u)
        if s != 200:
            print('LISTFAIL', p, cid, s, json.dumps(j)[:200]); return out
        out += j.get('documents', [])
        page = j.get('nextPageToken')
        if not page or len(out) >= limit:
            break
    return out


src = docs('filmko-main', 'actors')
dst = docs('filmko-alt', 'actors')
print('actors src=%d dst=%d' % (len(src), len(dst)))
have = {d['name'].split('/')[-1] for d in dst}
missing = [d for d in src if d['name'].split('/')[-1] not in have]
print('missing', len(missing))
tried = 0
for d in missing[:3]:
    did = d['name'].split('/')[-1]
    s, j = call('PATCH', (B % 'filmko-alt') + '/actors/' + urllib.parse.quote(did), {'fields': d.get('fields', {})})
    print('retry', did, '->', s, json.dumps(j)[:300])
    tried += 1
if missing:
    sample = missing[0]
    print('sample id', sample['name'].split('/')[-1], 'fields', sorted((sample.get('fields') or {}).keys())[:12])
