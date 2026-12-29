// A shaft of sunlight from the window: added light, brightest near the glass, fading to the floor
// and soft at its edges. UV.x across, UV.y along the shaft.
shader_type spatial;
render_mode blend_add, unshaded, cull_disabled, depth_draw_never, shadows_disabled, fog_disabled;
uniform vec4 tint : source_color = vec4(1.0, 0.9, 0.7, 1.0);
uniform float strength = 0.08;
void fragment() {
	float edge = smoothstep(0.0, 0.18, UV.x) * smoothstep(1.0, 0.82, UV.x);
	float along = mix(1.0, 0.25, UV.y);
	float facing = abs(dot(NORMAL, VIEW));
	ALBEDO = tint.rgb * strength * edge * along * (0.45 + 0.55 * facing);
}
