## The reading sim. Loads your books and room, builds the world, and runs the four modes:
## Walk (be in the room), Plan (move things, from above), Furnish (add things), Me (your look).
extends Node3D

var data: Dictionary
var l: Dictionary
var env: Environment
var sun: DirectionalLight3D
var fill: DirectionalLight3D # daylight bouncing round the room (no shadows)
var outside: Outside
var beam: SunBeam
var room: Room
var fur: Furniture
var books: Books
var player: Player
var cam: Camera3D
var plan_cam: Camera3D
var ui: SimUI
var ink: MeshInstance3D
var mode := "walk"
var sel := "" # selected item in plan
var light_mode := "auto" # auto, day, evening, night
var read_start := 0
var read_page0 := 0
var open_book: Node3D
var reading_id := ""
var _goto = null # tap-to-walk target
var _goto_t := 0
var _route: Array = [] # corners on the way to _goto
var _then := Callable() # what to do on arriving (take a book, sit down…)
var _pinch := 0.0
var _touches := {}
var _drag := {}

func _ready() -> void:
	print("SIM start"); data = Bridge.data(); print("SIM data ", data.get("books", []).size())
	l = Layout.load_layout(data.get("cornerLayout"))
	_world()
	room = Room.new(); room.name = "Room"; add_child(room)
	fur = Furniture.new(); fur.name = "Furniture"; add_child(fur)
	books = Books.new(); books.name = "Books"; add_child(books)
	books.setup(l, fur, data.get("books", []))
	cam = Camera3D.new(); cam.fov = 68; cam.near = 0.05; cam.cull_mask = 0xFFFFF & ~2; add_child(cam); cam.current = true
	plan_cam = Camera3D.new(); plan_cam.projection = Camera3D.PROJECTION_ORTHOGONAL; add_child(plan_cam)
	_ink(cam)
	player = Player.new(); player.name = "You"; add_child(player)
	print("SIM avatar"); player.setup(l.avatar, cam)
	var you: Dictionary = l.you
	player.position = Vector3(float(you.get("x", 0.0)), 0, float(you.get("z", 0.0)))
	player.yaw = float(you.get("yaw", 0.0))
	player.state_changed.connect(_on_state)
	print("SIM room"); _rebuild(); print("SIM ui")
	ui = SimUI.new(); ui.name = "UI"; add_child(ui)
	ui.main = self
	ui.setup()
	_apply_light(); print("SIM ready")
	_unstick.call_deferred()
	# Arriving: look into the room rather than at the wall or the curtains in front of you.
	var c := -player.position; c.y = 0
	if c.length() > 0.3: player.yaw = atan2(-c.x, -c.z)
	if not Bridge.on_phone():
		add_child(load("res://scripts/shot.gd").new())
		_dev()

## If you'd start inside furniture (an old position, things moved), step to the nearest free floor.
func _unstick() -> void:
	await get_tree().physics_frame
	await get_tree().physics_frame
	var space := get_world_3d().direct_space_state
	var q := PhysicsShapeQueryParameters3D.new()
	var cap := CapsuleShape3D.new(); cap.radius = 0.32; cap.height = 1.6
	q.shape = cap; q.collision_mask = 1 | 4
	var hw := float(l.room.w) / 2.0 - 0.5 # never with your nose in the curtains
	var hd := float(l.room.d) / 2.0 - 0.5
	var start := player.global_position
	start.x = clampf(start.x, -hw, hw); start.z = clampf(start.z, -hd, hd) # never outside the room
	player.global_position = start
	for r in range(0, 16):
		for k in (1 if r == 0 else 12):
			var p := start + Vector3(cos(TAU * k / 12.0), 0, sin(TAU * k / 12.0)) * r * 0.2
			p.x = clampf(p.x, -hw, hw); p.z = clampf(p.z, -hd, hd)
			q.transform = Transform3D(Basis(), p + Vector3(0, 0.85, 0))
			var hits := space.intersect_shape(q, 1)
			if hits.is_empty():
				player.global_position = Vector3(p.x, 0, p.z)
				return

func _world() -> void:
	env = Environment.new()
	var sky := Sky.new(); var sm := ShaderMaterial.new(); sm.shader = load("res://shaders/sky.gdshader"); sky.sky_material = sm
	sky.radiance_size = Sky.RADIANCE_SIZE_32
	env.background_mode = Environment.BG_SKY; env.sky = sky
	env.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR
	env.reflected_light_source = Environment.REFLECTION_SOURCE_DISABLED
	# Clear, bright colour: a straight tone curve and a little extra saturation.
	env.tonemap_mode = Environment.TONE_MAPPER_LINEAR; env.tonemap_exposure = 1.0
	env.adjustment_enabled = true; env.adjustment_saturation = 1.32; env.adjustment_contrast = 1.06; env.adjustment_brightness = 1.03
	env.glow_enabled = true; env.glow_intensity = 0.3; env.glow_bloom = 0.04; env.glow_hdr_threshold = 1.05
	# Airy haze: far hills and mountains go pale and blue, as in the game.
	env.fog_enabled = true; env.fog_mode = Environment.FOG_MODE_DEPTH
	env.fog_depth_begin = 30.0; env.fog_depth_end = 520.0; env.fog_depth_curve = 1.4
	env.fog_sky_affect = 0.0
	var we := WorldEnvironment.new(); we.environment = env; add_child(we)
	sun = DirectionalLight3D.new(); sun.shadow_enabled = true; sun.directional_shadow_max_distance = 14.0
	sun.shadow_blur = 1.2; sun.directional_shadow_mode = DirectionalLight3D.SHADOW_ORTHOGONAL
	add_child(sun)
	fill = DirectionalLight3D.new(); fill.shadow_enabled = false; fill.rotation_degrees = Vector3(-38, 25, 0)
	fill.light_specular = 0.0
	add_child(fill)
	outside = Outside.new(); outside.name = "Outside"; add_child(outside)
	beam = SunBeam.new(); beam.name = "SunBeam"; add_child(beam)

## The ink and paper pass, on whichever camera is drawing.
func _ink(c: Camera3D) -> void:
	if OS.get_environment("SIM_NOINK") != "": return
	if ink and ink.get_parent(): ink.get_parent().remove_child(ink)
	if ink == null:
		ink = MeshInstance3D.new(); var q := QuadMesh.new(); q.size = Vector2(2, 2); ink.mesh = q
		var im := ShaderMaterial.new(); im.shader = load("res://shaders/ink.gdshader"); ink.material_override = im
		im.render_priority = -128 # first of the see-through things, so glass, sunbeams and labels draw over it
		ink.extra_cull_margin = 16384; ink.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
		ink.layers = 1 | 2
	c.add_child(ink); ink.position = Vector3(0, 0, -c.near - 0.01)

