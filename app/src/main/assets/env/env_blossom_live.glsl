// Cherry Blossoms, live: sunlight dapples through moving branches across the meadow, and the lake glitters.
#ifndef ENV_BLOSSOM_SHARED
#define ENV_BLOSSOM_SHARED
const float BL_GROUND = -1.6;   // eyes 1.6 m above the grass
const vec3 BL_SUN = vec3(-0.6359, 0.1045, -0.7647);   // low, ahead-left (6 degrees up)
const float BL_LAKE = 13.0;     // the lake starts about this far ahead
#endif

vec3 live(vec3 col, vec3 d, vec3 eye, float t) {
  if (d.y >= -1e-4) return col;
  float tt = (BL_GROUND - eye.y) / d.y;
  vec2 p = eye.xz + d.xz * tt;
  float shore = BL_LAKE + 4.0 * snoise(vec3(p.x * 0.05, 0.0, 6.0));
  if (-p.y > shore) {
    // Glitter on the water toward the sun.
    float toward = pow(max(dot(normalize(vec3(d.x, 0.0, d.z)), normalize(vec3(BL_SUN.x, 0.0, BL_SUN.z))), 0.0), 12.0);
    float g = pow(max(snoise(vec3(p * vec2(0.6, 2.4), t * 1.4)), 0.0), 8.0);
    return col + vec3(1.0, 0.85, 0.6) * g * toward * 2.5;
  }
  // Swaying shadows of branches drifting over the grass (strongest near you).
  vec2 q = p * 0.35 + vec2(sin(t * 0.5) * 0.3, cos(t * 0.37) * 0.2);
  float sh = smoothstep(-0.1, 0.5, snoise(vec3(q, t * 0.08)));
  return col * mix(1.0, 0.72 + 0.4 * sh, smoothstep(25.0, 4.0, tt));
}
