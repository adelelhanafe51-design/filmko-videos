import json, os, time, urllib.request, urllib.parse
import jwt
sa = json.loads(os.environ['FIREBASE_SA']); now = int(time.time())
claim = {'iss': sa['client_email'], 'scope': 'https://www.googleapis.com/auth/datastore',
         'aud': 'https://oauth2.googleapis.com/token', 'iat': now, 'exp': now + 3600}
body = urllib.parse.urlencode({'grant_type': 'urn:ietf:params:oauth:grant-type:jwt-bearer',
                               'assertion': jwt.encode(claim, sa['private_key'], algorithm='RS256')}).encode()
tok = json.load(urllib.request.urlopen(urllib.request.Request('https://oauth2.googleapis.com/token', data=body), timeout=30))['access_token']
P = sa['project_id']
U = "https://firestore.googleapis.com/v1/projects/%s/databases/(default)/documents/config/app" % P
H = {'Authorization': 'Bearer ' + tok, 'Content-Type': 'application/json'}
cur = json.load(urllib.request.urlopen(urllib.request.Request(U, headers=H), timeout=30))
keep = ('minCode', 'latestCode', 'latestName', 'important', 'apkUrl')
print('before:', {k: list(v.values())[0] for k, v in (cur.get('fields') or {}).items() if k in keep})
patch = {'fields': {'minCode': {'integerValue': os.environ.get('MINC', '100')}}}
req = urllib.request.Request(U + '?updateMask.fieldPaths=minCode', data=json.dumps(patch).encode(), headers=H, method='PATCH')
res = json.load(urllib.request.urlopen(req, timeout=30))
print('after minCode =', res['fields']['minCode']['integerValue'])
