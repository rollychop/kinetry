package app.klabs.kinetry.core.render3d

/**
 * The 3D human's GLSL ES 3.00 programs (R10): body (skin), eyes, hair cards, floor (studio cyclorama with the soft shadow and contact
 * shading), the planar shadow mask and its blur, and the backdrop. They ship in the APK (this file), never in packs.
 * Lighting is linear; the body is tone-mapped (Khronos PBR Neutral) and every program encodes sRGB itself, so
 * nothing depends on an sRGB framebuffer or EGL colour-space extension.
 */
object Shaders {
    private const val HEAD = "#version 300 es\nprecision highp float;\n"

    private const val SRGB = """
vec3 toSrgb(vec3 c) {
    c = clamp(c, 0.0, 1.0);
    vec3 lo = c * 12.92;
    vec3 hi = 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055;
    return mix(lo, hi, step(vec3(0.0031308), c));
}
"""

    /** The studio backdrop, in display (sRGB) values, shared by the backdrop and the floor so they meet seamlessly. */
    private const val BACKDROP = """
uniform vec2 uViewport;
uniform vec3 uTop;
uniform vec3 uBottom;
vec3 backdrop() {
    vec2 uv = gl_FragCoord.xy / uViewport;
    vec3 c = mix(uBottom, uTop, smoothstep(0.05, 0.95, uv.y));
    vec2 d = uv - vec2(0.5, 0.42);
    float vig = smoothstep(0.25, 0.95, length(d * vec2(1.0, 1.25)));
    return c * (1.0 - 0.09 * vig);
}
"""

    val BACKDROP_VS = HEAD + """
const vec2 P[3] = vec2[3](vec2(-1.0, -1.0), vec2(3.0, -1.0), vec2(-1.0, 3.0));
void main() { gl_Position = vec4(P[gl_VertexID], 0.0, 1.0); }
"""

    val BACKDROP_FS = HEAD + BACKDROP + """
out vec4 oColor;
void main() { oColor = vec4(backdrop(), 1.0); }
"""

    /**
     * Body and its rigid parts: [aPos] in bind space for parts, posed world space for the body ([uModel] = I). The
     * hair's variant also gives each card a direction out from the head's centre ([uCenter], bind space), which the
     * fragment shader blends into the card's flat normal so neighbouring cards shade alike (no "plates").
     */
    private fun surfaceVs(hair: Boolean) = HEAD + (if (hair) "#define HAIR 1\n" else "") + """
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec2 aUv;
uniform mat4 uViewProj;
uniform mat4 uModel;
out vec3 vPos;
out vec3 vNormal;
out vec2 vUv;
#ifdef HAIR
uniform vec3 uCenter;
out vec3 vRadial;
""" + HairSag.GLSL + """
#endif
void main() {
    vec3 pos = aPos;
    vec3 nrm = aNormal;
#ifdef HAIR
    // the ponytail hangs toward gravity (HairSag): cards behind the skull turn about a root at the back of the head
    vec3 root = vec3(uCenter.xy, uCenter.z - SAG_ROOT_BACK);
    float t = clamp((root.z - aPos.z) / SAG_REACH, 0.0, 1.0);
    float a = uSag.w * t * t * (3.0 - 2.0 * t);
    pos = root + sagRot(aPos - root, a);
    nrm = sagRot(aNormal, a);
#endif
    vec4 p = uModel * vec4(pos, 1.0);
    vPos = p.xyz;
    // skinning matrices are rigid (rotation + translation): the 3x3 turns normals as is
    vNormal = mat3(uModel) * nrm;
#ifdef HAIR
    vRadial = mat3(uModel) * (pos - uCenter);
#endif
    // the pack's maps are stored top row first (v = 1 at the top)
    vUv = vec2(aUv.x, 1.0 - aUv.y);
    gl_Position = uViewProj * p;
}
"""

    val BODY_VS = surfaceVs(hair = false)
    val HAIR_VS = surfaceVs(hair = true)

