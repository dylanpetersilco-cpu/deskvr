// Deep Ocean: hovering in open water. Sun rays slant down from the rippling surface overhead, a window
// of bright sky in the middle of it, sand and rocks far below lit by moving-light patterns, drifting
// specks, and glowing jellyfish. All DeskVR's own procedural code.

const float OC_SURF = 6.0;      // surface 6 m above you
const float OC_FLOOR = -9.0;    // sand 9 m below
const vec3 OC_SUN = vec3(0.25, 0.94, -0.23);   // light coming down from above, slightly ahead/right

// Underwater light patterns on a horizontal surface (two layers of sharpened noise).
float caustic(vec2 p) {
  float a = 1.0 - abs(snoise(vec3(p * 0.45, 1.0)));
  float b = 1.0 - abs(snoise(vec3(p * 0.45 * 1.7 + 3.0, 4.0)));
  return pow(a, 8.0) + 0.6 * pow(b, 8.0);
}

vec3 water(vec3 d) {
  // Deep blue below, lighter teal above.
  float y = d.y;
  vec3 col = mix(vec3(0.0, 0.03, 0.08), vec3(0.02, 0.22, 0.35), smoothstep(-0.6, 0.6, y));
  col += vec3(0.05, 0.25, 0.3) * pow(max(dot(d, OC_SUN), 0.0), 6.0) * 0.6;
  return col;
}

// Light shafts: brightness along the view ray, from the surface rippling above.
float shafts(vec3 d) {
  float acc = 0.0;
  for (int i = 0; i < 24; i++) {
    float s = 1.0 + float(i) * 1.5;           // distance along the ray, metres
    vec3 p = d * s;
    if (p.y > OC_SURF) break;
    // Trace up to the surface along the sun direction, look up the ripple pattern there.
    vec2 sp = p.xz + OC_SUN.xz * ((OC_SURF - p.y) / OC_SUN.y);
    float c = smoothstep(0.35, 0.9, 0.5 + 0.5 * snoise(vec3(sp * 0.35, 2.0)));
    acc += c * exp(-s * 0.07) * smoothstep(OC_FLOOR, OC_FLOOR + 6.0, p.y);
  }
  return acc / 24.0;
}

vec3 jelly(vec3 d) {
  // A few jellyfish at fixed spots: glowing domes with trailing tentacles.
  vec3 col = vec3(0.0);
  for (int i = 0; i < 7; i++) {
    vec3 h = hash33(vec3(float(i) * 3.1, 7.7, 1.3));
    float ang = h.x * 2.0 * PI;
    float dist = 5.0 + h.y * 9.0;
    vec3 c = vec3(sin(ang) * dist, -2.0 + h.z * 6.0, -cos(ang) * dist);
    float r = 0.35 + 0.3 * h.y;
    vec3 tint = mix(vec3(0.3, 0.6, 1.0), vec3(1.0, 0.3, 0.8), fract(h.x * 7.0));
    // Closest approach of the ray to the dome centre.
    float t = dot(c, d);
    if (t <= 0.0) continue;
    vec3 off = d * t - c;
    // Dome: upper half of a squashed sphere.
    vec3 q = off / vec3(r, r * 0.7, r);
    float dd = length(q);
    float dome = smoothstep(1.0, 0.6, dd) * smoothstep(-0.4, 0.1, q.y);
    float rim = smoothstep(1.0, 0.85, dd) * smoothstep(0.7, 1.0, dd) * step(-0.1, q.y);
    // Tentacles hang below: thin wavy lines.
    float tent = 0.0;
    if (off.y < 0.0 && off.y > -r * 5.0) {
      float k = -off.y / (r * 5.0);
      float x = off.x / r, z = off.z / r;
      float w = sin(off.y * 6.0 / r + h.x * 10.0) * 0.12;
      float lines = abs(fract((x + w) * 2.5) - 0.5);
      tent = smoothstep(0.08, 0.0, lines) * smoothstep(0.9, 0.0, abs(x)) * smoothstep(0.6, 0.0, abs(z)) * (1.0 - k);
    }
    float fog = exp(-t * 0.08);
    col += tint * (dome * 0.55 + rim * 1.1 + tent * 0.7) * fog;
    col += tint * exp(-dd * dd * 0.5) * 0.25 * fog;   // soft halo
  }
  return col;
}

vec3 environment(vec3 d) {
  vec3 col = water(d);
  if (d.y > 0.0) {
    // The surface seen from below: a bright window straight up (Snell's window, ~49 degrees across),
    // mirror-dark beyond it, all rippling.
    float t = OC_SURF / d.y;
    vec2 p = d.xz * t;
    float rip = snoise(vec3(p * 0.6, 0.0)) * 0.5 + snoise(vec3(p * 1.7, 3.0)) * 0.25;
    float cosA = d.y + rip * 0.04;
    float window = smoothstep(0.58, 0.78, cosA);
    vec3 sky = mix(vec3(0.5, 0.85, 0.95), vec3(1.0, 1.0, 0.95), pow(max(dot(d, OC_SUN), 0.0), 40.0));
    vec3 surf = mix(vec3(0.02, 0.16, 0.24) * (0.8 + 0.6 * rip), sky, window);
    surf += vec3(0.6, 0.9, 0.9) * pow(max(rip, 0.0), 3.0) * 0.5 * window;
    float fog = exp(-t * 0.05);
    col = mix(col, surf, fog);
  } else {
    float t = OC_FLOOR / d.y;
    vec2 p = d.xz * t;
    float dunes = 0.5 + 0.5 * sin(p.x * 0.9 + snoise(vec3(p * 0.15, 1.0)) * 3.0);
    vec3 sand = vec3(0.55, 0.62, 0.55) * (0.75 + 0.25 * dunes);
    // Rocks with weed scattered around.
    float rock = smoothstep(0.45, 0.6, fbm(vec3(p * 0.12, 5.0), 4));
    sand = mix(sand, vec3(0.12, 0.18, 0.2), rock);
    float weed = smoothstep(0.55, 0.75, snoise(vec3(p * 0.8, 9.0))) * rock;
    sand = mix(sand, vec3(0.05, 0.3, 0.15), weed);
#ifndef DESKVR_BAKED
    sand += vec3(0.6, 0.9, 0.9) * caustic(p) * 0.45 * (1.0 - rock * 0.5);   // in the app: live, moving (env_ocean_live.glsl)
#endif
    float fog = exp(-t * 0.075);
    col = mix(col, sand * vec3(0.5, 0.85, 0.9), fog);
  }
  // Shafts of light hanging in the water.
  col += vec3(0.3, 0.65, 0.7) * shafts(d) * 1.3;
  col += jelly(d);
  // Specks drifting in the water.
  vec3 sp = d * 220.0;
  vec3 cell = floor(sp);
  float dist = length(sp - (cell + 0.2 + 0.6 * hash33(cell)));
  col += vec3(0.6, 0.8, 0.8) * pow(hash13(cell + 9.0), 60.0) * exp(-dist * dist / 0.06) * 0.6;
  return col;
}
