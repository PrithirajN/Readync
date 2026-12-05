## The room itself: floor, walls with the door and windows cut in, skirting, ceiling, window
## frames in six styles with glass, and a panelled door. Rebuilt whenever the plan changes.
class_name Room
extends Node3D

const T := 0.14 # wall thickness
const FLOORS := {"oak": "wood_floor", "worn": "wood_floor_worn", "old": "old_wood_floor", "tiles": "brown_floor_tiles"}

var l: Dictionary
var ceiling: Node3D
var walls := {} # wall -> Node3D (to hide the near wall in some views)
var windows := {} # id -> {"parts": [...], "open": bool}

func build(layout: Dictionary) -> void:
	l = layout
	for c in get_children(): c.free()
	walls.clear(); windows.clear()
	var r: Dictionary = l.room
	var w: float = r.w
	var d: float = r.d
	var h: float = r.h
	# Floor: real boards, metre-scaled.
	var fl := _box(Vector3(w + T * 2, 0.06, d + T * 2), Vector3(0, -0.03, 0), Tex.surface(FLOORS.get(r.get("floor", "oak"), "wood_floor"), Color(1, 0.97, 0.92), 2.2))
	_body(fl, 4)
	fl.set_meta("kind", "floor")
	# Ceiling: matt plaster, a touch warmer than white.
	ceiling = _box(Vector3(w + T * 2, 0.08, d + T * 2), Vector3(0, h + 0.04, 0), Tex.surface("painted_plaster_wall", Color("fbf3e6"), 2.5))
	ceiling.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_ON
	ceiling.set_meta("kind", "ceiling")
	for wall in ["N", "E", "S", "W"]:
		_wall(wall, r)
	_door()
	for win in l.windows: _window(win)

## One wall with its openings: full-height piers between openings, and the bits above and below.
func _wall(wall: String, r: Dictionary) -> void:
	var f := Layout.wall_frame(r, wall)
	var h: float = r.h
	var len: float = f.len
	var node := Node3D.new(); node.name = "Wall" + wall; add_child(node); walls[wall] = node
	var c := Layout.col(r.accentColor if r.get("accentWall", "") == wall else r.wallColor, Color("f4d7b0"))
	var mat := Tex.surface("painted_plaster_wall", c, 2.0, true, 0.82)
	var ops := []
	if l.door.wall == wall: ops.append({"a": l.door.at - l.door.width / 2.0, "b": l.door.at + l.door.width / 2.0, "lo": 0.0, "hi": float(l.door.height)})
	for win in l.windows:
		if win.wall == wall: ops.append({"a": win.at - win.width / 2.0, "b": win.at + win.width / 2.0, "lo": float(win.sill), "hi": float(win.sill + win.height)})
	ops.sort_custom(func(x, y): return x.a < y.a)
	var x := -T # include the corners
	var pieces := []
	for o in ops:
		if o.a > x: pieces.append([x, o.a, 0.0, h])
		if o.lo > 0.0: pieces.append([o.a, o.b, 0.0, o.lo])
		if o.hi < h: pieces.append([o.a, o.b, o.hi, h])
		x = maxf(x, o.b)
	if x < len + T: pieces.append([x, len + T, 0.0, h])
	var basis := Basis.looking_at(f.n, Vector3.UP, true) # +z into the room, +x... along or against the wall
	for p in pieces:
		var mid: float = (p[0] + p[1]) / 2.0
		var centre: Vector3 = f.a + f.dir * mid - f.n * (T / 2.0) + Vector3(0, (p[2] + p[3]) / 2.0, 0)
		var size := Vector3(p[1] - p[0], p[3] - p[2], T)
		var mi := MeshInstance3D.new(); var b := BoxMesh.new(); b.size = size; mi.mesh = b
		mi.material_override = mat
		node.add_child(mi)
		mi.transform = Transform3D(Basis(f.dir, Vector3.UP, f.dir.cross(Vector3.UP)), centre)
		_body(mi, 4)
		mi.set_meta("kind", "wall"); mi.set_meta("wall", wall)
	# Skirting board, broken at the door.
	var sk := Look.toon(Color("fffaf0"))
	var runs := [[0.0, len]]
	if l.door.wall == wall: runs = [[0.0, l.door.at - l.door.width / 2.0 - 0.06], [l.door.at + l.door.width / 2.0 + 0.06, len]]
	for run in runs:
		if run[1] - run[0] < 0.02: continue
		var mi := MeshInstance3D.new(); var b := BoxMesh.new(); b.size = Vector3(run[1] - run[0], 0.09, 0.018); mi.mesh = b; mi.material_override = sk
		node.add_child(mi)
		mi.transform = Transform3D(Basis(f.dir, Vector3.UP, f.dir.cross(Vector3.UP)), f.a + f.dir * ((run[0] + run[1]) / 2.0) + f.n * 0.009 + Vector3(0, 0.045, 0))
	# Cornice where the wall meets the ceiling.
	var co := MeshInstance3D.new(); var cb := BoxMesh.new(); cb.size = Vector3(len, 0.06, 0.04); co.mesh = cb; co.material_override = sk
	node.add_child(co)
	co.transform = Transform3D(Basis(f.dir, Vector3.UP, f.dir.cross(Vector3.UP)), f.a + f.dir * (len / 2.0) + f.n * 0.02 + Vector3(0, h - 0.03, 0))

