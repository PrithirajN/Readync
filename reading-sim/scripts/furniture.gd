## Builds each piece of furniture from the layout: the model (tinted), its collision, a lamp's
## light, and what it offers: somewhere to sit or lie, a top to put books on, shelves.
class_name Furniture
extends Node3D

signal changed

var l: Dictionary
var nodes := {} # id -> Node3D
var info := {} # id -> {"aabb", "comps", "top", "seat", ...}
var lights := {} # id -> OmniLight3D
var curtains := {} # window id -> curtain node
static var _models := {}

func build(layout: Dictionary) -> void:
	l = layout
	for c in get_children(): c.free()
	nodes.clear(); info.clear(); lights.clear(); curtains.clear()
	# Floor and wall things first, then things that stand on them.
	# Floor things first, then things on walls (which keep clear of tall furniture), then things
	# that stand on others.
	var later := []
	var walls := []
	for it in l.items:
		if it.has("on"): later.append(it)
		elif Catalog.TYPES.get(it.type, {}).get("place", "") == "wall": walls.append(it)
		else: _make(it)
	for it in walls: _make(it)
	for i in 3:
		var still := []
		for it in later:
			if nodes.has(it.on): _make(it)
			else: still.append(it)
		later = still

func rebuild_item(id: String) -> void:
	var it := Layout.item(l, id)
	if nodes.has(id): nodes[id].free(); nodes.erase(id); info.erase(id); lights.erase(id)
	if not it.is_empty(): _make(it)
	# Things standing on it follow.
	for o in l.items:
		if o.get("on", "") == id: rebuild_item(o.id)

func _make(it: Dictionary) -> void:
	var t: String = it.type
	if not Catalog.TYPES.has(t): return
	var spec: Dictionary = Catalog.TYPES[t]
	var root := Node3D.new(); root.name = String(it.id)
	add_child(root)
	nodes[it.id] = root
	var inf := {"type": t, "comps": []}
	info[it.id] = inf
	var model: Node3D
	match t:
		"billy":
			var b := Billy.build(it.get("variant", "80x202"), it.get("color", "white"))
			model = b.node; inf.comps = b.comps
		"floorlamp": model = _floorlamp(it)
		"rug": model = _rug(it)
		"curtains": model = _curtains(it)
		_:
			model = _model(t, int(it.get("model", 0)), it)
	if model == null: return
	root.add_child(model)
	var box := Look.aabb(model, model.transform)
	inf.aabb = box
	_place(root, it, box)
	if spec.has("seat"): inf.seat = spec.seat
	if spec.get("lie", false): inf.lie = true
	if spec.has("top") or t in ["sofa", "bed", "armchair", "ottoman"]:
		inf.top = box.end.y if float(spec.get("top", -1.0)) < 0.0 else float(spec.top)
		if t in ["sofa", "bed", "armchair"]: inf.top = float(spec.seat) + 0.02
	if t in ["floorlamp", "tablelamp", "ceilinglamp"]: _light(root, it, box)
	# Collision: solid for walking (floor things), and a pick box for everything.
	var solid: bool = spec.place == "floor" and t != "rug"
	var sb := StaticBody3D.new(); sb.collision_layer = (1 if solid else 0) | 2; sb.collision_mask = 0
	var cs := CollisionShape3D.new(); var bs := BoxShape3D.new()
	bs.size = Vector3(maxf(box.size.x, 0.06), maxf(box.size.y, 0.03), maxf(box.size.z, 0.06))
	cs.shape = bs; cs.position = box.get_center()
	sb.add_child(cs); root.add_child(sb)
	sb.set_meta("item", it.id)

func _model(t: String, i: int, it: Dictionary) -> Node3D:
	var p := Catalog.model_path(t, i)
	if p == "" or not ResourceLoader.exists(p): return null
	var ps: PackedScene = _models.get(p)
	if ps == null: ps = load(p); _models[p] = ps
	var n: Node3D = ps.instantiate()
	# The props kit is drawn a size up from life.
	if t == "cosy": n.scale = Vector3.ONE * 0.6
	var tm = Catalog.tint_match(t, i)
	if tm != null and it.has("color"): Look.apply(n, Layout.col(it.color), tm, 0.78)
	else: Look.apply(n)
	return n

