package com.pacenote.render

/** GLSL ES 3.00 sources. Three programs: opaque world, sky, and blended particles/markers. */
internal object Shaders {

    /**
     * The sky as a function of view direction, shared by the sky pass and by the fog in the
     * opaque pass: distant geometry fades to exactly the colour the sky has behind it, so the
     * world dissolves at the limit of sight with no silhouette left over.
     */
    private const val SKY = """
uniform vec3 u_zenith;
uniform vec3 u_horizon;
uniform vec3 u_glow;
uniform vec3 u_sunDir;
uniform vec4 u_backdrop;   // rgb, strength
uniform vec4 u_ridge;      // base height, amplitude, jaggedness, snow cap
uniform vec4 u_grade;      // 1/width, 1/height, vignette, haze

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
    float s2 = s * s; float s4 = s2 * s2;
    c += u_glow * (s4 * (0.3 + 0.7 * t) + s4 * s4 * s4 * 0.35);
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
        farColor = mix(farColor, vec3(0.92, 0.94, 0.97) * (u_horizon * 0.5 + 0.5), u_ridge.w * 0.8 * smoothstep(u_ridge.x + u_ridge.y * 0.75, u_ridge.x + u_ridge.y * 0.85, d.z));
        c = mix(c, farColor, (1.0 - smoothstep(r2 - 0.003, r2 + 0.002, d.z)) * u_backdrop.a);
        float r = u_ridge.x + u_ridge.y * mix(smoothRidge, sharpRidge, u_ridge.z);
        float land = 1.0 - smoothstep(r - 0.004, r + 0.002, d.z);
        float snowLine = u_ridge.x + u_ridge.y * (0.4 + 0.08 * p3);
        // Each peak has a lit flank and a shaded one, meeting at its crest.
        float flank = 0.93 + 0.14 * smoothstep(-0.05, 0.05, sin(n.x * 9.0 + n.y * 4.0 + 0.5) * cos(n.x * 9.0 + n.y * 4.0 + 0.5)) * u_ridge.z;
        vec3 lc = mix(u_backdrop.rgb * flank, vec3(0.9, 0.92, 0.96) * (u_horizon * 0.55 + 0.45), u_ridge.w * smoothstep(snowLine, snowLine + 0.012, d.z));
        // Haze thickens towards the horizon line.
        lc = mix(lc, c, 0.3 * (1.0 - smoothstep(0.0, r, d.z)));
        c = mix(c, lc, land * u_backdrop.a);
    }
    return c;
}

// The last thing done to every pixel: a soft vignette and a little more contrast and colour.
vec3 finish(vec3 c) {
    vec2 q = gl_FragCoord.xy * u_grade.xy - 0.5;
    c *= 1.0 - u_grade.z * dot(q, q);
    // Greens are pulled towards olive: fields, not felt.
    float lush = max(c.g - max(c.r, c.b), 0.0);
    c.g -= lush * 0.3;
    c.r += lush * 0.16;
    float l = dot(c, vec3(0.3, 0.59, 0.11));
    c = mix(vec3(l), c, 1.06);
    c = clamp(c, 0.0, 1.0);
    return mix(c, c * c * (3.0 - 2.0 * c), 0.3);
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
out vec3 v_rel;
out vec3 v_world;
out vec3 v_normal;
out vec4 v_color;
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
    v_color = a_color;
    v_mat = a_normal.w * 127.0;
    gl_Position = u_viewProj * vec4(v_rel, 1.0);
}
"""

