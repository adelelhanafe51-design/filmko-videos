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
    *) echo "unknown provider $prov" >&2; return 1 ;;
  esac
}

# pixeldrain file id from its URL (last path segment)
pd_id_from_url() { basename "$1"; }
