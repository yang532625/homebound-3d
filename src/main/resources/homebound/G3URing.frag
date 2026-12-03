#import "Common/ShaderLib/GLSLCompat.glsllib"
// Planetary rings: radial profile texture (premultiplied linear colour, opacity), optical depth grows with the
// slant of the view, lit/unlit face, forward scattering, and the planet's shadow across the rings.
uniform vec3 g_CameraPosition;
uniform sampler2D m_RingMap;
uniform vec3 m_SunDir, m_SunColor, m_Axis, m_East0, m_Front0, m_Center;
uniform float m_Radius, m_Inner, m_Outer, m_Unlit, m_Alpha, m_Gain;
#ifdef ARCS
uniform float m_Arcs[16];
uniform float m_ArcR0, m_ArcR1, m_ArcAlpha;
uniform int m_ArcCount;
#endif
varying vec3 vWorld;
varying float vR;
void main() {
    float r = vR;
    if (r < m_Inner || r > m_Outer) discard;
    vec4 rc = texture2D(m_RingMap, vec2((r - m_Inner) / (m_Outer - m_Inner), 0.5));
    float op = rc.a;
    vec3 base = op > 1e-4 ? rc.rgb / op : vec3(0.0);
    vec3 p = (vWorld - m_Center) / m_Radius;
#ifdef ARCS
    if (r > m_ArcR0 - 0.01 && r < m_ArcR1 + 0.01) {
        float az = degrees(atan(dot(p, m_East0), dot(p, m_Front0)));
        float cover = smoothstep(m_ArcR0 - 0.004, m_ArcR0, r) * (1.0 - smoothstep(m_ArcR1, m_ArcR1 + 0.004, r));
        for (int k = 0; k < 8; k++) {
            if (k * 2 + 1 >= m_ArcCount) break;
            float c = (m_Arcs[k * 2] + m_Arcs[k * 2 + 1]) * 0.5, hw = (m_Arcs[k * 2 + 1] - m_Arcs[k * 2]) * 0.5;
            float dd = abs(mod(az - c + 180.0, 360.0) - 180.0);
            op = max(op, cover * m_ArcAlpha * (1.0 - smoothstep(hw * 0.6, hw, dd)));
        }
        base = vec3(0.66, 0.63, 0.6);
    }
#endif
    if (op <= 0.0005) discard;
    vec3 V = normalize(g_CameraPosition - vWorld);
    float an = dot(m_Axis, m_SunDir), av = dot(m_Axis, V);
    bool litSide = (an > 0.0) == (av > 0.0);
    float sunK = min(1.0, abs(an) * 3.0);
    float opEff = 1.0 - pow(1.0 - min(0.995, op), 1.0 / max(0.05, abs(av)));
    float br = litSide ? 0.55 + 0.45 * sunK : m_Unlit + 0.5 * (1.0 - op) * sunK;
    // forward scattering of small ice grains when the Sun is behind the rings
    float fwd = pow(max(0.0, dot(-V, m_SunDir)), 8.0) * (1.0 - op) * 0.8;
    br += fwd;
    // the planet's shadow
    float bdl = dot(p, m_SunDir);
    if (bdl < 0.0) {
        float perp = sqrt(max(0.0, dot(p, p) - bdl * bdl));
        br *= 0.04 + 0.96 * smoothstep(0.985, 1.015, perp);
    }
    gl_FragColor = vec4(base * br * m_SunColor * m_Gain, opEff * m_Alpha * m_Gain);
}
