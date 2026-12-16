// Northern Lights, live: the curtains ripple and brighten in slow waves (in the sky and in the ice).
vec3 live(vec3 col, vec3 d, vec3 eye, float t) {
  vec3 s = vec3(d.x, abs(d.y), d.z);
  float green = clamp((col.g - max(col.r, col.b) * 0.7) * 5.0, 0.0, 1.0);
  if (green <= 0.0) return col;
  vec2 q = s.xz / (s.y + 0.15);
  float w = snoise(vec3(q * 1.1 + vec2(t * 0.06, 0.0), t * 0.18)) + 0.5 * snoise(vec3(q * 3.0, t * 0.4));
  return col + col * green * w * 0.55;
}