    /**
     * One lighting model, three surfaces (a define each): SKIN (the body: skin found by the pack's mask, tinted to the
     * chosen tone, R6; cloth keeps its colour), EYE (opaque, glossy) and HAIR (cards with alpha, matte, low specular so
     * the flat cards don't show plates). Hair uses alpha-to-coverage (R10: no `discard`); only [HAIR_CUT_FS], for a
     * surface the EGL fallback left without MSAA, cuts at alpha 0.5. [uMat] = roughness, specular scale, diffuse scale.
     */
    private fun surfaceFs(kind: String, cut: Boolean = false, normalMap: Boolean = false, xray: Boolean = false) =
        (HEAD + "#define $kind 1\n" + (if (normalMap) "#define NORMAL_MAP 1\n" else "") + (if (xray) "#define XRAY 1\n" else "") + SRGB + """
in vec3 vPos;
in vec3 vNormal;
#ifdef MUSCLE
// M4: the muscles pack's vertex colour (linear) and group; uLevel[g / 4][g % 4] is the group's highlight (1 main,
// 0.5 helper, 0 unlit muscle, -1 bone or fill: never greyed); uAnyLit 1 when the move lights any group
in vec3 vColour;
flat in int vGroup;
uniform vec4 uLevel[MUSCLE_SLOTS];
uniform float uAnyLit;
uniform vec3 uHighlight;
uniform vec3 uAlso;
#else
in vec2 vUv;
#endif
#ifdef XRAY
// M4 Muscles mode: 1 where the skin stays opaque (head, hands, feet), 0 where it turns to glass
in float vOpaque;
#endif
uniform sampler2D uAlbedo;
uniform samplerCube uEnv;
uniform vec3 uSh[9];
uniform vec3 uEye;
uniform float uExposure;
uniform float uEnvMaxLod;
uniform vec3 uMat;
// the studio's key light (the direction the floor shadow falls from), its colour, and how much of the probe's
// ambient stays under it (key:fill about 3:1, so faces and folds get form)
uniform vec3 uKeyDir;
uniform vec3 uKeyCol;
uniform float uAmbient;
// a weaker light from behind the other side, so a turn to the back still shows form (the key's rim)
uniform vec3 uFillDir;
uniform vec3 uFillCol;
#ifdef SKIN
uniform sampler2D uMask;
uniform vec3 uTone;
// the albedo's own painted skin colour (linear): the tint's reference, and the skin part of a texel at a mask edge
uniform vec3 uSkinPaint;
// the pack's baked ambient occlusion (human3d-v4 ao.ktx, rest pose; 1x1 white without one)
uniform sampler2D uAo;
#endif
#ifdef NORMAL_MAP
uniform sampler2D uNormal;
#endif
#ifdef HAIR
const float HAIR_ROUND = 0.55;
uniform vec2 uTexSize;
in vec3 vRadial;
#endif
out vec4 oColor;

#ifdef NORMAL_MAP
// The pack's tangent-space normal map (linear, green = +v): the frame comes from the screen derivatives of the
// position and the pack's own (u, v), so no tangent attribute is needed. T along +u made normal to N, B = N x T on
// +v's side, as the bake built it (MikkTSpace-style).
vec3 mapNormal(vec3 n, vec3 p, vec2 uv) {
    // sampled before any early return: implicit derivatives need the whole quad
    vec3 m = texture(uNormal, vUv).xyz * 2.0 - 1.0;
    vec3 dp1 = dFdx(p); vec3 dp2 = dFdy(p);
    vec2 duv1 = dFdx(uv); vec2 duv2 = dFdy(uv);
    vec3 dp2perp = cross(dp2, n);
    vec3 dp1perp = cross(n, dp1);
    vec3 t = dp2perp * duv1.x + dp1perp * duv2.x;
    vec3 b = dp2perp * duv1.y + dp1perp * duv2.y;
    t -= n * dot(n, t);
    float tl = dot(t, t);
    // a degenerate frame (no UV change across the pixel): keep the mesh normal
    if (tl < 1e-20) return n;
    t *= inversesqrt(tl);
    vec3 bb = cross(n, t);
    if (dot(bb, b) < 0.0) bb = -bb;
    // the map's tilts are small (p99 about 5 deg): a texel far from that (a gutter blended in by filtering at a UV
    // island's edge) fades to flat instead of throwing a bright or dark sliver
    float ok = smoothstep(0.6, 0.85, m.z) * smoothstep(0.7, 0.9, length(m));
    m = mix(vec3(0.0, 0.0, 1.0), normalize(m), ok);
    return normalize(t * m.x + bb * m.y + n * m.z);
}
#endif

vec3 irradiance(vec3 n) {
    return uSh[0] * 0.282095
        + uSh[1] * (0.488603 * n.y) + uSh[2] * (0.488603 * n.z) + uSh[3] * (0.488603 * n.x)
        + uSh[4] * (1.092548 * n.x * n.y) + uSh[5] * (1.092548 * n.y * n.z)
        + uSh[6] * (0.315392 * (3.0 * n.z * n.z - 1.0))
        + uSh[7] * (1.092548 * n.x * n.z) + uSh[8] * (0.546274 * (n.x * n.x - n.y * n.y));
}

// Karis' analytic fit of the split-sum BRDF (mobile), so no LUT texture is needed.
vec2 envBrdf(float rough, float nv) {
    const vec4 c0 = vec4(-1.0, -0.0275, -0.572, 0.022);
    const vec4 c1 = vec4(1.0, 0.0425, 1.04, -0.04);
    vec4 r = rough * c0 + c1;
    float a004 = min(r.x * r.x, exp2(-9.28 * nv)) * r.x + r.y;
    return vec2(-1.04, 1.04) * a004 + r.zw;
}

vec3 neutralTonemap(vec3 color) {
    const float startCompression = 0.8 - 0.04;
    const float desaturation = 0.15;
    float x = min(color.r, min(color.g, color.b));
    float offset = x < 0.08 ? x - 6.25 * x * x : 0.04;
    color -= offset;
    float peak = max(color.r, max(color.g, color.b));
    if (peak < startCompression) return color;
    const float d = 1.0 - startCompression;
    float newPeak = 1.0 - d * d / (peak + d - startCompression);
    color *= newPeak / peak;
    float g = 1.0 - 1.0 / (desaturation * (peak - newPeak) + 1.0);
    return mix(color, vec3(newPeak), g);
}

void main() {
#ifdef MUSCLE
    vec4 tex = vec4(vColour, 1.0);
#else
    vec4 tex = texture(uAlbedo, vUv);
#endif
    vec3 albedo = tex.rgb;
    float alpha = 1.0;
#ifdef MUSCLE
    float lv = uLevel[vGroup / 4][vGroup % 4];
    // which colour a lit group takes: 1 main (uHighlight, deep orange), 0.5 also (uAlso, light peach), from a fixed
    // palette so Main and Also read apart on every muscle whatever its own colour (UI critique M4 #1)
    float isMain = step(0.75, lv);
    float isAlso = step(0.25, lv) * (1.0 - isMain);
    if (lv >= 0.0) {
        float gl = dot(albedo, vec3(0.2126, 0.7152, 0.0722));
        // the source's own shading (baked occlusion, belly vs tendon) stays as a multiplier on the palette colour
        float shade = clamp(gl / 0.16, 0.7, 1.2);
        // muscles the move doesn't light are greyed (60 % less colour, a little lighter but capped, so pale sheets
        // don't turn white: #2), so the lit ones stand out without relying on colour alone (the legend names them)
        vec3 grey = mix(albedo, vec3(min(gl * 1.5 + 0.02, GREY_CAP)), 0.6 * uAnyLit);
        albedo = mix(mix(grey, uAlso * shade, isAlso), uHighlight * shade, isMain);
    }
#endif
#ifdef HAIR
    // keep the cards' coverage where the mips have averaged their alpha away (far and grazing views)
    vec2 tx = vUv * uTexSize;
    vec2 dx = dFdx(tx); vec2 dy = dFdy(tx);
    float lod = max(0.0, 0.5 * log2(max(dot(dx, dx), dot(dy, dy))));
    float a = tex.a * (1.0 + 0.25 * lod);
    @ALPHA@
#endif
    float rough = uMat.x;
#ifdef SKIN
    // the pack's skin mask (1 on skin; cloth, scalp, brows 0): the tone replaces the painted skin colour (R6)
    const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);
    float mask = texture(uMask, vUv).r;
    // the mask is soft (half the albedo's size on v1-v4 packs, the same 1024 from v5 on, still blurred at the edges):
    // along its edges (brows, hairline, every garment edge) it falls below 1 on texels that are still painted skin, and a dark tone left them pale there (a light ring). A texel
    // near the skin whose colour is the painted skin's (same hue, about the same lightness) counts as skin.
    vec3 sp = uSkinPaint;
    float ls = dot(sp, LUMA);
    vec3 ca = albedo / max(albedo.r + albedo.g + albedo.b, 1e-4);
    float lr = dot(albedo, LUMA) / ls;
    float like = (1.0 - smoothstep(0.03, 0.08, distance(ca, sp / (sp.r + sp.g + sp.b))))
        * smoothstep(0.45, 0.65, lr) * (1.0 - smoothstep(1.6, 2.2, lr));
    float skin = max(mask, like * smoothstep(0.01, 0.12, mask));
    // the baked skin reads a little orange under the studio light: take 15 % of its saturation off
    float luma = dot(albedo, LUMA);
    albedo = mix(albedo, vec3(luma), 0.15 * skin);
    sp = mix(sp, vec3(ls), 0.15);
    // on skin the tone scales the texel (its painted detail kept); where a texel is part skin, part cloth or brow,
    // only its skin part is recoloured (no more of it than the texel holds), so the other part keeps its colour.
    // Never lighter than the plain scale: the compressed albedo's odd-coloured texels along a garment edge (no
    // skin hue, so no skin part found) stay as dark as their neighbours instead of showing as coloured specks.
    vec3 whole = albedo * mix(vec3(1.0), uTone, skin);
    float part = min(skin, min(albedo.r / sp.r, min(albedo.g / sp.g, albedo.b / sp.b)));
    vec3 edge = min(albedo + part * sp * (uTone - 1.0), whole);
    albedo = max(mix(edge, whole, smoothstep(0.8, 1.0, skin)), vec3(0.0));
    rough = mix(0.62, 0.52, skin);
#ifdef XRAY
    // Muscles mode: the glass takes no colour from the clothes. Their part of a texel is the toned skin paint, flat,
    // so the logo print, the shorts' stripes and the garment edges don't show on the muscles as markings (logo review
    // M1: the white print read as a pink tattoo on the trapezius through the 16 % glass); where the skin stays opaque
    // (head, hands, feet) nothing changes
    albedo = mix(mix(sp * uTone, albedo, skin), albedo, vOpaque);
#endif
#endif
    vec3 n = normalize(vNormal);
    vec3 v = normalize(uEye - vPos);
#ifdef HAIR
    // a card's two sides face opposite ways: light both like the side that faces out from the head, and bend the
    // flat card normal toward the head's round shape, so neighbouring cards don't light as separate plates
    vec3 radial = normalize(vRadial);
    if (dot(n, radial) < 0.0) n = -n;
    n = normalize(mix(n, radial, HAIR_ROUND));
#else
    if (!gl_FrontFacing) n = -n;
#endif
#ifdef NORMAL_MAP
    n = mapNormal(n, vPos, vec2(vUv.x, 1.0 - vUv.y));
#endif
    float nv = clamp(dot(n, v), 1e-3, 1.0);
    float occ = 1.0;
#ifdef SKIN
    occ = texture(uAo, vUv).r;
#endif
#ifdef EYE
    // the sclera reads stuck-on when it is bright blue-grey: warmer and a little darker (bright texels only)
    float el = dot(albedo, vec3(0.2126, 0.7152, 0.0722));
    albedo = mix(albedo, albedo * vec3(0.86, 0.80, 0.74), smoothstep(0.35, 0.7, el));
#endif
    vec3 irr = max(irradiance(n), vec3(0.0)) * uAmbient * occ;
    // the key: wrapped diffuse on skin (light bleeds a little past the terminator, which turns warm there), plain
    // Lambert elsewhere; the occlusion darkens it half as much as the ambient (it comes from one side; the pack notes:
    // ambient x ao, key x mix(1, ao, 0.5))
    float ndl = dot(n, uKeyDir);
#ifdef SKIN
    const float WRAP = 0.3;
    float kd = max((ndl + WRAP) / (1.0 + WRAP), 0.0);
    vec3 key = uKeyCol * kd;
    float band = smoothstep(-WRAP, 0.0, ndl) * (1.0 - smoothstep(0.0, 0.45, ndl));
    key += uKeyCol * band * vec3(0.10, 0.025, 0.0) * skin;
#elif defined(HAIR)
    vec3 key = uKeyCol * max((ndl + 0.5) / 1.5, 0.0);
#else
    vec3 key = uKeyCol * max(ndl, 0.0);
#endif
    key += uFillCol * max(dot(n, uFillDir), 0.0);
    key *= mix(1.0, occ, 0.5);
    vec3 diffuse = albedo * (irr + key) * uMat.z;
    vec3 r = reflect(-v, n);
    vec3 pre = textureLod(uEnv, r, rough * uEnvMaxLod).rgb;
    vec2 ab = envBrdf(rough, nv);
    vec3 spec = pre * (0.028 * ab.x + ab.y) * uMat.y * occ;
    // the key's own highlight (normalised Blinn-Phong, Fresnel at 0.028)
    vec3 hv = normalize(uKeyDir + v);
    float shin = clamp(2.0 / max(rough * rough * rough * rough, 1e-4) - 2.0, 1.0, 2048.0);
    float kspec = (shin + 8.0) / 25.1327 * pow(max(dot(n, hv), 0.0), shin) * max(ndl, 0.0);
    float fres = 0.028 + 0.972 * pow(1.0 - max(dot(hv, v), 0.0), 5.0);
    spec += uKeyCol * kspec * fres * uMat.y * mix(1.0, occ, 0.5);
#ifdef HAIR
    // a softer rim: cards seen edge-on catch the grazing Fresnel as bright slivers; let it fade at grazing angles
    spec *= smoothstep(0.0, 0.45, nv);
#endif
    // a dim floor below: less light from the lower hemisphere on downward-facing surfaces (horizon occlusion)
    float horizon = clamp(1.0 + 1.1 * dot(r, n), 0.0, 1.0);
    vec3 c = (diffuse + spec * horizon * horizon) * uExposure;
#ifdef MUSCLE
    // a lit muscle glows a little, so it reads in the shadow side too
    c += (uHighlight * (0.22 * isMain) + uAlso * (0.36 * isAlso)) * uExposure;
#endif
#ifdef XRAY
    // glass skin: faint where it faces the eye, stronger at the rim (the outline stays), opaque on head, hands, feet
    alpha = mix(XRAY_FACE + XRAY_RIM * pow(1.0 - nv, 2.0), 1.0, vOpaque);
#endif
    oColor = vec4(toSrgb(neutralTonemap(c)), alpha);
}
""").replace(
        "@ALPHA@",
        if (cut) "if (a < 0.5) discard; // no MSAA: cut" else
            "// sharpened for alpha-to-coverage: crisp strands, the edge spread over about one pixel\n" +
                "    alpha = clamp((a - 0.5) / max(fwidth(a), 1e-4) + 0.5, 0.0, 1.0);",
    )

