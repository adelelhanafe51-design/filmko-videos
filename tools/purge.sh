#!/usr/bin/env bash
# purge.sh - remove EVERY trace of one video id: Firestore docs, GitHub release+tag
# (main + mirrors), workflow runs, provider copies, registry entry. Id=<id> only.
set -uo pipefail
ID="${ID:?}"; REPO="${REPO:?}"
FS_PROJECT="${FIREBASE_PROJECT:-filmko-main}"
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"

printf '%s' "$ID" | grep -Eq '^[a-z0-9]+$' || { echo "bad id"; exit 1; }

# firestore token
SA="${FIREBASE_SA:?}"
sa_email="$(printf '%s' "$SA" | jq -r .client_email)"
printf '%s' "$SA" | jq -r .private_key > /tmp/purge_sa.pem; chmod 600 /tmp/purge_sa.pem
now="$(date +%s)"
b64() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }
hdr="$(printf '{"alg":"RS256","typ":"JWT"}' | b64)"
pay="$(printf '{"iss":"%s","scope":"https://www.googleapis.com/auth/datastore","aud":"https://oauth2.googleapis.com/token","iat":%s,"exp":%s}' "$sa_email" "$now" "$((now+3600))" | b64)"
sig="$(printf '%s.%s' "$hdr" "$pay" | openssl dgst -sha256 -sign /tmp/purge_sa.pem | b64)"
shred -u /tmp/purge_sa.pem 2>/dev/null || rm -f /tmp/purge_sa.pem
TOKEN="$(curl -sf -X POST https://oauth2.googleapis.com/token -d "grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&assertion=$hdr.$pay.$sig" | jq -r .access_token)"
FS="https://firestore.googleapis.com/v1/projects/$FS_PROJECT/databases/(default)/documents"
fsdel() { curl -s -o /dev/null -w '%{http_code}' -X DELETE -H "Authorization: Bearer $TOKEN" "$FS/$1"; }

# provider creds from EXT_TARGETS
PDK=""; GLP=""; HFT=""; HFR=""; KDK=""; KDB=""
while IFS='|' read -r p pn pc pb; do
  case "$pn" in pixeldrain) PDK="$pc" ;; gitlab) GLP="$pc"; GLB="$pb" ;; huggingface|hf) HFT="$pc"; HFR="$pb" ;; kdrive) KDK="$pc"; KDB="$pb" ;; esac
done <<< "${EXT_TARGETS:-}"
GLPID="$(printf '%s' "${GLB:-}" | sed -n 's|.*/projects/\([0-9]*\)/.*|\1|p')"

echo "== purge $ID =="

# 1) provider copies (collect pixeldrain ids from vmirrors BEFORE deleting the doc)
# telegram copies have no deletion path yet: a part or manifest is a channel document, and the bot
# API only deletes by message id, which the manifest does not record. Noted, not handled.
VM="$(curl -sf -H "Authorization: Bearer $TOKEN" "$FS/vmirrors/$ID" 2>/dev/null || true)"
if [ -n "$PDK" ]; then
  pdids="$(printf '%s' "$VM" | jq -r '.fields[]?.arrayValue.values[]?.stringValue | select(contains("pixeldrain")) | split("/")[-1]' 2>/dev/null | sort -u)"
  # fallback: list account files matching the id (covers orphans)
  pdextra="$(curl -sf -u ":$PDK" "https://pixeldrain.com/api/user/files" | jq -r --arg id "$ID" '.files[]? | select(.name | startswith($id) or startswith("hc_" + $id)) | .id' 2>/dev/null)"
  for f in $(printf '%s\n%s\n' "$pdids" "$pdextra" | sort -u); do
    [ -n "$f" ] && echo "pixeldrain delete $f: $(curl -s -o /dev/null -w '%{http_code}' -X DELETE -u ":$PDK" "https://pixeldrain.com/api/file/$f")"
  done
fi
if [ -n "$GLP" ] && [ -n "$GLPID" ]; then
  for p in $(curl -sf -H "PRIVATE-TOKEN: $GLP" "https://gitlab.com/api/v4/projects/$GLPID/packages?package_name=filmko" | jq -r --arg v "$ID" '.[]? | select(.version==$v) | .id'); do
    echo "gitlab package $p delete: $(curl -s -o /dev/null -w '%{http_code}' -X DELETE -H "PRIVATE-TOKEN: $GLP" "https://gitlab.com/api/v4/projects/$GLPID/packages/$p")"
  done
fi
if [ -n "$HFT" ] && [ -n "$HFR" ]; then
  files="$(curl -sf "https://huggingface.co/api/datasets/$HFR/tree/main" | jq -r --arg id "$ID" '.[]?.path | select(startswith($id + "-"))')"
  if [ -n "$files" ]; then
    { printf '%s\n' '{"key":"header","value":{"summary":"purge '"$ID"'"}}'
      printf '%s\n' "$files" | while read -r f; do printf '{"key":"deletedFile","value":{"path":"%s"}}\n' "$f"; done
    } > /tmp/purge_hf.ndjson
    echo "hf delete: $(curl -s -o /dev/null -w '%{http_code}' -X POST -H "Authorization: Bearer $HFT" -H 'Content-Type: application/x-ndjson' --data-binary @/tmp/purge_hf.ndjson "https://huggingface.co/api/datasets/$HFR/commit/main")"
  fi
