// Crystal Cave: deep inside a giant geode. Every wall is lined with glowing crystal facets in cyan and
// violet, huge crystal spears jut out of the walls and roof, and a still underground lake mirrors it all.
// In the app, waves of light run through the crystals and the lake shimmers (env_crystal_live.glsl), and
// glowing motes drift up around you (EnvParticles). DeskVR's own procedural code on the shared noise.

#ifndef ENV_CRYSTAL_SHARED
#define ENV_CRYSTAL_SHARED
const float CR_GROUND = -1.5;   // eyes 1.5 m above the rock you stand on
const float CR_SHORE = 4.6;     // the rock ends about here and the lake starts (metres)
#endif


// Geode lining: Voronoi cells on the direction sphere, each a small facet with its own tilt and colour.
// Returns (shade, edge, colour pick, cell id).
vec4 crFacets(vec3 d, float scale) {
  vec3 p = d * scale;
  vec3 i = floor(p);
  float best = 1e9, second = 1e9;
  vec3 bestId = vec3(0.0);
  for (int z = -1; z <= 1; z++)
  for (int y = -1; y <= 1; y++)
  for (int x = -1; x <= 1; x++) {
    vec3 c = i + vec3(float(x), float(y), float(z));
    vec3 o = c + hash33(c);
    float dist = length(p - o);
    if (dist < best) { second = best; best = dist; bestId = c; }
    else if (dist < second) second = dist;
  }
  vec3 h = hash33(bestId + 5.0);
  float edge = second - best;
  // Facet shading: each cell catches the light at its own angle.
  float shade = 0.35 + 0.65 * h.x;
  return vec4(shade, edge, h.y, h.z);
}

vec3 crPalette(float k) {
  vec3 cyan = vec3(0.15, 0.85, 1.0);
  vec3 violet = vec3(0.6, 0.25, 1.0);
  vec3 pink = vec3(1.0, 0.35, 0.8);
  return k < 0.55 ? mix(cyan, violet, k / 0.55) : mix(violet, pink, (k - 0.55) / 0.45);
}

// Crystal clusters: long hexagonal crystals, seen side-on, fanning out of the shore and down from the roof.
// Each shows three faces (dark, bright, medium) and a pointed tip, with a glow around it.
// Returns colour (rgb) and coverage (a).
vec4 crShards(vec3 d) {
  vec3 col = vec3(0.0);
  float cover = 0.0;
  vec3 halo = vec3(0.0);
  for (int k = 0; k < 16; k++) {
    vec3 h = hash33(vec3(float(k), 3.0, 7.0));
    bool roof = k >= 11;
    float az = (float(k) + h.x * 0.7) * (roof ? 2.0 * PI / 5.0 : 2.0 * PI / 11.0) + (roof ? 0.4 : 0.0);
    float el = roof ? 0.6 + 0.4 * h.y : 0.0;
    vec3 ax = vec3(sin(az) * cos(el), sin(el), -cos(az) * cos(el));
    float c = dot(d, ax);
    if (c < 0.55) continue;
    vec3 tu = normalize(cross(vec3(0.0, 1.0, 0.0), ax) + vec3(1e-4, 0.0, 0.0));
    vec3 tv = cross(ax, tu);
    vec2 q = vec2(dot(d, tu), dot(d, tv)) / c;      // x across, y up (on the cave wall)
    vec3 pc = crPalette(h.z);
    for (int j = 0; j < 7; j++) {
      vec3 g = hash33(vec3(float(k), float(j), 11.0));
      // Fan of crystals from the cluster's root, pointing up (shore) or down (roof).
      float ang = (g.x - 0.5) * 1.5 + (roof ? PI : 0.0);
      vec2 dir = vec2(sin(ang), cos(ang));
      vec2 root = vec2((g.y - 0.5) * 0.25, roof ? 0.0 : -0.03);
      float len = (roof ? 0.3 : 0.38 + 0.3 * h.y) * (0.4 + 0.6 * g.z) * (1.0 - 0.5 * abs(g.x - 0.5));
      float w = len * (0.11 + 0.06 * g.y);
      vec2 r = q - root;
      float along = dot(r, dir);
      float across = dot(r, vec2(dir.y, -dir.x));
      float tip = w * 1.6;
      float halfW = along < len - tip ? w : w * (len - along) / tip;
      float dd = abs(across) - halfW;
      // Halo around every crystal.
      float inside = step(0.0, along) * step(along, len);
      halo += pc * exp(-max(dd, 0.0) * 40.0) * inside * 0.05 * (0.5 + along / len);
      if (along < 0.0 || along > len || dd > 0.0) continue;
      // Three faces: left dark, middle bright, right medium; brighter toward the tip.
      float x = across / max(halfW, 1e-4);
      float faceL = 0.3, faceM = 1.0, faceR = 0.6;
      float f = x < -0.33 ? faceL : (x < 0.33 ? faceM : faceR);
      float edge = exp(-pow(abs(abs(x) - 0.33), 2.0) * 400.0);
      float up = along / len;
      vec3 cc = pc * f * (0.25 + 0.75 * up) + vec3(0.7, 0.9, 1.0) * edge * 0.25 * up;
      cc += vec3(1.0) * smoothstep(0.85, 1.0, up) * 0.6;
      col = cc;
      cover = 1.0;
    }
  }
  return vec4(col + halo * (1.0 - cover), cover);
}

