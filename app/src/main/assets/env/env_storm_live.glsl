// Thunderstorm, live: lightning. Every few seconds a bolt forks down from the cloud somewhere around you,
// flickers two or three times and lights the clouds from inside, the grass and the puddles. A quieter flash
// glows inside the cloud between strikes.
float stFlash(float ph, float k) {
  // Main strike, then one or two re-strikes down the same channel (what makes lightning flicker).
  float f = exp(-ph * 40.0);
  f += step(0.06, ph) * exp(-(ph - 0.06) * 55.0) * 0.8;
  f += step(0.15, ph) * exp(-(ph - 0.15) * 30.0) * step(0.4, k) * 0.9;
  return f;
}
vec3 live(vec3 col, vec3 d, vec3 eye, float t) {
  const float PERIOD = 4.7;
  float slot = floor(t / PERIOD);
  float ph = t - slot * PERIOD;
  vec3 k = hash33(vec3(slot, 7.0, 3.0));
  float hd = (k.x - 0.5) * 2.0 * PI;                // where it strikes (any direction)
  float far = 0.4 + 0.6 * k.y;                      // how far: near ones are bigger and brighter
  float f = stFlash(ph, k.z) * far;
  // Between strikes, a dim flash inside the cloud somewhere else.
  float ph2 = mod(t + 2.1, PERIOD);
  vec3 k2 = hash33(vec3(slot, 2.0, 9.0));
  float f2 = exp(-ph2 * 12.0) * 0.35 * step(0.35, k2.x);
  float h = heading(d);
  float e = elevation(d);
  float dh = h - hd; dh -= 2.0 * PI * floor(dh / (2.0 * PI) + 0.5);
  float dh2 = h - (k2.y - 0.5) * 2.0 * PI; dh2 -= 2.0 * PI * floor(dh2 / (2.0 * PI) + 0.5);
  if (d.y > 0.0) {
    // The cloud lights up around the strike (most where it is thickest).
    float glow = exp(-dh * dh * 1.2) * (0.35 + 0.65 * smoothstep(0.5, 0.05, e));
    float glow2 = exp(-dh2 * dh2 * 4.0) * smoothstep(0.6, 0.15, e);
    col += vec3(0.9, 0.95, 1.3) * (glow * f + glow2 * f2) * (0.6 + 2.0 * col.b);
    col += vec3(0.04, 0.045, 0.06) * f;   // everything brightens a little
    // The bolt itself: a jagged line from the cloud base down to the ground, with a branch.
    float base = 0.42 * (1.25 - far * 0.5);
    if (e < base) {
      float s = e / base;                               // 0 at the ground, 1 at the cloud
      float jag = (snoise(vec3(s * 3.0, slot, 1.0)) * 0.07 + snoise(vec3(s * 11.0, slot, 2.0)) * 0.014 + snoise(vec3(s * 40.0, slot, 3.0)) * 0.003) * (1.0 - far * 0.5);
      float w = 0.0018 + 0.0025 * far;
      float x = dh - jag;
      float core = exp(-x * x / (w * w)) + 0.25 * exp(-x * x / (w * w * 30.0));
      // A branch splitting off partway up.
      float bs = clamp((s - 0.45) / 0.5, 0.0, 1.0);
      float bx = dh - jag - (1.0 - s) * 0.12 * (k.z - 0.5) * step(0.45, s);
      float branch = exp(-bx * bx / (w * w * 0.5)) * bs * 0.6;
      col += vec3(0.85, 0.88, 1.0) * (core + branch) * min(f * 3.0, 1.6) * smoothstep(0.0, 0.02, e + 0.004);
    }
  } else {
    // Grass and puddles flash.
    col += (vec3(0.1, 0.12, 0.16) * f + vec3(0.04, 0.05, 0.07) * f2) * (0.3 + exp(-dh * dh * 0.8));
  }
  return col;
}
