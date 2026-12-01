## What you see out of the window, drawn like the inside: a meadow round the house, hills with
## pines and birches, a few chalets, mountains with snow, all cel-shaded with an airy haze.
class_name Outside
extends Node3D

const N := "res://assets/q/stylized-nature-megakit/glTF/%s.gltf"
var rng := RandomNumberGenerator.new()
var noise := FastNoiseLite.new()
var room_r := 4.0

func build(room: Dictionary) -> void:
	for c in get_children(): c.free()
	rng.seed = 7
	noise.seed = 11; noise.frequency = 0.012; noise.fractal_octaves = 4
	room_r = maxf(float(room.w), float(room.d)) / 2.0 + 1.5
	_terrain()
	_mountains()
	_chalets()
	# Trees, flowers and grass load in the background and appear as they arrive, so the room
	# opens without waiting for them.
	_pending.clear()
	for set in _sets():
		for nm in set[0]:
			var path := N % nm
			if ResourceLoader.exists(path):
				ResourceLoader.load_threaded_request(path)
				_pending.append([path, set])
	set_process(true)

var _pending := []

func _process(_dt: float) -> void:
	var still := []
	var done := 0
	for p in _pending:
		if done >= 2: still.append(p); continue # a couple per frame
		var st := ResourceLoader.load_threaded_get_status(p[0])
		if st == ResourceLoader.THREAD_LOAD_IN_PROGRESS: still.append(p); continue
		if st == ResourceLoader.THREAD_LOAD_LOADED:
			_place(p[0], ResourceLoader.load_threaded_get(p[0]), p[1])
			done += 1
	_pending = still
	if _pending.is_empty(): set_process(false)

## Height of the ground: flat by the house, rolling meadows, rising into hills.
func height(x: float, z: float) -> float:
	var r := Vector2(x, z).length()
	var flat := smoothstep(room_r, room_r + 14.0, r)
	var hills := (noise.get_noise_2d(x, z) * 0.5 + 0.5) * 9.0 + smoothstep(40.0, 160.0, r) * 26.0
	return -0.04 + flat * hills

func _terrain() -> void:
	var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES)
	# Rings, dense near the house and coarse far away.
	var rings := []
	var r := 0.0
	while r < 240.0:
		rings.append(r)
		r += 1.2 + r * 0.09
	var seg := 96
	var pts := []
	for ri in rings.size():
		var row := []
		for k in seg:
			var a := TAU * k / seg
			var rr: float = rings[ri]
			var p := Vector3(cos(a) * rr, 0, sin(a) * rr)
			p.y = height(p.x, p.z)
			row.append(p)
		pts.append(row)
	for ri in range(rings.size() - 1):
		for k in seg:
			var k2 := (k + 1) % seg
			var q := [pts[ri][k], pts[ri + 1][k], pts[ri + 1][k2], pts[ri][k2]]
			for t in [[0, 1, 2], [0, 2, 3]]:
				var a: Vector3 = q[t[0]]; var b: Vector3 = q[t[1]]; var c: Vector3 = q[t[2]]
				var n := (c - a).cross(b - a).normalized()
				if n.y < 0: n = -n
				for v in [a, c, b]:
					st.set_color(_ground_colour(v, n)); st.set_normal(n); st.add_vertex(v)
	var mi := MeshInstance3D.new(); mi.mesh = st.commit()
	mi.material_override = Look.toon(Color.WHITE, {"vcol": true, "rim": 0.05, "cull_off": true})
	mi.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	add_child(mi)

func _ground_colour(v: Vector3, n: Vector3) -> Color:
	var g := Color("a6e070").lerp(Color("77c768"), clampf(noise.get_noise_2d(v.x * 3.0, v.z * 3.0) * 0.8 + 0.5, 0.0, 1.0))
	if n.y < 0.82: g = g.lerp(Color("b9a8c9"), smoothstep(0.82, 0.6, n.y))
	return g

