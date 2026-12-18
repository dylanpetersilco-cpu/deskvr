// Thunderstorm: night on an open prairie under a giant rotating storm cloud. The cloud's spiral fills the sky
// overhead, rain curtains hang in the distance, a far-off town glows on the horizon and the wet grass shines.
// In the app, lightning forks down and lights the clouds from inside (env_storm_live.glsl) and rain falls
// around you (EnvParticles). All DeskVR's own procedural code on the shared noise.

const float ST_GROUND = -1.6;   // eyes 1.6 m above the grass
const vec3 ST_EYE = vec3(0.0, 0.0, -1.0);   // the storm's core is straight ahead

// Cloud base seen along d (d.y > 0): a slowly spiralling layer, darker in the core.
float stCloud(vec3 d) {
  vec2 p = d.xz / (d.y + 0.05);
  vec2 c = p - vec2(0.0, -2.2);           // spiral centre, ahead of you
  float r = length(c);
  float a = atan(c.y, c.x) + r * 0.55;    // the wind wraps the cloud into a spiral
  vec2 q = vec2(cos(a), sin(a)) * r;
  float n = fbm(vec3(q * 0.9, 3.0), 6);
  float bands = 0.5 + 0.5 * sin(a * 3.0 + n * 3.0 + r * 1.5);
  return clamp(0.55 + 0.6 * n + 0.25 * bands, 0.0, 1.0);
}

vec3 stSky(vec3 d) {
  float e = max(d.y, 0.0);
  float c = stCloud(d);
  // Deep blue-grey storm, a little lighter underneath the thinner bits.
  vec3 col = mix(vec3(0.03, 0.038, 0.055), vec3(0.16, 0.18, 0.22), c * c);
  // Brighter toward the horizon, where you see the storm's edge against the last light.
  col += vec3(0.05, 0.06, 0.08) * exp(-e * 5.0);
  // Under the core: the dark wall cloud hanging down.
  float hd = heading(d);
  float wall = exp(-hd * hd * 6.0) * smoothstep(0.35, 0.05, e);
  col = mix(col, vec3(0.015, 0.018, 0.026), wall * 0.8);
  // A faint orange glow on the cloud base from the town far behind you.
  col += vec3(0.08, 0.04, 0.015) * exp(-e * 6.0) * (0.5 + 0.5 * -d.z) * smoothstep(-0.2, 0.6, c);
  // Rain curtains: grey streaks hanging from the cloud near the horizon, to the left and right.
  float curtain = smoothstep(0.25, 0.75, snoise(vec3(hd * 4.0, 0.0, 6.0))) * exp(-e * 10.0);
  float streak = 0.6 + 0.4 * snoise(vec3(hd * 120.0 + e * 40.0, e * 2.0, 1.0));
  col = mix(col, vec3(0.13, 0.145, 0.17), curtain * streak * 0.7);
  return col;
}

// Low hills on the horizon (elevation angle) and the town's lights on them.
float stHills(float h) {
  vec3 c = vec3(cos(h), sin(h), 0.0);
  return 0.012 + 0.012 * (0.5 + 0.5 * snoise(c * 2.0 + 3.0)) + 0.004 * snoise(c * 9.0);
}
vec3 stTown(float h, float el, float top) {
  // Only behind you (heading near +-PI), as a scatter of warm points just under the hilltop.
  float behind = smoothstep(2.2, 2.9, abs(h));
  vec2 g = vec2(h * 420.0, el * 900.0);
  vec2 cell = floor(g);
  float k = hash13(vec3(cell, 4.0));
  vec2 f = fract(g) - 0.5;
  float pt = exp(-dot(f, f) * 18.0) * step(0.86, k) * smoothstep(top, top - 0.004, el) * smoothstep(top - 0.02, top - 0.012, el);
  return mix(vec3(1.0, 0.6, 0.25), vec3(0.9, 0.85, 1.0), step(0.95, k)) * pt * behind * 1.4;
}

vec3 environment(vec3 d) {
  float h = heading(d);
  float el = elevation(d);
  float top = stHills(h);
  if (el > top) return stSky(d);
  if (el > 0.0) return vec3(0.018, 0.02, 0.026) + stTown(h, el, top);
  // Wet prairie grass with puddles that mirror the sky.
  float t = ST_GROUND / d.y;
  vec2 p = d.xz * t;
  float tuft = 0.5 + 0.5 * fbm(vec3(p * 1.7, 2.0), 5);
  float blades = 0.5 + 0.5 * snoise(vec3(p * 14.0, 1.0));
  vec3 grass = vec3(0.04, 0.055, 0.035) * (0.5 + tuft) * (0.7 + 0.5 * blades);
  float puddle = smoothstep(0.28, 0.36, fbm(vec3(p * 0.22, 9.0), 4));
  vec3 r = vec3(d.x, -d.y, d.z);
  float rr = stHills(h);
  vec3 refl = elevation(r) > rr ? stSky(r) : vec3(0.01, 0.012, 0.015) + stTown(h, elevation(r), rr);
  float fres = 0.3 + 0.7 * pow(1.0 - abs(d.y), 5.0);
  vec3 col = mix(grass, refl * 0.9, puddle * fres);
  // A sheen of wet grass toward the horizon.
  col += vec3(0.02, 0.025, 0.03) * pow(1.0 - abs(d.y), 8.0) * (1.0 - puddle);
  return col;
}
