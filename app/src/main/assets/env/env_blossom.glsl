// Cherry Blossoms: a meadow at golden hour by a still lake, ringed by huge cherry trees in full pink bloom,
// blue mountains far beyond and the low sun turning everything warm. Fallen petals carpet the grass. In the
// app, the light dapples and sways across the meadow and the lake sparkles (env_blossom_live.glsl) and
// petals drift down around you (EnvParticles). DeskVR's own procedural code on the shared noise.

#ifndef ENV_BLOSSOM_SHARED
#define ENV_BLOSSOM_SHARED
const float BL_GROUND = -1.6;   // eyes 1.6 m above the grass
const vec3 BL_SUN = vec3(-0.6359, 0.1045, -0.7647);   // low, ahead-left (6 degrees up)
const float BL_LAKE = 13.0;     // the lake starts about this far ahead
#endif


vec3 blSky(vec3 d) {
  float e = max(d.y, 0.0);
  float sd = max(dot(d, BL_SUN), 0.0);
  vec3 col = mix(vec3(1.0, 0.72, 0.5), vec3(0.32, 0.45, 0.75), pow(e, 0.45));
  col = mix(col, vec3(1.0, 0.6, 0.55), exp(-e * 8.0) * 0.35 * (1.0 - sd));
  col += vec3(1.0, 0.7, 0.4) * (0.35 * pow(sd, 8.0) + 0.6 * pow(sd, 80.0));
  col += vec3(1.0, 0.95, 0.85) * smoothstep(0.9993, 0.9996, sd) * 2.5;
  // Soft clouds lit gold and pink from underneath.
  if (d.y > 0.0) {
    vec2 uv = d.xz / (d.y + 0.08);
    float n = fbm(vec3(uv * vec2(0.3, 0.6), 4.0), 5);
    float cl = smoothstep(0.05, 0.6, n) * smoothstep(0.02, 0.25, d.y);
    vec3 cc = mix(vec3(1.0, 0.65, 0.55), vec3(1.0, 0.9, 0.85), smoothstep(0.0, 0.5, e)) * (0.8 + 0.5 * pow(sd, 3.0));
    col = mix(col, cc, cl * 0.55);
  }
  return col;
}

// Far mountain ridge (elevation angle) at heading h.
float blRidge(float h) {
  vec3 c = vec3(cos(h), sin(h), 2.0);
  return 0.025 + 0.07 * (ridged(c * 1.8, 5) - 0.35);
}

// One cherry tree: heading, distance (m), size. Returns colour and coverage.
vec4 blTree(vec3 d, float h, float el, float th, float dist, float size, float seed) {
  float dh = h - th; dh -= 2.0 * PI * floor(dh / (2.0 * PI) + 0.5);
  float x = dh * dist;                                  // metres across, at the tree
  float y = tan(el) * dist - BL_GROUND;                 // metres above the ground there
  if (y < 0.0 || abs(x) > size * 7.0 || y > size * 8.0) return vec4(0.0);
  // Canopy: a wide, puffy dome of blossom on top of the trunk.
  vec2 cq = vec2(x / (size * 5.2), (y - size * 3.9) / (size * 2.3));
  float puff = fbm(vec3(x / size * 0.9, y / size * 0.9, seed), 5);
  float canopy = length(cq) + 0.35 * puff - 0.15 * snoise(vec3(x * 2.0 / size, y * 2.0 / size, seed + 3.0));
  // Trunk and the main limbs spreading into the canopy.
  float lean = 0.15 * snoise(vec3(y / size * 0.6, seed, 1.0)) * size;
  float trunkW = size * (0.28 - 0.04 * y / size);
  float trunk = step(abs(x - lean), trunkW) * step(y, size * 3.2) * step(canopy, 0.95);
  float limbs = 0.0;
  for (int i = 0; i < 3; i++) {
    float a = (float(i) - 1.0) * 0.75 + 0.2 * (hash13(vec3(seed, float(i), 2.0)) - 0.5);
    vec2 dir = vec2(sin(a), cos(a));
    vec2 r = vec2(x, y - size * 2.8);
    float along = dot(r, dir);
    float across = abs(dot(r, vec2(dir.y, -dir.x)));
    limbs = max(limbs, step(0.0, along) * step(along, size * 3.0) * step(across, size * 0.12 * (1.0 - along / (size * 3.4))));
  }
  vec3 bark = vec3(0.09, 0.05, 0.05);
  // Blossom: pink, lit gold on the sun's side, deeper mauve in the shade, with bright flower clusters.
  float lit = clamp(0.5 - 0.5 * (dh * sign(BL_SUN.x - 1e-3)) * 6.0 + 0.3 * puff + 0.25 * cq.y, 0.0, 1.0);
  vec3 pink = mix(vec3(0.55, 0.28, 0.38), vec3(1.0, 0.72, 0.78), lit);
  pink += vec3(0.25, 0.12, 0.05) * lit * lit;
  float flowers = smoothstep(0.55, 0.9, snoise(vec3(x * 5.0 / size, y * 5.0 / size, seed)));
  pink = mix(pink, vec3(1.0, 0.88, 0.9), flowers * 0.35 * lit);
  // Gaps in the canopy show the limbs.
  float leafy = smoothstep(1.0, 0.92, canopy);
  float haze = exp(-dist * 0.012);
  vec3 col = pink;
  float cover = max(leafy, max(trunk, limbs * step(0.6, canopy)));
  col = mix(col, bark, max(trunk, limbs * step(0.6, canopy)) * (1.0 - leafy * 0.85));
  return vec4(mix(vec3(0.95, 0.75, 0.7), col, haze), cover);
}