    val BODY_FS = surfaceFs("SKIN")
    /** The skin with the pack's normal map (human3d-v3, the high tier only). */
    val BODY_NORMAL_FS = surfaceFs("SKIN", normalMap = true)
    val EYE_FS = surfaceFs("EYE")
    val HAIR_FS = surfaceFs("HAIR")
    val HAIR_CUT_FS = surfaceFs("HAIR", cut = true)

    /** Group slots of the highlight table (4 groups each): up to 80 groups. */
    const val MUSCLE_SLOTS = 20
    /** The glass skin's alpha facing the eye and the extra at the rim (Muscles mode). */
    // the glass skin reads over every limb, not only at the outline (UI critique M4 #7)
    const val XRAY_FACE = 0.16f
    const val XRAY_RIM = 0.55f
    /** Greyed (unlit) muscles' lightness cap (linear): pale sheets stay grey, never white. */
    const val GREY_CAP = 0.42f
    /** Metres a muscle vertex is pushed back along the view ray per source layer over it ([KMuscles.layer], 0..3). */
    const val MUSCLE_LAYER_PUSH = 0.003f

    /** Muscles mode (M4, R15): the muscles and bones (opaque, lit like the eyes, highlighted by group). */
    val MUSCLE_FS = surfaceFs("MUSCLE").replace("MUSCLE_SLOTS", MUSCLE_SLOTS.toString())
        .replace("GREY_CAP", "%.3f".format(java.util.Locale.ROOT, GREY_CAP))
    /** Muscles mode: the skin as glass, drawn once over the depth pre-pass with GL_EQUAL (only the nearest layer). */
    val BODY_XRAY_FS = surfaceFs("SKIN", xray = true)
        .replace("XRAY_FACE", "%.3f".format(java.util.Locale.ROOT, XRAY_FACE))
        .replace("XRAY_RIM", "%.3f".format(java.util.Locale.ROOT, XRAY_RIM))

