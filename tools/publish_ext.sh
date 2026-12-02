#!/usr/bin/env bash
# publish_ext.sh - move one encrypted filmko video from GitHub to external storage,
# verify copies, register it in Firestore, then delete it from GitHub.
# Never deletes anything from GitHub unless MIN_COPIES external copies are verified
# by re-downloading every file and comparing SHA-256. Plaintext never leaves the runner.
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"

ID="${ID:?video id required}"          # e.g. mwznov84f5z
REPO="${REPO:?owner/repo required}"    # filmko-videos repo
TAG="v-$ID"
MIN_COPIES="${MIN_COPIES:-2}"
# EXT_TARGETS: one per line: provider|name|credential|base (gitlab|pixeldrain|hf)
# FIREBASE_SA: service account JSON (main project). FIREBASE_PROJECT overrides project id.
# DRY_RUN=1: do everything except Firestore writes and GitHub deletion.

printf '%s' "$ID" | grep -Eq '^[a-z0-9]+$' || { echo "bad id"; exit 1; }
command -v gh >/dev/null && command -v jq >/dev/null \
  && command -v openssl >/dev/null && command -v python3 >/dev/null || { echo "missing tools"; exit 1; }

. "$SCRIPT_DIR/pjstatus.sh" 2>/dev/null || true
pjstatus publish_ext running

rm -rf work && mkdir work && cd work
gh release download "$TAG" -R "$REPO" -p "$ID-*.flk" -p "$ID.key" -p "$ID.mirrors.json" --clobber
shopt -s nullglob
flks=( "$ID"-*.flk )
[ "${#flks[@]}" -gt 0 ] || { pjstatus publish_ext failed upload_failed "مفيش ملفات مشفّرة جاهزة للنقل"; echo "no encrypted files in $TAG"; exit 1; }
[ -f "$ID.key" ] || { echo "missing wrapped key $ID.key"; exit 1; }

# Safety: refuse if any plaintext video is still on the release.
if gh release view "$TAG" -R "$REPO" --json assets -q '.assets[].name' | grep -Eq "^${ID}(-[0-9]+)?\.(mp4|mkv|avi|mov|webm)$"; then
  echo "ABORT: plaintext video still present on $TAG - encryption stage not complete"; exit 1
fi

echo "files: ${flks[*]}"
declare -A sha
for f in "${flks[@]}"; do sha["$f"]="$(sha256sum "$f" | cut -d' ' -f1)"; done

. "$SCRIPT_DIR/ext_lib.sh"

# ---- upload + verify per target ----
verified_targets=()
declare -A target_urls   # target -> space separated urls
# targets run in parallel (different hosts); inside a target files upload in parallel, except hf (one commit at a time)
mkdir -p res
run_target() { # provider name cred base -> writes res/<name>.ok + res/<name>.urls
  local tprov="$1" tname="$2" tcred="$3" tbase="$4" ok=1 i f got
  echo "== target $tname ($tprov) =="
  mkdir -p "res/$tname.u"
  if [ "$tprov" = hf ]; then
    for i in "${!flks[@]}"; do
      upload_one "$tprov" "$tcred" "$tbase" "${flks[$i]}" > "res/$tname.u/$i" || { echo "  upload failed: ${flks[$i]}"; ok=0; break; }
    done
  else
    local pids=()
    for i in "${!flks[@]}"; do
      ( upload_one "$tprov" "$tcred" "$tbase" "${flks[$i]}" > "res/$tname.u/$i" ) &
      pids+=($!)
    done
    for pid in "${pids[@]}"; do wait "$pid" || ok=0; done
    [ "$ok" = 1 ] || echo "  upload failed on $tname"
  fi
  if [ "$ok" = 1 ]; then
    local vp=()
    for i in "${!flks[@]}"; do
      ( u="$(cat "res/$tname.u/$i")"
        g="$(ext_fetch "$tprov" "$tcred" "$u" | sha256sum | cut -d' ' -f1)" || { echo "  GET failed: $u"; exit 1; }
        [ "$g" = "${sha[${flks[$i]}]}" ] || { echo "  HASH MISMATCH: $u"; exit 1; } ) &
      vp+=($!)
    done
    for pid in "${vp[@]}"; do wait "$pid" || ok=0; done
  fi
  if [ "$ok" = 1 ]; then
    for i in "${!flks[@]}"; do cat "res/$tname.u/$i"; done | tr '\n' ' ' > "res/$tname.urls"
    : > "res/$tname.ok"; echo "  VERIFIED $tname (${#flks[@]} files, hashes match)"
  else echo "  target $tname NOT verified - not counted, files left in place for forensics"; fi
}
tnames=(); tpids=()
while IFS='|' read -r tprov tname tcred tbase; do
  [ -n "${tprov:-}" ] && [ -n "${tcred:-}" ] && [ -n "${tbase:-}" ] || continue
  if provider_disabled "$tname"; then echo "== target $tname: disabled from the admin app, skipped =="; continue; fi
  run_target "$tprov" "$tname" "$tcred" "$tbase" &
  tpids+=($!); tnames+=("$tname")
