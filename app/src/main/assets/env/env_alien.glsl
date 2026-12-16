// Alien World: a violet rocky plain with glowing crystal spires, a teal-to-orange sky with two suns,
// and a giant ringed planet filling a quarter of the sky. All DeskVR's own procedural code.

const float AL_GROUND = -1.6;
const vec3 AL_SUN1 = vec3(-0.5735, 0.1736, -0.8007);   // big orange sun, low on the left
const vec3 AL_SUN2 = vec3(0.7071, 0.3420, -0.6187);    // small blue-white sun, right and higher
// The planet: a sphere far away, seen ~24 degrees across its radius, centre up and to the right.
const vec3 AL_PC = vec3(0.32, 0.60, -0.73);           // direction to its centre (unit-ish)
const float AL_PR = 0.30;                             // radius at distance 1 (~17 degrees)
const vec3 AL_RN = vec3(0.3487, 0.7969, 0.4932);      // ring plane normal (tipped toward you)
// Light on the planet: from a third, unseen star behind your left shoulder, so you see its day side.
const vec3 AL_PL = vec3(-0.6, 0.35, 0.72);

vec3 alSky(vec3 d) {
  float e = max(d.y, 0.0);
  vec3 col = mix(vec3(0.95, 0.5, 0.35), vec3(0.15, 0.45, 0.55), smoothstep(0.0, 0.35, e));
  col = mix(col, vec3(0.03, 0.08, 0.2), smoothstep(0.3, 1.0, e));
  // Sun glows.
  float s1 = max(dot(d, AL_SUN1), 0.0), s2 = max(dot(d, AL_SUN2), 0.0);
  col += vec3(1.0, 0.55, 0.2) * (pow(s1, 8.0) * 0.4 + pow(s1, 120.0) * 0.8);
  col += vec3(0.6, 0.8, 1.0) * (pow(s2, 30.0) * 0.25 + pow(s2, 400.0) * 0.6);
  col = mix(col, vec3(1.0, 0.85, 0.6), smoothstep(0.9986, 0.9990, s1));
  col = mix(col, vec3(0.95, 0.98, 1.0), smoothstep(0.99955, 0.9997, s2));
  // Faint stars in the darker upper sky.
  vec3 p = d * 150.0; vec3 cell = floor(p);
  float dist = length(p - (cell + 0.2 + 0.6 * hash33(cell)));
  col += vec3(1.0) * pow(hash13(cell + 4.0), 18.0) * exp(-dist * dist / 0.02) * smoothstep(0.35, 0.8, e);
  return col;
}

