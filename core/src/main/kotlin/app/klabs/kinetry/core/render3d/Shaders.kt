package app.klabs.kinetry.core.render3d

/**
 * The 3D human's GLSL ES 3.00 programs (R10): body (skin), floor (studio cyclorama with the soft shadow and contact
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

    val BODY_VS = HEAD + """
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec2 aUv;
uniform mat4 uViewProj;
out vec3 vPos;
out vec3 vNormal;
out vec2 vUv;
void main() {
    vPos = aPos;
    vNormal = aNormal;
    // the albedo's first row is the top of the image (v = 1)
    vUv = vec2(aUv.x, 1.0 - aUv.y);
    gl_Position = uViewProj * vec4(aPos, 1.0);
}
"""

    val BODY_FS = HEAD + SRGB + """
in vec3 vPos;
in vec3 vNormal;
in vec2 vUv;
uniform sampler2D uAlbedo;
uniform samplerCube uEnv;
uniform vec3 uSh[9];
uniform vec3 uEye;
uniform vec3 uTone;
uniform float uExposure;
uniform float uEnvMaxLod;
out vec4 oColor;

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
    vec3 n = normalize(vNormal);
    if (!gl_FrontFacing) n = -n;
    vec3 v = normalize(uEye - vPos);
    vec4 tex = texture(uAlbedo, vUv);
    vec3 albedo = tex.rgb;
    // the baked skin reads a little orange under the studio light: take 15 % of its saturation off
    float luma = dot(albedo, vec3(0.2126, 0.7152, 0.0722));
    // skin tone by shader (R6): only where the albedo reads as skin (warm, red over blue); clothes and hair keep theirs
    vec3 s = sqrt(albedo);
    float skin = smoothstep(0.05, 0.13, s.r - s.b) * smoothstep(0.30, 0.45, s.r);
    albedo = mix(albedo, vec3(luma), 0.15 * skin);
    albedo *= mix(vec3(1.0), uTone, skin);
    // cloth (leggings, top) is a little glossier than skin
    float rough = mix(0.62, 0.52, skin);
    float nv = clamp(dot(n, v), 1e-3, 1.0);
    vec3 irr = max(irradiance(n), vec3(0.0));
    vec3 diffuse = albedo * irr;
    vec3 r = reflect(-v, n);
    vec3 pre = textureLod(uEnv, r, rough * uEnvMaxLod).rgb;
    vec2 ab = envBrdf(rough, nv);
    vec3 spec = pre * (0.028 * ab.x + ab.y);
    // a dim floor below: less light from the lower hemisphere on downward-facing skin (horizon occlusion)
    float horizon = clamp(1.0 + 1.1 * dot(r, n), 0.0, 1.0);
    vec3 c = (diffuse + spec * horizon * horizon) * uExposure;
    oColor = vec4(toSrgb(neutralTonemap(c)), 1.0);
}
"""

    val SHADOW_VS = HEAD + """
layout(location = 0) in vec3 aPos;
uniform vec3 uLight;
uniform vec4 uRect;
out float vH;
void main() {
    float t = aPos.y / uLight.y;
    vec2 p = aPos.xz - uLight.xz * t;
    vH = aPos.y;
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
    float edge = smoothstep(0.0, 0.12, st.x) * smoothstep(0.0, 0.12, st.y) * smoothstep(1.0, 0.88, st.x) * smoothstep(1.0, 0.88, st.y);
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
