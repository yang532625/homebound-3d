#import "Common/ShaderLib/GLSLCompat.glsllib"
varying vec2 vC;
varying vec3 vCol;
void main() {
    float r2 = dot(vC, vC);
    float a = exp(-r2 * 5.0) * (1.0 - smoothstep(0.8, 1.0, r2));
    gl_FragColor = vec4(vCol * a, 1.0);
}