    /** Muscles: posed position + normal per frame, the pack's sRGB colour (decoded here) and group. */
    val MUSCLE_VS = HEAD + """
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec3 aColour;
layout(location = 3) in float aGroup;
layout(location = 4) in float aLayer;
uniform mat4 uViewProj;
uniform mat4 uModel;
uniform vec3 uEye;
out vec3 vPos;
out vec3 vNormal;
out vec3 vColour;
flat out int vGroup;
void main() {
    vec4 p = uModel * vec4(aPos, 1.0);
    vPos = p.xyz;
    vNormal = mat3(uModel) * aNormal;
    vec3 c = aColour;
    vColour = mix(c / 12.92, pow((c + 0.055) / 1.055, vec3(2.4)), step(vec3(0.04045), c));
    vGroup = int(aGroup + 0.5);
    // the source's layer order: pushed back along the view ray (the pixel stays put), so where two sheets meet after
    // the fit the outer one wins
    vec3 q = p.xyz + normalize(p.xyz - uEye) * (aLayer * MUSCLE_LAYER_PUSH);
    gl_Position = uViewProj * vec4(q, 1.0);
}
""".replace("MUSCLE_LAYER_PUSH", "%.4f".format(java.util.Locale.ROOT, MUSCLE_LAYER_PUSH))

