// Books: the cover image on the boards (the middle strip of it on the spine), cream page edges
// with fine lines. COLOR.r = 1 marks page faces. Cel-lit like everything else.
shader_type spatial;
render_mode specular_disabled;
uniform sampler2D cover : source_color, filter_linear_mipmap, repeat_disable;
uniform bool has_cover = false;
uniform vec4 base : source_color = vec4(0.8, 0.5, 0.4, 1.0);
uniform vec4 paper : source_color = vec4(0.97, 0.93, 0.84, 1.0);
uniform float wear = 0.0;
void fragment() {
	if (COLOR.r > 0.5) {
		float lines = 0.94 + 0.06 * sin(UV.x * 900.0);
		ALBEDO = paper.rgb * lines;
	} else {
		vec3 c = has_cover ? texture(cover, UV).rgb : base.rgb;
		// Rounded spine / board edges read as a soft darkening near the edges.
		float e = smoothstep(0.0, 0.06, UV.x) * smoothstep(1.0, 0.94, UV.x);
		ALBEDO = c * mix(0.8, 1.0, e) * (1.0 - wear * 0.15);
	}
}
void light() {
	float l = clamp(dot(NORMAL, LIGHT), 0.0, 1.0) * ATTENUATION;
	DIFFUSE_LIGHT += LIGHT_COLOR * (smoothstep(0.08, 0.14, l) * 0.8 + smoothstep(0.6, 0.66, l) * 0.35) / PI;
}
