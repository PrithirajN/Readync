## You, as a person in the room. A Quaternius base body on the Unreal-style skeleton, animated by
## the Universal Animation Library. Clothes come two ways: sewn garments (the peasant and ranger
## sets, mixed part by part) and fitted ones painted onto the body (tees, jeans, socks…), so the
## maker has many combinations; accessories are made here and hang on the head, neck and wrist.
## A pose layer on top of the animation leans you back when you sit, tips your head to a book
## and brings both hands to it (two-bone IK).
class_name Avatar
extends Node3D

const Q := "res://assets/q/"
const BASE := {
	"m": Q + "universal-base-characters/Base Characters/Godot - UE/Superhero_Male_FullBody.gltf",
	"f": Q + "universal-base-characters/Base Characters/Godot - UE/Superhero_Female_FullBody.gltf",
}
const PARTS := Q + "modular-character-outfits-fantasy/Exports/glTF (Godot-Unreal)/Modular Parts/%s.gltf"
const HAIR_DIR := Q + "universal-base-characters/Hairstyles/Rigged to Head Bone/glTF (Godot -Unreal)/"
const ANIMS := [Q + "universal-animation-library/Unreal-Godot/UAL1_Standard.glb", Q + "universal-animation-library-2/Unreal-Godot/UAL2_Standard.glb"]
const BODY_SHADER := preload("res://shaders/body.gdshader")

## Regions of the body (by the bone a vertex mostly follows).
enum { R_HEAD, R_NECK, R_TORSO, R_UPPER, R_LOWER, R_HAND, R_PELVIS, R_THIGH, R_CALF, R_FOOT }

const PALETTE := [Color("fff6e8"), Color("2e2a3a"), Color("9a9aa6"), Color("f0645a"), Color("ff8f6b"), Color("ffb36b"), Color("ffe08a"), Color("c5e86c"),
	Color("6fcf8a"), Color("3f9e7a"), Color("5cc4bd"), Color("8fd1f2"), Color("4f8fe0"), Color("3d4a8b"), Color("9fb4ff"), Color("c8a8f0"),
	Color("8a5fc9"), Color("f7a8c4"), Color("e05d9a"), Color("8a5a3c"), Color("d9b07a"), Color("5c7fae"), Color("3d4a6b"), Color("7a2e3a")]

## Every choice: label, the values, and how a value is shown (text, or a colour).
const OPTIONS := {
	"body": ["m", "f"],
	"height": [1.5, 1.55, 1.6, 1.65, 1.7, 1.75, 1.8, 1.85, 1.9],
	"build": ["Slim", "Regular", "Curvy", "Strong"],
	"head": ["Small", "Regular", "Big", "Bigger"],
	"skin": [Color("fde3cf"), Color("f6d2b6"), Color("efc3a0"), Color("e6b48e"), Color("d9a17a"), Color("c98d66"), Color("b67a55"), Color("a06847"),
		Color("8a573a"), Color("74472f"), Color("5e3a26"), Color("4a2d1f"), Color("f3c9b6"), Color("e8c08a")],
	"eyes": [Color("6b4226"), Color("3b2414"), Color("8a6a2f"), Color("5b8a4a"), Color("4a86c8"), Color("7a8a99"), Color("b07a3a"), Color("8a5fc9")],
	"brows": ["Natural", "Arched", "Straight", "None"],
	"hair": ["SimpleParted", "Long", "Buns", "Buzzed", "BuzzedFemale", "None"],
	"hairColor": [Color("1f1614"), Color("3b2619"), Color("5a3a26"), Color("8a5a32"), Color("b98048"), Color("e0b46a"), Color("f2d68f"), Color("d8643a"),
		Color("a8392e"), Color("c9ccd4"), Color("f7f2ea"), Color("f7a8c4"), Color("c8a8f0"), Color("5cc4bd"), Color("4f8fe0"), Color("6fcf8a")],
	"beard": ["None", "Full"],
	"blush": ["None", "Soft", "Rosy"],
	"top": ["Tee", "Tank", "Long sleeve", "Turtleneck", "Peasant shirt", "Ranger tunic", "Laced vest"],
	"topColor": PALETTE, "topPattern": ["Plain", "Stripes", "Bold stripes", "Checks", "Dots"], "topColor2": PALETTE,
	"bottom": ["Jeans", "Trousers", "Ranger trousers", "Leggings", "Shorts", "Capris", "Skirt", "Long skirt"],
	"bottomColor": PALETTE, "bottomPattern": ["Plain", "Stripes", "Bold stripes", "Checks", "Dots"], "bottomColor2": PALETTE,
	"shoes": ["Sneakers", "Boots", "Tall boots", "Barefoot"],
	"shoeColor": PALETTE, "socks": ["None", "White", "Colour"], "sockColor": PALETTE,
	"hood": ["None", "Hood"], "hoodColor": PALETTE,
	"glasses": ["None", "Round", "Square", "Cat-eye", "Sunglasses", "Half-moon"], "glassesColor": PALETTE,
	"hat": ["None", "Beanie", "Cap", "Bucket hat", "Beret", "Sun hat", "Headband"], "hatColor": PALETTE,
	"earrings": ["None", "Studs", "Hoops"], "necklace": ["None", "Chain", "Pendant"],
	"scarf": ["None", "Scarf"], "scarfColor": PALETTE, "watch": ["None", "Watch"], "headphones": ["None", "Round the neck", "On"],
}

