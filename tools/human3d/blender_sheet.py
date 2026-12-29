"""Blender (headless, 4.5 LTS) look-sheet renderer for the M0a bake-off. CI only.

blender -b --factory-startup --python-exit-code 1 -P blender_sheet.py -- --shots work/gnm-f/shots.json \
    --out work/gnm-f/png [--samples 48] [--lod0 16000]

Every body is rendered in the same studio: a seamless cyclorama (floor curving into the backdrop), the pinned Poly
Haven studio HDRI as the world (--hdri, the same file the app's light probe comes from) plus a soft key, fill and
rim, the body's own albedo (--albedo, bake.py; plain skin shader without it), v2: the eyes (--eyes-tex) and hair
cards (--hair-tex, alpha) of parts.py. With --lod0 the front shot is also rendered after a Decimate (collapse) to that
many triangles, to judge faceting at full-body framing.
"""
import json
import math
import os
import sys

import bpy

argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []


def arg(name, default=None):
    return argv[argv.index(name) + 1] if name in argv else default


SHOTS = arg("--shots")
OUT = arg("--out")
SAMPLES = int(arg("--samples", "48"))
LOD0 = int(arg("--lod0", "0"))
RES = int(arg("--res", "640"))
ALBEDO = arg("--albedo")
NORMAL = arg("--normal")   # v3: tangent-space normal map (bake.py --normal), linear
HDRI = arg("--hdri")
os.makedirs(OUT, exist_ok=True)
spec = json.load(open(SHOTS))
base = os.path.dirname(SHOTS)

bpy.ops.wm.read_factory_settings(use_empty=True)
scene = bpy.context.scene
scene.render.engine = "CYCLES"
scene.cycles.device = "CPU"
scene.cycles.samples = SAMPLES
scene.cycles.transparent_max_bounces = 64  # stacked hair cards
scene.cycles.use_denoising = True
try:
    scene.cycles.denoiser = "OPENIMAGEDENOISE"
except TypeError:
    pass
scene.render.threads_mode = "AUTO"
scene.render.resolution_x = RES
scene.render.resolution_y = RES
scene.render.film_transparent = False
scene.view_settings.view_transform = "AgX" if "AgX" in [v.identifier for v in
                                                         scene.view_settings.bl_rna.properties["view_transform"].enum_items] else "Filmic"
scene.view_settings.look = "None"

world = bpy.data.worlds.new("studio")
scene.world = world
world.use_nodes = True
bg = world.node_tree.nodes["Background"]
if HDRI:
    env = world.node_tree.nodes.new("ShaderNodeTexEnvironment")
    env.image = bpy.data.images.load(HDRI)
    world.node_tree.links.new(env.outputs["Color"], bg.inputs["Color"])
    bg.inputs[1].default_value = 0.6
else:
    bg.inputs[0].default_value = (0.62, 0.63, 0.65, 1)
    bg.inputs[1].default_value = 0.22
LIGHT_SCALE = 0.6 if HDRI else 1.0


def mat_skin():
    m = bpy.data.materials.new("skin")
    m.use_nodes = True
    b = m.node_tree.nodes["Principled BSDF"]
    b.inputs["Base Color"].default_value = (0.56, 0.38, 0.29, 1)
    if ALBEDO:
        tex = m.node_tree.nodes.new("ShaderNodeTexImage")
        tex.image = bpy.data.images.load(ALBEDO)
        tex.interpolation = "Cubic"
        m.node_tree.links.new(tex.outputs["Color"], b.inputs["Base Color"])
    if NORMAL and os.path.exists(NORMAL):
        nt = m.node_tree.nodes.new("ShaderNodeTexImage")
        nt.image = bpy.data.images.load(NORMAL)
        nt.image.colorspace_settings.name = "Non-Color"
        nt.interpolation = "Linear"
        nm = m.node_tree.nodes.new("ShaderNodeNormalMap")
        nm.space = "TANGENT"
        nm.uv_map = "UVMap"
        m.node_tree.links.new(nt.outputs["Color"], nm.inputs["Color"])
        m.node_tree.links.new(nm.outputs["Normal"], b.inputs["Normal"])
    b.inputs["Roughness"].default_value = 0.55
    for key in ("Subsurface Weight", "Subsurface"):
        if key in b.inputs:
            b.inputs[key].default_value = 0.2
    if "Subsurface Radius" in b.inputs:
        b.inputs["Subsurface Radius"].default_value = (1.0, 0.45, 0.3)
    if "Subsurface Scale" in b.inputs:
        b.inputs["Subsurface Scale"].default_value = 0.004 if ALBEDO else 0.008
    return m


