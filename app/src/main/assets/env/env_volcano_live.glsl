// Volcano, live: the lava's glowing cracks drift and slowly re-form, and the whole lake breathes brighter
// and dimmer, lighting the cliffs with it.
#ifndef ENV_VOLCANO_SHARED
#define ENV_VOLCANO_SHARED
// Shared with env_volcano_live.glsl (the live layer is compiled on its own, so it carries a copy).
const float VO_LEDGE = -1.5;    // eyes 1.5 m above the ledge
const float VO_LAKE = -40.0;    // the lava, 40 m below your eyes
const float VO_WALL = 170.0;    // crater wall distance (metres, about)

// Lava: dark cooling crust broken by bright cracks. heat 0..1 (1 = white hot). Shared with the live layer.
float voCrack(vec2 p, float t) {
  vec2 q = p * 0.07 + vec2(0.0, t * 0.012);
  float n = snoise(vec3(q, 0.3 + t * 0.03));
  float m = snoise(vec3(q * 2.3 + 5.0, 1.1 - t * 0.04));
  float c = 1.0 - smoothstep(0.0, 0.09, abs(n));
  c = max(c, 0.7 * (1.0 - smoothstep(0.0, 0.07, abs(m))));
  return c;
}
vec3 voHeat(float h) {
  return mix(vec3(0.5, 0.04, 0.0), vec3(1.0, 0.42, 0.05), smoothstep(0.1, 0.6, h))
       + vec3(0.6, 0.5, 0.2) * smoothstep(0.7, 1.0, h);
}

#endif

vec3 live(vec3 col, vec3 d, vec3 eye, float t) {
  if (d.y >= -1e-4) {
    // The sky and cliffs flicker gently with the lava's glow.
    return col * (1.0 + 0.08 * sin(t * 0.9) + 0.05 * sin(t * 2.3 + 1.0));
  }
  // Not on the ledge you stand on (it is drawn at its real depth; see Environment.floorY).
  float tf = (VO_LEDGE - eye.y) / d.y;
  vec2 pf = eye.xz + d.xz * tf;
  if (length(pf) < 3.9) return col;
  float tl = (VO_LAKE - eye.y) / d.y;
  vec2 p = eye.xz + d.xz * tl;
  if (length(p) > VO_WALL * 0.8) return col * (1.0 + 0.1 * sin(t * 0.9));
  float crack = voCrack(p, t);
  float breathe = 0.85 + 0.15 * sin(t * 0.9) + 0.1 * snoise(vec3(p * 0.03, t * 0.2));
  vec3 hot = voHeat(crack * breathe);
  float haze = exp(-tl * 0.004);
  return mix(col, hot, crack * haze);
}
