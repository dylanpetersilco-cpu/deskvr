// Jarvis, live: the holographic core ahead (a turning wireframe globe with two orbit rings) that pulses with
// Jarvis's voice, glowing rings on the deck that turn and a scan ring that sweeps out every few seconds.
// uJarvis: x = how loud it is (0..1, the microphone while listening, or 1 while Jarvis talks), y = Jarvis is
// talking (0/1), z = Jarvis is listening (0/1).
#ifndef ENV_JARVIS_SHARED
#define ENV_JARVIS_SHARED
const float JV_DECK = -1.5;
const vec3 JV_CORE = vec3(0.0, 0.25, -6.0);
const float JV_CORE_R = 1.1;
const vec3 JV_CYAN = vec3(0.25, 0.8, 1.0);
const vec3 JV_GOLD = vec3(1.0, 0.72, 0.3);
#endif
uniform vec3 uJarvis;

mat3 jvRotY(float a) { float c = cos(a), s = sin(a); return mat3(c, 0.0, -s, 0.0, 1.0, 0.0, s, 0.0, c); }
mat3 jvRotX(float a) { float c = cos(a), s = sin(a); return mat3(1.0, 0.0, 0.0, 0.0, c, s, 0.0, -s, c); }

// A thin glowing line at value v (0 = on the line), anti-aliased by its screen-space width.
float jvLine(float v, float width) { float w = fwidth(v) + 1e-5; return 1.0 - smoothstep(width * w, (width + 1.5) * w, abs(v)); }

// The core: a globe of latitude/longitude lines, its own glow, and an equator band that ripples with the voice.
vec3 jvCore(vec3 o, vec3 d, float t, float voice) {
  vec3 col = vec3(0.0);
  vec3 oc = o - JV_CORE;
  float b = dot(oc, d);
  float c = dot(oc, oc) - JV_CORE_R * JV_CORE_R;
  float h = b * b - c;
  // Glow around it (closest approach of the ray to the centre), brighter with the voice.
  float closest = length(oc - d * b);
  float halo = exp(-max(closest - JV_CORE_R * 0.4, 0.0) * 1.6);
  col += mix(JV_CYAN, JV_GOLD, uJarvis.y * 0.6) * halo * (0.12 + 0.35 * voice);
  if (h > 0.0) {
    float sh = sqrt(h);
    mat3 spin = jvRotY(t * 0.25) * jvRotX(0.35);
    for (int k = 0; k < 2; k++) {
      float tt = k == 0 ? -b - sh : -b + sh;       // front and back of the globe
      vec3 n = spin * ((o + d * tt - JV_CORE) / JV_CORE_R);
      float lat = asin(clamp(n.y, -1.0, 1.0));
      float lon = atan(n.z, n.x);
      // Longitude lines fade out before they crowd together at the poles.
      float lonLines = jvLine(fract(lon * 6.0 / PI) - 0.5, 0.5) * (1.0 - smoothstep(0.6, 0.9, abs(n.y)));
      float grid = max(jvLine(fract(lat * 5.0 / PI + 0.5) - 0.5, 0.5) * (1.0 - smoothstep(0.93, 0.99, abs(n.y))), lonLines);
      float rim = pow(1.0 - abs(dot(normalize(o + d * tt - JV_CORE), d)), 2.0);
      float shade = k == 0 ? 1.0 : 0.35;
      col += JV_CYAN * grid * (0.35 + 0.4 * rim) * shade;
      // The voice band: the equator thickens and ripples when Jarvis hears or speaks.
      float wave = sin(lon * 12.0 + t * 9.0) * 0.06 * voice + sin(lon * 5.0 - t * 4.0) * 0.03 * voice;
      float band = exp(-pow((n.y - wave) / (0.02 + 0.06 * voice), 2.0));
      col += mix(JV_CYAN, JV_GOLD, uJarvis.y) * band * (0.25 + 1.2 * voice) * shade;
      col += JV_CYAN * rim * 0.12 * shade;
    }
    // A bright heart that beats with the voice.
    col += mix(JV_CYAN, vec3(1.0), 0.4) * exp(-closest * closest * 9.0) * (0.25 + 0.9 * voice);
  }
  // Two orbit rings, tilted, turning opposite ways.
  for (int i = 0; i < 2; i++) {
    float tilt = i == 0 ? 0.45 : -0.75;
    float spd = i == 0 ? 0.6 : -0.4;
    float rr = JV_CORE_R * (i == 0 ? 1.45 : 1.75);
    mat3 m = jvRotX(tilt) * jvRotY(t * spd);
    vec3 nrm = transpose(m) * vec3(0.0, 1.0, 0.0);
    float den = dot(d, nrm);
    if (abs(den) > 1e-4) {
      float tp = dot(JV_CORE - o, nrm) / den;
      if (tp > 0.0) {
        vec3 q = m * (o + d * tp - JV_CORE);
        float rad = length(q.xz);
        float ang = atan(q.z, q.x);
        float dash = step(0.35, fract(ang * 6.0 / PI));
        float ring = exp(-pow((rad - rr) / 0.025, 2.0));
        float tick = exp(-pow((rad - rr - 0.08) / 0.01, 2.0)) * step(0.9, fract(ang * 36.0 / PI));
        col += (i == 0 ? JV_CYAN : JV_GOLD * 0.8) * (ring * (0.25 + 0.35 * dash) + tick * 0.4) * (0.7 + 0.6 * voice);
      }
    }
  }
  return col;
}

vec3 live(vec3 col, vec3 d, vec3 eye, float t) {
  float voice = clamp(uJarvis.x, 0.0, 1.0);
  // The deck rings, at their real depth.
  if (d.y < -1e-4) {
    float tt = (JV_DECK - eye.y) / d.y;
    if (tt > 0.0) {
      vec2 p = eye.xz + d.xz * tt;
      float r = length(p);
      float ang = atan(p.y, p.x);
      vec3 rings = vec3(0.0);
      for (int i = 1; i <= 4; i++) {
        float rr = float(i) * 1.2;
        float dir = mod(float(i), 2.0) * 2.0 - 1.0;
        float seg = step(0.25, fract((ang + dir * t * 0.12 / float(i)) * float(4 + i * 2) / PI));
        rings += JV_CYAN * jvLine(r - rr, 0.8) * (0.15 + 0.25 * seg) * exp(-rr * 0.08);
      }
      // Tick marks round the second ring, like a dial.
      rings += JV_CYAN * jvLine(fract(ang * 36.0 / PI + 0.5) - 0.5, 0.8) * step(2.4, r) * step(r, 2.75) * 0.25;
      // A scan ring sweeps out from you every 4 s, quicker and brighter while Jarvis is busy.
      float sweep = mod(t * (0.25 + 0.25 * uJarvis.z), 1.0) * 14.0;
      rings += mix(JV_CYAN, JV_GOLD, uJarvis.y) * exp(-pow((r - sweep) / 0.12, 2.0)) * (0.35 + 0.5 * voice) * (1.0 - sweep / 14.0);
      col += rings * (1.0 - smoothstep(8.0, 20.0, r));
    }
  }
  col += jvCore(eye, d, t, voice);
  return col;
}
