#!/usr/bin/env bash
# ext_lib.sh - shared external-storage adapter for filmko pipelines.
# EXT_TARGETS lines: provider|name|credential|base
#   pixeldrain| <api key>    | https://pixeldrain.com/api
#   hf        | <write token>| <owner>/<dataset-repo>   (public dataset, encrypted blobs only)
#   kdrive    | <api token>  | <drive_id>
#
# gitlab is gone on purpose: it answers 401 to a client with no token, so while it was a target it
# was the app's FIRST source for every quality and every play paid a failed request before falling
# through. EXT_DROP names providers to ignore (comma list, matched against both the provider and the
# name column) so a target can be retired without rewriting the EXT_TARGETS secret; EXT_EXTRA
# appends target lines (same provider|name|credential|base shape) the secret does not carry.
ext_targets_effective() { # -> the EXT_TARGETS lines this run may use
  local line p n drop=" ${EXT_DROP:-} "
  while IFS= read -r line; do
    [ -n "$line" ] || continue
    p="${line%%|*}"; n="$(printf '%s' "$line" | cut -d'|' -f2)"
    case "$drop" in
      *" $p "*) echo "ext_targets: dropped provider $p" >&2; continue ;;
      *" $n "*) echo "ext_targets: dropped target $n ($p)" >&2; continue ;;
    esac
    printf '%s\n' "$line"
  done <<< "${EXT_TARGETS:-}"
  [ -n "${EXT_EXTRA:-}" ] && printf '%s\n' "$EXT_EXTRA"
  return 0
}

ext_public_url() { # provider base filename -> canonical public url for hf
  case "$1" in
    hf)     printf '%s\n' "https://huggingface.co/datasets/$2/resolve/main/$3" ;;
  esac
}

# Direct public URLs for private-API providers are produced at upload time by
# upload_one itself (pcloud publink, kdrive share link, mediafire link),
# so ext_public_url has no static form for them.

# admin-app provider toggle: hub/provider_state { <name>: false } disables a target (cached per run)
_DISABLED_CACHE=""
provider_disabled() { # name -> 0 if disabled
  if [ -z "$_DISABLED_CACHE" ]; then
    _DISABLED_CACHE="$(python3 - <<'PYX' 2>/dev/null
import json, os, time, urllib.request, urllib.parse
import jwt
try:
    k = json.loads(os.environ["FIREBASE_SA"]); now = int(time.time())
    a = jwt.encode({"iss": k["client_email"], "scope": "https://www.googleapis.com/auth/datastore",
                    "aud": "https://oauth2.googleapis.com/token", "iat": now, "exp": now + 3000}, k["private_key"], algorithm="RS256")
    d = urllib.parse.urlencode({"grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer", "assertion": a}).encode()
    t = json.load(urllib.request.urlopen(urllib.request.Request("https://oauth2.googleapis.com/token", d)))["access_token"]
    u = "https://firestore.googleapis.com/v1/projects/%s/databases/(default)/documents/hub/provider_state" % k["project_id"]
    doc = json.load(urllib.request.urlopen(urllib.request.Request(u, headers={"Authorization": "Bearer " + t}), timeout=20))
    print(" ".join(n for n, v in doc.get("fields", {}).items() if v.get("booleanValue") is False))
except Exception:
    pass
PYX
)"
    [ -z "$_DISABLED_CACHE" ] && _DISABLED_CACHE="~none~"
  fi
  case " $_DISABLED_CACHE " in *" $1 "*) return 0 ;; *) return 1 ;; esac
}

