package com.pacenote.render

/**
 * GLSL ES 3.00 sources. The world, the sky and blended effects, a depth-only program for the
 * sun's shadow map, and the post-processing chain (bloom bright pass, blur, final composite).
 *
 * Colour: vertex colours and the atmosphere's colours are authored as display (sRGB-ish)
 * values and taken to linear light before anything is lit; lighting is done in linear HDR; the
 * last step of every opaque pixel ([finish]) is exposure, an ACES-fitted filmic curve, back to
 * display gamma, and the colour grade of the hour. The frame is stored as 8-bit display colour,
 * which every phone can render to, so the post pass (bloom, FXAA, vignette, dither) works on
 * display colour and the frame is complete without it.
 */
internal object Shaders {

    /**
     * The sky as a function of view direction, shared by the sky pass and by the fog in the
     * opaque pass: distant geometry fades to exactly the colour the sky has behind it, so the
     * world dissolves at the limit of sight with no silhouette left over. All colours linear.
     */
    private const val SKY = """
uniform vec3 u_zenith;
uniform vec3 u_horizon;
uniform vec3 u_glow;
uniform vec3 u_sunDir;
uniform vec4 u_backdrop;   // rgb, strength
uniform vec4 u_ridge;      // base height, amplitude, jaggedness, snow cap
uniform vec4 u_grade;      // 1/width, 1/height, vignette (only when there is no post pass), haze
uniform vec4 u_tone;       // exposure, saturation, contrast, warmth of the haze towards the sun
uniform vec3 u_lift;       // grade: added to the shadows
uniform vec3 u_gain;       // grade: multiplies the highlights

#define LIN(c) pow(c, vec3(2.2))

float hash2(vec2 p) {
    p = fract(p * vec2(0.1031, 0.1030));
    p += dot(p, p.yx + 33.33);
    return fract((p.x + p.y) * p.x);
}
float vnoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = p - i;
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash2(i), hash2(i + vec2(1.0, 0.0)), f.x), mix(hash2(i + vec2(0.0, 1.0)), hash2(i + vec2(1.0, 1.0)), f.x), f.y);
}

vec3 skyColor(vec3 d) {
    float t = 1.0 - max(d.z, 0.0);
    t *= t; t *= t;
    vec3 c = mix(u_zenith, u_horizon, t);
    float s = max(dot(d, u_sunDir), 0.0);
    float s2 = s * s; float s4 = s2 * s2; float s8 = s4 * s4;
    // Mie: a broad glow round the sun that hugs the horizon, and a tight bright one.
    c += u_glow * (s4 * (0.3 + 0.7 * t) + s8 * s8 * 0.8 + s8 * 0.25);
    // The horizon away from the sun is a little cooler and darker.
    c *= 1.0 - 0.12 * t * (1.0 - s) * u_tone.w;
    if (u_backdrop.a > 0.0) {
        // Far ridge lines all the way round, and hazy land below the horizon.
        vec2 n = d.xy * inversesqrt(max(dot(d.xy, d.xy), 1e-6));
        float a = sin(n.x * 7.0 + n.y * 2.0 + 1.0);
        float b = sin(n.y * 13.0 - n.x * 5.0 + 2.0);
        float smoothRidge = 0.5 + 0.3 * a + 0.2 * b;
        // Folded sines have cusps: peaks rather than hills.
        float p1 = 1.0 - abs(sin(n.x * 9.0 + n.y * 4.0 + 0.5));
        float p2 = 1.0 - abs(sin(n.y * 23.0 - n.x * 11.0 + 1.7));
        float p3 = 1.0 - abs(sin(n.x * 47.0 + n.y * 31.0));
        float sharpRidge = (0.5 * p1 + 0.32 * p2 + 0.18 * p3) * (0.6 + 0.4 * smoothRidge);
        // The furthest range: paler, lower, a different rhythm.
        float q1 = 1.0 - abs(sin(n.x * 5.0 - n.y * 6.0 + 2.3));
        float q2 = 1.0 - abs(sin(n.y * 17.0 + n.x * 13.0 + 0.4));
        float farRidge = mix(0.5 + 0.35 * sin(n.x * 4.0 - n.y * 3.0 + 4.0), 0.6 * q1 + 0.4 * q2, u_ridge.z);
        float r2 = u_ridge.x + u_ridge.y * (0.55 + 0.75 * farRidge);
        vec3 farColor = mix(u_backdrop.rgb, c, 0.62);
        farColor = mix(farColor, LIN(vec3(0.92, 0.94, 0.97)) * (u_horizon * 0.5 + 0.5), u_ridge.w * 0.8 * smoothstep(u_ridge.x + u_ridge.y * 0.75, u_ridge.x + u_ridge.y * 0.85, d.z));
        c = mix(c, farColor, (1.0 - smoothstep(r2 - 0.003, r2 + 0.002, d.z)) * u_backdrop.a);
        float r = u_ridge.x + u_ridge.y * mix(smoothRidge, sharpRidge, u_ridge.z);
        float land = 1.0 - smoothstep(r - 0.004, r + 0.002, d.z);
        float snowLine = u_ridge.x + u_ridge.y * (0.4 + 0.08 * p3);
        // Each peak has a lit flank and a shaded one, meeting at its crest; the sun's side is lit.
        float face = sin(n.x * 9.0 + n.y * 4.0 + 0.5) * cos(n.x * 9.0 + n.y * 4.0 + 0.5);
        float flank = 0.88 + 0.24 * smoothstep(-0.05, 0.05, face) * u_ridge.z;
        vec3 lc = mix(u_backdrop.rgb * flank, LIN(vec3(0.9, 0.92, 0.96)) * (u_horizon * 0.55 + 0.45), u_ridge.w * smoothstep(snowLine, snowLine + 0.012, d.z));
        // Haze thickens towards the horizon line, and glows on the sun's side.
        lc = mix(lc, c, 0.3 * (1.0 - smoothstep(0.0, r, d.z)) + 0.25 * s4);
        c = mix(c, lc, land * u_backdrop.a);
    }
    return c;
}

// The last thing done to every opaque pixel: exposure, filmic curve, display gamma, grade.
vec3 finish(vec3 c) {
    c *= u_tone.x;
    // ACES, as fitted by Narkowicz.
    c = clamp((c * (2.51 * c + 0.03)) / (c * (2.43 * c + 0.59) + 0.14), 0.0, 1.0);
    c = sqrt(c) * 0.86 + c * 0.14;   // ~ gamma 2.2, cheaper than pow
    // Greens pulled towards olive: fields, not felt.
    float lush = max(c.g - max(c.r, c.b), 0.0);
    c.g -= lush * 0.28;
    c.r += lush * 0.14;
    // Grade: lift the shadows towards one colour, tint the highlights, saturation, contrast.
    c = c * u_gain + u_lift * (1.0 - c);
    float l = dot(c, vec3(0.2126, 0.7152, 0.0722));
    c = mix(vec3(l), c, u_tone.y);
    c = clamp(c, 0.0, 1.0);
    c = mix(c, c * c * (3.0 - 2.0 * c), u_tone.z);
    if (u_grade.z > 0.0) {
        vec2 q = gl_FragCoord.xy * u_grade.xy - 0.5;
        c *= 1.0 - u_grade.z * dot(q, q);
    }
    return c;
}
"""

