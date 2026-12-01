## Sunlight through each window: a soft shaft from the glass to where it lands, with dust
## turning in it. Only when the sun is up (day, evening).
class_name SunBeam
extends Node3D

func build(l: Dictionary, d: Vector3, phase: String) -> void:
	for c in get_children(): c.free()
	if phase == "night" or d.y > -0.05: return
	var tint := Color(1.0, 0.92, 0.75) if phase == "day" else Color(1.0, 0.7, 0.45)
	for win in l.windows:
		var f := Layout.wall_frame(l.room, win.wall)
		# Only windows the sun can see through.
		if f.n.dot(d) <= 0.15: continue
		var base: Vector3 = f.a + f.dir * float(win.at)
		var hw: float = float(win.width) / 2.0
		var y0: float = float(win.sill); var y1: float = y0 + float(win.height)
		var corners := [base - f.dir * hw + Vector3(0, y0, 0), base + f.dir * hw + Vector3(0, y0, 0), base + f.dir * hw + Vector3(0, y1, 0), base - f.dir * hw + Vector3(0, y1, 0)]
		var far := []
		for c in corners:
			var t: float = (c.y - 0.01) / -d.y # to the floor
			t = minf(t, 6.0)
			far.append(c + d * t)
		var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES)
		for k in 4:
			var a: Vector3 = corners[k]; var b: Vector3 = corners[(k + 1) % 4]
			var fa: Vector3 = far[k]; var fb: Vector3 = far[(k + 1) % 4]
			var n := (b - a).cross(fa - a).normalized()
			for v in [[a, Vector2(0, 0)], [b, Vector2(1, 0)], [fb, Vector2(1, 1)], [a, Vector2(0, 0)], [fb, Vector2(1, 1)], [fa, Vector2(0, 1)]]:
				st.set_normal(n); st.set_uv(v[1]); st.add_vertex(v[0])
		var mi := MeshInstance3D.new(); mi.mesh = st.commit()
		var m := ShaderMaterial.new(); m.shader = load("res://shaders/beam.gdshader"); m.set_shader_parameter("tint", tint)
		mi.material_override = m; mi.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
		add_child(mi)
		_dust(corners, far, tint)

## Dust motes drifting slowly through the light.
func _dust(near: Array, far: Array, tint: Color) -> void:
	var lo := Vector3(INF, INF, INF); var hi := -lo
	for p in near + far: lo = lo.min(p); hi = hi.max(p)
	var ps := GPUParticles3D.new()
	ps.amount = 90; ps.lifetime = 9.0; ps.preprocess = 9.0; ps.local_coords = false
	var pm := ParticleProcessMaterial.new()
	pm.emission_shape = ParticleProcessMaterial.EMISSION_SHAPE_BOX
	pm.emission_box_extents = (hi - lo) * 0.35
	pm.gravity = Vector3(0, -0.004, 0)
	pm.initial_velocity_min = 0.005; pm.initial_velocity_max = 0.02
	pm.direction = Vector3(0.3, 0.2, 0.1); pm.spread = 180.0
	pm.turbulence_enabled = true; pm.turbulence_noise_strength = 0.3; pm.turbulence_noise_speed_random = 0.2
	pm.scale_min = 0.6; pm.scale_max = 1.4
	var fade := Gradient.new(); fade.set_color(0, Color(1, 1, 1, 0)); fade.add_point(0.2, Color(1, 1, 1, 1)); fade.add_point(0.8, Color(1, 1, 1, 1)); fade.set_color(fade.get_point_count() - 1, Color(1, 1, 1, 0))
	var gt := GradientTexture1D.new(); gt.gradient = fade; pm.color_ramp = gt
	ps.process_material = pm
	var q := QuadMesh.new(); q.size = Vector2(0.006, 0.006)
	var mm := StandardMaterial3D.new(); mm.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED; mm.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
	mm.blend_mode = BaseMaterial3D.BLEND_MODE_ADD; mm.billboard_mode = BaseMaterial3D.BILLBOARD_PARTICLES; mm.vertex_color_use_as_albedo = true
	mm.albedo_color = Color(tint.r, tint.g, tint.b, 0.8)
	q.material = mm
	ps.draw_pass_1 = q
	add_child(ps)
	ps.global_position = (lo + hi) / 2.0
