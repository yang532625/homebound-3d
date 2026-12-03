// HOMEBOUND 3D actors: per-vertex baked PBR attributes (see G3AMesh).
uniform mat4 g_WorldViewProjectionMatrix;
uniform mat4 g_WorldMatrix;

in vec3 inPosition;
in vec3 inNormal;      // geometric normal
in vec4 inTangent;
in vec4 inColor;       // albedo rgb, metal
in vec4 inTexCoord;    // rough, aniso, clear, clearRough
in vec4 inTexCoord2;   // irid, sheen, cavity, transl
in vec3 inTexCoord3;   // base emission
in vec3 inTexCoord4;   // animated overlay emission
in vec4 inTexCoord5;   // bumped normal (object), class id

out vec3 wPos;
out vec3 wN;
out vec3 wGN;
out vec3 wT;
out vec3 oPos;
out vec4 vCol;
out vec4 vA;
out vec4 vB;
out vec3 vE;
out vec3 vX;
out float vCls;

#ifdef OUTLINE
uniform float m_Outline;
#endif

void main() {
    vec3 p = inPosition;
#ifdef OUTLINE
    p += inNormal * m_Outline;
#endif
    vec4 wp = g_WorldMatrix * vec4(p, 1.0);
    wPos = wp.xyz;
    mat3 nm = mat3(g_WorldMatrix);
    wN = normalize(nm * inTexCoord5.xyz);
    wGN = normalize(nm * inNormal);
    wT = normalize(nm * inTangent.xyz);
    oPos = vec3(inPosition.x, inPosition.z, inPosition.y); // back to R3 object space (+x fwd, +y starboard, +z up)
    vCol = inColor;
    vA = inTexCoord;
    vB = inTexCoord2;
    vE = inTexCoord3;
    vX = inTexCoord4;
    vCls = inTexCoord5.w;
    gl_Position = g_WorldViewProjectionMatrix * vec4(p, 1.0);
}
