// Neon Grid, drawn live every frame on top of the baked place: the grid lines, scrolling toward you
// (a 2 m square every 1.6 s, so the loop is seamless) and gently pulsing.
// live(): col = baked colour, d = view direction, eye = eye position (metres, start = origin), t = seconds.
vec3 live(vec3 col, vec3 d, vec3 eye, float t) {
  if (d.y >= -1e-4) return col;
  float tt = (-1.5 - eye.y) / d.y;
  if (tt <= 0.0) return col;
  vec2 p = eye.xz + d.xz * tt;
  p.y -= mod(t * 1.25, 2.0);                 // lines travel toward you (+z)
  vec2 cell = p / 2.0;
  vec2 w = fwidth(cell);
  vec2 g = abs(fract(cell) - 0.5);
  vec2 dl = (0.5 - g) / max(w, 1e-4);
  float line = max(exp(-dl.x * dl.x * 0.3), exp(-dl.y * dl.y * 0.3));
  float glow = max(exp(-(0.5 - g.x) * 14.0), exp(-(0.5 - g.y) * 14.0));
  float merge = smoothstep(0.25, 0.9, max(w.x, w.y) * 4.0);
  float lit = mix(line + glow * 0.35, 0.22, merge);
  float pulse = 0.85 + 0.15 * sin(t * 2.4);
  // A brighter wave rolls toward you along the floor every few seconds.
  float wave = exp(-pow(mod(-p.y * 0.15 + t * 0.5, 4.0) - 2.0, 2.0) * 6.0) * 0.6;
  vec3 lineCol = mix(vec3(0.2, 0.85, 1.0), vec3(1.0, 0.2, 0.8), 0.5 + 0.5 * sin(t * 0.4));
  float haze = 1.0 - exp(-abs(d.y) * 18.0) * 0.85;
  return col + lineCol * lit * (pulse + wave) * haze;
}
