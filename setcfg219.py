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
    'latestCode': {'integerValue': '103'},
    'latestName': {'stringValue': '2.8.19'},
    'minCode': {'integerValue': '103'},
    'apkSize': {'integerValue': '7349402'},
    'apkSha256': {'stringValue': '0e37009a403223577bc74bc5a34804d208356a39d1df6ce4b20771bee15e8fa5'},
    'certSha256': {'stringValue': PIN},
    'notesAr': {'stringValue': 'تحسين سلاسة التصفح: تمرير أنعم في المحادثات، وصفوف أقصر في الرئيسية بتحمّل أسرع، وسجل الأنشطة بيفتح أسرع.'},
    'notesInternal': {'stringValue': '2.8.19 / 103: Chat.kt مفاتيح ثابتة + contentType للقائمتين، Home.kt حد 14 عنصر لكل صف، StatsUi.kt مفتاح على عناصر النشاط.'},
},
}
cur = json.load(urllib.request.urlopen(urllib.request.Request(U, headers=H), timeout=30))
before = {k: list(v.values())[0] for k, v in (cur.get('fields') or {}).items() if k in new}
print('BEFORE', json.dumps(before, ensure_ascii=False))
b2 = json.dumps({'fields': new}).encode()
mask = '&'.join('updateMask.fieldPaths=' + k for k in new)
res = json.load(urllib.request.urlopen(urllib.request.Request(U + '?' + mask, data=b2, headers=H, method='PATCH'), timeout=30))
after = {k: list(v.values())[0] for k, v in (res.get('fields') or {}).items() if k in new}
print('AFTER ', json.dumps(after, ensure_ascii=False))
ok = (after.get('latestCode') == '103' and after.get('minCode') == '103' and after.get('latestName') == '2.8.19'
      and after.get('apkSize') == '7349402' and after.get('certSha256','').lower() == PIN)
print('SETCFG219: ' + ('PASS' if ok else 'FAIL'))
raise SystemExit(0 if ok else 1)