## Mountains: a jagged ring of peaks, layered back in haze, with snow caps.
func _mountains() -> void:
	var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES)
	var mn := FastNoiseLite.new(); mn.seed = 5; mn.frequency = 0.9; mn.fractal_octaves = 3
	for layer in 3:
		var dist := 260.0 + layer * 90.0
		var seg := 140
		var top := []
		for k in seg + 1:
			var a := TAU * k / seg
			var peak := (mn.get_noise_1d(a * 2.0 + layer * 10.0) * 0.5 + 0.5)
			var h := 40.0 + layer * 35.0 + pow(peak, 1.6) * (110.0 + layer * 60.0)
			top.append(Vector3(cos(a) * dist, h, sin(a) * dist))
		for k in seg:
			var a0: Vector3 = top[k]; var a1: Vector3 = top[k + 1]
			var b0 := Vector3(a0.x, -5, a0.z) * 0.98; var b1 := Vector3(a1.x, -5, a1.z) * 0.98
			var n := (a1 - a0).cross(b0 - a0).normalized()
			if n.dot(-a0) < 0: n = -n
			var fade := float(layer) / 3.0
			var base := Color("7fa7c9").lerp(Color("b8cbe6"), fade)
			var snow := Color("fbfdff").lerp(Color("e6eefa"), fade)
			for tri in [[a0, b0, b1], [a0, b1, a1]]:
				for v in tri:
					var hv: float = v.y
					var c := base.lerp(snow, smoothstep(110.0 + layer * 40.0, 140.0 + layer * 40.0, hv))
					st.set_color(c); st.set_normal(n); st.add_vertex(v)
	var mi := MeshInstance3D.new(); mi.mesh = st.commit()
	mi.material_override = Look.toon(Color.WHITE, {"vcol": true, "rim": 0.0, "cull_off": true})
	mi.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	add_child(mi)

## Trees, bushes, flowers, grass and rocks from the nature kit, as instanced meshes.
func _sets() -> Array:
	return [
		# names, count, from, to (metres from the house), size range (the kit is drawn large: grass 1.3 m)
		[["Pine_1", "Pine_2", "Pine_3", "Pine_4", "Pine_5"], 160, 18.0, 150.0, 1.5, 2.6],
		[["CommonTree_1", "CommonTree_2", "CommonTree_3", "CommonTree_4", "CommonTree_5"], 45, 10.0, 70.0, 0.9, 1.3],
		[["Bush_Common"], 40, room_r + 3.0, 30.0, 0.45, 0.7],
		[["Flower_3_Group", "Flower_4_Group", "Flower_3_Single", "Flower_4_Single"], 260, room_r + 0.4, 24.0, 0.16, 0.26],
		[["Grass_Common_Short", "Grass_Common_Tall", "Grass_Wispy_Short", "Grass_Wispy_Tall", "Clover_1", "Clover_2"], 1400, room_r + 0.2, 32.0, 0.18, 0.32],
		[["Rock_Medium_1", "Rock_Medium_2", "Rock_Medium_3", "Pebble_Round_1", "Pebble_Round_3"], 60, room_r + 2.0, 60.0, 0.3, 1.1],
	]

func _place(path: String, ps: PackedScene, s: Array) -> void:
	var mesh := _mesh_of_scene(ps)
	if mesh == null: return
	var r0 := RandomNumberGenerator.new(); r0.seed = hash(path)
	var per := int(s[1]) / (s[0] as Array).size()
	var mm := MultiMesh.new(); mm.transform_format = MultiMesh.TRANSFORM_3D; mm.mesh = mesh
	mm.instance_count = per
	for i in per:
		var r := lerpf(float(s[2]), float(s[3]), pow(r0.randf(), 1.4))
		var a := r0.randf() * TAU
		var p := Vector3(cos(a) * r, 0, sin(a) * r)
		p.y = height(p.x, p.z) - 0.05
		var sc := r0.randf_range(float(s[4]), float(s[5]))
		mm.set_instance_transform(i, Transform3D(Basis(Vector3.UP, r0.randf() * TAU).scaled(Vector3.ONE * sc), p))
	var mmi := MultiMeshInstance3D.new(); mmi.multimesh = mm
	mmi.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	add_child(mmi)

