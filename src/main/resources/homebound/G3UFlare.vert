#import "Common/ShaderLib/GLSLCompat.glsllib"
attribute vec3 inPosition;
attribute vec2 inTexCoord;
uniform mat4 g_WorldViewProjectionMatrix;
uniform vec2 m_Extent;
varying vec2 vP;
void main() {
    vec2 ext = max(m_Extent, vec2(1.0));
    vP = vec2(640.0, 360.0) + (inTexCoord - 0.5) * vec2(1280.0, 720.0) * ext;
    gl_Position = g_WorldViewProjectionMatrix * vec4(inPosition, 1.0);
}
