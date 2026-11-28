#!/usr/bin/env bash
# publish_ext.sh - move one encrypted filmko video from GitHub to external storage,
# verify copies, register it in Firestore, then delete it from GitHub.
# Never deletes anything from GitHub unless MIN_COPIES external copies are verified
# by re-downloading every file and comparing SHA-256. Plaintext never leaves the runner.
set -euo pipefail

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

rm -rf work && mkdir work && cd work
gh release download "$TAG" -R "$REPO" -p "$ID-*.flk" -p "$ID.key" -p "$ID.mirrors.json" --clobber
shopt -s nullglob
flks=( "$ID"-*.flk )
[ "${#flks[@]}" -gt 0 ] || { echo "no encrypted files in $TAG"; exit 1; }
[ -f "$ID.key" ] || { echo "missing wrapped key $ID.key"; exit 1; }

# Safety: refuse if any plaintext video is still on the release.
if gh release view "$TAG" -R "$REPO" --json assets -q '.assets[].name' | grep -Eq "^${ID}(-[0-9]+)?\.(mp4|mkv|avi|mov|webm)$"; then
  echo "ABORT: plaintext video still present on $TAG - encryption stage not complete"; exit 1
fi

echo "files: ${flks[*]}"
declare -A sha
for f in "${flks[@]}"; do sha["$f"]="$(sha256sum "$f" | cut -d' ' -f1)"; done

# ---- provider adapters: upload one file, print its public URL on stdout ----
# EXT_TARGETS lines: provider|name|credential|base
#   gitlab    | <PAT>        | https://gitlab.com/api/v4/projects/<pid>/packages/generic
#   pixeldrain| <api key>    | https://pixeldrain.com/api
#   hf        | <write token>| <owner>/<dataset-repo>   (public dataset, encrypted blobs only)
upload_one() { # provider cred base file
  local prov="$1" cred="$2" base="$3" f="$4" resp fid
  case "$prov" in
    gitlab)
      curl -sf -X PUT -H "PRIVATE-TOKEN: $cred" -H 'Content-Type: application/octet-stream' \
        --data-binary "@$f" "$base/filmko/$ID/$f" >/dev/null || return 1
      printf '%s\n' "$base/filmko/$ID/$f" ;;
    pixeldrain)
      resp="$(curl -sf -u ":$cred" -F "file=@$f" "$base/file")" || return 1
      fid="$(printf '%s' "$resp" | jq -r .id)"; [ -n "$fid" ] && [ "$fid" != null ] || return 1
      printf '%s\n' "$base/file/$fid" ;;
    hf)
      python3 - "$cred" "$base" "$f" <<'PY' || return 1
import sys
from huggingface_hub import HfApi
tok, repo, path = sys.argv[1], sys.argv[2], sys.argv[3]
HfApi(token=tok).upload_file(path_or_fileobj=path, path_in_repo=path.split("/")[-1],
                             repo_id=repo, repo_type="dataset")
PY
      printf '%s\n' "https://huggingface.co/datasets/$base/resolve/main/$(basename "$f")" ;;
    *) echo "unknown provider $prov" >&2; return 1 ;;
  esac
}

# ---- upload + verify per target ----
verified_targets=()
declare -A target_urls   # target -> space separated urls
while IFS='|' read -r tprov tname tcred tbase; do
  [ -n "${tprov:-}" ] && [ -n "${tcred:-}" ] && [ -n "${tbase:-}" ] || continue
  echo "== target $tname ($tprov) =="
  ok=1; urls=()
  for f in "${flks[@]}"; do
    if ! url="$(upload_one "$tprov" "$tcred" "$tbase" "$f")"; then
      echo "  upload failed: $f"; ok=0; break
    fi
    urls+=("$url")
  done
  if [ "$ok" = 1 ]; then
    for i in "${!flks[@]}"; do
      got="$(curl -sfL --max-time 900 "${urls[$i]}" | sha256sum | cut -d' ' -f1)" || { echo "  GET failed: ${urls[$i]}"; ok=0; break; }
      if [ "$got" != "${sha[${flks[$i]}]}" ]; then echo "  HASH MISMATCH: ${urls[$i]}"; ok=0; break; fi
    done
  fi
  if [ "$ok" = 1 ]; then
    verified_targets+=("$tname"); target_urls["$tname"]="${urls[*]}"
    echo "  VERIFIED (${#flks[@]} files, hashes match)"
  else
    echo "  target $tname NOT verified - not counted, files left in place for forensics"
  fi
