// Space: in a high orbit, the Earth filling the view below and ahead, stars and the Milky Way above.
// The Earth picture is NASA's "Blue Marble" (public domain, earth_day.jpg); stars, clouds and air are
// DeskVR's own procedural code.

const vec3 SUN = vec3(-0.6623, 0.3311, 0.6623);  // normalize(-0.8, 0.4, 0.8): behind you, to the left
// Earth: radius 1, centre 45 deg below straight ahead, seen 48 deg wide each side of centre (~2000 km up).
const float EARTH_R = 1.0;
const vec3 EARTH_C = vec3(0.0, -0.9513, -0.9513); // direction (0,-0.707,-0.707) * 1/sin(48 deg)

// Point on the sphere (unit vector from the Earth's centre, DeskVR's world) -> latitude/longitude.
// The point under you is ~38 N 95 W (the middle of the USA); north is ahead, toward the horizon.
vec2 latLon(vec3 n) {
  // Earth's own frame: axis tilted so the sub-viewer point sits at 38 N, then turned to 95 W.
  vec3 sub = normalize(-EARTH_C);                       // world: straight from the Earth's centre to you
  vec3 northT = normalize(vec3(0.0, 0.0, -1.0) - sub * dot(vec3(0.0, 0.0, -1.0), sub)); // world: toward the horizon ahead
  vec3 east = cross(northT, sub);
  float lat0 = radians(38.0);
  // World -> local tangent coordinates at the sub-viewer point
  float a = dot(n, sub), b = dot(n, northT), c = dot(n, east);
  // Rotate by latitude about the east axis: local pole direction = sub*sin(lat0) + northT*cos(lat0)
  float y = a * sin(lat0) + b * cos(lat0);            // component along Earth's axis
  float zc = a * cos(lat0) - b * sin(lat0);           // toward the meridian under you, in the equator plane
  float lat = asin(clamp(y, -1.0, 1.0));
  float lon = atan(c, zc) + radians(-95.0);
  return vec2(lat, lon);
}

vec3 stars(vec3 d) {
  vec3 col = vec3(0.0);
  // Milky Way: a faint band along a tilted great circle, with darker dust lanes.
  vec3 mw = normalize(vec3(0.35, 0.82, 0.45));
  float x = dot(d, mw);
  float band = exp(-x * x / 0.018);
  float neb = 0.55 + 0.45 * fbm(d * 4.0, 5);
  float dust = smoothstep(0.1, 0.5, fbm(d * 9.0 + 3.0, 4)) * exp(-x * x / 0.004);
  col += vec3(0.55, 0.55, 0.65) * band * neb * 0.16 * (1.0 - 0.8 * dust);
  // Three layers of stars of different density (each cell holds one star at a random spot).
  for (int i = 0; i < 3; i++) {
    float s = i == 0 ? 90.0 : (i == 1 ? 210.0 : 470.0);
    vec3 p = d * s;
    vec3 cell = floor(p);
    vec3 h = hash33(cell + float(i) * 13.1);
    vec3 sp = cell + 0.15 + 0.7 * h;
    float dist = length(p - sp);
    float bright = pow(hash13(cell + 5.7 + float(i)), i == 2 ? 14.0 : 22.0) * (i == 0 ? 3.0 : 1.6);
    bright *= 1.0 + 2.5 * band * float(i == 2);
    float size = i == 0 ? 0.11 : 0.16;
    float g = exp(-dist * dist / (size * size));
    vec3 tint = mix(vec3(0.75, 0.82, 1.0), vec3(1.0, 0.86, 0.68), h.x);
    col += tint * bright * g;
  }
  return col;
}

vec3 environment(vec3 d) {
  vec3 col = stars(d);
  // The Sun (only if you look back over your left shoulder).
  float sd = max(dot(d, SUN), 0.0);
  col += vec3(1.0, 0.95, 0.85) * (smoothstep(0.99985, 0.99992, sd) * 6.0 + pow(sd, 400.0) * 0.6);

  float b = dot(d, EARTH_C);
  float c2 = dot(EARTH_C, EARTH_C) - EARTH_R * EARTH_R;
  float disc = b * b - c2;
  // Thin blue air around the edge (also just outside it).
  float closest = sqrt(max(dot(EARTH_C, EARTH_C) - b * b, 0.0));
  float airH = closest - EARTH_R;
  if (b > 0.0 && airH > 0.0) {
    vec3 limbN = normalize(d * b - EARTH_C);
    float litLimb = smoothstep(-0.25, 0.35, dot(limbN, SUN));
    col += vec3(0.30, 0.55, 1.0) * exp(-airH / 0.012) * 0.9 * litLimb;
  }
  if (disc > 0.0 && b > 0.0) {
    float t = b - sqrt(disc);
    vec3 n = normalize(d * t - EARTH_C);
    vec2 ll = latLon(n);
    vec2 uv = vec2(fract(0.5 + ll.y / (2.0 * PI)), 0.5 - ll.x / PI);
    // Fine at the centre, squeezed toward the edge: pick the picture's detail level from that squeeze.
    float squeeze = 1.0 / max(dot(n, -d), 0.05);
    vec3 ground = textureLod(uEarthDay, uv, clamp(log2(squeeze), 0.0, 6.0)).rgb;
    float ndl = dot(n, SUN);
    float day = smoothstep(-0.12, 0.25, ndl);
    // Clouds: procedural, drifting bands over the picture (NASA's picture is cloud-free).
    vec3 cp = vec3(cos(ll.x) * sin(ll.y), sin(ll.x), cos(ll.x) * cos(ll.y));
    float cl = fbm(cp * 3.5 + vec3(0.0, 0.0, 1.3), 6);
    cl = smoothstep(-0.02, 0.5, cl + 0.15 * sin(ll.x * 6.0)) * 0.9;
    vec3 lit = ground * (0.25 + 1.05 * max(ndl, 0.0));
    // Sun glint on the oceans.
    float ocean = smoothstep(0.03, 0.12, ground.b - ground.r);
    vec3 r = reflect(d, n);
    lit += vec3(1.0, 0.92, 0.8) * pow(max(dot(r, SUN), 0.0), 60.0) * ocean * 0.6;
    lit = mix(lit, vec3(1.0) * (0.15 + 0.95 * max(ndl, 0.0)), cl * 0.85);
    vec3 night = vec3(0.01, 0.015, 0.03) + ground * 0.03;
    vec3 e = mix(night, lit, day);
    // Air seen edge-on near the horizon turns the surface blue and soft.
    float rim = pow(1.0 - max(dot(n, -d), 0.0), 3.0);
    e = mix(e, vec3(0.35, 0.58, 1.0) * (0.3 + 0.7 * day), rim * 0.7);
    col = e;
  }
  return col;
}