vec3 crWalls(vec3 d) {
  // Dark rock, the geode lining sparkling faintly in it.
  vec4 f = crFacets(d, 26.0);
  vec4 g = crFacets(d, 6.0);
  vec3 lin = crPalette(fract(g.z * 0.8 + 0.1 * f.z));
  float lining = smoothstep(0.1, 0.6, snoise(d * 2.5 + 2.0));
  vec3 c = vec3(0.03, 0.026, 0.045) * (0.6 + f.x) * (0.6 + 0.6 * (0.5 + 0.5 * snoise(d * 5.0)));
  c += lin * (0.04 * f.x + 0.18 * (1.0 - smoothstep(0.0, 0.05, f.y)) * f.x) * lining;
  c += lin * pow(f.z, 30.0) * 0.8 * lining;        // a few facets catch the light
  // The cave is darker high up, a soft band of glow at eye level from the crystals.
  c *= 0.5 + 0.8 * exp(-d.y * d.y * 5.0);
  c += vec3(0.04, 0.05, 0.1) * exp(-abs(d.y) * 5.0);
  vec4 sh = crShards(d);
  return mix(c + sh.rgb * (1.0 - sh.a), sh.rgb, sh.a);
}

vec3 environment(vec3 d) {
  if (d.y >= 0.0) return crWalls(d);
  float t = CR_GROUND / d.y;
  vec2 p = d.xz * t;
  float r = length(p);
  float shore = CR_SHORE + 0.6 * snoise(vec3(normalize(p) * 1.5, 4.0));
  if (r < shore) {
    // Wet dark rock with small crystals poking through.
    float grain = 0.5 + 0.5 * fbm(vec3(p * 2.5, 1.0), 4);
    vec3 col = vec3(0.025, 0.022, 0.03) * (0.5 + grain);
    vec2 gp = p * 6.0;
    vec3 sc = vec3(floor(gp), 1.0);
    vec2 off = fract(gp) - (0.2 + 0.6 * hash33(sc).xy);
    float spark = exp(-dot(off, off) * 300.0) * step(0.8, hash13(sc));
    col += crPalette(hash13(sc + 3.0)) * spark * 0.5 * smoothstep(12.0, 3.0, t);   // crystal grit sparkling
    // Light from the walls and lake on the wet rock near the shore.
    col += vec3(0.05, 0.1, 0.16) * smoothstep(shore - 1.5, shore, r);
    return col;
  }
  // The lake: a near-perfect mirror of the cave, dark and deep under the reflection.
  vec3 rd = normalize(vec3(d.x, -d.y, d.z) + vec3(snoise(vec3(p * 0.7, 1.0)), 0.0, snoise(vec3(p * 0.7, 5.0))) * 0.006);
  vec3 refl = crWalls(rd);
  float fres = 0.3 + 0.5 * pow(1.0 - abs(d.y), 3.0);
  vec3 col = vec3(0.004, 0.01, 0.018) + refl * fres;
  // Faint glow from crystals under the water.
  col += vec3(0.02, 0.08, 0.1) * smoothstep(0.4, 0.8, snoise(vec3(p * 0.15, 2.0)));
  return col;
}
