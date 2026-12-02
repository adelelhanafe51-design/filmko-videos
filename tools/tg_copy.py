#!/usr/bin/env python3
"""Copy one published video's telegram copies from one channel to another, part by part.

The app splits telegram into two providers by the channel in the ref (SystemV2.kt provOf): the refs
whose target is the stream channel are the streaming card, every other tg:// ref is the backup card.
This reads the copy already in the source channel, re-uploads the same parts to the destination
channel with the bots round-robin, builds a v2 manifest, reads the new parts back and hashes them, and
only then appends the new ref to the same vmirrors array the other providers use.

Env: FIREBASE_SA, ID, SRC_CHAT, DST_CHAT, TG_TOKENS (JSON array), DRY_RUN=1 to skip the Firestore write.
"""
import hashlib, json, os, sys, time, urllib.error, urllib.parse, urllib.request

ID = os.environ["ID"]
SRC = str(os.environ["SRC_CHAT"]).strip()
DST = str(os.environ["DST_CHAT"]).strip()
TOKS = [t for t in json.loads(os.environ["TG_TOKENS"]) if t]
DRY = os.environ.get("DRY_RUN") == "1"
PART = 18874368


def api(tok, method, **params):
    url = "https://api.telegram.org/bot%s/%s" % (tok, method)
    data = urllib.parse.urlencode(params).encode() if params else None
    req = urllib.request.Request(url, data=data)
    try:
        with urllib.request.urlopen(req, timeout=300) as r:
            return json.load(r)
    except urllib.error.HTTPError as e:
        try:
            return json.loads(e.read().decode() or "{}")
        except Exception:
            return {"ok": False, "description": "http %s" % e.code}


def file_url(tok, fid):
    j = api(tok, "getFile", file_id=fid)
    if not j.get("ok"):
        raise RuntimeError("getFile: " + str(j.get("description"))[:80])
    return "https://api.telegram.org/file/bot%s/%s" % (tok, j["result"]["file_path"])


def download(tok, fid, dest):
    u = file_url(tok, fid)
    with urllib.request.urlopen(urllib.request.Request(u, headers={"User-Agent": "filmko-copy"}), timeout=900) as r, open(dest, "wb") as f:
        h = hashlib.sha256()
        while True:
            b = r.read(1 << 20)
            if not b:
                break
            h.update(b)
            f.write(b)
    return h.hexdigest(), os.path.getsize(dest)


_sent = 0
_win = 0


def send_doc(tok, path, name):
    """20 documents a minute per bot and chat: keep a rolling window, honour retry_after."""
    global _sent, _win
    for _ in range(6):
        now = int(time.time())
        if not _win or now - _win >= 60:
            _win, _sent = now, 0
        if _sent >= 18:
            time.sleep(61 - (now - _win))
            _win, _sent = int(time.time()), 0
        _sent += 1
        # multipart upload (urlencode cannot carry a file)
        boundary = "----filmko" + str(int(time.time() * 1000))
        body = []
        for k, v in (("chat_id", DST),):
            body.append(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"%s\"\r\n\r\n%s\r\n" % (k, v)).encode())
        body.append(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"document\"; filename=\"%s\"\r\nContent-Type: application/octet-stream\r\n\r\n" % name).encode())
        with open(path, "rb") as f:
            body.append(f.read())
        body.append(("\r\n--" + boundary + "--\r\n").encode())
        data = b"".join(body)
        req = urllib.request.Request("https://api.telegram.org/bot%s/sendDocument" % tok, data=data,
                                     headers={"Content-Type": "multipart/form-data; boundary=" + boundary})
        try:
            with urllib.request.urlopen(req, timeout=1800) as r:
                j = json.load(r)
        except urllib.error.HTTPError as e:
            try:
                j = json.loads(e.read().decode() or "{}")
            except Exception:
                j = {"ok": False}
        if j.get("ok"):
            return j["result"]["document"]["file_id"]
        ra = int((j.get("parameters") or {}).get("retry_after") or 5)
        print("   sendDocument: %s (waiting %ds)" % (str(j.get("description"))[:80], ra))
        time.sleep(min(ra, 120))
    raise RuntimeError("sendDocument kept failing")


