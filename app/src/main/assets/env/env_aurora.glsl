// Northern Lights: night on a frozen lake. Green and violet aurora curtains fill the sky, a ring of dark
// pine-topped hills, and polished ice that mirrors the sky. All DeskVR's own procedural code.

const float AU_GROUND = -1.4;   // eyes 1.4 m above the ice

vec3 auStars(vec3 d) {
  vec3 col = vec3(0.0);
  for (int i = 0; i < 2; i++) {
    float s = i == 0 ? 120.0 : 300.0;
    vec3 p = d * s;
    vec3 cell = floor(p);
    vec3 h = hash33(cell + float(i) * 7.3);
    float dist = length(p - (cell + 0.2 + 0.6 * h));
    float bright = pow(hash13(cell + 3.1 + float(i)), 18.0) * (i == 0 ? 2.4 : 1.3);
    col += mix(vec3(0.75, 0.82, 1.0), vec3(1.0, 0.9, 0.75), h.y) * bright * exp(-dist * dist / 0.02);
  }
  return col;
}

// The aurora seen along d (d.y > 0): sample a stack of curtain layers between 1 and 2.6 "units" up.
vec3 aurora(vec3 d) {
  if (d.y <= 0.0) return vec3(0.0);
  vec3 acc = vec3(0.0);
  float jit = hash13(d * 1731.0);   // breaks up the banding between layers
  for (int i = 0; i < 44; i++) {
    float fi = float(i) * (27.0 / 43.0);
    float h = 1.0 + (fi + jit * 0.63) * 0.06;
    vec2 p = d.xz * (h / max(d.y, 0.03));
    float far = length(p);
    // Curtains: bright where a slowly wandering line crosses, folded twice for the "drapes".
    vec2 q = p * 0.22;
    float w = snoise(vec3(q * 0.6, 1.7)) * 2.2 + snoise(vec3(q * 1.7, 4.1)) * 0.6;
    float line = abs(sin(q.x * 1.3 + q.y * 0.7 + w));
    float line2 = abs(sin(q.x * 0.6 - q.y * 1.4 + w * 1.4 + 2.0));
    float c = exp(-line * line * 70.0) + 0.7 * exp(-line2 * line2 * 90.0);
    // Vertical rays inside the curtain.
    float rays = 0.4 + 0.6 * smoothstep(-0.4, 0.8, snoise(vec3(q.x * 14.0 + q.y * 6.0, q.y * 3.0, fi * 0.04)));
    c *= rays;
    // Bottom edge is sharp and green, the top fades to violet and red.
    float k = fi / 27.0;
    vec3 tint = mix(vec3(0.15, 1.0, 0.45), vec3(0.55, 0.2, 0.95), smoothstep(0.25, 0.85, k));
    tint = mix(tint, vec3(0.9, 0.2, 0.4), smoothstep(0.8, 1.0, k) * 0.6);
    float fade = (1.0 - k) * smoothstep(0.0, 0.06, k + 0.02) + 0.15;
    acc += tint * c * fade * exp(-far * 0.035) * (28.0 / 44.0);
  }
  return acc * 0.22 * smoothstep(0.015, 0.14, d.y);
}

vec3 auSky(vec3 d) {
  float e = max(d.y, 0.0);
  vec3 col = mix(vec3(0.035, 0.06, 0.10), vec3(0.005, 0.01, 0.03), pow(e, 0.5));
  col += auStars(d) * smoothstep(0.0, 0.15, d.y);
  col += aurora(d);
  // Faint green glow in the air near the horizon, from the lights.
  col += vec3(0.03, 0.12, 0.07) * exp(-e * 9.0);
  return col;
}

// Hills all round on the far shore (angle above the horizon, radians), with pines on the near ones.
float auHills(vec3 d) {
  float hd = heading(d);
  vec3 c = vec3(cos(hd), sin(hd), 0.0);
  float far = 0.035 + 0.05 * (0.5 + 0.5 * snoise(c * 1.6 + 2.0)) + 0.02 * snoise(c * 6.0);
  float pines = 0.012 * pow(max(snoise(c * 3.0 + 9.0), 0.0), 0.5)
              * (0.6 + 0.4 * abs(fract(hd * 140.0 / PI) * 2.0 - 1.0) * 2.0 - 0.4);
  return max(far + pines, 0.0);
}

vec3 environment(vec3 d) {
  float el = elevation(d);
  float hill = auHills(d);
  if (el > hill) return auSky(d);
  if (el > 0.0) {
    // Dark hills, a hint of snow catching the aurora on top.
    float top = smoothstep(hill - 0.01, hill, el);
    return vec3(0.01, 0.014, 0.02) + vec3(0.02, 0.07, 0.05) * top;
  }
  // Ice: mirror of the sky, roughened by frost patches and cracks; snow drifts on it.
  float t = AU_GROUND / d.y;
  vec2 p = d.xz * t;
  float frost = smoothstep(-0.2, 0.6, fbm(vec3(p * 0.25, 0.5), 4));
  float crack = 1.0 - smoothstep(0.0, 0.015, abs(snoise(vec3(p * 0.4, 3.0))));
  crack *= smoothstep(30.0, 4.0, t);
  vec3 r = vec3(d.x, -d.y, d.z);
  // Blur the reflection a little where it's frosty by nudging the direction.
  r = normalize(r + vec3(snoise(vec3(p, 1.0)), 0.0, snoise(vec3(p, 7.0))) * 0.015 * frost);
  float rh = auHills(r);
  vec3 refl = elevation(r) > rh ? auSky(r) : vec3(0.01, 0.014, 0.02);
  float fres = 0.35 + 0.6 * pow(1.0 - abs(d.y), 4.0);
  vec3 ice = vec3(0.02, 0.035, 0.05) * (0.6 + 0.4 * frost);
  vec3 col = mix(ice, refl, fres * (1.0 - 0.6 * frost));
  // Snow drifts catch the aurora light.
  float snow = smoothstep(0.35, 0.7, fbm(vec3(p * 0.12, 9.0), 4));
  col = mix(col, vec3(0.12, 0.22, 0.2), snow * 0.8);
  col += vec3(0.25, 0.4, 0.45) * crack * 0.05;
  return col;
}
