## Turns imported models into the comic look: every material becomes the cel shader with the
## model's own texture, colour, normal map and cut-outs kept. Cached, so a model loaded twice shares.
class_name Look
extends RefCounted

const TOON := preload("res://shaders/toon.gdshader")
const TOON2 := preload("res://shaders/toon2.gdshader")
static var cache := {}

static func mat_from(src: Material) -> Material:
	if src == null: return toon(Color(0.9, 0.9, 0.9))
	if src is ShaderMaterial and (src.shader == TOON or src.shader == TOON2): return src
	var key := src.get_instance_id()
	if cache.has(key): return cache[key]
	var m := ShaderMaterial.new(); m.shader = TOON
	if src is BaseMaterial3D and (src as BaseMaterial3D).transparency != BaseMaterial3D.TRANSPARENCY_DISABLED and "glass" in String(src.resource_name).to_lower():
		var g := ShaderMaterial.new(); g.shader = preload("res://shaders/glass.gdshader")
		cache[key] = g
		return g
	if src is BaseMaterial3D:
		var b: BaseMaterial3D = src
		m.set_shader_parameter("albedo", b.albedo_color)
		if b.albedo_texture:
			m.set_shader_parameter("albedo_tex", b.albedo_texture); m.set_shader_parameter("has_albedo", true)
		if b.normal_enabled and b.normal_texture:
			m.set_shader_parameter("normal_tex", b.normal_texture); m.set_shader_parameter("has_normal", true)
		if b.transparency != BaseMaterial3D.TRANSPARENCY_DISABLED:
			m.set_shader_parameter("alpha_cut", 0.4)
		m.set_shader_parameter("uv_scale", Vector2(b.uv1_scale.x, b.uv1_scale.y))
		if b.emission_enabled:
			m.set_shader_parameter("emission", b.emission); m.set_shader_parameter("emission_energy", b.emission_energy_multiplier)
	cache[key] = m
	return m

## A plain cel material in a colour (procedural pieces: BILLY, walls, books' boards).
static func toon(c: Color, opts := {}) -> ShaderMaterial:
	var m := ShaderMaterial.new(); m.shader = TOON2 if opts.get("cull_off", false) else TOON
	m.set_shader_parameter("albedo", c)
	for k in opts:
		if k != "cull_off": m.set_shader_parameter(k, opts[k])
	if opts.has("albedo_tex"): m.set_shader_parameter("has_albedo", true)
	if opts.has("normal_tex"): m.set_shader_parameter("has_normal", true)
	return m

## Converts every mesh under a node. tint: recolours the materials whose names match (fabric etc).
static func apply(root: Node, tint = null, tint_match := "", amount := 0.85) -> void:
	for n in _meshes(root):
		var mi: MeshInstance3D = n
		mi.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_ON
		for s in mi.mesh.get_surface_count():
			var src := mi.get_surface_override_material(s)
			if src == null: src = mi.mesh.surface_get_material(s)
			var m := mat_from(src)
			if tint != null and (tint_match == "" or (src and tint_match.to_lower() in String(src.resource_name).to_lower())):
				m = m.duplicate(); m.set_shader_parameter("tint", tint); m.set_shader_parameter("tint_amount", amount)
			mi.set_surface_override_material(s, m)

static func _meshes(n: Node, out := []) -> Array:
	if n is MeshInstance3D and n.mesh: out.append(n)
	for c in n.get_children(): _meshes(c, out)
	return out

## The box round everything drawn under a node, in that node's space.
static func aabb(n: Node, xf := Transform3D(), acc := []) -> AABB:
	if acc.is_empty(): acc.append(null)
	if n is MeshInstance3D and n.mesh and n.visible:
		var b: AABB = xf * n.mesh.get_aabb()
		acc[0] = b if acc[0] == null else (acc[0] as AABB).merge(b)
	for c in n.get_children():
		if c is Node3D: aabb(c, xf * (c as Node3D).transform, acc)
	return acc[0] if acc[0] != null else AABB()
