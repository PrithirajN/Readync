## Your books in the room. By default they stand on the BILLYs grouped by genre (then author),
## spines out with titles; books you're reading wait on the coffee table. Any book you move stays
## where you put it (saved in the layout, relative to the furniture it's on).
class_name Books
extends Node3D

const SHADER := preload("res://shaders/book.gdshader")
const FONT := preload("res://fonts/inter.ttf")
var l: Dictionary
var fur: Furniture
var by_id := {} # id -> data
var nodes := {} # id -> Node3D
static var _unit: ArrayMesh
static var _covers := {}
var held := "" # the book in your hands (not in the room)

func setup(layout: Dictionary, furniture: Furniture, books: Array) -> void:
	l = layout; fur = furniture
	by_id.clear()
	for b in books: by_id[String(b.id)] = b

func build() -> void:
	for c in get_children(): c.free()
	nodes.clear()
	var auto := []
	var hidden: Array = l.get("hidden", [])
	for id in _order():
		if id == held or id in hidden: continue
		var p = l.books.get(id)
		if p is Dictionary and fur.nodes.has(p.get("host", "")):
			_put(id, p)
		else: auto.append(id)
	_fill_shelves(auto)

## Genre, then author's surname, then title; reading ones first so they're easy to find.
func shown_count() -> int:
	return nodes.size()

func _order() -> Array:
	var ids := by_id.keys()
	ids.sort_custom(func(a, b):
		var x: Dictionary = by_id[a]; var y: Dictionary = by_id[b]
		var gx := _genre(x); var gy := _genre(y)
		if gx != gy: return gx < gy
		var ax := String(x.get("author", "")).get_slice(" ", String(x.get("author", "")).count(" "))
		var ay := String(y.get("author", "")).get_slice(" ", String(y.get("author", "")).count(" "))
		if ax != ay: return ax < ay
		return String(x.get("title", "")) < String(y.get("title", "")))
	return ids

static func _genre(b: Dictionary) -> String:
	var g = b.get("genres", [])
	if g is Array and not g.is_empty(): return String(g[0])
	return "~" # unknown last

## Book size from its pages: paperback-ish heights varied a little, manga smaller.
func size_of(id: String) -> Vector3:
	var b: Dictionary = by_id.get(id, {})
	var pages := int(b.get("pages", 0)) if b.get("pages") != null else 0
	if pages <= 0: pages = 320
	var h := hash(id)
	var manga: bool = b.get("manga", false) == true
	var height := 0.18 if manga else 0.198 + float(h % 5) * 0.009
	var depth := 0.128 if manga else 0.13 + float((h >> 3) % 3) * 0.008
	var thick := clampf(pages * 0.000105 + 0.006, 0.01, 0.075)
	return Vector3(thick, height, depth)

## Fills shelves in reading order, left to right, top shelf first; skips space moved books took.
func _fill_shelves(ids: Array) -> void:
	# Coffee table first: up to three books you're reading, stacked.
	var reading := ids.filter(func(i): return String(by_id[i].get("status", "")) == "reading")
	var table := ""
	for it in l.items: if it.type == "coffeetable" and fur.nodes.has(it.id): table = it.id; break
	if table != "":
		var y := 0.0
		for i in reading.slice(0, 3):
			var s := size_of(i)
			_put(i, {"host": table, "p": [0.05 * (y * 40.0 - 0.5), fur.info[table].get("top", 0.45) + y + s.x / 2.0, 0.0], "r": 0.25 - y * 6.0, "lie": true}, false)
			y += s.x
			ids.erase(i)
	var comps := _compartments()
	var ci := 0
	var x := 0.0
	for id in ids:
		var s := size_of(id)
		while ci < comps.size():
			var c: Dictionary = comps[ci]
			if s.y > c.top - c.y - 0.008: ci += 1; x = 0.0; continue
			x = _skip_taken(c, x, s.x)
			if c.x0 + x + s.x <= c.x1 - 0.004: break
			ci += 1; x = 0.0
		if ci >= comps.size(): break # full: the rest stay in Readync
		var c: Dictionary = comps[ci]
		var lean := 0.0
		var p := Vector3(c.x0 + x + s.x / 2.0 + 0.002, c.y, c.z + c.depth - s.z / 2.0 - 0.012)
		_put(id, {"host": c.host, "p": [p.x, p.y, p.z], "r": 0.0, "lie": false, "lean": lean}, false)
		x += s.x + 0.0015

func _skip_taken(c: Dictionary, x: float, w: float) -> float:
	for t in c.get("taken", []):
		if x + w > t[0] - c.x0 and x < t[1] - c.x0: x = t[1] - c.x0 + 0.002
	return x