// The trees around you, nearest drawn last (over the far ones). Kept clear of the lake ahead.
vec4 blTrees(vec3 d, float h, float el) {
  vec4 acc = vec4(0.0);
  for (int i = 0; i < 10; i++) {
    vec3 k = hash33(vec3(float(i), 4.0, 2.0));
    float th = 0.9 + (float(i) + 0.6 * k.x) * ((2.0 * PI - 1.8) / 10.0);   // around you, not straight ahead
    float dist = 55.0 - 25.0 * k.y + (i == 9 || i == 0 ? -30.0 : 0.0);
    float size = 1.6 + 1.0 * k.z;
    vec4 t = blTree(d, h, el, th, max(dist, 14.0), size, float(i) * 7.0);
    acc = vec4(acc.rgb * (1.0 - t.a) + t.rgb * t.a, acc.a + t.a * (1.0 - acc.a));   // premultiplied
  }
  return acc;
}

vec3 blAbove(vec3 d, float h, float el) {
  float r = blRidge(h);
  vec3 col = blSky(d);
  if (el < r) {
    // Mountains, blue with distance, the sun's side warmer.
    float k = (r - el) / 0.1;
    col = mix(vec3(0.5, 0.52, 0.7), vec3(0.35, 0.36, 0.55), clamp(k, 0.0, 1.0));
    col += vec3(0.2, 0.1, 0.05) * max(dot(normalize(vec3(d.x, 0.0, d.z)), normalize(vec3(BL_SUN.x, 0.0, BL_SUN.z))), 0.0);
  }
  return col;
}

vec3 environment(vec3 d) {
  float h = heading(d);
  float el = elevation(d);
  vec4 tr = blTrees(d, h, el);
  if (d.y >= 0.0) return blAbove(d, h, el) * (1.0 - tr.a) + tr.rgb;
  float t = BL_GROUND / d.y;
  vec2 p = d.xz * t;
  // The lake ahead: a curving shore, the far side open to the mountains.
  float shore = BL_LAKE + 4.0 * snoise(vec3(p.x * 0.05, 0.0, 6.0));
  bool lake = -p.y > shore && abs(p.x) < 60.0 + p.y * 0.0;
  if (lake) {
    vec3 r = vec3(d.x, -d.y, d.z);
    float rh = heading(r), re = elevation(r);
    vec4 rt = blTrees(r, rh, re);
    vec3 refl = blAbove(r, rh, re) * (1.0 - rt.a) + rt.rgb;
    float fres = 0.25 + 0.7 * pow(1.0 - abs(d.y), 4.0);
    return mix(vec3(0.08, 0.12, 0.16), refl, fres);
  }
  if (tr.a > 0.99) return tr.rgb;   // tree bases at the meadow's edge
  // Meadow: warm grass, long shadows, a carpet of fallen petals thickest under the trees.
  float tuft = 0.5 + 0.5 * fbm(vec3(p * 0.9, 1.0), 5);
  vec3 grass = mix(vec3(0.16, 0.26, 0.08), vec3(0.42, 0.5, 0.18), tuft);
  grass *= 0.8 + 0.3 * max(dot(normalize(vec3(d.x, 0.0, d.z)), normalize(vec3(BL_SUN.x, 0.0, BL_SUN.z))), 0.0);
  float petals = 1.3 * smoothstep(0.0, 0.6, fbm(vec3(p * 0.35, 3.0), 4)) * smoothstep(0.25, 0.7, snoise(vec3(p * 9.0, 1.0)) + 0.3 * snoise(vec3(p * 2.0, 2.0)));
  vec3 col = mix(grass, vec3(1.0, 0.78, 0.84), petals * 0.85);
  // Warm haze toward the horizon.
  col = mix(col, vec3(0.95, 0.75, 0.65), 1.0 - exp(-t * 0.02));
  return col * (1.0 - tr.a) + tr.rgb;
}
