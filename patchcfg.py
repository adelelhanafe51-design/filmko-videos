import json, os, time, urllib.request, urllib.parse, urllib.error
import jwt

SA = json.loads(os.environ['FIREBASE_SA'])
now = int(time.time())


def tok(scope):
    claim = {'iss': SA['client_email'], 'scope': scope,
             'aud': 'https://oauth2.googleapis.com/token', 'iat': now, 'exp': now + 3600}
    body = urllib.parse.urlencode({'grant_type': 'urn:ietf:params:oauth:grant-type:jwt-bearer',
                                   'assertion': jwt.encode(claim, SA['private_key'], algorithm='RS256')}).encode()
    return json.load(urllib.request.urlopen(urllib.request.Request('https://oauth2.googleapis.com/token', data=body), timeout=30))['access_token']


T = tok('https://www.googleapis.com/auth/datastore')
P = SA['project_id']
U = "https://firestore.googleapis.com/v1/projects/%s/databases/(default)/documents/config/app" % P
H = {'Authorization': 'Bearer ' + T, 'Content-Type': 'application/json'}

PIN = '59b4ce7c7b5c230472888e229ec6eaf92e1a5ef60e6156b3a70d83458bdff117'
new = {
    'latestCode': {'integerValue': '101'},
    'latestName': {'stringValue': '2.8.17'},
    'apkSize': {'integerValue': '7349402'},
    'apkSha256': {'stringValue': '3cefd6559898fb29d7aa546b95bcec10b38e2f29d9445a970e562a730edce310'},
    'certSha256': {'stringValue': PIN},
    'minCode': {'integerValue': '102'},
    'notesAr': {'stringValue': 'تحديث أمان: المفاتيح المحفوظة بقت مشفرة في قاعدة البيانات.'},
    'minCode': {'integerValue': '101'},
}

cur = json.load(urllib.request.urlopen(urllib.request.Request(U, headers=H), timeout=30))
before = {k: list(v.values())[0] for k, v in (cur.get('fields') or {}).items() if k in new}
print('BEFORE', json.dumps(before, ensure_ascii=False))

body = json.dumps({'fields': new}).encode()
mask = '&'.join('updateMask.fieldPaths=' + k for k in new)
req = urllib.request.Request(U + '?' + mask, data=body, headers=H, method='PATCH')
res = json.load(urllib.request.urlopen(req, timeout=30))
after = {k: list(v.values())[0] for k, v in (res.get('fields') or {}).items() if k in new}
print('AFTER ', json.dumps(after, ensure_ascii=False))

ok = (after.get('latestCode') == '101' and after.get('apkSize') == '7349402' and after.get('minCode') == '101'
      and after.get('certSha256', '').lower() == PIN and after.get('minCode') == '102' and after.get('latestName') == '2.8.17')
print('CONFIG-APP-FIX: ' + ('PASS' if ok else 'FAIL'))
raise SystemExit(0 if ok else 1)
