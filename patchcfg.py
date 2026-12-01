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
    'latestCode': {'integerValue': '100'},
    'latestName': {'stringValue': '2.8.16'},
    'apkSize': {'integerValue': '7349402'},
    'apkSha256': {'stringValue': '7c1ffed5f51ecd7761b7ae300d28080ff1ceea5984e3b30729e9008303261325'},
    'certSha256': {'stringValue': PIN},
    'notesAr': {'stringValue': 'قسم التهيئة اتكتب من جديد: طابور في الخلفية، نتائج محفوظة، سجل ثابت، وإعدادات سامسونج.'},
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

ok = (after.get('latestCode') == '100' and after.get('apkSize') == '7349402'
      and after.get('certSha256', '').lower() == PIN and after.get('latestName') == '2.8.16')
print('CONFIG-APP-FIX: ' + ('PASS' if ok else 'FAIL'))
raise SystemExit(0 if ok else 1)