    /**
     * The skin in Muscles mode: as [BODY_VS] plus the opaque factor; its position is computed exactly as [DEPTH_VS]
     * does (invariant), so the colour pass's GL_EQUAL meets the pre-pass's depth.
     */
    val XRAY_VS = HEAD + """
invariant gl_Position;
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec2 aUv;
layout(location = 3) in float aOpaque;
uniform mat4 uViewProj;
uniform mat4 uModel;
out vec3 vPos;
out vec3 vNormal;
out vec2 vUv;
out float vOpaque;
void main() {
    vec4 p = uModel * vec4(aPos, 1.0);
    vPos = p.xyz;
    vNormal = mat3(uModel) * aNormal;
    vUv = vec2(aUv.x, 1.0 - aUv.y);
    vOpaque = aOpaque;
    gl_Position = uViewProj * p;
}
"""

    /** Depth only (the glass skin's pre-pass). */
    val DEPTH_VS = HEAD + """
invariant gl_Position;
layout(location = 0) in vec3 aPos;
uniform mat4 uViewProj;
uniform mat4 uModel;
void main() {
    vec4 p = uModel * vec4(aPos, 1.0);
    gl_Position = uViewProj * p;
}
"""
    val DEPTH_FS = HEAD + """
out vec4 oColor;
void main() { oColor = vec4(0.0); }
"""

