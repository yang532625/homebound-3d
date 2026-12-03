#import "Common/ShaderLib/GLSLCompat.glsllib"
// Glow pass of a waypoint body: the globe writes black (and its depth) into the bloom's glow buffer, so glowing
// objects behind a planet no longer bleed their bloom through it. The cloud shell and disabled bodies write nothing.
uniform float m_Occlude;
void main() {
#ifdef CLOUDS
    discard;
#else
    if (m_Occlude < 0.5) discard;
    gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0);
#endif
}
