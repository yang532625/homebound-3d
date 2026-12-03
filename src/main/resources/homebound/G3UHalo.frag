#import "Common/ShaderLib/GLSLCompat.glsllib"
// Atmosphere beyond the limb, from the view ray's impact parameter (no ray march):
//  - density falls off exponentially with the tangent altitude (scale height HaloSize, in radii);
//  - lighting: the path through the shell is sampled at three points around the tangent point, each lit unless it
//    sits in the planet's shadow cylinder; sunlight that grazed the planet on its way is reddened (SunsetColor);
//  - scattering: a Rayleigh-like term (HaloColor) plus a low-lying haze / aerosol term with a Henyey-Greenstein
//    forward lobe (Mie, Forward), normalised so the top-down gameplay view keeps its calibrated look while a
//    backlit limb (cutscenes) lights up the way real atmospheres do;
//  - optional detached haze layer (Titan): a thin shell at altitude Detached, tinted DetachedColor.
uniform vec3 g_CameraPosition;
uniform vec3 m_SunDir, m_SunColor, m_HaloColor, m_MieColor, m_Center, m_SunsetColor, m_DetachedColor;
uniform float m_Radius, m_HaloSize, m_Strength, m_Alpha, m_Mie, m_Forward, m_MaxBoost, m_Detached, m_DetachedWidth,
        m_DetachedStrength, m_Boost, m_Glow;
varying vec3 vDir;
varying vec3 vWorld;

// Henyey-Greenstein phase, 1 at g = 0
float hg(float c, float g) {
    float g2 = g * g;
    return (1.0 - g2) / pow(max(1e-4, 1.0 + g2 - 2.0 * g * c), 1.5);
}

// sunlight reaching point P (planet radii, planet-centred): 0 inside the shadow cylinder, reddened when the ray
// toward the Sun skims the atmosphere. Returns rgb transmission.
vec3 sunAt(vec3 P, float H) {
    float sd = dot(P, m_SunDir);
    float perp = length(P - sd * m_SunDir);
    // altitude of the sunlight's closest approach to the planet on its way to P
    float hMin = sd > 0.0 ? length(P) - 1.0 : perp - 1.0;
    float lit = sd > 0.0 ? 1.0 : smoothstep(-0.25 * H, 0.6 * H, hMin);
    float red = exp(-max(hMin, 0.0) / (2.0 * H)) * (sd > 0.0 ? smoothstep(0.35, 0.0, sd / length(P)) : 1.0);
    return lit * mix(vec3(1.0), m_SunsetColor, red);
}

void main() {
    vec3 rd = normalize(vWorld - g_CameraPosition);
    float t = dot(m_Center - g_CameraPosition, rd);
    vec3 dP = g_CameraPosition + rd * t - m_Center;
    float d = length(dP);
    float b = d / m_Radius;
    float h = max(0.0, b - 1.0);
    float H = m_HaloSize;
    float x = h / H;
    vec3 nP = dP / max(d, 1e-4);
    // the path through the shell: +-reach around the tangent point (planet radii)
    float reach = sqrt(2.0 * b * 1.5 * H + 1e-5);
    vec3 P0 = nP * b;
    vec3 L = 0.5 * sunAt(P0, H) + 0.25 * sunAt(P0 - rd * reach, H) + 0.25 * sunAt(P0 + rd * reach, H);

    float mu = dot(rd, m_SunDir);                 // 1 = looking into the Sun
    const float MU_PLAY = -0.7;                   // the gameplay camera (straight down) sees the Sun behind it
    float phR = (1.0 + mu * mu) / (1.0 + MU_PLAY * MU_PLAY);
    float phM = min(m_MaxBoost, hg(mu, m_Forward) / hg(MU_PLAY, m_Forward));

    float edge = smoothstep(0.995, 1.004, b) * (1.0 - smoothstep(2.4, 3.2, x));
    float dens = exp(-x * 1.6) * edge;
    float densLow = exp(-x * 5.0) * edge;         // aerosols / haze sit lower than the gas
    // gas (HaloColor, near-isotropic) + low haze / aerosols (MieColor, forward lobe), both lit by the (possibly
    // reddened) sunlight that reaches the path: at the terminator the low layer glows sunrise orange
    vec3 col = (m_HaloColor * dens * phR + m_MieColor * (m_Mie * densLow * phM)) * L * (m_Strength * m_Boost);

    if (m_Detached > 0.0) {
        // detached haze shell: limb-brightened thin layer, a little light inside it from the far side of the shell
        float dz = (b - 1.0 - m_Detached) / m_DetachedWidth;
        float shell = exp(-dz * dz) + 0.18 * exp(-max(0.0, -dz) * 0.35) * step(dz, 0.0);
        shell *= smoothstep(0.995, 1.004, b);
        float hd = m_Detached;
        vec3 Ld = 0.5 * sunAt(nP * (1.0 + hd), hd * 0.25) + 0.5 * sunAt(nP * (1.0 + hd) + rd * reach, hd * 0.25);
        float phD = min(m_MaxBoost * 1.5, hg(mu, 0.55) / hg(MU_PLAY, 0.55));
        col += m_DetachedColor * m_DetachedStrength * m_Boost * shell * phD * Ld;
    }
    gl_FragColor = vec4(col * m_SunColor * m_Alpha, 1.0);
#ifdef GLOW_PASS
    // optional bloom of the limb (cutscenes: the sunrise flares); off in play
    if (m_Glow <= 0.0) discard;
    gl_FragColor.rgb *= m_Glow;
#endif
}
