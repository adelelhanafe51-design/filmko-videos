#!/usr/bin/env python3
"""Server-side trigger for the external move (no phone needed).
Finds titles/episodes whose play links still point at an encrypted GitHub release (v-<id>/<name>.flk)
and dispatches publish_ext.yml for each such id. Idempotent. Env: FIREBASE_SA, GH_TOKEN, REPO. Flags: --dry (print only).
Safety: only ids whose v-<id> release still exists; only releases older than MIN_AGE_MIN (the app gets the first chance);
skips ids with a run queued/in progress, or with >= 3 failed runs. Never touches vmirrors/vkeys or any title not pointing at a GitHub release."""
import os, sys, re, json, time, subprocess, urllib.request, urllib.parse
DRY = "--dry" in sys.argv
REPO = os.environ.get("REPO", "")
MIN_AGE_MIN = int(os.environ.get("MIN_AGE_MIN", "20"))
RX = re.compile(r"/releases/download/v-([a-z0-9]+)/[A-Za-z0-9._-]+\.flk$")
Q = ("144","240","360","480","720","1080")
def sa_token():
    import jwt
    k = json.loads(os.environ["FIREBASE_SA"]); now = int(time.time())
    a = jwt.encode({"iss": k["client_email"], "scope": "https://www.googleapis.com/auth/datastore",
                    "aud": "https://oauth2.googleapis.com/token", "iat": now, "exp": now + 3000}, k["private_key"], algorithm="RS256")
    d = urllib.parse.urlencode({"grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer", "assertion": a}).encode()
    return json.load(urllib.request.urlopen(urllib.request.Request("https://oauth2.googleapis.com/token", d)))["access_token"], k["project_id"]
def fs(url, t):
    return json.load(urllib.request.urlopen(urllib.request.Request(url, headers={"Authorization": "Bearer " + t})))
def docs(base, t):
    out, tok = [], ""
    while True:
        d = fs(base + "?pageSize=300" + (f"&pageToken={tok}" if tok else ""), t)
        out += d.get("documents", []); tok = d.get("nextPageToken", "")
        if not tok: return out
def ids_of(doc):
    f = doc.get("fields", {}); found = set()
    for k in ["main"] + ["play" + q for q in Q] + ["dl" + q for q in Q]:
        s = f.get(k, {}).get("stringValue", "")
        m = RX.search(s)
        if m: found.add(m.group(1))
    return found
def gh(*a):
    return subprocess.run(["gh", *a], capture_output=True, text=True)
def patch(url, t, body):
    req = urllib.request.Request(url, data=json.dumps(body).encode(), method="PATCH",
                                 headers={"Authorization": "Bearer " + t, "Content-Type": "application/json"})
    return json.load(urllib.request.urlopen(req))
def main():
    t, pid = sa_token()
    base = f"https://firestore.googleapis.com/v1/projects/{pid}/databases/(default)/documents"
    server_items = set()  # server-owned jobs: no app 'first chance' wait
    work = {}  # id -> (title_id, doc_path or "")
    for td in docs(base + "/titles", t):
        tid = td["name"].split("/")[-1]
        for i in ids_of(td): work.setdefault(i, (tid, ""))
        for ed in docs(base + f"/titles/{tid}/episodes", t):
            for i in ids_of(ed): work.setdefault(i, (tid, f"titles/{tid}/episodes/" + ed["name"].split("/")[-1]))
    # server-owned queue jobs: fetch finished ok -> publish even if no phone linked the title (phone-independent)
    try:
        for pd in docs(base + "/pjstatus", t):
            f = pd.get("fields", {}); item = pd["name"].split("/")[-1]
            if f.get("stage", {}).get("stringValue") != "fetch" or f.get("state", {}).get("stringValue") != "ok": continue
            jid = f.get("jobId", {}).get("stringValue", "")
            if not jid: continue
            jd = fs(base + "/pqueue/" + jid, t)
            jf = jd.get("fields", {}) if jd else {}
            if jf.get("owner", {}).get("stringValue") != "server": continue
            tid = jf.get("titleId", {}).get("stringValue", "")
            if tid:
                work.setdefault(item, (tid, f.get("docPath", {}).get("stringValue", "")))
                server_items.add(item)
    except Exception as e:
        print("pqueue scan skipped:", e)
    print("candidates:", sorted(work))
    runs = json.loads(gh("run", "list", "-R", REPO, "-w", "publish_ext.yml", "-L", "100", "--json", "displayTitle,status,conclusion").stdout or "[]")
    stuck = []   # ids that failed 3 times: listed in config/ext_watch so the app can show them
    def process(vid, tid, path):
        rel = gh("release", "view", f"v-{vid}", "-R", REPO, "--json", "publishedAt,createdAt")
        if rel.returncode != 0: print(vid, "skip: release gone"); return
        ts = json.loads(rel.stdout).get("createdAt", "")
        import calendar
        age = (time.time() - calendar.timegm(time.strptime(ts, "%Y-%m-%dT%H:%M:%SZ"))) / 60 if ts else 0
        if age < MIN_AGE_MIN and vid not in server_items: print(vid, f"skip: release {age:.0f} min old (< {MIN_AGE_MIN})"); return
        mine = [r for r in runs if vid in r.get("displayTitle", "")]
        if any(r["status"] in ("queued", "in_progress", "waiting", "pending") for r in mine): print(vid, "skip: run in progress"); return
        if sum(1 for r in mine if r.get("conclusion") == "failure") >= 3:
            stuck.append(vid); print(vid, "skip: 3 failed runs, needs a human"); return
        cmd = ["workflow", "run", "publish_ext.yml", "-R", REPO, "-f", f"id={vid}", "-f", f"title_id={tid}", "-f", "dry_run=false", "-f", "min_copies=3"]
        if path: cmd += ["-f", f"doc_path={path}"]
        if DRY: print(vid, "DRY would dispatch:", " ".join(cmd[3:])); return
        r = gh(*cmd); print(vid, "dispatched" if r.returncode == 0 else "dispatch failed: " + r.stderr[:200])
    for vid, (tid, path) in sorted(work.items()):
        try:
            process(vid, tid, path)
        except Exception as e:
            print(vid, "error (skipped this run):", e)
    if not DRY:
        try:
            patch(f"{base}/config/ext_watch?updateMask.fieldPaths=stuck&updateMask.fieldPaths=at", t,
                  {"fields": {"stuck": {"stringValue": " ".join(sorted(set(stuck)))},
                              "at": {"integerValue": str(int(time.time() * 1000))}}})
        except Exception as e:
            print("stuck list not written:", e)
def sweep_orphans():
    """temporary part-<id> releases (parallel slices) are deleted by fetch right after use; drop any left > 3h (failed run)"""
    try:
        rels = json.loads(gh("release", "list", "-R", REPO, "-L", "100", "--json", "tagName,createdAt").stdout or "[]")
        import calendar
        for r in rels:
            tg = r.get("tagName", "")
            if not tg.startswith("part-"): continue
            ts = r.get("createdAt", ""); age = (time.time() - calendar.timegm(time.strptime(ts, "%Y-%m-%dT%H:%M:%SZ"))) / 60 if ts else 999
            if age > 180:
                print("orphan", tg, f"{age:.0f} min old:", "DRY" if DRY else ("deleted" if gh("release", "delete", tg, "-R", REPO, "--cleanup-tag", "-y").returncode == 0 else "delete failed"))
    except Exception as e: print("orphan sweep skipped:", e)
main()
sweep_orphans()