    const val WORLD_VS = """#version 300 es
precision highp float;
layout(location = 0) in vec3 a_pos;
layout(location = 1) in vec4 a_normal;
layout(location = 2) in vec4 a_color;
uniform mat4 u_viewProj;   // from camera-relative world space
uniform mat4 u_model;
uniform vec3 u_camPos;
uniform float u_dent;
uniform mat4 u_shadowMat;  // camera-relative world space to shadow map texture space
out vec3 v_rel;
out vec3 v_world;
out vec3 v_normal;
out vec4 v_color;
out vec3 v_shadow;
flat out float v_mat;
void main() {
    vec3 p = a_pos;
    if (u_dent > 0.0) {
        // Crumple: push every vertex by a fixed pseudo-random offset that grows with damage.
        vec3 h = fract(sin(vec3(dot(p, vec3(12.9, 78.2, 37.7)), dot(p, vec3(39.3, 11.1, 83.2)), dot(p, vec3(73.1, 52.2, 9.4)))) * 43758.5);
        p += (h - 0.5) * u_dent;
    }
    vec4 w = u_model * vec4(p, 1.0);
    v_world = w.xyz;
    v_rel = w.xyz - u_camPos;
    v_normal = mat3(u_model) * a_normal.xyz;
    // Vertex colours are display colours: light works on linear ones.
    v_color = vec4(pow(a_color.rgb, vec3(2.2)), a_color.a);
    v_mat = a_normal.w * 127.0;
    // Looked up a little off the surface, along its normal: no acne on what casts the shadow.
    v_shadow = (u_shadowMat * vec4(v_rel + v_normal * 0.06, 1.0)).xyz;
    gl_Position = u_viewProj * vec4(v_rel, 1.0);
}
"""

