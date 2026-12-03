#import "Common/ShaderLib/GLSLCompat.glsllib"
attribute vec3 inPosition;
attribute vec3 inNormal;
uniform mat4 g_WorldViewProjectionMatrix;
uniform mat4 g_WorldMatrix;
varying vec3 vDir;
varying vec3 vWorld;
void main() {
    vDir = mat3(g_WorldMatrix) * inNormal;
    vWorld = (g_WorldMatrix * vec4(inPosition, 1.0)).xyz;
    gl_Position = g_WorldViewProjectionMatrix * vec4(inPosition, 1.0);
}
