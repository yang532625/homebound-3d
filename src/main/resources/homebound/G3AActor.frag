// HOMEBOUND 3D actors: the R3 offline BRDF ported to the GPU (anisotropic GGX, clear coat, thin-film iridescence,
// translucency, sheen) lit by the shared Sun and the analytic studio environment of the 2D bakes, plus a
// procedural sky cube for real reflections and per-pixel detail (hex heat-shield tiles, brushed steel, wet micro bump).
#import "homebound/G3ACommon.glsllib"

uniform vec3 g_CameraPosition;
uniform float m_Flash;
uniform float m_Emis;
uniform vec3 m_EmisTint;
uniform float m_GlowAmt;
uniform vec3 m_RigCam;
uniform vec3 m_RigFill;
uniform float m_SunGlow;
uniform float m_Sun;
uniform float m_Exposure;
uniform vec3 m_Rim;
uniform float m_Dim;
uniform int m_Debug;
uniform float m_Seed;
uniform float m_RockR;
#ifdef HAS_SKY
uniform samplerCube m_Sky;
uniform float m_SkyAmt;
#endif
#ifdef OUTLINE
uniform vec4 m_OutlineColor;
#endif
uniform float m_RimGlow;
// dynamic point lights shared by every actor (explosion flashes, the HALCYON's engine spill):
// XP = world position + radius, XC = linear colour * intensity (0 = off)
uniform vec4 m_XP0, m_XP1, m_XP2, m_XP3;
uniform vec4 m_XC0, m_XC1, m_XC2, m_XC3;

vec3 xLight(vec4 P, vec4 C, vec3 wp, vec3 N, vec3 V, vec3 alb, float metal, float rough, vec3 f0) {
    if (C.r + C.g + C.b <= 0.0 || P.w <= 0.0) return vec3(0.0);
    vec3 Lv = P.xyz - wp;
    float d2 = dot(Lv, Lv);
    float fall = clamp(1.0 - d2 / (P.w * P.w), 0.0, 1.0);
    if (fall <= 0.0) return vec3(0.0);
    fall *= fall;
    vec3 Ld = Lv * inversesqrt(max(d2, 1e-4));
    float nl = max(0.0, dot(N, Ld) * 0.8 + 0.2);
    vec3 H = normalize(Ld + V);
    float sh = mix(6.0, 90.0, 1.0 - rough);
    float sp = pow(max(0.0, dot(N, H)), sh) * (sh + 2.0) / 16.0;
    return C.rgb * fall * (alb * (1.0 - metal) * nl + f0 * (nl * 0.4 + sp));
}

in vec3 wPos;
in vec3 wN;
in vec3 wGN;
in vec3 wT;
in vec3 oPos;
in vec4 vCol;
in vec4 vA;
in vec4 vB;
in vec3 vE;
in vec3 vX;
in float vCls;

out vec4 outColor;

const float PI = 3.14159265;
// world direction toward the Sun: screen (-0.55, -0.45) and +0.7 toward the viewer
const vec3 LW = vec3(-0.55, 0.7, -0.45) / 1.0062;
const vec3 SUNC = vec3(1.0, 0.95, 0.88);
const vec3 SPACE = vec3(0.006, 0.008, 0.016);
// R3 fill direction (view space 0.62, 0.52, 0.35) in world terms
const vec3 FILLW = vec3(0.62, 0.35, 0.52) / 0.8826;

/** R3.envAnalytic: camera-side softbox dome + cool fill + Sun glow, prefiltered for roughness a. */
vec3 envA(vec3 d, float a) {
    float a2 = a * a;
    float cz = max(0.0, d.y);
    // broader than the 2D rig: the hulls bank in 3D and must keep catching the softbox
    float eb = 1.5 / (1.0 + 4.5 * a2), es2 = 11.0 / (1.0 + 33.0 * a2);
    float cam = pow(cz, eb) * (eb + 1.0) / 2.5 * 0.45 + pow(cz, es2) * (es2 + 1.0) / 12.0 * 0.9;
    float fd = max(0.0, dot(d, FILLW));
    float ef = 2.0 / (1.0 + 6.0 * a2);
    float fill = pow(fd, ef) * (ef + 1.0) / 3.0;
    float es = 6.0 / (1.0 + 18.0 * a2);
    float sd = max(0.0, dot(d, LW));
    float sg = pow(sd, es) * (es + 1.0) / 7.0;
    // studio ring: a soft band around the horizon of the camera dome so the flanks of curved metal read too
    float ring = exp(-pow((cz - 0.42) / (0.22 + a), 2.0)) * 0.32 * g3Smooth(0.8, 0.3, a);
    vec3 e = SPACE + m_RigCam * (cam + ring) + m_RigFill * fill + SUNC * sg * m_SunGlow;
#ifdef HAS_SKY
    e += textureLod(m_Sky, d, a * 6.0).rgb * m_SkyAmt;
#endif
    return e;
}

