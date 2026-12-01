import json, os, time, urllib.request, urllib.parse
import jwt
SA = json.loads(os.environ['FIREBASE_SA']); now = int(time.time())
claim = {'iss': SA['client_email'], 'scope': 'https://www.googleapis.com/auth/datastore',
         'aud': 'https://oauth2.googleapis.com/token', 'iat': now, 'exp': now + 3600}
body = urllib.parse.urlencode({'grant_type': 'urn:ietf:params:oauth:grant-type:jwt-bearer',
                               'assertion': jwt.encode(claim, SA['private_key'], algorithm='RS256')}).encode()
T = json.load(urllib.request.urlopen(urllib.request.Request('https://oauth2.googleapis.com/token', data=body), timeout=30))['access_token']
P = SA['project_id']
U = "https://firestore.googleapis.com/v1/projects/%s/databases/(default)/documents/config/app" % P
H = {'Authorization': 'Bearer ' + T, 'Content-Type': 'application/json'}
PIN = '59b4ce7c7b5c230472888e229ec6eaf92e1a5ef60e6156b3a70d83458bdff117'
new = {
    'latestCode': {'integerValue': '102'},
    'latestName': {'stringValue': '2.8.18'},
    'minCode': {'integerValue': '102'},
    'apkSize': {'integerValue': '7349402'},
    'apkSha256': {'stringValue': '64c35daed902d2b4009bf5d0b89c86473741abe53625f2a8342f3d434b757a5e'},
    'certSha256': {'stringValue': PIN},
    'notesAr': {'stringValue': 'تنظيم اللوحة: «التشغيل والصيانة» و«الدخول والاستعادة»، والمزودين الواقفين بره القائمة، ووصف واضح لكل جزء.'},
}
cur = json.load(urllib.request.urlopen(urllib.request.Request(U, headers=H), timeout=30))
before = {k: list(v.values())[0] for k, v in (cur.get('fields') or {}).items() if k in new}
print('BEFORE', json.dumps(before, ensure_ascii=False))
b2 = json.dumps({'fields': new}).encode()
mask = '&'.join('updateMask.fieldPaths=' + k for k in new)
res = json.load(urllib.request.urlopen(urllib.request.Request(U + '?' + mask, data=b2, headers=H, method='PATCH'), timeout=30))
after = {k: list(v.values())[0] for k, v in (res.get('fields') or {}).items() if k in new}
print('AFTER ', json.dumps(after, ensure_ascii=False))
ok = (after.get('latestCode') == '102' and after.get('minCode') == '102' and after.get('latestName') == '2.8.18'
      and after.get('apkSize') == '7349402' and after.get('certSha256','').lower() == PIN)
print('SETCFG218: ' + ('PASS' if ok else 'FAIL'))
raise SystemExit(0 if ok else 1)
