#import "Common/ShaderLib/GLSLCompat.glsllib"
// Very light animated film grain, applied in perceptual space (also dithers away gradient banding).
uniform sampler2D m_Texture;
uniform float m_Grain, m_Time;
uniform vec2 g_Resolution;
varying vec2 texCoord;
float h(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}
void main() {
    vec3 c = texture2D(m_Texture, texCoord).rgb;
    vec2 px = floor(texCoord * g_Resolution);
    float t = floor(m_Time * 24.0);
    float n = h(px + t * 17.0) + h(px * 1.37 + t * 5.0) - 1.0;   // triangular, zero mean
    vec3 s = sqrt(max(c, vec3(0.0)));
    float l = dot(s, vec3(0.3, 0.6, 0.1));
    s += n * (m_Grain * (0.6 + 0.8 * l * (1.0 - l)) + 1.0 / 255.0);
    gl_FragColor = vec4(s * s, 1.0);
}