upload_one() { # provider cred base file -> prints public url
  local prov="$1" cred="$2" base="$3" f="$4" resp fid
  case "$prov" in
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
    pcloud) # cred=token base=https://eapi.pcloud.com ; publink download url
      resp="$(curl -sf --retry 2 --retry-delay 3 -F "file=@$f" \
        "$base/uploadfile?auth=$cred&folderid=0&filename=$(basename "$f")&nopartial=1")" || return 1
      fid="$(printf '%s' "$resp" | jq -r '.metadata[0].fileid // empty')"; [ -n "$fid" ] || return 1
      local pcode
      pcode="$(curl -sf "$base/getfilepublink?auth=$cred&fileid=$fid" | jq -r '.code // empty')"; [ -n "$pcode" ] || return 1
      resp="$(curl -sf "$base/getpublinkdownload?auth=$cred&code=$pcode")" || return 1
      printf '%s\n' "$(printf '%s' "$resp" | jq -r '.hosts[0] as $h | .path as $p | "https://" + $h + $p')" ;;
    kdrive) # cred=api token base=drive_id ; no tokenless direct url: register kd://drive/fileid, storage_care resolves via API
      resp="$(curl -sf --retry 2 --retry-delay 3 -X POST -H "Authorization: Bearer $cred" -H 'Content-Type: application/octet-stream' \
        --data-binary @"$f" "https://api.infomaniak.com/2/drive/$base/upload?directory_id=1&file_name=$(basename "$f" | jq -sRr @uri)&total_size=$(stat -c%s "$f")")" || return 1
      fid="$(printf '%s' "$resp" | jq -r '.data.id // empty')"; [ -n "$fid" ] || return 1
      printf '%s\n' "kd://$base/$fid" ;;
    cloudinary) # cred=api_key:api_secret base=cloud_name ; signed raw upload, direct url
      local ck cs ts sig pub
      ck="${cred%%:*}"; cs="${cred#*:}"; [ "$ck" != "$cs" ] || { echo "cloudinary cred must be key:secret" >&2; return 1; }
      ts="$(date +%s)"; pub="filmko/$ID/$(basename "$f" | tr -c 'A-Za-z0-9._-' '_')"
      sig="$(printf 'public_id=%s&timestamp=%s%s' "$pub" "$ts" "$cs" | openssl dgst -sha1 -hex | awk '{print $NF}')"
      resp="$(curl -sf --retry 2 --retry-delay 3 -F "file=@$f" -F "public_id=$pub" -F "timestamp=$ts" -F "api_key=$ck" -F "signature=$sig" \
        "https://api.cloudinary.com/v1_1/$base/raw/upload")" || return 1
      printf '%s\n' "$(printf '%s' "$resp" | jq -r '.secure_url // empty')" ;;
    telegram) # cred=bot_token base=chat_id ; tg://<file_id> ref, resolved to a direct bot-api file url at probe time
      [ "$(stat -c%s "$f")" -le 52428800 ] || { echo "telegram part >50MB" >&2; return 1; }
      resp="$(curl -sf --retry 2 --retry-delay 3 -F "chat_id=$base" -F "document=@$f" \
        "https://api.telegram.org/bot$cred/sendDocument")" || return 1
      fid="$(printf '%s' "$resp" | jq -r '.result.document.file_id // empty')"; [ -n "$fid" ] || return 1
      printf '%s\n' "tg://$base/$fid" ;;
    mediafire) # cred=email:app_id:api_key:password (password last, may contain colons) ; mf://<quickkey> ref, direct_download resolved at probe time
      local mf_em mf_rest mf_aid mf_key mf_pw mf_sig mf_tok mf_ukey mf_i
      mf_em="${cred%%:*}"; mf_rest="${cred#*:}"
      mf_aid="${mf_rest%%:*}"; mf_rest="${mf_rest#*:}"
      mf_key="${mf_rest%%:*}"; mf_pw="${mf_rest#*:}"
      mf_sig="$(printf '%s%s%s%s' "$mf_em" "$mf_pw" "$mf_aid" "$mf_key" | openssl dgst -sha1 -hex | awk '{print $NF}')"
      mf_tok="$(curl -sf --get "https://www.mediafire.com/api/1.5/user/get_session_token.php" \
        --data-urlencode "email=$mf_em" --data-urlencode "password=$mf_pw" \
        -d "application_id=$mf_aid" -d "signature=$mf_sig" -d "token_version=1" -d "response_format=json" \
        | jq -r '.response.session_token // empty')"; [ -n "$mf_tok" ] || return 1
      resp="$(curl -sf --retry 2 --retry-delay 3 -F "Filedata=@$f" \
        "https://www.mediafire.com/api/1.5/upload/simple.php?session_token=$mf_tok&response_format=json")" || return 1
      mf_ukey="$(printf '%s' "$resp" | jq -r '.response.doupload.key // empty')"; [ -n "$mf_ukey" ] || return 1
      fid=""
      for mf_i in $(seq 1 15); do
        fid="$(curl -sf "https://www.mediafire.com/api/1.5/upload/poll_upload.php?key=$mf_ukey&session_token=$mf_tok&response_format=json" \
          | jq -r '.response.doupload.file.quickkey // empty')"
        [ -n "$fid" ] && break
        sleep 3
      done
      if [ -z "$fid" ]; then # poll lag fallback: root listing by name
        fid="$(curl -sf "https://www.mediafire.com/api/1.5/folder/get_content.php?folder_key=myfiles&content_type=files&session_token=$mf_tok&response_format=json" \
          | jq -r --arg n "$(basename "$f")" '[.response.folder_content.files // [] | .[] | select(.filename==$n)] | .[0].quickkey // empty')"
      fi
      [ -n "$fid" ] || return 1
      printf '%s\n' "mf://$fid" ;;
    *) echo "unknown provider $prov" >&2; return 1 ;;
  esac
}

# pixeldrain file id from its URL (last path segment)
pd_id_from_url() { basename "$1"; }
