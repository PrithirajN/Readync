## IKEA BILLY, built to its real measurements: 1.5 cm sides and shelves, a 1.8 cm top, a recessed
## plinth, a thin back panel, the row of shelf-pin holes. Returns the shelf compartments too,
## so books know where they can stand.
class_name Billy
extends RefCounted

static func build(variant: String, color: String) -> Dictionary:
	var spec: Dictionary = Catalog.BILLY.get(variant, Catalog.BILLY["80x202"])
	var root := Node3D.new()
	var w: float = spec.w
	var d: float = spec.d
	var h: float = spec.h
	var c := Layout.col(Catalog.BILLY_COLORS.get(color, Catalog.BILLY_COLORS.white).c)
	var woody: bool = color in ["oak", "walnut", "black-oak"]
	var o := {"rim": 0.12}
	if woody:
		o["albedo_tex"] = Tex.get_map("wood_floor", "diff"); o["tint"] = c; o["tint_amount"] = 0.75; o["world_uv"] = true; o["uv_scale"] = Vector2(1.2, 1.2)
	var board := Look.toon(c if not woody else Color.WHITE, o)
	var inner := Look.toon((c if not woody else c).darkened(0.06), o if woody else {"rim": 0.05})
	var ext: bool = spec.get("ext", false)
	var side := 0.015
	var top := 0.018
	var plinth := 0.0 if ext else 0.06
	_box(root, Vector3(side, h, d), Vector3(-w / 2 + side / 2, h / 2, 0), board)
	_box(root, Vector3(side, h, d), Vector3(w / 2 - side / 2, h / 2, 0), board)
	_box(root, Vector3(w, top, d), Vector3(0, h - top / 2, 0), board)
	if not ext:
		_box(root, Vector3(w - side * 2, plinth, 0.015), Vector3(0, plinth / 2, d / 2 - 0.03), board) # kick plate
		_box(root, Vector3(w - side * 2, 0.016, d - 0.01), Vector3(0, plinth + 0.008, 0.0), board) # bottom shelf
	_box(root, Vector3(w - side * 2, h - plinth - top, 0.004), Vector3(0, plinth + (h - plinth - top) / 2, -d / 2 + 0.004), inner)
	# Shelves, evenly spaced as the pins usually end up.
	var comps := []
	var n: int = spec.shelves
	var y0 := plinth + 0.016
	var y1 := h - top
	var gap := (y1 - y0) / n
	for i in n:
		var a := y0 + gap * i
		if i > 0: _box(root, Vector3(w - side * 2 - 0.002, 0.016, d - 0.02), Vector3(0, a, 0.0), board)
		comps.append({"y": a + (0.008 if i > 0 else 0.0), "top": a + gap - (0.008 if i < n - 1 else 0.0), "x0": -w / 2 + side, "x1": w / 2 - side, "z": -d / 2 + 0.01, "depth": d - 0.03})
	# Shelf-pin holes: tiny dark dots down the inside of each side.
	var pin := Look.toon(c.darkened(0.45))
	var mm := MultiMesh.new(); mm.transform_format = MultiMesh.TRANSFORM_3D
	var cyl := CylinderMesh.new(); cyl.top_radius = 0.0025; cyl.bottom_radius = 0.0025; cyl.height = 0.002; cyl.radial_segments = 6; cyl.rings = 1
	mm.mesh = cyl
	var holes := []
	var yy := y0 + 0.05
	while yy < y1 - 0.04:
		for sx in [-1, 1]:
			for zz in [-d / 2 + 0.05, d / 2 - 0.05]:
				holes.append(Transform3D(Basis(Vector3(0, 0, 1), PI / 2), Vector3(sx * (w / 2 - side - 0.0005), yy, zz)))
		yy += 0.032
	mm.instance_count = holes.size()
	for i in holes.size(): mm.set_instance_transform(i, holes[i])
	var mmi := MultiMeshInstance3D.new(); mmi.multimesh = mm; mmi.material_override = pin; mmi.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	root.add_child(mmi)
	return {"node": root, "comps": comps, "size": Vector3(w, h, d)}

static func _box(p: Node3D, s: Vector3, at: Vector3, m: Material) -> void:
	var mi := MeshInstance3D.new(); var b := BoxMesh.new(); b.size = s; mi.mesh = b; mi.material_override = m
	p.add_child(mi); mi.position = at
