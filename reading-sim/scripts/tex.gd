## Poly Haven textures by name: diffuse, normal. Missing maps come back null.
class_name Tex
extends RefCounted

static var _c := {}
static func get_map(name: String, kind := "diff") -> Texture2D:
	var p := "res://assets/ph/tex/%s/%s_%s_1k.jpg" % [name, name, kind]
	if _c.has(p): return _c[p]
	var t: Texture2D = load(p) if ResourceLoader.exists(p) else null
	_c[p] = t
	return t

## A cel material from a texture set; world_uv for surfaces built here.
static func surface(name: String, c: Color, metres := 1.0, world := true, tint_amount := 0.0) -> ShaderMaterial:
	var o := {"world_uv": world, "uv_scale": Vector2.ONE / metres}
	var d := get_map(name, "diff")
	if d: o["albedo_tex"] = d
	var n := get_map(name, "nor_gl")
	if n: o["normal_tex"] = n
	if tint_amount > 0.0: o["tint"] = c; o["tint_amount"] = tint_amount; return Look.toon(Color.WHITE, o)
	return Look.toon(c, o)
