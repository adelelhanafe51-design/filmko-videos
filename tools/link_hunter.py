#!/usr/bin/env python3
"""Filmko التهيئة hunter: given a title name + admin-configured source sites (hub/prep_sites),
maneuvers each site (search patterns, title pages, episode pages) until it lands working video links.
Writes results back to prepjobs/<id>: state=confirm + links[] (sealed by the app flow later).
Never downloads video content itself; it only finds and probes links. Env: FIREBASE_SA. Flags: --dry.
Site doc fields: u (base URL), pat (optional search pattern with {q}), name (optional label).
prepjob fields: name, kind (movie|series), state (searching|confirm|queued|failed), links[], log[], site.
"""
import os, sys, re, json, time, ssl, urllib.request, urllib.parse, html

DRY = "--dry" in sys.argv
UA = "Mozilla/5.0 (Linux; Android 13; SM-G991B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
CTX = ssl.create_default_context()
QRX = re.compile(r"(1080|720|480|360|240)\s*p?", re.I)
VIDRX = re.compile(r"https?://[^\s\"'<>]+?\.(?:mp4|m3u8)(?:\?[^\s\"'<>]*)?", re.I)

def sa_token():
    import jwt
    k = json.loads(os.environ["FIREBASE_SA"]); now = int(time.time())
    a = jwt.encode({"iss": k["client_email"], "scope": "https://www.googleapis.com/auth/datastore",
                    "aud": "https://oauth2.googleapis.com/token", "iat": now, "exp": now + 3000}, k["private_key"], algorithm="RS256")
    d = urllib.parse.urlencode({"grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer", "assertion": a}).encode()
    return json.load(urllib.request.urlopen(urllib.request.Request("https://oauth2.googleapis.com/token", d)))["access_token"], k["project_id"]

