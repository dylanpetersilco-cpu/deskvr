// Deep Ocean, live: light patterns from the waves dance across the sand, and the light shafts sway.
float ocCaustic(vec2 p, float t) {
  float a = 1.0 - abs(snoise(vec3(p * 0.45, t * 0.35)));
  float b = 1.0 - abs(snoise(vec3(p * 0.77 + 3.0, t * 0.5 + 4.0)));
  return pow(a, 8.0) + 0.6 * pow(b, 8.0);
}
vec3 live(vec3 col, vec3 d, vec3 eye, float t) {
  if (d.y < -1e-4) {
    float tt = (-9.0 - eye.y) / d.y;
    if (tt > 0.0) {
      vec2 p = eye.xz + d.xz * tt;
      col += vec3(0.3, 0.6, 0.6) * ocCaustic(p, t) * 0.45 * exp(-tt * 0.075);
    }
  }
  // Shafts sway: a slow moving brightening of the water toward the light.
  float sway = 0.5 + 0.5 * sin(d.x * 9.0 + d.z * 5.0 + t * 0.7 + snoise(d * 3.0 + vec3(0.0, t * 0.1, 0.0)) * 2.0);
  col += vec3(0.02, 0.06, 0.07) * sway * smoothstep(-0.3, 0.5, d.y);
  return col;
}
