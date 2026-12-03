// Dev-only (G3Actors.OWN_POST): ACES filmic tone map, the same curve the 2D bakes use (R3.toneExact).
uniform sampler2D m_Texture;
uniform float m_Exposure;
in vec2 texCoord;
out vec4 outColor;
void main() {
    vec3 x = texture(m_Texture, texCoord).rgb * m_Exposure;
    vec3 y = clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
    outColor = vec4(y, 1.0);
}
