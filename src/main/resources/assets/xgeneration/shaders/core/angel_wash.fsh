#version 150

uniform sampler2D Sampler0;
uniform mat4 ProjMat;
uniform mat4 InvProjMat;
uniform vec4 WashMin;
uniform vec4 WashMax;
uniform vec4 WashParams;
uniform vec4 WashColor;
uniform vec4 CamForward;
uniform vec4 CamRight;
uniform vec4 CamUp;

in vec2 screenPos;
out vec4 fragColor;

const int NX = 48;
const int NY = 24;
const int NZ = 48;
const int ATLAS_COLS = 8;
const int ATLAS_W = 384;
const int ATLAS_H = 144;
const int STEPS = 36;

vec2 sampleSlice(int slice, vec2 xy) {
    int sx = slice % ATLAS_COLS;
    int sy = slice / ATLAS_COLS;
    float u = (float(sx * NX) + xy.x * float(NX - 1) + 0.5) / float(ATLAS_W);
    float v = (float(sy * NY) + xy.y * float(NY - 1) + 0.5) / float(ATLAS_H);
    return texture(Sampler0, vec2(u, v)).rg;
}

vec2 sampleVolume(vec3 q) {
    q = clamp(q, 0.0, 1.0);
    float zf = q.z * float(NZ - 1);
    int z0 = int(floor(zf));
    int z1 = min(z0 + 1, NZ - 1);
    vec2 a = sampleSlice(z0, q.xy);
    vec2 b = sampleSlice(z1, q.xy);
    return mix(a, b, zf - float(z0));
}

void main() {
    vec3 fwd = normalize(CamForward.xyz);
    vec3 rgt = normalize(CamRight.xyz);
    vec3 upv = normalize(CamUp.xyz);

    vec4 vd = InvProjMat * vec4(screenPos, 1.0, 1.0);
    vec3 viewDir = normalize(vd.xyz / vd.w);
    vec3 rd = normalize(rgt * viewDir.x + upv * viewDir.y + fwd * (-viewDir.z));

    vec3 bmin = WashMin.xyz;
    vec3 bmax = WashMax.xyz;
    vec3 inv = 1.0 / rd;
    vec3 ta = bmin * inv;
    vec3 tb = bmax * inv;
    vec3 tmn = min(ta, tb);
    vec3 tmx = max(ta, tb);
    float t0 = max(max(tmn.x, tmn.y), tmn.z);
    float t1 = min(min(tmx.x, tmx.y), tmx.z);
    t0 = max(t0, 0.0);
    t1 = min(t1, 40.0);
    if (t1 <= t0) discard;

    vec3 bsize = max(bmax - bmin, vec3(0.0001));
    float stepLen = (t1 - t0) / float(STEPS);
    float jitter = fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453);
    float absorb = WashMax.w;

    float trans = 1.0;
    vec3 acc = vec3(0.0);
    float dacc = 0.0;
    float wacc = 0.0;

    for (int s = 0; s < STEPS; s++) {
        float t = t0 + (float(s) + jitter) * stepLen;
        vec3 p = rd * t;
        vec3 q = (p - bmin) / bsize;
        vec2 vol = sampleVolume(q);
        float raw = vol.r * (0.78 + 0.44 * vol.g);
        float dens = smoothstep(0.07, 0.80, raw);
        if (dens > 0.002) {
            float a = 1.0 - exp(-dens * absorb * stepLen);
            float h = clamp(q.y, 0.0, 1.0);
            float lit = 0.78 + 0.36 * smoothstep(0.05, 0.85, h) + 0.16 * (vol.g - 0.5);
            vec3 col = WashColor.rgb * lit;
            col = mix(col, col * vec3(1.05, 1.0, 0.92), vol.g);
            acc += trans * a * col;
            dacc += trans * a * t;
            wacc += trans * a;
            trans *= (1.0 - a);
            if (trans < 0.025) break;
        }
    }

    float alpha = 1.0 - trans;
    if (alpha < 0.004) discard;

    vec3 outCol = acc / max(alpha, 0.0001);
    float dt = wacc > 0.0001 ? dacc / wacc : t0;
    vec3 pd = rd * dt;
    vec3 viewP = vec3(dot(pd, rgt), dot(pd, upv), -dot(pd, fwd));
    vec4 clip = ProjMat * vec4(viewP, 1.0);
    float ndcZ = clip.z / clip.w;
    gl_FragDepth = clamp(ndcZ * 0.5 + 0.5, 0.0, 1.0);
    fragColor = vec4(outCol, clamp(alpha * WashParams.y, 0.0, 1.0));
}
