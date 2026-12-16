// Black Hole: floating a safe-ish distance from a black hole. Its blazing accretion disk wraps around it,
// and gravity bends the light: the far side of the disk shows above and below the hole, and the stars
// behind are smeared into arcs. Rays are bent step by step with the usual Schwarzschild photon trick
// (acceleration -1.5 h^2 r / |r|^5, units of the hole's radius). All DeskVR's own code.

const vec3 BH_C = vec3(0.0, 0.0, -11.0);           // straight ahead, 11 hole radii away
const vec3 BH_N = vec3(0.0, 0.9848, 0.1736);       // disk's axis, tipped 10 degrees toward you
const float BH_IN = 2.6, BH_OUT = 11.0;            // disk inner and outer radius

vec3 bhSky(vec3 d) {
  vec3 col = vec3(0.0);
  // Nebula clouds, deep blue and violet.
  float n = fbm(d * 2.5 + 4.0, 5);
  col += vec3(0.10, 0.05, 0.22) * smoothstep(-0.1, 0.6, n) + vec3(0.02, 0.06, 0.14) * smoothstep(0.0, 0.7, fbm(d * 1.4, 4));
  for (int i = 0; i < 3; i++) {
    float s = i == 0 ? 80.0 : (i == 1 ? 190.0 : 420.0);
    vec3 p = d * s;
    vec3 cell = floor(p);
    vec3 h = hash33(cell + float(i) * 11.0);
    float dist = length(p - (cell + 0.15 + 0.7 * h));
    float b = pow(hash13(cell + 1.3 + float(i)), i == 2 ? 12.0 : 20.0) * (i == 0 ? 3.5 : 1.8);
    col += mix(vec3(0.7, 0.8, 1.0), vec3(1.0, 0.85, 0.7), h.z) * b * exp(-dist * dist / 0.02);
  }
  return col;
}

// Colour of the disk at point p (relative to the hole) for a ray travelling along dir.
vec4 bhDisk(vec3 p, vec3 dir) {
  float r = length(p);
  if (r < BH_IN || r > BH_OUT) return vec4(0.0);
  vec3 ex = normalize(cross(BH_N, vec3(0.0, 0.0, 1.0)));
  vec3 ey = cross(BH_N, ex);
  float ang = atan(dot(p, ey), dot(p, ex));
  float x = (r - BH_IN) / (BH_OUT - BH_IN);
  // Swirling streaks: noise stretched around the circle, sheared with radius.
  float sw = ang + 3.0 / sqrt(r);
  float streak = 0.55 + 0.45 * fbm(vec3(cos(sw) * 2.0, sin(sw) * 2.0, r * 1.6), 5);
  streak *= 0.85 + 0.15 * sin(r * 7.0 + fbm(vec3(r, ang, 1.0), 2) * 4.0);
  // Hot inside, cooler outside.
  float temp = pow(1.0 - x, 1.6);
  vec3 c = mix(vec3(0.9, 0.25, 0.05), vec3(1.0, 0.85, 0.55), temp);
  c = mix(c, vec3(0.85, 0.9, 1.0), smoothstep(0.85, 1.0, 1.0 - x));
  // Doppler: the side spinning toward you is much brighter.
  vec3 vel = normalize(cross(BH_N, p));
  float dop = 1.0 + 0.4 * dot(vel, -dir);
  float a = smoothstep(0.0, 0.08, x) * smoothstep(1.0, 0.6, x);
  return vec4(c * streak * (0.4 + 2.4 * temp) * dop * dop * dop, a * clamp(streak * 1.2, 0.0, 1.0));
}

vec3 environment(vec3 d) {
  vec3 pos = -BH_C;          // camera relative to the hole
  vec3 vel = d;
  vec3 hv = cross(pos, vel);
  float h2 = dot(hv, hv);
  vec3 col = vec3(0.0);
  float alpha = 0.0;
  bool fell = false;
  float side = dot(pos, BH_N);
  for (int i = 0; i < 300; i++) {
    float r = length(pos);
    float dt = clamp(0.08 * r, 0.04, 1.2);
    vec3 acc = -1.5 * h2 * pos / pow(r, 5.0);
    vec3 np = pos + vel * dt;
    vel += acc * dt;
    np = pos + vel * dt;
    // Crossed the disk plane?
    float ns = dot(np, BH_N);
    if (ns * side < 0.0) {
      vec3 hit = mix(pos, np, side / (side - ns));
      vec4 dk = bhDisk(hit, normalize(vel));
      col += dk.rgb * dk.a * (1.0 - alpha);
      alpha += dk.a * (1.0 - alpha);
    }
    side = ns;
    pos = np;
    if (length(pos) < 1.0) { fell = true; break; }
    if (length(pos) > 40.0 && dot(pos, vel) > 0.0) break;
  }
  if (!fell) col += bhSky(normalize(vel)) * (1.0 - alpha);
  // Thin bright photon ring just outside the shadow.
  col = col / (1.0 + col * 0.35);   // soft tone map so the hot inner disk doesn't clip flat
  return pow(col, vec3(0.85));
}