done <<< "${EXT_TARGETS:-}"
for pid in "${tpids[@]}"; do wait "$pid" || true; done
for tname in "${tnames[@]}"; do
  if [ -f "res/$tname.ok" ]; then verified_targets+=("$tname"); target_urls["$tname"]="$(cat "res/$tname.urls")"; fi
done

echo "verified targets: ${#verified_targets[@]} (${verified_targets[*]:-none})"
if [ "${#verified_targets[@]}" -lt "$MIN_COPIES" ]; then
  pjstatus publish_ext failed verify_failed "النسخ الخارجية مش مكتملة أو فشلت في التحقق"
  echo "ABORT: need $MIN_COPIES verified copies, have ${#verified_targets[@]}. GitHub release untouched."
  exit 1
fi

# ---- build per-quality link maps (primary = first verified target, mirrors = rest) ----
primary="${verified_targets[0]}"
read -ra purls <<< "${target_urls[$primary]}"
# titles/episode docs keep NEUTRAL identity links: flk://<id>/<file>.flk
# (never a live URL; real copies live in vmirrors/{id}). The app maps both this
# form and the older GitHub /releases/download/ shape to the same identity.
declare -A play
for i in "${!flks[@]}"; do
  n="$(basename "${flks[$i]}" .flk)"; q="${n##*-}"
  play["$q"]="flk://$ID/${flks[$i]}"
done
# merge mirror urls into mirrors json (urls[i] always pairs with flks[i] - never derive the key from the URL)
# start empty: the GitHub mirror-repo urls in $ID.mirrors.json are deleted at cleanup below, so they must not be registered (they showed up as dead copies)
echo '{}' > mirrors_merged.json
for t in "${verified_targets[@]}"; do
  read -ra uu <<< "${target_urls[$t]}"
  for i in "${!flks[@]}"; do
    n="$(basename "${flks[$i]}" .flk)"; key="${n/-/_}"
    jq --arg k "$key" --arg v "${uu[$i]}" '.[$k] = ((.[$k] // []) + [$v] | unique)' mirrors_merged.json > m.json && mv m.json mirrors_merged.json
  done
done

qs="$(printf '%s\n' "${!play[@]}" | sort -n | tr '\n' ' ')"
maxq="$(printf '%s\n' "${!play[@]}" | sort -n | tail -1)"
echo "qualities: $qs (max $maxq)"

# Firestore field names: file suffix 2160 becomes play4k/dl4k, like the existing docs
fkey() { case "$1" in 2160) echo 4k ;; *) echo "$1" ;; esac; }
qlabel() { case "$1" in 480) echo "480p SD" ;; 720) echo "720p HD" ;; 1080) echo "1080p Full HD" ;; 1440) echo "1440p QHD" ;; 2160) echo "4K" ;; *) echo "$1p" ;; esac; }

