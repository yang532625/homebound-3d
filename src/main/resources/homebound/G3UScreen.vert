#import "Common/ShaderLib/GLSLCompat.glsllib"
// full-screen quad (positions 0..1) drawn at the far plane
attribute vec3 inPosition;
varying vec2 vUv;
void main() {
    vUv = inPosition.xy;
    gl_Position = vec4(inPosition.xy * 2.0 - 1.0, 1.0, 1.0);
}
