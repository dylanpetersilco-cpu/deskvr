// Neon Grid: an endless glowing grid floor running to a huge striped sunset sun, neon wireframe
// mountains all round, a purple sky full of stars. All DeskVR's own procedural code.

const float NE_GROUND = -1.5;
const vec3 NE_SUN = vec3(0.0, 0.1219, -0.9925);  // 7 degrees up, straight ahead
const float NE_SUN_R = 0.30;                      // angular radius (radians), ~17 degrees

vec3 neSky(vec3 d) {
  float e = d.y;
  vec3 top = vec3(0.02, 0.0, 0.07);
  vec3 mid = vec3(0.22, 0.02, 0.32);
  vec3 low = vec3(0.95, 0.22, 0.55);
  vec3 col = mix(low, mid, smoothstep(0.0, 0.18, e));
  col = mix(col, top, smoothstep(0.15, 0.7, e));
  // Stars, only up high.
  vec3 p = d * 160.0;
  vec3 cell = floor(p);
  vec3 h = hash33(cell);
  float dist = length(p - (cell + 0.2 + 0.6 * h));
  col += vec3(0.9, 0.85, 1.0) * pow(hash13(cell + 2.0), 16.0) * 2.0 * exp(-dist * dist / 0.03) * smoothstep(0.12, 0.4, e);
  // The sun: yellow to hot pink, with stripes cut out of its lower half.
  float a = acos(clamp(dot(d, NE_SUN), -1.0, 1.0));
  vec3 up = vec3(0.0, 1.0, 0.0);
  float sy = (dot(d - NE_SUN * dot(d, NE_SUN), up)) / NE_SUN_R;   // -1 bottom .. 1 top of the disc
  vec3 sunCol = mix(vec3(1.0, 0.15, 0.55), vec3(1.0, 0.92, 0.3), smoothstep(-0.9, 0.7, sy));
  float stripes = 1.0;
  if (sy < 0.35) {
    float k = (0.35 - sy) / 1.35;               // 0 at the first stripe, 1 at the bottom
    float period = 0.13;
    float f = fract((sy - 0.35) / period);
    stripes = smoothstep(k * 0.75 - 0.04, k * 0.75 + 0.04, f) * smoothstep(1.0, 0.96, f);   // gaps widen toward the bottom
  }
  float disc = smoothstep(NE_SUN_R, NE_SUN_R - 0.004, a);
  col = mix(col, sunCol, disc * stripes);
  col += vec3(1.0, 0.3, 0.6) * exp(-max(a - NE_SUN_R, 0.0) * 9.0) * 0.45;
  return col;
}

// Mountain ridge height (radians above the horizon) for a heading; low in front of the sun.
float neRidge(float hd) {
  vec3 c = vec3(cos(hd), sin(hd), 0.0) * 2.2;
  float r = abs(snoise(c)) * 0.6 + abs(snoise(c * 2.3 + 4.0)) * 0.3 + abs(snoise(c * 5.0 + 1.0)) * 0.1;
  float h = 0.03 + 0.16 * pow(r, 1.3);
  return h * mix(0.35, 1.0, smoothstep(0.25, 0.7, abs(hd)));
}

vec3 environment(vec3 d) {
  float el = elevation(d);
  float hd = heading(d);
  if (d.y > 0.0) {
    float rh = neRidge(hd);
    if (el < rh) {
      // Mountains: black, with a glowing cyan wireframe and a magenta rim.
      float u = hd * 60.0 / PI;
      float v = el / max(rh, 1e-3);
      vec2 g = vec2(u, v * 8.0 + u * 0.5);
      vec2 gw = fwidth(g);
      vec2 gl = abs(fract(g) - 0.5) / max(gw, 1e-4);
      float line = 1.0 - min(min(gl.x, gl.y), 1.0);
      vec3 col = vec3(0.02, 0.0, 0.05) + vec3(0.1, 0.9, 1.0) * line * 0.55 * (0.4 + 0.6 * v);
      col += vec3(1.0, 0.2, 0.8) * smoothstep(rh - 0.006, rh, el) * 1.2;
      return col;
    }
    vec3 col = neSky(d);
    col += vec3(1.0, 0.25, 0.7) * exp(-(el - rh) * 60.0) * 0.5;   // glow along the ridge line
    return col;
  }
  // The grid floor.
  float t = NE_GROUND / d.y;
  vec2 p = d.xz * t;
  vec2 cell = p / 2.0;                      // 2 m squares
  vec2 w = fwidth(cell);
  vec2 g = abs(fract(cell) - 0.5);
  vec2 dl = (0.5 - g) / max(w, 1e-4);       // distance to the nearest line, in pixels
  float line = max(exp(-dl.x * dl.x * 0.3), exp(-dl.y * dl.y * 0.3));
  float glow = max(exp(-(0.5 - g.x) * 14.0), exp(-(0.5 - g.y) * 14.0));
  // Far away the lines merge: blend to their average colour instead of shimmering.
  float merge = smoothstep(0.25, 0.9, max(w.x, w.y) * 4.0);
  float lit = mix(line + glow * 0.35, 0.22, merge);
#ifdef DESKVR_BAKED
  lit = 0.0;   // in the app the grid lines are drawn live, scrolling toward you (env_neon_live.glsl)
#endif
  vec3 lineCol = mix(vec3(1.0, 0.15, 0.75), vec3(0.2, 0.85, 1.0), smoothstep(-0.4, 0.4, sin(atan(p.x, -p.y) * 0.0 + t * 0.02)));
  vec3 col = vec3(0.03, 0.0, 0.06) + lineCol * lit;
  // The sun's reflection streak in the floor straight ahead.
  vec3 r = vec3(d.x, -d.y, d.z);
  float a = acos(clamp(dot(r, NE_SUN), -1.0, 1.0));
  col += vec3(1.0, 0.35, 0.55) * exp(-abs(r.x) * 18.0) * smoothstep(0.9, 0.0, a) * 0.35 * step(0.0, -d.z);
  // Pink haze where the floor meets the sky.
  col = mix(col, vec3(0.95, 0.22, 0.55), exp(-abs(d.y) * 18.0) * 0.85);
  return col;
}