if [ "${DRY_RUN:-0}" = "1" ]; then
  echo "DRY_RUN: skipping Firestore writes and GitHub deletion."
  jq . mirrors_merged.json
  exit 0
fi

# ---- Firestore auth (service account JWT -> access token) ----
SA="${FIREBASE_SA:?service account json required}"
sa_email="$(printf '%s' "$SA" | jq -r .client_email)"
sa_key="$(printf '%s' "$SA" | jq -r .private_key)"
PROJECT="${FIREBASE_PROJECT:-$(printf '%s' "$SA" | jq -r .project_id)}"
now="$(date +%s)"
b64() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }
hdr="$(printf '{"alg":"RS256","typ":"JWT"}' | b64)"
pay="$(printf '{"iss":"%s","scope":"https://www.googleapis.com/auth/datastore","aud":"https://oauth2.googleapis.com/token","iat":%s,"exp":%s}' "$sa_email" "$now" "$((now+3600))" | b64)"
printf '%s' "$sa_key" > /tmp/sa_key.pem
sig="$(printf '%s.%s' "$hdr" "$pay" | openssl dgst -sha256 -sign /tmp/sa_key.pem | b64)"
shred -u /tmp/sa_key.pem 2>/dev/null || rm -f /tmp/sa_key.pem
TOKEN="$(curl -sf -X POST https://oauth2.googleapis.com/token \
  -d "grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&assertion=$hdr.$pay.$sig" | jq -r .access_token)"
[ -n "$TOKEN" ] && [ "$TOKEN" != "null" ] || { pjstatus publish_ext failed unknown "مشكلة في الاتصال بقاعدة البيانات"; echo "ABORT: firebase auth failed - GitHub release untouched"; exit 1; }

FS="https://firestore.googleapis.com/v1/projects/$PROJECT/databases/(default)/documents"
fspatch() { # path jsonfields
  curl -sf -X PATCH "$FS/$1" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d "$2" >/dev/null
}

# sealed secrets: secrets/<name> keeps its payload in _c (AES-256-GCM under SEAL_KEY,
# "1.1." + b64url(iv12+ct+tag16), AAD = the full doc path). secrets_key prints the
# payload's key field (or priv) and nothing else.
secrets_key() { # docPath -> the secret value on stdout, diagnostics on stderr
  node -e '
const crypto = require("crypto");
const docPath = process.argv[1];
let buf = "";
process.stdin.on("data", (d) => (buf += d)).on("end", () => {
  let doc = {};
  try { doc = JSON.parse(buf || "{}"); } catch (e) { console.error("secrets " + docPath + ": unreadable doc"); process.exit(2); }
  const sealed = (doc.fields && doc.fields._c && doc.fields._c.stringValue) || "";
  const SEAL = process.env.SEAL_KEY || "";
  if (!sealed.startsWith("1.1.")) { console.error("secrets " + docPath + ": no sealed payload in _c"); process.exit(2); }
  if (!SEAL) { console.error("secrets " + docPath + ": SEAL_KEY is not set"); process.exit(3); }
  const raw = Buffer.from(sealed.slice(4).replace(/-/g, "+").replace(/_/g, "/"), "base64");
  const iv = raw.subarray(0, 12), tag = raw.subarray(raw.length - 16), ct = raw.subarray(12, raw.length - 16);
  let pt = null;
  for (const aad of [docPath, docPath.split("/").pop()]) {
    try {
      const d = crypto.createDecipheriv("aes-256-gcm", Buffer.from(SEAL, "base64"), iv);
      d.setAAD(Buffer.from(aad, "utf8")); d.setAuthTag(tag);
      pt = JSON.parse(Buffer.concat([d.update(ct), d.final()]).toString("utf8"));
      break;
    } catch (e) { pt = null; }
  }
  if (!pt) { console.error("secrets " + docPath + ": cannot unseal with this SEAL_KEY"); process.exit(4); }
  const v = pt.key || pt.priv || "";
  if (!v) { console.error("secrets " + docPath + ": unsealed but has no key/priv field (has: " + Object.keys(pt).join(",") + ")"); process.exit(5); }
  process.stdout.write(v);
});' "$1"
}

