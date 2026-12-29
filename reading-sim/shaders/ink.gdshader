// The ink and paper over the whole picture: outlines where depth jumps (silhouettes and folds),
// pen hatching where it's darkest, a faint paper grain and a soft vignette. A full-screen quad.
shader_type spatial;
render_mode unshaded, depth_test_disabled, depth_draw_never, cull_disabled, fog_disabled;

uniform sampler2D screen : hint_screen_texture, filter_linear_mipmap;
uniform sampler2D depth : hint_depth_texture, filter_nearest;
uniform vec4 ink : source_color = vec4(0.106, 0.086, 0.133, 1.0);
uniform float line = 1.3;
uniform float hatch = 0.6;
uniform float grain = 1.0;

void vertex() { POSITION = vec4(VERTEX.xy * 2.0, 1.0, 1.0); }

float lin(vec2 uv, mat4 inv) {
	float d = texture(depth, uv).r;
	vec4 p = inv * vec4(uv * 2.0 - 1.0, d, 1.0);
	return -p.z / p.w;
}
float hash(vec2 p) { return fract(sin(dot(p, vec2(41.3, 289.1))) * 43758.5453); }

void fragment() {
	vec2 px = line / VIEWPORT_SIZE;
	float d0 = lin(SCREEN_UV, INV_PROJECTION_MATRIX);
	float e = 0.0;
	for (int i = 0; i < 8; i++) {
		float a = float(i) * 0.785398;
		vec2 o = vec2(cos(a), sin(a)) * px;
		float d = lin(SCREEN_UV + o, INV_PROJECTION_MATRIX);
		e = max(e, smoothstep(0.03, 0.06, abs(d - d0) / max(d0, 0.05)));
	}
	// Second-order (creases): the depth's curvature.
	float dl = lin(SCREEN_UV - vec2(px.x, 0.0), INV_PROJECTION_MATRIX), dr = lin(SCREEN_UV + vec2(px.x, 0.0), INV_PROJECTION_MATRIX);
	float du = lin(SCREEN_UV - vec2(0.0, px.y), INV_PROJECTION_MATRIX), dd = lin(SCREEN_UV + vec2(0.0, px.y), INV_PROJECTION_MATRIX);
	float curv = abs(dl + dr - 2.0 * d0) + abs(du + dd - 2.0 * d0);
	e = max(e, smoothstep(0.012, 0.03, curv / max(d0, 0.05)) * 0.8);
	vec3 col = texture(screen, SCREEN_UV).rgb;
	float far = smoothstep(9.0, 25.0, d0);
	e *= mix(1.0, 0.4, far);
	// Hatching where it's dark.
	float lum = dot(col, vec3(0.299, 0.587, 0.114));
	vec2 fc = FRAGCOORD.xy / max(1.0, VIEWPORT_SIZE.y / 900.0);
	float h1 = smoothstep(0.1, 0.04, abs(fract((fc.x + fc.y) / 7.0) - 0.5));
	float h2 = smoothstep(0.09, 0.035, abs(fract((fc.x - fc.y) / 9.0) - 0.5));
	float dark = smoothstep(0.16, 0.06, lum) * hatch * (1.0 - far);
	col = mix(col, col * 0.45, max(h1 * step(0.05, dark), h2 * step(0.5, dark)) * dark);
	col = mix(col, ink.rgb, e * 0.92);
	float g = hash(floor(FRAGCOORD.xy / 1.5)) - 0.5;
	col *= 1.0 + g * 0.03 * grain;
	vec2 c = SCREEN_UV - 0.5;
	col *= 1.0 - dot(c, c) * 0.14;
	ALBEDO = col;
	ALPHA = 1.0;
}