    const val WORLD_FS = """#version 300 es
precision highp float;
in vec3 v_rel;
in vec3 v_world;
in vec3 v_normal;
in vec4 v_color;
in vec3 v_shadow;
flat in float v_mat;
uniform vec3 u_sunColor;
uniform vec3 u_ambSky;
uniform vec3 u_ambGround;
uniform vec4 u_fog;        // start, 1 / (end - start), snow cover, wetness
uniform vec3 u_carRel;     // the car, relative to the camera: sight is measured from it
uniform vec3 u_lampPos;    // headlights, relative to the camera
uniform vec3 u_lampDir;
uniform vec3 u_lampColor;
uniform vec4 u_misc;       // time, brake glow, headlight glow, window glow
uniform vec4 u_paint;      // car paint rgb (linear), damage 0..1
uniform vec4 u_shadowInfo; // strength (0: no map), texel size, inside the car (0..1), detail
uniform vec4 u_heightFog;  // base height, 1 / thickness, density, unused
uniform mediump sampler2DShadow u_shadowMap;
out vec4 o_color;
$SKY

float shadowAt(vec3 p, float soft) {
    float t = u_shadowInfo.y * soft;
    // Four taps, each a hardware 2x2 comparison: a soft edge from a 1-2k map.
    float s = textureLod(u_shadowMap, vec3(p.xy + vec2(-t, -t * 0.4), p.z), 0.0)
            + textureLod(u_shadowMap, vec3(p.xy + vec2(t, t * 0.4), p.z), 0.0)
            + textureLod(u_shadowMap, vec3(p.xy + vec2(-t * 0.4, t), p.z), 0.0)
            + textureLod(u_shadowMap, vec3(p.xy + vec2(t * 0.4, -t), p.z), 0.0);
    // Fade out well inside the edge of the map, in a circle: no square line where it ends.
    vec2 e = (p.xy - 0.5) * 2.0;
    float edge = 1.0 - smoothstep(0.6, 0.95, length(e));
    return mix(1.0, s * 0.25, edge * u_shadowInfo.x);
}

// Tilts a normal by the screen-space slope of a height: bump mapping with no texture.
vec3 bump(vec3 n, float h, float k) {
    vec3 dpx = dFdx(v_rel); vec3 dpy = dFdy(v_rel);
    float dhx = dFdx(h) * k; float dhy = dFdy(h) * k;
    vec3 r1 = cross(dpy, n); vec3 r2 = cross(n, dpx);
    float det = dot(dpx, r1);
    vec3 g = sign(det) * (dhx * r1 + dhy * r2);
    return normalize(abs(det) * n - g);
}

void main() {
    // A zero normal means "work it out": shared-vertex terrain is flat shaded this way.
    bool derived = dot(v_normal, v_normal) < 0.01;
    vec3 n = derived ? normalize(cross(dFdx(v_rel), dFdy(v_rel))) : normalize(v_normal);
    int mat = int(v_mat + 0.5);
    vec3 albedo = v_color.rgb;
    float range = length(v_rel);
    vec3 view = v_rel / max(range, 1e-4);
    float detail = (1.0 - smoothstep(10.0, 55.0, range)) * u_shadowInfo.w;
    float snow = u_fog.z;
    float wet = u_fog.w;
    float gloss = 0.0;
    float shine = 0.0;      // tightness of the sun's highlight; 0 for none
    float emit = 0.0;
    vec3 emitColor = vec3(0.0);
    float puddle = 0.0;
    float occlusion = 1.0;

    if ((mat >= 1 && mat <= 5) || mat == 16) {
        // Road. The lateral offset from the centreline rides in the colour's alpha.
        float lat = (v_color.a * 255.0 - 128.0) * (8.0 / 127.0);
        float blotch = vnoise(v_world.xy * 0.45);
        float pebble = vnoise(v_world.xy * 2.6) - 0.5;
        float grain = (vnoise(v_world.xy * 11.0) * 0.6 + vnoise(v_world.xy * 27.0) * 0.4 - 0.5) * 1.5 * detail;
        float rut = exp(-(abs(lat) - 0.85) * (abs(lat) - 0.85) * 7.0);
        // Tyre lines: thin dark streaks where every car runs, wandering a little.
        float wander = (vnoise(vec2(v_world.x * 0.05, v_world.y * 0.05)) - 0.5) * 0.3;
        float lineA = abs(abs(lat + wander) - 0.82);
        float tracks = (1.0 - smoothstep(0.03, 0.22, lineA)) * (0.6 + 0.4 * blotch);
        // Water stands where the road dips: puddles in the ruts, and in patches.
        float pool = vnoise(v_world.xy * 0.21 + 3.1) * 0.7 + vnoise(v_world.xy * 0.9) * 0.3;
        puddle = wet * smoothstep(0.56, 0.7, pool + 0.12 * rut) * (1.0 - snow);
        float h = pebble * 0.6 + grain * 0.8;
        if (mat == 1 || mat == 4) {
            float w = mat == 4 ? 1.0 : wet;
            albedo *= 0.85 + 0.3 * blotch + grain * 0.12;
            // A worn centre line, and the dark polish the tyres lay down.
            float line = (1.0 - smoothstep(0.07, 0.11, abs(lat))) * (0.55 + 0.45 * blotch);
            albedo = mix(albedo, LIN(vec3(0.78, 0.76, 0.66)), 0.42 * line);
            albedo *= 1.0 - 0.25 * tracks;
            albedo *= mix(1.0, 0.45, w);
            gloss = 0.08 + 0.7 * w + 0.1 * tracks;
            shine = 40.0;
            h *= 0.4;
            if (mat == 4) puddle = max(puddle, smoothstep(0.6, 0.68, pool + 0.15 * rut));
        } else if (mat == 2) {
            albedo *= 0.74 + 0.26 * blotch + pebble * 0.22 + grain * 0.22;
            // Bare, packed lines where the wheels run; loose stone thrown up between and beside them.
            albedo *= 1.0 - 0.2 * tracks;
            float loose = smoothstep(1.2, 2.2, abs(lat)) + (1.0 - smoothstep(0.1, 0.45, abs(lat))) * 0.6;
            albedo = mix(albedo, albedo * LIN(vec3(1.1, 1.06, 0.98)), loose * (0.5 + pebble));
            occlusion = 1.0 - 0.25 * max(0.0, -pebble) * detail;
            // Rain turns gravel to mud.
            albedo = mix(albedo, LIN(vec3(0.36, 0.25, 0.16)) * (0.8 + 0.4 * blotch), 0.75 * wet);
            gloss = 0.45 * wet * (0.4 + 0.6 * rut);
            shine = 24.0 * wet;
        } else if (mat == 3) {
            albedo *= 0.75 + 0.4 * blotch + pebble * 0.12 + grain * 0.1;
            albedo *= 1.0 - 0.3 * rut;
            gloss = (0.25 + 0.45 * wet) * (0.35 + 0.65 * rut);
            shine = 30.0;
            puddle = max(puddle, (0.25 + 0.75 * wet) * smoothstep(0.66, 0.74, pool + 0.2 * rut));
        } else if (mat == 16) {
            // Sheet ice: dark and glassy, milky where it has cracked, scratched white where the tyres run.
            float crack = 1.0 - smoothstep(0.0, 0.06, abs(vnoise(v_world.xy * 0.7) - 0.5));
            albedo *= 0.8 + 0.3 * blotch;
            albedo = mix(albedo, LIN(vec3(0.86, 0.91, 0.95)), 0.45 * tracks + 0.5 * crack * detail + 0.15 * pebble);
            gloss = 0.85;
            shine = 90.0;
            h *= 0.15;
            puddle = 0.0;
            // Snow blows across it but does not settle.
            snow *= 0.15;
        } else {
            snow = 1.0;
        }
        // Packed snow: greyer than the verge, with dark ruts where the tyres run.
        vec3 hardSnow = mix(LIN(vec3(0.74, 0.77, 0.84)), LIN(vec3(0.47, 0.44, 0.42)), 0.6 * rut) * (0.92 + 0.14 * blotch + grain * 0.06);
        albedo = mix(albedo, hardSnow, snow);
        gloss *= 1.0 - snow;
        if (detail > 0.0) n = bump(n, h * (1.0 - puddle), 0.06 * detail);
    } else if (mat == 0) {
        float flatUp = n.z;
        if (derived) {
            // Open ground: mottled turf on the flat, banded rock where it is steep.
            float mott = vnoise(v_world.xy * 0.31) * 0.6 + vnoise(v_world.xy * 1.9) * 0.4;
            albedo *= 0.8 + 0.4 * mott;
            // Broad patches of drier and lusher grass.
            float field = vnoise(v_world.xy * 0.035 + 7.0);
            albedo *= mix(vec3(1.0), LIN(vec3(1.16, 1.04, 0.72)), smoothstep(0.45, 0.8, field) * 0.8);
            albedo *= mix(vec3(1.0), LIN(vec3(0.86, 1.0, 0.86)), smoothstep(0.45, 0.15, field) * 0.7);
            float steep = 1.0 - smoothstep(0.45, 0.78, n.z);
            if (detail > 0.0) {
                // Close by: tufts and blades, as a fine dark-light grain with a slope to catch the light.
                float blades = vnoise(v_world.xy * vec2(9.0, 13.0)) * 0.6 + vnoise(v_world.xy * 31.0) * 0.4;
                albedo *= 1.0 + (blades - 0.5) * 0.45 * detail * (1.0 - steep) * (1.0 - snow);
                n = bump(n, blades, 0.05 * detail * (1.0 - snow));
            }
            if (steep > 0.0) {
                // Beds of rock lie nearly level, tilting and pinching out along the face.
                float along = dot(v_world.xy, vec2(0.07, 0.05));
                float bed = v_world.z * 1.3 + vnoise(v_world.xy * 0.09) * 1.4;
                float band = vnoise(vec2(bed, along)) * 0.65 + vnoise(vec2(bed * 3.1, along * 2.0 + 7.0)) * 0.35;
                float chip = vnoise(v_world.xy * 2.3 + v_world.z * 1.7);
                albedo *= mix(1.0, (0.72 + 0.5 * band) * (0.9 + 0.2 * chip), steep);
            }
        }
        // Snow settles on whatever faces up.
        albedo = mix(albedo, LIN(vec3(0.93, 0.95, 0.98)), snow * smoothstep(0.35, 0.75, flatUp));
        albedo *= 1.0 - 0.3 * wet;
        gloss = 0.08 * wet;
    } else if (mat == 12) {
        albedo = u_paint.rgb * v_color.rgb * (1.0 - 0.55 * u_paint.a);
        gloss = 0.35 * (1.0 - u_paint.a) + 0.05;
        shine = 90.0 * (1.0 - u_paint.a) + 8.0;
    } else if (mat == 7) {
        gloss = 0.6;
        shine = 120.0;
    } else if (mat == 8) {
        emit = 0.25 + 0.75 * u_misc.y;
        emitColor = vec3(1.0, 0.06, 0.025) * (1.0 + 5.0 * u_misc.y);
    } else if (mat == 9) {
        emit = min(1.0, u_misc.z);
        emitColor = vec3(1.0, 0.94, 0.8) * 9.0;
    } else if (mat == 10) {
        emit = u_misc.w * step(0.35, hash2(floor(v_world.xy * 0.5)));
        emitColor = vec3(1.0, 0.55, 0.2) * 1.6;
    } else if (mat == 13) {
        emit = u_misc.w;
        emitColor = vec3(1.0, 0.72, 0.32) * 3.5;
    } else if (mat == 14) {
        // Instrument faces: backlit once the lamps are on.
        emit = min(1.0, u_misc.z) * 0.7;
        emitColor = albedo * vec3(1.0, 0.8, 0.55) * 0.45;
    } else if (mat == 15) {
        // A small lit display or warning lamp.
        emit = 0.3 + 0.7 * min(1.0, u_misc.z);
        emitColor = albedo * 0.9;
    }

    // Sun, plus a hemisphere of sky above and bounce from the ground below.
    float nl = max(dot(n, u_sunDir), 0.0);
    float sun = 1.0;
    if (u_shadowInfo.x > 0.0 && nl > 0.0) sun = shadowAt(v_shadow, 1.0 + u_shadowInfo.z);
    float up = n.z * 0.5 + 0.5;
    vec3 amb = mix(u_ambGround, u_ambSky, up * up * (3.0 - 2.0 * up));
    // Inside the car the roof hides most of the sky, but the bright world outside fills the cabin.
    amb = mix(amb, amb * (0.8 + 0.2 * sun) + u_ambSky * 0.35 + u_sunColor * 0.04, u_shadowInfo.z);
    // ... and at night the instruments light it a little.
    amb += vec3(0.022, 0.016, 0.01) * u_misc.z * u_shadowInfo.z;
    vec3 light = amb * occlusion + u_sunColor * nl * sun;

    // Headlights: a cone ahead of the car, fading with distance.
    vec3 toFrag = v_rel - u_lampPos;
    float ld = length(toFrag);
    vec3 ldir = toFrag / max(ld, 1e-3);
    float along = dot(ldir, u_lampDir);
    float cone = smoothstep(0.8, 0.97, along) + 0.15 * smoothstep(0.3, 0.9, along);
    float atten = 1.0 / (1.0 + 0.03 * ld + 0.0012 * ld * ld);
    float lampLit = cone * atten * (1.0 - u_shadowInfo.z);
    light += u_lampColor * lampLit * (0.35 + 0.65 * max(dot(n, -ldir), 0.0));

    vec3 col = albedo * light;

    if (mat == 6 || puddle > 0.01) {
        // Water: mostly a mirror of the sky, rippling, with rain rings when it rains.
        float t = u_misc.x;
        vec3 wn = normalize(vec3(
            sin(v_world.x * 2.3 + t * 1.7) * 0.05 + sin(v_world.y * 3.1 - t * 1.2) * 0.04,
            sin(v_world.y * 2.7 + t * 1.4) * 0.05 + sin(v_world.x * 1.9 + t * 0.9) * 0.04,
            1.0));
        if (wet > 0.0) {
            vec2 cell = floor(v_world.xy * 3.0);
            float ph = fract(t * 1.3 + hash2(cell) * 7.0);
            vec2 q = fract(v_world.xy * 3.0) - 0.5;
            float ring = sin(length(q) * 40.0 - ph * 18.0) * (1.0 - ph) * smoothstep(0.5, 0.1, length(q));
            wn.xy += q * ring * 0.25 * wet;
            wn = normalize(wn);
        }
        float fres = 1.0 - max(dot(-view, wn), 0.0);
        fres = 0.3 + 0.7 * fres * fres;
        vec3 mirror = skyColor(reflect(view, wn)) + u_lampColor * lampLit * 1.5;
        vec3 water = mix(col * 0.5, mirror * (mat == 6 ? 1.0 : 0.6), fres * (1.0 - 0.7 * snow));
        col = mat == 6 ? water : mix(col, water, puddle);
    } else if (gloss > 0.0) {
        float fres = 1.0 - max(dot(-view, n), 0.0);
        fres *= fres; fres *= fres;
        col += (skyColor(reflect(view, n)) * (0.5 + 0.5 * sun) + u_lampColor * lampLit * 0.6) * (gloss * (0.04 + 0.96 * fres));
    }
    if (shine > 0.0) {
        // The sun's own highlight.
        vec3 hv = normalize(u_sunDir - view);
        float sp = pow(max(dot(n, hv), 0.0), shine) * (shine + 8.0) * 0.04;
        col += u_sunColor * sp * nl * sun * gloss;
    }
    col = mix(col, emitColor, emit);

    // Fog to the sky colour: complete at the limit of sight, measured from the car.
    float fog = clamp((length(v_rel - u_carRel) - u_fog.x) * u_fog.y, 0.0, 1.0);
    fog = fog * fog * (3.0 - 2.0 * fog);
    // Air between here and there, before the fog proper, thicker low down in the hollows,
    // and lit warm towards the sun.
    float low = exp(-max(v_world.z - u_heightFog.x, 0.0) * u_heightFog.y);
    float air = 1.0 - exp(-range * (0.006 + u_heightFog.z * low));
    float toSun = max(dot(view, u_sunDir), 0.0);
    vec3 haze = u_horizon + u_glow * toSun * toSun * 0.6;
    col = mix(col, haze, clamp(u_grade.w * air, 0.0, 1.0) * (1.0 - emit));
    if (fog > 0.002) col = mix(col, skyColor(view), fog);
    o_color = vec4(finish(col), 1.0);
}
"""

