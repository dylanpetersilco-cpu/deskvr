// Mountaintop: you sit on a snowy summit above a sea of clouds, early morning sun ahead and to the right.
// Entirely procedural (DeskVR's own code on the shared noise): nothing is downloaded or shipped but this text.

const vec3 SUN = vec3(0.5276, 0.1564, -0.8349); // normalize(0.55, 0.163, -0.87): ~9 deg up, ahead-right
const float SUN_HEADING = 0.5634;                // atan(SUN.x, -SUN.z)

vec3 skyColor(vec3 d) {
  float el = max(d.y, 0.0);
  vec3 zenith = vec3(0.17, 0.33, 0.62);
  vec3 horizon = vec3(0.92, 0.80, 0.68);
  vec3 c = mix(horizon, zenith, pow(el, 0.42));
  float sd = max(dot(d, SUN), 0.0);
  c += vec3(1.0, 0.72, 0.42) * (0.30 * pow(sd, 6.0) + 0.55 * pow(sd, 60.0));
  c += vec3(1.0, 0.96, 0.86) * smoothstep(0.99955, 0.99975, sd) * 3.0;
  // High, thin clouds.
  if (d.y > 0.0) {
    vec2 uv = d.xz / (d.y + 0.06);
    float n = fbm(vec3(uv * vec2(0.22, 0.55), 1.7), 6);
    float cl = smoothstep(0.08, 0.65, n) * smoothstep(0.01, 0.2, d.y);
    vec3 cc = mix(vec3(1.0, 0.80, 0.66), vec3(0.98, 0.97, 1.0), smoothstep(0.0, 0.5, el));
    c = mix(c, cc * (0.82 + 0.45 * pow(sd, 3.0)), cl * 0.6);
  }
  return c;
}

// Horizon line of one ridge layer (elevation angle in radians) at heading h.
float ridgeLine(float h, float base, float amp, float freq, float seed) {
  vec3 p = vec3(cos(h), sin(h), seed) * freq;
  return base + amp * (ridged(p, 6) - 0.45);
}
// The same line with only the big shapes, for lighting (fine detail would make the shading flicker in stripes).
float ridgeShape(float h, float base, float amp, float freq, float seed) {
  vec3 p = vec3(cos(h), sin(h), seed) * freq;
  return base + amp * (ridged(p, 3) - 0.45);
}

// Rock and snow colour of a ridge layer at this pixel. depth = how far below the ridge line (radians).
vec3 ridgeColor(float h, float el, float line, float slope, float haze, float seed) {
  float depth = line - el;
  float snowLine = 0.012 + 0.03 * (0.5 + 0.5 * snoise(vec3(cos(h) * 9.0, sin(h) * 9.0, seed)));
  float gully = ridged(vec3(cos(h) * 30.0, sin(h) * 30.0, el * 30.0 + seed), 4);
  float snow = smoothstep(snowLine + 0.02, snowLine - 0.01, depth - 0.02 * gully);
  snow = max(snow, smoothstep(0.55, 0.9, gully) * 0.7);
  // Faces turned toward the sun are lit warm, the others cool blue shadow: the big slope of the ridge,
  // broken up into rock facets by a noise surface (varies with height too, so no full-height stripes).
  float side = sign(SUN_HEADING - h + 1e-4);
  vec3 q = vec3(cos(h) * 14.0, sin(h) * 14.0, el * 14.0 + seed);
  float facet = fbm(q + vec3(0.06, 0.0, 0.0), 3) - fbm(q - vec3(0.06, 0.0, 0.0), 3);
  float lit = smoothstep(-0.5, 0.5, -slope * side * 1.5 + facet * side * 2.5);
  vec3 rock = mix(vec3(0.16, 0.15, 0.17), vec3(0.42, 0.33, 0.27), lit);
  vec3 sn = mix(vec3(0.56, 0.64, 0.80), vec3(1.0, 0.90, 0.80), lit);
  vec3 c = mix(rock, sn, snow);
  vec3 hazeCol = vec3(0.80, 0.78, 0.82);
  return mix(c, hazeCol, haze);
}