## Young and easy: early twenties, a tee and jeans, white sneakers.
static func defaults(body := "m") -> Dictionary:
	return {"body": body, "height": 5 if body == "m" else 3, "build": 0, "head": 1, "skin": 3, "eyes": 0, "brows": 0,
		"hair": "SimpleParted" if body == "m" else "Long", "hairColor": 2, "beard": 0, "blush": 0 if body == "m" else 1,
		"top": 0, "topColor": 10, "topPattern": 0, "topColor2": 0, "bottom": 0, "bottomColor": 21, "bottomPattern": 0, "bottomColor2": 0,
		"shoes": 0, "shoeColor": 0, "socks": 1, "sockColor": 0, "hood": 0, "hoodColor": 19,
		"glasses": 0, "glassesColor": 1, "hat": 0, "hatColor": 3, "earrings": 0, "necklace": 0, "scarf": 0, "scarfColor": 6, "watch": 0, "headphones": 0}

var look := {}
var skeleton: Skeleton3D
var anim: AnimationPlayer
var current := ""
var pose: AvatarPose
var arms: TwoBoneIK3D
var grip: HandAim
var hands_l: Node3D # IK targets (move them to where the hands should be)
var hands_r: Node3D
var geo := {} # measured once per build: eye centre, head top/size, neck, wrist (model space)
static var _lib: AnimationLibrary

## Only values this maker knows (an older look may carry others).
static func clean(a) -> Dictionary:
	var body := "m"
	if a is Dictionary and a.get("body") in ["m", "f"]: body = a.body
	var d := defaults(body)
	if not (a is Dictionary): return d
	if a.has("shirt") and not a.has("top"): a = _from_v1(a)
	for k in d:
		if not a.has(k): continue
		var v = a[k]
		var opts: Array = OPTIONS[k]
		if k in ["body", "hair"]:
			if v in opts: d[k] = v
		elif k == "beard" and v is bool: d[k] = 1 if v else 0
		elif (v is int or v is float) and int(v) >= 0 and int(v) < opts.size():
			d[k] = int(v)
	return d

## A look saved by the first maker (4.38): four heights, colour indices into its own lists.
static func _from_v1(a: Dictionary) -> Dictionary:
	var b := a.duplicate()
	var old_h := clampi(int(a.get("height", 2)), 0, 3)
	b.height = [2, 4, 6, 7][old_h]
	var near := func(c: Color) -> int:
		var best := 0; var bd := 9.0
		for i in PALETTE.size():
			var p: Color = PALETTE[i]
			var dd := Vector3(p.r - c.r, p.g - c.g, p.b - c.b).length()
			if dd < bd: bd = dd; best = i
		return best
	var shirts := [Color("f0645a"), Color("ffe08a"), Color("9fe0bf"), Color("5cc4bd"), Color("8fd1f2"), Color("8aa6ff"), Color("c8a8f0"), Color("f7a8c4"), Color("fff1d6"), Color("2e2a3a"), Color("5a9a6e")]
	var trousers := [Color("3d4a6b"), Color("2e2a3a"), Color("d9b07a"), Color("8a5a3c"), Color("5c7fae"), Color("a9c79a"), Color("fff1d6")]
	var shoes := [Color("fff1d6"), Color("2e2a3a"), Color("f0645a"), Color("8a5a3c"), Color("5cc4bd")]
	b.topColor = near.call(shirts[clampi(int(a.get("shirt", 1)), 0, shirts.size() - 1)])
	b.bottomColor = near.call(trousers[clampi(int(a.get("trousers", 0)), 0, trousers.size() - 1)])
	b.shoeColor = near.call(shoes[clampi(int(a.get("shoes", 0)), 0, shoes.size() - 1)])
	b.shoes = 0
	b.skin = [0, 2, 4, 6, 9, 10][clampi(int(a.get("skin", 2)), 0, 5)]
	b.beard = 1 if a.get("beard", false) == true else 0
	b.hairColor = [0, 2, 3, 5, 7, 9, 11, 13][clampi(int(a.get("hairColor", 0)), 0, 7)]
	b.erase("shirt"); b.erase("trousers")
	return b

func height() -> float:
	return float(OPTIONS.height[int(look.get("height", 5))])

