#import "Common/ShaderLib/GLSLCompat.glsllib"
// Screen-space star sprites. inPosition = (x, y) in the wrapped 1480x920 star field + PSF scale; inTexCoord = quad corner;
// inColor = linear colour x flux, alpha = twinkle phase; inTexCoord2.x = diffraction spike strength.
// During a warp the field flows radially out of the screen centre (log-radius, wrapping) and stars stretch to streaks.
attribute vec3 inPosition;
attribute vec2 inTexCoord;
attribute vec2 inTexCoord2;
attribute vec4 inColor;
uniform vec2 m_Offset, m_Wrap, m_Extent, m_Tile;
uniform float m_Flow, m_Streak, m_Warp, m_PxScale, m_Time, m_Twinkle, m_Gain;
varying vec2 vLocal;
varying vec3 vCol;
varying float vLen, vHalf, vSpike, vScale;

void main() {
    // the wrapped 1480x920 field covers the 16:9 frame (exactly the original field); wider or taller views draw extra
    // copies of it beside the frame (m_Tile = which copy, in field periods; (0,0) is the core field)
    vec2 p = mod(inPosition.xy + m_Offset, m_Wrap) - 100.0 + m_Tile * m_Wrap;
    vec2 c = vec2(640.0, 360.0);
    vec2 d = p - c;
    bool core = m_Tile == vec2(0.0);
    // the warp flows only the core field, in a radius normalised to the view so it reaches the corners of wide
    // screens too (ek = 1 on 16:9: the original flow); the side copies hold still and fade out while it runs
    float ek = max(max(m_Extent.x, m_Extent.y), 1.0);
    float flow = core ? m_Flow : 0.0, streak = core ? m_Streak : 0.0;
    float dl = max(length(d), 1e-3);
    vec2 dir = d / dl;
    float r = dl / ek;
    const float RMIN = 1.7918, RMAX = 6.66;    // log(6), log(780)
    float span = RMAX - RMIN;
    float rho = log(max(r, 6.0));
    float rho2 = RMIN + mod(rho - RMIN + flow, span);
    if (flow == 0.0) rho2 = rho;
    float fade = flow == 0.0 ? 1.0 : smoothstep(0.0, 0.8, rho2 - RMIN);
    if (!core) fade *= 1.0 - smoothstep(0.0, 0.3, m_Warp);
    // while warping, the field near the vanishing point stays dim (no pile-up of wrapped stars at the centre)
    fade *= mix(1.0, smoothstep(20.0, 260.0, exp(rho2)), clamp(m_Warp * 2.0, 0.0, 1.0));
    vec2 head = flow == 0.0 ? p : c + dir * exp(rho2) * ek;
    vec2 tail = c + dir * exp(max(RMIN, rho2 - streak)) * ek;
    float len = streak > 0.0 ? length(head - tail) : 0.0;
    if (streak <= 0.0) tail = head;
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
    vec2 ext = max(m_Extent, vec2(1.0));
    gl_Position = vec4((pos.x - 640.0) / (640.0 * ext.x), (360.0 - pos.y) / (360.0 * ext.y), 1.0, 1.0);
}