## The door: casing, a panelled slab (four raised panels), a brass knob. Slightly open is cosier, so it's shut.
func _door() -> void:
	var dr: Dictionary = l.door
	var root := Node3D.new(); root.name = "Door"; add_child(root)
	root.transform = Layout.on_wall(l.room, dr.wall, dr.at, 0.0, 0.0)
	root.set_meta("kind", "door")
	var c := Layout.col(dr.color, Color("f7f1e4"))
	var paint := Tex.surface("painted_plaster_wall", c, 3.0, false, 0.9)
	var trim := Look.toon(Color("fffaf0"))
	var w: float = dr.width
	var h: float = dr.height
	# Casing (architrave) round the opening.
	for p in [[Vector3(0.07, h + 0.07, 0.03), Vector3(-w / 2 - 0.035, (h + 0.07) / 2, 0.015)], [Vector3(0.07, h + 0.07, 0.03), Vector3(w / 2 + 0.035, (h + 0.07) / 2, 0.015)], [Vector3(w + 0.14, 0.07, 0.03), Vector3(0, h + 0.035, 0.015)]]:
		_box(p[0], p[1], trim, root)
	# Jamb lining inside the opening.
	for s in [-1, 1]: _box(Vector3(0.02, h, T), Vector3(s * (w / 2 - 0.01), h / 2, -T / 2), trim, root)
	_box(Vector3(w, 0.02, T), Vector3(0, h - 0.01, -T / 2), trim, root)
	# Slab, set back in the opening.
	var slab := _box(Vector3(w - 0.04, h - 0.03, 0.04), Vector3(0, (h - 0.03) / 2, -0.05), paint, root)
	_body(slab, 8 | 4) # you can't walk out through the door either
	slab.set_meta("kind", "door")
	for py in [0.32, 0.72]:
		for px in [-1, 1]:
			var pw := (w - 0.04) * 0.34
			var ph := (h - 0.03) * (0.26 if py < 0.5 else 0.36)
			_box(Vector3(pw, ph, 0.012), Vector3(px * (w - 0.04) * 0.22, (h - 0.03) * py, -0.025), paint, root)
	var brass := Look.toon(Color("d9a441"), {"rim": 0.6})
	var knob := MeshInstance3D.new(); var sm := SphereMesh.new(); sm.radius = 0.028; sm.height = 0.056; knob.mesh = sm; knob.material_override = brass
	root.add_child(knob); knob.position = Vector3((w / 2 - 0.09) * (1 if dr.get("hinge", "left") == "left" else -1), 1.0, -0.015)

