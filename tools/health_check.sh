#!/usr/bin/env bash
# health_check.sh - self-healing watch over moved videos' external copies.
# For every id in the "moved" registry (or one ID passed in):
#   - checks every external copy URL on its own (full GET) and keeps the live ones
#   - pixeldrain keep-alive (resets the 60-day expiry) via 1-byte range GET
#   - re-replicates a file to every healthy target that has no live copy left
#   - drops dead URLs from vmirrors/{id} and writes the record back when anything changed
#   - writes config/storage (provider health) and config/alerts (warn/crit)
# Alerts only what it cannot fix: provider auth death, copies < MIN_COPIES, no copy at all.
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
[ -n "$TOKEN" ] && [ "$TOKEN" != "null" ] || { echo "ABORT: firebase auth failed - the check did not run"; exit 1; }
FS="https://firestore.googleapis.com/v1/projects/$FS_PROJECT/databases/(default)/documents"
fsget() { curl -sf -H "Authorization: Bearer $TOKEN" "$FS/$1"; }
fspatch() { curl -sf -X PATCH "$FS/$1" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d "$2" >/dev/null; }

# ---- targets (EXT_TARGETS: provider|name|credential|base) ----
# keyed by the target NAME (unique), the provider type is kept separately
declare -A prov_type prov_cred prov_base prov_status
while IFS='|' read -r p pn pc pb; do
  [ -n "${p:-}" ] && [ -n "${pn:-}" ] || continue
  prov_type[$pn]="$p"; prov_cred[$pn]="$pc"; prov_base[$pn]="$pb"; prov_status[$pn]="ok"
done <<< "${EXT_TARGETS:-}"

alerts=()   # "level|text"
add_alert() { alerts+=("$1|$2"); echo "ALERT[$1] $2"; }
nowms=$(( $(date +%s) * 1000 ))

# ---- provider auth first, so a dead provider is never used as a re-replication target ----
prov_json="[]"
for pn in "${!prov_type[@]}"; do
  t="${prov_type[$pn]}"
  case "$t" in
    gitlab)     host="gitlab.com";     kind="packages"; curl -sf -o /dev/null -H "PRIVATE-TOKEN: ${prov_cred[$pn]}" "https://gitlab.com/api/v4/user" || prov_status[$pn]="dead" ;;
    pixeldrain) host="pixeldrain.com"; kind="files";    curl -sf -o /dev/null -u ":${prov_cred[$pn]}" "https://pixeldrain.com/api/user" || prov_status[$pn]="dead" ;;
    hf)         host="huggingface.co"; kind="dataset";  curl -sf -o /dev/null -H "Authorization: Bearer ${prov_cred[$pn]}" "https://huggingface.co/api/whoami-v2" || prov_status[$pn]="dead" ;;
    *)          host="$t"; kind="?" ;;
  esac
  [ "${prov_status[$pn]}" = dead ] && add_alert crit "provider $pn ($t): credentials rejected - account closed/banned? re-replicate to remaining providers and renew the account"
  prov_json="$(jq --arg id "$pn" --arg kind "$kind" --arg host "$host" --arg st "${prov_status[$pn]}" --argjson ca "$nowms" \
    '. + [{id:$id,kind:$kind,host:$host,status:$st,checkedAt:$ca,copies:0}]' <<< "$prov_json")"
done

# ---- which target a URL belongs to ("?" = not one of ours, e.g. a GitHub mirror repo) ----
target_of() {
  local u="$1" n
  for n in "${!prov_base[@]}"; do
    if [ "${prov_type[$n]}" = hf ]; then
      [[ "$u" == *"/datasets/${prov_base[$n]}/"* ]] && { echo "$n"; return; }
    else
      [[ "$u" == "${prov_base[$n]}"* ]] && { echo "$n"; return; }
    fi
  done
  echo "?"
}
check_url() { curl -sfL --retry 2 --retry-delay 5 --max-time 600 -o /dev/null "$1"; }

# ---- id list ----
if [ -n "${ID:-}" ]; then ids="$ID"; else
  ids="$(gh release download moved -R "$REPO" -p moved.txt -O - --clobber 2>/dev/null | grep -v '^#' || true)"
fi
[ -n "$ids" ] || echo "no moved ids (registry empty) - nothing to check"