func _rebuild() -> void:
	var t0 := Time.get_ticks_msec()
	room.build(l)
	var t1 := Time.get_ticks_msec()
	if outside: outside.build(l.room)
	var t2 := Time.get_ticks_msec()
	fur.build(l)
	var t3 := Time.get_ticks_msec()
	_breezes()
	books.build()
	print("SIM build room %d outside %d furniture %d books %d ms" % [t1 - t0, t2 - t1, t3 - t2, Time.get_ticks_msec() - t3])
	_lamps()

## Daylight from the clock (or as chosen): sun angle and colour, sky, ambient, lamps.
## Daylight from the clock (or as chosen): the sun comes in through your first window, the sky
## and the haze change colour, lamps come on after dark.
func _apply_light() -> void:
	var t := Time.get_datetime_dict_from_system()
	var hour := float(t.hour) + float(t.minute) / 60.0
	var phase := light_mode
	if phase == "auto":
		phase = "day" if hour >= 7.0 and hour < 17.0 else ("evening" if hour >= 5.0 and hour < 19.5 else "night")
	var sky: ShaderMaterial = env.sky.sky_material
	var el := 34.0
	var yaw := clampf((hour - 12.0) * 6.0, -40.0, 40.0)
	match phase:
		"day":
			el = 36.0
			sun.light_color = Color(1.0, 0.95, 0.84); sun.light_energy = 1.7
			env.ambient_light_color = Color(0.88, 0.84, 1.0); env.ambient_light_energy = 0.95
			fill.light_color = Color(1.0, 0.93, 0.82); fill.light_energy = 0.6
			_sky(sky, Color("4f9cf0"), Color("bfe4ff"), Color("ffe3b8"), Color("ffffff"), Color("c9cdf5"), 0.45, 0.0)
			env.fog_light_color = Color("cfe3fa"); env.fog_density = 1.0
		"evening":
			el = 13.0; yaw = 35.0
			sun.light_color = Color(1.0, 0.66, 0.4); sun.light_energy = 1.5
			env.ambient_light_color = Color(0.78, 0.64, 0.92); env.ambient_light_energy = 0.5
			fill.light_color = Color(1.0, 0.76, 0.6); fill.light_energy = 0.35
			_sky(sky, Color("6a6fc9"), Color("ffb38a"), Color("ff8f6b"), Color("ffd2c2"), Color("b07fb8"), 0.5, 0.0)
			env.fog_light_color = Color("f2c3b3")
		_:
			el = 40.0
			sun.light_color = Color(0.6, 0.66, 1.0); sun.light_energy = 0.32
			env.ambient_light_color = Color(0.42, 0.4, 0.7); env.ambient_light_energy = 0.42
			fill.light_color = Color(0.6, 0.65, 1.0); fill.light_energy = 0.1
			_sky(sky, Color("141a3d"), Color("39406e"), Color("4b4f86"), Color("4a4f7a"), Color("2c3058"), 0.35, 1.0)
			env.fog_light_color = Color("3a4170")
	# Aim the sun in through the first window (from outside, falling to the floor).
	var n := Vector3(0, 0, 1)
	if not l.windows.is_empty(): n = Layout.wall_frame(l.room, l.windows[0].wall).n
	var d := (n * cos(deg_to_rad(el)) + Vector3.DOWN * sin(deg_to_rad(el))).rotated(Vector3.UP, deg_to_rad(yaw)).normalized()
	sun.global_transform = Transform3D(Basis.looking_at(d, Vector3.UP if absf(d.y) < 0.99 else Vector3.FORWARD), Vector3.ZERO)
	sky.set_shader_parameter("sun_dir", -d)
	set_meta("phase", phase)
	if beam: beam.build(l, d, phase)
	_lamps()

func _sky(m: ShaderMaterial, top: Color, hor: Color, glow: Color, cloud: Color, shade: Color, cover: float, stars: float) -> void:
	m.set_shader_parameter("top", top); m.set_shader_parameter("horizon", hor); m.set_shader_parameter("glow", glow)
	m.set_shader_parameter("cloud", cloud); m.set_shader_parameter("cloud_shade", shade)
	m.set_shader_parameter("cover", cover); m.set_shader_parameter("stars", stars)

func _breezes() -> void:
	for w in l.windows: if w.get("open", false): fur.set_breeze(String(w.id), 0.09)

func _lamps() -> void:
	var night := String(get_meta("phase", "day")) != "day"
	for id in fur.lights:
		var it := Layout.item(l, id)
		var on = it.get("lit")
		fur.set_lamp(id, night if on == null else bool(on))

func cycle_light() -> String:
	var order := ["auto", "day", "evening", "night"]
	light_mode = order[(order.find(light_mode) + 1) % order.size()]
	_apply_light()
	return light_mode

# --- modes -------------------------------------------------------------------------------------

func set_mode(m: String) -> void:
	if m == mode: return
	if mode == "walk" and player.state != "walk" and m != "walk": player.stand(_stand_spot())
	mode = m
	sel = ""
	room.set_ceiling(m in ["walk", "me", "books"])
	match m:
		"plan", "furnish":
			var r: Dictionary = l.room
			# Fit the room's width, and sit it in the space between the top bar and the sheet.
			var vs := get_viewport().get_visible_rect().size
			plan_cam.keep_aspect = Camera3D.KEEP_WIDTH
			plan_cam.size = maxf(float(r.w), float(r.d) * vs.x / 330.0) + 0.7
			var px := plan_cam.size / vs.x # metres per pixel
			var centre_y := 140.0 + 330.0 / 2.0
			plan_cam.global_transform = Transform3D(Basis.from_euler(Vector3(-PI / 2, 0, 0)), Vector3(0, 9, (vs.y / 2.0 - centre_y) * px))
			plan_cam.current = true
			_ink(plan_cam)
			player.set_third(true)
		"books":
			cam.current = true; _ink(cam)
			player.set_third(ui.third if ui else false)
		"me":
			cam.current = true; _ink(cam)
			# Look at yourself from the roomiest side.
			var best := Vector3.BACK
			var bd := 0.0
			for k in 16:
				var d := Vector3(sin(TAU * k / 16.0), 0, cos(TAU * k / 16.0))
				var o := player.global_position + Vector3(0, 1.2, 0)
				# Clear of furniture at knee and chest height (nothing between the camera and you).
				var dd := 4.0
				for hy in [0.5, 1.2]:
					var oo := player.global_position + Vector3(0, hy, 0) + d * 0.3
					var hit := get_world_3d().direct_space_state.intersect_ray(PhysicsRayQueryParameters3D.create(oo, oo + d * 4.0, 1))
					if not hit.is_empty(): dd = minf(dd, oo.distance_to(hit.position) + 0.3)
				# The room's own walls (windows are holes to a ray).
				var hw := float(l.room.w) / 2.0; var hd := float(l.room.d) / 2.0
				if absf(d.x) > 0.001: dd = minf(dd, ((hw if d.x > 0 else -hw) - o.x) / d.x)
				if absf(d.z) > 0.001: dd = minf(dd, ((hd if d.z > 0 else -hd) - o.z) / d.z)
				if dd > bd: bd = dd; best = d
			set_meta("me_dir", best); set_meta("me_dist", clampf(bd - 0.3, 1.6, 3.2))
			player.avatar.rotation.y = atan2(best.x, best.z) - player.rotation.y
			player.set_third(true)
		_:
			cam.current = true; _ink(cam)
			player.set_third(ui.third if ui else false)
	if ui: ui.on_mode(m)