func build(a: Dictionary) -> void:
	look = clean(a)
	for c in get_children(): c.free()
	geo = {}
	var f: bool = look.body == "f"
	var body: Node3D = load(BASE[look.body]).instantiate()
	add_child(body)
	skeleton = _find_skeleton(body)
	var sex := "Female" if f else "Male"
	var hide := 0
	# Sewn garments, part by part.
	var parts := []
	match int(look.top):
		4: parts += [sex + "_Peasant_Body", sex + "_Peasant_Arms"]; hide |= _bits([R_TORSO, R_UPPER, R_LOWER, R_HAND])
		5: parts += [sex + "_Ranger_Body", sex + "_Ranger_Arms"]; hide |= _bits([R_TORSO, R_UPPER, R_LOWER])
		6: parts += [sex + "_Peasant_Body"]; hide |= _bits([R_TORSO])
	match int(look.bottom):
		1: parts.append(sex + "_Peasant_Legs"); hide |= _bits([R_PELVIS, R_THIGH, R_CALF])
		2: parts.append(sex + "_Ranger_Legs"); hide |= _bits([R_PELVIS, R_THIGH, R_CALF])
	match int(look.shoes):
		1: parts.append(sex + "_Peasant_Feet"); hide |= _bits([R_FOOT])
		2: parts.append(("Female_Ranger_Feet" if f else "Male_Ranger_Feet_Boots")); hide |= _bits([R_FOOT, R_CALF])
	if int(look.hood) == 1: parts.append(sex + "_Ranger_Head_Hood")
	# The base model's own brows are replaced by the chosen ones.
	for mi in Look._meshes(body):
		if String(mi.name).to_lower() == "eyebrows": mi.visible = false; mi.set_meta("role", "unused")
	for p in parts: _attach(PARTS % p, "cloth:" + p)
	if look.hair != "None": _attach(HAIR_DIR + "Hair_%s.gltf" % look.hair, "hair")
	if int(look.brows) != 3:
		var bf := "Eyebrows_Female.gltf" if (int(look.brows) == 1 or (int(look.brows) == 0 and f)) else "Eyebrows_Regular.gltf"
		_attach(HAIR_DIR + bf, "brows")
	if int(look.beard) == 1: _attach(HAIR_DIR + "Hair_Beard.gltf", "hair")
	Look.apply(body)
	# The body itself: rebuilt with regions, painted clothes, skin under garments left out.
	for mi in Look._meshes(body):
		var nm := String(mi.name).to_lower()
		if nm.begins_with("superhero"): _body(mi, hide)
	_colour(body)
	if int(look.bottom) in [6, 7]: _skirt(int(look.bottom) == 7)
	_measure(body)
	_accessories()
	body.scale = Vector3.ONE * (height() / 1.80)
	anim = AnimationPlayer.new(); anim.name = "Anim"
	body.add_child(anim)
	anim.root_node = anim.get_path_to(body)
	anim.add_animation_library("", _library())
	_rig()
	play("Idle")

static func _bits(rs: Array) -> int:
	var b := 0
	for r in rs: b |= 1 << int(r)
	return b

## Rebuilds the body mesh with each vertex's region and place along its limb, and its resting
## position for patterns; drops the extra channels the source carries.
func _body(mi: MeshInstance3D, hide: int) -> void:
	var src: Mesh = mi.mesh
	var bind_bone := {}
	for i in mi.skin.get_bind_count():
		var n := String(mi.skin.get_bind_name(i))
		var bi := skeleton.find_bone(n) if n != "" else mi.skin.get_bind_bone(i)
		bind_bone[i] = bi
	var region_of := func(bone: int) -> int:
		var n := skeleton.get_bone_name(bone).to_lower()
		if n.begins_with("head"): return R_HEAD
		if n.begins_with("neck"): return R_NECK
		if n.begins_with("upperarm"): return R_UPPER
		if n.begins_with("lowerarm"): return R_LOWER
		if n.begins_with("hand") or n.begins_with("index") or n.begins_with("middle") or n.begins_with("ring") or n.begins_with("pinky") or n.begins_with("thumb"): return R_HAND
		if n.begins_with("pelvis") or n == "root": return R_PELVIS
		if n.begins_with("thigh"): return R_THIGH
		if n.begins_with("calf"): return R_CALF
		if n.begins_with("foot") or n.begins_with("ball"): return R_FOOT
		return R_TORSO
	# Segments for "place along the limb".
	var seg := {}
	for pair in [["upperarm_l", "lowerarm_l"], ["upperarm_r", "lowerarm_r"], ["lowerarm_l", "hand_l"], ["lowerarm_r", "hand_r"], ["thigh_l", "calf_l"], ["thigh_r", "calf_r"], ["calf_l", "foot_l"], ["calf_r", "foot_r"], ["neck_01", "Head"]]:
		var a := skeleton.find_bone(pair[0]); var b := skeleton.find_bone(pair[1])
		if a >= 0 and b >= 0: seg[a] = [skeleton.get_bone_global_rest(a).origin, skeleton.get_bone_global_rest(b).origin]
	var out := ArrayMesh.new()
	for s in src.get_surface_count():
		var a: Array = src.surface_get_arrays(s)
		var verts: PackedVector3Array = a[Mesh.ARRAY_VERTEX]
		var bones: PackedInt32Array = a[Mesh.ARRAY_BONES]
		var w: PackedFloat32Array = a[Mesh.ARRAY_WEIGHTS]
		var per := bones.size() / verts.size()
		var cols := PackedColorArray(); cols.resize(verts.size())
		var cust := PackedFloat32Array(); cust.resize(verts.size() * 4)
		for v in verts.size():
			var best := 0; var bw := -1.0
			for k in per:
				if w[v * per + k] > bw: bw = w[v * per + k]; best = bones[v * per + k]
			var bone: int = bind_bone.get(best, 0)
			var r: int = region_of.call(bone)
			var t := 0.5
			if seg.has(bone):
				var p0: Vector3 = seg[bone][0]; var p1: Vector3 = seg[bone][1]
				var d := p1 - p0
				t = clampf((verts[v] - p0).dot(d) / d.length_squared(), 0.0, 1.0)
			cols[v] = Color(float(r) / 10.0, t, 0.0, 1.0)
			cust[v * 4] = verts[v].x; cust[v * 4 + 1] = verts[v].y; cust[v * 4 + 2] = verts[v].z; cust[v * 4 + 3] = 1.0
		var arr := []; arr.resize(Mesh.ARRAY_MAX)
		for k in [Mesh.ARRAY_VERTEX, Mesh.ARRAY_NORMAL, Mesh.ARRAY_TANGENT, Mesh.ARRAY_TEX_UV, Mesh.ARRAY_BONES, Mesh.ARRAY_WEIGHTS, Mesh.ARRAY_INDEX]:
			arr[k] = a[k]
		arr[Mesh.ARRAY_COLOR] = cols
		arr[Mesh.ARRAY_CUSTOM0] = cust
		var flags := (Mesh.ARRAY_CUSTOM_RGBA_FLOAT << Mesh.ARRAY_FORMAT_CUSTOM0_SHIFT) | (Mesh.ARRAY_FLAG_USE_8_BONE_WEIGHTS if per == 8 else 0)
		out.add_surface_from_arrays(Mesh.PRIMITIVE_TRIANGLES, arr, [], {}, flags)
		var m := ShaderMaterial.new(); m.shader = BODY_SHADER
		var srcm = src.surface_get_material(s)
		if srcm is BaseMaterial3D:
			m.set_shader_parameter("albedo_tex", srcm.albedo_texture)
			if srcm.normal_enabled and srcm.normal_texture: m.set_shader_parameter("normal_tex", srcm.normal_texture); m.set_shader_parameter("has_normal", true)
		m.set_shader_parameter("hide", hide)
		out.surface_set_material(s, m)
	mi.mesh = out
	mi.set_meta("role", "body")
	for s in out.get_surface_count(): mi.set_surface_override_material(s, null)

