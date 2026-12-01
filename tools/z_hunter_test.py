#!/usr/bin/env python3
"""One-shot z test for the التهيئة hunter: seeds a z site + z prepjob, runs link_hunter, verifies, purges. CI-only."""
import os, sys, json, time, urllib.request, urllib.parse
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import link_hunter as lh

tok, pid = lh.sa_token()
base = f"https://firestore.googleapis.com/v1/projects/{pid}/databases/(default)/documents"
H = {"Authorization": "Bearer " + tok, "Content-Type": "application/json"}

def req(method, url, body=None):
    r = urllib.request.Request(url, data=json.dumps(body).encode() if body else None, headers=H, method=method)
    try:
        return json.load(urllib.request.urlopen(r))
    except urllib.error.HTTPError as e:
        if e.code == 404: return None
        raise

# pre-clean: leftovers from earlier runs (same z title) so the run is idempotent
for d in (req("GET", base + "/titles") or {}).get("documents", []):
    if d.get("fields", {}).get("tmdbId", {}).get("integerValue") == 10378:
        path = d["name"].split("/documents/")[1]
        r = req("DELETE", base + "/" + path)
        print("pre-clean delete", path, "->", "ok" if r is None else json.dumps(r)[:120])
for d in (req("GET", base + "/pqueue") or {}).get("documents", []):
    if d.get("fields", {}).get("tmdbId", {}).get("integerValue") == 10378:
        req("DELETE", base + "/" + d["name"].split("/documents/")[1])
print("pre-clean done")
_dbg = [d for d in (req("GET", base + "/titles") or {}).get("documents", []) if "Big Buck" in json.dumps(d.get("fields", {}).get("name", {}))]
for d in _dbg:
    print("leftover title:", d["name"].split("/")[-1], json.dumps(d.get("fields", {}).get("tmdbId", {})))
print("titles total:", len((req("GET", base + "/titles") or {}).get("documents", [])))

# save existing prep_sites (feature is new; likely absent)
old_sites = req("GET", base + "/hub/prep_sites")
site_u = "https://raw.githubusercontent.com/maser0000000-cell/filmko-videos/main/docs/z_search.html"
sites = [{"mapValue": {"fields": {"u": {"stringValue": site_u}, "pat": {"stringValue": site_u}}}}]
req("PATCH", base + "/hub/prep_sites", {"fields": {"sites": {"arrayValue": {"values": sites}}}})
req("PATCH", base + "/prepjobs/z-hunt-1", {"fields": {
    "name": {"stringValue": "Big Buck Bunny"}, "kind": {"stringValue": "movie"},
    "title": {"stringValue": "Big Buck Bunny"}, "type": {"stringValue": "movie"},
    "tmdbId": {"integerValue": 10378}, "year": {"stringValue": "2008"},
    "state": {"stringValue": "searching"}, "created": {"integerValue": int(time.time())},
    "approvedAt": {"integerValue": int(time.time() * 1000)}}})
card_mid = [None]
try:
    lh.main()
    job = req("GET", base + "/prepjobs/z-hunt-1")
    f = job.get("fields", {})
    state = f.get("state", {}).get("stringValue")
    links = f.get("links", {}).get("arrayValue", {}).get("values", [])
    quals = sorted({int(x["mapValue"]["fields"]["q"]["integerValue"]) for x in links}, reverse=True)
    print("hunt:", state, "| links:", len(links), "| qualities:", quals)
    ok = state == "found" and len(links) >= 2 and quals[0] >= 720

    import subprocess
    env = dict(os.environ, NO_FETCH="1")
    r = subprocess.run(["node", "tools/prep_auto.mjs"], capture_output=True, text=True, env=env)
    print("auto:", (r.stdout or "").strip()[-1500:]); print("auto stderr:", (r.stderr or "").strip()[-800:])
    job = req("GET", base + "/prepjobs/z-hunt-1")
    f = job.get("fields", {})
    st2 = f.get("state", {}).get("stringValue")
    took = f.get("tookSec", {}).get("integerValue")
    card_mid[0] = f.get("card", {}).get("stringValue", "")
    print("queued:", st2, "| tookSec:", took, "| card:", bool(card_mid[0]))
    ok = ok and st2 == "queued" and bool(card_mid[0])
    job_id = f.get("jobId", {}).get("stringValue", "")
    print("jobId:", job_id or "-")
    ok = ok and bool(job_id)
    titles = (req("GET", base + "/titles") or {}).get("documents", [])
    ztitle = [d for d in titles if d.get("fields", {}).get("tmdbId", {}).get("integerValue") == 10378]
    print("title created:", len(ztitle))
    ok = ok and bool(ztitle)
    print("Z-HUNTER-TEST:", "PASS" if ok else "FAIL")
    sys.exit(0 if ok else 1)
finally:
    req("DELETE", base + "/prepjobs/z-hunt-1")
    if card_mid[0]:
        req("DELETE", base + "/adminsupport/main/msgs/" + card_mid[0])
    for d in (req("GET", base + "/pqueue") or {}).get("documents", []):
        if d.get("fields", {}).get("tmdbId", {}).get("integerValue") == 10378:
            req("DELETE", base + "/" + d["name"].split("/documents/")[1])
            for it in d.get("fields", {}).get("items", {}).get("arrayValue", {}).get("values", []):
                iid = it["mapValue"]["fields"]["id"]["stringValue"]
                req("DELETE", base + "/pjstatus/" + iid)
    for d in (req("GET", base + "/titles") or {}).get("documents", []):
        if d.get("fields", {}).get("tmdbId", {}).get("integerValue") == 10378:
            req("DELETE", base + "/" + d["name"].split("/documents/")[1])
    if old_sites is None:
        req("DELETE", base + "/hub/prep_sites")
    else:
        req("PATCH", base + "/hub/prep_sites", {"fields": old_sites.get("fields", {})})
    print("z docs purged")
