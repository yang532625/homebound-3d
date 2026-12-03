#import "Common/ShaderLib/GLSLCompat.glsllib"
// Screen-space star sprites. inPosition = (x, y) in the wrapped 1480x920 star field + PSF scale; inTexCoord = quad corner;
// inColor = linear colour x flux, alpha = twinkle phase; inTexCoord2.x = diffraction spike strength.
// During a warp the field flows radially out of the screen centre (log-radius, wrapping) and stars stretch to streaks.
attribute vec3 inPosition;
attribute vec2 inTexCoord;
attribute vec2 inTexCoord2;
attribute vec4 inColor;
uniform vec2 m_Offset, m_Wrap;
uniform float m_Flow, m_Streak, m_Warp, m_PxScale, m_Time, m_Twinkle, m_Gain;
varying vec2 vLocal;
varying vec3 vCol;
varying float vLen, vHalf, vSpike, vScale;

void main() {
    vec2 p = mod(inPosition.xy + m_Offset, m_Wrap) - 100.0;
    vec2 c = vec2(640.0, 360.0);
    vec2 d = p - c;
    float r = max(length(d), 1e-3);
    vec2 dir = d / r;
    const float RMIN = 1.7918, RMAX = 6.66;    // log(6), log(780)
    float span = RMAX - RMIN;
    float rho = log(max(r, 6.0));
    float rho2 = RMIN + mod(rho - RMIN + m_Flow, span);
    if (m_Flow == 0.0) rho2 = rho;
    float fade = m_Flow == 0.0 ? 1.0 : smoothstep(0.0, 0.8, rho2 - RMIN);
    // while warping, the field near the vanishing point stays dim (no pile-up of wrapped stars at the centre)
    fade *= mix(1.0, smoothstep(20.0, 260.0, exp(rho2)), clamp(m_Warp * 2.0, 0.0, 1.0));
    vec2 head = c + dir * (m_Flow == 0.0 ? r : exp(rho2));
    vec2 tail = c + dir * exp(max(RMIN, rho2 - m_Streak));
    float len = m_Streak > 0.0 ? length(head - tail) : 0.0;
    if (m_Streak <= 0.0) tail = head;
    float s = max(0.62 / m_PxScale, 0.45) * inPosition.z;
    float lum = dot(inColor.rgb, vec3(0.3, 0.6, 0.1));
    float hw = s * (3.2 + 2.5 * sqrt(lum) + 30.0 * inTexCoord2.x);
    vec2 perp = vec2(-dir.y, dir.x);
    vec2 along = len > 0.0 ? dir : vec2(1.0, 0.0);
    vec2 across = len > 0.0 ? perp : vec2(0.0, 1.0);
    float t = inTexCoord.x * 0.5 + 0.5;
    vec2 pos = mix(tail, head, t) + along * inTexCoord.x * hw + across * inTexCoord.y * hw;
    vLocal = vec2(t * len + inTexCoord.x * hw, inTexCoord.y * hw);
    vLen = len;
    vHalf = hw;
    vSpike = inTexCoord2.x * (1.0 - m_Warp);
    vScale = s;
    float tw = 1.0 + m_Twinkle * sin(m_Time * (1.1 + inColor.a * 2.3) + inColor.a * 40.0);
    vCol = inColor.rgb * m_Gain * tw * fade * (1.0 + 1.5 * m_Warp);
    gl_Position = vec4(pos.x / 640.0 - 1.0, 1.0 - pos.y / 360.0, 1.0, 1.0);
}
