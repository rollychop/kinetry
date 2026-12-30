#!/usr/bin/env bash
# Fails unless <seq> is above the seq of every live content index, both channels (reviews/3d-packs-p0-review.md
# R-W2). Run right before the upload: a publish that raced another one, or picked its seq from a stale view, never
# replaces the live index with one at or below it. The seq is read from the envelope's payload without checking the
# signature (only ever used to refuse). Needs gh, jq and base64.
#   bash above_live.sh <owner/repo> <seq>
set -euo pipefail
repo=$1 seq=$2
[[ "$seq" =~ ^[1-9][0-9]{0,15}$ ]] || { echo "above_live.sh: bad seq" >&2; exit 2; }
dir=$(mktemp -d)
trap 'rm -rf "$dir"' EXIT
bash "$(dirname "$0")/published.sh" "$repo" "$dir" >&2
live=0
for f in "$dir/index.json" "$dir/index-beta.json"; do
  [ -f "$f" ] || continue
  s=$(jq -er '.payload' "$f" | base64 -d | jq -er '.seq | select(type == "number" and . >= 1 and . == floor and . <= 9007199254740992)') \
    || { echo "above_live.sh: can't read the seq of the live $(basename "$f")" >&2; exit 1; }
  if [ "$s" -gt "$live" ]; then live=$s; fi
done
if [ "$seq" -le "$live" ]; then
  echo "::error::seq $seq is not above the live seq $live: nothing uploaded, run the publish again" >&2
  exit 1
fi
echo "seq $seq is above the live seq $live"
