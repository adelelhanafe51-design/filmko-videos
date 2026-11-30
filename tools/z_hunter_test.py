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

# save existing prep_sites (feature is new; likely absent)
old_sites = req("GET", base + "/hub/prep_sites")
site_u = "https://raw.githubusercontent.com/maser0000000-cell/filmko-videos/main/docs/z_search.html"
sites = [{"mapValue": {"fields": {"u": {"stringValue": site_u}, "pat": {"stringValue": site_u}}}}]
req("PATCH", base + "/hub/prep_sites", {"fields": {"sites": {"arrayValue": {"values": sites}}}})
req("PATCH", base + "/prepjobs/z-hunt-1", {"fields": {
    "name": {"stringValue": "z test movie"}, "kind": {"stringValue": "movie"},
    "state": {"stringValue": "searching"}, "created": {"integerValue": int(time.time())}}})
try:
    lh.main()
    job = req("GET", base + "/prepjobs/z-hunt-1")
    f = job.get("fields", {})
    state = f.get("state", {}).get("stringValue")
    links = f.get("links", {}).get("arrayValue", {}).get("values", [])
    quals = sorted({int(x["mapValue"]["fields"]["q"]["integerValue"]) for x in links}, reverse=True)
    print("state:", state, "| links:", len(links), "| qualities:", quals)
    ok = state == "confirm" and len(links) >= 2 and quals[0] == 1080
    print("Z-HUNTER-TEST:", "PASS" if ok else "FAIL")
    sys.exit(0 if ok else 1)
finally:
    req("DELETE", base + "/prepjobs/z-hunt-1")
    if old_sites is None:
        req("DELETE", base + "/hub/prep_sites")
    else:
        req("PATCH", base + "/hub/prep_sites", {"fields": old_sites.get("fields", {})})
    print("z docs purged")