## Every shelf in the room, in reading order: columns left to right (as you face them), within a
## column the extension's shelf first, then top to bottom.
func _compartments() -> Array:
	var cols := []
	for it in l.items:
		if it.type == "billy" and not it.has("on") and fur.nodes.has(it.id): cols.append(it)
	cols.sort_custom(func(a, b):
		var na: Node3D = fur.nodes[a.id]; var nb: Node3D = fur.nodes[b.id]
		var sa := na.global_transform.origin; var sb := nb.global_transform.origin
		# Left to right as seen facing each bookcase: project on its own right vector.
		return (sa.x - sb.x) + (sa.z - sb.z) * 0.001 < 0.0)
	var out := []
	for col in cols:
		var stack := [col.id]
		for it in l.items: if it.get("on", "") == col.id and it.type == "billy": stack.push_front(it.id)
		for hid in stack:
			var cs: Array = fur.info[hid].comps.duplicate()
			cs.reverse()
			for c in cs:
				var cc: Dictionary = c.duplicate(); cc.host = hid
				cc.taken = []
				for bid in l.books:
					var p = l.books[bid]
					if p is Dictionary and p.get("host", "") == hid and not p.get("lie", false) and absf(float(p.p[1]) - cc.y) < 0.02:
						var bw := size_of(bid).x
						cc.taken.append([float(p.p[0]) - bw / 2.0, float(p.p[0]) + bw / 2.0])
				cc.wy = (fur.nodes[hid] as Node3D).global_position.y + float(cc.y)
				cc.col = cols.find(col)
				out.append(cc)
	# Easiest to reach first: the shelf rows nearest eye level (about 1.2 m), each row left to right
	# across the bookcases; then the rows further up and down.
	out.sort_custom(func(a, b):
		var da := absf(float(a.wy) + 0.12 - 1.2); var db := absf(float(b.wy) + 0.12 - 1.2)
		var ra := int(da / 0.2); var rb := int(db / 0.2)
		if ra != rb: return ra < rb
		if absf(a.wy - b.wy) > 0.05: return a.wy > b.wy
		return int(a.col) < int(b.col))
	return out

## Puts a book on a host at a local position. lie: flat (cover up), else standing spine out.
func _put(id: String, p: Dictionary, _saved := true) -> void:
	var host: Node3D = fur.nodes.get(p.host)
	if host == null: return
	var n := make_book(id)
	host.add_child(n)
	var s := size_of(id)
	var pos := Vector3(float(p.p[0]), float(p.p[1]), float(p.p[2]))
	if p.get("lie", false):
		n.transform = Transform3D(Basis(Vector3.UP, float(p.get("r", 0.0))) * Basis(Vector3.FORWARD, PI / 2), pos)
	else:
		n.transform = Transform3D(Basis(Vector3.UP, float(p.get("r", 0.0))) * Basis(Vector3.FORWARD, float(p.get("lean", 0.0))), pos)
	n.set_meta("host", p.host)
	nodes[id] = n

## A book: the shaped mesh, a pick box, and the title on the spine. Origin at the bottom middle.
func make_book(id: String) -> Node3D:
	var b: Dictionary = by_id.get(id, {})
	var s := size_of(id)
	var root := Node3D.new(); root.name = "Book"
	var mi := MeshInstance3D.new(); mi.mesh = unit(); mi.scale = s; mi.position.y = s.y / 2.0
	var m := ShaderMaterial.new(); m.shader = SHADER
	var tex := cover(String(b.get("cover", "")))
	var spine := _fallback_colour(id)
	if tex:
		m.set_shader_parameter("cover", tex); m.set_shader_parameter("has_cover", true)
		spine = tex.get_meta("spine", spine)
	else:
		m.set_shader_parameter("base", spine)
	mi.material_override = m
	mi.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	root.add_child(mi)
	# Title down the spine, light or dark against it.
	var title := String(b.get("title", ""))
	if title != "" and s.x >= 0.012:
		var lb := Label3D.new()
		var th := minf(s.x * 0.5, 0.011)
		lb.font = FONT; lb.font_size = 40; lb.pixel_size = th / 40.0 * 1.25
		var maxc := int((s.y * 0.82) / (th * 0.62))
		lb.text = title if title.length() <= maxc else title.substr(0, maxc - 1).strip_edges() + "…"
		lb.modulate = Color("1b1622") if spine.get_luminance() > 0.55 else Color("fff8ec")
		lb.outline_size = 0
		lb.shaded = false; lb.double_sided = false; lb.alpha_cut = Label3D.ALPHA_CUT_DISCARD
		lb.texture_filter = BaseMaterial3D.TEXTURE_FILTER_LINEAR_WITH_MIPMAPS
		lb.rotation = Vector3(0, 0, -PI / 2)
		lb.position = Vector3(0, s.y / 2.0, s.z / 2.0 + 0.0008)
		root.add_child(lb)
	var sb := StaticBody3D.new(); sb.collision_layer = 16; sb.collision_mask = 0
	var cs := CollisionShape3D.new(); var bs := BoxShape3D.new(); bs.size = s + Vector3(0.004, 0, 0); cs.shape = bs; cs.position.y = s.y / 2.0
	sb.add_child(cs); root.add_child(sb)
	sb.set_meta("book", id)
	return root