float g1(float x, float a) {
    float a2 = a * a;
    return 2.0 * x / (x + sqrt(a2 + (1.0 - a2) * x * x));
}

/** Hex cell of a pointy-top grid: xy = centre, z = distance to the edge, w unused; ij = cell indices. */
vec3 hexCell(vec2 p, float size, out ivec2 ij) {
    float q = (0.57735027 * p.x - 0.33333333 * p.y) / size;
    float r = (0.66666667 * p.y) / size;
    float cx = q, cz = r, cy = -q - r;
    float rx = floor(cx + 0.5), ry = floor(cy + 0.5), rz = floor(cz + 0.5);
    float dx = abs(rx - cx), dy = abs(ry - cy), dz = abs(rz - cz);
    if (dx > dy && dx > dz) rx = -ry - rz;
    else if (dy > dz) ry = -rx - rz;
    else rz = -rx - ry;
    float hx = size * 1.7320508 * (rx + rz * 0.5), hy = size * 1.5 * rz;
    vec2 o = p - vec2(hx, hy);
    float ap = size * 0.8660254;
    float p1 = abs(o.x), p2 = abs(o.x * 0.5 + o.y * 0.8660254), p3 = abs(o.x * 0.5 - o.y * 0.8660254);
    ij = ivec2(int(rx), int(rz));
    return vec3(hx, hy, ap - max(p1, max(p2, p3)));
}