## Puts another model's skinned meshes on our skeleton (same bone names throughout).
func _attach(path: String, role := "") -> void:
	if not ResourceLoader.exists(path): return
	var s: Node3D = load(path).instantiate()
	for mi in Look._meshes(s):
		var m: MeshInstance3D = mi.duplicate()
		m.set_meta("role", role)
		skeleton.add_child(m)
		m.skeleton = m.get_path_to(skeleton)
	s.free()

func _col(key: String) -> Color:
	var v = OPTIONS[key][clampi(int(look.get(key, 0)), 0, OPTIONS[key].size() - 1)]
	return v if v is Color else Color.WHITE

func _colour(body: Node3D) -> void:
	var skin := _col("skin")
	var hair := _col("hairColor")
	for mi in Look._meshes(body):
		var role := String(mi.get_meta("role", "")).to_lower()
		for s in mi.mesh.get_surface_count():
			var m = mi.get_surface_override_material(s)
			if role == "body":
				m = mi.mesh.surface_get_material(s)
				_body_params(m)
				continue
			if m == null or not (m is ShaderMaterial): continue
			var src: Material = mi.mesh.surface_get_material(s)
			var mat_name := String(src.resource_name).to_lower() if src else ""
			var t = null; var amt := 0.85
			if role == "hair" or role == "brows": t = hair; amt = 0.92
			elif "regular" in mat_name or "superhero" in mat_name: t = skin; amt = 0.75
			elif "eye" in mat_name:
				m = m.duplicate(); m.set_shader_parameter("tint", _col("eyes")); m.set_shader_parameter("tint_amount", 0.75); m.set_shader_parameter("tint_sat", true)
				mi.set_surface_override_material(s, m); continue
			elif role.begins_with("cloth:"):
				if "hood" in role: t = _col("hoodColor")
				elif "body" in role or "arms" in role: t = _col("topColor")
				elif "legs" in role: t = _col("bottomColor")
				elif "feet" in role: t = _col("shoeColor")
				amt = 0.8
			if t != null:
				m = m.duplicate(); m.set_shader_parameter("tint", t); m.set_shader_parameter("tint_amount", amt)
				mi.set_surface_override_material(s, m)

func _body_params(m: ShaderMaterial) -> void:
	m.set_shader_parameter("skin", _col("skin"))
	var top := int(look.top)
	m.set_shader_parameter("top_cov", [2, 1, 3, 4, 0, 0, 2][top])
	m.set_shader_parameter("top_col", _col("topColor")); m.set_shader_parameter("top_col2", _col("topColor2")); m.set_shader_parameter("top_pat", int(look.topPattern))
	var bot := int(look.bottom)
	m.set_shader_parameter("bot_cov", [3, 3, 3, 3, 1, 2, 0, 0][bot])
	m.set_shader_parameter("bot_col", _col("bottomColor")); m.set_shader_parameter("bot_col2", _col("bottomColor2"))
	m.set_shader_parameter("bot_pat", 5 if bot == 0 and int(look.bottomPattern) == 0 else int(look.bottomPattern))
	m.set_shader_parameter("shoe", 1 if int(look.shoes) == 0 else 0)
	m.set_shader_parameter("shoe_col", _col("shoeColor"))
	m.set_shader_parameter("socks", int(look.socks) > 0)
	m.set_shader_parameter("sock_col", Color.WHITE if int(look.socks) == 1 else _col("sockColor"))
	m.set_shader_parameter("blush", [0.0, 0.6, 1.0][int(look.blush)])