def mat_plain(name, rgb, rough):
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    b = m.node_tree.nodes["Principled BSDF"]
    b.inputs["Base Color"].default_value = (*rgb, 1)
    b.inputs["Roughness"].default_value = rough
    return m


def mat_tex(name, png, rough, alpha=False):
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    b = m.node_tree.nodes["Principled BSDF"]
    b.inputs["Roughness"].default_value = rough
    if png and os.path.exists(png):
        tex = m.node_tree.nodes.new("ShaderNodeTexImage")
        tex.image = bpy.data.images.load(png)
        tex.interpolation = "Cubic"
        m.node_tree.links.new(tex.outputs["Color"], b.inputs["Base Color"])
        if alpha:
            tex.image.alpha_mode = "STRAIGHT"
            m.node_tree.links.new(tex.outputs["Alpha"], b.inputs["Alpha"])
    if alpha:
        for attr, val in (("blend_method", "HASHED"), ("surface_render_method", "DITHERED")):
            if hasattr(m, attr):
                try:
                    setattr(m, attr, val)
                except TypeError:
                    pass
    if "Coat Weight" in b.inputs and not alpha:
        b.inputs["Coat Weight"].default_value = 0.6
        b.inputs["Coat Roughness"].default_value = 0.03
    return m


SKIN = mat_skin()
EYES_PNG = arg("--eyes-tex")
HAIR_PNG = arg("--hair-tex")
EYE = mat_tex("eye", EYES_PNG, 0.25) if EYES_PNG else mat_plain("eye", (0.08, 0.06, 0.05), 0.15)
HAIR = mat_tex("hair", HAIR_PNG, 0.72, alpha=True)
if "Specular IOR Level" in HAIR.node_tree.nodes["Principled BSDF"].inputs:
    HAIR.node_tree.nodes["Principled BSDF"].inputs["Specular IOR Level"].default_value = 0.25  # flat cards: no plate sheen
CYC = mat_plain("cyclorama", (0.55, 0.56, 0.58), 0.9)

# Cyclorama: a round studio bowl (flat floor curving up into a wall), so every yaw sees a seamless backdrop.
verts, faces = [], []
R0, RC, HW, SEG = 5.0, 1.5, 8.0, 72
prof = [(R0 * i / 8, 0.0) for i in range(0, 9)]
prof += [(R0 + RC * math.sin(math.pi / 2 * i / 12), RC - RC * math.cos(math.pi / 2 * i / 12)) for i in range(1, 13)]
prof += [(R0 + RC, RC + HW * i / 6) for i in range(1, 7)]
n = len(prof)
for k in range(SEG):
    a = 2 * math.pi * k / SEG
    for r, z in prof:
        verts.append((r * math.cos(a), r * math.sin(a), z))
for k in range(SEG):
    k2 = (k + 1) % SEG
    for i in range(n - 1):
        faces.append((k * n + i, k * n + i + 1, k2 * n + i + 1, k2 * n + i))
me = bpy.data.meshes.new("cyc")
me.from_pydata(verts, [], faces)
cyc = bpy.data.objects.new("cyc", me)
scene.collection.objects.link(cyc)
cyc.data.materials.append(CYC)
for p in cyc.data.polygons:
    p.use_smooth = True


def light(name, kind, loc, energy, size, rot):
    ld = bpy.data.lights.new(name, kind)
    ld.energy = energy
    if kind == "AREA":
        ld.size = size
    o = bpy.data.objects.new(name, ld)
    o.location = loc
    o.rotation_euler = rot
    scene.collection.objects.link(o)
    return o


light("key", "AREA", (2.2, 2.6, 3.2), 380 * LIGHT_SCALE, 2.0, (math.radians(50), 0, math.radians(140)))
light("fill", "AREA", (-3.0, 1.5, 1.8), 90 * LIGHT_SCALE, 3.0, (math.radians(70), 0, math.radians(-120)))
light("rim", "AREA", (0.5, -3.0, 2.8), 220 * LIGHT_SCALE, 1.5, (math.radians(-50), 0, math.radians(10)))