static func _fallback_colour(id: String) -> Color:
	var pal := [Color("e8604c"), Color("3f6e8c"), Color("f2b84b"), Color("5c9e7a"), Color("9c5aa8"), Color("2f2a44"), Color("f7a8c4"), Color("8fd1f2"), Color("c45b2f"), Color("ece2cc")]
	return pal[hash(id) % pal.size()]

## Cover images from Readync's cache (a file path). The spine colour is the middle strip's average.
static func cover(path: String) -> Texture2D:
	if path == "": return null
	if _covers.has(path): return _covers[path]
	var img := Image.new()
	var ok := img.load(path) == OK if FileAccess.file_exists(path) else false
	var t: ImageTexture = null
	if ok:
		if img.get_width() > 512: img.resize(512, int(512.0 * img.get_height() / img.get_width()))
		img.generate_mipmaps()
		t = ImageTexture.create_from_image(img)
		var acc := Color(0, 0, 0)
		var n := 0
		for j in 12:
			var px := img.get_pixel(int(img.get_width() * 0.5), int(img.get_height() * (j + 0.5) / 12.0))
			acc += px; n += 1
		t.set_meta("spine", Color(acc.r / n, acc.g / n, acc.b / n))
	_covers[path] = t
	return t

## A unit book: spine on +z (the cover's middle strip), boards on ±x (the whole cover), pages
## on top, bottom and the fore-edge (-z), marked with COLOR.r = 1.
static func unit() -> ArrayMesh:
	if _unit: return _unit
	var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES)
	var h := 0.5
	# face: normal, u axis, v axis, uv rect [u0,u1], page?
	var faces := [
		[Vector3(0, 0, 1), Vector3(1, 0, 0), Vector3(0, 1, 0), 0.44, 0.56, false], # spine
		[Vector3(1, 0, 0), Vector3(0, 0, -1), Vector3(0, 1, 0), 0.0, 1.0, false], # front board
		[Vector3(-1, 0, 0), Vector3(0, 0, 1), Vector3(0, 1, 0), 0.0, 1.0, false], # back board
		[Vector3(0, 0, -1), Vector3(-1, 0, 0), Vector3(0, 1, 0), 0.0, 1.0, true], # fore-edge
		[Vector3(0, 1, 0), Vector3(1, 0, 0), Vector3(0, 0, -1), 0.0, 1.0, true], # head
		[Vector3(0, -1, 0), Vector3(1, 0, 0), Vector3(0, 0, 1), 0.0, 1.0, true], # tail
	]
	for f in faces:
		var n: Vector3 = f[0]; var u: Vector3 = f[1]; var v: Vector3 = f[2]
		var c := Color(1, 0, 0) if f[5] else Color(0, 0, 0)
		var pts := []
		for k in [[-1, -1], [1, -1], [1, 1], [-1, 1]]:
			var p: Vector3 = n * h + u * h * k[0] + v * h * k[1]
			var uv := Vector2(lerpf(f[3], f[4], (k[0] + 1) / 2.0), 1.0 - (k[1] + 1) / 2.0)
			pts.append([p, uv])
		for k in [0, 2, 1, 0, 3, 2]:
			st.set_normal(n); st.set_color(c); st.set_uv(pts[k][1]); st.add_vertex(pts[k][0])
	_unit = st.commit()
	return _unit

## Takes a book off wherever it is, into your hands.
func take(id: String) -> void:
	if nodes.has(id): nodes[id].queue_free(); nodes.erase(id)
	held = id

## Puts the held book on a host at a local position; remembered.
func put(host: String, local: Vector3, yaw: float, lie: bool) -> void:
	if held == "": return
	var id := held
	held = ""
	var p := {"host": host, "p": [snappedf(local.x, 0.001), snappedf(local.y, 0.001), snappedf(local.z, 0.001)], "r": snappedf(yaw, 0.01), "lie": lie}
	l.books[id] = p
	_put(id, p)

## The highest point of books lying near a spot on a host (to stack on).
func stack_top(host: String, local: Vector3) -> float:
	var top := local.y
	for id in nodes:
		var n: Node3D = nodes[id]
		if n.get_meta("host", "") != host: continue
		var p: Dictionary = l.books.get(id, {})
		var lie: bool = p.get("lie", false) if not p.is_empty() else absf(n.transform.basis.y.y) < 0.5
		if not lie: continue
		var o := n.transform.origin
		if Vector2(o.x - local.x, o.z - local.z).length() < 0.12:
			top = maxf(top, o.y + size_of(id).x / 2.0)
	return top