vec3 cloudSea(vec3 d) {
  // Seen from above: the cloud tops on a plane far below, lit low from the sun.
  float down = max(-d.y, 0.002);
  vec2 uv = d.xz / down * 0.35;
  // Billows: rounded puffs (1 - |noise|) over a gentle swell.
  float n = 0.6 * (1.0 - abs(snoise(vec3(uv * 0.5, 3.1)))) + 0.4 * fbm(vec3(uv * 1.3, 4.2), 5);
  float n2 = 0.6 * (1.0 - abs(snoise(vec3(uv * 0.5 + vec2(0.03, 0.0), 3.1)))) + 0.4 * fbm(vec3(uv * 1.3 + vec2(0.078, 0.0), 4.2), 5);
  float shade = clamp(0.6 + (n - n2) * 6.0 * sign(SUN.x) + 0.3 * (n - 0.5), 0.0, 1.0);
  float sd = max(dot(normalize(vec3(d.x, 0.0, d.z)), normalize(vec3(SUN.x, 0.0, SUN.z))), 0.0);
  vec3 lit = mix(vec3(0.98, 0.90, 0.86), vec3(1.0, 0.86, 0.68), pow(sd, 4.0));
  vec3 shadow = vec3(0.62, 0.66, 0.80);
  vec3 c = mix(shadow, lit, shade * (0.75 + 0.25 * n));
  // Towards the horizon the sea of clouds fades into haze.
  float far = smoothstep(0.25, 0.0, down);
  return mix(c, vec3(0.93, 0.85, 0.80), far * 0.7);
}

vec3 environment(vec3 d) {
  float el = elevation(d);
  float h = heading(d);
  vec3 c = skyColor(d);
  float e = 0.03;
  // Far range: pale and hazy, just above the clouds.
  float l0 = ridgeLine(h, 0.004, 0.08, 1.6, 1.0);
  if (el < l0) c = ridgeColor(h, el, l0, (ridgeShape(h + e, 0.004, 0.08, 1.6, 1.0) - ridgeShape(h - e, 0.004, 0.08, 1.6, 1.0)) / (2.0 * e), 0.55, 1.0);
  // The sea of clouds fills every valley.
  float top = -0.045 + 0.01 * snoise(vec3(cos(h) * 5.0, sin(h) * 5.0, 7.0));
  if (el < top) c = cloudSea(d);
  // Nearer peaks poke through the clouds.
  float l1 = ridgeLine(h, -0.07, 0.17, 2.4, 2.0);
  // Their feet stand in the clouds too (wisps soften the line).
  float foot = -0.11 + 0.025 * fbm(vec3(cos(h) * 12.0, sin(h) * 12.0, el * 40.0), 4);
  if (el < l1 && el > foot) c = ridgeColor(h, el, l1, (ridgeShape(h + e, -0.07, 0.17, 2.4, 2.0) - ridgeShape(h - e, -0.07, 0.17, 2.4, 2.0)) / (2.0 * e), 0.18, 2.0);
  // The summit you sit on: snow and rock, 1.3 m below your eyes, its edge a few metres away.
  if (d.y < -0.2) {
    vec2 g = d.xz * (1.3 / -d.y);
    float r = length(g);
    float edge = 3.2 + 1.6 * (0.5 + 0.5 * snoise(vec3(cos(h) * 2.0, sin(h) * 2.0, 11.0)));
    float onTop = smoothstep(edge + 0.25, edge - 0.25, r);
    if (onTop > 0.0) {
      float n = fbm(vec3(g * 0.9, 5.0), 5);
      float rock = smoothstep(0.32, 0.5, n + 0.25 * smoothstep(1.8, edge, r) + 0.12 * fbm(vec3(g * 5.0, 1.0), 3));
      vec3 snowC = vec3(0.86, 0.89, 0.95) * (0.92 + 0.08 * fbm(vec3(g * 6.0, 2.0), 3));
      vec3 rockC = vec3(0.24, 0.22, 0.23) * (0.8 + 0.4 * fbm(vec3(g * 4.0, 8.0), 3));
      vec3 ground = mix(snowC, rockC, rock);
      // Lit a little warmer toward the sun.
      ground *= 0.9 + 0.15 * max(dot(normalize(vec3(g.x, 0.0, g.y) + 1e-4), normalize(vec3(SUN.x, 0.0, SUN.z))), 0.0);
      c = mix(c, ground, onTop);
    }
  }
  return c;
}