## One mesh (all surfaces) from a kit model, its materials turned to the cel look.
func _mesh_of_scene(ps: PackedScene) -> Mesh:
	var n: Node = ps.instantiate()
	var found: Mesh = null
	for mi in Look._meshes(n):
		var m: Mesh = (mi as MeshInstance3D).mesh.duplicate()
		for s in m.get_surface_count():
			var src := m.surface_get_material(s)
			var t := Look.mat_from(src)
			if src and ("leaf" in String(src.resource_name).to_lower() or "leaves" in String(src.resource_name).to_lower() or "grass" in String(src.resource_name).to_lower() or "flower" in String(src.resource_name).to_lower()):
				t = t.duplicate(); t.shader = Look.TOON2; t.set_shader_parameter("alpha_cut", 0.4)
			# The bush shares the kit's autumn-red leaves; here it's summer.
			if src and "twisted" in String(src.resource_name).to_lower():
				t.set_shader_parameter("tint", Color("6fc25a")); t.set_shader_parameter("tint_amount", 0.85)
			m.surface_set_material(s, t)
		found = m
		break
	n.free()
	return found

## A few chalets dotted on the meadows: white walls, dark timber, steep roofs.
func _chalets() -> void:
	var wall := Look.toon(Color("fff4e3"))
	var timber := Look.toon(Color("8a5a3c"))
	var roofs := [Color("c8553d"), Color("5c4a6e"), Color("8a5a3c")]
	for i in 7:
		var a := rng.randf() * TAU
		var r := rng.randf_range(45.0, 120.0)
		var p := Vector3(cos(a) * r, 0, sin(a) * r)
		p.y = height(p.x, p.z)
		var h := Node3D.new(); add_child(h); h.position = p; h.rotation.y = rng.randf() * TAU
		var w := rng.randf_range(6.0, 9.0); var d := rng.randf_range(6.0, 8.0); var ht := rng.randf_range(4.0, 6.0)
		_box(h, Vector3(w, ht, d), Vector3(0, ht / 2, 0), wall)
		_box(h, Vector3(w + 0.1, 1.4, d + 0.1), Vector3(0, ht - 0.7, 0), timber)
		# Gable roof.
		var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES)
		var hw := w / 2 + 0.8; var hd := d / 2 + 0.6; var rh := d * 0.45
		var A := Vector3(-hw, ht, -hd); var B := Vector3(hw, ht, -hd); var C := Vector3(hw, ht, hd); var D := Vector3(-hw, ht, hd)
		var E := Vector3(-hw, ht + rh, 0); var F := Vector3(hw, ht + rh, 0)
		for tri in [[A, E, F], [A, F, B], [D, C, F], [D, F, E]]:
			var n: Vector3 = (tri[1] - tri[0]).cross(tri[2] - tri[0]).normalized()
			if n.y < 0: n = -n
			for v in tri: st.set_normal(n); st.add_vertex(v)
		var roof := MeshInstance3D.new(); roof.mesh = st.commit(); roof.material_override = Look.toon(roofs[i % roofs.size()], {"cull_off": true})
		h.add_child(roof)
		for wx in [-w / 4, w / 4]:
			_box(h, Vector3(1.1, 1.1, 0.1), Vector3(wx, ht * 0.45, d / 2 + 0.03), Look.toon(Color("5b8fb9")))

func _box(p: Node3D, s: Vector3, at: Vector3, m: Material) -> void:
	var mi := MeshInstance3D.new(); var b := BoxMesh.new(); b.size = s; mi.mesh = b; mi.material_override = m
	mi.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	p.add_child(mi); mi.position = at