## A window: opening lining, sill, frame in its style, glass.
func _window(win: Dictionary) -> void:
	var root := Node3D.new(); root.name = "Window_" + String(win.id); add_child(root)
	root.transform = Layout.on_wall(l.room, win.wall, win.at, float(win.sill), 0.0)
	root.set_meta("kind", "window"); root.set_meta("id", win.id)
	var w: float = win.width
	var h: float = win.height
	var c := Layout.col(win.color, Color("fff8ea"))
	var fm := Look.toon(c, {"rim": 0.3})
	var trim := Look.toon(Color("fffaf0"))
	# Lining (the reveal) and sill.
	for s in [-1, 1]: _box(Vector3(0.02, h, T), Vector3(s * (w / 2 - 0.01), h / 2, -T / 2), trim, root)
	_box(Vector3(w, 0.02, T), Vector3(0, h - 0.01, -T / 2), trim, root)
	var sill := _box(Vector3(w + 0.16, 0.035, T + 0.08), Vector3(0, -0.0175, -T / 2 + 0.04), trim, root)
	_body(sill, 8); sill.set_meta("kind", "sill"); sill.set_meta("id", win.id)
	var z := -T * 0.55
	var bar := 0.045
	var style: String = win.get("style", "casement")
	# Outer frame.
	for p in [[Vector3(bar, h, 0.05), Vector3(-w / 2 + bar / 2, h / 2, z)], [Vector3(bar, h, 0.05), Vector3(w / 2 - bar / 2, h / 2, z)], [Vector3(w, bar, 0.05), Vector3(0, bar / 2, z)], [Vector3(w, bar, 0.05), Vector3(0, h - bar / 2, z)]]:
		_box(p[0], p[1], fm, root)
	# Opening parts (sashes): each a frame with its own glass, on a hinge or a slide.
	var parts := []
	match style:
		"casement", "french":
			var ph := h if style == "french" else h * 0.7
			for side in [-1, 1]:
				parts.append(_sash(root, Vector3(side * w / 2.0, 0, z), Vector2(w / 2.0, ph), -side, fm, bar, 2 if style == "french" else 1, "hinge"))
			if style == "casement":
				_box(Vector3(w, bar * 0.8, 0.05), Vector3(0, ph, z), fm, root)
				_glass(root, Vector2(w - bar * 2, h - ph - bar), Vector3(0, ph + (h - ph) / 2.0, z))
				_box(Vector3(bar * 0.5, h - ph, 0.03), Vector3(0, ph + (h - ph) / 2.0, z), fm, root)
		"sash":
			# Lower sash slides up behind the upper one.
			parts.append(_sash(root, Vector3(0, 0, z + 0.012), Vector2(w, h / 2.0 + bar / 2.0), 0, fm, bar, 2, "slide"))
			_box(Vector3(w, bar * 1.1, 0.03), Vector3(0, h / 2.0 + bar / 2.0, z - 0.02), fm, root)
			_glass(root, Vector2(w - bar * 2, h / 2.0 - bar), Vector3(0, h * 0.75, z - 0.02))
			for i in [1, 2]: _box(Vector3(bar * 0.5, h / 2.0, 0.02), Vector3(-w / 2 + w * i / 3.0, h * 0.75, z - 0.02), fm, root)
		"picture":
			_glass(root, Vector2(w - bar * 2, h - bar * 2), Vector3(0, h / 2, z))
		"arched":
			var r := w / 2.0
			var arc := _cut_panel(w, r, "arch", fm, c)
			root.add_child(arc); arc.position = Vector3(0, h - r, z + 0.01)
			_box(Vector3(w, bar * 0.8, 0.045), Vector3(0, h - r, z), fm, root)
			for a in [0.25, 0.5, 0.75]:
				var sp := MeshInstance3D.new(); var bm := BoxMesh.new(); bm.size = Vector3(bar * 0.5, r, 0.03); sp.mesh = bm; sp.material_override = fm
				root.add_child(sp)
				var ang: float = PI * a
				sp.position = Vector3(cos(ang) * r / 2, h - r + sin(ang) * r / 2, z); sp.rotation.z = ang - PI / 2
			var g := _glass(root, Vector2(w, r), Vector3(0, h - r / 2.0, z - 0.004))
			for side in [-1, 1]:
				parts.append(_sash(root, Vector3(side * w / 2.0, 0, z), Vector2(w / 2.0, h - r), -side, fm, bar, 1, "hinge"))
		"round":
			var ring := _cut_panel(w, h, "round", fm, c)
			root.add_child(ring); ring.position = Vector3(0, 0, z + 0.01)
			_box(Vector3(bar * 0.6, h, 0.03), Vector3(0, h / 2, z), fm, root)
			_box(Vector3(w, bar * 0.6, 0.03), Vector3(0, h / 2, z), fm, root)
			_glass(root, Vector2(w, h), Vector3(0, h / 2, z - 0.005))
	windows[win.id] = {"parts": parts, "open": false}
	set_window_open(String(win.id), bool(win.get("open", false)), false)
	# You can't walk out through the window, open or shut; tapping it offers to open it.
	var sb := StaticBody3D.new(); sb.collision_layer = 4; sb.collision_mask = 0
	var cs := CollisionShape3D.new(); var bs := BoxShape3D.new(); bs.size = Vector3(w, h, 0.06); cs.shape = bs
	sb.add_child(cs); root.add_child(sb); sb.position = Vector3(0, h / 2, z)
	var tag := Node3D.new(); root.add_child(tag); tag.set_meta("kind", "glass"); tag.set_meta("id", win.id)
	sb.set_meta("owner", tag)

