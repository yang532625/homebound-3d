// HOMEBOUND 3D actors: procedural billboard shapes. Output is premultiplied: rgb is added light, a darkens what
// is behind (smoke, the dark rim of enemy plasma, the backing of telegraph lines).
#import "homebound/G3ACommon.glsllib"

uniform float m_GlowAmt;
uniform float m_Exposure;
#ifdef HAS_TEX
uniform sampler2D m_Tex;
#endif

in vec2 uv;
in vec4 col;
in vec4 prm;
out vec4 outColor;

const float PI = 3.14159265;

float gauss(float x) { return exp(-x * x); }

vec3 invAces(vec3 y) {
    y = clamp(y, 0.0, 0.985);
    vec3 a = 2.43 * y - 2.51, b = 0.59 * y - 0.03, c = 0.14 * y;
    return (-b - sqrt(max(vec3(0.0), b * b - 4.0 * a * c))) / (2.0 * a);
}

// temperature (0 cold .. 1+ white-hot) to emitted light: black body from deep red through orange to white
vec3 blackbody(float T) {
    T = max(T, 0.0);
    vec3 c = vec3(0.0);
    c = mix(c, vec3(0.55, 0.035, 0.008), g3Smooth(0.10, 0.30, T));
    c = mix(c, vec3(2.4, 0.62, 0.10), g3Smooth(0.30, 0.55, T));
    c = mix(c, vec3(5.0, 2.6, 0.75), g3Smooth(0.55, 0.78, T));
    c = mix(c, vec3(8.5, 7.4, 6.2), g3Smooth(0.78, 1.05, T));
    return c;
}

// light from the Sun in billboard space (local x right, local y down the screen, z toward the camera)
const vec3 SUN_B = vec3(-0.55, -0.45, 0.70) / 1.0062;

