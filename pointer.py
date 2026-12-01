import json, os, time, base64, urllib.request, urllib.parse, urllib.error
import jwt
from cryptography.hazmat.primitives.serialization import load_der_private_key, load_der_public_key
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

SA = json.loads(os.environ['FIREBASE_SA'])
SRC = SA['project_id']
now = int(time.time())
claim = {'iss': SA['client_email'], 'scope': 'https://www.googleapis.com/auth/datastore',
         'aud': 'https://oauth2.googleapis.com/token', 'iat': now, 'exp': now + 3600}
body = urllib.parse.urlencode({'grant_type': 'urn:ietf:params:oauth:grant-type:jwt-bearer',
                               'assertion': jwt.encode(claim, SA['private_key'], algorithm='RS256')}).encode()
T = json.load(urllib.request.urlopen(urllib.request.Request('https://oauth2.googleapis.com/token', data=body), timeout=30))['access_token']
BASE = 'https://firestore.googleapis.com/v1/projects/%s/databases/(default)/documents' % SRC
H = {'Authorization': 'Bearer ' + T}


def doc(p):
    r = urllib.request.urlopen(urllib.request.Request(BASE + '/' + p, headers=H), timeout=30)
    return json.load(r).get('fields') or {}


def unseal(docid, fields):
    out = {k: list(v.values())[0] for k, v in fields.items() if k != '_c'}
    c = fields.get('_c', {}).get('stringValue')
    if c:
        key = base64.b64decode(os.environ['SEAL_KEY'])
        _, kid, b = c.split('.', 2)
        raw = base64.urlsafe_b64decode(b + '=' * (-len(b) % 4))
        inner = json.loads(AESGCM(key).decrypt(raw[:12], raw[12:], docid.encode()))
        out.update(inner)
    return out

pub = doc('config/dbptr')['pub']['stringValue']
sec = unseal('secrets/dbptr', doc('secrets/dbptr'))
priv = sec['priv']

TARGET = {'projectId': 'filmko-alt', 'appId': '1:919715041787:android:74c13b64934e36d89b3b5e',
          'apiKey': 'AIzaSyBy7otFBjnLrEY0GTDBC1V2RW0GX7HdxhQ', 'name': 'filmko-alt'}
v = int(time.time() * 1000)
canon = '%s|%s|%s|%d' % (TARGET['projectId'], TARGET['appId'], TARGET['apiKey'], v)
pk = load_der_private_key(base64.b64decode(priv), password=None)
sig = pk.sign(canon.encode(), ec.ECDSA(hashes.SHA256()))
pubk = load_der_public_key(base64.b64decode(pub))
pubk.verify(sig, canon.encode(), ec.ECDSA(hashes.SHA256()))
print('SIGN+VERIFY OK for', TARGET['projectId'], 'v', v)
payload = dict(TARGET, v=v, sig=base64.b64encode(sig).decode())
open('pointer.json', 'w').write(json.dumps(payload, ensure_ascii=False, indent=2))
print(json.dumps({k: (v if k != 'sig' else v[:16] + '...') for k, v in payload.items()}, ensure_ascii=False))