for id in $ids; do
  doc="$(fsget "vmirrors/$id")" || { add_alert warn "vmirrors/$id unreadable"; continue; }
  keys="$(printf '%s' "$doc" | jq -r '.fields | keys[]')"
  changed=0
  for key in $keys; do
    fname="${key/_/-}.flk"          # pilottest01_720 -> pilottest01-720.flk
    mapfile -t urls < <(printf '%s' "$doc" | jq -r --arg k "$key" '.fields[$k].arrayValue.values[].stringValue')
    survivors=(); dead=()
    # every URL is checked on its own: a second URL of the same provider is never assumed alive
    for u in "${urls[@]}"; do
      case "$u" in *pixeldrain.com*) curl -sf -r 0-0 -o /dev/null "$u" || true ;; esac
      if check_url "$u"; then survivors+=("$u"); else dead+=("$u"); fi
    done
    if [ "${#survivors[@]}" -eq 0 ]; then
      add_alert crit "$id/$key: NO surviving copies anywhere - restore from backup needed"
      continue                       # never write an empty list over the record
    fi
    have=" "
    for u in "${survivors[@]}"; do have+="$(target_of "$u") "; done
    # re-replicate to every healthy target that has no live copy of this file
    for n in "${!prov_type[@]}"; do
      [ "${prov_status[$n]}" = ok ] || continue
      [[ "$have" == *" $n "* ]] && continue
      echo "re-replicating $key -> $n"
      mkdir -p /tmp/hc_dl; tmp="/tmp/hc_dl/$fname"
      if curl -sfL --max-time 900 -o "$tmp" "${survivors[0]}"; then
        if newurl="$(upload_one "${prov_type[$n]}" "${prov_cred[$n]}" "${prov_base[$n]}" "$tmp")"; then
          survivors+=("$newurl"); have+="$n "; changed=1
          echo "  restored on $n"
        else add_alert warn "re-replication of $key to $n failed (upload)"; fi
      else add_alert warn "re-replication of $key: could not read a surviving copy"; fi
      rm -f "$tmp"
    done
    if [ "${#dead[@]}" -gt 0 ]; then changed=1; echo "  dropping ${#dead[@]} dead url(s) from $key"; fi
    if [ "${#survivors[@]}" -lt "$MIN_COPIES" ]; then
      add_alert crit "$id/$key: only ${#survivors[@]} surviving copies (< $MIN_COPIES)"
    fi
    newarr="$(printf '%s\n' "${survivors[@]}" | jq -R . | jq -s 'map({stringValue:.})')"
    doc="$(printf '%s' "$doc" | jq --arg k "$key" --argjson v "$newarr" '.fields[$k].arrayValue.values = $v')"
  done
  if [ "$changed" = 1 ]; then
    fields="$(printf '%s' "$doc" | jq -c '{fields: .fields}')"
    if fspatch "vmirrors/$id" "$fields"; then echo "vmirrors/$id updated"; else add_alert warn "vmirrors/$id write failed"; fi
  fi
done

# ---- summary, storage health, alerts ----
summary="ok"
printf '%s' "$prov_json" | jq -e 'map(select(.status=="dead")) | length > 0' >/dev/null && summary="degraded"
[ "${#alerts[@]}" -gt 0 ] && summary="degraded"
storage_doc="$(jq -n --argjson p "$prov_json" --arg sum "$summary" --arg mc "$MIN_COPIES" --argjson ca "$nowms" '
  {fields:{
    providers:{arrayValue:{values:($p | map({mapValue:{fields:{
      id:{stringValue:.id}, kind:{stringValue:.kind}, host:{stringValue:.host},
      status:{stringValue:.status}, checkedAt:{integerValue:(.checkedAt|tostring)},
      copies:{integerValue:(.copies|tostring)}}}}))}},
    minCopies:{integerValue:$mc}, summary:{stringValue:$sum}, updatedAt:{integerValue:($ca|tostring)}}}')"
fspatch "config/storage" "$storage_doc" && echo "config/storage written" || echo "config/storage write failed"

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

echo "health check done. summary=$summary alerts=${#alerts[@]}"
exit 0   # degraded state is reported via config/alerts, not a red workflow