func _place(root: Node3D, it: Dictionary, box: AABB) -> void:
	var spec: Dictionary = Catalog.TYPES[it.type]
	var room: Dictionary = l.room
	match spec.place:
		"wall":
			var at := _clear_on_wall(it, box)
			root.transform = Layout.on_wall(room, it.get("wall", "S"), at, float(it.get("y", 1.5)), 0.005)
		"ceiling":
			root.position = Vector3(float(it.get("x", 0.0)), float(room.h) - box.end.y, float(it.get("z", 0.0)))
			root.rotation.y = float(it.get("rot", 0.0))
		"window":
			pass # curtains place themselves
		_:
			if it.has("on") and nodes.has(it.on):
				var host: Node3D = nodes[it.on]
				var hi: Dictionary = info.get(it.on, {})
				var hb: AABB = hi.get("aabb", AABB())
				if it.type == "billy":
					root.transform = host.transform.translated_local(Vector3(0, hb.end.y, 0))
				else:
					var top: float = hi.get("top", hb.end.y)
					root.transform = host.transform.translated_local(Vector3(float(it.get("dx", 0.0)), top, float(it.get("dz", 0.0))))
					root.rotate_y(float(it.get("rot", 0.0)))
			else:
				root.position = Vector3(float(it.get("x", 0.0)), 0, float(it.get("z", 0.0)))
				root.rotation.y = float(it.get("rot", 0.0))

## A picture never hangs behind a bookcase: if furniture against that wall covers its spot, it
## slides along to the nearest clear stretch (only where it's drawn; your layout keeps its place).
func _clear_on_wall(it: Dictionary, box: AABB) -> float:
	var room: Dictionary = l.room
	var wall: String = it.get("wall", "S")
	var f := Layout.wall_frame(room, wall)
	var at := float(it.get("at", 1.0))
	var y := float(it.get("y", 1.5))
	var half := box.size.x / 2.0 + 0.04
	var lo := y + box.position.y
	var blocks := []
	for id in nodes:
		var n: Node3D = nodes[id]
		var inf: Dictionary = info.get(id, {})
		if not inf.has("aabb") or Catalog.TYPES.get(inf.type, {}).get("place", "") != "floor": continue
		var wb: AABB = n.global_transform * (inf.aabb as AABB)
		# Against this wall (within 45 cm) and reaching up to the picture.
		var rel_lo: float = (wb.position - f.a).dot(f.n); var rel_hi: float = (wb.end - f.a).dot(f.n)
		if minf(rel_lo, rel_hi) > 0.45 or wb.end.y < lo: continue
		var a0: float = (wb.position - f.a).dot(f.dir); var a1: float = (wb.end - f.a).dot(f.dir)
		blocks.append([minf(a0, a1), maxf(a0, a1)])
	var free := func(x: float) -> bool:
		if x - half < 0.05 or x + half > float(f.len) - 0.05: return false
		for b in blocks:
			if x + half > b[0] and x - half < b[1]: return false
		return true
	if free.call(at): return at
	for k in range(1, 120):
		for sgn in [1, -1]:
			var x: float = at + sgn * k * 0.05
			if free.call(x): return x
	return at

## A lamp's warm light; on by default after dark (main decides), or as you left it.
func _light(root: Node3D, it: Dictionary, box: AABB) -> void:
	var li := OmniLight3D.new()
	li.light_color = Color("ffcf8a")
	li.omni_range = 4.5 if it.type == "ceilinglamp" else 3.2
	li.light_energy = 1.0 if it.type == "ceilinglamp" else 0.8
	li.omni_attenuation = 1.4
	li.shadow_enabled = it.type != "ceilinglamp"
	var y := box.end.y * 0.82 if it.type != "ceilinglamp" else box.position.y + box.size.y * 0.25
	li.position = Vector3(box.get_center().x, y, box.get_center().z)
	root.add_child(li)
	lights[it.id] = li
	# The parts that glow: bulbs, flames, glass globes (by material name), and made shades.
	var glows := []
	for mi in Look._meshes(root):
		if mi.get_meta("glow", false): glows.append([mi, -1]); continue
		for s in mi.mesh.get_surface_count():
			var src: Material = mi.mesh.surface_get_material(s)
			var nm := String(src.resource_name).to_lower() if src else ""
			if "bulb" in nm or "light" in nm or "flame" in nm or "globe" in nm or "glass" in nm:
				var m: ShaderMaterial = (mi.get_surface_override_material(s) as ShaderMaterial).duplicate()
				mi.set_surface_override_material(s, m)
				glows.append([mi, s])
	li.set_meta("glows", glows)

func set_lamp(id: String, on: bool) -> void:
	var li: OmniLight3D = lights.get(id)
	if li == null: return
	li.visible = on
	for g in li.get_meta("glows", []):
		var mi: MeshInstance3D = g[0]
		if g[1] < 0: (mi.material_override as ShaderMaterial).set_shader_parameter("glow", 1.3 if on else 0.0)
		else: (mi.get_surface_override_material(g[1]) as ShaderMaterial).set_shader_parameter("emission", Color("ffd79a") if on else Color.BLACK)

