#import "Common/ShaderLib/GLSLCompat.glsllib"
attribute vec3 inPosition;
attribute vec2 inTexCoord;
uniform mat4 g_WorldViewProjectionMatrix;
varying vec2 vP;
void main() {
    vP = inTexCoord * vec2(1280.0, 720.0);
    gl_Position = g_WorldViewProjectionMatrix * vec4(inPosition, 1.0);
}
