#!/usr/bin/env bash
# Packs both bodies of the picked source (inputs.lock.json "pick"): rest OBJ -> Blender Decimate (1 thread) LOD0/LOD1
# -> albedo bake (bake.py) -> ETC2 sRGB KTX with mips (EtcTool, 1 job) -> pack.py; then the studio probe (probe.py).
# Usage: make_packs.sh BLENDER PYTHON WORK OUT
set -e -o pipefail
B=$1; P=$2; WORK=$3; OUT=$4
H=$(cd "$(dirname "$0")" && pwd)
L=$H/inputs.lock.json
ETC=/tmp/etc2comp/build/EtcTool/EtcTool
PICK=$(python3 -I -c "import json,sys; print(json.load(open(sys.argv[1])).get('pick',''))" "$L")
if [ -z "$PICK" ]; then echo "No pick in inputs.lock.json yet: packs not built."; exit 0; fi
mkdir -p "$OUT"
LIC=()
if [ "$PICK" = gnm ]; then LIC=(--licence LICENSE-Apache-2.0.txt=/tmp/src/gnm/LICENSE); fi
SKIN_F=/tmp/src/mh/$(python3 -I -c "import json,sys; print([m for m in json.load(open(sys.argv[1]))['mhSystemAssets']['use'] if 'female' in m][0])" "$L")
SKIN_M=/tmp/src/mh/$(python3 -I -c "import json,sys; print([m for m in json.load(open(sys.argv[1]))['mhSystemAssets']['use'] if '_male' in m][0])" "$L")
for s in f m; do
  $P -I "$H/pack.py" --body "$WORK/$PICK-$s.npz" --write-rest-obj "$WORK/$PICK-$s-rest.obj" \
    --write-protect "$WORK/$PICK-$s-protect.json"
  for lod in 0 1; do
    T=$([ $lod = 0 ] && echo 22000 || echo 8000)   # v4: LOD0 22k (16k drew faceted thigh/shoulder outlines close up)
    "$B" -b --factory-startup -t 1 --python-exit-code 1 -P "$H/blender_lod.py" -- --in "$WORK/$PICK-$s-rest.obj" \
      --tris $T --lod $lod --protect "$WORK/$PICK-$s-protect.json" --out "$WORK/$PICK-$s-lod$lod.obj" | grep -E "LOD|Error" || true
    test -s "$WORK/$PICK-$s-lod$lod.obj"
  done
  SK=$([ $s = f ] && echo "$SKIN_F" || echo "$SKIN_M")
  PD="$WORK/parts-$s"
  [ -f "$PD/parts.npz" ] || $P -I "$H/parts.py" --body "$WORK/$PICK-$s.npz" --mh /tmp/src/mh --out "$PD"
  $P -I "$H/bake.py" --body "$WORK/$PICK-$s.npz" --skin "$SK" --size 1024 --out "$WORK/body-$s-albedo.png" \
    --json "$WORK/body-$s-bake.json" --masks "$WORK/body-$s-masks.png" --skin-mask "$WORK/body-$s-skinmask.png" \
    --mh /tmp/src/mh --parts "$PD/parts.npz" --normal "$WORK/body-$s-normal.png" \
    --ao "$WORK/body-$s-ao.png"
  # ETC2 KTX 1.1 with full mip chains (v4: the albedo at effort 100, the best block search, against ETC2 fringe on
  # cloth edges): albedo sRGB 1024, skin mask R11 (EAC) 1024 (v5, was 512), eyes sRGB 512, hair sRGB+alpha 512,
  # v3 normal map linear RGB 1024 (numeric error metric: the channels are vector parts, not colour), v4 AO R11 512.
  # v5: the albedo's error metric is numeric (plain RGB error) instead of rec709, which weighs luma over chroma and
  # so let a block straddling a garment edge shift its skin texels' hue (yellow/purple specks on the skin side).
  for t in "albedo SRGB8 11 $WORK/body-$s-albedo.png numeric 100" "skinmask R11 11 $WORK/body-$s-skinmask.png rec709 60" \
           "eyes SRGB8 10 $PD/eyes.png rec709 60" "hair SRGBA8 10 $PD/hair.png rec709 60" \
           "normal RGB8 11 $WORK/body-$s-normal.png numeric 60" "ao R11 10 $WORK/body-$s-ao.png rec709 60"; do
    set -- $t
    "$ETC" "$4" -format "$2" -effort "$6" -errormetric "$5" -mipmaps "$3" -j 1 -output "$OUT/body-$s-$1.ktx" \
      > "$WORK/etc-$s-$1.log" 2>&1 || { cat "$WORK/etc-$s-$1.log"; exit 1; }
    python3 -I -c "import sys; d=open(sys.argv[1],'rb').read(12); sys.exit(0 if d==bytes([0xAB,0x4B,0x54,0x58,0x20,0x31,0x31,0xBB,0x0D,0x0A,0x1A,0x0A]) else 'not KTX 1.1')" "$OUT/body-$s-$1.ktx"
  done
  cp "$WORK/body-$s-albedo.png" "$WORK/body-$s-skinmask.png" "$WORK/body-$s-normal.png" "$WORK/body-$s-ao.png" "$OUT/"
  $P -I "$H/pack.py" --body "$WORK/$PICK-$s.npz" --lod0 "$WORK/$PICK-$s-lod0.obj" --lod1 "$WORK/$PICK-$s-lod1.obj" \
    --out "$OUT" --attribution "$H/ATTRIBUTION-$PICK.md" "${LIC[@]}" --texture "albedo.ktx=$OUT/body-$s-albedo.ktx" \
    --texture "skinmask.ktx=$OUT/body-$s-skinmask.ktx" --texture "eyes.ktx=$OUT/body-$s-eyes.ktx" \
    --texture "hair.ktx=$OUT/body-$s-hair.ktx" --texture "normal.ktx=$OUT/body-$s-normal.ktx" --texture "ao.ktx=$OUT/body-$s-ao.ktx" --parts "$PD/parts.npz" --parts-json "$PD/parts.json" \
    --bake-json "$WORK/body-$s-bake.json"
done
$P -I "$H/probe.py" --hdr ".h3d-cache/$(python3 -I -c "import json,sys; print(json.load(open(sys.argv[1]))['hdri']['file'])" "$L")" \
  --out "$OUT/studio-probe.kprb" --json "$OUT/studio-probe.json" --preview "$WORK/studio-probe.ppm"