## A skirt made here, skinned to the hips and thighs so it moves with you.
func _skirt(long: bool) -> void:
	var body_mi: MeshInstance3D = null
	for mi in Look._meshes(skeleton): if String(mi.get_meta("role", "")) == "body": body_mi = mi
	if body_mi == null: return
	var sk: Skin = body_mi.skin
	var bind := {}
	for i in sk.get_bind_count():
		var n := String(sk.get_bind_name(i))
		if n == "": n = skeleton.get_bone_name(sk.get_bind_bone(i))
		bind[n] = i
	if not (bind.has("pelvis") and bind.has("thigh_l") and bind.has("thigh_r")): return
	var hip := skeleton.get_bone_global_rest(skeleton.find_bone("pelvis")).origin
	var tl := skeleton.get_bone_global_rest(skeleton.find_bone("thigh_l")).origin
	var knee := skeleton.get_bone_global_rest(skeleton.find_bone("calf_l")).origin
	var ankle := skeleton.get_bone_global_rest(skeleton.find_bone("foot_l")).origin
	var top := hip.y + 0.1
	var bottom := (ankle.y + 0.12) if long else (knee.y + 0.08)
	var r0 := absf(tl.x) + 0.1
	var r1 := r0 + (0.22 if long else 0.12)
	var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES)
	var seg := 40; var rows := 10
	var cz := hip.z
	for j in rows:
		for i in seg:
			var quad := []
			for p in [[i, j], [i + 1, j], [i + 1, j + 1], [i, j + 1]]:
				var u := float(p[0]) / seg; var v := float(p[1]) / rows
				var a := TAU * u
				var rr := lerpf(r0, r1, v) * (1.0 + 0.04 * sin(a * 10.0) * v) # soft folds lower down
				var pos := Vector3(cos(a) * rr, lerpf(top, bottom, v), cz + sin(a) * rr * 0.85)
				var side := clampf(pos.x / r0, -1.0, 1.0)
				var wt := smoothstep(0.1, 0.9, v) * 0.7
				var bl: int = bind.thigh_l if side > 0 else bind.thigh_r
				quad.append([pos, Vector3(cos(a), 0, sin(a)), Vector2(u * 6.0, v * 3.0), PackedInt32Array([bind.pelvis, bl, 0, 0]), PackedFloat32Array([1.0 - wt * absf(side), wt * absf(side), 0, 0])])
			for k in [0, 2, 1, 0, 3, 2]:
				st.set_normal(quad[k][1]); st.set_uv(quad[k][2]); st.set_bones(quad[k][3]); st.set_weights(quad[k][4]); st.add_vertex(quad[k][0])
	var mi := MeshInstance3D.new(); mi.mesh = st.commit()
	mi.material_override = Look.toon(_col("bottomColor"), {"cull_off": true, "rim": 0.2})
	mi.set_meta("role", "skirt")
	skeleton.add_child(mi)
	mi.skin = sk
	mi.skeleton = mi.get_path_to(skeleton)

## Finds where things are on this body (model space, resting): eyes, top of the head, neck, wrist.
func _measure(body: Node3D) -> void:
	var head := skeleton.find_bone("Head")
	geo.head_bone = head
	for mi in Look._meshes(body):
		var n := String(mi.name).to_lower()
		if n == "eyes":
			var b: AABB = mi.mesh.get_aabb()
			geo.eyes = b.get_center(); geo.eyes_w = b.size.x
	# The head from the body's own head vertices.
	var lo := Vector3(INF, INF, INF); var hi := -lo
	for mi in Look._meshes(skeleton):
		if String(mi.get_meta("role", "")) != "body": continue
		for s in mi.mesh.get_surface_count():
			var a: Array = mi.mesh.surface_get_arrays(s)
			var vs: PackedVector3Array = a[Mesh.ARRAY_VERTEX]
			var cs: PackedColorArray = a[Mesh.ARRAY_COLOR]
			for i in vs.size():
				if cs[i].r < 0.05: lo = lo.min(vs[i]); hi = hi.max(vs[i])
	if lo.x < INF:
		geo.head_lo = lo; geo.head_hi = hi
	if not geo.has("eyes"): geo.eyes = Vector3(0, (lo.y + hi.y) * 0.55, hi.z - 0.03); geo.eyes_w = 0.08
	for mi in Look._meshes(skeleton):
		if String(mi.get_meta("role", "")) == "body":
			for s in mi.mesh.get_surface_count():
				var m: ShaderMaterial = mi.mesh.surface_get_material(s)
				m.set_shader_parameter("cheek", Vector3(geo.eyes_w * 0.42, geo.eyes.y - 0.035, geo.eyes.z - 0.03))