    val SHADOW_VS = HEAD + """
layout(location = 0) in vec3 aPos;
uniform vec3 uLight;
uniform vec4 uRect;
uniform mat4 uModel;
out float vH;
void main() {
    vec3 w = (uModel * vec4(aPos, 1.0)).xyz;
    float t = w.y / uLight.y;
    vec2 p = w.xz - uLight.xz * t;
    vH = w.y;
    gl_Position = vec4((p - uRect.xy) / uRect.z, 0.0, 1.0);
}
"""

    /** Occluder strength by height: the feet cast the darkest shadow, the head a lighter one. */
    val SHADOW_FS = HEAD + """
in float vH;
out vec4 oColor;
void main() {
    float k = mix(1.0, 0.42, clamp(vH / 1.7, 0.0, 1.0));
    oColor = vec4(k, 0.0, 0.0, 1.0);
}
"""

    val BLUR_FS = HEAD + """
uniform sampler2D uSrc;
uniform vec2 uStep;
out vec4 oColor;
void main() {
    vec2 uv = gl_FragCoord.xy / vec2(textureSize(uSrc, 0));
    float w[5] = float[5](0.2270270, 0.1945946, 0.1216216, 0.0540541, 0.0162162);
    float s = texture(uSrc, uv).r * w[0];
    for (int i = 1; i < 5; i++) {
        s += texture(uSrc, uv + uStep * float(i)).r * w[i];
        s += texture(uSrc, uv - uStep * float(i)).r * w[i];
    }
    oColor = vec4(s, 0.0, 0.0, 1.0);
}
"""

