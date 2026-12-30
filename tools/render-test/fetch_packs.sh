#!/usr/bin/env bash
# The published body packs and studio probe for the golden renders: GitHub release assets only, each checked against
# its pinned SHA-256 in tools/human3d/human3d-manifest.json, then the bodies unzipped. Standard library Python only.
#   bash tools/render-test/fetch_packs.sh build/h3d-test
set -euo pipefail
OUT=${1:?out dir}
HERE=$(cd "$(dirname "$0")" && pwd)
mkdir -p "$OUT"
python3 -I - "$HERE/../human3d/human3d-manifest.json" > "$OUT/render-files.txt" <<'PYEOF'
import json, sys
m = json.load(open(sys.argv[1]))
for sx, b in sorted(m["bodies"].items()):
    print(b["zip"]["sha256"], b["zip"]["urls"][0])
print(m["probe"]["sha256"], m["probe"]["urls"][0])
PYEOF
while read -r sha url; do
  f="$OUT/$(basename "$url")"
  case "$url" in https://github.com/rollychop/kinetry/releases/download/*) ;; *) echo "refusing $url"; exit 1;; esac
  if ! echo "$sha  $f" | sha256sum -c --status 2>/dev/null; then
    curl -fsSL --retry 3 -o "$f.part" "$url"
    mv "$f.part" "$f"
  fi
  echo "$sha  $f" | sha256sum -c -
done < "$OUT/render-files.txt"
for sx in f m; do
  rm -rf "$OUT/body-$sx"; mkdir -p "$OUT/body-$sx"
  (cd "$OUT/body-$sx" && unzip -q "../body-$sx.zip")
done
# M4: the muscles packs (CC BY-SA 4.0), once tools/human3d/muscles3d-manifest.json pins them
MM="$HERE/../human3d/muscles3d-manifest.json"
if [ -f "$MM" ]; then
  python3 -I - "$MM" > "$OUT/muscles-files.txt" <<'PYEOF'
import json, sys
m = json.load(open(sys.argv[1]))
for sx, b in sorted(m["bodies"].items()):
    print(sx, b["zip"]["sha256"], b["zip"]["urls"][0])
PYEOF
  while read -r sx sha url; do
    f="$OUT/$(basename "$url")"
    case "$url" in https://github.com/rollychop/kinetry/releases/download/*) ;; *) echo "refusing $url"; exit 1;; esac
    if ! echo "$sha  $f" | sha256sum -c --status 2>/dev/null; then
      curl -fsSL --retry 3 -o "$f.part" "$url"
      mv "$f.part" "$f"
    fi
    echo "$sha  $f" | sha256sum -c -
    rm -rf "$OUT/muscles-$sx"; mkdir -p "$OUT/muscles-$sx"
    (cd "$OUT/muscles-$sx" && unzip -q "../$(basename "$url")")
  done < "$OUT/muscles-files.txt"
fi
echo ok > "$OUT/RENDER-READY"