## A floor lamp made here: weighted base, brass pole, pleated fabric shade that glows.
func _floorlamp(it: Dictionary) -> Node3D:
	var r := Node3D.new()
	var brass := Look.toon(Color("c89b4a"), {"rim": 0.5})
	var base := MeshInstance3D.new(); var cb := CylinderMesh.new(); cb.top_radius = 0.13; cb.bottom_radius = 0.16; cb.height = 0.03; base.mesh = cb; base.material_override = brass; r.add_child(base); base.position.y = 0.015
	var pole := MeshInstance3D.new(); var cp := CylinderMesh.new(); cp.top_radius = 0.012; cp.bottom_radius = 0.014; cp.height = 1.42; pole.mesh = cp; pole.material_override = brass; r.add_child(pole); pole.position.y = 0.74
	var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES)
	var n := 48
	for i in n:
		var a0 := TAU * i / n
		var a1 := TAU * (i + 1) / n
		var k0 := 1.0 + 0.04 * (1 if i % 2 == 0 else -1)
		var k1 := 1.0 + 0.04 * (1 if (i + 1) % 2 == 0 else -1)
		var t0 := Vector3(cos(a0) * 0.14 * k0, 0.3, sin(a0) * 0.14 * k0)
		var t1 := Vector3(cos(a1) * 0.14 * k1, 0.3, sin(a1) * 0.14 * k1)
		var b0 := Vector3(cos(a0) * 0.23 * k0, 0, sin(a0) * 0.23 * k0)
		var b1 := Vector3(cos(a1) * 0.23 * k1, 0, sin(a1) * 0.23 * k1)
		var nm := Vector3(cos((a0 + a1) / 2), 0.35, sin((a0 + a1) / 2)).normalized()
		st.set_normal(nm)
		st.add_vertex(b0); st.add_vertex(t1); st.add_vertex(t0)
		st.add_vertex(b0); st.add_vertex(b1); st.add_vertex(t1)
	var shade := MeshInstance3D.new(); shade.mesh = st.commit()
	var mat := ShaderMaterial.new(); mat.shader = load("res://shaders/shade.gdshader"); mat.set_shader_parameter("albedo", Layout.col(it.get("color", 0xffe08a)))
	shade.material_override = mat; shade.set_meta("glow", true)
	r.add_child(shade); shade.position.y = 1.3
	return r

## A rug made here: tufted fabric with a tinted pattern; round, rectangle or runner.
func _rug(it: Dictionary) -> Node3D:
	var v: String = it.get("variant", "round")
	var c := Layout.col(it.get("color", 0xc8a8f0))
	var o := {"world_uv": false, "uv_scale": Vector2(2, 2), "tint": c, "tint_amount": 0.7}
	var tex := Tex.get_map("quatrefoil_jacquard_fabric", "diff")
	if tex: o["albedo_tex"] = tex
	var nt := Tex.get_map("quatrefoil_jacquard_fabric", "nor_gl")
	if nt: o["normal_tex"] = nt
	var m := Look.toon(Color.WHITE, o)
	var mi := MeshInstance3D.new()
	if v == "round":
		var cm := CylinderMesh.new(); cm.top_radius = 0.8; cm.bottom_radius = 0.8; cm.height = 0.012; cm.radial_segments = 64; mi.mesh = cm
	else:
		var b := BoxMesh.new(); b.size = Vector3(2.0, 0.012, 1.4) if v == "rect" else Vector3(2.4, 0.012, 0.75); mi.mesh = b
	mi.material_override = m
	mi.position.y = 0.006
	mi.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	var r := Node3D.new(); r.add_child(mi)
	# A border in a deeper shade.
	var bm := Look.toon(c.darkened(0.3))
	var bd := MeshInstance3D.new()
	if v == "round":
		var tm := TorusMesh.new(); tm.inner_radius = 0.78; tm.outer_radius = 0.82; tm.rings = 64; bd.mesh = tm; bd.scale = Vector3(1, 0.25, 1)
	else:
		bd = null
	if bd: bd.material_override = bm; bd.position.y = 0.008; r.add_child(bd)
	return r