func _stand_spot() -> Vector3:
	var it := Layout.item(l, player.seat_item)
	var n: Node3D = fur.nodes.get(player.seat_item)
	if n == null: return player.global_position
	var b: AABB = fur.info[player.seat_item].aabb
	var front := n.global_transform.basis.z.normalized()
	return n.global_position + front * (b.end.z + 0.4)

func _process(dt: float) -> void:
	if Bridge.on_phone(): _dev_poll(dt)
	if mode == "me":
		var a := player.avatar
		var h := player.avatar.height()
		var f: Vector3 = get_meta("me_dir", Vector3.BACK)
		# Full length, standing in the space above the sheet.
		var dist := float(get_meta("me_dist", 3.0))
		# You stand in the top half of the screen, above the sheet.
		cam.global_transform = Transform3D(Basis(), a.global_position + f * dist + Vector3(0, h * 0.7, 0)).looking_at(a.global_position + Vector3(0, h * 0.42 - dist * 0.14, 0))
	if _goto != null and mode == "walk" and player.state == "walk":
		# Next corner of the route round the furniture.
		while _route.size() > 1 and Vector2(_route[0].x - player.global_position.x, _route[0].z - player.global_position.z).length() < 0.25:
			_route.pop_front()
		var aim: Vector3 = _route[0] if not _route.is_empty() else _goto
		var d: Vector3 = aim - player.global_position; d.y = 0
		var left: Vector3 = _goto - player.global_position; left.y = 0
		var stuck := Time.get_ticks_msec() - _goto_t > 12000
		if (left.length() < 0.18 and _route.size() <= 1) or ui.stick_active() or stuck:
			_goto = null
			player.move = Vector2.ZERO if not ui.stick_active() else player.move
			if _then.is_valid() and not ui.stick_active():
				var cb := _then; _then = Callable(); cb.call()
			_then = Callable()
		else:
			# Turn to face where we're going, walk there.
			var want := atan2(-d.x, -d.z)
			player.yaw = lerp_angle(player.yaw, want, minf(1.0, dt * 4.0))
			var rel := Basis(Vector3.UP, -player.yaw) * d.normalized()
			player.move = Vector2(rel.x, rel.z) * clampf(left.length() * 2.0, 0.5, 0.85)
	if open_book:
		ui.reader_tick()
		# In first person, your eyes go to the page (you can still glance around by dragging).
		if not player.third and _touches.is_empty() and player.move.length() < 0.05:
			var d: Vector3 = open_book.global_position - player.eye_pos()
			var want_yaw := atan2(-d.x, -d.z)
			var want_pitch := atan2(d.y, Vector2(d.x, d.z).length())
			player.yaw = lerp_angle(player.yaw, want_yaw, minf(1.0, dt * 3.0))
			player.pitch = lerpf(player.pitch, want_pitch, minf(1.0, dt * 3.0))

# --- input -------------------------------------------------------------------------------------

func _unhandled_input(e: InputEvent) -> void:
	if e is InputEventScreenTouch:
		if e.pressed:
			_touches[e.index] = {"p": e.position, "start": e.position, "t": Time.get_ticks_msec(), "moved": false}
			if mode in ["plan", "furnish"] and _touches.size() == 1: _plan_down(e.position)
		else:
			var t = _touches.get(e.index)
			_touches.erase(e.index)
			if _touches.size() < 2: _pinch = 0.0
			if t and not t.moved and Time.get_ticks_msec() - t.t < 450: _tap(e.position)
			if mode in ["plan", "furnish"]: _plan_up()
	elif e is InputEventScreenDrag:
		var t = _touches.get(e.index)
		if t == null: return
		if (e.position - t.start).length() > 14: t.moved = true
		t.p = e.position
		if mode in ["plan", "furnish"]:
			if not _drag.is_empty(): _plan_drag(e.position)
			return
		# Two fingers: pinch to zoom.
		if _touches.size() >= 2:
			var ps := []
			for i in _touches: ps.append(_touches[i].p)
			var dd: float = (ps[0] - ps[1]).length()
			if _pinch > 0.0:
				var f := dd / _pinch
				if mode == "walk": player.zoom(f)
				elif mode == "me": set_meta("me_dist", clampf(float(get_meta("me_dist", 3.0)) / f, 1.0, 3.6))
				elif mode in ["plan", "furnish"]: plan_cam.size = clampf(plan_cam.size / f, 3.0, 16.0)
			_pinch = dd
			for i in _touches: _touches[i].moved = true
			return
		_pinch = 0.0
		if mode == "me":
			player.avatar.rotation.y += e.relative.x * 0.012
			return
		# Look around.
		var k := 0.0045 * 412.0 / get_viewport().get_visible_rect().size.x
		player.yaw -= e.relative.x * k * 1.15
		player.pitch -= e.relative.y * k
		_goto = null

func _ray(pos: Vector2, mask: int) -> Dictionary:
	var c := get_viewport().get_camera_3d()
	var from := c.project_ray_origin(pos)
	var to := from + c.project_ray_normal(pos) * 30.0
	var q := PhysicsRayQueryParameters3D.create(from, to, mask)
	return get_world_3d().direct_space_state.intersect_ray(q)