# target doc: titles/$TITLE_ID for movies, or a full DOC_PATH for series episodes
# (e.g. titles/<titleId>/episodes/s01e003 - then only quality + play/dl links are written)
# queue mode: DOC_PATH comes from the pjstatus doc written by fetch
if [ -z "${DOC_PATH:-}" ]; then
  DOC_PATH="$(curl -sf -H "Authorization: Bearer $TOKEN" "$FS/pjstatus/$ID" | jq -r '.fields.docPath.stringValue // empty' 2>/dev/null || true)"
fi
if [ -n "${DOC_PATH:-}" ]; then
  printf '%s' "$DOC_PATH" | grep -Eq '^titles/[a-zA-Z0-9]+/episodes/[a-zA-Z0-9]+$'     || { echo "ABORT: bad doc_path '$DOC_PATH' - GitHub release untouched"; exit 1; }
  TARGET_DOC="$DOC_PATH"
  mask="updateMask.fieldPaths=quality"
  jqargs=(--arg ql "$(qlabel "$maxq")")
  jqprog='{quality:{stringValue:$ql}}'
else
  TITLE_ID="${TITLE_ID:-$ID}"
  TARGET_DOC="titles/$TITLE_ID"
  mask="updateMask.fieldPaths=published&updateMask.fieldPaths=quality&updateMask.fieldPaths=main"
  set --
  jqargs=(--arg ql "$(qlabel "$maxq")" --arg main "${play[$maxq]}")
  jqprog='{published:{booleanValue:true}, quality:{stringValue:$ql}, main:{stringValue:$main}}'
  if [ -n "${NAME:-}" ]; then
    jqargs+=(--arg nm "$NAME")
    jqprog="$jqprog + {\"name\":{stringValue:\$nm}}"
    mask="$mask&updateMask.fieldPaths=name"
  fi
fi
for q in $(printf '%s\n' "${!play[@]}" | sort -n); do
  fk="$(fkey "$q")"
  jqargs+=(--arg "u$fk" "${play[$q]}")
  jqprog="$jqprog + {\"play$fk\":{stringValue:\$u$fk}, \"dl$fk\":{stringValue:\$u$fk}}"
  mask="$mask&updateMask.fieldPaths=play$fk&updateMask.fieldPaths=dl$fk"
done
fields="$(jq -n "${jqargs[@]}" "$jqprog")"
fspatch "$TARGET_DOC?$mask" "{\"fields\":$fields}"
# read the doc back so the run log carries the links exactly as the app will see them
curl -sf -H "Authorization: Bearer $TOKEN" "$FS/$TARGET_DOC" \
  | jq -c '.fields | with_entries(select(.key|test("^(published|quality|main|name|play|dl)"))) | map_values(.stringValue // .booleanValue)' \
  | sed 's/^/doc readback: /' || echo "doc readback: FAILED"

