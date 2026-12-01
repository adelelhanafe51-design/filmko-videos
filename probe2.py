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
P = SA['project_id']
H = {'Authorization': 'Bearer ' + T}
out = {'sa_email': SA['client_email'], 'sa_project': P}


def get(u):
    try:
        r = urllib.request.urlopen(urllib.request.Request(u, headers=H), timeout=40)
        return r.status, json.load(r)
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.load(e)
        except Exception:
            return e.code, {'raw': e.read()[:300].decode('utf8', 'replace')}
    except Exception as e:
        return 0, {'err': str(e)[:200]}


# 1) which Firebase projects can this SA see / add
s, j = get('https://firebase.googleapis.com/v1beta1/projects?pageSize=20')
out['firebase_projects'] = {'status': s, 'body': j}
s, j = get('https://firebase.googleapis.com/v1beta1/availableProjects?pageSize=20')
out['firebase_available'] = {'status': s, 'body': j}
s, j = get('https://cloudresourcemanager.googleapis.com/v1/projects')
out['crm_projects'] = {'status': s, 'body': j}
s, j = get('https://cloudresourcemanager.googleapis.com/v1/organizations:search')
out['crm_orgs'] = {'status': s, 'body': j}

# 2) does filmko-alt exist and can we reach its Firestore
s, j = get('https://firestore.googleapis.com/v1/projects/filmko-alt/databases')
out['alt_databases'] = {'status': s, 'body': j}
s, j = get('https://firestore.googleapis.com/v1/projects/filmko-alt/databases/(default)/documents/config?pageSize=5')
out['alt_config'] = {'status': s, 'body': j}
s, j = get('https://firebase.googleapis.com/v1beta1/projects/filmko-alt')
out['alt_firebase'] = {'status': s, 'body': j}

# 3) full, untruncated primary docs
BASE = 'https://firestore.googleapis.com/v1/projects/%s/databases/(default)/documents' % P


def doc(path):
    s, j = get(BASE + '/' + path)
    return {'status': s, 'fields': j.get('fields') if isinstance(j, dict) else j}


for p in ('config/dbptr', 'config/app', 'hub/backup_run', 'hub/prep_sites', 'config/alerts', 'config/chatpub'):
    out['doc_' + p.replace('/', '_')] = doc(p)

# secrets: names + lengths only, never values
s, j = get(BASE + '/secrets?pageSize=50')
sec = []
for d in (j.get('documents') or []):
    did = d['name'].split('/')[-1]
    f = d.get('fields') or {}
    row = {'id': did, 'fields': {}}
    for k, v in f.items():
        if k == '_c':
            row['fields'][k] = 'sealed(len %d)' % len(v.get('stringValue', ''))
        else:
            sv = v.get('stringValue', '')
            row['fields'][k] = 'len %d' % len(sv) if sv else list(v.keys())[0]
    sec.append(row)
out['secrets_shape'] = sec

json.dump(out, open('probe2.json', 'w'), ensure_ascii=False, indent=1)
print(json.dumps({k: (v if k in ('sa_email', 'sa_project', 'secrets_shape') else
                      (v.get('status') if isinstance(v, dict) else v)) for k, v in out.items()}, ensure_ascii=False)[:1500])
for k in ('firebase_projects', 'firebase_available', 'crm_projects', 'crm_orgs', 'alt_databases', 'alt_config', 'alt_firebase'):
    print('##', k, json.dumps(out[k], ensure_ascii=False)[:700])
for k in ('doc_config_dbptr', 'doc_config_app', 'doc_hub_backup_run', 'doc_hub_prep_sites'):
    print('##', k, json.dumps(out[k], ensure_ascii=False)[:1200])