## Curtains made here: a brass pole with finials and rings, two full pleated panels with a heading
## tape and a weighted hem. Drawn back (gathered to the sides, tied) or drawn across; when the
## window is open they lift and sway in the breeze.
func _curtains(it: Dictionary) -> Node3D:
	var win: Dictionary = {}
	for w in l.windows: if w.id == it.get("window", ""): win = w
	if win.is_empty(): return null
	var r := Node3D.new()
	r.transform = Layout.on_wall(l.room, win.wall, win.at, 0.0, 0.0)
	var c := Layout.col(it.get("color", 0xf7a8c4))
	var o := {"tint": c, "tint_amount": 0.8, "uv_scale": Vector2(3, 3), "rim": 0.3, "cull_off": true, "vcol": true}
	var nt := Tex.get_map("fabric_pattern_07", "nor_gl")
	if nt: o["normal_tex"] = nt
	var w: float = win.width
	var top: float = float(win.sill) + float(win.height) + 0.2
	var bottom := maxf(0.02, float(win.sill) - 0.3) if float(win.sill) > 0.5 else 0.02
	var brass := Look.toon(Color("c89b4a"), {"rim": 0.6})
	var pole := w + 0.7
	var rod := MeshInstance3D.new(); var cy := CylinderMesh.new(); cy.top_radius = 0.014; cy.bottom_radius = 0.014; cy.height = pole; rod.mesh = cy
	rod.material_override = brass; rod.rotation.z = PI / 2; rod.position = Vector3(0, top, 0.11); r.add_child(rod)
	for sx in [-1, 1]:
		var fin := MeshInstance3D.new(); var sm := SphereMesh.new(); sm.radius = 0.035; sm.height = 0.07; fin.mesh = sm; fin.material_override = brass
		r.add_child(fin); fin.position = Vector3(sx * pole / 2.0, top, 0.11)
	var ph := top - bottom - 0.04
	var panels := []
	for s in [-1, 1]:
		var m := Look.toon(Color.WHITE, o)
		m.set_shader_parameter("wind_h", ph)
		var hold := Node3D.new(); r.add_child(hold)
		hold.position = Vector3(s * (w / 2.0 + 0.32), bottom, 0.11)
		var panel := MeshInstance3D.new(); panel.mesh = _pleats(w / 2.0 + 0.32, ph, 12, s)
		panel.material_override = m
		hold.add_child(panel)
		# Rings along the top.
		for i in 8:
			var ring := MeshInstance3D.new(); var tm := TorusMesh.new(); tm.inner_radius = 0.016; tm.outer_radius = 0.022; ring.mesh = tm
			ring.material_override = brass; ring.rotation.z = PI / 2
			hold.add_child(ring); ring.position = Vector3(-s * (w / 2.0 + 0.32) * i / 8.0, ph + 0.02, 0)
		panels.append({"hold": hold, "mesh": panel, "mat": m, "side": s})
	r.set_meta("panels", panels)
	r.set_meta("window", String(win.id))
	curtains[String(win.id)] = r
	set_curtains(String(win.id), bool(it.get("drawn", false)), false)
	return r

## Drawn across the window, or gathered back to the sides.
func set_curtains(window: String, drawn: bool, animate := true) -> void:
	var r: Node3D = curtains.get(window)
	if r == null: return
	r.set_meta("drawn", drawn)
	for p in r.get_meta("panels"):
		var hold: Node3D = p.hold
		var target := 1.0 if drawn else 0.32
		if animate: create_tween().set_trans(Tween.TRANS_SINE).tween_property(hold, "scale:x", target, 1.2)
		else: hold.scale.x = target

func curtains_drawn(window: String) -> bool:
	var r: Node3D = curtains.get(window)
	return r != null and bool(r.get_meta("drawn", false))

## The breeze through an open window (0 = still air).
func set_breeze(window: String, amount: float) -> void:
	var r: Node3D = curtains.get(window)
	if r == null: return
	for p in r.get_meta("panels"):
		var m: ShaderMaterial = p.mat
		var cur = m.get_shader_parameter("wind")
		create_tween().tween_method(func(v): m.set_shader_parameter("wind", v), 0.0 if cur == null else float(cur), amount, 1.5)

func _pleats(width: float, height: float, folds: int, side: int) -> ArrayMesh:
	# x runs from 0 (the outer end, at the pole's end) towards the middle of the window.
	var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES)
	var nx := folds * 6
	var ny := 14
	for j in ny:
		for i in nx:
			var q := []
			for p in [[i, j], [i + 1, j], [i + 1, j + 1], [i, j + 1]]:
				var u := float(p[0]) / nx
				var v := float(p[1]) / ny
				var x := -side * u * width
				var depth := 0.045 * (0.75 + 0.25 * v) # deeper folds at the top, where the tape gathers them
				var z := sin(u * folds * TAU) * depth
				var hem := 0.02 * (1.0 - smoothstep(0.0, 0.08, v)) # weighted hem curls in a touch
				var n := Vector3(-cos(u * folds * TAU) * 1.6 * -side, 0, 1).normalized()
				# Shade in the hollows of the folds, light on the crests.
				var ao := 0.72 + 0.28 * (sin(u * folds * TAU) * 0.5 + 0.5)
				q.append([Vector3(x, v * height, z + hem), Vector2(u * 2.0, v * 3.0), n, Color(ao, ao, ao)])
			for k in [0, 1, 2, 0, 2, 3]:
				st.set_color(q[k][3]); st.set_normal(q[k][2]); st.set_uv(q[k][1]); st.add_vertex(q[k][0])
	return st.commit()

