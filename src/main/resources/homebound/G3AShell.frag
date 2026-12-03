// Shield: Fresnel rim + triplanar hex lattice + travelling scan band + impact flare. Ghost: hull silhouette glow.
#import "homebound/G3ACommon.glsllib"
uniform vec3 g_CameraPosition;
uniform vec4 m_Color;
uniform float m_Hit;
uniform float m_Time;
uniform float m_Strength;
uniform float m_Exposure;
uniform float m_GlowAmt;
uniform int m_Mode;
in vec3 wPos;
in vec3 wN;
in vec3 oN;
out vec4 outColor;

float hexEdge(vec2 p, float size) {
    float q = (0.57735027 * p.x - 0.33333333 * p.y) / size;
    float r = (0.66666667 * p.y) / size;
    float cx = q, cz = r, cy = -q - r;
    float rx = floor(cx + 0.5), ry = floor(cy + 0.5), rz = floor(cz + 0.5);
    float dx = abs(rx - cx), dy = abs(ry - cy), dz = abs(rz - cz);
    if (dx > dy && dx > dz) rx = -ry - rz; else if (dy > dz) ry = -rx - rz; else rz = -rx - ry;
    vec2 o = p - vec2(size * 1.7320508 * (rx + rz * 0.5), size * 1.5 * rz);
    float p1 = abs(o.x), p2 = abs(o.x * 0.5 + o.y * 0.8660254), p3 = abs(o.x * 0.5 - o.y * 0.8660254);
    return size * 0.8660254 - max(p1, max(p2, p3));
}

void main() {
    vec3 N = normalize(wN);
    vec3 V = normalize(g_CameraPosition - wPos);
    float ndv = abs(dot(N, V));
    vec3 c;
    if (m_Mode == 0) {
        float f = pow(1.0 - ndv, 3.0);
        vec3 n = oN;
        vec3 w = pow(abs(n), vec3(4.0));
        w /= (w.x + w.y + w.z);
        float s = 0.11;
        float lx = smoothstep(0.06, 0.0, hexEdge(n.yz / s, 1.0));
        float ly = smoothstep(0.06, 0.0, hexEdge(n.xz / s, 1.0));
        float lz = smoothstep(0.06, 0.0, hexEdge(n.xy / s, 1.0));
        float lines = lx * w.x + ly * w.y + lz * w.z;
        float scan = exp(-pow((n.x * 0.8 + n.z * 0.6 - sin(m_Time * 1.3) * 1.1) / 0.1, 2.0));
        float hit = m_Hit;
        float i = 0.006 + f * 0.9 + lines * (0.025 + 0.55 * f + 0.25 * scan + 1.2 * hit) + scan * 0.03 + hit * (0.12 + 0.8 * f);
        c = m_Color.rgb * i * m_Strength;
    } else {
        float f = pow(1.0 - ndv, 1.6);
        c = m_Color.rgb * (0.22 + f * 1.3) * m_Strength;
    }
#ifdef GLOW_PASS
    outColor = vec4(g3GlowOut(c * m_GlowAmt * m_Exposure), 0.0);
#else
    outColor = vec4(c * m_Exposure, 0.0);
#endif
}
