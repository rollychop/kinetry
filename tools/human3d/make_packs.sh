#!/usr/bin/env bash
# Packs both bodies of the picked source (inputs.lock.json "pick"): rest OBJ -> Blender Decimate (1 thread) LOD0/LOD1
# -> pack.py. Usage: make_packs.sh BLENDER PYTHON WORK OUT
set -e -o pipefail
B=$1; P=$2; WORK=$3; OUT=$4
H=$(cd "$(dirname "$0")" && pwd)
PICK=$(python3 -I -c "import json,sys; print(json.load(open(sys.argv[1])).get('pick',''))" "$H/inputs.lock.json")
if [ -z "$PICK" ]; then echo "No pick in inputs.lock.json yet: packs not built."; exit 0; fi
mkdir -p "$OUT"
LIC=()
if [ "$PICK" = gnm ]; then LIC=(--licence LICENSE-Apache-2.0.txt=/tmp/src/gnm/LICENSE); fi
for s in f m; do
  $P -I "$H/pack.py" --body "$WORK/$PICK-$s.npz" --write-rest-obj "$WORK/$PICK-$s-rest.obj"
  for lod in 0 1; do
    T=$([ $lod = 0 ] && echo 16000 || echo 8000)
    "$B" -b --factory-startup -t 1 --python-exit-code 1 -P "$H/blender_lod.py" -- --in "$WORK/$PICK-$s-rest.obj" \
      --tris $T --out "$WORK/$PICK-$s-lod$lod.obj" | grep -E "LOD|Error" || true
    test -s "$WORK/$PICK-$s-lod$lod.obj"
  done
  $P -I "$H/pack.py" --body "$WORK/$PICK-$s.npz" --lod0 "$WORK/$PICK-$s-lod0.obj" --lod1 "$WORK/$PICK-$s-lod1.obj" \
    --out "$OUT" --attribution "$H/ATTRIBUTION-$PICK.md" "${LIC[@]}"
done