    const val WORLD_FS = """#version 300 es
precision highp float;
in vec3 v_rel;
in vec3 v_world;
in vec3 v_normal;
in vec4 v_color;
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
uniform vec4 u_paint;      // car paint rgb, damage 0..1
out vec4 o_color;
$SKY
void main() {
    // A zero normal means "work it out": shared-vertex terrain is flat shaded this way.
    bool derived = dot(v_normal, v_normal) < 0.01;
    vec3 n = derived ? normalize(cross(dFdx(v_rel), dFdy(v_rel))) : normalize(v_normal);
    int mat = int(v_mat + 0.5);
    vec3 albedo = v_color.rgb;
    float range = length(v_rel);
    vec3 view = v_rel / max(range, 1e-4);
    float detail = 1.0 - smoothstep(10.0, 55.0, range);
    float snow = u_fog.z;
    float wet = u_fog.w;
    float gloss = 0.0;
    float emit = 0.0;
    vec3 emitColor = vec3(0.0);

    if (mat >= 1 && mat <= 5) {
        // Road. The lateral offset from the centreline rides in the colour's alpha.
        float lat = (v_color.a * 255.0 - 128.0) * (8.0 / 127.0);
        float blotch = vnoise(v_world.xy * 0.45);
        float pebble = vnoise(v_world.xy * 2.6) - 0.5;
        float grain = (vnoise(v_world.xy * 11.0) * 0.6 + vnoise(v_world.xy * 27.0) * 0.4 - 0.5) * 1.5 * detail;
        float rut = exp(-(abs(lat) - 0.85) * (abs(lat) - 0.85) * 7.0);
        if (mat == 1 || mat == 4) {
            float w = mat == 4 ? 1.0 : wet;
            albedo *= 0.9 + 0.2 * blotch + grain * 0.1;
            // A worn centre line.
            float line = (1.0 - smoothstep(0.07, 0.11, abs(lat))) * (0.55 + 0.45 * blotch);
            albedo = mix(albedo, vec3(0.78, 0.76, 0.66), 0.42 * line);
            albedo *= mix(1.0, 0.62, w);
            gloss = 0.75 * w;
        } else if (mat == 2) {
            albedo *= 0.88 + 0.2 * blotch + pebble * 0.14 + grain * 0.18;
            albedo *= 1.0 - 0.13 * rut;
            // Rain turns gravel to mud.
            albedo = mix(albedo, vec3(0.36, 0.25, 0.16) * (0.8 + 0.4 * blotch), 0.75 * wet);
            gloss = 0.45 * wet * (0.4 + 0.6 * rut);
        } else if (mat == 3) {
            albedo *= 0.8 + 0.34 * blotch + pebble * 0.1 + grain * 0.08;
            albedo *= 1.0 - 0.25 * rut;
            gloss = (0.25 + 0.45 * wet) * (0.35 + 0.65 * rut);
        } else {
            snow = 1.0;
        }
        // Packed snow: greyer than the verge, with dark ruts where the tyres run.
        vec3 hardSnow = mix(vec3(0.74, 0.77, 0.84), vec3(0.47, 0.44, 0.42), 0.6 * rut) * (0.92 + 0.14 * blotch + grain * 0.06);
        albedo = mix(albedo, hardSnow, snow);
        gloss *= 1.0 - snow;
    } else if (mat == 0) {
        if (derived) {
            // Open ground: mottled turf on the flat, banded rock where it is steep.
            float mott = vnoise(v_world.xy * 0.31) * 0.6 + vnoise(v_world.xy * 1.9) * 0.4;
            albedo *= 0.87 + 0.26 * mott;
            float steep = 1.0 - smoothstep(0.45, 0.78, n.z);
            if (steep > 0.0) {
                // Beds of rock lie nearly level, tilting and pinching out along the face.
                float along = dot(v_world.xy, vec2(0.07, 0.05));
                float bed = v_world.z * 1.3 + vnoise(v_world.xy * 0.09) * 1.4;
                float band = vnoise(vec2(bed, along)) * 0.65 + vnoise(vec2(bed * 3.1, along * 2.0 + 7.0)) * 0.35;
                float chip = vnoise(v_world.xy * 2.3 + v_world.z * 1.7);
                albedo *= mix(1.0, (0.82 + 0.3 * band) * (0.93 + 0.14 * chip), steep);
            }
        }
        // Snow settles on whatever faces up.
        albedo = mix(albedo, vec3(0.93, 0.95, 0.98), snow * smoothstep(0.35, 0.75, n.z));
        albedo *= 1.0 - 0.18 * wet;
    } else if (mat == 12) {
        albedo = u_paint.rgb * v_color.rgb * (1.0 - 0.55 * u_paint.a);
        gloss = 0.22 * (1.0 - u_paint.a);
    } else if (mat == 7) {
        gloss = 0.5;
    } else if (mat == 8) {
        emit = 0.25 + 0.75 * u_misc.y;
        emitColor = vec3(1.0, 0.13, 0.08) * (0.5 + 1.1 * u_misc.y);
    } else if (mat == 9) {
        emit = u_misc.z;
        emitColor = vec3(1.0, 0.97, 0.86) * 1.2;
    } else if (mat == 10) {
        emit = u_misc.w * step(0.35, hash2(floor(v_world.xy * 0.5)));
        emitColor = vec3(1.0, 0.78, 0.42);
    } else if (mat == 13) {
        emit = u_misc.w;
        emitColor = vec3(1.0, 0.86, 0.55) * 1.15;
    }

    // Sun, plus a hemisphere of sky above and bounce from the ground below.
    float nl = max(dot(n, u_sunDir), 0.0);
    float up = n.z * 0.5 + 0.5;
    vec3 light = mix(u_ambGround, u_ambSky, up * up * (3.0 - 2.0 * up)) + u_sunColor * nl;

    // Headlights: a cone ahead of the car, fading with distance.
    vec3 toFrag = v_rel - u_lampPos;
    float ld = length(toFrag);
    vec3 ldir = toFrag / max(ld, 1e-3);
    float along = dot(ldir, u_lampDir);
    float cone = smoothstep(0.78, 0.97, along) + 0.12 * smoothstep(0.2, 0.9, along);
    float atten = 1.0 / (1.0 + 0.035 * ld + 0.0016 * ld * ld);
    light += u_lampColor * cone * atten * (0.5 + 0.5 * max(dot(n, -ldir), 0.0));

    vec3 col = albedo * light;

    if (mat == 6) {
        // Water: mostly a mirror of the sky, rippling.
        float t = u_misc.x;
        vec3 wn = normalize(vec3(
            sin(v_world.x * 2.3 + t * 1.7) * 0.05 + sin(v_world.y * 3.1 - t * 1.2) * 0.04,
            sin(v_world.y * 2.7 + t * 1.4) * 0.05 + sin(v_world.x * 1.9 + t * 0.9) * 0.04,
            1.0));
        float fres = 1.0 - max(dot(-view, wn), 0.0);
        fres = 0.35 + 0.65 * fres * fres;
        vec3 mirror = skyColor(reflect(view, wn)) + u_lampColor * cone * atten * 0.25;
        col = mix(col * 0.6, mirror, fres * (1.0 - 0.7 * snow));
    } else if (gloss > 0.0) {
        float fres = 1.0 - max(dot(-view, n), 0.0);
        fres *= fres; fres *= fres;
        col += (skyColor(reflect(view, n)) + u_lampColor * cone * atten * 0.6) * (gloss * (0.06 + 0.94 * fres));
    }
    col = mix(col, emitColor, emit);

    // Fog to the sky colour: complete at the limit of sight, measured from the car.
    float fog = clamp((length(v_rel - u_carRel) - u_fog.x) * u_fog.y, 0.0, 1.0);
    fog = fog * fog * (3.0 - 2.0 * fog);
    // Air between here and there, before the fog proper.
    col = mix(col, u_horizon, u_grade.w * (1.0 - exp(-range * 0.006)) * (1.0 - emit));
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
uniform vec4 u_sun;        // disc colour rgb, strength
uniform float u_stars;
uniform vec4 u_cloud;      // lit colour rgb, cover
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
    c += u_sun.rgb * u_sun.a * (smoothstep(0.9988, 0.9994, s) + 0.25 * smoothstep(0.992, 0.9995, s)) * open;
    if (u_stars > 0.0) {
        vec3 q = floor(d * 260.0);
        float h = hash3(q);
        c += vec3(0.8, 0.85, 1.0) * u_stars * step(0.9988, h) * (0.4 + 0.6 * hash3(q + 7.0)) * open * smoothstep(0.02, 0.25, d.z);
    }
    if (u_cloud.a > 0.0 && d.z > 0.03) {
        // Fair-weather cloud on a flat layer overhead, drifting; it thins out to nothing towards
        // the horizon, where the fog colour has to match the sky exactly.
        vec2 p = d.xy / (d.z + 0.16) * 0.9 + vec2(u_time * 0.004, u_time * 0.0015);
        float n = vnoise(p) * 0.46 + vnoise(p * 2.3 + 3.7) * 0.27 + vnoise(p * 5.1 + 1.3) * 0.17 + vnoise(p * 11.7 + 5.9) * 0.1;
        float edge = 1.0 - u_cloud.a;
        float m = smoothstep(edge, edge + 0.22, n) * smoothstep(0.03, 0.26, d.z) * open;
        float body = smoothstep(edge + 0.05, edge + 0.45, n);
        vec3 lit = u_cloud.rgb + u_sun.rgb * u_sun.a * 0.25 * max(s, 0.0);
        vec3 cc = mix(lit, mix(lit * 0.72, c, 0.25), body);
        c = mix(c, cc, m * 0.9);
    }
    o_color = vec4(finish(c), 1.0);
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
out vec3 v_uv;
out vec4 v_color;
out float v_fog;
void main() {
    v_uv = a_uv;
    v_color = a_color;
    vec3 p = a_pos + u_offset;
    float fog = clamp((length(p - u_carRel) - u_fog.x) * u_fog.y, 0.0, 1.0);
    v_fog = fog * fog * (3.0 - 2.0 * fog);
    gl_Position = u_viewProj * vec4(p, 1.0);
}
"""

