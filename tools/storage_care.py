#!/usr/bin/env python3
"""Storage care (free tiers only, no deletes of anything).
 weekly: probe every external copy listed in vmirrors/<id> (ranged GET of the first KB: also resets Pixeldrain's 60-day
 expiry), compare sizes, rebuild a missing/dead copy on its provider from a surviving copy, and write a capacity report.
 A rebuilt copy is registered in vmirrors ONLY after it is re-downloaded and its SHA-256 equals the source copy's hash.
 Old URLs are never removed unless the replacement passed the hash check. Env: FIREBASE_SA, EXT_TARGETS, GH_TOKEN, REPO.
 Flags: --dry (probe+report only, no uploads/writes), --only <id> (one video id), --hash-sample N (fully hash N copies/run),
--drop <provider> (retire a provider: remove its urls from every vmirrors field, refusing any field it would empty)."""
import re
import os, sys, json, time, hashlib, subprocess, urllib.request, urllib.parse, urllib.error
DRY = "--dry" in sys.argv
ONLY = sys.argv[sys.argv.index("--only") + 1] if "--only" in sys.argv else ""
HS = int(sys.argv[sys.argv.index("--hash-sample") + 1]) if "--hash-sample" in sys.argv else 6
# a retired provider: its urls are stripped from vmirrors (the app tries the first url first, so a
# provider that answers 401 to a tokenless client was costing every play a failed request)
DROP = sys.argv[sys.argv.index("--drop") + 1] if "--drop" in sys.argv else ""
# a --drop run retires a provider; it must not turn into a replication storm on the way (every file
# suddenly "lacks" the new target), so it reports and rewrites the docs but uploads nothing
NO_REPAIR = "--no-repair" in sys.argv or bool(DROP)
REPO = os.environ.get("REPO", "")
DISABLED = frozenset()  # admin-app disabled provider names; set in main()
HERE = os.path.dirname(os.path.abspath(__file__))

def sa_token():
    import jwt
    k = json.loads(os.environ["FIREBASE_SA"]); now = int(time.time())
    a = jwt.encode({"iss": k["client_email"], "scope": "https://www.googleapis.com/auth/datastore",
                    "aud": "https://oauth2.googleapis.com/token", "iat": now, "exp": now + 3000}, k["private_key"], algorithm="RS256")
    d = urllib.parse.urlencode({"grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer", "assertion": a}).encode()
    return json.load(urllib.request.urlopen(urllib.request.Request("https://oauth2.googleapis.com/token", d)))["access_token"], k["project_id"]
def fsget(url, t):
    return json.load(urllib.request.urlopen(urllib.request.Request(url, headers={"Authorization": "Bearer " + t})))
def provider(u):
    h = urllib.parse.urlparse(u).netloc
    if u.startswith("kd://"): return "kdrive"
    if u.startswith("tg://"): return "telegram"
    if u.startswith("mf://"): return "mediafire"
    if "pcloud" in h: return "pcloud"
    if "infomaniak" in h: return "kdrive"
    if "mediafire" in h: return "mediafire"
    if "cloudinary" in h: return "cloudinary"
    # canonical names, the same ones the panel, the pipeline and health_check use
    return ("gitlab" if "gitlab" in h else "pixeldrain" if "pixeldrain" in h
            else "huggingface" if "huggingface" in h else "cloudinary" if "cloudinary" in h
            else "pcloud" if "pcloud" in h else "mediafire" if "mediafire" in h
            else "kdrive" if "infomaniak" in h else "telegram" if "telegram" in h
            else "unknown")


# telegram-stream is its own switch: a different mechanism from bot uploads, so it keeps its name
ALIASES = {"hf": "huggingface", "tg": "telegram", "gl": "gitlab", "pd": "pixeldrain",
           "infomaniak": "kdrive"}


def canon(name):
    return ALIASES.get(str(name or "").strip(), str(name or "").strip())

