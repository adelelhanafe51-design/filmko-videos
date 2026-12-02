#!/usr/bin/env bash
# keycheck.sh - read-only diagnostic for the video encryption key pair.
# Answers, with facts and without printing any secret:
#   - what secrets/enc holds (format, type, bits, public fingerprint)
#   - what the committed flk-pub.pem is (fingerprint)
#   - whether the two actually form a pair: a random 32-byte value is encrypted
#     with the committed public key and decrypted with the stored private key,
#     and the bytes are compared (a real round trip, not a fingerprint compare)
#   - whether a real wrapped key from the release ($ID.key) opens with the stored
#     private key, and what it yields
# Env: FIREBASE_SA, SEAL_KEY, GH_TOKEN, REPO, ID (optional)
set -uo pipefail
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
ID="${ID:-}"
say() { printf '%s\n' "$*"; }

# ---- firestore auth (same as publish_ext.sh) ----
SA="${FIREBASE_SA:?service account json required}"
sa_email="$(printf '%s' "$SA" | jq -r .client_email)"
sa_key="$(printf '%s' "$SA" | jq -r .private_key)"
PROJECT="${FIREBASE_PROJECT:-$(printf '%s' "$SA" | jq -r .project_id)}"
now="$(date +%s)"
b64() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }
hdr="$(printf '{"alg":"RS256","typ":"JWT"}' | b64)"
pay="$(printf '{"iss":"%s","scope":"https://www.googleapis.com/auth/datastore","aud":"https://oauth2.googleapis.com/token","iat":%s,"exp":%s}' "$sa_email" "$now" "$((now+3600))" | b64)"
printf '%s' "$sa_key" > /tmp/kc_sa.pem
sig="$(printf '%s.%s' "$hdr" "$pay" | openssl dgst -sha256 -sign /tmp/kc_sa.pem | b64)"
rm -f /tmp/kc_sa.pem
TOKEN="$(curl -sf -X POST https://oauth2.googleapis.com/token \
  -d "grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&assertion=$hdr.$pay.$sig" | jq -r .access_token)"
[ -n "$TOKEN" ] && [ "$TOKEN" != "null" ] || { say "FAIL: firebase auth"; exit 1; }
FS="https://firestore.googleapis.com/v1/projects/$PROJECT/databases/(default)/documents"

. "$SCRIPT_DIR/ext_lib.sh"

say "== secrets/enc =="
curl -sf -H "Authorization: Bearer $TOKEN" "$FS/secrets/enc" > /tmp/kc_enc.json || { say "FAIL: cannot read secrets/enc"; exit 1; }
say "fields: $(jq -r '.fields | keys_unsorted | join(",")' /tmp/kc_enc.json)"
say "has _c: $(jq -r 'if .fields._c.stringValue then "yes (" + ((.fields._c.stringValue|length)|tostring) + " chars)" else "no" end' /tmp/kc_enc.json)"

enc_val="$(secrets_key "secrets/enc" < /tmp/kc_enc.json)"
kc=$?
if [ $kc -ne 0 ] || [ -z "$enc_val" ]; then say "FAIL: cannot unseal secrets/enc (secrets_key exit $kc)"; exit 1; fi
say "unsealed value length: ${#enc_val}"
printf '%s' "$enc_val" > /tmp/kc_val.txt
# the value may be base64 DER or a PEM
if printf '%s' "$enc_val" | grep -q "BEGIN"; then
  printf '%s' "$enc_val" > /tmp/kc_priv.pem; say "value looks like PEM"
else
  if base64 -d /tmp/kc_val.txt > /tmp/kc_val.bin 2>/dev/null && openssl pkey -inform DER -in /tmp/kc_val.bin -out /tmp/kc_priv.pem 2>/dev/null; then
    say "value is base64 of DER ($(wc -c < /tmp/kc_val.bin) bytes)"
  else
    say "FAIL: value is neither PEM nor base64 DER"
    head -c 40 /tmp/kc_val.txt | od -c | head -3
    exit 1
  fi
