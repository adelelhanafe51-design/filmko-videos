"""Publish an APK to the neutral, non-GitHub-account download URL.

The user-facing download link is https://gitlab.com/filmko-group/app/-/releases/app-latest/downloads/filmko.apk
It must always serve the newest build, so every publish run calls this.

usage: GL_TOKEN=... python3 tools/publish_gitlab.py <apk> <version>
  e.g. GL_TOKEN=... python3 tools/publish_gitlab.py out/app-release.apk 2.8.22
"""
import json, os, sys, urllib.parse, urllib.request

PROJECT = "filmko-group/app"
TAG = "app-latest"
URL = f"https://gitlab.com/{PROJECT}/-/releases/{TAG}/downloads/filmko.apk"


def call(method, path, data=None, raw=None, ctype=None):
    u = "https://gitlab.com/api/v4" + path
    h = {"PRIVATE-TOKEN": os.environ["GL_TOKEN"]}
    body = None
    if raw is not None:
        body = raw
        h["Content-Type"] = ctype or "application/octet-stream"
    elif data is not None:
        body = urllib.parse.urlencode(data, doseq=True).encode()
        h["Content-Type"] = "application/x-www-form-urlencoded"
    r = urllib.request.Request(u, data=body, headers=h, method=method)
    with urllib.request.urlopen(r, timeout=300) as resp:
        b = resp.read()
        return resp.status, (json.loads(b) if b and b[:1] in b"{[" else b)


def main():
    apk, ver = sys.argv[1], sys.argv[2]
    pid = call("GET", "/projects/" + urllib.parse.quote(PROJECT, safe=""))[1]["id"]
    blob = open(apk, "rb").read()
    st, _ = call("PUT", f"/projects/{pid}/packages/generic/filmko/{ver}/filmko.apk", raw=blob)
    print("package upload", st, len(blob), "bytes")
    pkg = f"https://gitlab.com/api/v4/projects/{pid}/packages/generic/filmko/{ver}/filmko.apk"
    link = {"name": "filmko.apk", "url": pkg, "direct_asset_path": "/filmko.apk", "link_type": "package"}
    # update the release if it exists, otherwise create it
    try:
        call("PUT", f"/projects/{pid}/releases/{TAG}", {"name": "Filmko app", "description": f"latest build {ver}", "assets[links][][name]": "filmko.apk", "assets[links][][url]": pkg, "assets[links][][direct_asset_path]": "/filmko.apk", "assets[links][][link_type]": "package"})
        print("release updated ->", TAG)
    except Exception:
        call("POST", f"/projects/{pid}/releases", {"name": "Filmko app", "tag_name": TAG, "description": f"latest build {ver}", "ref": "main", "assets[links][][name]": "filmko.apk", "assets[links][][url]": pkg, "assets[links][][direct_asset_path]": "/filmko.apk", "assets[links][][link_type]": "package"})
        print("release created ->", TAG)
    # prove the public link serves this exact file
    r = urllib.request.Request(URL, headers={"User-Agent": "filmko-publish"})
    with urllib.request.urlopen(r, timeout=300) as resp:
        got = resp.read()
        print("link", resp.status, resp.headers.get("content-type"), len(got), "bytes")
    import hashlib
    a, b = hashlib.sha256(blob).hexdigest(), hashlib.sha256(got).hexdigest()
    print("sha256 apk", a)
    print("sha256 url", b)
    if a != b:
        print("MISMATCH - the link does not serve this build")
        sys.exit(1)
    print("OK", URL)


if __name__ == "__main__":
    main()