# rd (full release date yyyy-MM-dd from TMDb) on movie title docs: only when its
# year matches the doc's existing year field; absent/mismatch -> leave it out.
if [ -z "${DOC_PATH:-}" ] && [ -n "${TMDB_KEY:-}" ] && [ -n "${NAME:-}" ]; then
  rd="$(curl -sf --get "https://api.themoviedb.org/3/search/movie" \
        --data-urlencode "api_key=$TMDB_KEY" --data-urlencode "query=$NAME" \
        | jq -r '.results[0].release_date // empty' | cut -c1-10 || true)"
  if printf '%s' "$rd" | grep -Eq '^[0-9]{4}-[0-9]{2}-[0-9]{2}$'; then
    docyear="$(curl -sf -H "Authorization: Bearer $TOKEN" "$FS/$TARGET_DOC" | jq -r '.fields.year.stringValue // .fields.year.integerValue // empty' || true)"
    if [ -n "$docyear" ] && [ "${rd:0:4}" = "$docyear" ]; then
      fspatch "$TARGET_DOC?updateMask.fieldPaths=rd" "{\"fields\":{\"rd\":{\"stringValue\":\"$rd\"}}}" \
        && echo "rd set: $rd" || echo "rd write skipped (patch failed)"
    else
      echo "rd skipped: tmdb year ${rd:0:4} != doc year '$docyear'"
    fi
  fi
fi

# vkeys doc: the app needs the RAW 32-byte AES key as base64 in k (not the wrapped blob).
# Keep an existing valid k; otherwise unwrap $ID.key with the secrets/enc RSA-3072
# private key (RSA-OAEP SHA-256). Fail loudly if a 32-byte key cannot be produced.
existing_k="$(curl -sf -H "Authorization: Bearer $TOKEN" "$FS/vkeys/$ID" | jq -r '.fields.k.stringValue // empty' || true)"
k_b64=""
if [ -n "$existing_k" ] && [ "$(printf '%s' "$existing_k" | base64 -d 2>/dev/null | wc -c)" = "32" ]; then
  echo "vkeys/$ID: existing k valid (32 bytes) - kept"
else
  enc_key_b64="$(curl -sf -H "Authorization: Bearer $TOKEN" "$FS/secrets/enc" | secrets_key "secrets/enc")" \
    || { echo "ABORT: secrets/enc private key unreadable - GitHub release untouched"; exit 1; }
  printf '%s' "$enc_key_b64" > /tmp/enc_priv.b64
  if base64 -d /tmp/enc_priv.b64 > /tmp/enc_priv.bin 2>/dev/null && ! grep -qa "BEGIN" /tmp/enc_priv.bin; then
    openssl pkey -inform DER -in /tmp/enc_priv.bin -out /tmp/enc_priv.pem 2>/dev/null \
      || { echo "ABORT: secrets/enc key is not a readable RSA private key - GitHub release untouched"; exit 1; }
  else
    cp /tmp/enc_priv.b64 /tmp/enc_priv.pem
  fi
  chmod 600 /tmp/enc_priv.b64 /tmp/enc_priv.bin /tmp/enc_priv.pem 2>/dev/null || true
  # the private key must belong to the committed flk-pub.pem, or the wrapped AES key can never open
  if ! cmp -s <(openssl pkey -pubin -in flk-pub.pem -outform DER 2>/dev/null) \
              <(openssl pkey -in /tmp/enc_priv.pem -pubout -outform DER 2>/dev/null); then
    echo "ABORT: secrets/enc private key does not match the committed flk-pub.pem - the AES key cannot be unwrapped; GitHub release untouched"
    exit 1
  fi
  if ! base64 -d "$ID.key" 2>/dev/null | openssl pkeyutl -decrypt -inkey /tmp/enc_priv.pem \
      -pkeyopt rsa_padding_mode:oaep -pkeyopt rsa_oaep_md:sha256 -out /tmp/raw_key.bin 2>/dev/null; then
    shred -u /tmp/enc_priv.b64 /tmp/enc_priv.bin /tmp/enc_priv.pem 2>/dev/null || rm -f /tmp/enc_priv.b64 /tmp/enc_priv.bin /tmp/enc_priv.pem
    echo "ABORT: could not unwrap $ID.key with RSA-OAEP SHA-256 - GitHub release untouched"; exit 1
  fi
  shred -u /tmp/enc_priv.b64 /tmp/enc_priv.bin /tmp/enc_priv.pem 2>/dev/null || rm -f /tmp/enc_priv.b64 /tmp/enc_priv.bin /tmp/enc_priv.pem
  [ "$(wc -c < /tmp/raw_key.bin)" = "32" ] || { shred -u /tmp/raw_key.bin 2>/dev/null || rm -f /tmp/raw_key.bin; echo "ABORT: unwrapped key is not 32 bytes - GitHub release untouched"; exit 1; }
  k_b64="$(base64 -w0 /tmp/raw_key.bin)"
  shred -u /tmp/raw_key.bin 2>/dev/null || rm -f /tmp/raw_key.bin
  fspatch "vkeys/$ID?updateMask.fieldPaths=k&updateMask.fieldPaths=at" \
    "{\"fields\":{\"k\":{\"stringValue\":\"$k_b64\"},\"at\":{\"timestampValue\":\"$(date -u +%FT%TZ)\"}}}"
  unset k_b64
