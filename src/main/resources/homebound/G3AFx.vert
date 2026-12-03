// HOMEBOUND 3D actors: batched procedural billboards (particles, bullets, telegraphs, plumes).
uniform mat4 g_ViewProjectionMatrix;
uniform mat4 g_WorldMatrix;
uniform vec3 g_CameraPosition;

in vec3 inPosition;    // PLANE: (logical x, height, logical y); else model space
in vec2 inTexCoord;    // shape-local coordinates
in vec4 inColor;       // colour rgb, intensity / opacity
in vec4 inTexCoord2;   // shape id, p1, p2, p3

out vec2 uv;
out vec4 col;
out vec4 prm;

void main() {
    vec3 w;
#ifdef PLANE
    // keep the apparent screen position of an elevated (or sunk) billboard equal to its play-plane point
    float k = (g_CameraPosition.y - inPosition.y) / g_CameraPosition.y;
    w = vec3(g_CameraPosition.x + (inPosition.x - g_CameraPosition.x) * k, inPosition.y,
             g_CameraPosition.z + (inPosition.z - g_CameraPosition.z) * k);
#else
    w = (g_WorldMatrix * vec4(inPosition, 1.0)).xyz;
#endif
    uv = inTexCoord;
    col = inColor;
    prm = inTexCoord2;
    gl_Position = g_ViewProjectionMatrix * vec4(w, 1.0);
}
