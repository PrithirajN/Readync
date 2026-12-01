## A book held open: two page blocks in a soft V, boards under them, the left page carrying a line
## you highlighted (or the book's quote), the right page set with text. Pages turn with a flip.
class_name OpenBook
extends Node3D

const SERIF := preload("res://fonts/book_garamond_italic.ttf")
var w := 0.13
var h := 0.2
var leaf: MeshInstance3D
var _flip := 0.0
var _dir := 1
var seed := 0.0

static func make(b: Dictionary, size: Vector3, cover: Texture2D) -> OpenBook:
	var o := OpenBook.new()
	o.w = size.z; o.h = size.y
	o._build(b, size, cover)
	return o

func _build(b: Dictionary, size: Vector3, cover: Texture2D) -> void:
	# The boards: the cover outside (a plain cloth colour where there's no cover picture).
	var board := Look.toon(Books._fallback_colour(String(b.get("id", ""))), {"rim": 0.15})
	if cover: board = Look.toon(Color.WHITE, {"albedo_tex": cover, "rim": 0.15})
	var thick := clampf(size.x * 0.5, 0.004, 0.03)
	for side in [-1, 1]:
		var half := Node3D.new(); add_child(half)
		half.rotation.z = side * 0.08 # pages rise from the gutter
		var bd := MeshInstance3D.new(); var bm := BoxMesh.new(); bm.size = Vector3(w + 0.006, 0.003, h + 0.006); bd.mesh = bm; bd.material_override = board
		half.add_child(bd); bd.position = Vector3(side * (w / 2.0 + 0.002), -thick - 0.0015, 0)
		var blk := MeshInstance3D.new(); var pm := BoxMesh.new(); pm.size = Vector3(w, thick, h); blk.mesh = pm
		blk.material_override = Look.toon(Color("f4ecd9"), {"rim": 0.05})
		half.add_child(blk); blk.position = Vector3(side * w / 2.0, -thick / 2.0, 0)
		var page := MeshInstance3D.new(); var q := QuadMesh.new(); q.size = Vector2(w, h); q.orientation = PlaneMesh.FACE_Y; page.mesh = q
		var pm2 := ShaderMaterial.new(); pm2.shader = load("res://shaders/pages.gdshader"); pm2.set_shader_parameter("left", side < 0); pm2.set_shader_parameter("seed", randf() * 10.0)
		page.material_override = pm2
		half.add_child(page); page.position = Vector3(side * w / 2.0, 0.0006, 0)
		# Real words on the left page: a highlight or the quote.
		if side < 0:
			var line := _line(b)
			if line != "":
				pm2.set_shader_parameter("text", 0.0)
				var lb := Label3D.new(); lb.font = SERIF; lb.font_size = 64; lb.pixel_size = 0.00016
				lb.text = "“" + line + "”"; lb.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART; lb.width = (w * 0.66) / lb.pixel_size
				lb.modulate = Color("2d2633"); lb.outline_size = 0; lb.shaded = false; lb.alpha_cut = Label3D.ALPHA_CUT_DISCARD
				lb.rotation = Vector3(-PI / 2, 0, 0)
				half.add_child(lb); lb.position = Vector3(side * w / 2.0 - 0.006, 0.0014, 0)
				lb.horizontal_alignment = HORIZONTAL_ALIGNMENT_LEFT
	leaf = MeshInstance3D.new(); var lq := QuadMesh.new(); lq.size = Vector2(w, h); lq.orientation = PlaneMesh.FACE_Y; leaf.mesh = lq
	var lm := ShaderMaterial.new(); lm.shader = load("res://shaders/pages.gdshader"); leaf.material_override = lm
	lq.center_offset = Vector3(w / 2.0, 0, 0)
	add_child(leaf); leaf.position.y = 0.0012; leaf.visible = false

static func _line(b: Dictionary) -> String:
	var hs = b.get("highlights", [])
	if hs is Array and not hs.is_empty():
		var s := String(hs[randi() % hs.size()])
		if s.length() < 260: return s
	var q := String(b.get("quote", ""))
	return q if q.length() < 260 else q.substr(0, 250) + "…"

func flip(dir := 1) -> void:
	_dir = dir; _flip = 0.001; leaf.visible = true
	(leaf.material_override as ShaderMaterial).set_shader_parameter("seed", randf() * 10.0)

func _process(dt: float) -> void:
	if _flip <= 0.0: return
	_flip += dt * 2.4
	var t := minf(_flip, 1.0)
	# Right page lifts and lands on the left (or back).
	var a := lerpf(0.0, PI, smoothstep(0.0, 1.0, t))
	leaf.rotation.z = a if _dir > 0 else PI - a
	leaf.position.y = 0.0012 + sin(t * PI) * 0.004
	if t >= 1.0: _flip = 0.0; leaf.visible = false
