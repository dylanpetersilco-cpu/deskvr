// Volcano: you stand on a basalt ledge at the rim of a caldera, 40 m above a lake of molten lava. Black
// cliffs ring the crater, lit orange from below, with lava falls pouring down them; ash clouds glow red
// overhead. In the app the lava's glowing cracks flow and pulse live (env_volcano_live.glsl) and embers rise
// past you (EnvParticles). All DeskVR's own procedural code on the shared noise.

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


// The crater wall's distance at heading h (it bulges in and out a little).
float voWallR(float h) {
  vec3 c = vec3(cos(h), sin(h), 0.0);
  return VO_WALL * (1.0 + 0.18 * snoise(c * 1.3 + 4.0) + 0.06 * snoise(c * 4.0));
}
// The wall's top edge (elevation angle, radians) at heading h: jagged, higher on the far side.
float voWallTop(float h) {
  vec3 c = vec3(cos(h), sin(h), 1.0);
  return 0.10 + 0.07 * (0.5 + 0.5 * cos(h)) + 0.09 * (ridged(c * 2.2, 5) - 0.45);
}

vec3 voSky(vec3 d) {
  float e = max(d.y, 0.0);
  // Ash clouds, lit from below by the lava: bright orange near the horizon, dark red-brown above.
  vec2 uv = d.xz / (e + 0.08);
  float smoke = fbm(vec3(uv * 0.35, 2.0), 6);
  float dens = smoothstep(-0.35, 0.55, smoke);
  vec3 lit = mix(vec3(0.55, 0.16, 0.04), vec3(0.12, 0.035, 0.025), smoothstep(0.0, 0.55, e));
  vec3 col = mix(vec3(0.02, 0.012, 0.018), lit, dens);
  // Gaps in the ash show a few stars.
  float gap = 1.0 - dens;
  vec3 sp = d * 160.0;
  vec3 cell = floor(sp);
  float dist = length(sp - (cell + 0.2 + 0.6 * hash33(cell)));
  col += vec3(1.0, 0.9, 0.8) * pow(hash13(cell + 2.0), 22.0) * exp(-dist * dist / 0.02) * gap * smoothstep(0.1, 0.4, e) * 1.5;
  // The plume from the main vent, far ahead-left, glowing at its foot.
  float hp = heading(d) + 0.55;
  float plume = exp(-hp * hp / (0.012 + e * 0.12)) * smoothstep(0.75, 0.05, e);
  col = mix(col, vec3(0.32, 0.1, 0.05) * (1.0 + 2.5 * exp(-e * 9.0)), plume * smoothstep(-0.2, 0.4, smoke + 0.3) * 0.9);
  return col;
}

vec3 voWall(vec3 d, float h, float el, float top) {
  vec3 c = vec3(cos(h), sin(h), 0.0);
  // Cliff texture: vertical strata and boulders.
  float strata = ridged(vec3(c.xy * 18.0, el * 22.0), 4);
  float rock = 0.5 + 0.5 * fbm(vec3(c.xy * 40.0, el * 30.0), 4);
  vec3 col = vec3(0.03, 0.025, 0.025) * (0.5 + rock) + vec3(0.02, 0.015, 0.012) * strata;
  // Lit from below by the lava: strong at the foot, fading up the cliff.
  float below = clamp((top - el) / (top + 0.25), 0.0, 1.0);
  col += vec3(0.5, 0.13, 0.03) * pow(below, 3.0) * (0.55 + 0.35 * strata + 0.3 * rock);
  // Lava falls: a few glowing streams pouring down from cracks in the rim.
  float lane = fract(h * 9.0 / PI + 0.37);
  float which = hash13(vec3(floor(h * 9.0 / PI + 0.37), 3.0, 1.0));
  float wob = snoise(vec3(h * 30.0, el * 12.0, 4.0)) * 0.06;
  float fall = exp(-pow((lane - 0.5 + wob) * 46.0, 2.0)) * step(0.7, which) * smoothstep(top, top - 0.03, el);
  col = mix(col, voHeat(0.55 + 0.35 * snoise(vec3(h * 80.0, el * 60.0, 2.0))), fall * 0.95);
  // Rim catches the glow of the sky.
  col += vec3(0.25, 0.08, 0.03) * smoothstep(top - 0.012, top, el);
  return col;
}

vec3 voLava(vec2 p, float dist) {
  float crack = voCrack(p, 0.0);
  float fine = 0.5 + 0.5 * fbm(vec3(p * 0.25, 7.0), 4);
  vec3 crust = vec3(0.07, 0.025, 0.018) * (0.6 + 0.8 * fine);
  // Crust is hotter (redder) where it is thin, near the cracks.
  crust += vec3(0.25, 0.04, 0.0) * smoothstep(0.35, 0.0, abs(snoise(vec3(p * 0.07, 0.3))));
#ifdef DESKVR_BAKED
  vec3 col = crust;   // the cracks are drawn live, flowing (env_volcano_live.glsl)
#else
  vec3 col = mix(crust, voHeat(crack), crack);
#endif
  // Hot haze over the lake hides the far shore a little.
  return mix(col, vec3(0.4, 0.1, 0.03), 1.0 - exp(-dist * 0.004));
}

vec3 environment(vec3 d) {
  float h = heading(d);
  float el = elevation(d);
  float top = voWallTop(h);
  if (d.y < 0.0) {
    // The ledge you stand on (a ragged edge about 3-4 m out), then the drop to the lava.
    float t = VO_LEDGE / d.y;
    vec2 p = d.xz * t;
    float edge = 3.3 + 0.5 * snoise(vec3(normalize(p) * 2.0, 5.0)) + 0.15 * snoise(vec3(p * 2.0, 8.0));
    if (length(p) < edge) {
      float grain = 0.5 + 0.5 * fbm(vec3(p * 3.0, 1.0), 5);
      float cracks = 1.0 - smoothstep(0.0, 0.03, abs(snoise(vec3(p * 1.4, 3.0))));
      vec3 rock = vec3(0.05, 0.045, 0.045) * (0.5 + grain);
      rock += vec3(0.4, 0.12, 0.03) * smoothstep(edge - 1.6, edge, length(p)) * 0.45;   // glow from the lake below the edge
      rock += vec3(0.8, 0.2, 0.02) * cracks * 0.12;
      return rock;
    }
    float tl = VO_LAKE / d.y;
    vec2 pl = d.xz * tl;
    if (length(pl) < voWallR(h)) return voLava(pl, tl);
    return voWall(d, h, el, top);
  }
  if (el < top) return voWall(d, h, el, top);
  return voSky(d);
}
