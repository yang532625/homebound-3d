#import "Common/ShaderLib/GLSLCompat.glsllib"
attribute vec3 inPosition;
uniform mat4 g_WorldViewProjectionMatrix;
uniform mat4 g_WorldMatrix;
varying vec3 vWorld;
varying float vR;
void main() {
    vR = length(inPosition.xz);
    vWorld = (g_WorldMatrix * vec4(inPosition, 1.0)).xyz;
    gl_Position = g_WorldViewProjectionMatrix * vec4(inPosition, 1.0);
}
