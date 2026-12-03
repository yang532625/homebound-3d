#import "Common/ShaderLib/GLSLCompat.glsllib"
#import "homebound/G3UNoise.glsllib"
// Deep-space backdrop in logical screen space (1280x720): palette gradient, a Milky Way band with dust lanes and
// unresolved star clouds, and a domain-warped emission nebula in the leg's palette with absorbing dust.
uniform vec3 m_Top, m_Bottom, m_Neb0, m_Neb1, m_Neb2, m_Neb3, m_Accent;
uniform vec2 m_Offset, m_BandOffset, m_Extent;
uniform vec4 m_River, m_Band;
uniform float m_Seed, m_Warp, m_Zoom, m_Intensity;
varying vec2 vUv;

// one soft point per 3x3 px cell: smooth under sub-pixel parallax (no shimmer)
float microStars(vec2 p, float density) {
    vec2 cell = floor(p / 3.0);
    vec2 h = g3uHash2(cell + m_Seed * 13.0);
    float pick = g3uHash(cell * 1.7 + 3.1);
    if (pick > density) return 0.0;
    vec2 sp = (cell + 0.2 + 0.6 * h) * 3.0;
    float d2 = dot(p - sp, p - sp);
    return exp(-d2 * 1.6) * (0.3 + 0.7 * g3uHash(cell + 9.2));
}

void main() {
    // logical screen point: the play frame is 1280x720, the window may show more around it (ViewExtent)
    vec2 ext = max(m_Extent, vec2(1.0));
    vec2 sp = vec2(640.0 + (vUv.x - 0.5) * 1280.0 * ext.x, 360.0 + (0.5 - vUv.y) * 720.0 * ext.y);
    vec2 c = vec2(640.0, 360.0);
    vec2 q = c + (sp - c) / (1.0 + m_Zoom);
    vec3 col = mix(m_Top, m_Bottom, clamp(sp.y / 720.0, 0.0, 1.0));

    // ---------------------------------------------------------------- Milky Way
    vec2 bp = q + m_BandOffset;
    vec2 bd = vec2(cos(m_Band.z), sin(m_Band.z));
    vec2 bn = vec2(-bd.y, bd.x);
    vec2 rel = bp - m_Band.xy;
    float along = dot(rel, bd), across = dot(rel, bn);
    float wob = g3uFbm(vec2(along * 0.0018, m_Seed * 1.3), 3) * m_Band.w * 0.7;
    float ac = (across + wob) / m_Band.w;
    float band = exp(-ac * ac * 1.4);
    vec2 bs = bp * 0.0035 + m_Seed * 3.1;
    float clump = 0.45 + 0.55 * smoothstep(-0.5, 0.6, g3uFbm(bs, 6));
    float lane = smoothstep(-0.1, 0.5, g3uFbm(bs * 1.7 + vec2(3.1, 7.7), 6)) * exp(-ac * ac * 4.0);
    float mw = band * clump * (1.0 - 0.85 * lane);
    vec3 mwCol = mix(vec3(0.55, 0.68, 1.0), vec3(1.0, 0.86, 0.68), exp(-ac * ac * 3.0));
    mwCol = mix(mwCol, m_Accent, 0.12);
    col += mwCol * mw * 0.013;
    // unresolved star clouds: dense in the band, sparse elsewhere
    float ms = microStars(bp, 0.05 + 0.5 * mw);
    col += mix(vec3(0.8, 0.86, 1.0), vec3(1.0, 0.9, 0.78), g3uHash(floor(bp / 3.0) + 5.0)) * ms * (0.010 + 0.035 * mw);

    // ---------------------------------------------------------------- emission nebula
    vec2 p = q + m_Offset;
    vec2 rd = vec2(cos(m_River.z), sin(m_River.z));
    vec2 rn = vec2(-rd.y, rd.x);
    vec2 rr = p - m_River.xy;
    float ra = dot(rr, rd), rc = dot(rr, rn);
    vec2 w = vec2(g3uFbm(p * 0.0015 + m_Seed, 4), g3uFbm(p * 0.0015 + m_Seed + 5.2, 4));
    vec2 pw = p * 0.0023 + w * 1.7;
    float n1 = g3uFbm(pw, 6);
    float riverW = m_River.w * (0.8 + 0.5 * g3uFbm(vec2(ra * 0.002, m_Seed + 2.0), 2));
    float riv = exp(-pow((rc + 140.0 * w.x) / riverW, 2.0)) * smoothstep(1.3, 0.2, abs(ra) / 1100.0);
    float gas = smoothstep(-0.3, 0.75, n1 + 0.75 * riv - 0.25);
    // every emission term below is scaled by gas: where there is none (about half the sky), skip its 14 noise octaves
    vec3 emis = vec3(0.0);
    if (gas > 0.0) {
        float n2 = g3uFbm(pw * 2.3 + 11.0, 5);
        float dens = gas * (0.18 + riv);
        float m1 = smoothstep(-0.45, 0.45, g3uFbm(p * 0.0011 + 23.0 + m_Seed, 3));
        float m2 = smoothstep(-0.45, 0.45, g3uFbm(p * 0.0014 + 41.0 + m_Seed, 3));
        vec3 nc = mix(mix(m_Neb0, m_Neb1, m1), mix(m_Neb2, m_Neb3, m1), m2);
        float fil = pow(max(0.0, 1.0 - abs(n2)), 7.0) * gas * (0.4 + riv);
        emis = nc * (dens * 0.85 + fil * 0.9);
        // bright cores along the river
        float core = exp(-pow(rc / (riverW * 0.45), 2.0)) * smoothstep(0.35, 0.9, g3uFbm(vec2(ra * 0.004, m_Seed + 7.0), 3) + 0.4);
        emis += mix(nc, vec3(1.0), 0.35) * core * gas * 0.5;
    }
    // absorbing dust lanes (also dim the Milky Way behind)
    float dl = smoothstep(0.05, 0.55, g3uFbm(pw * 1.4 + 31.0, 5)) * (0.4 + 0.6 * smoothstep(0.0, 0.5, riv + 0.2));
    col *= 1.0 - 0.6 * dl;
    emis *= 1.0 - 0.8 * dl;
    // keep the gas a touch calmer behind the centre of the arena, where bullets must read
    emis *= mix(0.68, 1.0, smoothstep(140.0, 560.0, length((sp - c) * vec2(0.75, 1.15))));
    col += emis * m_Intensity;

    // warp: the whole field brightens and shifts slightly blue
    col *= 1.0 + 0.35 * m_Warp;
    col = mix(col, col * vec3(0.8, 0.95, 1.3), m_Warp * 0.5);
    gl_FragColor = vec4(col, 1.0);
}
