#!/usr/bin/env bash
# Downloads the live signed content indexes (index.json, index-beta.json) of the content-index release into <dir>
# (reviews/3d-packs-p0-review.md R-W2). No release yet, or a release without one of the two files, is the normal
# "nothing published yet": that file is just absent. Any other failure (network, rate limit, auth, a 5xx, an asset
# listed twice) fails, so a publish never picks its seq from a partial view of what is live. REST only; needs gh
# (GH_TOKEN) and jq, nothing built or installed, so the signing job can run it too.
#   bash published.sh <owner/repo> <dir>
set -euo pipefail
repo=$1 dir=$2
[[ "$repo" =~ ^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$ ]] || { echo "published.sh: bad repo" >&2; exit 2; }
mkdir -p "$dir"
rm -f "$dir/index.json" "$dir/index-beta.json" "$dir/index.json.part" "$dir/index-beta.json.part"
err=$(mktemp)
trap 'rm -f "$err"' EXIT
if ! rel=$(gh api "repos/$repo/releases/tags/content-index" 2>"$err"); then
  if grep -q '(HTTP 404)' "$err"; then
    echo "no content-index release yet"
    exit 0
  fi
  cat "$err" >&2
  echo "published.sh: could not read the content-index release" >&2
  exit 1
fi
for name in index.json index-beta.json; do
  ids=$(jq -r --arg n "$name" '[.assets[] | select(.name == $n) | .id] | map(tostring) | join(" ")' <<<"$rel")
  if [ -z "$ids" ]; then
    echo "$name: not published"
    continue
  fi
  [[ "$ids" =~ ^[0-9]+$ ]] || { echo "published.sh: $name listed more than once" >&2; exit 1; }
  if ! gh api -H 'Accept: application/octet-stream' "repos/$repo/releases/assets/$ids" > "$dir/$name.part"; then
    rm -f "$dir/$name.part"
    echo "published.sh: could not download $name" >&2
    exit 1
  fi
  mv "$dir/$name.part" "$dir/$name"
  echo "$name: $(wc -c < "$dir/$name") bytes"
done
