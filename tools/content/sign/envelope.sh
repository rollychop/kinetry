#!/usr/bin/env bash
# Signs a content index payload with ES256 (ECDSA P-256, SHA-256) and prints the envelope the app verifies
# (reviews/3d-packs-plan.md §3.1). The payload bytes are signed exactly as they are; nothing here parses them.
#   bash envelope.sh <payload.json> <kid> <private-key.pem> <public-key.pem> > index.json
# The signature is checked against the public key (the one the app pins, tools/content/keys/<kid>.pub.pem) before
# anything is printed, so a secret that doesn't match the app's key never produces an index. Needs only openssl,
# base64 and printf (no Gradle, pip or Python), so it can run in the publish workflow's signing job.
set -euo pipefail
payload=$1 kid=$2 key=$3 pub=$4
[[ "$kid" =~ ^k[0-9]{1,3}$ ]] || { echo "envelope.sh: kid must look like k1" >&2; exit 2; }
[ -s "$payload" ] || { echo "envelope.sh: empty payload" >&2; exit 2; }
[ "$(stat -c %s "$payload")" -le 393216 ] || { echo "envelope.sh: payload over 384 KiB" >&2; exit 2; }
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
openssl dgst -sha256 -sign "$key" -out "$tmp/sig.der" "$payload"
openssl dgst -sha256 -verify "$pub" -signature "$tmp/sig.der" "$payload" >/dev/null \
  || { echo "envelope.sh: the signature does not verify with $pub (wrong key?)" >&2; exit 3; }
printf '{"v":1,"kid":"%s","alg":"ES256","payload":"%s","sig":"%s"}\n' \
  "$kid" "$(base64 -w0 "$payload")" "$(base64 -w0 "$tmp/sig.der")"