## One opening part: a frame round its own glass, with glazing bars, pivoting on its outer edge
## ("hinge", opens outwards) or sliding up ("slide").
func _sash(root: Node3D, pivot: Vector3, size: Vector2, dir: int, fm: Material, bar: float, panes: int, kind: String) -> Dictionary:
	var hinge := Node3D.new(); root.add_child(hinge); hinge.position = pivot
	var frame := Node3D.new(); hinge.add_child(frame)
	var cx := dir * size.x / 2.0 # centre of the sash from its hinge
	var sw := size.x; var sh := size.y
	var t := bar * 0.8
	for p in [[Vector3(t, sh, 0.04), Vector3(cx - sw / 2 + t / 2, sh / 2, 0)], [Vector3(t, sh, 0.04), Vector3(cx + sw / 2 - t / 2, sh / 2, 0)], [Vector3(sw, t, 0.04), Vector3(cx, t / 2, 0)], [Vector3(sw, t, 0.04), Vector3(cx, sh - t / 2, 0)]]:
		_box(p[0], p[1], fm, frame)
	for i in range(1, panes):
		_box(Vector3(sw, t * 0.5, 0.025), Vector3(cx, sh * i / float(panes), 0), fm, frame)
	_glass(frame, Vector2(sw - t * 2, sh - t * 2), Vector3(cx, sh / 2, -0.004))
	if kind == "hinge":
		# A little brass handle on the meeting edge.
		var hd := MeshInstance3D.new(); var bm := BoxMesh.new(); bm.size = Vector3(0.015, 0.09, 0.03); hd.mesh = bm
		hd.material_override = Look.toon(Color("d9a441"), {"rim": 0.5}); frame.add_child(hd); hd.position = Vector3(cx + dir * (sw / 2 - t - 0.02), sh * 0.5, 0.03)
	return {"node": hinge, "kind": kind, "dir": dir, "h": sh}

func _glass(p: Node3D, size: Vector2, at: Vector3) -> MeshInstance3D:
	var g := MeshInstance3D.new(); var q := QuadMesh.new(); q.size = size; g.mesh = q
	var gm := ShaderMaterial.new(); gm.shader = load("res://shaders/glass.gdshader"); g.material_override = gm
	g.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	p.add_child(g); g.position = at
	return g

## Opens or shuts a window: casements swing out on their hinges, a sash slides up.
func set_window_open(id: String, open: bool, animate := true) -> void:
	var w: Dictionary = windows.get(id, {})
	if w.is_empty(): return
	w.open = open
	for part in w.parts:
		var n: Node3D = part.node
		var tw: Tween = null
		if animate: tw = create_tween().set_trans(Tween.TRANS_SINE).set_ease(Tween.EASE_IN_OUT)
		if part.kind == "hinge":
			var target := Vector3(0, deg_to_rad(-72.0) * -float(part.dir) if open else 0.0, 0)
			if tw: tw.tween_property(n, "rotation", target, 1.1)
			else: n.rotation = target
		else:
			var y: float = float(part.h) * 0.85 if open else 0.0
			if tw: tw.tween_property(n, "position:y", y, 1.0)
			else: n.position.y = y