func _tap(pos: Vector2) -> void:
	if mode != "walk": return
	if open_book: return
	# Books first: they sit inside their bookcase's box, so look for one just behind what the
	# ray hits first.
	var hit := _ray(pos, 2 | 4 | 8)
	var bh := _ray(pos, 16)
	if not bh.is_empty():
		var c := get_viewport().get_camera_3d().global_position
		var near := c.distance_to(bh.position)
		if hit.is_empty() or near < c.distance_to(hit.position) + 0.4: hit = bh
	if hit.is_empty(): ui.actions("", []); return
	var col: Object = hit.collider
	var acts := []
	var title := ""
	if col.has_meta("book"):
		var id: String = col.get_meta("book")
		var b: Dictionary = books.by_id.get(id, {})
		title = String(b.get("title", "Book"))
		if books.held == "":
			acts.append(["Take it", func(): _go_then(books.nodes.get(id), func(): take_book(id))])
			acts.append(["Read it", func(): _go_then(books.nodes.get(id), func(): _take_and_read(id))])
		acts.append(["Open in Readync", func(): Bridge.open_book(id)])
	elif col.has_meta("item"):
		var id: String = col.get_meta("item")
		var it := Layout.item(l, id)
		var inf: Dictionary = fur.info.get(id, {})
		title = String(Catalog.TYPES[it.type].name)
		var hp: Vector3 = hit.position
		if inf.has("seat") and player.state == "walk": acts.append(["Sit down", func(): _go_then(fur.nodes[id], func(): sit_on(id, hp, false), true)])
		if inf.get("lie", false) and player.state == "walk": acts.append(["Lie down", func(): _go_then(fur.nodes[id], func(): sit_on(id, hp, true), true)])
		if player.state != "walk" and player.seat_item == id: acts.append(["Get up", func(): player.stand(_stand_spot())])
		if books.held != "":
			var hp2: Vector3 = hit.position
			if it.type == "billy": acts.append(["Put it on this shelf", func(): _go_then(fur.nodes[id], func(): put_on_shelf(id, hp2))])
			elif inf.has("top"): acts.append(["Put it down here", func(): _go_then(fur.nodes[id], func(): put_on_top(id, hp2))])
		if it.type == "curtains": _window_acts(String(it.get("window", "")), acts)
		if fur.lights.has(id):
			var on: bool = (fur.lights[id] as OmniLight3D).visible
			acts.append(["Light off" if on else "Light on", func(): lamp(id, not on)])
	elif col.has_meta("owner"):
		var mi: Node = col.get_meta("owner")
		var kind := String(mi.get_meta("kind", ""))
		if kind == "floor" and player.state == "walk":
			walk_to(hit.position); _then = Callable(); ui.actions("", []); return
		if kind == "door": title = "Door"; acts.append(["Back to Readync", func(): leave()])
		if kind in ["glass", "sill"]:
			var wid := String(mi.get_meta("id", ""))
			title = "Window"
			_window_acts(wid, acts)
	if books.held != "" and player.state != "walk" and acts.is_empty(): pass
	ui.actions(title, acts)

func _take_and_read(id: String) -> void:
	take_book(id)
	get_tree().create_timer(0.7).timeout.connect(start_reading)

## Plans a way there on a 15 cm grid of the floor, round furniture and walls (A*), then walks it.
func walk_to(spot: Vector3) -> void:
	_goto = Vector3(spot.x, 0, spot.z); _goto_t = Time.get_ticks_msec()
	_route = _plan_route(player.global_position, _goto)
	if not _route.is_empty(): _goto = _route[_route.size() - 1] # as near as the furniture lets you

const CELL := 0.15
func _plan_route(from: Vector3, to: Vector3) -> Array:
	var hw := float(l.room.w) / 2.0; var hd := float(l.room.d) / 2.0
	var g := AStarGrid2D.new()
	g.region = Rect2i(0, 0, int(ceil(hw * 2 / CELL)), int(ceil(hd * 2 / CELL)))
	g.cell_size = Vector2.ONE
	g.diagonal_mode = AStarGrid2D.DIAGONAL_MODE_ONLY_IF_NO_OBSTACLES
	g.update()
	var space := get_world_3d().direct_space_state
	var q := PhysicsShapeQueryParameters3D.new()
	var sh := CylinderShape3D.new(); sh.radius = 0.24; sh.height = 1.2
	q.shape = sh; q.collision_mask = 1 | 4
	var cell_of := func(p: Vector3) -> Vector2i:
		return Vector2i(clampi(int((p.x + hw) / CELL), 0, g.region.size.x - 1), clampi(int((p.z + hd) / CELL), 0, g.region.size.y - 1))
	var at := func(c: Vector2i) -> Vector3:
		return Vector3(-hw + (c.x + 0.5) * CELL, 0, -hd + (c.y + 0.5) * CELL)
	for x in g.region.size.x:
		for y in g.region.size.y:
			var c := Vector2i(x, y)
			q.transform = Transform3D(Basis(), at.call(c) + Vector3(0, 0.7, 0))
			if not space.intersect_shape(q, 1).is_empty(): g.set_point_solid(c, true)
	var a: Vector2i = cell_of.call(from); var b: Vector2i = cell_of.call(to)
	g.set_point_solid(a, false)
	if g.is_point_solid(b):
		# The nearest free cell to where you're going.
		var best := b; var bd := INF
		for x in g.region.size.x:
			for y in g.region.size.y:
				if not g.is_point_solid(Vector2i(x, y)):
					var dd := Vector2(x - b.x, y - b.y).length()
					if dd < bd: bd = dd; best = Vector2i(x, y)
		b = best
	var ids := g.get_id_path(a, b, true)
	var out := []
	for c in ids: out.append(at.call(c))
	if out.size() > 1: out.pop_front()
	# Keep only the corners: drop points in a straight line.
	var pts := []
	for i in out.size():
		if i > 0 and i < out.size() - 1:
			var d1: Vector3 = (out[i] - out[i - 1]).normalized(); var d2: Vector3 = (out[i + 1] - out[i]).normalized()
			if d1.dot(d2) > 0.99: continue
		pts.append(out[i])
	if not pts.is_empty(): pts[pts.size() - 1] = to if not g.is_point_solid(cell_of.call(to)) else pts[pts.size() - 1]
	if pts.is_empty(): pts.append(to)
	return pts

## Walks over to something first (unless you're already within reach), then does it.
## front: stop in front of a piece of furniture (to sit), rather than at the nearest point.
func _go_then(target: Node3D, cb: Callable, front := false) -> void:
	ui.actions("", [])
	if target == null or player.state != "walk": cb.call(); return
	var tp := target.global_position
	var here := player.global_position
	var spot: Vector3
	if front:
		var fz := target.global_transform.basis.z.normalized()
		var id := String(target.name)
		var b: AABB = fur.info.get(id, {}).get("aabb", AABB())
		spot = tp + fz * (b.end.z + 0.45)
	else:
		# For books on a shelf: in front of the bookcase, at arm's length.
		var host: Node3D = target.get_parent() if target.get_parent() is Node3D else target
		var fz := host.global_transform.basis.z.normalized()
		spot = Vector3(tp.x, 0, tp.z) + fz * 0.55
		if host == target: spot = here + (Vector3(tp.x, 0, tp.z) - here).normalized() * maxf(0.0, Vector3(tp.x, 0, tp.z).distance_to(here) - 0.6)
	spot.y = 0
	var hw := float(l.room.w) / 2.0 - 0.25; var hd := float(l.room.d) / 2.0 - 0.25
	spot.x = clampf(spot.x, -hw, hw); spot.z = clampf(spot.z, -hd, hd)
	if here.distance_to(spot) < 0.35 or (not front and Vector2(tp.x - here.x, tp.z - here.z).length() < 0.8):
		cb.call(); return
	walk_to(spot); _then = cb

