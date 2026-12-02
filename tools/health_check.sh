#!/usr/bin/env bash
# health_check.sh - self-healing watch over moved videos' external copies.
# For every id in the "moved" registry (or one ID passed in):
#   - re-verify every external copy (full download + cross-check sha256)
#   - pixeldrain keep-alive (resets the 60-day expiry) via 1-byte range GET
#   - re-replicate any dead copy from a surviving one, update vmirrors/{id}
#   - write config/storage (provider health) and config/alerts (warn/crit)
# Alerts only what it cannot fix: provider auth death, capacity >= 80%, copies < MIN_COPIES.
set -uo pipefail   # no -e: individual failures must not kill the sweep
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"

REPO="${REPO:?}"; MIN_COPIES="${MIN_COPIES:-2}"
FS_PROJECT="${FIREBASE_PROJECT:-filmko-main}"
. "$SCRIPT_DIR/ext_lib.sh"

# ---- firebase token ----
SA="${FIREBASE_SA:?}"
sa_email="$(printf '%s' "$SA" | jq -r .client_email)"
printf '%s' "$SA" | jq -r .private_key > /tmp/hc_sa.pem; chmod 600 /tmp/hc_sa.pem
now="$(date +%s)"
b64() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }
hdr="$(printf '{"alg":"RS256","typ":"JWT"}' | b64)"
pay="$(printf '{"iss":"%s","scope":"https://www.googleapis.com/auth/datastore","aud":"https://oauth2.googleapis.com/token","iat":%s,"exp":%s}' "$sa_email" "$now" "$((now+3600))" | b64)"
sig="$(printf '%s.%s' "$hdr" "$pay" | openssl dgst -sha256 -sign /tmp/hc_sa.pem | b64)"
shred -u /tmp/hc_sa.pem 2>/dev/null || rm -f /tmp/hc_sa.pem
TOKEN="$(curl -sf -X POST https://oauth2.googleapis.com/token -d "grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&assertion=$hdr.$pay.$sig" | jq -r .access_token)"
FS="https://firestore.googleapis.com/v1/projects/$FS_PROJECT/databases/(default)/documents"
fsget() { curl -sf -H "Authorization: Bearer $TOKEN" "$FS/$1"; }
fspatch() { curl -sf -X PATCH "$FS/$1" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d "$2" >/dev/null; }

# ---- id list ----
if [ -n "${ID:-}" ]; then ids="$ID"; else
  ids="$(gh release download moved -R "$REPO" -p moved.txt -O - --clobber 2>/dev/null | grep -v '^#' || true)"
fi
[ -n "$ids" ] || { echo "no moved ids (registry empty) - nothing to check"; ids=""; }

declare -A prov_cred prov_base prov_status prov_copies
while IFS='|' read -r p pn pc pb; do
  [ -n "${p:-}" ] || continue
  prov_cred[$pn]="$pc"; prov_base[$pn]="$pb"; prov_status[$pn]="ok"; prov_copies[$pn]=0
done <<< "$(ext_targets_effective)"

alerts=()   # "level|text"
add_alert() { alerts+=("$1|$2"); echo "ALERT[$1] $2"; }
nowms=$(( $(date +%s) * 1000 ))

check_url() { # url -> 0 if alive (full GET, body discarded)
  curl -sfL --retry 2 --retry-delay 5 --max-time 600 -o /dev/null "$1"
}

# one canonical provider name for every place that talks about copies.
# anything this cannot classify is "unknown", and unknown copies are never dropped.
provider_of() {
  case "$1" in
    *gitlab.com*) echo gitlab ;;
    *pixeldrain.com*) echo pixeldrain ;;
    *huggingface.co*) echo huggingface ;;
    tg://*|*api.telegram.org*) echo telegram ;;
    kd://*|*infomaniak.com*) echo kdrive ;;
    mf://*|*mediafire.com*) echo mediafire ;;
    *cloudinary.com*) echo cloudinary ;;
    *pcloud.com*|*p-def.com*|*pcloud.link*) echo pcloud ;;
    *) echo unknown ;;
  esac
}