    /** One triangle that covers the screen, at the far plane. */
    const val SKY_VS = """#version 300 es
precision highp float;
layout(location = 0) in vec2 a_pos;
uniform vec3 u_forward;
uniform vec3 u_right;      // scaled by tan(fov/2) * aspect
uniform vec3 u_up;         // scaled by tan(fov/2)
out vec3 v_dir;
void main() {
    v_dir = u_forward + a_pos.x * u_right + a_pos.y * u_up;
    gl_Position = vec4(a_pos, 1.0, 1.0);
}
"""

    const val SKY_FS = """#version 300 es
precision highp float;
in vec3 v_dir;
uniform vec4 u_sun;        // disc colour rgb (linear, bright), strength
uniform float u_stars;
uniform vec4 u_cloud;      // lit colour rgb (linear), cover
uniform vec4 u_overcast;   // colour rgb (linear), amount
uniform float u_time;
out vec4 o_color;
$SKY
float hash3(vec3 p) {
    p = fract(p * 0.1031);
    p += dot(p, p.zyx + 31.32);
    return fract((p.x + p.y) * p.z);
}
void main() {
    vec3 d = normalize(v_dir);
    vec3 c = skyColor(d);
    float above = smoothstep(u_ridge.x + u_ridge.y * 0.2, u_ridge.x + u_ridge.y, d.z) * step(0.0, d.z);
    float open = u_backdrop.a > 0.0 ? above : step(0.0, d.z);
    // Sun (or moon): a disc with a soft halo.
    float s = dot(d, u_sunDir);
    float disc = smoothstep(0.9988, 0.9993, s);
    c += u_sun.rgb * u_sun.a * (disc + 0.04 * smoothstep(0.985, 0.9995, s)) * open;
    if (u_stars > 0.0) {
        vec3 q = floor(d * 260.0);
        float h = hash3(q);
        c += vec3(0.6, 0.7, 1.0) * u_stars * step(0.9988, h) * (0.4 + 0.6 * hash3(q + 7.0)) * open * smoothstep(0.02, 0.25, d.z);
    }
    if (u_cloud.a > 0.0 && d.z > 0.03) {
        // Fair-weather cloud on a flat layer overhead, drifting; it thins out to nothing towards
        // the horizon, where the fog colour has to match the sky exactly.
        vec2 p = d.xy / (d.z + 0.16) * 0.9 + vec2(u_time * 0.004, u_time * 0.0015);
        // A little domain warp so the edges curl instead of looking like blurred noise.
        p += vec2(vnoise(p * 0.7 + 9.1), vnoise(p * 0.7 + 3.3)) * 0.6;
        float n = vnoise(p) * 0.46 + vnoise(p * 2.3 + 3.7) * 0.27 + vnoise(p * 5.1 + 1.3) * 0.17 + vnoise(p * 11.7 + 5.9) * 0.1;
        float edge = 1.0 - u_cloud.a;
        float m = smoothstep(edge, edge + 0.22, n) * smoothstep(0.03, 0.26, d.z) * open;
        float body = smoothstep(edge + 0.05, edge + 0.45, n);
        // Lit from the sun's side: bright silver rims towards the sun, grey bellies.
        float toward = max(s, 0.0);
        vec3 lit = u_cloud.rgb * (1.0 + 0.9 * toward * toward * toward) + u_sun.rgb * u_sun.a * 0.004 * pow(toward, 8.0) * (1.0 - body);
        vec3 belly = mix(u_cloud.rgb * 0.55, c, 0.3);
        vec3 cc = mix(lit, belly, body * 0.8);
        c = mix(c, cc, m * 0.92);
    }
    if (u_overcast.a > 0.0 && d.z > 0.0) {
        // A low, even deck of cloud: long soft streaks, darker where they are thick.
        vec2 p = d.xy / (d.z + 0.1) * 0.5 + vec2(u_time * 0.008, u_time * 0.002);
        float n = vnoise(p * vec2(1.0, 2.2)) * 0.6 + vnoise(p * vec2(2.7, 5.0) + 4.0) * 0.4;
        float k = smoothstep(0.02, 0.3, d.z) * open * u_overcast.a;
        c = mix(c, c * mix(1.12, 0.72, n), k);
    }
    o_color = vec4(finish(c), 1.0);
}
"""

