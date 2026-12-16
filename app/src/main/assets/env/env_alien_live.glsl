// Alien World, live: pulses of light run outward along the glowing veins in the ground.
vec3 live(vec3 col, vec3 d, vec3 eye, float t) {
  if (d.y >= -1e-4) return col;
  float tt = (-1.6 - eye.y) / d.y;
  if (tt <= 0.0 || tt > 45.0) return col;
  vec2 p = eye.xz + d.xz * tt;
  float n = snoise(vec3(p * 0.25, 2.0));                  // the same veins as the baked ground
  float vein = 1.0 - smoothstep(0.0, 0.03 * clamp(tt / 8.0, 0.2, 1.0), abs(n));
  float along = length(p) * 0.6 + snoise(vec3(p * 0.1, 7.0)) * 3.0;
  float pulse = pow(0.5 + 0.5 * sin(along - t * 2.2), 5.0);
  return col + vec3(0.4, 1.0, 0.95) * vein * pulse * 1.6 * smoothstep(40.0, 5.0, tt);
}
