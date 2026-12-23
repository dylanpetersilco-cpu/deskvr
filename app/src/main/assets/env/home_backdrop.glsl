// Home's own background, "Soft glow" (Dylan picked it, 23 Dec): slow blue and purple sheets of light all around.
// Every wave repeats a whole number of times around you, so there is no seam behind your back.
vec3 environment(vec3 d) {
    float el = elevation(d), h = heading(d);
    vec3 c = mix(vec3(0.030, 0.040, 0.110), vec3(0.012, 0.014, 0.040), smoothstep(-0.1, 1.2, abs(el)));
    c += vec3(0.10, 0.05, 0.26) * exp(-pow((el - 0.25 + 0.10 * sin(h)) / 0.42, 2.0));
    c += vec3(0.02, 0.16, 0.26) * exp(-pow((el + 0.22 - 0.14 * sin(h + 1.0)) / 0.36, 2.0));
    for (int i = 0; i < 6; i++) {
        float f = float(i);
        float k = 1.0 + mod(f, 2.0);
        float y = -0.42 + f * 0.13 + 0.15 * sin(h * k + f * 1.1) + 0.05 * sin(h * 3.0 + f * 2.0);
        float w = el - y;
        vec3 tint = mix(vec3(0.10, 0.55, 0.95), vec3(0.85, 0.30, 0.85), f / 5.0);
        float fold = 0.55 + 0.45 * sin(h * 2.0 + f * 1.7);
        // A bright crest, soft above and trailing away below.
        c += tint * fold * (w > 0.0 ? 0.17 * exp(-w * 55.0) : 0.17 * exp(w * 7.5));
    }
    return c;
}
