import json, os, sys, time, hashlib, urllib.request, urllib.parse, urllib.error
import jwt

SA = json.loads(os.environ['FIREBASE_SA'])
now = int(time.time())
claim = {'iss': SA['client_email'], 'scope': 'https://www.googleapis.com/auth/datastore',
         'aud': 'https://oauth2.googleapis.com/token', 'iat': now, 'exp': now + 3600}
body = urllib.parse.urlencode({'grant_type': 'urn:ietf:params:oauth:grant-type:jwt-bearer',
                               'assertion': jwt.encode(claim, SA['private_key'], algorithm='RS256')}).encode()
T = json.load(urllib.request.urlopen(urllib.request.Request('https://oauth2.googleapis.com/token', data=body), timeout=30))['access_token']
H = {'Authorization': 'Bearer ' + T, 'Content-Type': 'application/json'}
B = 'https://firestore.googleapis.com/v1/projects/%s/databases/(default)/documents'
SRC, DST = 'filmko-main', 'filmko-alt'
NO_DELETE = {'hub'}          # run records: copied but never deleted on the alt
SELFTEST = '--selftest' in sys.argv


def call(method, u, data=None):
    try:
        r = urllib.request.urlopen(urllib.request.Request(u, data=json.dumps(data).encode() if data is not None else None, headers=H, method=method), timeout=60)
        raw = r.read()
        return r.status, (json.loads(raw) if raw else {})
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.load(e)
        except Exception:
            return e.code, {}


def cols(p):
    s, j = call('POST', (B % p) + ':listCollectionIds', {'pageSize': 100})
    return j.get('collectionIds', []) if s == 200 else []


def all_docs(p, cid):
    out, page = {}, None
    while True:
        u = (B % p) + '/' + cid + '?pageSize=300' + ('&pageToken=' + urllib.parse.quote(page) if page else '')
        s, j = call('GET', u)
        if s != 200:
            break
        for d in j.get('documents', []):
            out[d['name'].split('/')[-1]] = d.get('fields') or {}
        page = j.get('nextPageToken')
        if not page:
            break
    return out


def h(fields):
    return hashlib.sha256(json.dumps(fields, sort_keys=True, ensure_ascii=False).encode()).hexdigest()


def write(cid, did, fields):
    return call('PATCH', (B % DST) + '/' + cid + '/' + urllib.parse.quote(did), {'fields': fields})[0] == 200


def drop(cid, did):
    return call('DELETE', (B % DST) + '/' + cid + '/' + urllib.parse.quote(did))[0] == 200


def sync(verbose=True):
    stats = {'added': 0, 'updated': 0, 'deleted': 0, 'failed': 0, 'collections': 0}
    samples = []
    for cid in sorted(set(cols(SRC)) | set(cols(DST))):
        s, d = all_docs(SRC, cid), all_docs(DST, cid)
        stats['collections'] += 1
        for did in set(s) & set(d):
            if h(s[did]) != h(d[did]):
                if write(cid, did, s[did]):
                    stats['updated'] += 1
                    samples.append('updated %s/%s' % (cid, did))
                else:
                    stats['failed'] += 1
                    samples.append('FAILED update %s/%s' % (cid, did))
        for did in set(s) - set(d):
            if write(cid, did, s[did]):
                stats['added'] += 1
                samples.append('added %s/%s' % (cid, did))
            else:
                stats['failed'] += 1
                samples.append('FAILED add %s/%s' % (cid, did))
        if cid not in NO_DELETE:
            for did in set(d) - set(s):
                if drop(cid, did):
                    stats['deleted'] += 1
                    samples.append('deleted %s/%s' % (cid, did))
                else:
                    stats['failed'] += 1
                    samples.append('FAILED delete %s/%s' % (cid, did))
    if verbose:
        for line in samples[:40]:
            print('  ' + line)
        print('RECONCILE', json.dumps(stats))
    return stats, samples


if SELFTEST:
    # 1. create a test doc on the primary, sync, confirm it lands on the alt
    doc = {'probe': {'stringValue': 'created by reconcile selftest'}, 'at': {'integerValue': str(int(time.time() * 1000))}}
    s1 = call('PATCH', (B % SRC) + '/hub/zz_reconcile_probe', {'fields': doc})[0]
    sync()
    landed = call('GET', (B % DST) + '/hub/zz_reconcile_probe')[0] == 200
    print('SELFTEST create->alt:', s1, 'landed=', landed)
    # 2. delete it on the primary, sync, confirm it is gone from the alt
    call('DELETE', (B % SRC) + '/hub/zz_reconcile_probe')
    time.sleep(2)
    sync()
    gone = call('GET', (B % DST) + '/hub/zz_reconcile_probe')[0] == 404
    print('SELFTEST delete->alt:', 'gone=', gone)
    ok = landed and gone
    print('SELFTEST: ' + ('PASS' if ok else 'FAIL'))
    sys.exit(0 if ok else 1)

stats, samples = sync()
log = {'at': int(time.time() * 1000), 'stats': stats, 'samples': samples[:20]}
call('PATCH', (B % SRC) + '/hub/reconcile', {'fields': {
    'at': {'integerValue': str(log['at'])},
    'json': {'stringValue': json.dumps(log, ensure_ascii=False)},
    'ok': {'booleanValue': stats['failed'] == 0},
}})
print('logged to hub/reconcile')