    /** Depth only: the sun's view of what casts a shadow. */
    const val SHADOW_VS = """#version 300 es
precision highp float;
layout(location = 0) in vec3 a_pos;
uniform mat4 u_model;
uniform vec3 u_camPos;
uniform mat4 u_light;      // camera-relative world space to the sun's clip space
void main() {
    vec4 w = u_model * vec4(a_pos, 1.0);
    gl_Position = u_light * vec4(w.xyz - u_camPos, 1.0);
}
"""

    const val SHADOW_FS = """#version 300 es
precision mediump float;
void main() {
}
"""

    /**
     * Blended quads: dust, spray, rain, snow, light glows, shadows and flare beams. Colours are
     * written premultiplied, so one blend mode covers both ordinary and additive sprites.
     */
    const val FX_VS = """#version 300 es
precision highp float;
layout(location = 0) in vec3 a_pos;       // relative to the camera
layout(location = 1) in vec3 a_uv;        // corner -1..1, kind
layout(location = 2) in vec4 a_color;
uniform mat4 u_viewProj;
uniform vec3 u_carRel;
uniform vec4 u_fog;
uniform vec3 u_offset;     // added to positions: zero for sprites, minus the camera for decals fixed in the world
uniform vec3 u_sunDir;
out vec3 v_uv;
out vec4 v_color;
out float v_fog;
out float v_sun;
void main() {
    v_uv = a_uv;
    v_color = a_color;
    vec3 p = a_pos + u_offset;
    float fog = clamp((length(p - u_carRel) - u_fog.x) * u_fog.y, 0.0, 1.0);
    v_fog = fog * fog * (3.0 - 2.0 * fog);
    // Nothing soft right in the eye: puffs fade out as the camera goes into them.
    if (a_uv.z < 0.5 || (a_uv.z > 1.5 && a_uv.z < 2.5)) v_fog = max(v_fog, 1.0 - smoothstep(0.8, 3.0, length(p)));
    // Dust looking towards the sun glows: light scattered forwards through it.
    float s = max(dot(normalize(p), u_sunDir), 0.0);
    v_sun = s * s * s * s;
    gl_Position = u_viewProj * vec4(p, 1.0);
}
"""

