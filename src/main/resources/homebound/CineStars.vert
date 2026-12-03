#import "Common/ShaderLib/GLSLCompat.glsllib"
// World-space star sphere for cutscenes: inPosition = unit direction, inColor.rgb = linear colour x flux,
// inColor.a = sprite radius in device px (at 720p). Only the view rotation applies: the stars sit at infinity.
attribute vec3 inPosition;
attribute vec2 inTexCoord;
attribute vec4 inColor;
uniform mat4 g_ViewMatrix;
uniform mat4 g_ProjectionMatrix;
uniform vec2 m_Px;
uniform float m_Gain, m_PxScale;
varying vec2 vC;
varying vec3 vCol;
void main() {
    vec3 v = (g_ViewMatrix * vec4(inPosition, 0.0)).xyz;
    vec4 p = g_ProjectionMatrix * vec4(v * 1000.0, 1.0);
    p.xy += inTexCoord * m_Px * inColor.a * m_PxScale * p.w;
    p.z = p.w * 0.99999;
    gl_Position = p;
    vC = inTexCoord;
    vCol = inColor.rgb * m_Gain;
}
