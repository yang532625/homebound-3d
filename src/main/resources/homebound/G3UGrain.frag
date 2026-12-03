#import "Common/ShaderLib/GLSLCompat.glsllib"
// Last pass, straight to the screen: FXAA (jME's FXAA.frag, same defaults as FXAAFilter), then very light animated
// film grain in perceptual space (it also dithers away gradient banding). Merged so the FXAA result needs no
// full-resolution target of its own.
uniform sampler2D m_Texture;
uniform vec2 g_ResolutionInverse;
uniform vec2 g_Resolution;
uniform float m_SpanMax;
uniform float m_ReduceMul;
uniform float m_Grain, m_Time;

varying vec2 texCoord;
varying vec4 posPos;

#define FxaaTex(t, p) texture2D(t, p)
#define FxaaTexOff(t, p, o, r) textureOffset(t, p, o)

vec3 fxaa(vec4 posPos, sampler2D tex, vec2 rcpFrame) {
    #define FXAA_REDUCE_MIN (1.0/128.0)
    vec3 rgbNW = FxaaTex(tex, posPos.zw).xyz;
    vec3 rgbNE = FxaaTexOff(tex, posPos.zw, ivec2(1,0), rcpFrame.xy).xyz;
    vec3 rgbSW = FxaaTexOff(tex, posPos.zw, ivec2(0,1), rcpFrame.xy).xyz;
    vec3 rgbSE = FxaaTexOff(tex, posPos.zw, ivec2(1,1), rcpFrame.xy).xyz;
    vec3 rgbM  = FxaaTex(tex, posPos.xy).xyz;

    vec3 luma = vec3(0.299, 0.587, 0.114);
    float lumaNW = dot(rgbNW, luma);
    float lumaNE = dot(rgbNE, luma);
    float lumaSW = dot(rgbSW, luma);
    float lumaSE = dot(rgbSE, luma);
    float lumaM  = dot(rgbM,  luma);

    float lumaMin = min(lumaM, min(min(lumaNW, lumaNE), min(lumaSW, lumaSE)));
    float lumaMax = max(lumaM, max(max(lumaNW, lumaNE), max(lumaSW, lumaSE)));

    vec2 dir;
    dir.x = -((lumaNW + lumaNE) - (lumaSW + lumaSE));
    dir.y =  ((lumaNW + lumaSW) - (lumaNE + lumaSE));

    float dirReduce = max((lumaNW + lumaNE + lumaSW + lumaSE) * (0.25 * m_ReduceMul), FXAA_REDUCE_MIN);
    float rcpDirMin = 1.0 / (min(abs(dir.x), abs(dir.y)) + dirReduce);
    dir = min(vec2(m_SpanMax), max(vec2(-m_SpanMax), dir * rcpDirMin)) * rcpFrame.xy;

    vec3 rgbA = (1.0/2.0) * (
        FxaaTex(tex, posPos.xy + dir * vec2(1.0/3.0 - 0.5)).xyz +
        FxaaTex(tex, posPos.xy + dir * vec2(2.0/3.0 - 0.5)).xyz);
    vec3 rgbB = rgbA * (1.0/2.0) + (1.0/4.0) * (
        FxaaTex(tex, posPos.xy + dir * vec2(0.0/3.0 - 0.5)).xyz +
        FxaaTex(tex, posPos.xy + dir * vec2(3.0/3.0 - 0.5)).xyz);
    float lumaB = dot(rgbB, luma);
    return (lumaB < lumaMin || lumaB > lumaMax) ? rgbA : rgbB;
}

float h(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

void main() {
    vec3 c = fxaa(posPos, m_Texture, g_ResolutionInverse);
    vec2 px = floor(texCoord * g_Resolution);
    float t = floor(m_Time * 24.0);
    float n = h(px + t * 17.0) + h(px * 1.37 + t * 5.0) - 1.0;   // triangular, zero mean
    vec3 s = sqrt(max(c, vec3(0.0)));
    float l = dot(s, vec3(0.3, 0.6, 0.1));
    s += n * (m_Grain * (0.6 + 0.8 * l * (1.0 - l)) + 1.0 / 255.0);
    gl_FragColor = vec4(s * s, 1.0);
}