    const val FX_FS = """#version 300 es
precision highp float;
in vec3 v_uv;
in vec4 v_color;
in float v_fog;
uniform vec3 u_light;      // what ordinary sprites are lit by
uniform float u_shadow;    // how dark cast shadows are in this light
out vec4 o_color;
void main() {
    int kind = int(v_uv.z + 0.5);
    float r = length(v_uv.xy);
    float a = v_color.a;
    vec3 c = v_color.rgb;
    if (kind == 0) {
        // Soft lit puff: dust, spray, snowflakes.
        a *= (1.0 - smoothstep(0.25, 1.0, r)) * (1.0 - v_fog);
        o_color = vec4(c * u_light * a, a);
    } else if (kind == 1) {
        // Additive glow: lamps. Not fogged, so lights carry.
        float g = 1.0 - smoothstep(0.0, 1.0, r);
        a *= g * g;
        o_color = vec4(c * a, 0.0);
    } else if (kind == 2) {
        // Streak: rain. Thin across, fading at the ends.
        a *= (1.0 - abs(v_uv.x)) * (1.0 - v_uv.y * v_uv.y) * (1.0 - v_fog);
        o_color = vec4(c * u_light * a, a);
    } else if (kind == 3) {
        // Shadow blob on the ground.
        vec2 q = v_uv.xy * v_uv.xy;
        a *= (1.0 - smoothstep(0.35, 1.0, length(q * q))) * (1.0 - v_fog);
        o_color = vec4(0.0, 0.0, 0.0, a);
    } else if (kind == 5) {
        // Shade under a tree or beside a building: soft all the way out.
        float e = 1.0 - smoothstep(0.3, 1.0, r);
        a *= e * e * (3.0 - 2.0 * e) * u_shadow * (1.0 - v_fog);
        o_color = vec4(0.0, 0.0, 0.0, a);
    } else {
        // Flare beam: bright core, soft edge, fading towards the top.
        float core = 1.0 - abs(v_uv.x);
        a *= core * core * (1.0 - smoothstep(0.2, 1.0, v_uv.y * 0.5 + 0.5));
        o_color = vec4(c * a, 0.0);
    }
}
"""
}
