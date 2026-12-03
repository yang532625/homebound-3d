#import "Common/ShaderLib/GLSLCompat.glsllib"
#import "homebound/G3UNoise.glsllib"
// The Sun as seen through the camera: a core (a dazzling star far out, a disk of glare close in), a soft veiling
// glare with a starburst, an anamorphic streak, four diffraction spikes and faint chromatic ghosts mirrored through
// the frame centre. Everything is additive and kept low where gameplay happens.
uniform vec2 m_SunPos;
uniform vec3 m_Tint;
uniform float m_Core, m_CoreSize, m_Glare, m_GlareRadius, m_Streak, m_Spikes, m_Ghosts, m_Rays, m_Time, m_Flash;
varying vec2 vP;

float ghost(vec2 p, vec2 at, float rad, float soft) {
    float d = length(p - at) / rad;
    float disk = 1.0 - smoothstep(1.0 - soft, 1.0, d);
    float rim = exp(-pow((d - 0.93) / 0.06, 2.0));
    return disk * 0.5 + rim * 0.5;
}

void main() {
    vec2 d = vP - m_SunPos;
    float r = length(d);
    float ang = atan(d.y, d.x);
    vec3 col = vec3(0.0);
    // core
    float cs = m_CoreSize;
    col += m_Tint * m_Core * (exp(-r * r / (2.0 * cs * cs)) + 0.012 * exp(-r / (cs * 5.0)));
    // veiling glare with a fine starburst
    float burst = 0.55 + 0.45 * (0.5 + 0.5 * g3uNoise(vec2(ang * 9.0, 1.3))) * (0.6 + 0.4 * g3uNoise(vec2(ang * 23.0, 7.1)));
    burst = mix(1.0, burst, m_Rays);
    float gl = m_Glare / (1.0 + pow(r / m_GlareRadius, 2.6));
    float sheen = m_Glare * 0.4 * exp(-r / (m_GlareRadius * 1.4));
    float shafts = m_Glare * 0.4 * pow(0.5 + 0.5 * g3uNoise(vec2(ang * 48.0, 3.7)), 7.0) * exp(-r / (m_GlareRadius * 2.4));
    col += m_Tint * ((gl + sheen) * burst + shafts);
    // diffraction spikes (4) and a horizontal anamorphic streak
    vec2 a = abs(d);
    float sp = exp(-a.y / 1.1) * exp(-a.x / (m_GlareRadius * 2.5)) + exp(-a.x / 1.1) * exp(-a.y / (m_GlareRadius * 2.5));
    col += m_Tint * m_Spikes * sp;
    col += vec3(0.55, 0.75, 1.0) * m_Streak * exp(-a.y / 2.2) * exp(-a.x / 520.0);
    // ghosts along the axis through the frame centre
    if (m_Ghosts > 0.0) {
        vec2 c = vec2(640.0, 360.0);
        vec2 ax = c - m_SunPos;
        float gh = 0.0;
        vec3 g = vec3(0.0);
        g += vec3(0.25, 0.6, 1.0) * ghost(vP, m_SunPos + ax * 1.35, 38.0, 0.25);
        g += vec3(0.4, 1.0, 0.6) * ghost(vP, m_SunPos + ax * 1.62, 16.0, 0.4) * 0.8;
        g += vec3(1.0, 0.55, 0.3) * ghost(vP, m_SunPos + ax * 2.05, 70.0, 0.15) * 0.45;
        g += vec3(0.7, 0.5, 1.0) * ghost(vP, m_SunPos + ax * 0.55, 10.0, 0.5) * 0.9;
        col += g * m_Ghosts;
    }
    // warp jump flash: a blue-white star-burst from the vanishing point (frame centre) plus a veil over the whole
    // frame, at its peak for a few frames while the departing world is swapped for the next
    if (m_Flash > 0.002) {
        vec2 q = vP - vec2(640.0, 360.0);
        float rq = length(q);
        float aq = atan(q.y, q.x);
        float rays = 0.45 + 0.55 * pow(0.5 + 0.5 * g3uNoise(vec2(aq * 26.0, 4.2)), 3.0) * (0.6 + 0.4 * g3uNoise(vec2(aq * 71.0, 9.3)));
        float core = exp(-rq / 260.0);
        vec3 fc = vec3(0.62, 0.78, 1.0) * (0.16 + 1.5 * core * rays) + vec3(1.0, 0.97, 0.92) * 0.9 * exp(-rq / 70.0);
        col += fc * m_Flash;
    }
    gl_FragColor = vec4(col, 1.0);
}
