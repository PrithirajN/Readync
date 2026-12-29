// Lamp shades: fabric that lets light through. glow 0 = off (cel-lit fabric), 1+ = lit from inside.
shader_type spatial;
render_mode cull_disabled, specular_disabled;
uniform vec4 albedo : source_color = vec4(1.0, 0.88, 0.54, 1.0);
uniform float glow = 0.0;
void fragment() {
	ALBEDO = albedo.rgb;
	EMISSION = albedo.rgb * glow * 0.9 + vec3(1.0, 0.85, 0.6) * glow * 0.35;
}
void light() {
	float l = clamp(dot(NORMAL, LIGHT), 0.0, 1.0) * ATTENUATION;
	DIFFUSE_LIGHT += LIGHT_COLOR * (smoothstep(0.08, 0.14, l) * 0.8 + 0.2) / PI;
}