fi

if [ -n "$KDK" ] && [ -n "$KDB" ]; then
  # kDrive refs are kd://<drive>/<file id>: collect the registered ones before the doc is deleted,
  # then scan the upload folder for orphans - an upload that died before the gate counted it is
  # still ciphertext sitting in the drive with no ref anywhere (that is how the two test uploads of
  # six files each survived their purge)
  # kd://<drive>/<file id> -> split("/") is ["kd:","",drive,file], so the file id is field 3
  kdids="$(printf '%s' "$VM" | jq -r '.fields[]?.arrayValue.values[]?.stringValue | select(startswith("kd://")) | split("/") | .[3]' 2>/dev/null | sort -u)"
  kdscan="$(curl -sf --max-time 120 -H "Authorization: Bearer $KDK" "https://api.infomaniak.com/2/drive/$KDB/files/1/files?per_page=500" \
    | jq -r --arg id "$ID" '.data[]? | select((.name // "") | test("^(" + $id + "[-.]|hc_" + $id + ")")) | .id' 2>/dev/null)"
  for f in $(printf '%s\n%s\n' "$kdids" "$kdscan" | sort -u); do
    [ -n "$f" ] || continue
    echo "kdrive delete $f: $(curl -s -o /dev/null -w '%{http_code}' --max-time 120 -X DELETE -H "Authorization: Bearer $KDK" "https://api.infomaniak.com/2/drive/$KDB/files/$f")"
  done
fi

# 1b) anything left on a provider this script cannot delete must be named, never silently left behind
leftovers="$(printf '%s' "$VM" | jq -r '.fields[]?.arrayValue.values[]?.stringValue' 2>/dev/null | while read -r u; do
  [ -n "$u" ] || continue
  case "$u" in
    *gitlab.com*|*pixeldrain.com*|*huggingface.co*) ;;
    tg://*|*api.telegram.org*) echo "telegram $u" ;;
    mf://*|*mediafire.com*) echo "mediafire $u" ;;
    *cloudinary.com*) echo "cloudinary $u" ;;
    *pcloud*) echo "pcloud $u" ;;
    *) echo "unknown $u" ;;
  esac
done)"
if [ -n "$leftovers" ]; then
  printf '%s\n' "$leftovers" | awk '{print $1}' | sort | uniq -c | while read -r n p; do
    echo "LEFT IN PLACE: $n copy(ies) on $p - no delete path in this script"
  done
  printf '%s\n' "$leftovers" | sed 's/^/  leftover: /'
fi

# 2) firestore docs
for d in "vmirrors/$ID" "vkeys/$ID" "pjstatus/$ID"; do echo "fs $d: $(fsdel "$d")"; done
if [ -n "${DOC_PATH:-}" ]; then echo "fs $DOC_PATH: $(fsdel "$DOC_PATH")"
else echo "fs titles/${TITLE_ID:-$ID}: $(fsdel "titles/${TITLE_ID:-$ID}")"; fi

# 3) github release + tag (main + mirrors)
gh release delete "v-$ID" -R "$REPO" -y --cleanup-tag >/dev/null 2>&1 && echo "release v-$ID deleted ($REPO)" || echo "release v-$ID: none ($REPO)"
if [ -n "${MIRROR_REPOS:-}" ]; then
  while IFS='=' read -r mr mt; do
    [ -n "$mr" ] && [ -n "$mt" ] || continue
    GH_TOKEN="$mt" gh release delete "v-$ID" -R "$mr" -y --cleanup-tag >/dev/null 2>&1 && echo "release v-$ID deleted ($mr)" || echo "release v-$ID: none ($mr)"
  done <<< "$MIRROR_REPOS"
fi

# 4) workflow runs mentioning the id (skip this purge workflow's own runs)
SELF_WF="purge.yml"
for r in $(gh run list -R "$REPO" -L 100 --json databaseId,displayTitle,workflowName -q '.[] | select(.displayTitle | contains("'"$ID"'")) | .databaseId'); do
  wfn="$(gh run view "$r" -R "$REPO" --json workflowName -q .workflowName 2>/dev/null || true)"
  [ "$wfn" = "purge" ] && continue
  gh run delete "$r" -R "$REPO" >/dev/null 2>&1 && echo "run $r deleted" || echo "run $r: delete failed"
done

# 5) registry entry (union-safe)
gh release download moved -R "$REPO" -p moved.txt -O moved.txt --clobber >/dev/null 2>&1 || true
if [ -f moved.txt ]; then
  grep -v -x "$ID" moved.txt | grep -v '^$' > moved_new.txt || true
  [ -s moved_new.txt ] || echo '# empty' > moved_new.txt
  cmp -s moved.txt moved_new.txt || { mkdir -p .purge_up && cp moved_new.txt .purge_up/moved.txt && gh release upload moved .purge_up/moved.txt -R "$REPO" --clobber && rm -rf .purge_up && echo "moved.txt: $ID removed"; }
  rm -f moved.txt moved_new.txt
fi
echo "== purge $ID done =="
