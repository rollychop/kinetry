"""Blender (headless) decimation for the body LODs: Decimate (collapse, X symmetry, UVs kept). CI only.

blender -b --factory-startup --python-exit-code 1 -P blender_lod.py -- --in rest.obj --tris 16000 --out lod0.obj
"""
import sys

import bpy

argv = sys.argv[sys.argv.index("--") + 1:]
src = argv[argv.index("--in") + 1]
dst = argv[argv.index("--out") + 1]
target = int(argv[argv.index("--tris") + 1])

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
bpy.ops.object.modifier_apply(modifier="lod")
bpy.ops.wm.obj_export(filepath=dst, export_selected_objects=True, export_uv=True, export_normals=False,
                      export_materials=False, forward_axis="NEGATIVE_Z", up_axis="Y", export_triangulated_mesh=True)
print(f"LOD: {tris0} -> {len(o.data.polygons)} tris")