void main() {
    int shape = int(prm.x + 0.5);
    vec3 rgb = vec3(0.0);
    float a = 0.0;
    float glowK = 1.0;
    float I = col.a;
    if (shape == 0) {                       // soft glow
        float d = length(uv) / prm.y;
        float i = (exp(-d * d * 5.0) * 0.75 + 0.25 * pow(max(0.0, 1.0 - d), 2.0)) * step(d, 1.0);
        rgb = col.rgb * i * I;
    } else if (shape == 1) {                // hot dot
        float d = length(uv) / prm.y;
        float i = g3Smooth(1.0, 0.45, d);
        float core = g3Smooth(0.55, 0.0, d);
        rgb = (col.rgb * i + vec3(0.6) * core * prm.z) * I;
    } else if (shape == 2) {                // spark streak (tail at x = 0, head at x = len)
        float len = max(prm.z, 0.01);
        float px = clamp(uv.x, 0.0, len);
        float d = length(vec2(uv.x - px, uv.y)) / prm.y;
        float along = px / len;
        float i = exp(-d * d * 2.2) * (0.3 + 0.7 * along);
        float core = exp(-d * d * 10.0) * prm.w * along;
        rgb = (col.rgb * i * 1.4 + vec3(1.0, 0.97, 0.92) * core * 1.6) * I;
    } else if (shape == 3) {                // shockwave ring: soft leading edge, a faint lensing band behind it
        float d = length(uv);
        float rr = prm.y;
        float ang = atan(uv.y, uv.x);
        float n = g3Noise(vec3(cos(ang) * 4.0 + rr * 0.01, sin(ang) * 4.0, rr * 0.02));
        float wide = 0.15 * gauss((d - rr) / max(1.4, prm.z * 0.8)) * (0.4 + 1.2 * n);
        float thin = 0.32 * gauss((d - rr) / max(1.0, prm.w * 1.1)) * (0.5 + 1.0 * n);
        float band = gauss((d - rr + max(2.0, prm.z) * 1.4) / max(1.5, prm.z * 1.1)) * step(d, rr);
        rgb = col.rgb * (wide + thin) * I * 1.2 + vec3(0.9, 0.95, 1.0) * thin * I * I * 0.35;
        a = band * 0.10 * I;
        glowK = 0.7;
    } else if (shape == 4) {                // turbulent fireball: white-hot core cooling to embers and smoke
        vec2 q = uv / prm.y;
        float age = prm.z;
        float sd = prm.w;
        float d = length(q);
        float n = g3Fbm(vec3(q * 2.1 + sd * 7.0, age * 1.7 + sd), 4);
        float n2 = g3Noise(vec3(q * 6.0 - sd, age * 3.0));
        float dens = g3Smooth(1.0, 0.45, d + (n - 0.5) * 0.85 + (n2 - 0.5) * 0.15);
        float temp = (1.0 - age) * 1.45 - d * 0.7 + (n - 0.5) * 0.9 + 0.1;
        vec3 hot = vec3(1.0, 0.88, 0.7) * 7.0;
        vec3 mid = mix(col.rgb, vec3(1.0, 0.5, 0.16), 0.45) * 3.6;
        vec3 ember = vec3(0.7, 0.16, 0.04) * 1.1;
        vec3 e = temp > 0.75 ? mix(mid, hot, g3Smooth(0.75, 1.15, temp))
               : temp > 0.35 ? mix(ember, mid, g3Smooth(0.35, 0.75, temp))
               : ember * g3Smooth(0.0, 0.35, temp);
        float smoke = g3Smooth(0.5, -0.1, temp) * 0.8;
        a = dens * smoke * I;
        rgb = e * dens * I + vec3(0.03, 0.026, 0.035) * a;
        glowK = 0.8;
    } else if (shape == 5) {                // smoke puff (lit from the upper left)
        vec2 q = uv / prm.y;
        float d = length(q);
        float n = g3Fbm(vec3(q * 1.8 + prm.w * 5.0, prm.z), 4);
        float dens = g3Smooth(1.0, 0.15, d + (n - 0.5) * 0.9);
        float shade = 0.65 + 0.55 * clamp(-q.x * 0.55 - q.y * 0.45 + (n - 0.5) * 0.8, -1.0, 1.0);
        a = dens * I;
        rgb = (col.rgb * 1.7 + vec3(0.012, 0.012, 0.016)) * shade * a;
        glowK = 0.0;
    } else if (shape == 6) {                // muzzle flash along +x
        vec2 q = uv / prm.y;
        float core = exp(-dot(q, q) * 9.0);
        float lobe = exp(-((q.x - 0.5) * (q.x - 0.5) * 3.2 + q.y * q.y * 26.0)) * step(-0.1, q.x);
        float side = exp(-(q.x * q.x * 36.0 + q.y * q.y * 2.6)) * 0.45;
        float i = core * 1.6 + lobe + side;
        rgb = mix(col.rgb, vec3(1.0), clamp(core * 1.2, 0.0, 1.0)) * i * I * 2.0;
    } else if (shape == 7) {                // enemy plasma orb: dark outline + halo, hot red/pink shell, white-pink core
        float r = prm.y;
        float d = length(uv);
        float pulse = prm.z;
        float ol = r + 2.6;                                    // outer edge of the dark outline
        float rim = g3Smooth(r * 0.35, r * 0.9, d) * g3Smooth(r * 1.04, r * 0.84, d);
        float body = g3Smooth(r, r * 0.2, d);
        float core = g3Smooth(r * 0.58, r * 0.06, d);
        float edge = exp(-pow((d - ol - 1.3) / 1.1, 2.0));      // thin hot rim outside the outline: reads on dark space
        float inside = g3Smooth(ol + 0.9, ol - 0.6, d);
        float halo = exp(-pow(max(0.0, d - ol) / (r * 0.9 + 2.0), 2.0)) * step(ol, d);
        a = inside * 0.94 + halo * 0.38 * (1.0 - inside);
        rgb = col.rgb * (rim * 2.8 + body * 1.0) + col.rgb * (edge * 0.9 + halo * (0.25 + 0.2 * pulse))
            + vec3(1.0, 0.82, 0.9) * core * (2.0 + pulse);
        glowK = 0.9;
    } else if (shape == 8) {                // telegraph beam (x along, y across)
        float y = abs(uv.y);
        float wide = exp(-pow(y / prm.y, 2.0) * 2.0);
        float core = g3Smooth(prm.z + 0.8, prm.z - 0.2, y);
        float dash = prm.w < -0.5 ? 1.0 : step(fract((uv.x - prm.w) / 24.0), 14.0 / 24.0);
        float fade = g3Smooth(0.0, 18.0, uv.x);
        float back = g3Smooth(prm.z + 3.5, prm.z + 0.5, y);
        float hotc = g3Smooth(prm.z * 0.45 + 0.4, 0.0, y) * dash;
        rgb = (col.rgb * (wide * 0.35 + core * dash * 1.6) + vec3(1.0, 0.9, 0.9) * hotc * I * 1.2) * I * fade;
        a = max(core * dash * 0.35, back * 0.55) * I * fade;
    } else if (shape == 9) {                // cooldown arc, clockwise from the top
        float d = length(uv);
        float ring = g3Smooth(prm.z * 0.5 + 0.8, prm.z * 0.5 - 0.2, abs(d - prm.y));
        float ang = atan(uv.x, -uv.y);
        if (ang < 0.0) ang += 2.0 * PI;
        float show = step(ang / (2.0 * PI), prm.w);
        rgb = col.rgb * ring * show * I;
        a = ring * show * 0.25 * I;
    } else if (shape == 10) {               // methane plume with shock diamonds (x: 0 at the nozzle exit)
        float x = clamp(uv.x, 0.0, 1.0);
        float th = prm.y;
        float N = 2.0 + 3.0 * th;
        float c = cos(PI * x * N * 2.0);
        float pinch = 1.0 - 0.22 * (1.0 - x) * pow(max(0.0, -c), 4.0);
        float w = (0.26 + 0.74 * pow(x, 0.62)) * pinch;
        float r = abs(uv.y) / w;
        float n = g3Noise(vec3(x * 7.0 - prm.z * 26.0, uv.y * 2.5, prm.w * 13.0));
        float core = exp(-r * r * 3.2) * (0.8 + 0.4 * n);
        float axial = pow(1.0 - x, 1.35) * g3Smooth(0.0, 0.03, x);
        float dia = pow(max(0.0, c), 10.0) * pow(1.0 - x, 0.9) * (0.35 + 0.65 * th) * exp(-r * r * 7.0);
        float hot = exp(-r * r * 14.0) * g3Smooth(0.28, 0.0, x);
        vec3 ramp = mix(vec3(1.0, 0.82, 0.66), vec3(0.55, 0.74, 1.0), g3Smooth(0.02, 0.3, x));
        ramp = mix(ramp, vec3(0.42, 0.36, 1.0), g3Smooth(0.45, 1.0, x));
        rgb = (ramp * core * axial * (0.7 + 1.9 * th) + vec3(1.0, 0.95, 0.9) * (dia * 4.2 + hot * 2.6)) * I;
    } else if (shape == 11) {               // dev backdrop (2D background), un-tonemapped
#ifdef HAS_TEX
        rgb = invAces(texture(m_Tex, uv).rgb);
#endif
        a = 1.0;
        glowK = 0.0;
    } else if (shape == 12) {               // player tracer: white-hot slug in a coloured sheath
        float len = max(prm.z, 0.01);
        float px = clamp(uv.x, 0.0, len);
        float d = length(vec2(uv.x - px, uv.y));
        float along = px / len;
        float sheath = exp(-pow(d / prm.y, 2.0) * 1.3) * (0.15 + 0.85 * pow(along, 1.6));
        float core = exp(-pow(d / (prm.y * 0.34), 2.0)) * g3Smooth(0.25, 0.85, along);
        rgb = (col.rgb * sheath * 1.6 + vec3(1.0, 0.98, 0.95) * core * 2.6) * I;
    } else if (shape == 13) {               // ring halo (pickup aura): soft annulus
        float d = length(uv) / prm.y;
        float i = exp(-pow((d - 0.75) / 0.18, 2.0)) * 0.6 + exp(-d * d * 3.0) * 0.35;
        rgb = col.rgb * i * I * step(d, 1.0);
    } else if (shape == 14) {               // volumetric fireball: domain-warped fbm on a sphere, black-body temperature
        vec2 q = uv / prm.y;
        float d2 = dot(q, q);
        if (d2 < 1.0) {
            float burn = prm.z, sd = fract(prm.w) * 10.0, heat = floor(prm.w) / 100.0;
            float z = sqrt(1.0 - d2);
            vec3 p = vec3(q * 1.55, z * 0.9) + vec3(sd * 13.1, sd * 7.7, burn * 1.6 + sd);
            vec2 wv = vec2(g3Fbm(p * 1.3 + vec3(0.0, 0.0, burn * 0.9), 2), g3Fbm(p * 1.3 + vec3(5.2, 1.3, 2.8 - burn * 0.7), 2)) - 0.5;
            float n = g3Fbm(p * 2.1 + vec3(wv * 2.4, burn * 0.8), 4);
            float r = sqrt(d2);
            // billowing silhouette, then erosion: holes open as it burns out
            float lump = g3Fbm(vec3(q * 0.9 + sd * 3.0, burn * 0.5), 2);   // big, slow billows break the disc outline
            float dens = g3Smooth(0.92, 0.5, r + (0.5 - n) * 1.25 + (0.5 - lump) * 0.7);
            dens *= g3Smooth(burn * 0.62 - 0.08, burn * 0.62 + 0.18, n + z * 0.22);
            float T = (pow(1.0 - burn, 1.25) * (0.22 + 0.9 * z * z) + (n - 0.5) * 1.35 + (lump - 0.5) * 0.4) * heat - burn * 0.18;
            vec3 em = blackbody(T) * mix(vec3(1.0), col.rgb * 1.8 + 0.25, 0.22 * g3Smooth(0.9, 0.4, T));
            // smoke where it has cooled, lit by the Sun and from inside by the remaining fire
            vec3 N = normalize(vec3(q * 0.95 + wv * 1.4, z + 0.15));
            float lam = clamp(dot(N, SUN_B), 0.0, 1.0);
            float smoke = g3Smooth(0.42, 0.12, T) * dens;
            vec3 sc = vec3(0.028, 0.024, 0.025) + vec3(0.20, 0.18, 0.17) * lam + blackbody(T + 0.32) * 0.07;
            a = smoke * 0.9 * I;
            rgb = em * dens * I + sc * a;
        }
        glowK = 0.75;
    } else if (shape == 15) {               // billowing smoke: lit puff, fire glow underneath while young
        vec2 q = uv / prm.y;
        float d2 = dot(q, q);
        if (d2 < 1.0) {
            float age = prm.z, sd = prm.w;
            float z = sqrt(1.0 - d2);
            vec3 p = vec3(q * 1.35, z * 0.7) + vec3(sd * 9.3, sd * 3.1, age * 0.85);
            float w = g3Fbm(p * 1.7 + vec3(0.0, 0.0, age * 0.4), 2) - 0.5;
            float n = g3Fbm(p * 2.0 + vec3(w * 1.6), 4);
            float r = sqrt(d2);
            float dens = g3Smooth(1.0, 0.4, r + (0.5 - n) * 0.95) * g3Smooth(age * 0.5 - 0.05, age * 0.5 + 0.35, n + z * 0.3);
            vec3 N = normalize(vec3(q * 0.9 + vec2(w) * 1.6, z + 0.25));
            float lam = clamp(dot(N, SUN_B), 0.0, 1.0);
            float fire = g3Smooth(0.45, 0.0, age);
            vec3 lit = col.rgb * (0.30 + 1.6 * lam) + vec3(0.006, 0.006, 0.009);
            a = dens * I;
            rgb = lit * a + blackbody(0.62 + 0.25 * z * fire - (1.0 - n) * 0.35) * dens * fire * (0.35 + 0.65 * z) * 0.35 * I;
        }
        glowK = 0.5;
    } else if (shape == 16) {               // heat haze: faint wobbling refraction-like bands (no scene sampling)
        vec2 q = uv / prm.y;
        float d = length(q);
        float n = g3Fbm(vec3(q * 4.0 + prm.w * 3.0, prm.z * 3.0), 3);
        float m = g3Smooth(1.0, 0.35, d) * g3Smooth(0.0, 0.25, d);
        float bands = sin((d * 22.0 + (n - 0.5) * 9.0 - prm.z * 14.0)) * 0.5 + 0.5;
        rgb = col.rgb * pow(bands, 6.0) * m * I * 0.25;
        a = (1.0 - bands) * m * 0.07 * I;
        glowK = 0.0;
    } else if (shape == 17) {               // detonation core: white-hot point with a short anamorphic streak
        vec2 q = uv / prm.y;
        float d2 = dot(q, q);
        float core = exp(-d2 * 30.0) * 3.0 + exp(-d2 * 7.0) * 1.0;
        float halo = exp(-d2 * 2.2) * 0.35 * step(d2, 1.0);
        float streak = exp(-q.y * q.y * 900.0) * exp(-abs(q.x) * 2.4) * 0.9;
        rgb = (vec3(1.0, 0.96, 0.9) * core + col.rgb * (halo + streak * 0.6) + vec3(0.8, 0.85, 1.0) * streak * 0.5) * I;
        glowK = 1.0;
    } else if (shape == 18) {               // readability backing: soft dark disc with a faint coloured rim light
        float d = length(uv) / prm.y;
        float k = g3Smooth(1.0, 0.25, d);
        a = k * k * I;
        rgb = col.rgb * exp(-pow((d - 0.62) / 0.16, 2.0)) * prm.z * step(d, 1.0);
        glowK = 0.3;
    } else if (shape == 19) {               // plume heat shimmer: transparent wobble trailing the nozzles
        float x = clamp(uv.x, 0.0, 1.0);
        float n = g3Fbm(vec3(x * 6.0 - prm.z * 9.0, uv.y * 1.3, prm.w), 3);
        float w = 0.35 + 0.65 * x;
        float m = exp(-pow(uv.y / w, 2.0) * 1.6) * g3Smooth(0.0, 0.15, x) * g3Smooth(1.0, 0.55, x);
        float b = sin(x * 40.0 - prm.z * 60.0 + (n - 0.5) * 14.0 + uv.y * 3.0) * 0.5 + 0.5;
        rgb = col.rgb * pow(b, 5.0) * m * I * 0.3;
        a = (1.0 - b) * m * 0.06 * I;
        glowK = 0.0;
    }
#ifdef GLOW_PASS
    outColor = vec4(g3GlowOut(rgb * m_GlowAmt * glowK * m_Exposure), a);
#else
    outColor = vec4(rgb * m_Exposure, a);
#endif
}