cam_data = bpy.data.cameras.new("cam")
cam = bpy.data.objects.new("cam", cam_data)
scene.collection.objects.link(cam)
scene.camera = cam


def ours_to_blender(p):
    x, y, z = p
    return (x, -z, y)


def place_camera(target, yaw_deg, dist, lens, elev_deg):
    yaw, el = math.radians(yaw_deg), math.radians(elev_deg)
    tx, ty, tz = target
    # our frame: the body faces +Z; yaw 0 = in front, 90 = the body's left side
    px = tx + dist * math.cos(el) * math.sin(yaw)
    pz = tz + dist * math.cos(el) * math.cos(yaw)
    py = ty + dist * math.sin(el)
    cam.location = ours_to_blender((px, py, pz))
    t = ours_to_blender(target)
    d = (t[0] - cam.location[0], t[1] - cam.location[1], t[2] - cam.location[2])
    import mathutils
    cam.rotation_euler = mathutils.Vector(d).to_track_quat("-Z", "Y").to_euler()
    cam_data.lens = lens
    cam_data.clip_start = 0.02


def load(path, mat):
    before = set(bpy.data.objects)
    # OBJ texture coordinates come in as the "UVMap" layer
    bpy.ops.wm.obj_import(filepath=path, forward_axis="NEGATIVE_Z", up_axis="Y")
    objs = [o for o in bpy.data.objects if o not in before]
    for o in objs:
        o.data.materials.clear()
        o.data.materials.append(mat)
        for p in o.data.polygons:
            p.use_smooth = True
    return objs


report = {"body": spec["body"], "renders": []}
cache = {}
for s in spec["shots"]:
    for o in list(scene.collection.objects):
        if o.get("body_part"):
            bpy.data.objects.remove(o, do_unlink=True)
    objs = load(os.path.join(base, "shots", s["mesh"]), SKIN)
    if s.get("eyes") and os.path.exists(os.path.join(base, "shots", s["eyes"])):
        objs += load(os.path.join(base, "shots", s["eyes"]), EYE)
    if s.get("hair") and os.path.exists(os.path.join(base, "shots", s["hair"])):
        objs += load(os.path.join(base, "shots", s["hair"]), HAIR)
    for o in objs:
        o["body_part"] = 1
    place_camera(s["target"], s["yaw"], s["dist"], s["lens"], s.get("elev", 0))
    scene.render.filepath = os.path.join(OUT, f"{s['id']}.png")
    bpy.ops.render.render(write_still=True)
    report["renders"].append({"id": s["id"], "label": s["label"], "file": f"{s['id']}.png"})
    if LOD0 and s["id"] == "front":
        body = objs[0]
        tris0 = sum(len(p.vertices) - 2 for p in body.data.polygons)
        mod = body.modifiers.new("lod0", "DECIMATE")
        mod.decimate_type = "COLLAPSE"
        mod.ratio = min(1.0, LOD0 / max(tris0, 1))
        mod.use_collapse_triangulate = True
        dg = bpy.context.evaluated_depsgraph_get()
        tris1 = len(body.evaluated_get(dg).data.polygons)
        place_camera(s["target"], s["yaw"], s["dist"], s["lens"], 0)
        scene.render.filepath = os.path.join(OUT, "front_lod0.png")
        bpy.ops.render.render(write_still=True)
        report["renders"].append({"id": "front_lod0", "label": f"front, LOD0 {tris1} tris (from {tris0})",
                                  "file": "front_lod0.png"})
        report["lod0"] = {"from_tris": tris0, "tris": tris1}
        place_camera(s["target"], 0, 1.0, 70, 0)
        head_t = [s["target"][0], s["target"][1] * 1.85, 0.0]
        place_camera(head_t, 30, 0.8, 70, 0)
        scene.render.filepath = os.path.join(OUT, "face_lod0.png")
        bpy.ops.render.render(write_still=True)
        report["renders"].append({"id": "face_lod0", "label": f"face 3/4, LOD0 {tris1} tris", "file": "face_lod0.png"})
json.dump(report, open(os.path.join(OUT, "renders.json"), "w"), indent=1)
print("rendered", len(report["renders"]), "images for", spec["body"])
