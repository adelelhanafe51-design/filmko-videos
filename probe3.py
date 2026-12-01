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


T = tok('https://www.googleapis.com/auth/cloud-platform')
H = {'Authorization': 'Bearer ' + T, 'Content-Type': 'application/json'}
out = {}


def call(method, u, data=None):
    try:
        r = urllib.request.urlopen(urllib.request.Request(u, data=json.dumps(data).encode() if data is not None else None, headers=H, method=method), timeout=40)
        return r.status, json.load(r)
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.load(e)
        except Exception:
            return e.code, {'raw': e.read()[:300].decode('utf8', 'replace')}
    except Exception as e:
        return 0, {'err': str(e)[:200]}


out['iam'] = call('POST', 'https://cloudresourcemanager.googleapis.com/v1/projects/filmko-main:getIamPolicy', {})
out['billing'] = call('GET', 'https://cloudbilling.googleapis.com/v1/billingAccounts')
out['alt_exists'] = call('GET', 'https://cloudresourcemanager.googleapis.com/v1/projects/filmko-alt')
out['create_alt'] = call('POST', 'https://cloudresourcemanager.googleapis.com/v1/projects',
                         {'projectId': 'filmko-alt', 'name': 'filmko-alt'})
out['create_alt2'] = call('POST', 'https://cloudresourcemanager.googleapis.com/v1/projects',
                          {'projectId': 'filmko-backup-1', 'name': 'filmko-backup-1'})

json.dump(out, open('probe3.json', 'w'), ensure_ascii=False, indent=1)
for k, v in out.items():
    print('##', k, json.dumps(v, ensure_ascii=False)[:800])
