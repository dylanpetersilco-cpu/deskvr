// Cinema: a dark auditorium, lights down. You sit in a middle row; rows of red seats step down to a big,
// unlit screen; warm wall lights and amber step lights. Ray-marched once into a cube map (DeskVR's own
// code on the shared helpers), so it costs nothing per frame.

// Metres; your eyes are the origin, your row's floor 1.2 m below.
const float SCREEN_Z = -13.0;
const float BACK_Z = 5.0;
const float HALF_W = 8.0;
const float CEIL = 4.5;
const float ROW_DEPTH = 1.05;
const float ROW_DROP = 0.2;

float floorAt(float z) {
  // Stadium steps: each row nearer the screen is lower.
  float k = clamp(floor((-z + 0.45) / ROW_DEPTH), -3.0, 11.0);
  return -1.2 - ROW_DROP * k;
}

float sdBox(vec3 p, vec3 b) { vec3 q = abs(p) - b; return length(max(q, 0.0)) + min(max(q.x, max(q.y, q.z)), 0.0); }
float sdRound(vec3 p, vec3 b, float r) { return sdBox(p, b - r) - r; }

// Seats: one per 0.56 m across, in two blocks with aisles, one row per ROW_DEPTH.
float seatAt(vec3 p, float k, float cx) {
  if (k < 2.0 || k > 11.0) return 1e3; // the row right in front is left out: nothing nearer than your screens
  float ax = abs(cx);
  if (ax > 7.2 || (ax > 4.3 && ax < 5.1)) return 1e3; // walls / aisles
  float fy = -1.2 - ROW_DROP * k;
  float zBack = -(k * ROW_DEPTH) + 0.3;   // back rest of row k (seen from behind)
  vec3 q = vec3(p.x - cx, p.y - fy, p.z - zBack);
  float back = sdRound(q - vec3(0.0, 0.72, 0.0), vec3(0.25, 0.36, 0.07), 0.05);
  float seat = sdRound(q - vec3(0.0, 0.44, -0.27), vec3(0.24, 0.07, 0.22), 0.04);
  float arm = sdRound(vec3(abs(q.x) - 0.28, q.y - 0.6, q.z + 0.2), vec3(0.03, 0.03, 0.25), 0.02);
  return min(min(back, seat), arm);
}
float seats(vec3 p) {
  // The nearest seats in this and the neighbouring rows and columns (repetition without seams).
  float pitch = 0.56;
  float k0 = floor((-p.z + 0.45) / ROW_DEPTH);
  float c0 = floor(p.x / pitch);
  float d = 1e3;
  for (int dk = -1; dk <= 1; dk++)
    for (int dc = -1; dc <= 1; dc++)
      d = min(d, seatAt(p, k0 + float(dk), (c0 + float(dc) + 0.5) * pitch));
  return d;
}

// Material ids: 1 floor, 2 seat, 3 wall, 4 screen, 5 ceiling.
vec2 scene(vec3 p) {
  vec2 r = vec2(p.y - floorAt(p.z), 1.0);
  float s = seats(p);
  if (s < r.x) r = vec2(s, 2.0);
  float wall = min(HALF_W - abs(p.x), BACK_Z - p.z);
  if (wall < r.x) r = vec2(wall, 3.0);
  float front = p.z - SCREEN_Z;
  if (front < r.x) r = vec2(front, 4.0);
  float ceil = CEIL - p.y;
  if (ceil < r.x) r = vec2(ceil, 5.0);
  return r;
}

vec3 normalAt(vec3 p) {
  vec2 e = vec2(0.003, 0.0);
  return normalize(vec3(scene(p + e.xyy).x - scene(p - e.xyy).x, scene(p + e.yxy).x - scene(p - e.yxy).x,
    scene(p + e.yyx).x - scene(p - e.yyx).x));
}

// The big screen: a pale surface, faintly lit, with dark red curtains at its sides.
const vec3 SCREEN_C = vec3(0.0, 0.9, SCREEN_Z);
const vec2 SCREEN_HALF = vec2(6.0, 2.6);

vec3 light(vec3 p, vec3 n) {
  vec3 c = vec3(0.012, 0.012, 0.016); // a little ambient
  // Glow from the big screen (the projector's idle light).
  vec3 toS = SCREEN_C - p;
  float ds = length(toS);
  c += vec3(0.30, 0.34, 0.42) * max(dot(n, toS / ds), 0.0) * 8.0 / (8.0 + ds * ds);
  // Warm wall lights, every 3 m along both side walls, 2 m up.
  for (int i = 0; i < 6; i++) {
    float z = 2.5 - 3.0 * float(i);
    for (int sgn = 0; sgn < 2; sgn++) {
      vec3 lp = vec3(sgn == 0 ? -HALF_W + 0.15 : HALF_W - 0.15, 1.3, z);
      vec3 l = lp - p;
      float d2 = dot(l, l);
      c += vec3(1.0, 0.62, 0.32) * 0.35 * max(dot(n, l * inversesqrt(d2)), 0.0) / (0.3 + d2);
    }
  }
  return c;
}