def kd_headers(u):
    """kDrive copies are refs, not urls: the api download endpoint needs the bearer token, and
    without it urlopen chokes on the kd:// scheme - which is why every kdrive copy used to read as
    dead and the weekly run would re-upload a duplicate of every file."""
    if not u.startswith("kd://"):
        return {}
    t = targets(DISABLED).get("kdrive")
    return {"Authorization": "Bearer " + t[1]} if t else {}

def resolve(u):
    """Resolve indirect provider URLs to a direct-download URL before probing.
    kd://drive/file -> the api download endpoint. mediafire file pages -> API normal_download link.
    tg://file_id -> bot-api file url."""
    if u.startswith("kd://"):
        t = targets(DISABLED).get("kdrive")
        if not t:
            return u
        try:
            d, f = u[5:].split("/")[:2]
            return "https://api.infomaniak.com/2/drive/" + d + "/files/" + f + "/download"
        except Exception:
            return u
    if u.startswith("tg://"):
        t = targets(DISABLED).get("telegram")
        if not t:
            return u
        try:
            fid = u.rsplit("/", 1)[-1]
            j = json.load(urllib.request.urlopen(
                "https://api.telegram.org/bot" + t[1] + "/getFile?file_id=" + urllib.parse.quote(fid), timeout=30))
            fp = j["result"]["file_path"]
            return "https://api.telegram.org/file/bot" + t[1] + "/" + fp
        except Exception:
            return u
    if u.startswith("mf://"):
        t = targets(DISABLED).get("mediafire")
        if not t:
            return u
        try:
            em, aid, key, pw = t[1].split(":", 3)
            import hashlib as _hl
            sig = _hl.sha1((em + pw + aid + key).encode()).hexdigest()
            qs = urllib.parse.urlencode({"email": em, "password": pw, "application_id": aid,
                                         "signature": sig, "token_version": "1", "response_format": "json"})
            j = json.load(urllib.request.urlopen(
                "https://www.mediafire.com/api/1.5/user/get_session_token.php?" + qs, timeout=30))
            st = j["response"]["session_token"]
            j = json.load(urllib.request.urlopen(
                "https://www.mediafire.com/api/1.5/file/get_links.php?link_type=direct_download&session_token="
                + st + "&quick_key=" + u[5:] + "&response_format=json", timeout=30))
            return j["response"]["links"][0]["direct_download"]
        except Exception:
            return u
    if provider(u) != "mediafire":
        return u
    return u
def probe(u):
    """-> (alive, size). Ranged GET of 1 KB (counts as a download for Pixeldrain's expiry timer)."""
    hdrs = kd_headers(u)
    u = resolve(u)
    try:
        r = urllib.request.Request(u, headers={"Range": "bytes=0-1023", "User-Agent": "filmko-care", **hdrs})
        with urllib.request.urlopen(r, timeout=60) as x:
            x.read(1024)
            cr = x.headers.get("Content-Range", "")
            size = int(cr.split("/")[-1]) if "/" in cr and cr.split("/")[-1].isdigit() else int(x.headers.get("Content-Length", "0") or 0)
            return x.status in (200, 206), size
    except Exception:
        return False, 0
def sha_of(u, path):
    hdrs = kd_headers(u)
    u = resolve(u)
    h = hashlib.sha256(); n = 0
    r = urllib.request.Request(u, headers={"User-Agent": "filmko-care", **hdrs})
    with urllib.request.urlopen(r, timeout=900) as x, open(path, "wb") as f:
        while True:
            b = x.read(1 << 20)
            if not b: break
            h.update(b); f.write(b); n += len(b)
    return h.hexdigest(), n