func _window_acts(wid: String, acts: Array) -> void:
	if room.can_open(wid):
		var open := room.is_open(wid)
		acts.append(["Close the window" if open else "Open the window", func(): window_open(wid, not open)])
	if fur.curtains.has(wid):
		var drawn := fur.curtains_drawn(wid)
		acts.append(["Open the curtains" if drawn else "Draw the curtains", func(): curtains(wid, not drawn)])

func window_open(wid: String, open: bool) -> void:
	room.set_window_open(wid, open)
	fur.set_breeze(wid, 0.09 if open else 0.0)
	_win(wid)["open"] = open
	ui.actions("", [])
	Bridge.haptic("tick")
	Layout.save(l)

func curtains(wid: String, drawn: bool) -> void:
	fur.set_curtains(wid, drawn)
	for it in l.items: if it.type == "curtains" and it.get("window", "") == wid: it["drawn"] = drawn
	ui.actions("", [])
	Layout.save(l)

# --- sitting, books ----------------------------------------------------------------------------

## Sits (or lies) where the piece's own shape says: hips on the cushion, back against the
## backrest (leaning as far as it reclines), feet on the floor; lying along the long side with
## your head at the end you tapped nearer (on a bed, at the headboard).
func sit_on(id: String, at: Vector3, lie: bool) -> void:
	var n: Node3D = fur.nodes[id]
	var inf: Dictionary = fur.info[id]
	var box: AABB = inf.aabb
	var seat := fur.seat_of(id)
	var local := n.global_transform.affine_inverse() * at
	var k := player.avatar.height() / 1.78
	var sy: float = seat.y
	var t: Transform3D
	if lie:
		if box.size.z > box.size.x * 1.15:
			# A bed: lengthwise, head to the headboard (the back).
			var p := Vector3(box.get_center().x, sy - 0.04 * k, box.get_center().z + 0.15 * k)
			t = n.global_transform * Transform3D(Basis(), p)
		else:
			var along := 1.0 if local.x > box.get_center().x else -1.0
			var p := Vector3(box.get_center().x - along * 0.15 * k, sy - 0.04 * k, (float(seat.z0) + float(seat.z1)) / 2.0)
			t = n.global_transform * Transform3D(Basis(Vector3.UP, -along * PI / 2), p)
	else:
		var seats := int(Catalog.TYPES[inf.type].get("seats", 1))
		var x := box.get_center().x
		if seats > 1 or box.size.x > 1.2: x = clampf(local.x, box.position.x + 0.38, box.end.x - 0.38)
		# Hips 13 cm in front of the backrest (or a third of the way in, with no back).
		var hips_z: float = float(seat.back) + 0.13 if seat.get("has_back", false) else lerpf(float(seat.z0), float(seat.z1), 0.45)
		hips_z = clampf(hips_z, float(seat.z0) + 0.08, float(seat.z1) - 0.1)
		# The sitting animation has the hips 0.54 up and 0.33 behind the feet's root (1.78 m tall).
		var p := Vector3(x, sy - 0.44 * k, hips_z + 0.33 * k)
		t = n.global_transform * Transform3D(Basis(), p)
	_goto = null
	player.sit(id, t, lie, 8.0 + float(seat.get("recline", 0.0)) if not lie else 0.0, n.global_rotation.y)
	ui.actions("", [])

## Takes a book: you turn to it, reach out, and it's in your hand.
func take_book(id: String) -> void:
	var node: Node3D = books.nodes.get(id)
	if node and player.state == "walk":
		var d := node.global_position - player.global_position
		player.yaw = atan2(-d.x, -d.z)
		player.avatar.rotation.y = atan2(d.x, d.z)
		player.reach_out()
	books.take(id)
	var closed := _closed_book(id)
	get_tree().create_timer(0.45 if player.state == "walk" else 0.0).timeout.connect(func():
		player.hold_book(closed)
		Bridge.haptic("tick"))
	ui.actions("", [])
	ui.held(books.by_id.get(id, {}))
	l.books.erase(id)
	Layout.save(l)

func _closed_book(id: String) -> Node3D:
	var n := books.make_book(id)
	for c in n.get_children(): if c is StaticBody3D: c.free()
	return n

func put_on_shelf(id: String, at: Vector3) -> void:
	var n: Node3D = fur.nodes[id]
	var local := n.global_transform.affine_inverse() * at
	var comps: Array = fur.info[id].comps
	var best = null
	for c in comps:
		if local.y >= c.y - 0.02 and local.y <= c.top + 0.02: best = c
	if best == null: best = comps[0] if not comps.is_empty() else null
	if best == null: return
	var bid := books.held
	var s := books.size_of(bid)
	var x := clampf(local.x, best.x0 + s.x / 2.0, best.x1 - s.x / 2.0)
	# Nudge sideways off books already there.
	for _i in 30:
		var clash := false
		for o in books.nodes:
			var on: Node3D = books.nodes[o]
			if on.get_meta("host", "") != id or absf(on.position.y - best.y) > 0.02: continue
			var ow := books.size_of(o).x
			if absf(on.position.x - x) < (ow + s.x) / 2.0:
				x = on.position.x + (ow + s.x) / 2.0 + 0.001 if x >= on.position.x else on.position.x - (ow + s.x) / 2.0 - 0.001
				clash = true
		if not clash: break
	x = clampf(x, best.x0 + s.x / 2.0, best.x1 - s.x / 2.0)
	_place(id, Vector3(x, best.y, best.z + best.depth - s.z / 2.0 - 0.012), 0.0, false)

func put_on_top(id: String, at: Vector3) -> void:
	var n: Node3D = fur.nodes[id]
	var local := n.global_transform.affine_inverse() * at
	var top: float = fur.info[id].top
	var s := books.size_of(books.held)
	local.y = books.stack_top(id, Vector3(local.x, top, local.z)) + s.x / 2.0
	_place(id, local, randf_range(-0.4, 0.4), true)

func _place(host: String, local: Vector3, yaw: float, lie: bool) -> void:
	if open_book: stop_reading()
	player.reach_out()
	player.drop_book()
	books.put(host, local, yaw, lie)
	ui.held({})
	ui.actions("", [])
	Bridge.haptic("tick")
	Layout.save(l)

## Set a book aside (off the shelves, still in Readync) or put it back.
func toggle_hidden(id: String) -> void:
	var h: Array = l.hidden
	if id in h: h.erase(id)
	else:
		h.append(id)
		l.books.erase(id)
		if books.held == id: player.drop_book(); books.held = ""; ui.held({})
	books.build()
	Layout.save(l)

func lamp(id: String, on: bool) -> void:
	var it := Layout.item(l, id)
	it["lit"] = on
	fur.set_lamp(id, on)
	ui.actions("", [])
	Layout.save(l)

# --- reading -----------------------------------------------------------------------------------