    const val FX_FS = """#version 300 es
precision highp float;
in vec3 v_uv;
in vec4 v_color;
in float v_fog;
in float v_sun;
uniform vec3 u_light;      // what ordinary sprites are lit by
uniform vec3 u_back;       // extra light on sprites seen against the sun
uniform float u_shadow;    // how dark cast shadows are in this light
out vec4 o_color;
void main() {
    int kind = int(v_uv.z + 0.5);
    float r = length(v_uv.xy);
    float a = v_color.a;
    vec3 c = v_color.rgb;
    if (kind == 0) {
        // Soft lit puff: dust, spray, snowflakes. Billowing: lumpier at the edge than a disc.
        float lump = 0.92 + 0.08 * sin(atan(v_uv.y, v_uv.x) * 5.0 + c.r * 40.0);
        float e = 1.0 - smoothstep(0.2 * lump, lump, r);
        a *= e * (1.0 - v_fog);
        o_color = vec4(c * (u_light + u_back * v_sun) * a, a);
    } else if (kind == 1) {
        // Additive glow: lamps. Not fogged, so lights carry.
        float g = 1.0 - smoothstep(0.0, 1.0, r);
        a *= g * g;
        o_color = vec4(c * a, 0.0);
    } else if (kind == 2) {
        // Streak: rain. Thin across, fading at the ends.
        a *= (1.0 - abs(v_uv.x)) * (1.0 - v_uv.y * v_uv.y) * (1.0 - v_fog);
        o_color = vec4(c * (u_light + u_back * v_sun) * a, a);
    } else if (kind == 3) {
        // Contact shadow under the car: dark right under it, soft out to the edge.
        vec2 q = v_uv.xy * v_uv.xy;
        float d = length(q * q);
        a *= (1.0 - smoothstep(0.2, 1.0, d)) * (1.0 - v_fog);
        o_color = vec4(0.0, 0.0, 0.0, a);
    } else if (kind == 5) {
        // Shade under a tree or beside a building: soft all the way out.
        float e = 1.0 - smoothstep(0.3, 1.0, r);
        a *= e * e * (3.0 - 2.0 * e) * u_shadow * (1.0 - v_fog);
        o_color = vec4(0.0, 0.0, 0.0, a);
    } else if (kind == 6) {
        // Headlight beam in the air: brightest at the lamp, fading along and across.
        float across = 1.0 - abs(v_uv.x);
        float along = v_uv.y * 0.5 + 0.5;
        a *= across * across * (1.0 - along) * (1.0 - along) * (1.0 - v_fog);
        o_color = vec4(c * a, 0.0);
    } else {
        // Flare beam: bright core, soft edge, fading towards the top.
        float core = 1.0 - abs(v_uv.x);
        a *= core * core * (1.0 - smoothstep(0.2, 1.0, v_uv.y * 0.5 + 0.5));
        o_color = vec4(c * a, 0.0);
    }
}
"""