// Planet and rings over the sky colour.
vec3 alPlanet(vec3 d, vec3 sky) {
  vec3 col = sky;
  vec3 C = AL_PC * 1.0;
  // Ring plane hit (rings drawn first, then the planet in front or behind).
  float dn = dot(d, AL_RN);
  float tr = abs(dn) > 1e-4 ? dot(C, AL_RN) / dn : -1.0;
  vec4 ring = vec4(0.0);
  if (tr > 0.0) {
    vec3 q = d * tr - C;
    float rr = length(q) / AL_PR;
    if (rr > 1.25 && rr < 2.2) {
      float bands = 0.55 + 0.45 * sin(rr * 40.0) * sin(rr * 13.0 + 1.0);
      bands *= smoothstep(1.25, 1.32, rr) * smoothstep(2.2, 2.05, rr);
      bands *= 1.0 - 0.85 * smoothstep(0.03, 0.0, abs(rr - 1.75));  // a dark gap
      // Shadow of the planet on the rings (light from sun 2).
      vec3 L = normalize(AL_PL);
      vec3 rp = q;
      float b = dot(rp, L); float c = dot(rp, rp) - AL_PR * AL_PR;
      float shadow = (b < 0.0 && b * b - c > 0.0) ? 0.25 : 1.0;
      vec3 rc = mix(vec3(0.85, 0.75, 0.6), vec3(0.6, 0.7, 0.85), smoothstep(1.5, 2.2, rr));
      ring = vec4(rc * shadow * 1.1, bands * 0.85);
    }
  }
  // Planet sphere.
  float b = dot(d, C);
  float disc = b * b - (dot(C, C) - AL_PR * AL_PR);
  float tp = disc > 0.0 ? b - sqrt(disc) : -1.0;
  bool ringFront = ring.a > 0.0 && (tp < 0.0 || tr < tp);
  if (!ringFront) col = mix(col, ring.rgb, ring.a);
  if (tp > 0.0) {
    vec3 n = normalize(d * tp - C);
    // Latitude bands around the planet's own axis (the ring normal), with storms.
    float lat = dot(n, AL_RN);
    float w = fbm(n * 3.0, 4);
    float band = sin(lat * 26.0 + w * 2.5) * 0.5 + 0.5;
    vec3 pc = mix(vec3(0.55, 0.3, 0.55), vec3(0.95, 0.7, 0.5), band);
    pc = mix(pc, vec3(0.3, 0.55, 0.75), smoothstep(0.3, 0.8, fbm(n * 6.0 + 2.0, 3)) * 0.4);
    float lit = max(dot(n, normalize(AL_PL)), 0.0) * 1.05 + max(dot(n, AL_SUN2), 0.0) * 0.25;
    // The rings' shadow across the planet.
    vec3 PLn = normalize(AL_PL);
    float dl = dot(PLn, AL_RN);
    vec3 sp = d * tp - C;
    float ts = abs(dl) > 1e-3 ? -dot(sp, AL_RN) / dl : -1.0;
    if (ts > 0.0) {
      float rr = length(sp + PLn * ts) / AL_PR;
      lit *= 1.0 - 0.5 * smoothstep(1.2, 1.32, rr) * smoothstep(2.25, 2.05, rr);
    }
    vec3 pcol = pc * (0.06 + lit);
    pcol += vec3(0.4, 0.6, 0.9) * pow(1.0 - max(dot(n, -d), 0.0), 3.0) * 0.35;  // haze at the edge
    col = pcol;
  }
  if (ringFront) col = mix(col, ring.rgb, ring.a);
  return col;
}

// Far cliffs and spires around the horizon (radians above it).
float alSkyline(float hd) {
  vec3 c = vec3(cos(hd), sin(hd), 0.0);
  float mesa = 0.04 + 0.05 * smoothstep(0.0, 0.3, snoise(c * 2.0 + 3.0));
  float spire = pow(max(snoise(c * 22.0), 0.0), 6.0) * 0.5;
  return mesa + spire;
}

vec3 environment(vec3 d) {
  float el = elevation(d);
  float hd = heading(d);
  if (d.y > 0.0) {
    float sk = alSkyline(hd);
    if (el < sk) {
      float glow = smoothstep(sk - 0.02, sk, el) * step(0.1, sk - 0.04);
      vec3 rock = vec3(0.12, 0.05, 0.16) * (0.7 + 0.3 * snoise(vec3(hd * 30.0, el * 60.0, 1.0)));
      vec3 col = mix(rock, vec3(0.35, 0.18, 0.3), exp(-el * 25.0) * 0.6);   // haze at the foot
      return col + vec3(0.2, 1.0, 0.85) * glow * 0.6;
    }
    return alPlanet(d, alSky(d));
  }
  // The plain: rocks and cracked violet ground with glowing teal veins, fading into haze.
  float t = AL_GROUND / d.y;
  vec2 p = d.xz * t;
  float n = fbm(vec3(p * 0.35, 0.0), 5);
  float rocks = smoothstep(0.25, 0.45, fbm(vec3(p * 0.9, 5.0), 4));
  float vein = 1.0 - smoothstep(0.0, 0.03 * clamp(t / 8.0, 0.2, 1.0), abs(snoise(vec3(p * 0.25, 2.0))));
  vein *= smoothstep(40.0, 5.0, t);
  vec3 g = mix(vec3(0.25, 0.1, 0.3), vec3(0.45, 0.22, 0.35), n * 0.5 + 0.5);
  g = mix(g, vec3(0.1, 0.04, 0.12), rocks);
  // Lit by the orange sun from the left.
  float sl = 0.55 + 0.45 * snoise(vec3(p * 2.0, 8.0)) * (1.0 - rocks);
  g *= vec3(1.0, 0.8, 0.75) * sl;
  g += vec3(0.1, 1.0, 0.85) * vein * 0.7;
  vec3 haze = vec3(0.75, 0.42, 0.4);
  return mix(g, haze, 1.0 - exp(-t * 0.018));
}
