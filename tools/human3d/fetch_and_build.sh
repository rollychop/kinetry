#!/usr/bin/env bash
# Fetches every pinned input (inputs.lock.json + DIST/resolved.json from discover.py), checks the SHA-256s, sets up
# Blender and the GNM venv, builds the four bodies and runs the licence gate. CI only.
# Usage: fetch_and_build.sh DIST WORK      (cache dir: .h3d-cache; sources: /tmp/src; Blender: /tmp/blender)
set -e -o pipefail
DIST=$1; WORK=$2
H=$(cd "$(dirname "$0")" && pwd)
L=$H/inputs.lock.json
R=$DIST/resolved.json
j() { python3 -I -c "import json,sys; d=json.load(open(sys.argv[1])); [d:=d[k] for k in sys.argv[2:]]; print(d)" "$@"; }
mkdir -p .h3d-cache /tmp/src "$WORK"
for name in gnm mpfb; do
  key=$([ $name = gnm ] && echo gnmCode || echo mpfb)
  REPO=$(j "$L" $key repo); COMMIT=$(j "$L" $key commit)
  rm -rf /tmp/src/$name && git init -q /tmp/src/$name && git -C /tmp/src/$name remote add origin "$REPO"
  if [ $name = mpfb ]; then git -C /tmp/src/$name sparse-checkout set src/mpfb/data; fi
  git -C /tmp/src/$name fetch -q --depth 1 origin "$COMMIT" && git -C /tmp/src/$name checkout -q FETCH_HEAD
  test "$(git -C /tmp/src/$name rev-parse HEAD)" = "$COMMIT"
done
# GNM Body v4 weights (Hugging Face, Apache 2.0) against the pinned SHA-256
MSHA=$(j "$L" gnmModel sha256)
[ -f .h3d-cache/gnm_body.npz ] || curl -fsSL --retry 3 -o .h3d-cache/gnm_body.npz "$(j "$R" gnmModel url)"
echo "$MSHA  .h3d-cache/gnm_body.npz" | sha256sum -c -
CARD=$(j "$R" gnmModel card)
curl -fsSL --retry 3 -o "$DIST/gnm-model-card.md" "$CARD" || curl -fsSL --retry 3 -o "$DIST/gnm-model-card.md" "${CARD/\/raw\//\/resolve\/}" \
  || { [ -s "$DIST/gnm-model-card.md" ] && echo "model card: Hugging Face refused; using the copy from the first build"; }
# Blender LTS against Blender's own .sha256 (and the pin, once set)
BF=$(j "$R" blender file); BSHA=$(j "$R" blender sha256)
[ -f .h3d-cache/$BF ] || curl -fsSL --retry 3 -o .h3d-cache/$BF "$(j "$R" blender url)"
echo "$BSHA  .h3d-cache/$BF" | sha256sum -c -
rm -rf /tmp/blender && mkdir -p /tmp/blender && tar -xJf .h3d-cache/$BF -C /tmp/blender --strip-components 1
/tmp/blender/blender --version | head -3 > "$DIST/blender-version.txt"
cat "$DIST/blender-version.txt"
# Python for GNM (numpy backend imports only)
python -m venv /tmp/venv-gnm
/tmp/venv-gnm/bin/pip install -q -r "$H/requirements-gnm.txt"
/tmp/venv-gnm/bin/pip freeze > "$DIST/freeze-gnm.txt"
P=/tmp/venv-gnm/bin/python
rm -f "$WORK/mpfb-files.txt"
for s in f m; do
  $P -I "$H/mpfb_body.py" --data /tmp/src/mpfb/src/mpfb/data --sex $s --out "$WORK/mpfb-$s.npz" --files-out "$WORK/mpfb-files.txt"
  $P -I "$H/gnm_body.py" --gnm-src /tmp/src/gnm --model .h3d-cache/gnm_body.npz --sex $s --out "$WORK/gnm-$s.npz" --looks "$DIST/looks-gnm-$s.json"
done 2>&1 | tee "$DIST/bodies.log"
sort -u "$WORK/mpfb-files.txt" > "$WORK/mpfb-files-u.txt"
$P -I "$H/gate.py" --mpfb /tmp/src/mpfb --files "$WORK/mpfb-files-u.txt" --gnm /tmp/src/gnm \
  --gnm-card "$DIST/gnm-model-card.md" --out "$DIST/gate.json" 2>&1 | tee "$DIST/gate.log"
