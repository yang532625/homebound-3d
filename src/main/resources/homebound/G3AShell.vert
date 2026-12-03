// HOMEBOUND 3D actors: additive fresnel shells (shield bubble, dash afterimages).
uniform mat4 g_WorldViewProjectionMatrix;
uniform mat4 g_WorldMatrix;
in vec3 inPosition;
in vec3 inNormal;
out vec3 wPos;
out vec3 wN;
out vec3 oN;
void main() {
    wPos = (g_WorldMatrix * vec4(inPosition, 1.0)).xyz;
    wN = normalize(mat3(g_WorldMatrix) * inNormal);
    oN = normalize(inNormal);
    gl_Position = g_WorldViewProjectionMatrix * vec4(inPosition, 1.0);
}
