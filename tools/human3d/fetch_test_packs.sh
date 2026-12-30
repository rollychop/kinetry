#!/usr/bin/env bash
# Downloads the published human3d packs the app's JVM tests read (M1 parity and deformation checks), checks every
# file against the pinned SHA-256 in human3d-manifest.json, unzips the bodies and writes the reference runtime's
# output (runtime_fixture.py, numpy). CI and local runs; GitHub release downloads only.
#   bash tools/human3d/fetch_test_packs.sh build/h3d-test
set -euo pipefail
OUT=${1:?out dir}
HERE=$(cd "$(dirname "$0")" && pwd)
PY=${PYTHON:-python3}
mkdir -p "$OUT"
"$PY" -I - "$HERE/human3d-manifest.json" > "$OUT/files.txt" <<'PYEOF'
import json, sys
m = json.load(open(sys.argv[1]))
for sx, b in sorted(m["bodies"].items()):
    print(b["zip"]["sha256"], b["zip"]["urls"][0])
    fx = b["lods"][0]["fixtures"]
    print(fx["sha256"], fx["urls"][0])
# the studio light, for the M2 renderer's tests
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
done < "$OUT/files.txt"
for sx in f m; do
  rm -rf "$OUT/body-$sx"
  mkdir -p "$OUT/body-$sx"
  (cd "$OUT/body-$sx" && unzip -q "../body-$sx.zip")
  "$PY" -I "$HERE/runtime_fixture.py" --kmesh "$OUT/body-$sx/body-$sx-lod0.kmesh" --kfix "$OUT/body-$sx-lod0.kfix" \
    --out "$OUT/body-$sx-lod0.krt"
done
echo ok > "$OUT/READY"