## Glasses, hats, earrings, necklace, scarf, watch, headphones: made to fit this head and neck.
func _accessories() -> void:
	var head: int = geo.head_bone
	var hl: Vector3 = geo.get("head_lo", geo.eyes - Vector3(0.09, 0.12, 0.1))
	var hh: Vector3 = geo.get("head_hi", geo.eyes + Vector3(0.09, 0.12, 0.05))
	var hc := (hl + hh) / 2.0
	var hw := (hh.x - hl.x) / 2.0 + 0.012 # half width with hair
	var top := hh.y
	var eyes: Vector3 = geo.eyes
	var ew: float = geo.eyes_w
	var acc := Node3D.new() # model-space pieces, then pinned to bones
	var on_head := []
	var gl := int(look.glasses)
	if gl > 0:
		var gm := Look.toon(_col("glassesColor"), {"rim": 0.4})
		var lens_r := ew * (0.3 if gl != 5 else 0.26)
		var front := maxf(eyes.z + 0.03, hh.z - 0.015)
		var g := Node3D.new()
		for sx in [-1, 1]:
			var cx: float = sx * ew * 0.33
			var rim: MeshInstance3D
			if gl in [1, 4, 5]:
				rim = MeshInstance3D.new(); var tm := TorusMesh.new(); tm.inner_radius = lens_r - 0.0035; tm.outer_radius = lens_r; tm.rings = 24; rim.mesh = tm
				rim.rotation.x = PI / 2
				if gl == 5: rim.scale = Vector3(1, 1, 0.55)
			else:
				rim = _frame_rect(lens_r * 2.1, lens_r * (1.6 if gl == 2 else 1.5), gl == 3)
			rim.material_override = gm; g.add_child(rim); rim.position = Vector3(cx, eyes.y + (-0.006 if gl == 5 else 0.0), front)
			if gl == 4:
				var lens := MeshInstance3D.new(); var cm := CylinderMesh.new(); cm.top_radius = lens_r; cm.bottom_radius = lens_r; cm.height = 0.002; lens.mesh = cm
				lens.material_override = Look.toon(Color("2b2a3a"), {"rim": 0.9}); lens.rotation.x = PI / 2; g.add_child(lens); lens.position = Vector3(cx, eyes.y, front)
			var arm := _bar(Vector3(0.003, 0.004, (eyes.z - hc.z) + 0.03), gm); g.add_child(arm)
			arm.position = Vector3(sx * (hw - 0.004), eyes.y + 0.006, (front + hc.z - 0.02) / 2.0)
		var bridge := _bar(Vector3(ew * 0.66 - lens_r * 2.0 + 0.01, 0.004, 0.004), gm); g.add_child(bridge); bridge.position = Vector3(0, eyes.y + lens_r * 0.35, front)
		on_head.append(g)
	var hat := int(look.hat)
	if hat > 0:
		var hm := Look.toon(_col("hatColor"), {"rim": 0.25, "cull_off": true})
		var h := Node3D.new()
		var r := hw * 1.08
		match hat:
			1: # beanie with a folded band
				h.add_child(_dome(r, (top - eyes.y) * 1.05, hm)); h.get_child(0).position = Vector3(hc.x, eyes.y + 0.035, hc.z)
				var band := _ring(r * 1.03, 0.035, hm); h.add_child(band); band.position = Vector3(hc.x, eyes.y + 0.05, hc.z)
				var pom := MeshInstance3D.new(); var sm := SphereMesh.new(); sm.radius = 0.035; sm.height = 0.07; pom.mesh = sm; pom.material_override = hm; h.add_child(pom); pom.position = Vector3(hc.x, top + 0.04, hc.z)
			2: # cap with a peak
				h.add_child(_dome(r, (top - eyes.y) * 0.95, hm)); h.get_child(0).position = Vector3(hc.x, eyes.y + 0.05, hc.z)
				var peak := MeshInstance3D.new(); var cm := CylinderMesh.new(); cm.top_radius = r * 0.85; cm.bottom_radius = r * 0.85; cm.height = 0.008; peak.mesh = cm; peak.material_override = hm
				h.add_child(peak); peak.position = Vector3(hc.x, eyes.y + 0.055, hc.z + r * 0.75); peak.scale = Vector3(1, 1, 0.6)
			3: # bucket hat
				h.add_child(_dome(r, (top - eyes.y) * 1.0, hm)); h.get_child(0).position = Vector3(hc.x, eyes.y + 0.05, hc.z)
				var brim := MeshInstance3D.new(); var cm := CylinderMesh.new(); cm.top_radius = r * 1.05; cm.bottom_radius = r * 1.45; cm.height = 0.05; brim.mesh = cm; brim.material_override = hm
				h.add_child(brim); brim.position = Vector3(hc.x, eyes.y + 0.035, hc.z)
			4: # beret
				var b := MeshInstance3D.new(); var sm := SphereMesh.new(); sm.radius = r * 1.15; sm.height = r * 0.7; b.mesh = sm; b.material_override = hm
				h.add_child(b); b.position = Vector3(hc.x + 0.02, top - 0.01, hc.z - 0.01); b.rotation.z = 0.25
			5: # sun hat
				h.add_child(_dome(r, (top - eyes.y) * 1.0, hm)); h.get_child(0).position = Vector3(hc.x, eyes.y + 0.05, hc.z)
				var brim := MeshInstance3D.new(); var cm := CylinderMesh.new(); cm.top_radius = r * 1.05; cm.bottom_radius = r * 2.3; cm.height = 0.03; brim.mesh = cm; brim.material_override = hm
				h.add_child(brim); brim.position = Vector3(hc.x, eyes.y + 0.045, hc.z)
				var ribbon := _ring(r * 1.02, 0.025, Look.toon(_col("topColor"))); h.add_child(ribbon); ribbon.position = Vector3(hc.x, eyes.y + 0.07, hc.z)
			6: # headband
				var band := _ring(r * 0.98, 0.02, hm); h.add_child(band); band.position = Vector3(hc.x, eyes.y + 0.06, hc.z); band.rotation.x = -0.25
		on_head.append(h)
	var ear := int(look.earrings)
	if ear > 0:
		var gold := Look.toon(Color("e9b949"), {"rim": 0.7})
		for sx in [-1, 1]:
			var e := MeshInstance3D.new()
			if ear == 1:
				var sm := SphereMesh.new(); sm.radius = 0.006; sm.height = 0.012; e.mesh = sm
			else:
				var tm := TorusMesh.new(); tm.inner_radius = 0.012; tm.outer_radius = 0.015; e.mesh = tm; e.rotation.z = PI / 2
			e.material_override = gold
			var p := Vector3(sx * (hw - 0.012), eyes.y - 0.05 - (0.015 if ear == 2 else 0.0), hc.z - 0.005)
			e.position = p
			on_head.append(e)
	if int(look.headphones) == 2:
		var hp := Node3D.new(); var pm := Look.toon(Color("2e2a3a"), {"rim": 0.4})
		var arc := _ring(hw * 1.12, 0.012, pm); arc.rotation.z = PI / 2; hp.add_child(arc); arc.position = Vector3(hc.x, (eyes.y + top) / 2.0, hc.z); arc.scale = Vector3(1, 1.1, 0.25)
		for sx in [-1, 1]:
			var cup := MeshInstance3D.new(); var cm := CylinderMesh.new(); cm.top_radius = 0.04; cm.bottom_radius = 0.04; cm.height = 0.03; cup.mesh = cm; cup.material_override = Look.toon(_col("hatColor"))
			cup.rotation.z = PI / 2; hp.add_child(cup); cup.position = Vector3(sx * (hw + 0.01), eyes.y - 0.02, hc.z)
		on_head.append(hp)
	for n in on_head:
		_pin(n, head)
	# Round the neck.
	var neck := skeleton.find_bone("neck_01")
	var np := skeleton.get_bone_global_rest(neck).origin
	var nr := hw * 0.82
	var neck_items := []
	var nk := int(look.necklace)
	if nk > 0:
		var gold := Look.toon(Color("e9b949"), {"rim": 0.7})
		var n := Node3D.new()
		var chain := _ring(nr * 1.15, 0.0035, gold); chain.rotation.x = 0.5; n.add_child(chain); chain.position = np + Vector3(0, -0.04, 0.02)
		if nk == 2:
			var pend := MeshInstance3D.new(); var sm := SphereMesh.new(); sm.radius = 0.012; sm.height = 0.024; pend.mesh = sm; pend.material_override = Look.toon(_col("glassesColor"), {"rim": 0.8})
			n.add_child(pend); pend.position = np + Vector3(0, -0.1, nr * 1.15 * 0.95)
		neck_items.append(n)
	if int(look.scarf) == 1:
		var sm := Look.toon(_col("scarfColor"), {"rim": 0.2, "cull_off": true})
		var n := Node3D.new()
		var wrap := _ring(nr * 1.35, 0.05, sm); wrap.rotation.x = 0.25; n.add_child(wrap); wrap.position = np + Vector3(0, 0.0, 0.01)
		var wrap2 := _ring(nr * 1.3, 0.045, sm); wrap2.rotation.x = -0.15; n.add_child(wrap2); wrap2.position = np + Vector3(0, 0.05, 0.0)
		var tail := _bar(Vector3(0.07, 0.25, 0.02), sm); n.add_child(tail); tail.position = np + Vector3(0.05, -0.17, nr * 1.2); tail.rotation.z = 0.1
		neck_items.append(n)
	if int(look.headphones) == 1:
		var pm := Look.toon(Color("2e2a3a"), {"rim": 0.4})
		var n := Node3D.new()
		var arc := _ring(nr * 1.3, 0.012, pm); arc.rotation.x = 1.2; n.add_child(arc); arc.position = np + Vector3(0, -0.02, 0.02)
		for sx in [-1, 1]:
			var cup := MeshInstance3D.new(); var cm := CylinderMesh.new(); cm.top_radius = 0.04; cm.bottom_radius = 0.04; cm.height = 0.03; cup.mesh = cm; cup.material_override = Look.toon(_col("hatColor"))
			n.add_child(cup); cup.position = np + Vector3(sx * nr * 1.2, -0.05, 0.05); cup.rotation.x = 1.2
		neck_items.append(n)
	for n in neck_items: _pin(n, neck)
	if int(look.watch) == 1:
		var wb := skeleton.find_bone("hand_l")
		var wp := skeleton.get_bone_global_rest(wb).origin
		var la := skeleton.get_bone_global_rest(skeleton.find_bone("lowerarm_l")).origin
		var axis := (wp - la).normalized()
		var n := Node3D.new()
		var band := _ring(0.04, 0.009, Look.toon(Color("3a2a22")))
		n.add_child(band); band.position = wp - axis * 0.04
		band.basis = Basis(Quaternion(Vector3.UP, axis))
		var face := MeshInstance3D.new(); var cm := CylinderMesh.new(); cm.top_radius = 0.014; cm.bottom_radius = 0.014; cm.height = 0.006; face.mesh = cm
		face.material_override = Look.toon(Color("f6f1e8"), {"rim": 0.6}); n.add_child(face)
		face.position = wp - axis * 0.04 + Vector3(0, 0.038, 0)
		_pin(n, skeleton.find_bone("lowerarm_l"))