void main() {
#ifdef OUTLINE
    outColor = m_OutlineColor;
    return;
#else
    vec3 alb = vCol.rgb;
    float metal = vCol.a;
    float rough = vA.x, aniso = vA.y, clear = vA.z, clearRough = vA.w;
    float irid = vB.x, sheen = vB.y, cavity = vB.z, transl = vB.w;
    vec3 N = normalize(wN);
    vec3 GN = normalize(wGN);
    if (!gl_FrontFacing) { N = -N; GN = -GN; }
    vec3 T = normalize(wT - N * dot(wT, N));
    vec3 B = cross(N, T);
    float dt = 0.0, db = 0.0;
    int cls = int(vCls + 0.5);

    // ---------------------------------------------------------------- per-pixel material detail
    if (cls == 1 && oPos.x > -24.0) {
        // HALCYON hull: black hex heat-shield tiles on the port side, brushed stainless steel elsewhere
        float x = oPos.x;
        float phi = atan(-oPos.y, oPos.z);
        float arc = phi * 7.6;
        bool winBand = x > 9.6 && x < 11.4 && abs(phi) < 1.25;
        if (!winBand) {
            ivec2 ij;
            vec3 hx = hexCell(vec2(x, arc), 2.1, ij);
            bool tiled = hx.y / 7.6 > 0.18 && x > -23.6 && x < 28.0;
            if (tiled) {
                float edge = hx.z;
                float tone = 0.010 + 0.008 * g3HashI(ij.x, ij.y, 5);
                if (g3HashI(ij.x, ij.y, 9) > 0.965) tone = 0.035;
                if (edge < 0.13) { alb = vec3(0.004); rough = 0.95; cavity = 0.3; }
                else {
                    alb = vec3(tone, tone * 0.98, tone * 0.97);
                    rough = 0.62 + 0.16 * g3HashI(ij.x, ij.y, 3);
                    float k = g3Smooth(0.43, 0.13, edge) * 0.25;
                    dt = (x - hx.x) * k; db = -(arc - hx.y) * k;
                    cavity = 1.0;
                }
                metal = 0.0; aniso = 0.0; sheen = 0.12; clear = 0.0;
            } else {
                // brushed steel: streaks far finer than the vertex spacing
                float streak = g3Noise(vec3(x * 0.22, arc * 5.5, 3.1)) * 0.6 + g3Noise(vec3(x * 0.06, arc * 2.2, 8.4)) * 0.4;
                float fine = g3Noise(vec3(x * 0.9, arc * 22.0, 1.7));
                float soot = g3Smooth(-12.0, -23.5, x) * (0.45 + 0.55 * g3Fbm(vec3(x * 0.35, arc * 0.8, 2.2), 3));
                float heat = g3Smooth(-15.0, -23.5, x);
                float ri = floor((x + 22.0) / 3.7);
                float rt = g3HashI(int(ri), 3, 1) - 0.5;
                float br = 0.92 + 0.12 * rt + 0.16 * (streak - 0.5) + 0.05 * (fine - 0.5);
                vec3 st = vec3(0.6445, 0.6584, 0.6867) * br;   // linear #D2D4D8
                st *= vec3(1.0 - 0.55 * soot, 1.0 - 0.57 * soot, 1.0 - 0.6 * soot);
                st *= vec3(1.0 + 0.10 * heat, 1.0, 1.0 - 0.12 * heat);
                alb = st;
                metal = 1.0;
                rough = clamp(0.24 + 0.06 * rt + 0.10 * (streak - 0.5) + 0.06 * (fine - 0.5) + 0.18 * soot, 0.05, 1.0);
                aniso = -0.6;
            }
        }
    } else if (cls == 4) {
        ivec2 ij;
        vec2 fp = vec2(oPos.x, abs(oPos.y));
        vec3 hx = hexCell(fp, 2.0, ij);
        float tone = 0.010 + 0.008 * g3HashI(ij.x, ij.y, 7);
        if (hx.z < 0.13) { alb = vec3(0.004); rough = 0.9; cavity = 0.6; }
        else {
            alb = vec3(tone, tone, tone * 1.03); rough = 0.65;
            float k = g3Smooth(0.45, 0.15, hx.z) * 0.25;
            dt = (fp.x - hx.x) * k; db = (fp.y - hx.y) * k;
        }
        metal = 0.0; sheen = 0.12;
    } else if (cls == 3) {
        float streak = g3Noise(vec3(oPos.x * 0.2, abs(oPos.y) * 4.5, 1.7));
        float fine = g3Noise(vec3(oPos.x * 1.0, abs(oPos.y) * 18.0, 4.2));
        alb *= 1.0 + 0.12 * (streak - 0.5) + 0.06 * (fine - 0.5);
        rough = clamp(rough + 0.05 * (fine - 0.5), 0.05, 1.0);
    }
    vec3 emPix = vec3(0.0);
    float emOverride = 0.0;
    if (cls == 6) {
        // molten rock: thin white-hot fissures with an orange halo bleeding into a dark basalt crust
        float k = 1.0 / max(6.0, m_RockR * 0.35);
        float c1 = g3Ridge(oPos * k * 0.95 + vec3(m_Seed, 0.0, 0.0));
        float c2 = g3Ridge(oPos * k * 3.4 - vec3(m_Seed, 0.0, 0.0));
        float core = g3Smooth(0.962, 0.995, c1);
        float halo = g3Smooth(0.86, 0.975, c1);
        float fine = g3Smooth(0.972, 0.996, c2) * 0.6;
        float h = g3Fbm(oPos * k * 2.4 + vec3(m_Seed + 5.0, 0.0, 0.0), 3);
        alb = vec3(0.022 + 0.014 * h, 0.018 + 0.01 * h, 0.017 + 0.009 * h) * (1.0 - 0.5 * halo);
        rough = mix(0.8, 0.45, halo); metal = 0.0; sheen = 0.2; clear = 0.0; irid = 0.0;
        cavity = 1.0 - 0.35 * halo;
        emPix = vec3(3.4, 1.7, 0.55) * core + vec3(1.1, 0.18, 0.02) * halo * halo + vec3(1.6, 0.35, 0.05) * fine;
        emOverride = 1.0;
    } else if (cls == 7) {
        // crystal-bearing rock: crisp violet crystal seams
        float k = 1.0 / max(5.0, m_RockR * 0.3);
        float v = g3Ridge(oPos * k + vec3(m_Seed, 0.0, 0.0));
        float f = g3Smooth(0.925, 0.965, v);
        alb = mix(alb, vec3(0.30, 0.12, 0.72), f);
        rough = mix(rough, 0.08, f); clear = max(clear, f); irid = 0.45 * f; sheen *= 1.0 - f;
        emPix = vec3(0.16, 0.05, 0.5) * f * (0.5 + 0.5 * g3Smooth(0.96, 0.995, v));
        emOverride = 1.0;
    }
    if (dt != 0.0 || db != 0.0) {
        N = normalize(N - dt * T - db * B);
        T = normalize(T - N * dot(T, N));
        B = cross(N, T);
    }
    if (cls == 9) {
        // ice: deep blue glass with frosted patches, crisp facets (face normals)
        float lum = dot(alb, vec3(0.3, 0.5, 0.2));
        float frost = g3Smooth(0.16, 0.34, lum);
        alb = mix(vec3(0.016, 0.034, 0.055), vec3(0.40, 0.47, 0.53), frost) * (0.85 + 0.3 * cavity);
        rough = mix(0.07, 0.42, frost); clear = 1.0 - 0.6 * frost; clearRough = 0.03; metal = 0.0;
        vec3 fn = normalize(cross(dFdx(wPos), dFdy(wPos)));
        if (dot(fn, N) < 0.0) fn = -fn;
        N = normalize(mix(N, fn, 0.9));
        T = normalize(T - N * dot(T, N));
        B = cross(N, T);
    }
    if (cls == 2 || cls == 5 || cls == 6 || cls == 7) {
        // wet chitin micro-relief / rock grit: a small noise perturbation of the normal
        float f = cls == 2 ? 1.3 : 0.55;
        float amp = cls == 2 ? 0.10 : 0.2;
        vec3 q = oPos * f;
        vec3 g = vec3(g3Noise(q + vec3(3.1, 0.0, 0.0)), g3Noise(q + vec3(0.0, 7.3, 0.0)), g3Noise(q + vec3(0.0, 0.0, 11.9))) - 0.5;
        N = normalize(N + (g - N * dot(g, N)) * amp * 2.0);
        T = normalize(T - N * dot(T, N));
        B = cross(N, T);
    }

    // ---------------------------------------------------------------- BRDF (R3.render, per pixel)
    vec3 V = normalize(g_CameraPosition - wPos);
    vec3 L = LW;
    float NdV = max(1e-3, dot(N, V));
    float NdL = dot(N, L);
    rough = clamp(rough, 0.03, 1.0);
    vec3 f0 = mix(vec3(0.04), alb, metal);
    if (cls == 2) irid *= 0.55;
    if (irid > 0.0) {
        float ph = (1.0 - NdV) * 1.6 + 0.55 + 0.25 * g3Noise(oPos * 0.12);
        vec3 ir = 0.5 + 0.5 * cos(6.2832 * (ph + vec3(0.0, 0.33, 0.67)));
        f0 = mix(f0, f0 * 0.6 + ir * 0.11, irid);
    }
    float occ = cavity;
    vec3 sun = m_Sun * SUNC;
    vec3 c = vec3(0.0);
    float wrap = transl * 0.5;
    float NdLw = (NdL + wrap) / (1.0 + wrap);
    // soft self-shadow: geometric normal facing away from the Sun darkens bumped detail
    float shadow = g3Smooth(-0.15, 0.12, dot(GN, L) + wrap);
    if (NdLw > 0.0) {
        vec3 H = normalize(L + V);
        float NdH = max(0.0, dot(N, H));
        float VdH = max(0.0, dot(V, H));
        float a = rough * rough;
        float at = max(0.002, a * (1.0 - aniso)), ab = max(0.002, a * (1.0 + aniso));
        float TdH = dot(T, H), BdH = dot(B, H);
        float q = (TdH * TdH) / (at * at) + (BdH * BdH) / (ab * ab) + NdH * NdH;
        float D = 1.0 / (PI * at * ab * q * q);
        float nl0 = max(1e-3, NdL);
        float ga = sqrt(at * ab);
        float G = g1(NdV, ga) * g1(nl0, ga);
        float fw = pow(1.0 - VdH, 5.0);
        vec3 F = f0 + (1.0 - f0) * fw;
        float spec = NdL > 0.0 ? min(60.0, D * G / (4.0 * NdV * nl0) * NdL) : 0.0;
        float diff = NdLw * (1.0 - metal);
        c += (alb * diff * (1.0 - F * 0.5) + spec * F) * sun * shadow;
        if (clear > 0.0 && NdL > 0.0) {
            float ca = clearRough * clearRough;
            float q2 = NdH * NdH * (ca * ca - 1.0) + 1.0;
            float Dc = ca * ca / (PI * q2 * q2);
            float Gc = g1(NdV, ca) * g1(nl0, ca);
            float Fc = 0.04 + 0.96 * fw;
            c += min(80.0, Dc * Gc / (4.0 * NdV * nl0) * NdL) * Fc * clear * shadow * sun;
        }
    }
    // ambient diffuse
    vec3 envD = envA(N, 1.0);
    c += alb * (1.0 - metal) * envD * occ * 0.9;
    // specular environment
    vec3 R = reflect(-V, N);
    if (aniso != 0.0) {
        float bend = aniso * rough * 0.6;
        R = normalize(R - B * dot(R, B) * bend);
    }
    vec3 envS = envA(R, rough);
    float fr = pow(1.0 - NdV, 5.0);
    vec3 E = f0 + (max(vec3(1.0 - rough), f0) - f0) * fr;
    float so = min(1.0, occ * 1.15);
    c += envS * E * so;
    if (clear > 0.0) {
        vec3 envC = envA(reflect(-V, N), clearRough);
        c += envC * (0.04 + 0.96 * fr) * clear * so;
    }
    if (transl > 0.0) {
        float back = max(0.0, -NdL) * 0.25 + pow(1.0 - NdV, 2.0) * 0.35;
        c += alb * transl * back * m_Sun * 0.35 * SUNC;
    }
    if (sheen > 0.0) {
        float rim = pow(1.0 - NdV, 3.0) * sheen * max(0.15, NdLw);
        c += rim * alb * m_Sun * 0.5;
    }
    // readability rim (keeps dark hulls separated from black space and from bright planets)
    float rimF = pow(1.0 - NdV, 3.0) * (0.4 + 0.6 * occ);
    c += m_Rim * rimF;
    // explosion flashes and engine spill
    c += xLight(m_XP0, m_XC0, wPos, N, V, alb, metal, rough, f0) + xLight(m_XP1, m_XC1, wPos, N, V, alb, metal, rough, f0)
       + xLight(m_XP2, m_XC2, wPos, N, V, alb, metal, rough, f0) + xLight(m_XP3, m_XC3, wPos, N, V, alb, metal, rough, f0);
    c *= m_Dim;

    vec3 em = mix(vE + vX * m_Emis * m_EmisTint, emPix * m_Emis, emOverride);
    if (cls == 8) {
        // embedded crystal prisms: glowing from within
        em += vec3(0.4, 0.12, 1.0) * (0.3 + 0.7 * pow(1.0 - NdV, 2.0)) * m_Emis;
    }
    if (cls == 9) {
        // light scattered inside the ice body
        float fres = pow(1.0 - NdV, 2.0);
        c += vec3(0.035, 0.075, 0.12) * (0.3 + 0.7 * fres) * (0.6 + transl) + vec3(0.25, 0.4, 0.5) * pow(1.0 - NdV, 5.0) * 0.6;
    }
    c += em;
    c = mix(c, vec3(1.0, 0.97, 0.95), clamp(m_Flash, 0.0, 1.0) * 0.6);
    if (m_Debug == 1) c = N * 0.5 + 0.5;
    else if (m_Debug == 2) c = alb;
    else if (m_Debug == 3) c = envS * E;
    else if (m_Debug == 4) c = vec3(rough, metal, aniso * 0.5 + 0.5);
    else if (m_Debug == 5) c = GN * 0.5 + 0.5;
    else if (m_Debug == 6) c = V * 0.5 + 0.5;
    else if (m_Debug == 7) c = envA(vec3(0.0, 1.0, 0.0), rough);
#ifdef GLOW_PASS
    outColor = vec4(g3GlowOut((em * m_GlowAmt + vec3(0.25) * m_Flash + m_Rim * rimF * m_RimGlow) * m_Exposure), 1.0);
#else
    outColor = vec4(c * m_Exposure, 1.0);
#endif
#endif
}