func can_open(id: String) -> bool:
	return not (windows.get(id, {}).get("parts", []) as Array).is_empty()

func is_open(id: String) -> bool:
	return windows.get(id, {}).get("open", false)

## A flat frame piece: a rectangle with a curve cut out ("arch": the top of an arched window,
## w × w/2 minus a half circle; "round": the whole opening minus a circle), with depth.
func _cut_panel(w: float, h: float, kind: String, mat: Material, _c: Color) -> MeshInstance3D:
	var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES)
	var n := 40
	var r := (w / 2.0) if kind == "arch" else minf(w, h) / 2.0 * 0.96
	var cy := 0.0 if kind == "arch" else h / 2.0
	var a0 := 0.0
	var a1 := PI if kind == "arch" else TAU
	var dep := 0.04
	for i in n:
		var t0 := a0 + (a1 - a0) * i / n
		var t1 := a0 + (a1 - a0) * (i + 1) / n
		var i0 := Vector3(cos(t0) * r, cy + sin(t0) * r, 0)
		var i1 := Vector3(cos(t1) * r, cy + sin(t1) * r, 0)
		var o0 := _to_rect(t0, w, h, cy, kind)
		var o1 := _to_rect(t1, w, h, cy, kind)
		for zf in [0.0, -dep]:
			var nz := Vector3(0, 0, 1 if zf == 0.0 else -1)
			st.set_normal(nz)
			var z := Vector3(0, 0, zf)
			if zf == 0.0:
				st.add_vertex(i0 + z); st.add_vertex(o0 + z); st.add_vertex(o1 + z)
				st.add_vertex(i0 + z); st.add_vertex(o1 + z); st.add_vertex(i1 + z)
			else:
				st.add_vertex(i0 + z); st.add_vertex(o1 + z); st.add_vertex(o0 + z)
				st.add_vertex(i0 + z); st.add_vertex(i1 + z); st.add_vertex(o1 + z)
		# The inner curved edge.
		var nn := -Vector3(cos((t0 + t1) / 2), sin((t0 + t1) / 2), 0)
		st.set_normal(nn)
		st.add_vertex(i0); st.add_vertex(i1); st.add_vertex(i1 + Vector3(0, 0, -dep))
		st.add_vertex(i0); st.add_vertex(i1 + Vector3(0, 0, -dep)); st.add_vertex(i0 + Vector3(0, 0, -dep))
	var mi := MeshInstance3D.new(); mi.mesh = st.commit(); mi.material_override = mat
	return mi

func _to_rect(t: float, w: float, h: float, cy: float, kind: String) -> Vector3:
	var d := Vector2(cos(t), sin(t))
	var hw := w / 2.0
	var top := h if kind == "arch" else h / 2.0 # distance from centre to top edge
	var bottom := 0.0 if kind == "arch" else h / 2.0
	var k := INF
	if absf(d.x) > 1e-5: k = minf(k, hw / absf(d.x))
	if d.y > 1e-5: k = minf(k, top / d.y)
	if d.y < -1e-5: k = minf(k, bottom / -d.y)
	if kind == "arch" and absf(d.y) < 1e-5: k = hw
	var p := d * k
	return Vector3(p.x, cy + p.y, 0)

func set_ceiling(on: bool) -> void:
	if ceiling: ceiling.visible = on

func _box(size: Vector3, pos: Vector3, mat: Material, parent: Node = self) -> MeshInstance3D:
	var mi := MeshInstance3D.new(); var b := BoxMesh.new(); b.size = size; mi.mesh = b; mi.material_override = mat
	parent.add_child(mi); mi.position = pos
	return mi

## Collision for walking into and tapping on. layer: 4 walls/floor, 8 door/window bits.
func _body(mi: MeshInstance3D, layer: int) -> StaticBody3D:
	var sb := StaticBody3D.new(); sb.collision_layer = layer; sb.collision_mask = 0
	var cs := CollisionShape3D.new(); var bs := BoxShape3D.new(); bs.size = (mi.mesh as BoxMesh).size; cs.shape = bs
	sb.add_child(cs); mi.add_child(sb)
	sb.set_meta("owner", mi)
	return sb
