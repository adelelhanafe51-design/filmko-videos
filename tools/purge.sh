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
PDK=""; GLP=""; HFT=""; HFR=""; KDK=""; KDB=""; MFC=""; CLC=""; CLN=""; PCT=""; PCB=""
while IFS='|' read -r p pn pc pb; do
  [ -n "${p:-}" ] || continue
  case "$p" in
    pixeldrain) PDK="$pc" ;;
    gitlab) GLP="$pc"; GLB="$pb" ;;
    huggingface|hf) HFT="$pc"; HFR="$pb" ;;
    kdrive) KDK="$pc"; KDB="$pb" ;;
    mediafire) MFC="$pc" ;;
    cloudinary) CLC="$pc"; CLN="$pb" ;;
    pcloud) PCT="$pc"; PCB="${pb:-https://eapi.pcloud.com}" ;;
  esac
done <<< "$(printf '%s\n%s\n' "${EXT_TARGETS:-}" "${EXT_EXTRA:-}")"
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

# 1c) mediafire: mf://<quickkey> refs, plus any mediafire url in the doc
if [ -n "$MFC" ]; then
  mfk="$(printf '%s' "$VM" | jq -r '.fields[]?.arrayValue.values[]?.stringValue' 2>/dev/null \
    | awk '/^mf:\/\//{sub(/^mf:\/\//,""); print; next} /mediafire\.com/{n=split($0,a,"/"); for(i=1;i<n;i++) if(a[i]=="file"){print a[i+1]; break}}' | sort -u | grep -v '^$' || true)"
  if [ -n "$mfk" ]; then
    mf_email="${MFC%%:*}"; mf_rest="${MFC#*:}"; mf_app="${mf_rest%%:*}"; mf_rest2="${mf_rest#*:}"
    mf_key="${mf_rest2%%:*}"; mf_pw="${mf_rest2#*:}"
    mf_sig="$(printf '%s' "$mf_email$mf_pw$mf_app$mf_key" | sha1sum | cut -d' ' -f1)"
    mf_st="$(curl -s "https://www.mediafire.com/api/1.5/user/get_session_token.php?email=$(printf '%s' "$mf_email" | jq -sRr @uri)&password=$(printf '%s' "$mf_pw" | jq -sRr @uri)&application_id=$mf_app&signature=$mf_sig&token_version=1&response_format=json" | jq -r '.response.session_token // empty')"
    if [ -z "$mf_st" ]; then
      echo "mediafire: no session token - copies left in place"
    else
      for k in $mfk; do
        echo "mediafire delete $k: $(curl -s -o /dev/null -w '%{http_code}' -X POST --data-urlencode "session_token=$mf_st" --data-urlencode "quick_key=$k" --data-urlencode "response_format=json" https://www.mediafire.com/api/1.5/file/delete.php)"
      done
    fi
  fi
fi

# 1d) cloudinary: delete by public id, resource type read from the url
if [ -n "$CLC" ] && [ -n "$CLN" ]; then
  for u in $(printf '%s' "$VM" | jq -r '.fields[]?.arrayValue.values[]?.stringValue | select(contains("cloudinary.com"))' 2>/dev/null); do
    rt="$(printf '%s' "$u" | sed -n 's#.*/\([a-z]*\)/upload/.*#\1#p')"; rt="${rt:-image}"
    pid="$(printf '%s' "$u" | sed 's#.*/upload/##; s#^v[0-9]*/##; s#\.[A-Za-z0-9]*$##')"
    echo "cloudinary delete $rt/$pid: $(curl -s -o /dev/null -w '%{http_code}' -X DELETE -u "$CLC" "https://api.cloudinary.com/v1_1/$CLN/resources/$rt/upload?public_ids[]=$(printf '%s' "$pid" | jq -sRr @uri)")"
  done
fi

# 1e) pcloud: a publink carries a code, not a file id - resolve it, then delete the file
if [ -n "$PCT" ]; then
  for u in $(printf '%s' "$VM" | jq -r '.fields[]?.arrayValue.values[]?.stringValue | select(contains("pcloud"))' 2>/dev/null); do
    code="$(printf '%s' "$u" | sed -n 's#.*code=\([^&]*\).*#\1#p')"
    [ -n "$code" ] || { echo "pcloud: no code in $u - left in place"; continue; }
    fid="$(curl -s "${PCB%/}/showpublink?code=$code" | jq -r '.metadata.fileid // .metadata[0].fileid // empty')"
    if [ -n "$fid" ]; then
      echo "pcloud delete $fid: $(curl -s -o /dev/null -w '%{http_code}' "${PCB%/}/deletefile?auth=$PCT&fileid=$fid")"
    else
      echo "pcloud: could not resolve $u - left in place"
    fi
  done
fi

# 1b) anything left on a provider this script cannot delete must be named, never silently left behind
leftovers="$(printf '%s' "$VM" | jq -r '.fields[]?.arrayValue.values[]?.stringValue' 2>/dev/null | while read -r u; do
  [ -n "$u" ] || continue
  case "$u" in
    *gitlab.com*|*pixeldrain.com*|*huggingface.co*) ;;
    tg://*|*api.telegram.org*) echo "telegram $u" ;;
    mf://*|*mediafire.com*) [ -n "$MFC" ] || echo "mediafire $u" ;;
    *cloudinary.com*) [ -n "$CLC" ] || echo "cloudinary $u" ;;
    *pcloud*) [ -n "$PCT" ] || echo "pcloud $u" ;;
    *) echo "unknown $u" ;;
  esac
done)"
if [ -n "$leftovers" ]; then
  printf '%s\n' "$leftovers" | awk '{print $1}' | sort | uniq -c | while read -r n p; do
    case "$p" in
      mediafire|cloudinary|pcloud)
        echo "LEFT IN PLACE: $n copy(ies) on $p - delete path exists but no $p credential in EXT_TARGETS" ;;
      telegram)
        echo "LEFT IN PLACE: $n copy(ies) on $p - no delete path (bot api deletes by message id, the manifest has none)" ;;
      *)
        echo "LEFT IN PLACE: $n copy(ies) on $p - provider not recognised, nothing to delete with" ;;
    esac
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