def get(url, tries=2, timeout=20):
    """Resourceful fetch: retries, UA header, follows redirects. Returns (final_url, text) or (url, '')."""
    for i in range(tries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": "text/html,application/xhtml+xml,*/*", "Accept-Language": "ar,en;q=0.8"})
            r = urllib.request.urlopen(req, timeout=timeout, context=CTX)
            raw = r.read(3_000_000)
            enc = r.headers.get_content_charset() or "utf-8"
            return r.geturl(), raw.decode(enc, "replace")
        except Exception:
            time.sleep(1 + i)
    return url, ""

def norm(s):
    s = html.unescape(s or "").lower()
    s = re.sub(r"[\u064B-\u0652\u0670]", "", s)  # harakat
    s = s.replace("أ", "ا").replace("إ", "ا").replace("آ", "ا").replace("ة", "ه").replace("ى", "ي")
    return re.sub(r"[^\w\s]", " ", s, flags=re.UNICODE)

def sim(a, b):
    A, B = set(norm(a).split()), set(norm(b).split())
    return len(A & B) / max(1, len(A | B))

def search_urls(site, pat, q):
    base = site.rstrip("/")
    qq = urllib.parse.quote(q)
    pats = [pat] if pat else []
    pats += ["{b}/?s={q}", "{b}/search/{q}", "{b}/?search={q}", "{b}/search?q={q}"]
    return [p.replace("{b}", base).replace("{q}", qq) for p in pats]

def anchors(page_url, text):
    out = []
    for m in re.finditer(r'<a[^>]+href=["\']([^"\']+)["\'][^>]*>(.*?)</a>', text, re.I | re.S):
        href, inner = m.group(1), m.group(2)
        label = re.sub(r"<[^>]+>", " ", inner)
        # poster cards often carry the title only in the img alt, not in text
        label += " " + " ".join(re.findall(r'alt=["\']([^"\']+)["\']', inner))
        href = urllib.parse.urljoin(page_url, href)
        if href.startswith("http"):
            out.append((href, label.strip()))
    return out

def is_match(cand_text, href, name):
    """True when the candidate plausibly is the wanted title: word similarity on the
    visible/alt label, or the normalized name words all present in the label or URL slug."""
    if sim(cand_text, name) >= 0.5:
        return True
    want = set(norm(name).split())
    if not want:
        return False
    slug = urllib.parse.unquote(urllib.parse.urlparse(href).path).replace("-", " ").replace("/", " ")
    have = set(norm(cand_text + " " + slug).split())
    return len(want & have) / len(want) >= 0.7

def hunt_site(site, pat, name, kind, log):
    """Returns list of link dicts: {u, q, s, e}."""
    found = []
    for su in search_urls(site, pat, name):
        final, text = get(su)
        if not text:
            log.append(f"search fail {su}")
            continue
        cands = [(h, l) for h, l in anchors(final, text) if is_match(l, h, name)]
        if not cands:
            log.append(f"no match on {su}")
            continue
        page_url, page_html = get(cands[0][0])
        if not page_html:
            continue
        # direct video urls on the title page
        for v in VIDRX.findall(page_html):
            q = QRX.search(v)
            found.append({"u": v, "q": int(q.group(1)) if q else 0, "s": 0, "e": 0})
        # episode / watch pages (series) or watch pages (movie)
        sub = [(h, l) for h, l in anchors(page_url, page_html)
               if re.search(r"(حلقه|حلقة|episode|ep\b|مشاهده|مشاهدة|watch|تحميل|download)", l, re.I)
               or re.search(r"/(episode|ep|watch|download)[/-]", h, re.I)]
        for h, l in sub[:60]:
            s_no = e_no = 0
            ms = re.search(r"(?:موسم|season)\s*(\d+)", l, re.I); me = re.search(r"(?:حلقه|حلقة|episode|ep)\s*(\d+)", l, re.I)
            if ms: s_no = int(ms.group(1))
            if me: e_no = int(me.group(1))
            _, sub_html = get(h, tries=1)
            for v in VIDRX.findall(sub_html or ""):
                q = QRX.search(v)
                found.append({"u": v, "q": int(q.group(1)) if q else 0, "s": s_no, "e": e_no})
        if found:
            log.append(f"site {site}: {len(found)} links")
            break
    # best quality first, dedupe
    seen, out = set(), []
    for f in sorted(found, key=lambda x: -x["q"]):
        if f["u"] in seen: continue
        seen.add(f["u"]); out.append(f)
    return out

def main():
    tok, pid = sa_token()
    base = f"https://firestore.googleapis.com/v1/projects/{pid}/databases/(default)/documents"
    H = {"Authorization": "Bearer " + tok, "Content-Type": "application/json"}
    # مفيش مواقع متسجلة؟ ما نفشلش الدورة: نسيب المهام "بتدور" لحد ما المدير يضيف مواقع
    try:
        sites_doc = json.load(urllib.request.urlopen(urllib.request.Request(base + "/hub/prep_sites", headers=H)))
    except Exception as e:
        print("prep_sites: not configured yet (%s)" % type(e).__name__)
        sites_doc = {}
    sites = []
    for v in sites_doc.get("fields", {}).get("sites", {}).get("arrayValue", {}).get("values", []):
        f = v.get("mapValue", {}).get("fields", {})
        u = f.get("u", {}).get("stringValue", "")
        if f.get("on", {}).get("booleanValue", True) is False: continue   # المستخدم وقّف الموقع ده
        if u: sites.append((u, f.get("pat", {}).get("stringValue", "")))
    jobs = json.load(urllib.request.urlopen(urllib.request.Request(base + "/prepjobs", headers=H)))
    for doc in jobs.get("documents", []):
        f = doc.get("fields", {})
        if f.get("state", {}).get("stringValue") != "searching": continue
        jid = doc["name"].rsplit("/", 1)[-1]
        name = f.get("name", {}).get("stringValue", "")
        kind = f.get("kind", {}).get("stringValue", "movie")
        log = []
        links = []
        if not sites:
            print(jid, name, "-> no search sites configured; stays searching")
            continue
        links = []
        # مناورة تلقائية: جرّب كل المواقع المفعّلة وادمج النتايج — أعلى جودة تكسب مش أول موقع
        for u, pat in sites:
            links += hunt_site(u, pat, name, kind, log)
        seen_u, merged = set(), []
        for f in sorted(links, key=lambda x: -x["q"]):
            if f["u"] in seen_u: continue
            seen_u.add(f["u"]); merged.append(f)
        links = merged
        state = "found" if links else "failed"
        body = {"fields": {
            "state": {"stringValue": state},
            "links": {"arrayValue": {"values": [{"mapValue": {"fields": {
                "u": {"stringValue": x["u"]}, "q": {"integerValue": x["q"]},
                "s": {"integerValue": x["s"]}, "e": {"integerValue": x["e"]}}}} for x in links[:200]]}},
            "log": {"arrayValue": {"values": [{"stringValue": x[:200]} for x in log[-20:]]}},
            "foundAt": {"integerValue": int(time.time() * 1000)},
        }}
        mask = "updateMask.fieldPaths=state&updateMask.fieldPaths=links&updateMask.fieldPaths=log&updateMask.fieldPaths=foundAt"
        if DRY:
            print(jid, name, kind, state, len(links), log[-3:])
            continue
        req = urllib.request.Request(base + f"/prepjobs/{jid}?{mask}", data=json.dumps(body).encode(), headers=H, method="PATCH")
        urllib.request.urlopen(req)
        print(jid, name, "->", state, len(links))

if __name__ == "__main__":
    main()
