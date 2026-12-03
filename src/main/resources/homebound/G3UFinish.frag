#import "Common/ShaderLib/GLSLCompat.glsllib"
// HDR -> display: bloom composite (scene + BloomIntensity * blurred glow, as jME's BloomFinal did), edge-only
// chromatic aberration, exposure, ACES filmic tone curve, gentle saturation, vignette. With DITHER the result goes to
// an 8-bit sRGB target: a +-1 LSB triangular dither in sRGB space is added first, so smooth gradients do not band.
uniform sampler2D m_Texture;
uniform sampler2D m_BloomTex;
uniform float m_BloomIntensity;
uniform float m_Time;
uniform float m_Exposure, m_Vignette, m_Aberration, m_Saturation;
uniform vec2 m_Extent; // window size / 16:9 play frame size (ViewExtent); 1,1 on a 16:9 screen
varying vec2 texCoord;

// ACES filmic (Stephen Hill's RRT+ODT fit, with the sRGB->AP1 input and output matrices): a gentle toe, a long
// shoulder and highlight desaturation, so saturated blues and reds roll off instead of clipping per channel.
vec3 aces(vec3 c) {
    c = c * mat3(0.59719, 0.35458, 0.04823, 0.07600, 0.90834, 0.01566, 0.02840, 0.13383, 0.83777);
    vec3 a = c * (c + 0.0245786) - 0.000090537;
    vec3 b = c * (0.983729 * c + 0.4329510) + 0.238081;
    c = a / b;
    c = c * mat3(1.60475, -0.53108, -0.07367, -0.10208, 1.10813, -0.00605, -0.00327, -0.07276, 1.07602);
    return clamp(c, 0.0, 1.0);
}

// the HDR image the old chain's bloom pass stored: scene + bloom
vec3 hdr(vec2 uv) { return texture2D(m_Texture, uv).rgb + m_BloomIntensity * texture2D(m_BloomTex, uv).rgb; }

#ifdef DITHER
float h(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}
vec3 toSrgb(vec3 x) { return mix(1.055 * pow(x, vec3(1.0 / 2.4)) - 0.055, x * 12.92, vec3(lessThanEqual(x, vec3(0.0031308)))); }
vec3 toLinear(vec3 s) { return mix(pow((s + 0.055) / 1.055, vec3(2.4)), s / 12.92, vec3(lessThanEqual(s, vec3(0.04045)))); }
#endif

void main() {
    vec2 d = texCoord - 0.5;
    vec2 da = d * vec2(1.7778, 1.0);
    float r2 = dot(da, da);
    vec3 c;
    if (m_Aberration > 0.0) {
        // tuned on the 16:9 frame: the fringe starts at the same distance from the centre on any screen and reaches
        // the same strength at the window edge as at a 16:9 edge, instead of growing with a wider or taller window
        vec2 ext = max(m_Extent, vec2(1.0));
        vec2 f = d * ext * vec2(1.7778, 1.0);
        vec2 off = d / ext * m_Aberration * smoothstep(0.18, 0.9, dot(f, f));
        c.r = hdr(texCoord - off).r;
        c.g = hdr(texCoord).g;
        c.b = hdr(texCoord + off).b;
    } else {
        c = hdr(texCoord);
    }
    c = aces(c * m_Exposure);
    float l = dot(c, vec3(0.2126, 0.7152, 0.0722));
    c = max(vec3(0.0), mix(vec3(l), c, m_Saturation));
    c *= 1.0 - m_Vignette * smoothstep(0.12, 1.1, r2);
#ifdef DITHER
    vec2 px = floor(gl_FragCoord.xy);
    float t = floor(m_Time * 24.0);
    float n = h(px * 0.73 + vec2(37.1, 11.3) + t * 11.0) + h(px + vec2(5.7, 91.9) + t * 3.0) - 1.0; // triangular, zero mean
    c = toLinear(clamp(toSrgb(c) + n / 255.0, 0.0, 1.0));
#endif
    gl_FragColor = vec4(c, 1.0);
}