## Where you sit on a piece, found from its shape (item space, front = +z): the seat's height,
## its front and back edges, the front of the backrest and how far it reclines. Cached per model.
static var _seats := {}
func seat_of(id: String) -> Dictionary:
	var it := Layout.item(l, id)
	var key := "%s|%s|%s" % [it.get("type", ""), it.get("model", 0), it.get("variant", "")]
	if _seats.has(key): return _seats[key]
	var root: Node3D = nodes.get(id)
	var inf: Dictionary = info.get(id, {})
	var box: AABB = inf.get("aabb", AABB())
	var cx := box.get_center().x
	var inner := box.size.x * (0.32 if box.size.x > 1.2 else 0.25)
	var bins := {}
	var ups := []
	var backs := []
	var inv := root.global_transform.affine_inverse()
	for mi in Look._meshes(root):
		var xf: Transform3D = inv * (mi as MeshInstance3D).global_transform
		var mesh: Mesh = mi.mesh
		for s in mesh.get_surface_count():
			var a: Array = mesh.surface_get_arrays(s)
			var vs: PackedVector3Array = a[Mesh.ARRAY_VERTEX]
			var idx = a[Mesh.ARRAY_INDEX]
			var n: int = idx.size() if idx != null and idx.size() > 0 else vs.size()
			var step := 3 * maxi(1, n / 3 / 6000) # sample big meshes
			for t in range(0, n - 2, step):
				var i0: int = idx[t] if idx != null and idx.size() > 0 else t
				var i1: int = idx[t + 1] if idx != null and idx.size() > 0 else t + 1
				var i2: int = idx[t + 2] if idx != null and idx.size() > 0 else t + 2
				var p0 := xf * vs[i0]; var p1 := xf * vs[i1]; var p2 := xf * vs[i2]
				var c := (p0 + p1 + p2) / 3.0
				if absf(c.x - cx) > inner: continue
				var nn := (p1 - p0).cross(p2 - p0)
				var area := nn.length() / 2.0
				if area < 1e-7: continue
				nn = nn / (area * 2.0)
				if absf(nn.y) > 0.75 and c.y > 0.22 and c.y < 0.85:
					var b := int(c.y / 0.02)
					bins[b] = float(bins.get(b, 0.0)) + area
					ups.append(c)
				elif absf(nn.y) < 0.6:
					backs.append(c)
	var best := -1; var ba := 0.0
	for b in bins:
		if bins[b] > ba: ba = bins[b]; best = b
	var res := {}
	if best < 0:
		res = {"y": float(Catalog.TYPES[it.type].get("seat", 0.45)), "z0": box.position.z, "z1": box.end.z, "back": box.position.z, "recline": 0.0}
	else:
		# The top of the cushion: the highest well-filled level near the biggest one.
		var y := (best + 0.5) * 0.02
		for b in bins:
			if b > best and b <= best + 4 and bins[b] > ba * 0.35: y = maxf(y, (b + 0.5) * 0.02)
		var z0 := INF; var z1 := -INF
		for c in ups:
			if absf(c.y - y) < 0.05: z0 = minf(z0, c.z); z1 = maxf(z1, c.z)
		var back := z0
		var lo_z := []; var hi_z := []
		for c in backs:
			if c.z < (z0 + z1) / 2.0 and c.y > y + 0.12 and c.y < y + 0.55:
				back = maxf(back, c.z)
				if c.y < y + 0.25: lo_z.append(c.z)
				elif c.y > y + 0.38: hi_z.append(c.z)
		var recline := 0.0
		if lo_z.size() > 3 and hi_z.size() > 3:
			lo_z.sort(); hi_z.sort()
			var dz: float = lo_z[lo_z.size() * 3 / 4] - hi_z[hi_z.size() * 3 / 4]
			recline = rad_to_deg(atan2(dz, 0.26))
		res = {"y": y, "z0": z0, "z1": z1, "back": back if back > z0 + 0.02 else z0, "recline": clampf(recline, 0.0, 30.0), "has_back": back > z0 + 0.02}
	_seats[key] = res
	return res