fi
say "stored private key: $(openssl pkey -in /tmp/kc_priv.pem -text -noout 2>/dev/null | head -1)"
openssl pkey -in /tmp/kc_priv.pem -pubout -outform DER -out /tmp/kc_priv_pub.der 2>/dev/null \
  && say "stored private key public half: SPKI $(wc -c < /tmp/kc_priv_pub.der) bytes, sha256 $(sha256sum /tmp/kc_priv_pub.der | cut -c1-32)" \
  || say "FAIL: cannot derive a public key from the stored private key"

say "== committed flk-pub.pem =="
if [ -f flk-pub.pem ]; then
  openssl pkey -pubin -in flk-pub.pem -outform DER -out /tmp/kc_pub.der 2>/dev/null \
    && say "flk-pub.pem: SPKI $(wc -c < /tmp/kc_pub.der) bytes, sha256 $(sha256sum /tmp/kc_pub.der | cut -c1-32)" \
    || say "FAIL: flk-pub.pem does not parse"
  say "flk-pub.pem head: $(head -1 flk-pub.pem)"
else
  say "FAIL: flk-pub.pem missing"
fi
if cmp -s /tmp/kc_pub.der /tmp/kc_priv_pub.der; then say "fingerprints: SAME"; else say "fingerprints: DIFFERENT"; fi

say "== functional pair test (encrypt with flk-pub.pem, decrypt with secrets/enc) =="
head -c 32 /dev/urandom > /tmp/kc_rand.bin
if openssl pkeyutl -encrypt -pubin -inkey flk-pub.pem \
     -pkeyopt rsa_padding_mode:oaep -pkeyopt rsa_oaep_md:sha256 -pkeyopt rsa_mgf1_md:sha256 \
     -in /tmp/kc_rand.bin -out /tmp/kc_rand.enc 2>/tmp/kc_err1; then
  if openssl pkeyutl -decrypt -inkey /tmp/kc_priv.pem \
       -pkeyopt rsa_padding_mode:oaep -pkeyopt rsa_oaep_md:sha256 -pkeyopt rsa_mgf1_md:sha256 \
       -in /tmp/kc_rand.enc -out /tmp/kc_rand.dec 2>/tmp/kc_err2; then
    if cmp -s /tmp/kc_rand.bin /tmp/kc_rand.dec; then say "ROUND TRIP: MATCH - flk-pub.pem and secrets/enc are a pair"; else say "ROUND TRIP: NO MATCH - decrypted bytes differ"; fi
  else
    say "ROUND TRIP: NO MATCH - the stored private key cannot decrypt what flk-pub.pem encrypts ($(head -c 160 /tmp/kc_err2 | tr -d '\r\n'))"
  fi
else
  say "ROUND TRIP: could not encrypt with flk-pub.pem ($(head -c 160 /tmp/kc_err1 | tr -d '\r\n'))"
fi

say "== a real wrapped key from the release =="
if [ -n "$ID" ]; then
  rm -rf /tmp/kc_rel && mkdir -p /tmp/kc_rel
  if gh release download "v-$ID" -R "${REPO:-$GITHUB_REPOSITORY}" -p "$ID.key" -D /tmp/kc_rel --clobber >/dev/null 2>&1; then
    say "$ID.key: $(wc -c < "/tmp/kc_rel/$ID.key") bytes of base64"
    if base64 -d "/tmp/kc_rel/$ID.key" 2>/dev/null | openssl pkeyutl -decrypt -inkey /tmp/kc_priv.pem \
         -pkeyopt rsa_padding_mode:oaep -pkeyopt rsa_oaep_md:sha256 -out /tmp/kc_k.bin 2>/tmp/kc_err3; then
      say "unwrap: OK, $(wc -c < /tmp/kc_k.bin) bytes"
    else
      say "unwrap: FAILED ($(head -c 160 /tmp/kc_err3 | tr -d '\r\n'))"
    fi
  else
    say "FAIL: could not download v-$ID/$ID.key"
  fi
else
  say "skipped (no ID given)"
fi
say "== done =="
