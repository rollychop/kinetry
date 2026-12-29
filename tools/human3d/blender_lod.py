"""Blender (headless) decimation for the body LODs: Decimate (collapse, X symmetry, UVs kept). CI only.

blender -b --factory-startup --python-exit-code 1 -P blender_lod.py -- --in rest.obj --tris 16000 --out lod0.obj \
    [--protect protect.json] [--lod N]

--protect (v2, M1 finding 3): spheres [x, y, z, r0, r1] in our frame (+Y up, faces +Z) where the mesh keeps its
full resolution: a vertex group of weight 0.05 inside r0, rising to 1 at r1 (1 = decimated freely). Blender's
collapse adds length * (2 - w1 - w2) * factor to an edge's cost (bmesh_decimate_collapse.cc), so the elbows keep
their rings: at 145 deg the outer elbow is strongly curved, and a decimated straight-arm elbow cut it with flat
facets (outer radius 0.75-0.85 on v1's LOD0 while every vertex was within 1.4 mm of the full mesh).
v3: a sphere may carry a 6th value, the last LOD index it applies to (--lod, default 0).
"""
import json
import sys

import bpy

argv = sys.argv[sys.argv.index("--") + 1:]
src = argv[argv.index("--in") + 1]
dst = argv[argv.index("--out") + 1]
target = int(argv[argv.index("--tris") + 1])
protect = json.load(open(argv[argv.index("--protect") + 1])) if "--protect" in argv else []
lod = int(argv[argv.index("--lod") + 1]) if "--lod" in argv else 0
protect = [s[:5] for s in protect if len(s) == 5 or lod <= s[5]]
FACTOR = 1.0

bpy.ops.wm.read_factory_settings(use_empty=True)
bpy.ops.wm.obj_import(filepath=src, forward_axis="NEGATIVE_Z", up_axis="Y")
o = bpy.context.selected_objects[0]
bpy.context.view_layer.objects.active = o
tris0 = sum(len(p.vertices) - 2 for p in o.data.polygons)
m = o.modifiers.new("lod", "DECIMATE")
m.decimate_type = "COLLAPSE"
m.ratio = min(1.0, target / tris0)
m.use_symmetry = True
m.symmetry_axis = "X"
m.use_collapse_triangulate = True
if protect:
    # our-frame positions straight from the OBJ (the importer keeps the vertex order; its axis conversion may live
    # in the mesh or the object, so the mesh's own coordinates aren't used)
    src_v = [tuple(float(t) for t in ln.split()[1:4]) for ln in open(src) if ln.startswith("v ")]
    if len(src_v) != len(o.data.vertices):
        raise SystemExit(f"protect: OBJ has {len(src_v)} vertices, Blender {len(o.data.vertices)}")
    g = o.vertex_groups.new(name="protect")
    kept = 0
    for v in o.data.vertices:
        x, y, z = src_v[v.index]
        w = 1.0
        for cx, cy, cz, r0, r1 in protect:
            d = ((x - cx) ** 2 + (y - cy) ** 2 + (z - cz) ** 2) ** 0.5
            t = min(max((d - r0) / (r1 - r0), 0.0), 1.0)
            w = min(w, 0.05 + 0.95 * t * t * (3 - 2 * t))
        kept += w < 0.5
        g.add([v.index], w, "REPLACE")
    m.vertex_group = "protect"
    m.vertex_group_factor = FACTOR
    print(f"LOD protect: {kept} vertices under weight 0.5 in {len(protect)} spheres")
bpy.ops.object.modifier_apply(modifier="lod")
bpy.ops.wm.obj_export(filepath=dst, export_selected_objects=True, export_uv=True, export_normals=False,
                      export_materials=False, forward_axis="NEGATIVE_Z", up_axis="Y", export_triangulated_mesh=True)
print(f"LOD: {tris0} -> {len(o.data.polygons)} tris")