## Pins model-space pieces to a bone so they follow it.
func _pin(n: Node3D, bone: int) -> void:
	var ba := BoneAttachment3D.new(); skeleton.add_child(ba); ba.bone_idx = bone
	var holder := Node3D.new(); ba.add_child(holder)
	holder.transform = skeleton.get_bone_global_rest(bone).affine_inverse()
	holder.add_child(n)
	for mi in Look._meshes(n): (mi as MeshInstance3D).cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_ON

func _dome(r: float, h: float, m: Material) -> MeshInstance3D:
	var mi := MeshInstance3D.new(); var sm := SphereMesh.new(); sm.radius = r; sm.height = r; sm.is_hemisphere = true; mi.mesh = sm
	mi.material_override = m; mi.scale = Vector3(1, h / r, 1.08)
	return mi

func _ring(r: float, thick: float, m: Material) -> MeshInstance3D:
	var mi := MeshInstance3D.new(); var tm := TorusMesh.new(); tm.inner_radius = r - thick; tm.outer_radius = r; tm.rings = 32; mi.mesh = tm
	mi.material_override = m
	return mi

func _bar(size: Vector3, m: Material) -> MeshInstance3D:
	var mi := MeshInstance3D.new(); var b := BoxMesh.new(); b.size = size; mi.mesh = b; mi.material_override = m
	return mi