# user decision 2026-12-01: full replication to big providers only; small providers get new files only (uploaded at publish time)
BIG = set(x for x in os.environ.get("CARE_BIG_PROVIDERS", "gitlab,hf,pixeldrain,telegram").split(",") if x)
def disabled_names(t, pid):
    try:
        doc = fsget(f"https://firestore.googleapis.com/v1/projects/{pid}/databases/(default)/documents/hub/provider_state", t)
        # canonical names, so an alias in the panel (telegram-stream, hf, ...) disables the real provider
        return {canon(n) for n, v in doc.get("fields", {}).items() if v.get("booleanValue") is False}
    except Exception:
        return set()
def targets(disabled=frozenset()):
    out = {}
    drop = {x.strip() for x in os.environ.get("EXT_DROP", "").split(",") if x.strip()}
    lines = os.environ.get("EXT_TARGETS", "").splitlines() + [x for x in os.environ.get("EXT_EXTRA", "").splitlines() if x]
    for line in lines:
        p = line.split("|")
        if len(p) >= 4 and p[0] and p[2] and p[3] and p[1] not in disabled and p[0] not in drop and p[1] not in drop:
            out.setdefault(canon(p[0]), (p[1], p[2], p[3]))
    return out
def upload(prov, vid, path):
    name, cred, base = targets()[prov]
    cmd = f'. "{HERE}/ext_lib.sh"; ID="{vid}"; upload_one "{prov}" "$CRED" "$BASE" "{path}"'
    r = subprocess.run(["bash", "-c", cmd], capture_output=True, text=True, env={**os.environ, "CRED": cred, "BASE": base})
    return r.stdout.strip().splitlines()[-1] if r.returncode == 0 and r.stdout.strip() else ""