## Opens the book in your hands: both hands come to it, your head tips down, and in first
## person you look at the pages. Standing, sitting or lying; you can walk while you read.
func start_reading() -> void:
	var id := books.held
	if id == "": return
	var b: Dictionary = books.by_id.get(id, {})
	reading_id = id
	read_start = Time.get_ticks_msec()
	read_page0 = int(b.get("page", 0)) if b.get("page") != null else 0
	open_book = OpenBook.make(b, books.size_of(id), Books.cover(String(b.get("cover", ""))))
	player.set_reading(true, open_book)
	for mi in Look._meshes(open_book): mi.layers = 1 | 2
	player.pitch = -0.55 if player.state != "lie" else 0.35
	ui.reader(b)

func turn_page(dir := 1) -> void:
	if open_book: (open_book as OpenBook).flip(dir)
	var b: Dictionary = books.by_id.get(reading_id, {})
	var pages := int(b.get("pages", 0)) if b.get("pages") != null else 0
	var p := int(b.get("page", 0)) if b.get("page") != null else 0
	b["page"] = clampi(p + dir * 2, 0, pages if pages > 0 else 99999)
	if pages > 0: b["percent"] = float(b.page) / pages * 100.0
	Bridge.haptic("page")

func stop_reading(log := true) -> void:
	if open_book == null: return
	var b: Dictionary = books.by_id.get(reading_id, {})
	var mins := int(round((Time.get_ticks_msec() - read_start) / 60000.0))
	if log and mins >= 1: Bridge.log_session(reading_id, mins, read_page0, int(b.get("page", read_page0)))
	player.set_reading(false, null)
	open_book.queue_free(); open_book = null
	reading_id = ""
	player.pitch = -0.12
	ui.reader_done(mins)

func leave() -> void:
	if open_book: stop_reading()
	l.you = {"x": snappedf(player.position.x, 0.01), "z": snappedf(player.position.z, 0.01), "yaw": snappedf(player.yaw, 0.01)}
	Layout.save(l, true)
	Bridge.close()

func _notification(what: int) -> void:
	if what == NOTIFICATION_WM_GO_BACK_REQUEST:
		if open_book: stop_reading()
		elif mode != "walk": set_mode("walk")
		else: leave()
	elif what == NOTIFICATION_APPLICATION_PAUSED or what == NOTIFICATION_WM_CLOSE_REQUEST:
		l.you = {"x": snappedf(player.position.x, 0.01), "z": snappedf(player.position.z, 0.01), "yaw": snappedf(player.yaw, 0.01)}
		Layout.save(l, true)

func save_avatar(look: Dictionary) -> void:
	l.avatar = look
	player.set_look(look)
	Layout.save(l)

func _on_state() -> void:
	if ui: ui.on_state()

# --- plan --------------------------------------------------------------------------------------

func _plan_down(pos: Vector2) -> void:
	_drag = {}
	var hit := _ray(pos, 2 | 8)
	if hit.is_empty():
		select("")
		return
	var col: Object = hit.collider
	if col.has_meta("item"):
		var id: String = col.get_meta("item")
		var it := Layout.item(l, id)
		if it.has("on") and it.type == "billy": id = it.on; it = Layout.item(l, id)
		select(id)
		var n: Node3D = fur.nodes[id]
		_drag = {"id": id, "off": n.global_position - _floor_at(pos), "start": pos}
	elif col.has_meta("owner"):
		var mi: Node3D = col.get_meta("owner")
		var kind := String(mi.get_meta("kind", ""))
		if kind == "door": select("door"); _drag = {"id": "door", "start": pos}
		elif kind == "sill": select("win:" + String(mi.get_meta("id"))); _drag = {"id": "win:" + String(mi.get_meta("id")), "start": pos}
		else: select("")

func _floor_at(pos: Vector2) -> Vector3:
	var c := get_viewport().get_camera_3d()
	var o := c.project_ray_origin(pos); var d := c.project_ray_normal(pos)
	var p = Plane(Vector3.UP, 0.0).intersects_ray(o, d)
	return p if p != null else Vector3.ZERO

func _plan_drag(pos: Vector2) -> void:
	var id: String = _drag.id
	var p := _floor_at(pos)
	var r: Dictionary = l.room
	if id == "door" or id.begins_with("win:"):
		var o: Dictionary = l.door if id == "door" else _win(id.substr(4))
		var near := _nearest_wall(p)
		var f := Layout.wall_frame(r, near.wall)
		var half: float = float(o.width) / 2.0 + 0.1
		o.wall = near.wall
		o.at = snappedf(clampf(near.at, half, float(f.len) - half), 0.05)
		_rebuild(); return
	var it := Layout.item(l, id)
	var spec: Dictionary = Catalog.TYPES[it.type]
	if spec.place == "wall":
		var near := _nearest_wall(p)
		it.wall = near.wall; it.at = snappedf(near.at, 0.05)
		fur.rebuild_item(id); return
	if spec.place == "window" or it.has("on"): return
	var q: Vector3 = p + _drag.get("off", Vector3.ZERO)
	var hw: float = float(r.w) / 2.0
	var hd: float = float(r.d) / 2.0
	q.x = clampf(snappedf(q.x, 0.05), -hw + 0.1, hw - 0.1)
	q.z = clampf(snappedf(q.z, 0.05), -hd + 0.1, hd - 0.1)
	# Bookcases (and other tall things) snap their backs to a wall when close.
	if it.type in ["billy", "cabinet", "tallclock"]:
		var b: AABB = fur.info[id].aabb
		var dd: float = b.size.z / 2.0
		var walls := {"N": absf(q.z + hd), "S": absf(hd - q.z), "W": absf(q.x + hw), "E": absf(hw - q.x)}
		var best := "N"
		for w in walls: if walls[w] < walls[best]: best = w
		if walls[best] < 0.45:
			match best:
				"N": q.z = -hd + dd; it.rot = 0.0
				"S": q.z = hd - dd; it.rot = PI
				"W": q.x = -hw + dd; it.rot = PI / 2
				"E": q.x = hw - dd; it.rot = -PI / 2
	# Pieces don't go through each other: a spot that would overlap another piece is skipped.
	var cur := Vector3(float(it.get("x", 0.0)), 0, float(it.get("z", 0.0)))
	# Skip a step that runs into a piece it wasn't already touching.
	var now_hits := _hits(id, cur, float(it.get("rot", 0.0)))
	for h in _hits(id, q, float(it.get("rot", 0.0))):
		if not (h in now_hits): return
	it.x = q.x; it.z = q.z
	var n: Node3D = fur.nodes[id]
	n.position = Vector3(q.x, n.position.y, q.z)
	n.rotation.y = float(it.get("rot", 0.0))
	_drag["moved"] = true

## Does this piece, put here, overlap another standing piece (rugs don't count)?
func _overlaps(id: String, at: Vector3, rot: float) -> bool:
	return not _hits(id, at, rot).is_empty()