    val FLOOR_VS = HEAD + """
layout(location = 0) in vec2 aXZ;
uniform mat4 uViewProj;
uniform float uFloorY;
out vec2 vXZ;
void main() {
    vXZ = aXZ;
    gl_Position = uViewProj * vec4(aXZ.x, uFloorY, aXZ.y, 1.0);
}
"""

    val FLOOR_FS = HEAD + BACKDROP + """
in vec2 vXZ;
uniform sampler2D uShadow;
uniform vec4 uRect;
uniform float uShadowStrength;
uniform vec4 uContact[6];
out vec4 oColor;
void main() {
    vec2 st = (vXZ - uRect.xy) / uRect.z * 0.5 + 0.5;
    float edge = smoothstep(0.0, 0.2, st.x) * smoothstep(0.0, 0.2, st.y) * smoothstep(1.0, 0.8, st.x) * smoothstep(1.0, 0.8, st.y);
    float sh = texture(uShadow, clamp(st, 0.0, 1.0)).r * edge;
    // contact shading: a tight dark blob under each foot point (and hand) that is on or near the floor
    float ao = 0.0;
    for (int i = 0; i < 6; i++) {
        vec4 c = uContact[i];
        if (c.w <= 0.0) continue;
        vec2 d = vXZ - c.xy;
        float k = exp(-dot(d, d) / (c.z * c.z));
        ao = max(ao, k * c.w);
    }
    float shade = clamp(1.0 - uShadowStrength * sh - 0.22 * ao, 0.0, 1.0);
    oColor = vec4(backdrop() * shade, 1.0);
}
"""
}