## A rectangular (or cat-eye) spectacle rim, facing forward.
func _frame_rect(w: float, h: float, cat: bool) -> MeshInstance3D:
	var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES)
	var pts := []
	var n := 28
	for i in n:
		var a := TAU * i / n
		var x := cos(a) * w / 2.0; var y := sin(a) * h / 2.0
		# squircle
		x = sign(cos(a)) * pow(absf(cos(a)), 0.5) * w / 2.0; y = sign(sin(a)) * pow(absf(sin(a)), 0.5) * h / 2.0
		if cat and y > 0 and x * sign(x) > w * 0.25: y += 0.006 * (absf(x) / (w / 2.0))
		pts.append(Vector3(x, y, 0))
	var t := 0.0035
	for i in n:
		var a: Vector3 = pts[i]; var b: Vector3 = pts[(i + 1) % n]
		var ai := a * (1.0 - t / (w / 2.0)); var bi := b * (1.0 - t / (w / 2.0))
		for v in [a, b, bi, a, bi, ai]:
			st.set_normal(Vector3(0, 0, 1)); st.add_vertex(v)
	var mi := MeshInstance3D.new(); mi.mesh = st.commit()
	return mi

## The pose layer and the arms' IK, after the animation.
func _rig() -> void:
	pose = AvatarPose.new(); pose.name = "Pose"
	pose.head_scale = [0.98, 1.07, 1.14, 1.22][int(look.head)]
	pose.build = int(look.build)
	skeleton.add_child(pose)
	hands_l = Node3D.new(); hands_l.name = "HandL"; add_child(hands_l)
	hands_r = Node3D.new(); hands_r.name = "HandR"; add_child(hands_r)
	var pole_l := Node3D.new(); pole_l.name = "PoleL"; add_child(pole_l); pole_l.position = Vector3(0.6, 0.6, -0.4)
	var pole_r := Node3D.new(); pole_r.name = "PoleR"; add_child(pole_r); pole_r.position = Vector3(-0.6, 0.6, -0.4)
	arms = TwoBoneIK3D.new(); arms.name = "Arms"
	skeleton.add_child(arms)
	arms.setting_count = 2
	for i in 2:
		var sd := "l" if i == 0 else "r"
		arms.set_root_bone_name(i, "upperarm_" + sd)
		arms.set_middle_bone_name(i, "lowerarm_" + sd)
		arms.set_end_bone_name(i, "hand_" + sd)
		arms.set_target_node(i, arms.get_path_to(hands_l if i == 0 else hands_r))
		arms.set_pole_node(i, arms.get_path_to(pole_l if i == 0 else pole_r))
	arms.influence = 0.0
	grip = HandAim.new(); grip.name = "Grip"; skeleton.add_child(grip)

## Hands to these two points (avatar space); influence 0 lets the animation have them.
func reach(left: Vector3, right: Vector3, amount: float, fingers_l := Vector3.ZERO, fingers_r := Vector3.ZERO) -> void:
	if arms == null: return
	hands_l.position = left; hands_r.position = right
	arms.influence = amount
	grip.aim = {}
	if amount > 0.0 and fingers_l != Vector3.ZERO:
		# Directions given in avatar space; the skeleton sits under a scaled body.
		var to_sk := skeleton.global_transform.affine_inverse().basis * global_transform.basis
		grip.aim = {"hand_l": to_sk * fingers_l, "hand_r": to_sk * fingers_r}

func play(name: String, blend := 0.25, speed := 1.0, from_end := false) -> void:
	if not anim or not anim.has_animation(name): return
	if current == name and anim.is_playing(): anim.speed_scale = speed; return
	current = name
	anim.play(name, blend, speed, from_end)

## Holds a pose: an animation stopped at a time (lying down is the first frame of "LayToIdle").
func hold(name: String, at := 0.0) -> void:
	if not anim.has_animation(name): return
	current = name
	anim.play(name, 0.0); anim.seek(at, true); anim.pause()

## Puts every drawn part of you on these render layers (first person hides layer 2 from the camera).
func set_layers(mask: int) -> void:
	for mi in Look._meshes(self): mi.layers = mask

## Holds a node in a bone's space (a book in the right hand, for instance).
func hold_in(bone: String, n: Node3D, offset := Transform3D()) -> BoneAttachment3D:
	if skeleton == null: return null
	var ba := BoneAttachment3D.new()
	skeleton.add_child(ba)
	ba.bone_name = bone
	ba.add_child(n)
	n.transform = offset
	return ba

static func _find_skeleton(n: Node) -> Skeleton3D:
	if n is Skeleton3D: return n
	for c in n.get_children():
		var s := _find_skeleton(c)
		if s: return s
	return null

const LOOPS := ["Idle", "Walk", "Walk_Formal", "Jog_Fwd", "Sitting_Idle", "Sitting_Talking", "Idle_FoldArms", "Idle_Talking", "Crouch_Idle", "Walk_Carry"]
const BAKED := "res://assets/anim/ual.res"

static func _library() -> AnimationLibrary:
	if _lib: return _lib
	_lib = load(BAKED) if ResourceLoader.exists(BAKED) else build_library()
	return _lib

static func build_library() -> AnimationLibrary:
	var lib := AnimationLibrary.new()
	for p in ANIMS:
		var sc: Node = load(p).instantiate()
		var ap: AnimationPlayer = sc.find_child("AnimationPlayer", true, false)
		if ap:
			for n in ap.get_animation_list():
				if lib.has_animation(n) or n == "RESET": continue
				var a: Animation = ap.get_animation(n).duplicate(true)
				a.loop_mode = Animation.LOOP_LINEAR if n in LOOPS else Animation.LOOP_NONE
				lib.add_animation(n, a)
		sc.free()
	return lib
