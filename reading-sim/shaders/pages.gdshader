// The open book's pages: warm paper, a soft gutter shadow, and lines of "text" (grey dashes of
// varying length) where no real words are set.
shader_type spatial;
render_mode specular_disabled, cull_disabled;
uniform vec4 paper : source_color = vec4(0.98, 0.95, 0.88, 1.0);
uniform vec4 ink : source_color = vec4(0.25, 0.22, 0.28, 1.0);
uniform float text = 1.0; // 0 = blank page (when real words are drawn on it)
uniform float seed = 0.0;
uniform bool left = false;
float h(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233)) + seed) * 43758.5453); }
void fragment() {
	vec2 uv = UV;
	float gx = left ? 1.0 - uv.x : uv.x; // 0 at the gutter
	vec3 c = paper.rgb * (0.82 + 0.18 * smoothstep(0.0, 0.18, gx));
	if (text > 0.5) {
		vec2 m = vec2(0.12, 0.1);
		vec2 q = (uv - m) / (1.0 - 2.0 * m);
		if (q.x > 0.0 && q.x < 1.0 && q.y > 0.0 && q.y < 1.0) {
			float row = floor(q.y * 28.0);
			float fy = fract(q.y * 28.0);
			float len = row == 27.0 || h(vec2(row, 3.0)) < 0.08 ? 0.35 + 0.4 * h(vec2(row, 1.0)) : 1.0;
			float word = h(vec2(floor(q.x * 22.0 + row * 7.0), row));
			float on = step(fy, 0.42) * step(0.2, fy) * step(q.x, len) * step(0.12, fract(q.x * 22.0 + row * 7.0)) * step(0.06, word);
			c = mix(c, ink.rgb, on * 0.55);
		}
	}
	ALBEDO = c;
}
void light() {
	float l = clamp(dot(NORMAL, LIGHT), 0.0, 1.0) * ATTENUATION;
	DIFFUSE_LIGHT += LIGHT_COLOR * (smoothstep(0.05, 0.12, l) * 0.85 + 0.25) / PI;
}
