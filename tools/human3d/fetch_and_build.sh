#!/usr/bin/env bash
# Fetches every pinned input (inputs.lock.json + DIST/resolved.json from discover.py), checks the SHA-256s, sets up
# Blender, the GNM venv and EtcTool (etc2comp, Apache 2.0, pinned commit), builds both GNM bodies and runs the
# licence gate. The MakeHuman CC0 asset pack and the Poly Haven HDRI come from the human3d-inputs mirror release
# (GitHub only). CI only. MPFB is no longer used.
# Usage: fetch_and_build.sh DIST WORK   (cache: .h3d-cache; sources: /tmp/src; Blender: /tmp/blender; EtcTool:
#        /tmp/etc2comp/build/EtcTool/EtcTool)
set -e -o pipefail
DIST=$1; WORK=$2
H=$(cd "$(dirname "$0")" && pwd)
L=$H/inputs.lock.json
R=$DIST/resolved.json
MIRROR=https://github.com/rollychop/kinetry/releases/download/human3d-inputs
j() { python3 -I -c "import json,sys; d=json.load(open(sys.argv[1])); [d:=d[k] for k in sys.argv[2:]]; print(d)" "$@"; }
mkdir -p .h3d-cache /tmp/src "$WORK"
fetch_git() {  # name repo commit
  rm -rf "/tmp/src/$1" && git init -q "/tmp/src/$1" && git -C "/tmp/src/$1" remote add origin "$2"
  git -C "/tmp/src/$1" fetch -q --depth 1 origin "$3" && git -C "/tmp/src/$1" checkout -q FETCH_HEAD
  test "$(git -C "/tmp/src/$1" rev-parse HEAD)" = "$3"
}
fetch_git gnm "$(j "$L" gnmCode repo)" "$(j "$L" gnmCode commit)"
fetch_git etc2comp "$(j "$L" etc2comp repo)" "$(j "$L" etc2comp commit)"
# GNM Body v4 weights (Hugging Face, Apache 2.0) against the pinned SHA-256; the mirror first
MSHA=$(j "$L" gnmModel sha256)
[ -f .h3d-cache/gnm_body.npz ] || curl -fsSL --retry 3 -o .h3d-cache/gnm_body.npz "$MIRROR/gnm_body.npz" \
  || curl -fsSL --retry 3 -o .h3d-cache/gnm_body.npz "$(j "$R" gnmModel url)"
echo "$MSHA  .h3d-cache/gnm_body.npz" | sha256sum -c -
CARD=$(j "$R" gnmModel card)
curl -fsSL --retry 3 -o "$DIST/gnm-model-card.md" "$MIRROR/gnm-model-card.md" \
  || curl -fsSL --retry 3 -o "$DIST/gnm-model-card.md" "$CARD" \
  || curl -fsSL --retry 3 -o "$DIST/gnm-model-card.md" "${CARD/\/raw\//\/resolve\/}" \
  || { [ -s "$DIST/gnm-model-card.md" ] && echo "model card: Hugging Face refused; using the copy from the first build"; }
# the card the gate reads, by its pinned SHA-256 (M0 review #11)
echo "$(j "$L" gnmModel cardSha256)  $DIST/gnm-model-card.md" | sha256sum -c -
# MakeHuman system assets (CC0) and the studio HDRI (CC0) from the mirror, by pinned SHA-256
for key in mhSystemAssets hdri; do
  F=$(j "$L" $key file); S=$(j "$L" $key sha256)
  [ -n "$S" ] || { echo "$key is not pinned"; exit 1; }
  [ -f ".h3d-cache/$F" ] || curl -fsSL --retry 3 -o ".h3d-cache/$F" "$MIRROR/$F"
  echo "$S  .h3d-cache/$F" | sha256sum -c -
done
MHZ=.h3d-cache/$(j "$L" mhSystemAssets file)
rm -rf /tmp/src/mh && mkdir -p /tmp/src/mh
python3 -I -c "import json,sys; [print(m) for m in json.load(open(sys.argv[1]))['mhSystemAssets']['use']]" "$L" > "$WORK/mh-files.txt"
unzip -q -o "$MHZ" $(cat "$WORK/mh-files.txt") -d /tmp/src/mh
# Blender LTS against Blender's own .sha256 (and the pin, once set)
BF=$(j "$R" blender file); BSHA=$(j "$R" blender sha256)
[ -f .h3d-cache/$BF ] || curl -fsSL --retry 3 -o .h3d-cache/$BF "$(j "$R" blender url)"
echo "$BSHA  .h3d-cache/$BF" | sha256sum -c -
rm -rf /tmp/blender && mkdir -p /tmp/blender && tar -xJf .h3d-cache/$BF -C /tmp/blender --strip-components 1
/tmp/blender/blender --version | head -3 > "$DIST/blender-version.txt"
cat "$DIST/blender-version.txt"
# EtcTool (ETC2 encoder, KTX container), Release build; its LICENSE (Apache 2.0) by pinned SHA-256
echo "$(j "$L" etc2comp licenseSha256)  /tmp/src/etc2comp/LICENSE" | sha256sum -c -
cmake -S /tmp/src/etc2comp -B /tmp/etc2comp/build -DCMAKE_BUILD_TYPE=Release -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
  -DCMAKE_CXX_FLAGS="-O2 -ffp-contract=off -w" > "$DIST/etc2comp-cmake.log" 2>&1 \
  || { tail -30 "$DIST/etc2comp-cmake.log"; exit 1; }
cmake --build /tmp/etc2comp/build --target EtcTool -j 4 > "$DIST/etc2comp-build.log" 2>&1 \
  || { tail -40 "$DIST/etc2comp-build.log"; exit 1; }
test -x /tmp/etc2comp/build/EtcTool/EtcTool
# Python for GNM (numpy backend imports only)
python -m venv /tmp/venv-gnm
/tmp/venv-gnm/bin/pip install -q --require-hashes -r "$H/requirements-gnm.lock"
/tmp/venv-gnm/bin/pip freeze > "$DIST/freeze-gnm.txt"
P=/tmp/venv-gnm/bin/python
for s in f m; do
  $P -I "$H/gnm_body.py" --gnm-src /tmp/src/gnm --model .h3d-cache/gnm_body.npz --sex $s --out "$WORK/gnm-$s.npz" --looks "$DIST/looks-gnm-$s.json"
done 2>&1 | tee "$DIST/bodies.log"
HD=$(j "$L" hdri file)
$P -I "$H/gate.py" --mh-zip "$MHZ" --mh-files "$WORK/mh-files.txt" --gnm /tmp/src/gnm \
  --gnm-card "$DIST/gnm-model-card.md" --extra "polyhaven/$HD=.h3d-cache/$HD=$(j "$L" hdri licence)=pinned SHA, polyhaven.com/license" \
  --extra "etc2comp/LICENSE=/tmp/src/etc2comp/LICENSE=Apache-2.0=tool at a pinned commit; its output only" \
  --out "$DIST/gate.json" 2>&1 | tee "$DIST/gate.log"
