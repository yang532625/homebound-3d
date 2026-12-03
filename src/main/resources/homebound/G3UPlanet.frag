#import "Common/ShaderLib/GLSLCompat.glsllib"
#import "homebound/G3UNoise.glsllib"
// Waypoint body: equirectangular albedo (+ slope/cloud/night detail map) looked up per pixel from the sphere
// direction, soft terminator + gamma (same model as the 2D Sphere), limb darkening, in-disk atmosphere rim,
// ring shadows, and for Earth ocean glint, cloud shadows and city lights. CLOUDS renders Earth's cloud shell.
uniform vec3 g_CameraPosition;
uniform sampler2D m_ColorMap;
#ifdef DETAIL
uniform sampler2D m_DetailMap;
#endif
#ifdef RINGS
uniform sampler2D m_RingMap;
uniform float m_RingInner, m_RingOuter;
#endif
uniform vec3 m_Axis, m_East0, m_Front0, m_SunDir, m_SunColor, m_RimColor, m_Ambient, m_EdgeColor, m_SunsetColor;
uniform float m_Rot, m_CloudRot, m_Soft, m_Gamma, m_Limb, m_Bump, m_RimStrength, m_RimPower, m_Alpha, m_Grain, m_SlopeScale, m_Desat, m_Lift,
        m_Haze, m_Twilight, m_CityLights;
varying vec3 vDir;
varying vec3 vWorld;
const float PI = 3.14159265;

vec2 lonLat(vec3 n, float rot) {
    float lat = asin(clamp(dot(n, m_Axis), -1.0, 1.0));
    float lon = atan(dot(n, m_East0), dot(n, m_Front0)) - rot;
    return vec2(lon / (2.0 * PI) + 0.5, 0.5 - lat / PI);
}

// equirect lookup with seam-safe derivatives (no mip pop at the date line)
vec4 sampleEq(sampler2D t, vec2 uv) {
    vec2 dx = dFdx(uv), dy = dFdy(uv);
    dx.x -= floor(dx.x + 0.5);
    dy.x -= floor(dy.x + 0.5);
    return textureGrad(t, vec2(fract(uv.x), uv.y), dx, dy);
}

float terminator(float x) {
    float s = max(m_Soft, 1e-3);
    float d = x >= s ? x : (x <= -s ? 0.0 : (x + s) * (x + s) / (4.0 * s));
    return pow(clamp(d, 0.0, 1.0), m_Gamma);
}

#ifdef RINGS
float ringShadow(vec3 p) {
    float an = dot(m_Axis, m_SunDir);
    if (abs(an) < 1e-4) return 1.0;
    float t = -dot(m_Axis, p) / an;
    if (t <= 0.0) return 1.0;
    float rq = length(p + t * m_SunDir);
    if (rq < m_RingInner || rq > m_RingOuter) return 1.0;
    vec4 rc = texture2D(m_RingMap, vec2((rq - m_RingInner) / (m_RingOuter - m_RingInner), 0.5));
    float opEff = 1.0 - pow(1.0 - min(0.999, rc.a), 1.0 / max(0.08, abs(an)));
    return 1.0 - 0.9 * opEff;
}
#endif