    /** A triangle covering the screen, with texture coordinates. */
    const val POST_VS = """#version 300 es
precision highp float;
layout(location = 0) in vec2 a_pos;
out vec2 v_uv;
void main() {
    v_uv = a_pos * 0.5 + 0.5;
    gl_Position = vec4(a_pos, 0.0, 1.0);
}
"""

    /**
     * Bloom, first step: from the full frame down to a quarter, keeping only what is brighter
     * than [u_params].x. Four bilinear taps cover a 4x4 block of source pixels.
     */
    const val BRIGHT_FS = """#version 300 es
precision mediump float;
in vec2 v_uv;
uniform sampler2D u_src;
uniform vec4 u_params;     // threshold, 1/(1-threshold), source texel w, h
out vec4 o_color;
vec3 pick(vec2 uv) {
    vec3 c = texture(u_src, uv).rgb;
    float l = max(c.r, max(c.g, c.b));
    float k = max(l - u_params.x, 0.0) * u_params.y;
    return c * k * k / max(l, 1e-3);
}
void main() {
    vec2 t = u_params.zw;
    vec3 c = pick(v_uv + vec2(-t.x, -t.y)) + pick(v_uv + vec2(t.x, -t.y)) + pick(v_uv + vec2(-t.x, t.y)) + pick(v_uv + vec2(t.x, t.y));
    o_color = vec4(c * 0.25, 1.0);
}
"""

