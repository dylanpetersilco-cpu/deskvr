// Jarvis: a holographic command deck for DeskVR's voice assistant (18 Dec, Dylan asked for Jarvis as its own
// place). Night-blue void, a glossy deck under you ringed with glowing circles, a far wall of faint hexagon
// panels all round, and a holographic core ahead that is drawn live (env_jarvis_live.glsl) and pulses when
// Jarvis listens or talks. All DeskVR's own procedural code (helpers in env_common.glsl).
#ifndef ENV_JARVIS_SHARED
#define ENV_JARVIS_SHARED
const float JV_DECK = -1.5;                       // eyes 1.5 m above the deck
const vec3 JV_CORE = vec3(0.0, 0.25, -6.0);      // the core: 6 m ahead, a little above eye height
const float JV_CORE_R = 1.1;
const vec3 JV_CYAN = vec3(0.25, 0.8, 1.0);
const vec3 JV_GOLD = vec3(1.0, 0.72, 0.3);
// Distance to the nearest hexagon edge (0 at an edge) for point p in a hex grid of unit cell size.
float jvHexEdge(vec2 p) {
  const vec2 s = vec2(1.0, 1.7320508);
  vec2 a = mod(p, s) - s * 0.5;
  vec2 b = mod(p - s * 0.5, s) - s * 0.5;
  vec2 g = dot(a, a) < dot(b, b) ? a : b;
  vec2 q = abs(g);
  return 0.5 - max(dot(q, s * 0.5), q.x);
}
#endif

vec3 jvSky(vec3 d) {
  float e = d.y;
  vec3 col = mix(vec3(0.010, 0.030, 0.060), vec3(0.002, 0.006, 0.016), smoothstep(-0.05, 0.7, e));
  // Faint glow along the horizon, strongest toward the core.
  float front = max(-d.z, 0.0);
  col += JV_CYAN * exp(-abs(e) * 9.0) * (0.04 + 0.08 * front * front);
  // Floating dust motes.
  vec3 p = d * 120.0;
  vec3 cell = floor(p);
  vec3 h = hash33(cell);
  float dist = length(p - (cell + 0.2 + 0.6 * h));
  col += JV_CYAN * pow(hash13(cell + 5.0), 20.0) * 1.2 * exp(-dist * dist / 0.04);
  // The far wall: a ring of hexagon panels 14 m away, from the deck up to ~30 degrees.
  float el = elevation(d);
  if (el > -0.08 && el < 0.55) {
    float hd = heading(d);
    vec2 uv = vec2(hd * 14.0, tan(el) * 14.0 + 1.5) * 1.1;
    float edge = jvHexEdge(uv);
    float w = fwidth(uv.x) * 1.5 + 0.01;
    float line = 1.0 - smoothstep(0.0, w + 0.02, edge);
    float cellId = hash13(floor(vec3(uv * 1.0, 3.0)));
    float lit = step(0.86, cellId) * 0.25;   // a few panels faintly lit
    float fade = smoothstep(-0.08, 0.02, el) * (1.0 - smoothstep(0.3, 0.55, el));
    col += JV_CYAN * (line * 0.06 + lit * (0.5 - edge) * 0.25) * fade;
  }
  return col;
}

vec3 environment(vec3 d) {
  if (d.y >= 0.0) return jvSky(d);
  // The deck.
  float t = JV_DECK / d.y;
  vec2 p = d.xz * t;
  float r = length(p);
  vec3 col = vec3(0.006, 0.014, 0.026);
  // Fine hexagon tiles, fading with distance.
  float edge = jvHexEdge(p * 1.6);
  float w = fwidth(p.x) * 1.6 + 1e-4;
  col += JV_CYAN * (1.0 - smoothstep(0.0, w * 1.5 + 0.015, edge)) * 0.05 * exp(-r * 0.12);
  // Gloss: the core's light and the horizon reflected in the deck.
  vec3 rd = vec3(d.x, -d.y, d.z);
  col += jvSky(rd) * 0.25;
  col += JV_CYAN * exp(-abs(p.x) * 1.8) * smoothstep(0.0, -1.0, p.y) * 0.05 * exp(-abs(p.y + 6.0) * 0.25);
  // Haze where the deck meets the far wall.
  col = mix(col, vec3(0.02, 0.06, 0.1), smoothstep(8.0, 30.0, r) * 0.7);
  return col;
}
