// Crystal Cave, live: slow waves of light roll through the crystals, and the lake's mirror shimmers with
// tiny ripples.
#ifndef ENV_CRYSTAL_SHARED
#define ENV_CRYSTAL_SHARED
const float CR_GROUND = -1.5;   // eyes 1.5 m above the rock you stand on
const float CR_SHORE = 4.6;     // the rock ends about here and the lake starts (metres)
#endif

vec3 live(vec3 col, vec3 d, vec3 eye, float t) {
  float sat = max(col.r, max(col.g, col.b)) - min(col.r, min(col.g, col.b));
  if (d.y < 0.0) {
    float tt = (CR_GROUND - eye.y) / d.y;
    vec2 p = eye.xz + d.xz * tt;
    if (length(p) > CR_SHORE - 0.6) {
      float rip = snoise(vec3(p * 1.6, t * 0.6)) * 0.5 + snoise(vec3(p * 4.0, t * 1.1)) * 0.25;
      col *= 0.9 + 0.22 * rip * smoothstep(0.0, 0.3, sat * 4.0);
    }
  }
  // A wave of light moving around the cave (and a slower, wider one the other way).
  vec3 s = vec3(d.x, abs(d.y), d.z);
  float w1 = pow(0.5 + 0.5 * sin(heading(s) * 3.0 - t * 0.8 + s.y * 4.0), 6.0);
  float w2 = 0.5 + 0.5 * sin(heading(s) * 1.0 + t * 0.35 + snoise(s * 2.0 + t * 0.05) * 2.0);
  float lift = (0.9 * w1 + 0.35 * w2) * smoothstep(0.02, 0.25, sat);
  return col * (0.85 + lift);
}