    /** Bloom, second and third steps: a 9-texel Gaussian in five bilinear taps, along [u_dir]. */
    const val BLUR_FS = """#version 300 es
precision mediump float;
in vec2 v_uv;
uniform sampler2D u_src;
uniform vec2 u_dir;        // one texel along the blur
out vec4 o_color;
void main() {
    vec3 c = texture(u_src, v_uv).rgb * 0.2270270;
    c += texture(u_src, v_uv + u_dir * 1.3846154).rgb * 0.3162162;
    c += texture(u_src, v_uv - u_dir * 1.3846154).rgb * 0.3162162;
    c += texture(u_src, v_uv + u_dir * 3.2307692).rgb * 0.0702703;
    c += texture(u_src, v_uv - u_dir * 3.2307692).rgb * 0.0702703;
    o_color = vec4(c, 1.0);
}
"""

    /** The last pass: anti-aliasing (FXAA), bloom added, vignette, and a dither against banding. */
    const val FINAL_FS = """#version 300 es
precision mediump float;
in vec2 v_uv;
uniform sampler2D u_scene;
uniform sampler2D u_bloom;
uniform vec4 u_params;     // scene texel w, h, fxaa on, bloom strength
uniform vec4 u_look;       // vignette, dither, bloom tint warmth, unused
out vec4 o_color;
float luma(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }
void main() {
    vec2 px = u_params.xy;
    vec3 m = texture(u_scene, v_uv).rgb;
    vec3 c = m;
    if (u_params.z > 0.0) {
        vec3 nw = texture(u_scene, v_uv + vec2(-0.5, -0.5) * px).rgb;
        vec3 ne = texture(u_scene, v_uv + vec2(0.5, -0.5) * px).rgb;
        vec3 sw = texture(u_scene, v_uv + vec2(-0.5, 0.5) * px).rgb;
        vec3 se = texture(u_scene, v_uv + vec2(0.5, 0.5) * px).rgb;
        float lnw = luma(nw); float lne = luma(ne); float lsw = luma(sw); float lse = luma(se); float lm = luma(m);
        float lo = min(lm, min(min(lnw, lne), min(lsw, lse)));
        float hi = max(lm, max(max(lnw, lne), max(lsw, lse)));
        if (hi - lo > max(0.0312, hi * 0.125)) {
            vec2 dir = vec2(-((lnw + lne) - (lsw + lse)), (lnw + lsw) - (lne + lse));
            float reduce = max((lnw + lne + lsw + lse) * 0.03125, 0.0078125);
            float rcp = 1.0 / (min(abs(dir.x), abs(dir.y)) + reduce);
            dir = clamp(dir * rcp, -8.0, 8.0) * px;
            vec3 a = 0.5 * (texture(u_scene, v_uv - dir * 0.1666667).rgb + texture(u_scene, v_uv + dir * 0.1666667).rgb);
            vec3 b = a * 0.5 + 0.25 * (texture(u_scene, v_uv - dir * 0.5).rgb + texture(u_scene, v_uv + dir * 0.5).rgb);
            float lb = luma(b);
            c = (lb < lo || lb > hi) ? a : b;
        }
    }
    if (u_params.w > 0.0) {
        vec3 bl = texture(u_bloom, v_uv).rgb;
        // Screen blend: bloom brightens without clipping to flat white.
        c = 1.0 - (1.0 - c) * (1.0 - bl * u_params.w);
    }
    vec2 q = v_uv - 0.5;
    c *= 1.0 - u_look.x * dot(q, q) * (1.0 + 0.6 * abs(q.x));
    // A little noise below one step of 8-bit colour: no bands in a smooth sky.
    float n = fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453);
    c += (n - 0.5) * u_look.y;
    o_color = vec4(c, 1.0);
}
"""
}
