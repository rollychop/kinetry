#!/usr/bin/env bash
# Fetches the pinned Écorché files (tools/human3d/anatomy/inputs.lock.json) into OUT with their repo paths, checking
# every SHA-256: from our anatomy-inputs mirror release first (MIRROR_FIRST=0 skips it), else from the pinned commit
# on GitHub. With a second argument, also the published body packs the muscles are fitted to (fetch_test_packs.sh).
#   bash tools/human3d/anatomy/fetch_inputs.sh /tmp/eco build/h3d-test
set -euo pipefail
OUT=${1:?out dir}
BODIES=${2:-}
HERE=$(cd "$(dirname "$0")" && pwd)
L=$HERE/inputs.lock.json
MIRROR=https://github.com/rollychop/kinetry/releases/download/anatomy-inputs
REPO=$(python3 -I -c "import json,sys; print(json.load(open(sys.argv[1]))['ecorche']['repo'])" "$L")
COMMIT=$(python3 -I -c "import json,sys; print(json.load(open(sys.argv[1]))['ecorche']['commit'])" "$L")
case "$REPO" in https://github.com/*) ;; *) echo "refusing $REPO"; exit 1;; esac
RAW=${REPO/https:\/\/github.com/https:\/\/raw.githubusercontent.com}/$COMMIT
mirror_name() {
  case "$1" in
    model/*) basename "$1";;
    LICENSE.md) echo ecorche-LICENSE.md;;
    ATTRIBUTION.md) echo ecorche-ATTRIBUTION.md;;
    LICENSES/CC-BY-SA-4.0.txt) echo LICENSES-CC-BY-SA-4.0.txt;;
  esac
}
python3 -I -c "import json,sys; [print(k, v) for k, v in json.load(open(sys.argv[1]))['ecorche']['files'].items()]" "$L" |
while read -r rel sha; do
  f="$OUT/$rel"
  mkdir -p "$(dirname "$f")"
  if [ "${MIRROR_FIRST:-1}" != 0 ] && curl -fsSL --retry 3 -o "$f.part" "$MIRROR/$(mirror_name "$rel")" && echo "$sha  $f.part" | sha256sum -c --status; then
    mv "$f.part" "$f"; echo "mirror  $rel"
  else
    curl -fsSL --retry 3 -o "$f.part" "$RAW/$rel"
    mv "$f.part" "$f"; echo "github  $rel"
  fi
  echo "$sha  $f" | sha256sum -c -
done
if [ -n "$BODIES" ]; then
  python -m pip install -q --require-hashes -r "$HERE/../requirements-test.lock"
  PYTHON=python bash "$HERE/../fetch_test_packs.sh" "$BODIES"
fi
