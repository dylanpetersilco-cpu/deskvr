// Warp Speed: you stand on the open glass deck at the bow of a starship as it tears through hyperspace.
// Ahead, a blinding white-blue point where the stars come from; around you a tunnel of violet and blue light;
// behind, the dark red glow of where you've been. In the app the stars stream past as long streaks
// (env_warp_live.glsl) and specks of light rush by in 3D (EnvParticles). DeskVR's own procedural code.

#ifndef ENV_WARP_SHARED
#define ENV_WARP_SHARED
const float WA_DECK = -1.5;     // eyes 1.5 m above the deck
#endif


// Angle from straight ahead (radians, 0..PI) and the angle around that axis.
float waTheta(vec3 d) { return acos(clamp(-d.z, -1.0, 1.0)); }
float waPhi(vec3 d) { return atan(d.y, d.x); }

vec3 waTunnel(vec3 d) {
  float th = waTheta(d);
  float ph = waPhi(d);
  vec2 cs = vec2(cos(ph), sin(ph));
  // Long bands of colour running along the tunnel (noise on the angle around, stretched along).
  float along = log(tan(clamp(th, 0.01, 3.13) * 0.5));
  float band = fbm(vec3(cs * 2.2, along * 0.35), 5);
  float band2 = fbm(vec3(cs * 5.0 + 3.0, along * 0.6), 3);
  vec3 violet = vec3(0.32, 0.12, 0.55);
  vec3 blue = vec3(0.08, 0.28, 0.75);
  vec3 col = mix(violet, blue, smoothstep(-0.3, 0.4, band)) * (0.25 + 0.55 * smoothstep(-0.2, 0.7, band2));
  // Ahead: the bright core you're flying into.
  col += vec3(0.75, 0.85, 1.0) * (exp(-th * 9.0) * 1.6 + exp(-th * 2.6) * 0.35);
  col += vec3(1.0) * exp(-th * th * 900.0) * 2.0;
  // Behind: dark, with a deep red glow (light stretched out behind you).
  float back = smoothstep(1.6, 3.1, th);
  col = mix(col, vec3(0.3, 0.03, 0.05) * (0.35 + 0.65 * exp(-(PI - th) * 2.5)) * (0.6 + 0.6 * band2), back);
  // Darker in the walls between bright and back, so the tunnel has a shape.
  col *= 0.55 + 0.45 * (exp(-th * 1.1) + back);
  return col;
}

vec3 environment(vec3 d) {
  vec3 sky = waTunnel(d);
  if (d.y >= 0.0) return sky;
  float t = WA_DECK / d.y;
  vec2 p = d.xz * t;
  // The deck: a pointed glass bow ahead of you, a few metres across, with glowing trim.
  float halfW = 2.6 - max(-p.y - 1.0, 0.0) * 0.55;          // narrows to a point ahead
  bool onDeck = abs(p.x) < halfW && p.y > -6.0 && p.y < 3.0;
  if (!onDeck) return sky;
  vec3 r = vec3(d.x, -d.y, d.z);
  vec3 refl = waTunnel(r);
  float fres = 0.08 + 0.5 * pow(1.0 - abs(d.y), 5.0);
  vec3 col = vec3(0.012, 0.014, 0.022) + refl * fres;
  // Panel seams and the edge trim.
  vec2 g = abs(fract(p * vec2(1.0, 0.5)) - 0.5);
  float seam = 1.0 - smoothstep(0.0, 0.02 * max(t, 1.0), min(g.x, g.y));
  col += vec3(0.05, 0.12, 0.2) * seam * 0.6;
  float edge = halfW - abs(p.x);
  col += vec3(0.25, 0.75, 1.0) * (exp(-edge * 18.0) * 1.2 + exp(-edge * 4.0) * 0.15);
  return col;
}