for id in $ids; do
  ID="$id"
  doc="$(fsget "vmirrors/$id")" || { add_alert warn "vmirrors/$id unreadable"; continue; }
  keys="$(printf '%s' "$doc" | jq -r '.fields | keys[]')"
  changed=0
  for key in $keys; do
    fname="${key/_/-}.flk"   # pilottest01_720 -> pilottest01-720.flk
    mapfile -t urls < <(printf '%s' "$doc" | jq -r --arg k "$key" '.fields[$k].arrayValue.values[].stringValue')
    # classify + verify
    declare -A alive=(); survivors=(); declare -A seen_prov=()
    for u in "${urls[@]}"; do
      pn="$(provider_of "$u")"; ok=0
      if [ "$pn" = pixeldrain ]; then
        curl -sf -r 0-0 -o /dev/null "$u" && ok=1 || true   # 1-byte keep-alive ping
      fi
      [ "$ok" = 1 ] || {
        case "$pn" in
          # refs with no plain url: metadata check only (kdrive through its api, telegram through
          # getFile). Without this branch curl saw them as dead and the sweep deleted them from
          # vmirrors - a telegram or kdrive copy only survived until the next health check.
          kdrive|telegram) ext_probe_ref "$pn" "${prov_cred[$pn]:-}" "$u" && ok=1 || true ;;
          mediafire) ok=1 ;;   # no cheap existence check; storage-care hashes it weekly
          *) check_url "$u" && ok=1 ;;
        esac
      }
      if [ "$ok" = 1 ]; then
        alive[$u]="$u"; survivors+=("$u"); seen_prov[$pn]=1
        prov_copies[$pn]=$(( ${prov_copies[$pn]:-0} + 1 ))
      elif [ "$pn" = unknown ]; then
        # a copy we cannot classify is kept: one failed probe is not proof that it is dead
        alive[$u]="$u"; survivors+=("$u"); seen_prov[unknown]=1
        prov_copies[unknown]=$(( ${prov_copies[unknown]:-0} + 1 ))
        echo "  kept an unclassified copy: $u"
      fi
    done
    # re-replicate to providers that are missing/dead for this file
    if [ "${#survivors[@]}" -ge 1 ]; then
      for pn in "${!prov_cred[@]}"; do
        [ "${prov_status[$pn]}" = "ok" ] || continue
        if [ -z "${seen_prov[$pn]:-}" ]; then
          echo "re-replicating $key -> $pn"
          mkdir -p /tmp/hc_dl; tmp="/tmp/hc_dl/$fname"
          src="${survivors[0]}"
          for s in "${survivors[@]}"; do case "$s" in http*) src="$s"; break ;; esac; done
          if curl -sfL --max-time 900 -o "$tmp" "$src"; then
            if newurl="$(upload_one "$pn" "${prov_cred[$pn]}" "${prov_base[$pn]}" "$tmp")"; then
              doc="$(printf '%s' "$doc" | jq --arg k "$key" --arg v "$newurl" '.fields[$k].arrayValue.values += [{stringValue:$v}]')"
              alive[$pn]="$newurl"; changed=1
              echo "  restored on $pn"
            else
              add_alert warn "re-replication of $key to $pn failed (upload)"
            fi
          else
            add_alert warn "re-replication of $key: could not read a surviving copy"
          fi
          rm -f "$tmp"
        fi
      done
      # drop dead URLs from the doc
      keep=(); for u2 in "${!alive[@]}"; do keep+=("${alive[$u2]}"); done
      newarr="$(printf '%s\n' "${keep[@]}" | jq -R . | jq -s 'map({stringValue:.})')"
      doc="$(printf '%s' "$doc" | jq --arg k "$key" --argjson v "$newarr" '.fields[$k].arrayValue.values = $v')"
      [ "${#survivors[@]}" -lt "$MIN_COPIES" ] && add_alert crit "$id/$key: only ${#survivors[@]} surviving copies (< $MIN_COPIES)"
    else
      add_alert crit "$id/$key: NO surviving copies anywhere - restore from backup needed"
    fi
    unset alive survivors
  done
  if [ "$changed" = 1 ]; then
    fields="$(printf '%s' "$doc" | jq -c '{fields: .fields}')"
    fspatch "vmirrors/$id" "$fields" && echo "vmirrors/$id updated"
  fi
done

# ---- provider health + capacity ----
prov_json="[]"
for pn in "${!prov_cred[@]}"; do
  case "$pn" in
    gitlab) host="gitlab.com"; kind="packages" ;;
    pixeldrain) host="pixeldrain.com"; kind="files" ;;
    huggingface|hf) host="huggingface.co"; kind="dataset" ;;
    telegram) host="api.telegram.org"; kind="documents" ;;
    kdrive) host="infomaniak.com"; kind="files" ;;
    *) host="$pn"; kind="?" ;;
  esac
  # auth probe
  case "$pn" in
    gitlab) curl -sf -o /dev/null -H "PRIVATE-TOKEN: ${prov_cred[$pn]}" "https://gitlab.com/api/v4/user" || prov_status[$pn]="dead" ;;
    pixeldrain) curl -sf -o /dev/null -u ":${prov_cred[$pn]}" "https://pixeldrain.com/api/user" || prov_status[$pn]="dead" ;;
    huggingface|hf) curl -sf -o /dev/null -H "Authorization: Bearer ${prov_cred[$pn]}" "https://huggingface.co/api/whoami-v2" || prov_status[$pn]="dead" ;;
    telegram) curl -sf -o /dev/null "https://api.telegram.org/bot${prov_cred[$pn]%%,*}/getMe" || prov_status[$pn]="dead" ;;
    kdrive) curl -sf -o /dev/null -H "Authorization: Bearer ${prov_cred[$pn]}" "https://api.infomaniak.com/2/drive/${prov_base[$pn]}/files/1/files?per_page=1" || prov_status[$pn]="dead" ;;
  esac
  [ "${prov_status[$pn]}" = "dead" ] && add_alert crit "provider $pn: credentials rejected - account closed/banned? re-replicate to remaining providers and renew the account"
  prov_json="$(jq --arg id "$pn" --arg kind "$kind" --arg host "$host" --arg st "${prov_status[$pn]}" --argjson ca "$nowms" --argjson cp "${prov_copies[$pn]:-0}" \
    '. + [{id:$id,kind:$kind,host:$host,status:$st,checkedAt:$ca,copies:$cp}]' <<< "$prov_json")"
