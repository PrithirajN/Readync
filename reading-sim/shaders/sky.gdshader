// A painted sky in the game's spirit: a clean gradient, a soft sun, flat-shaded cumulus with a
// darker belly, and stars at night. No photo: everything outside is drawn in the same style.
shader_type sky;
render_mode use_quarter_res_pass;

uniform vec3 top : source_color = vec3(0.36, 0.62, 0.95);
uniform vec3 horizon : source_color = vec3(0.78, 0.9, 1.0);
uniform vec3 glow : source_color = vec3(1.0, 0.86, 0.7);
uniform vec3 cloud : source_color = vec3(1.0, 1.0, 1.0);
uniform vec3 cloud_shade : source_color = vec3(0.78, 0.8, 0.96);
uniform float cover = 0.5;
uniform float stars = 0.0;
uniform vec3 sun_dir = vec3(0.3, 0.6, 0.7);

float hash(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
float noise(vec2 p) {
	vec2 i = floor(p); vec2 f = fract(p);
	vec2 u = f * f * (3.0 - 2.0 * f);
	return mix(mix(hash(i), hash(i + vec2(1, 0)), u.x), mix(hash(i + vec2(0, 1)), hash(i + vec2(1, 1)), u.x), u.y);
}
float fbm(vec2 p) {
	float v = 0.0; float a = 0.5;
	for (int i = 0; i < 5; i++) { v += a * noise(p); p *= 2.03; a *= 0.5; }
	return v;
}

void sky() {
	vec3 d = EYEDIR;
	float h = clamp(d.y, -1.0, 1.0);
	vec3 c = mix(horizon, top, smoothstep(0.0, 0.55, h));
	// The warm side of the sky towards the sun.
	vec3 sd = normalize(sun_dir);
	float toward = max(dot(normalize(vec3(d.x, 0.0, d.z) + 0.0001), normalize(vec3(sd.x, 0.0, sd.z) + 0.0001)), 0.0);
	c = mix(c, glow, pow(toward, 3.0) * (1.0 - smoothstep(0.0, 0.5, h)) * 0.8);
	// Sun disc with a soft halo.
	float s = dot(d, sd);
	c = mix(c, vec3(1.0, 0.98, 0.9), smoothstep(0.9985, 0.9993, s));
	c += glow * pow(max(s, 0.0), 60.0) * 0.35;
	// Clouds on a dome: flat bands of colour, light on top and a lavender belly.
	if (h > 0.0) {
		vec2 uv = d.xz / (h + 0.12) * 0.9;
		float n = fbm(uv * 1.3 + vec2(3.1, 1.7));
		float m = smoothstep(1.0 - cover, 1.0 - cover + 0.04, n);
		float lit = smoothstep(1.0 - cover + 0.07, 1.0 - cover + 0.1, fbm(uv * 1.3 + vec2(3.1, 1.7) + sd.xz * 0.06));
		vec3 cc = mix(cloud_shade, cloud, lit);
		c = mix(c, cc, m * smoothstep(0.0, 0.08, h));
		// Stars.
		vec2 g = floor(uv * 60.0);
		float st = step(0.9965, hash(g)) * stars * (1.0 - m);
		c += vec3(st);
	}
	if (h < 0.0) c = mix(horizon, horizon * 0.8, smoothstep(0.0, -0.3, h));
	COLOR = c;
}
