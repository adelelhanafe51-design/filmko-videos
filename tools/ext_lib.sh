#!/usr/bin/env bash
# ext_lib.sh - shared external-storage adapter for filmko pipelines.
# EXT_TARGETS lines: provider|name|credential|base
#   gitlab    | <PAT>        | https://gitlab.com/api/v4/projects/<pid>/packages/generic
#   pixeldrain| <api key>    | https://pixeldrain.com/api
#   hf        | <write token>| <owner>/<dataset-repo>   (public dataset, encrypted blobs only)

ext_public_url() { # provider base filename -> canonical public url for gitlab/hf (pixeldrain: n/a)
  case "$1" in
    gitlab) printf '%s\n' "$2/filmko/$ID/$3" ;;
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

# ext_fetch() - download one uploaded copy for hash verification, using the
# provider's own auth where the public URL is not tokenless (gitlab private
# packages need PRIVATE-TOKEN; kdrive has no direct url at all).
ext_fetch() { # provider cred url -> bytes on stdout
  local prov="$1" cred="$2" url="$3" r d f
  case "$prov" in
    gitlab) curl -sfL --max-time 900 -H "PRIVATE-TOKEN: $cred" "$url" ;;
    kdrive) r="${url#kd://}"; d="${r%%/*}"; f="${r##*/}"
            curl -sfL --max-time 900 -H "Authorization: Bearer $cred" \
              "https://api.infomaniak.com/2/drive/$d/files/$f/download" ;;
    *)      curl -sfL --max-time 900 "$url" ;;
  esac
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

upload_one() { # provider cred base file -> prints public url
  local prov="$1" cred="$2" base="$3" f="$4" resp fid
  case "$prov" in
    gitlab)
      local gcode
      gcode="$(curl -s -o /tmp/gl_resp.txt -w '%{http_code}' --retry 2 --retry-delay 3 -X PUT -H "PRIVATE-TOKEN: $cred" -H 'Content-Type: application/octet-stream' \
        -T "$f" "$base/filmko/$ID/$(basename "$f")")" || gcode="curl-fail"
      case "$gcode" in 2*) : ;; *) echo "gitlab upload HTTP $gcode: $(head -c 200 /tmp/gl_resp.txt 2>/dev/null | tr -d '\r\n')" >&2; return 1 ;; esac
      printf '%s\n' "$base/filmko/$ID/$(basename "$f")" ;;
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
