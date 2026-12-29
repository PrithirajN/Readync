// Your body: skin, cel-shaded like everything else, with fitted clothes painted on (tee, tank,
// long sleeves, turtleneck, jeans, shorts, leggings, socks, sneakers) and the parts under a
// sewn garment (shirt, boots…) left out so nothing pokes through.
// COLOR.r = region (0 head, 1 neck, 2 torso, 3 upper arm, 4 lower arm, 5 hand, 6 pelvis, 7 thigh,
// 8 calf, 9 foot) / 10; COLOR.g = place along the limb (0 at the joint nearer the body).
// CUSTOM0.xyz = where the vertex sits in the resting body (for patterns that don't swim).
shader_type spatial;
render_mode specular_disabled, cull_back;

uniform sampler2D albedo_tex : source_color, filter_linear_mipmap;
uniform sampler2D normal_tex : hint_normal, filter_linear_mipmap;
uniform bool has_normal = false;
uniform float normal_depth = 0.12; // smooth, young skin
uniform vec4 skin : source_color = vec4(0.86, 0.64, 0.48, 1.0);
uniform float skin_amount = 0.75;
uniform int hide = 0; // bit per region
uniform int top_cov = 2; // 0 none, 1 tank, 2 tee, 3 long, 4 turtle
uniform vec4 top_col : source_color = vec4(0.36, 0.77, 0.74, 1.0);
uniform vec4 top_col2 : source_color = vec4(1.0);
uniform int top_pat = 0; // 0 plain, 1 stripes, 2 wide stripes, 3 checks, 4 dots, 5 denim
uniform int bot_cov = 3; // 0 briefs, 1 shorts, 2 capri, 3 full
uniform vec4 bot_col : source_color = vec4(0.24, 0.29, 0.42, 1.0);
uniform vec4 bot_col2 : source_color = vec4(1.0);
uniform int bot_pat = 5;
uniform int shoe = 1; // 0 barefoot, 1 sneakers
uniform vec4 shoe_col : source_color = vec4(1.0);
uniform vec4 sole_col : source_color = vec4(0.95, 0.93, 0.9, 1.0);
uniform vec4 sock_col : source_color = vec4(1.0);
uniform bool socks = true;
uniform float blush = 0.0;
uniform vec3 cheek = vec3(0.045, 1.66, 0.07); // x apart, height, how far forward
uniform vec4 blush_col : source_color = vec4(0.95, 0.45, 0.5, 1.0);

varying vec3 bind;
varying vec2 reg;

void vertex() {
	bind = CUSTOM0.xyz;
	reg = COLOR.rg;
}

float pattern(int p, vec3 b) {
	if (p == 1) return step(0.5, fract(b.y * 14.0));
	if (p == 2) return step(0.55, fract(b.y * 5.0));
	if (p == 3) return abs(step(0.5, fract(b.y * 9.0)) - step(0.5, fract((b.x + b.z) * 9.0)));
	if (p == 4) return step(length(fract(vec2(b.x + b.z, b.y) * 16.0) - 0.5), 0.2);
	return 0.0;
}

vec3 cloth(vec3 c1, vec3 c2, int p, vec3 b, vec3 base) {
	float l = dot(base, vec3(0.299, 0.587, 0.114));
	vec3 c = mix(c1, c2, pattern(p, b));
	if (p == 5) { // denim: fine diagonal twill and a lighter wear down the front
		float tw = step(0.5, fract((b.y + b.x * 0.6) * 90.0)) * 0.06;
		c = c * (0.94 + tw) + vec3(0.06) * smoothstep(0.08, 0.0, abs(b.x - sign(b.x) * 0.1)) * step(b.y, 0.95);
	}
	return c * (0.55 + 0.6 * l);
}

void fragment() {
	int r = int(reg.r * 10.0 + 0.5);
	float t = reg.g;
	if (((hide >> r) & 1) == 1) discard;
	vec4 tex = texture(albedo_tex, UV);
	vec3 base = tex.rgb;
	float l = dot(base, vec3(0.299, 0.587, 0.114));
	vec3 c = mix(base, skin.rgb * (0.42 + 1.05 * l), skin_amount);
	bool top = false; bool bot = false; float hem = 0.0;
	if (r == 2 && top_cov >= 1) top = true;
	if (r == 3 && top_cov >= 2) { float cut = top_cov >= 3 ? 1.1 : 0.45; top = t < cut; hem = abs(t - cut); }
	if (r == 4 && top_cov >= 3) { top = t < 0.93; hem = abs(t - 0.93); }
	if (r == 1 && top_cov == 4) { top = t < 0.75; hem = abs(t - 0.75); }
	if (r == 6) bot = true;
	if (r == 7 && bot_cov >= 1) { float cut = bot_cov >= 2 ? 1.1 : 0.5; bot = t < cut; hem = abs(t - cut); }
	if (r == 8 && bot_cov >= 2) { float cut = bot_cov >= 3 ? 0.96 : 0.5; bot = t < cut; hem = abs(t - cut); }
	if (top) c = cloth(top_col.rgb, top_col2.rgb, top_pat, bind, base);
	else if (bot) c = cloth(bot_col.rgb, bot_col2.rgb, bot_pat, bind, base);
	if (bot_cov == 0 && r == 6) c = cloth(bot_col.rgb, bot_col.rgb, 0, bind, base);
	if (r == 8 && socks && shoe == 1 && t > 0.78 && !bot) c = sock_col.rgb * (0.6 + 0.5 * l);
	if (r == 9 && shoe == 1) {
		c = shoe_col.rgb * (0.6 + 0.5 * l);
		if (bind.y < 0.035) c = sole_col.rgb;
		if (bind.y > 0.035 && bind.y < 0.045) c *= 0.7; // the line between upper and sole
	}
	// A darker stitched hem where a garment ends.
	if ((top || bot) && hem < 0.02) c *= 0.75;
	// Soft blush on the cheeks.
	if (r == 0 && blush > 0.0) {
		float ck = smoothstep(0.03, 0.0, length(vec2(abs(bind.x) - cheek.x, bind.y - cheek.y))) * step(cheek.z, bind.z);
		c = mix(c, blush_col.rgb, ck * blush * 0.35);
	}
	ALBEDO = c;
	if (has_normal) { NORMAL_MAP = texture(normal_tex, UV).rgb; NORMAL_MAP_DEPTH = normal_depth; }
	float fres = pow(1.0 - clamp(dot(NORMAL, VIEW), 0.0, 1.0), 3.0);
	EMISSION = c * fres * 0.06;
}

void light() {
	float ndl = clamp(dot(NORMAL, LIGHT), 0.0, 1.0);
	float x = ndl * ATTENUATION;
	float band = smoothstep(0.08, 0.14, x) * 0.8 + smoothstep(0.6, 0.66, x) * 0.35;
	DIFFUSE_LIGHT += LIGHT_COLOR * band / PI;
}