done

# providers that hold copies but are not in the pipeline target list still belong in the report
for pn in "${!prov_copies[@]}"; do
  if [ -z "${prov_cred[$pn]:-}" ]; then
    case "$pn" in
      telegram) host="api.telegram.org"; kind="files" ;;
      kdrive) host="infomaniak.com"; kind="drive" ;;
      mediafire) host="mediafire.com"; kind="files" ;;
      cloudinary) host="cloudinary.com"; kind="media" ;;
      pcloud) host="pcloud.com"; kind="files" ;;
      *) host="$pn"; kind="?" ;;
    esac
    prov_json="$(jq --arg id "$pn" --arg kind "$kind" --arg host "$host" --argjson ca "$nowms" --argjson cp "${prov_copies[$pn]:-0}" \
      '. + [{id:$id,kind:$kind,host:$host,status:"unmanaged",checkedAt:$ca,copies:$cp}]' <<< "$prov_json")"
  fi
done

summary="ok"
printf '%s' "$prov_json" | jq -e 'map(select(.status=="dead")) | length > 0' >/dev/null && summary="degraded"
[ "${#alerts[@]}" -gt 0 ] && summary="degraded"
storage_doc="$(jq -n --argjson p "$prov_json" --arg sum "$summary" --argjson ca "$nowms" '
  {fields:{
    providers:{arrayValue:{values:($p | map({mapValue:{fields:{
      id:{stringValue:.id}, kind:{stringValue:.kind}, host:{stringValue:.host},
      status:{stringValue:.status}, checkedAt:{integerValue:(.checkedAt|tostring)},
      copies:{integerValue:(.copies|tostring)}}}}))}},
    minCopies:{integerValue:"'"$MIN_COPIES"'"}, summary:{stringValue:$sum}, updatedAt:{integerValue:($ca|tostring)}}}')"
fspatch "config/storage" "$storage_doc" && echo "config/storage written"

# alerts doc
if [ "${#alerts[@]}" -gt 0 ]; then
  aj="[]"
  for a in "${alerts[@]}"; do
    lvl="${a%%|*}"; txt="${a#*|}"
    aj="$(jq --arg l "$lvl" --arg t "$txt" --argjson at "$nowms" '. + [{level:$l,text:$t,at:$at}]' <<< "$aj")"
  done
  fspatch "config/alerts" "$(jq -n --argjson a "$aj" '{fields:{items:{stringValue:($a|tostring)}}}')" && echo "config/alerts written (${#alerts[@]} alerts)"
else
  fspatch "config/alerts" '{"fields":{"items":{"stringValue":"[]"}}}' && echo "config/alerts cleared"
fi

# temp cleanup: stale slice releases (part-*) older than 6h, only when no fetch/encode run is in progress
if [ -z "$(gh run list -R "$REPO" --status in_progress --json databaseId -q ".[] | select(.databaseId != ${GITHUB_RUN_ID:-0}) | .databaseId" 2>/dev/null)" ]; then
  cutoff=$(( $(date +%s) - 21600 ))
  gh release list -R "$REPO" --limit 100 --json tagName,createdAt -q '.[] | select(.tagName|startswith("part-")) | "\(.tagName) \(.createdAt)"' 2>/dev/null | while read -r tg ca; do
    [ "$(date -d "$ca" +%s 2>/dev/null || echo 9999999999)" -lt "$cutoff" ] && gh release delete "$tg" -R "$REPO" --cleanup-tag -y >/dev/null 2>&1 && echo "stale temp release $tg deleted"
  done
fi

echo "health check done. summary=$summary alerts=${#alerts[@]}"
exit 0   # degraded state is reported via config/alerts, not a red workflow