def fs_token():
    import jwt
    k = json.loads(os.environ["FIREBASE_SA"])
    now = int(time.time())
    a = jwt.encode({"iss": k["client_email"], "scope": "https://www.googleapis.com/auth/datastore",
                    "aud": "https://oauth2.googleapis.com/token", "iat": now, "exp": now + 3000},
                   k["private_key"], algorithm="RS256")
    d = urllib.parse.urlencode({"grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer", "assertion": a}).encode()
    t = json.load(urllib.request.urlopen(urllib.request.Request("https://oauth2.googleapis.com/token", d)))["access_token"]
    return t, k["project_id"]


def main():
    t, proj = fs_token()
    base = "https://firestore.googleapis.com/v1/projects/%s/databases/(default)/documents" % proj
    doc = json.load(urllib.request.urlopen(urllib.request.Request(base + "/vmirrors/" + ID,
                                                                 headers={"Authorization": "Bearer " + t})))
    fields = doc.get("fields", {})
    out = {}
    for fname, v in fields.items():
        urls = [x.get("stringValue", "") for x in v.get("arrayValue", {}).get("values", [])]
        src = [u for u in urls if u.startswith("tg://" + SRC + "/")]
        dst = [u for u in urls if u.startswith("tg://" + DST + "/")]
        if not src or dst:
            continue
        ref = src[0]
        tail = ref.rsplit("/", 1)[-1]
        print("== %s: %s" % (fname, ref[:60]))
        man = json.load(urllib.request.urlopen(urllib.request.Request(file_url(TOKS[0], tail[2:])), timeout=60))
        parts = []
        newparts = []
        for i, p in enumerate(man["parts"], 1):
            b = int(p.get("bot") or 0)
            tok = TOKS[b] if 0 <= b < len(TOKS) else TOKS[0]
            tmp = "/tmp/copy_%s_%d" % (ID, i)
            h, n = download(tok, p["file_id"], tmp)
            if p.get("sha256") and h != p["sha256"]:
                raise RuntimeError("%s part %d sha mismatch at the source" % (fname, i))
            if int(p["size"]) != n:
                raise RuntimeError("%s part %d size %d != %s" % (fname, i, n, p["size"]))
            bi = (i - 1) % len(TOKS)
            nfid = send_doc(TOKS[bi], tmp, "%s.p%03d" % (man.get("name") or fname, i - 1))
            os.remove(tmp)
            parts.append({"i": i, "bot": bi, "file_id": nfid, "size": n, "sha256": h})
            print("   part %d/%d -> bot %d ok (%d bytes)" % (i, len(man["parts"]), bi, n))
        mf = {"v": 2, "name": man.get("name"), "size": man.get("size"), "part": PART,
              "sha256": man.get("sha256"), "bots": len(TOKS), "parts": parts, "at": int(time.time() * 1000)}
        mp = "/tmp/copy_%s_manifest.json" % ID
        open(mp, "w").write(json.dumps(mf))
        mfid = send_doc(TOKS[0], mp, (man.get("name") or fname) + ".tgmanifest.json")
        os.remove(mp)
        newref = "tg://%s/m:%s" % (DST, mfid)
        # read the new copy back and hash the whole file
        hh = hashlib.sha256()
        for p in parts:
            b = int(p["bot"])
            tmp = "/tmp/vfy_%s_%d" % (ID, p["i"])
            download(TOKS[b], p["file_id"], tmp)
            with open(tmp, "rb") as f:
                while True:
                    chunk = f.read(1 << 20)
                    if not chunk:
                        break
                    hh.update(chunk)
            os.remove(tmp)
        if hh.hexdigest() != man.get("sha256"):
            raise RuntimeError("%s: read-back sha %s != %s" % (fname, hh.hexdigest(), man.get("sha256")))
        print("   read-back verified, ref %s" % newref[:50])
        out[fname] = urls + [newref]
    if not out:
        print("nothing to copy")
        return
    print(json.dumps(out, indent=1))
    if DRY:
        print("DRY_RUN: vmirrors not written")
        return
    body = {"fields": {k: {"arrayValue": {"values": [{"stringValue": u} for u in us]}} for k, us in out.items()}}
    mask = "&".join("updateMask.fieldPaths=" + urllib.parse.quote(k) for k in out)
    req = urllib.request.Request(base + "/vmirrors/" + ID + "?" + mask, json.dumps(body).encode(),
                                 {"Authorization": "Bearer " + t, "Content-Type": "application/json"}, method="PATCH")
    urllib.request.urlopen(req)
    print("vmirrors/%s updated with %d stream refs" % (ID, len(out)))


main()
