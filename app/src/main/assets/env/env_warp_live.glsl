// Warp Speed, live: stars stream out of the bright point ahead and rush past you as long streaks, faster
// and longer the closer they get to your side, and the tunnel's colours ripple backwards.
#ifndef ENV_WARP_SHARED
#define ENV_WARP_SHARED
const float WA_DECK = -1.5;     // eyes 1.5 m above the deck
#endif

vec3 waStreaks(vec3 d, float t, float lanes, float seed, float speed) {
  float th = acos(clamp(-d.z, -1.0, 1.0));
  if (th < 0.02) return vec3(0.0);
  float ph = atan(d.y, d.x);
  float a = (ph / (2.0 * PI) + 0.5) * lanes;
  float lane = floor(a);
  float fa = fract(a) - 0.5;
  vec3 h = hash33(vec3(lane, seed, 1.0));
  // u: how far along the tunnel (log of the distance from the centre); stars move toward bigger u.
  float u = log(tan(clamp(th, 0.02, 3.1) * 0.5));
  float pos = fract(h.x + t * speed * (0.6 + 0.8 * h.y));
  float head = -4.0 + 6.0 * pos;                    // the star's front (it ends behind you, at u = 2)
  float len = 0.25 + 0.9 * pos;                     // streaks stretch as they come near
  float x = (head - u);
  float s = step(0.0, x) * exp(-x / len * 2.2) * step(0.35, h.z);
  float w = exp(-fa * fa * 160.0);                  // thin across the lane
  vec3 c = mix(vec3(0.6, 0.8, 1.0), vec3(1.0, 0.9, 1.0), h.y);
  return c * s * w * smoothstep(0.04, 0.3, th) * (0.4 + 1.6 * pos);
}
vec3 live(vec3 col, vec3 d, vec3 eye, float t) {
  // Not on the deck (it is drawn at its real depth): only the deck's reflection shimmers.
  vec3 s = waStreaks(d, t, 180.0, 1.0, 0.45) + 0.6 * waStreaks(d, t, 420.0, 2.0, 0.3);
  if (d.y < 0.0) {
    float tt = (WA_DECK - eye.y) / d.y;
    vec2 p = eye.xz + d.xz * tt;
    float halfW = 2.6 - max(-p.y - 1.0, 0.0) * 0.55;
    if (abs(p.x) < halfW && p.y > -6.0 && p.y < 3.0) {
      vec3 r = vec3(d.x, -d.y, d.z);
      return col + 0.25 * waStreaks(r, t, 180.0, 1.0, 0.45);
    }
  }
  // The tunnel's light pulses backwards past you.
  float th = acos(clamp(-d.z, -1.0, 1.0));
  float u = log(tan(clamp(th, 0.02, 3.1) * 0.5));
  float ripple = 0.88 + 0.12 * sin(u * 3.0 - t * 5.0);
  return col * ripple + s;
}
