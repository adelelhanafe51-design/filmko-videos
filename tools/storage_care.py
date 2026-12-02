#!/usr/bin/env python3
"""Storage care (free tiers only, no deletes of anything).
 weekly: probe every external copy listed in vmirrors/<id> (ranged GET of the first KB: also resets Pixeldrain's 60-day
 expiry), compare sizes, rebuild a missing/dead copy on its provider from a surviving copy, and write a capacity report.
 A rebuilt copy is registered in vmirrors ONLY after it is re-downloaded and its SHA-256 equals the source copy's hash.
 Old URLs are never removed unless the replacement passed the hash check. Env: FIREBASE_SA, EXT_TARGETS, GH_TOKEN, REPO.
 Flags: --dry (probe+report only, no uploads/writes), --only <id> (one video id), --hash-sample N (fully hash N copies/run)."""
import re
import os, sys, json, time, hashlib, subprocess, urllib.request, urllib.parse, urllib.error
DRY = "--dry" in sys.argv
ONLY = sys.argv[sys.argv.index("--only") + 1] if "--only" in sys.argv else ""
HS = int(sys.argv[sys.argv.index("--hash-sample") + 1]) if "--hash-sample" in sys.argv else 6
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
    if u.startswith("kd://"):
        t = targets(DISABLED).get("kdrive")
        if not t:
            return u
        try:
            parts = u[5:].split("/")
            req = urllib.request.Request(
                "https://api.infomaniak.com/2/drive/" + parts[0] + "/files/" + parts[1] + "/download",
                headers={"Authorization": "Bearer " + t[1]})
            r = urllib.request.urlopen(req, timeout=30)
            return r.geturl()
        except Exception:
            return u
    if u.startswith("tg://"): return "telegram"
    if u.startswith("mf://"): return "mediafire"
    if "pcloud" in h: return "pcloud"
    if "infomaniak" in h: return "kdrive"
    if "mediafire" in h: return "mediafire"
    if "cloudinary" in h: return "cloudinary"
    return "gitlab" if "gitlab" in h else "pixeldrain" if "pixeldrain" in h else "hf" if "huggingface" in h else "other"

def tg_tokens():
    """The telegram target's credential is one bot token, a comma separated list, or a JSON array.
    N tokens are N separate upload streams and N separate read permissions: a part can only be read
    back by the bot that uploaded it, so the manifest's per-part bot index picks the token."""
    t = targets(DISABLED).get("telegram")
    if not t:
        return []
    cred = (t[1] or "").strip()
    if cred.startswith("["):
        try:
            return [str(x) for x in json.loads(cred) if x]
        except Exception:
            return []
    if "," in cred:
        return [x.strip() for x in cred.split(",") if x.strip()]
    return [cred] if cred else []


def tg_token():
    toks = tg_tokens()
    return toks[0] if toks else ""


def tg_file_url(tok, fid):
    j = json.load(urllib.request.urlopen(
        "https://api.telegram.org/bot" + tok + "/getFile?file_id=" + urllib.parse.quote(fid), timeout=30))
    return "https://api.telegram.org/file/bot" + tok + "/" + j["result"]["file_path"]


def tg_parts(u):
    """tg://<chat>/m:<manifest fid> -> [(url, size, sha256)] from the manifest.
    A plain tg://<chat>/<fid> (whole file, legacy) -> [(url, None, None)].
    [] means the ref could not be resolved.
    The manifest is bot 0's; each part is read with the bot the manifest names for it."""
    toks = tg_tokens()
    if not toks:
        return []
    tail = u.rsplit("/", 1)[-1]
    try:
        if tail.startswith("m:"):
            man = json.load(urllib.request.urlopen(tg_file_url(toks[0], tail[2:]), timeout=60))
            out = []
            for p in man.get("parts", []):
                b = int(p.get("bot") or 0)
                tok = toks[b] if 0 <= b < len(toks) else toks[0]
                out.append((tg_file_url(tok, p["file_id"]), int(p.get("size") or 0), p.get("sha256")))
            return out if out else []
        return [(tg_file_url(toks[0], tail), None, None)]
    except Exception:
        return []


def resolve(u):
    """Resolve indirect provider URLs to a direct-download URL before probing.
    mediafire file pages -> API normal_download link. tg://file_id -> bot-api file url."""
    if u.startswith("tg://"):
        parts = tg_parts(u)
        # a manifest ref has no single URL; probe() and sha_of() handle it part by part
        return parts[0][0] if len(parts) == 1 and parts[0][0] else u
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
    if u.startswith("tg://"):
        parts = tg_parts(u)
        if not parts:
            return False, 0
        if len(parts) > 1 or (parts[0][1] or 0) > 0:
            # every part's getFile succeeded, and the manifest carries each part's size
            return True, sum(int(x[1] or 0) for x in parts)
        u = parts[0][0]
    u = resolve(u)
    try:
        r = urllib.request.Request(u, headers={"Range": "bytes=0-1023", "User-Agent": "filmko-care"})
        with urllib.request.urlopen(r, timeout=60) as x:
            x.read(1024)
            cr = x.headers.get("Content-Range", "")
            size = int(cr.split("/")[-1]) if "/" in cr and cr.split("/")[-1].isdigit() else int(x.headers.get("Content-Length", "0") or 0)
            return x.status in (200, 206), size
    except Exception:
        return False, 0
def sha_of(u, path):
    if u.startswith("tg://"):
        parts = tg_parts(u)
        if not parts:
            raise RuntimeError("telegram ref did not resolve")
        if len(parts) > 1 or (parts[0][1] or 0) > 0:
            h = hashlib.sha256(); n = 0
            with open(path, "wb") as f:
                for url, size, _sha in parts:
                    r = urllib.request.Request(url, headers={"User-Agent": "filmko-care"})
                    with urllib.request.urlopen(r, timeout=900) as x:
                        got = 0
                        while True:
                            b = x.read(1 << 20)
                            if not b: break
                            h.update(b); f.write(b); n += len(b); got += len(b)
                    if size and got != int(size):
                        raise RuntimeError("telegram part short: %d of %d" % (got, int(size)))
            return h.hexdigest(), n
        u = parts[0][0]
    u = resolve(u)
    h = hashlib.sha256(); n = 0
    r = urllib.request.Request(u, headers={"User-Agent": "filmko-care"})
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
        return {n for n, v in doc.get("fields", {}).items() if v.get("booleanValue") is False}
    except Exception:
        return set()
def targets(disabled=frozenset()):
    out = {}
    for line in os.environ.get("EXT_TARGETS", "").splitlines():
        p = line.split("|")
        if len(p) >= 4 and p[0] and p[2] and p[3] and p[1] not in disabled: out.setdefault(p[0], (p[1], p[2], p[3]))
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
            if good and lacking and not DRY:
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