vec3 shade(vec3 p, vec3 d, float m) {
  vec3 n = normalAt(p);
  vec3 alb;
  vec3 emit = vec3(0.0);
  if (m < 1.5) {
    // Carpet: dark blue-grey with a small pattern; amber step lights at the aisle edges.
    float pat = 0.5 + 0.5 * snoise(vec3(p.xz * 7.0, 1.0));
    alb = mix(vec3(0.05, 0.05, 0.08), vec3(0.09, 0.07, 0.12), pat);
    float ax = abs(p.x);
    float edge = fract((-p.z + 0.45) / ROW_DEPTH);
    float aisle = (ax > 4.32 && ax < 5.08) ? 1.0 : 0.0;
    float dotL = aisle * smoothstep(0.06, 0.0, abs(edge - 0.03)) * smoothstep(0.08, 0.0, abs(abs(ax - 4.7) - 0.33));
    emit += vec3(1.0, 0.55, 0.15) * dotL * 1.2;
  } else if (m < 2.5) {
    float weave = 0.85 + 0.15 * snoise(p * 40.0);
    alb = vec3(0.42, 0.05, 0.07) * weave;
  } else if (m < 3.5) {
    // Fabric wall panels with vertical ribs; wall lights glow.
    float rib = 0.7 + 0.3 * smoothstep(0.0, 0.1, abs(fract((abs(p.x) > HALF_W - 0.1 ? p.z : p.x) * 1.4) - 0.5));
    alb = vec3(0.10, 0.07, 0.08) * rib;
    for (int i = 0; i < 6; i++) {
      float z = 2.5 - 3.0 * float(i);
      vec2 q = vec2(p.z - z, p.y - 1.3);
      if (abs(p.x) > HALF_W - 0.05) emit += vec3(1.0, 0.68, 0.38) * exp(-dot(q, q) / 0.01) * 1.6;
    }
  } else if (m < 4.5) {
    vec2 q = p.xy - SCREEN_C.xy;
    float inScreen = step(abs(q.x), SCREEN_HALF.x) * step(abs(q.y), SCREEN_HALF.y);
    vec3 curtain = vec3(0.30, 0.03, 0.05) * (0.6 + 0.4 * sin(p.x * 18.0));
    alb = mix(curtain, vec3(0.0), inScreen);
    // The screen itself, softly lit, a touch brighter in the middle.
    float centre = exp(-dot(q / SCREEN_HALF, q / SCREEN_HALF) * 0.8);
    emit += inScreen * vec3(0.06, 0.065, 0.08) * (0.6 + 0.4 * centre);
    // Black masking border around it.
    float border = step(abs(q.x), SCREEN_HALF.x + 0.35) * step(abs(q.y), SCREEN_HALF.y + 0.3) * (1.0 - inScreen);
    alb *= 1.0 - border;
  } else {
    alb = vec3(0.03, 0.03, 0.04);
    // Tiny ceiling lights, like stars.
    vec3 cell = floor(vec3(p.x * 1.2, 0.0, p.z * 1.2));
    float h = hash13(cell);
    vec2 f = fract(vec2(p.x * 1.2, p.z * 1.2)) - 0.5;
    emit += vec3(1.0, 0.85, 0.6) * step(0.86, h) * exp(-dot(f, f) / 0.0015) * 0.8;
  }
  // Ambient occlusion from the distance field (darker in corners and between seats).
  float ao = 1.0;
  for (int i = 1; i <= 4; i++) {
    float h = 0.06 * float(i);
    ao -= (h - scene(p + n * h).x) * (0.6 / float(i));
  }
  ao = clamp(ao, 0.25, 1.0);
  return alb * light(p, n) * ao * 2.4 + emit;
}

vec3 environment(vec3 d) {
  float t = 0.02;
  vec3 col = vec3(0.0);
  for (int i = 0; i < 160; i++) {
    vec3 p = d * t;
    vec2 h = scene(p);
    if (h.x < 0.0015 * t) { col = shade(p, d, h.y); break; }
    t += h.x * 0.7;
    if (t > 40.0) break;
  }
  // Display gamma (lighting above is linear).
  return pow(max(col, 0.0), vec3(1.0 / 2.2));
}
