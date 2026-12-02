#!/usr/bin/env python3
"""Register an already-uploaded telegram copy: vkeys/<ID> and vmirrors/<ID>, no re-upload.

The publish run uploaded and read-back-verified the six quality files, then aborted before the two
Firestore writes because secrets/enc is sealed. This does exactly those two writes from the refs the
run produced, and nothing else.

Env: ID, REFS (JSON: {"<field>": "tg://<chat>/m:<fid>", ...}), FIREBASE_SA, SEAL_KEY,
     GH_TOKEN + REPO (to fetch <ID>.key from the release), DRY_RUN=1 to skip the writes.
"""
import base64, json, os, sys, time, urllib.error, urllib.parse, urllib.request

ID = os.environ["ID"]
REFS = json.loads(os.environ["REFS"])
DRY = os.environ.get("DRY_RUN") == "1"
SA = json.loads(os.environ["FIREBASE_SA"])
PROJ = SA["project_id"]
BASE = "https://firestore.googleapis.com/v1/projects/%s/databases/(default)/documents" % PROJ


def sa_token():
    import jwt
    now = int(time.time())
    a = jwt.encode({"iss": SA["client_email"], "scope": "https://www.googleapis.com/auth/datastore",
                    "aud": "https://oauth2.googleapis.com/token", "iat": now, "exp": now + 3000},
                   SA["private_key"], algorithm="RS256")
    d = urllib.parse.urlencode({"grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer", "assertion": a}).encode()
    return json.load(urllib.request.urlopen(urllib.request.Request("https://oauth2.googleapis.com/token", d)))["access_token"]


def get(t, path):
    try:
        return json.load(urllib.request.urlopen(urllib.request.Request(BASE + "/" + path,
                                                                      headers={"Authorization": "Bearer " + t})))
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return None
        raise


def patch(t, path, fields, mask):
    body = {"fields": fields}
    q = "&".join("updateMask.fieldPaths=" + urllib.parse.quote(m) for m in mask)
    req = urllib.request.Request(BASE + "/" + path + "?" + q, json.dumps(body).encode(),
                                 {"Authorization": "Bearer " + t, "Content-Type": "application/json"}, method="PATCH")
    urllib.request.urlopen(req)


def secret_map(t, path):
    """Sealed (_c, AES-256-GCM under SEAL_KEY, AAD = doc id) or legacy plain fields."""
    doc = get(t, path)
    if not doc:
        raise RuntimeError("no doc " + path)
    plain = {}
    for k, v in (doc.get("fields") or {}).items():
        if k == "_c":
            continue
        plain[k] = v.get("stringValue") or v.get("integerValue") or v.get("booleanValue")
    sealed = (doc.get("fields") or {}).get("_c", {}).get("stringValue")
    key_b64 = os.environ.get("SEAL_KEY") or ""
    if sealed and key_b64:
        from cryptography.hazmat.primitives.ciphers.aead import AESGCM
        blob = sealed
        if blob.startswith("1.1."):
            blob = blob[4:]
        raw = base64.urlsafe_b64decode(blob + "=" * (-len(blob) % 4))
        iv, ct_tag = raw[:12], raw[12:]
        ct, tag = ct_tag[:-16], ct_tag[-16:]
        out = AESGCM(base64.b64decode(key_b64)).decrypt(iv, ct + tag, path.encode())
        plain.update(json.loads(out.decode()))
    return plain


def release_asset(name):
    tok = os.environ["GH_TOKEN"]
    repo = os.environ["REPO"]
    url = "https://api.github.com/repos/%s/releases/tags/v-%s" % (repo, ID)
    rel = json.load(urllib.request.urlopen(urllib.request.Request(url, headers={
        "Authorization": "Bearer " + tok, "Accept": "application/vnd.github+json"})))
    for a in rel.get("assets", []):
        if a["name"] == name:
            r = urllib.request.Request(a["url"], headers={"Authorization": "Bearer " + tok,
                                                          "Accept": "application/octet-stream"})
            return urllib.request.urlopen(r).read()
    raise RuntimeError("asset %s not on the release" % name)


def unwrap_key():
    from cryptography.hazmat.primitives import serialization
    from cryptography.hazmat.primitives.asymmetric import padding
    from cryptography.hazmat.primitives import hashes
    t = sa_token()
    sm = secret_map(t, "secrets/enc")
    der = base64.b64decode(sm["key"])
    priv = serialization.load_der_private_key(der, password=None)
    wrapped = base64.b64decode(release_asset(ID + ".key"))
    raw = priv.decrypt(wrapped, padding.OAEP(mgf=padding.MGF1(algorithm=hashes.SHA256()),
                                             algorithm=hashes.SHA256(), label=None))
    if len(raw) != 32:
        raise RuntimeError("unwrapped key is %d bytes, not 32" % len(raw))
    return raw


def main():
    t = sa_token()
    existing = get(t, "vkeys/" + ID)
    k_ok = False
    if existing:
        k = (existing.get("fields", {}).get("k", {}) or {}).get("stringValue")
        if k:
            try:
                k_ok = len(base64.b64decode(k)) == 32
            except Exception:
                k_ok = False
    if k_ok:
        print("vkeys/%s: existing k valid (32 bytes) - kept" % ID)
    else:
        raw = unwrap_key()
        kb = base64.b64encode(raw).decode()
        if DRY:
            print("DRY: would write vkeys/%s (%d bytes of key material, not printed)" % (ID, len(raw)))
        else:
            patch(t, "vkeys/" + ID, {"k": {"stringValue": kb},
                                     "at": {"timestampValue": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())}}, ["k", "at"])
            got = get(t, "vkeys/" + ID)["fields"]["k"]["stringValue"]
            assert len(base64.b64decode(got)) == 32
            print("vkeys/%s written, k decodes to 32 bytes" % ID)
        del raw, kb
    fields = {f: {"arrayValue": {"values": [{"stringValue": u}]}} for f, u in REFS.items()}
    if DRY:
        print("DRY: would write vmirrors/%s with %d fields" % (ID, len(fields)))
        return
    patch(t, "vmirrors/" + ID, fields, list(fields))
    back = get(t, "vmirrors/" + ID)["fields"]
    print("vmirrors/%s written: %d fields" % (ID, len(back)))
    for f in sorted(back):
        vals = [x.get("stringValue", "") for x in back[f]["arrayValue"]["values"]]
        print("  %-22s %s" % (f, vals))


main()