func _hits(id: String, at: Vector3, rot: float) -> Array:
	var out := []
	var mine: AABB = fur.info[id].aabb
	var me := _footprint(mine, at, rot).grow(-0.04)
	for o in l.items:
		if o.id == id or o.has("on") or o.type in ["rug", "curtains", "ceilinglamp"]: continue
		if Catalog.TYPES.get(o.type, {}).get("place", "") != "floor": continue
		if not fur.info.has(o.id): continue
		var ob := _footprint(fur.info[o.id].aabb, Vector3(float(o.get("x", 0.0)), 0, float(o.get("z", 0.0))), float(o.get("rot", 0.0)))
		if me.intersects(ob): out.append(o.id)
	return out

func _footprint(b: AABB, at: Vector3, rot: float) -> Rect2:
	var xf := Transform3D(Basis(Vector3.UP, rot), at)
	var w := xf * b
	return Rect2(w.position.x, w.position.z, w.size.x, w.size.z)

func _plan_up() -> void:
	if _drag.get("moved", false):
		var id: String = _drag.id
		fur.rebuild_item(id)
		books.build()
		_lamps()
	if not _drag.is_empty(): Layout.save(l)
	_drag = {}

func _nearest_wall(p: Vector3) -> Dictionary:
	var r: Dictionary = l.room
	var hw: float = float(r.w) / 2.0
	var hd: float = float(r.d) / 2.0
	var c := {"N": absf(p.z + hd), "S": absf(hd - p.z), "W": absf(p.x + hw), "E": absf(hw - p.x)}
	var w := "N"
	for k in c: if c[k] < c[w]: w = k
	var at := (p.x + hw) if w in ["N", "S"] else (p.z + hd)
	return {"wall": w, "at": at}

func _win(id: String) -> Dictionary:
	for w in l.windows: if w.id == id: return w
	return {}

func select(id: String) -> void:
	sel = id
	ui.selected(id)

## Edits from the plan's panel. Each saves and redraws what changed.
func edit(what: String, v = null) -> void:
	var r: Dictionary = l.room
	match what:
		"rotate":
			var it := Layout.item(l, sel); it.rot = wrapf(float(it.get("rot", 0.0)) + float(v) * PI / 4.0, -PI, PI)
			fur.rebuild_item(sel)
		"model":
			var it := Layout.item(l, sel)
			var n := Catalog.model_count(it.type)
			if n > 1: it.model = (int(it.get("model", 0)) + int(v) + n) % n
			fur.rebuild_item(sel)
		"variant":
			var it := Layout.item(l, sel)
			var vs: Array = Catalog.BILLY.keys().filter(func(k): return not Catalog.BILLY[k].get("ext", false)) if it.type == "billy" else Catalog.TYPES[it.type].get("variants", [])
			if vs.size() > 1: it.variant = vs[(vs.find(it.get("variant", vs[0])) + 1) % vs.size()]
			fur.rebuild_item(sel)
		"color":
			var it := Layout.item(l, sel); it.color = v
			for o in l.items: if it.type == "billy" and o.get("on", "") == sel: o.color = v
			fur.rebuild_item(sel)
		"extension":
			var it := Layout.item(l, sel)
			var on := ""
			for o in l.items: if o.get("on", "") == sel and o.type == "billy": on = o.id
			if on != "": l.items.erase(Layout.item(l, on))
			elif String(it.get("variant", "")).ends_with("202"):
				l.items.append({"id": Layout.new_id("b"), "type": "billy", "variant": "ext80" if String(it.variant).begins_with("80") else "ext40", "color": it.get("color", "white"), "on": sel})
			fur.rebuild_item(sel)
		"delete":
			var gone := [sel]
			for o in l.items: if o.get("on", "") == sel: gone.append(o.id)
			l.items = l.items.filter(func(o): return not (o.id in gone))
			select("")
			fur.build(l)
		"width": r.w = clampf(float(r.w) + float(v), 2.6, 7.0); _fit(); _rebuild()
		"depth": r.d = clampf(float(r.d) + float(v), 2.6, 7.0); _fit(); _rebuild()
		"floor":
			var ks := Room.FLOORS.keys(); r.floor = ks[(ks.find(r.get("floor", "oak")) + 1) % ks.size()]; room.build(l)
		"wall": r.wallColor = v; room.build(l)
		"accent": r.accentColor = v; room.build(l)
		"window_style":
			var w := _win(sel.substr(4))
			w.style = Layout.WINDOW_STYLES[(Layout.WINDOW_STYLES.find(w.get("style", "casement")) + 1) % Layout.WINDOW_STYLES.size()]
			if w.style == "round": w.width = minf(float(w.width), 1.0); w.height = w.width
			elif w.style == "french": w.sill = 0.05; w.height = 2.05
			elif float(w.sill) < 0.3: w.sill = 0.82; w.height = 1.35
			room.build(l); fur.build(l)
		"window_size":
			var w := _win(sel.substr(4)); w.width = clampf(float(w.width) + float(v), 0.6, 2.4)
			if w.style == "round": w.height = w.width
			room.build(l); fur.build(l)
		"add_window":
			var used: Array = l.windows.map(func(w): return w.wall)
			var wall := "S"
			for c in ["E", "S", "N", "W"]: if not (c in used) and l.door.wall != c: wall = c; break
			var f := Layout.wall_frame(r, wall)
			l.windows.append({"id": Layout.new_id("w"), "wall": wall, "at": float(f.len) / 2.0, "width": 1.1, "height": 1.35, "sill": 0.82, "style": "casement", "color": 0xfff8ea})
			room.build(l)
		"remove_window":
			var w := _win(sel.substr(4))
			l.windows.erase(w)
			l.items = l.items.filter(func(o): return o.get("window", "") != w.id)
			select(""); room.build(l); fur.build(l)
		"door_hinge": l.door.hinge = "right" if l.door.get("hinge", "left") == "left" else "left"; room.build(l)
		"door_color": l.door.color = v; room.build(l)
		"window_color": var w := _win(sel.substr(4)); w.color = v; room.build(l)
	books.build()
	_lamps()
	Layout.save(l)
	ui.selected(sel)

## After resizing: keep everything inside.
func _fit() -> void:
	var r: Dictionary = l.room
	var hw: float = float(r.w) / 2.0 - 0.15
	var hd: float = float(r.d) / 2.0 - 0.15
	for it in l.items:
		if it.has("x"): it.x = clampf(float(it.x), -hw, hw)
		if it.has("z"): it.z = clampf(float(it.z), -hd, hd)
		if it.has("at"):
			var f := Layout.wall_frame(r, it.get("wall", "S")); it.at = clampf(float(it.at), 0.3, float(f.len) - 0.3)
	for o in [l.door] + l.windows:
		var f := Layout.wall_frame(r, o.wall)
		o.at = clampf(float(o.at), float(o.width) / 2.0 + 0.1, float(f.len) - float(o.width) / 2.0 - 0.1)
	player.position.x = clampf(player.position.x, -hw, hw); player.position.z = clampf(player.position.z, -hd, hd)

