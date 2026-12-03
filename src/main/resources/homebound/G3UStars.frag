#import "Common/ShaderLib/GLSLCompat.glsllib"
varying vec2 vLocal;
varying vec3 vCol;
varying float vLen, vHalf, vSpike, vScale;

void main() {
    float s = vScale;
    vec2 q = vec2(vLocal.x - clamp(vLocal.x, 0.0, vLen), vLocal.y);
    float d2 = dot(q, q);
    float core = exp(-d2 / (2.0 * s * s));
    float halo = 0.03 / (1.0 + d2 / (s * s * 5.0));
    float spikes = 0.0;
    if (vSpike > 0.0) {
        vec2 a = abs(q);
        spikes = vSpike * (exp(-a.y / (0.5 * s)) * exp(-a.x / (9.0 * s)) + exp(-a.x / (0.5 * s)) * exp(-a.y / (9.0 * s)));
    }
    float win = 1.0 - smoothstep(0.55, 1.0, max(abs(vLocal.y), max(-vLocal.x, vLocal.x - vLen)) / vHalf);
    float energy = 1.0 / (1.0 + vLen / (2.5 * s));
    gl_FragColor = vec4(vCol * (core + halo + spikes) * energy * win, 1.0);
}
