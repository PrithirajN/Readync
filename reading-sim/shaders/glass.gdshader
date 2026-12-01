// Window glass and lamp shades: a faint tint, a sky-coloured sheen at grazing angles.
shader_type spatial;
render_mode blend_mix, depth_draw_never, cull_disabled, specular_disabled, unshaded;
uniform vec4 tint : source_color = vec4(0.85, 0.95, 1.0, 0.12);
uniform float glow = 0.0;
void fragment() {
	float f = pow(1.0 - clamp(abs(dot(NORMAL, VIEW)), 0.0, 1.0), 2.5);
	ALBEDO = tint.rgb * (1.0 + glow);
	ALPHA = clamp(tint.a + f * 0.35 + glow * 0.5, 0.0, 1.0);
}