fi
# post-write check: the stored k must decode to exactly 32 bytes
got_len="$(curl -sf -H "Authorization: Bearer $TOKEN" "$FS/vkeys/$ID" | jq -r '.fields.k.stringValue // empty' | base64 -d 2>/dev/null | wc -c)"
[ "$got_len" = "32" ] || { echo "ABORT: post-write check failed - vkeys/$ID.k does not decode to 32 bytes"; exit 1; }
echo "vkeys/$ID verified: k decodes to 32 bytes"

# vmirrors doc: one field per quality file with the verified external URLs
mfields="$(jq -c '{fields: (to_entries | map({key, value: {arrayValue: {values: (.value | map({stringValue: .}))}}}) | from_entries)}' mirrors_merged.json)"
fspatch "vmirrors/$ID" "$mfields"

echo "Firestore updated: $TARGET_DOC vkeys/$ID vmirrors/$ID"

# ---- delete from GitHub ONLY now (primary + every mirror repo) ----
for f in "${flks[@]}" "$ID.key" "$ID.mirrors.json"; do
  gh release delete-asset "$TAG" "$f" -R "$REPO" -y >/dev/null 2>&1 &
done
wait || true
gh release delete "$TAG" -R "$REPO" -y --cleanup-tag || true
if [ -n "${MIRROR_REPOS:-}" ]; then
  while IFS='=' read -r mr mt; do
    [ -n "$mr" ] && [ -n "$mt" ] || continue
    GH_TOKEN="$mt" gh release delete "$TAG" -R "$mr" -y --cleanup-tag >/dev/null 2>&1 || true
    echo "mirror $mr cleaned"
  done <<< "$MIRROR_REPOS"
fi
# registry so mirror-sync never resurrects this id into GitHub
gh release view moved -R "$REPO" >/dev/null 2>&1 || gh release create moved -R "$REPO" -t moved -n "ids moved to external storage" --prerelease >/dev/null 2>&1 || true
for i in 1 2 3; do
  gh release download moved -R "$REPO" -p moved.txt -O moved.txt --clobber >/dev/null 2>&1 && break
  sleep 3
done
if [ ! -f moved.txt ]; then
  echo "WARN: moved registry unreadable - $ID NOT recorded; record it manually"
else
  grep -qx "$ID" moved.txt 2>/dev/null || echo "$ID" >> moved.txt
  # union-merge: a concurrent publish for another id must not lose entries
  for i in 1 2 3; do
    gh release upload moved moved.txt -R "$REPO" --clobber
    gh release download moved -R "$REPO" -p moved.txt -O moved_back.txt --clobber >/dev/null 2>&1 || break
    missing=0
    while IFS= read -r line; do
      [ -n "$line" ] && ! grep -qx "$line" moved_back.txt && missing=1
    done < moved.txt
    [ "$missing" = 0 ] && break
    cat moved_back.txt >> moved.txt
    sort -u moved.txt -o moved.txt
    sleep 2
  done
fi
pjstatus done ok
echo "done: $ID moved off GitHub to ${verified_targets[*]}"