## Adds a new thing from the Furnish sheet, in the middle of the room (or on the nearest table).
func add_item(type: String) -> void:
	var spec: Dictionary = Catalog.TYPES[type]
	var it := {"id": Layout.new_id(type.substr(0, 2)), "type": type, "rot": 0.0, "model": 0}
	match spec.place:
		"wall": it.wall = "S"; it.at = float(l.room.w) / 2.0; it.y = 1.5
		"window":
			if l.windows.is_empty(): return
			it.window = l.windows[0].id; it.color = 0xf7a8c4
		"on":
			var host := ""
			for o in l.items: if fur.info.get(o.id, {}).has("top") and o.type in ["coffeetable", "sidetable", "desk", "cabinet"]: host = o.id
			if host == "": for o in l.items: if fur.info.get(o.id, {}).has("top"): host = o.id
			if host == "": return
			it.on = host; it.dx = randf_range(-0.15, 0.15); it.dz = randf_range(-0.1, 0.1)
		"ceiling": it.x = 0.0; it.z = 0.0
		_: it.x = 0.0; it.z = 0.0
	if type == "billy": it.variant = "80x202"; it.color = "white"
	if type == "rug": it.variant = "round"
	if spec.has("models") and Catalog.tint_match(type, 0) != null or type in ["rug", "curtains", "floorlamp"]:
		it.color = Catalog.PASTELS[randi() % Catalog.PASTELS.size()]
	l.items.append(it)
	fur.build(l)
	books.build()
	_lamps()
	Layout.save(l)
	if mode != "plan": set_mode("plan")
	select(it.id)

# --- dev: a scripted look for desktop screenshots ------------------------------------------------

func _dev() -> void:
	var s := OS.get_environment("SIM_DEV")
	if s == "": return
	await get_tree().process_frame
	await get_tree().process_frame
	await _run(s)

## Testing on the phone: commands pushed by adb into the app's own external folder
## (Android/data/<app>/files/sim-dev.txt) run once; a status line goes to the log every 3 s.
## Nothing happens when the file isn't there.
const DEV_FILE := "/storage/emulated/0/Android/data/io.github.prithirajn.trackersync/files/sim-dev.txt"
var _dev_stamp := 0
var _dev_t := 0.0
func _dev_poll(dt: float) -> void:
	_dev_t += dt
	if _dev_t < 1.0: return
	_dev_t = 0.0
	if Engine.get_process_frames() % 3 == 0:
		print("SIMST pos=%s yaw=%.2f state=%s mode=%s held=%s reading=%s fps=%d third=%s" % [player.global_position.snapped(Vector3.ONE * 0.01), player.yaw, player.state, mode, books.held, reading_id, Engine.get_frames_per_second(), player.third])
	if not FileAccess.file_exists(DEV_FILE): return
	var m := FileAccess.get_modified_time(DEV_FILE)
	if m == _dev_stamp: return
	_dev_stamp = m
	var t := FileAccess.get_file_as_string(DEV_FILE).strip_edges()
	print("SIMDEV ", t)
	if t != "": _run(t)

func _run(s: String) -> void:
	for cmd in s.split(";"):
		var a := cmd.strip_edges().split(" ")
		match a[0]:
			"mode": set_mode(a[1])
			"pos": player.position = Vector3(float(a[1]), 0, float(a[2])); player.yaw = float(a[3]); player.pitch = float(a[4]) if a.size() > 4 else -0.1; _unstick()
			"third": ui.third = true; player.set_third(true)
			"light": light_mode = a[1]; _apply_light()
			"sit": sit_on(a[1], fur.nodes[a[1]].global_position, false)
			"lie": sit_on(a[1], fur.nodes[a[1]].global_position + Vector3(0.3, 0, 0), true)
			"take": take_book(books.nodes.keys()[int(a[1])])
			"read": start_reading()
			"sel": select(a[1])
			"look": var lk := Avatar.clean(l.avatar); lk[a[1]] = (a[2] if a[1] in ["body", "hair"] else int(a[2])); save_avatar(lk)
			"move": player.move = Vector2(float(a[1]), float(a[2]))
			"open": window_open(a[1], true)
			"draw": curtains(a[1], true)
			"hold": player.avatar.hold(a[1], float(a[2]))
			"cam": set_process(false); player.set_physics_process(false); player.set_third(true); cam.global_transform = Transform3D(Basis(), Vector3(float(a[1]), float(a[2]), float(a[3]))).looking_at(Vector3(float(a[4]), float(a[5]), float(a[6])))
			"dump":
				for it in l.items: print("SIMIT ", JSON.stringify(it))
				print("SIMIT windows ", JSON.stringify(l.windows), " room ", JSON.stringify(l.room), " avatar ", JSON.stringify(l.avatar))
			"tapbook":
				var bn: Node3D = books.nodes[books.nodes.keys()[int(a[1])]]
				var bp := bn.global_position + Vector3(0, 0.1, 0)
				print("SIMDEV book at ", bp, " screen ", get_viewport().get_camera_3d().unproject_position(bp))
				_tap(get_viewport().get_camera_3d().unproject_position(bp))
			"act": ui.press(int(a[1]))
			"ov": print("SIMDEV overlaps ", _overlaps(a[1], Vector3(float(a[2]), 0, float(a[3])), float(Layout.item(l, a[1]).get("rot", 0.0))), " fp ", _footprint(fur.info[a[1]].aabb, Vector3(float(a[2]), 0, float(a[3])), 0.0), " sofa ", _footprint(fur.info["d1"].aabb, Vector3(-0.15, 0, 1.25), PI))
			"place":
				var it := Layout.item(l, a[1]); it.x = float(a[2]); it.z = float(a[3])
				print("SIMDEV placed ", it)
				fur.rebuild_item(a[1]); books.build(); Layout.save(l)
			"tapitem":
				var n: Node3D = fur.nodes[a[1]]
				var b: AABB = fur.info[a[1]].aabb
				var wp := n.global_transform * b.get_center()
				_tap(get_viewport().get_camera_3d().unproject_position(wp))
			"tap": _tap(Vector2(float(a[1]), float(a[2])))
			"stand": player.stand(_stand_spot())
			"stop": stop_reading()
			"lookat": var tp := Vector3(float(a[1]), float(a[2]), float(a[3])) - player.eye_pos(); player.yaw = atan2(-tp.x, -tp.z); player.pitch = atan2(tp.y, Vector2(tp.x, tp.z).length())
			"wait": await get_tree().create_timer(float(a[1])).timeout