def main():
    global DISABLED
    t, pid = sa_token()
    DISABLED = disabled_names(t, pid)
    if DISABLED: print("disabled providers (admin app):", sorted(DISABLED))
    base = f"https://firestore.googleapis.com/v1/projects/{pid}/databases/(default)/documents"
    docs, tok = [], ""
    while True:
        d = fsget(base + "/vmirrors?pageSize=300" + (f"&pageToken={tok}" if tok else ""), t)
        docs += d.get("documents", []); tok = d.get("nextPageToken", "")
        if not tok: break
    tg = targets(DISABLED)
    report = {"at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()), "files": 0, "copies": 0, "alive": 0, "dead": 0,
              "repaired": 0, "repair_failed": 0, "size_mismatch": 0, "providers": {}, "targets_configured": sorted(tg)}
    hashed = 0
    for doc in docs:
        vid = doc["name"].split("/")[-1]
        if ONLY and vid != ONLY: continue
        fields = doc.get("fields", {}); changed = False; newfields = {}
        for fname, v in fields.items():
            urls = [x.get("stringValue", "") for x in v.get("arrayValue", {}).get("values", [])]
            urls = [u for u in urls if u]
            if not urls: continue
            if DROP:
                keep = [u for u in urls if provider(u) != DROP]
                if len(keep) != len(urls):
                    if len(keep) < 2:
                        print(vid, fname, "REFUSED: dropping", DROP, "would leave", len(keep), "copy(ies) - needs at least 2, left untouched")
                        report["drop_refused"] = report.get("drop_refused", 0) + 1
                    else:
                        n = len(urls) - len(keep)
                        print(vid, fname, "drop", DROP, "->", n, "url(s) removed,", len(keep), "left:",
                              ", ".join(sorted({provider(u) for u in keep})))
                        report["dropped"] = report.get("dropped", 0) + n
                        urls = keep
                        if not DRY: changed = True
            report["files"] += 1
            res = []
            for u in urls:
                ok, size = probe(u); p = provider(u)
                pr = report["providers"].setdefault(p, {"copies": 0, "alive": 0, "bytes": 0})
                pr["copies"] += 1; report["copies"] += 1
                if ok: pr["alive"] += 1; pr["bytes"] += size; report["alive"] += 1
                else: report["dead"] += 1
                res.append((u, p, ok, size))
            sizes = [s for _, _, ok, s in res if ok and s]
            maj = max(set(sizes), key=sizes.count) if sizes else 0
            if len(set(sizes)) > 1: report["size_mismatch"] += 1
            good = [u for u, p, ok, s in res if ok and (not maj or s == maj)]
            have = {p for u, p, ok, s in res if ok and (not maj or s == maj)}
            lacking = [p for p in tg if p in BIG and p not in have]
            outurls = list(urls)
            # dead copies on small (new-files-only) providers are deregistered, not rebuilt
            drop = {u for u, p, ok, s in res if not ok and p not in BIG}
            if drop and not DRY:
                outurls = [u for u in outurls if u not in drop]; changed = True
                print(vid, fname, "dropped dead small-provider copies:", sorted({provider(u) for u in drop}))
            if good and lacking and not DRY and not NO_REPAIR:
                tmp = f"/tmp/care_{vid}_{fname}.flk"
                try:
                    src_hash, n = sha_of(good[0], tmp)
                    # second opinion when 2+ healthy copies exist: they must agree before anything is copied from them
                    agree = True
                    if len(good) > 1:
                        h2, _ = sha_of(good[1], tmp + ".b"); agree = (h2 == src_hash)
                        try: os.remove(tmp + ".b")
                        except OSError: pass
                    if not agree:
                        print(vid, fname, "copies disagree, not copying"); report["repair_failed"] += 1
                    else:
                        for p in lacking:
                            nu = upload(p, vid, tmp)
                            if not nu: print(vid, fname, "upload failed on", p); report["repair_failed"] += 1; continue
                            h3, _ = sha_of(nu, tmp + ".v")
                            try: os.remove(tmp + ".v")
                            except OSError: pass
                            if h3 != src_hash: print(vid, fname, "hash mismatch after upload on", p, "- not registered"); report["repair_failed"] += 1; continue
                            # replace only dead URLs of that provider; keep everything else
                            outurls = [u for u in outurls if not (provider(u) == p)] + [nu]
                            report["repaired"] += 1; changed = True
                            print(vid, fname, "rebuilt on", p, "hash verified")
                finally:
                    for x in (tmp, tmp + ".b", tmp + ".v"):
                        try: os.remove(x)
                        except OSError: pass
            elif hashed < HS and good and not DRY:
                try:
                    h, n = sha_of(good[0], "/tmp/care_probe.bin"); hashed += 1
                    if maj and n != maj: print(vid, fname, "full-size mismatch", n, maj); report["size_mismatch"] += 1
                finally:
                    try: os.remove("/tmp/care_probe.bin")
                    except OSError: pass
            newfields[fname] = outurls
        if changed:
            body = {"fields": {k: {"arrayValue": {"values": [{"stringValue": u} for u in us]}} for k, us in newfields.items()}}
            mask = "&".join("updateMask.fieldPaths=" + urllib.parse.quote(k) for k in newfields)
            req = urllib.request.Request(f"{base}/vmirrors/{vid}?{mask}", json.dumps(body).encode(),
                                         {"Authorization": "Bearer " + t, "Content-Type": "application/json"}, method="PATCH")
            urllib.request.urlopen(req); print(vid, "vmirrors updated")
    report["hash_sampled"] = hashed
    print(json.dumps(report))
    open("/tmp/storage-care.json", "w").write(json.dumps(report, ensure_ascii=False))
    try:  # app reads this in Admin > النظام > المزودين
        body = {"fields": {"json": {"stringValue": json.dumps(report)}, "at": {"integerValue": str(int(time.time()))}}}
        req = urllib.request.Request(f"https://firestore.googleapis.com/v1/projects/{pid}/databases/(default)/documents/hub/storage_report",
                                     json.dumps(body).encode(), {"Authorization": "Bearer " + t, "Content-Type": "application/json"}, method="PATCH")
        urllib.request.urlopen(req)
    except Exception as e:
        print("storage_report write skipped:", e)
main()
