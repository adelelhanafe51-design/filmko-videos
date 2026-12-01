import json, os, time, urllib.request, urllib.parse
import jwt
SA=json.loads(os.environ['FIREBASE_SA']); now=int(time.time())
c={'iss':SA['client_email'],'scope':'https://www.googleapis.com/auth/datastore','aud':'https://oauth2.googleapis.com/token','iat':now,'exp':now+3600}
b=urllib.parse.urlencode({'grant_type':'urn:ietf:params:oauth:grant-type:jwt-bearer','assertion':jwt.encode(c,SA['private_key'],algorithm='RS256')}).encode()
T=json.load(urllib.request.urlopen(urllib.request.Request('https://oauth2.googleapis.com/token',data=b),timeout=30))['access_token']
U="https://firestore.googleapis.com/v1/projects/%s/databases/(default)/documents/hub/storage_report"%SA['project_id']
d=json.load(urllib.request.urlopen(urllib.request.Request(U,headers={'Authorization':'Bearer '+T}),timeout=30))
j=json.loads(d['fields']['json']['stringValue'])
print('files',j.get('files'),'copies',j.get('copies'),'alive',j.get('alive'),'dead',j.get('dead'))
p=j.get('providers') or {}
tot=0
for k,v in sorted(p.items(), key=lambda x:-(x[1].get('bytes') or 0)):
    by=v.get('bytes') or 0; tot=max(tot,by)
    print('%-16s copies=%-5s alive=%-5s bytes=%.2f GB' % (k, v.get('copies'), v.get('alive'), by/1073741824.0))
print('largest provider total: %.2f GB' % (tot/1073741824.0))
fl=j.get('files_list') or j.get('sizes') or None
print('sample keys of report:', list(j.keys())[:12])