void main() {
    vec3 n = normalize(vDir);
    vec3 V = normalize(g_CameraPosition - vWorld);
    vec3 L = m_SunDir;
    float ndl = dot(n, L);
    float mu = clamp(dot(n, V), 0.0, 1.0);
    float limb = m_Limb > 0.0 ? pow(max(0.02, mu), m_Limb) : 1.0;

#ifdef CLOUDS
    vec2 cuv = lonLat(n, m_CloudRot);
    vec4 cd = sampleEq(m_DetailMap, cuv);
    float cl = cd.z, thick = cd.x;
    // body-fixed fractal detail in the cloud frame: feathers and erodes the edges (and only the edges), so the deck
    // stays soft and lumpy when the camera closes in; faded out where it would alias
    float clat = (0.5 - cuv.y) * PI, clon = (cuv.x - 0.5) * 2.0 * PI;
    vec3 bd = vec3(cos(clat) * sin(clon), sin(clat), cos(clat) * cos(clon));
    float fw = length(fwidth(bd)) * 300.0;
    float nz = g3uNoise3(bd * 120.0) * 0.55 + g3uNoise3(bd * 300.0 + 5.0) * 0.45 * (1.0 - smoothstep(0.4, 1.2, fw));
    cl = clamp(cl + 1.1 * nz * cl * (1.0 - cl) * (1.0 - smoothstep(0.6, 2.0, fw * 0.4)), 0.0, 1.0);
    // relief: the cloud tops (height ~ cover x thickness) a little toward the Sun; taller there = self-shadowed
    vec3 T = cross(m_Axis, n);
    T /= max(length(T), 1e-4);
    vec3 U = cross(n, T);
    float cosLat = max(0.08, cos(clat));
    vec2 off = vec2(dot(T, L) / (cosLat * 2.0 * PI), -dot(U, L) / PI) * 0.004;
    vec4 cs = sampleEq(m_DetailMap, cuv + off);
    float hHere = cd.z * (0.35 + 0.65 * thick), hSun = cs.z * (0.35 + 0.65 * cs.x);
    float relief = clamp(1.0 - (hSun - hHere) * 1.6 / max(ndl + 0.12, 0.12), 0.5, 1.2);
    // cloud tops stay lit a little past the ground terminator, in reddened light
    float lit = terminator(ndl + 0.03);
    vec3 tint = mix(mix(vec3(1.0), m_SunsetColor, 0.9), vec3(1.0), smoothstep(-0.03, 0.3, ndl));
    vec3 col = vec3(0.93, 0.95, 0.98) * (0.86 + 0.3 * thick) * lit * relief * tint * m_SunColor * (0.75 + 0.25 * limb);
    float a = cl * smoothstep(0.0, 0.25, mu + 0.05);
    gl_FragColor = vec4(col, a * m_Alpha);
    return;
#else
    vec2 uv = lonLat(n, m_Rot);
    vec4 base = sampleEq(m_ColorMap, uv);
    vec3 alb = base.rgb;
    // per-body grade against the filmic finish (its toe deepens and saturates dark, warm albedos)
    alb = mix(vec3(dot(alb, vec3(0.2126, 0.7152, 0.0722))), alb, 1.0 - m_Desat);
    alb = alb + (1.0 - alb) * m_Lift * alb;
    // fine body-fixed detail so magnified texels never read as blur: zonal streaks on giants, regolith elsewhere
    if (m_Grain > 0.0) {
        float lat = (0.5 - uv.y) * PI, lon = (uv.x - 0.5) * 2.0 * PI;
        vec3 bd = vec3(cos(lat) * sin(lon), sin(lat), cos(lat) * cos(lon));
        float g;
        if (m_Limb > 0.0) {
            vec3 sp = bd * vec3(40.0, 260.0, 40.0);
            g = g3uNoise3(sp) * 0.55 + g3uNoise3(sp * vec3(2.1, 2.3, 2.1) + 7.0) * 0.3 + g3uNoise3(sp * 4.3 + 3.0) * 0.15;
        } else {
            vec3 sp = bd * 90.0;
            g = g3uNoise3(sp) * 0.5 + g3uNoise3(sp * 2.2 + 7.0) * 0.3 + g3uNoise3(sp * 4.7 + 3.0) * 0.2;
        }
        alb *= 1.0 + m_Grain * g;
    }
    float ndlB = ndl;
#ifdef DETAIL
    vec4 det = sampleEq(m_DetailMap, uv);
    vec3 T = cross(m_Axis, n);
    float tl = length(T);
    if (tl > 1e-4 && m_Bump > 0.0) {
        T /= tl;
        vec3 U = cross(n, T);
        vec2 e = det.xw * 2.0 - 1.0; // two-channel slope map (G3UTex), sampled as (x, x, x, y)
        vec2 sl = sign(e) * e * e * m_SlopeScale;
        ndlB = ndl - m_Bump * (sl.x * dot(T, L) + sl.y * dot(U, L));
    }
#endif
    float lit = terminator(ndlB);
    float lit2 = smoothstep(-0.22, 0.4, ndl);
    float rimA = min(0.95, m_RimStrength * pow(1.0 - mu, m_RimPower) * lit2);
    float sh = 1.0;
#ifdef RINGS
    if (ndl > -0.1) sh = ringShadow(n);
#endif
    vec3 col = alb * lit * limb * sh * (1.0 - rimA) * m_SunColor + m_RimColor * rimA * m_SunColor * sh;
    if (m_Haze > 0.0) {
        // an optically thick haze is a scattering layer, not a surface: light diffuses round the terminator, the
        // limb brightens instead of darkening, and the thin violet haze top shows edge-on at the very rim
        float litH = smoothstep(-0.3, 0.5, ndl) * (0.55 + 0.45 * terminator(ndl));
        vec3 hz = alb * litH * (0.72 + 0.5 * pow(1.0 - mu, 1.6)) * m_SunColor * sh;
        col = mix(col, hz, m_Haze);
        col += m_EdgeColor * m_SunColor * pow(1.0 - mu, 7.0) * smoothstep(-0.25, 0.3, ndl) * m_Haze;
    }
#ifdef EARTH
    // cloud shadows (the cloud deck sits a little above the ground, toward the Sun)
    vec3 ns = normalize(n + L * 0.012 / max(ndl, 0.15));
    vec4 csh = sampleEq(m_DetailMap, lonLat(ns, m_CloudRot));
    float cHere = sampleEq(m_DetailMap, lonLat(n, m_CloudRot)).z;
    col *= 1.0 - csh.z * (0.22 + 0.4 * csh.x);
    // sunlight near the terminator has crossed a lot of air: warm it
    col *= mix(mix(vec3(1.0), m_SunsetColor, 0.6), vec3(1.0), smoothstep(0.0, 0.3, ndl));
    // ocean glint
    float ocean = base.a;
    vec3 H = normalize(L + V);
    float nh = max(dot(n, H), 0.0);
    float fres = 0.6 + 0.4 * pow(1.0 - mu, 3.0);
    float sp = (pow(nh, 90.0) * 0.9 + pow(nh, 14.0) * 0.12) * smoothstep(0.0, 0.2, ndl) * fres;
    col += m_SunColor * vec3(1.0, 0.95, 0.85) * sp * ocean * (1.0 - cHere) * 1.6;
    // blue atmospheric haze over the day side
    col = mix(col, m_RimColor * lit * m_SunColor, 0.10 + 0.25 * pow(1.0 - mu, 2.0));
    // city lights on the night side
    float night = det.w * smoothstep(0.06, -0.16, ndl) * (1.0 - 0.8 * cHere) * m_CityLights;
    col += vec3(1.0, 0.66, 0.32) * night * 1.4;
    // twilight: near the limb the air is seen edge-on; around the terminator it carries the reddened grazing light
    // (orange-red low, blue above), strongest when looking toward the hidden Sun (forward scattering)
    float graze = pow(1.0 - mu, 3.0);
    float band = smoothstep(-0.32, -0.02, ndl) * (1.0 - smoothstep(0.05, 0.4, ndl));
    float fwd = dot(-V, L);
    float ph = 0.25 + 4.5 * pow(max(fwd, 0.0), 4.0);
    vec3 twc = mix(m_SunsetColor, m_RimColor * 1.4, smoothstep(-0.12, 0.2, ndl));
    col += twc * m_SunColor * graze * band * ph * m_Twilight * 1.2;
#endif
    col += alb * m_Ambient;
    gl_FragColor = vec4(col, m_Alpha);
#endif
}