done <<< "${EXT_TARGETS:-}"

echo "verified targets: ${#verified_targets[@]} (${verified_targets[*]:-none})"
if [ "${#verified_targets[@]}" -lt "$MIN_COPIES" ]; then
  echo "ABORT: need $MIN_COPIES verified copies, have ${#verified_targets[@]}. GitHub release untouched."
  exit 1
fi

# ---- build per-quality link maps (primary = first verified target, mirrors = rest) ----
primary="${verified_targets[0]}"
read -ra purls <<< "${target_urls[$primary]}"
# titles doc keeps the GitHub-shaped /releases/download/ links as the app's identity keys
# (dead after cleanup; real copies live in vmirrors/{id}).
declare -A play
for i in "${!flks[@]}"; do
  n="$(basename "${flks[$i]}" .flk)"; q="${n##*-}"
  play["$q"]="https://github.com/$REPO/releases/download/$TAG/${flks[$i]}"
done
# merge mirror urls into mirrors json (urls[i] always pairs with flks[i] - never derive the key from the URL)
cp "$ID.mirrors.json" mirrors_merged.json 2>/dev/null || echo '{}' > mirrors_merged.json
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
[ -n "$TOKEN" ] && [ "$TOKEN" != "null" ] || { echo "ABORT: firebase auth failed - GitHub release untouched"; exit 1; }

FS="https://firestore.googleapis.com/v1/projects/$PROJECT/databases/(default)/documents"
fspatch() { # path jsonfields
  curl -sf -X PATCH "$FS/$1" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d "$2" >/dev/null
}

# titles doc: the title id is the video id's title; pilot writes to the title doc named by TITLE_ID (defaults to ID)
TITLE_ID="${TITLE_ID:-$ID}"
mask="updateMask.fieldPaths=published&updateMask.fieldPaths=quality&updateMask.fieldPaths=main"
set -- 
jqargs=(--arg ql "$(qlabel "$maxq")" --arg main "${play[$maxq]}")
jqprog='{published:{booleanValue:true}, quality:{stringValue:$ql}, main:{stringValue:$main}}'
if [ -n "${NAME:-}" ]; then
  jqargs+=(--arg nm "$NAME")
  jqprog="$jqprog + {\"name\":{stringValue:\$nm}}"
  mask="$mask&updateMask.fieldPaths=name"
fi
for q in $(printf '%s\n' "${!play[@]}" | sort -n); do
  fk="$(fkey "$q")"
  jqargs+=(--arg "u$fk" "${play[$q]}")
  jqprog="$jqprog + {\"play$fk\":{stringValue:\$u$fk}, \"dl$fk\":{stringValue:\$u$fk}}"
  mask="$mask&updateMask.fieldPaths=play$fk&updateMask.fieldPaths=dl$fk"
done
fields="$(jq -n "${jqargs[@]}" "$jqprog")"
fspatch "titles/$TITLE_ID?$mask" "{\"fields\":$fields}"

# vkeys doc: wrapped key blob, exactly what the app reads today
kraw="$(cat "$ID.key")"
fspatch "vkeys/$ID?updateMask.fieldPaths=k&updateMask.fieldPaths=at" \
  "{\"fields\":{\"k\":{\"stringValue\":\"$kraw\"},\"at\":{\"timestampValue\":\"$(date -u +%FT%TZ)\"}}}"

# vmirrors doc: one field per quality file with the verified external URLs
mfields="$(jq -c '{fields: (to_entries | map({key, value: {arrayValue: {values: (.value | map({stringValue: .}))}}}) | from_entries)}' mirrors_merged.json)"
fspatch "vmirrors/$ID" "$mfields"

echo "Firestore updated: titles/$TITLE_ID vkeys/$ID vmirrors/$ID"

# ---- delete from GitHub ONLY now (primary + every mirror repo) ----
for f in "${flks[@]}" "$ID.key" "$ID.mirrors.json"; do
  gh release delete-asset "$TAG" "$f" -R "$REPO" -y || true
done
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
gh release download moved -R "$REPO" -p moved.txt -O moved.txt --clobber >/dev/null 2>&1 || touch moved.txt
grep -qx "$ID" moved.txt 2>/dev/null || echo "$ID" >> moved.txt
gh release upload moved moved.txt -R "$REPO" --clobber
echo "done: $ID moved off GitHub to ${verified_targets[*]}"
