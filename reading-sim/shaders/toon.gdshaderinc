// The comic cel shade (Dungeons of Hinterberg in spirit): every light lands in hard bands, the
// shadowed side keeps a cool lavender ambient (set on the Environment), a warm top band where the
// sun or a lamp falls. Models keep their own textures; "tint" recolours fabric, wood or skin
// while keeping the texture's detail.

uniform sampler2D albedo_tex : source_color, filter_linear_mipmap_anisotropic, repeat_enable;
uniform bool has_albedo = false;
uniform vec4 albedo : source_color = vec4(1.0);
uniform vec4 tint : source_color = vec4(1.0);
uniform float tint_amount : hint_range(0.0, 1.0) = 0.0;
uniform bool tint_sat = false; // recolour only the coloured parts (an eye's iris, not its white)
uniform sampler2D normal_tex : hint_normal, filter_linear_mipmap, repeat_enable;
uniform bool has_normal = false;
uniform float normal_depth = 0.6;
uniform vec2 uv_scale = vec2(1.0);
uniform float alpha_cut = 0.0;
uniform vec4 emission : source_color = vec4(0.0);
uniform float emission_energy = 1.0;
uniform float rim = 0.18;
uniform float soft = 0.0; // 1 = no banding (glass, glow)
uniform bool world_uv = false; // walls, floors, rugs built here: texture by world metres
uniform float alpha = 1.0;
uniform bool vcol = false; // ground, mountains: colour per vertex
varying vec3 vc;

uniform float wind = 0.0; // curtains: how far the breeze lifts the hem (metres)
uniform float wind_h = 2.0; // the panel's height (the top stays put)

varying vec3 wpos;
varying vec3 wnrm;

void vertex() {
	if (wind > 0.0) {
		float k = clamp(1.0 - VERTEX.y / wind_h, 0.0, 1.0);
		k = k * k;
		float gust = 0.6 + 0.4 * sin(TIME * 0.7);
		VERTEX.z += (sin(TIME * 1.9 + VERTEX.x * 7.0 + VERTEX.y * 1.5) * 0.5 + 0.6) * wind * k * gust;
		VERTEX.x += sin(TIME * 1.3 + VERTEX.y * 3.0) * wind * 0.25 * k;
	}
	wpos = (MODEL_MATRIX * vec4(VERTEX, 1.0)).xyz;
	wnrm = normalize((MODEL_MATRIX * vec4(NORMAL, 0.0)).xyz);
	vc = COLOR.rgb;
}

void fragment() {
	// Seen from behind (curtains, leaves, roofs): light it as the side you're looking at.
	if (!FRONT_FACING) NORMAL = -NORMAL;
	vec2 uv = UV * uv_scale;
	if (world_uv) {
		vec3 a = abs(wnrm);
		uv = (a.y > a.x && a.y > a.z) ? wpos.xz : (a.x > a.z ? wpos.zy : wpos.xy);
		uv = uv * uv_scale * vec2(1.0, -1.0);
	}
	vec4 t = has_albedo ? texture(albedo_tex, uv) : vec4(1.0);
	vec3 c = t.rgb * albedo.rgb;
	if (vcol) c *= pow(vc, vec3(2.2));
	if (tint_amount > 0.0) {
		float l = dot(c, vec3(0.299, 0.587, 0.114));
		vec3 tc = tint.rgb * (0.42 + 1.05 * l);
		float amt = tint_amount;
		if (tint_sat) { float mx = max(c.r, max(c.g, c.b)); float mn = min(c.r, min(c.g, c.b)); amt *= smoothstep(0.08, 0.2, mx - mn); }
		c = mix(c, tc, amt);
	}
	ALBEDO = c;
	if (has_normal) { NORMAL_MAP = texture(normal_tex, uv).rgb; NORMAL_MAP_DEPTH = normal_depth; }
	if (alpha_cut > 0.0) { ALPHA = t.a * albedo.a; ALPHA_SCISSOR_THRESHOLD = alpha_cut; }
	EMISSION = emission.rgb * emission_energy;
	// A pale rim where the surface turns away from you.
	float fres = pow(1.0 - clamp(dot(NORMAL, VIEW), 0.0, 1.0), 3.0);
	EMISSION += c * fres * rim * 0.35;
}

void light() {
	float ndl = clamp(dot(NORMAL, LIGHT), 0.0, 1.0);
	float l = ndl * ATTENUATION;
	float band;
	if (soft > 0.5) band = l;
	else band = smoothstep(0.08, 0.14, l) * 0.8 + smoothstep(0.6, 0.66, l) * 0.35;
	DIFFUSE_LIGHT += LIGHT_COLOR * band / PI;
}
