## The room as data, the same shape as the web corner's layout (so an existing layout carries over):
## the room's size, door and windows on the walls, furniture, avatar, and books you've moved.
## Positions in metres, room centre at 0,0; x east, z south; rot = yaw in radians (front faces +z).
class_name Layout
extends RefCounted

const KEY := "sim.layout.v1"
const WINDOW_STYLES := ["casement", "sash", "arched", "picture", "round", "french"]
static var _n := 0

static func new_id(p := "i") -> String:
	_n += 1
	return p + String.num_int64(Time.get_ticks_msec(), 36) + String.num_int64(_n, 36)

static func default_layout() -> Dictionary:
	return {
		"v": 1,
		"room": {"w": 4.2, "d": 3.6, "h": 2.7, "wallColor": 0xf4d7b0, "floor": "oak", "accentWall": "N", "accentColor": 0xbfe3d4},
		"door": {"wall": "W", "at": 2.85, "width": 0.86, "height": 2.08, "hinge": "left", "color": 0xf7f1e4},
		"windows": [{"id": "w1", "wall": "E", "at": 1.5, "width": 1.3, "height": 1.35, "sill": 0.82, "style": "casement", "color": 0xfff8ea}],
		"items": [
			{"id": "b1", "type": "billy", "variant": "80x202", "color": "white", "x": -1.4, "z": -1.66, "rot": 0.0},
			{"id": "b2", "type": "billy", "variant": "80x202", "color": "white", "x": -0.6, "z": -1.66, "rot": 0.0},
			{"id": "b3", "type": "billy", "variant": "40x202", "color": "white", "x": 0.0, "z": -1.66, "rot": 0.0},
			{"id": "b4", "type": "billy", "variant": "ext80", "color": "white", "on": "b1"},
			{"id": "b5", "type": "billy", "variant": "ext80", "color": "white", "on": "b2"},
			{"id": "b6", "type": "billy", "variant": "ext40", "color": "white", "on": "b3"},
			{"id": "pl", "type": "plant", "x": 0.55, "z": -1.45, "rot": 0.0, "model": 0},
			{"id": "a1", "type": "armchair", "x": 1.35, "z": 0.55, "rot": -2.25, "color": 0xf0645a, "model": 0},
			{"id": "s1", "type": "sidetable", "x": 1.72, "z": -0.35, "rot": 0.0, "model": 0},
			{"id": "v1", "type": "vase", "on": "s1", "color": 0x5cc4bd, "model": 0},
			{"id": "l1", "type": "floorlamp", "x": 1.78, "z": 1.45, "rot": 0.0, "color": 0xffe08a},
			{"id": "c1", "type": "curtains", "window": "w1", "color": 0xf7a8c4},
			{"id": "r1", "type": "rug", "x": 0.2, "z": 0.45, "rot": 0.0, "color": 0xc8a8f0, "variant": "round"},
			{"id": "d1", "type": "sofa", "x": -0.35, "z": 1.3, "rot": PI, "color": 0x5cc4bd, "model": 0},
			{"id": "t1", "type": "coffeetable", "x": -0.3, "z": 0.35, "rot": 0.0, "model": 2},
			{"id": "p1", "type": "painting", "wall": "S", "at": 2.0, "y": 1.6, "model": 1},
			{"id": "p2", "type": "painting", "wall": "W", "at": 1.1, "y": 1.5, "model": 2},
			{"id": "k1", "type": "ceilinglamp", "x": 0.0, "z": 0.2, "rot": 0.0, "model": 1},
		],
		"avatar": {},
		"books": {},
		"you": {"x": 0.6, "z": -0.4, "yaw": PI / 2},
	}

## Ours first; else the web corner's layout from Readync; else the starting room.
static func load_layout(from_app = null) -> Dictionary:
	for s in [Bridge.recall(KEY), from_app]:
		var l = s
		if s is String and s != "": l = JSON.parse_string(s)
		if l is Dictionary and l.get("room") is Dictionary:
			return _fill(l)
	return default_layout()

static func _fill(l: Dictionary) -> Dictionary:
	var d := default_layout()
	for k in d: if not l.has(k) or l[k] == null: l[k] = d[k]
	if not (l.avatar is Dictionary): l.avatar = {}
	if not (l.books is Dictionary): l.books = {}
	if not (l.get("hidden") is Array): l.hidden = []
	# Pieces the web corner had that the sim names differently.
	for it in l.items:
		if it.get("type") == "beanbag": it.type = "ottoman"
		if it.get("type") == "painting" and it.get("variant") is String: it.erase("variant")
	return l

static var _pending: Dictionary
static var _timer: SceneTreeTimer
static func save(l: Dictionary, now := false) -> void:
	_pending = l
	if now: Bridge.remember(KEY, JSON.stringify(l)); return
	if _timer: return
	_timer = Engine.get_main_loop().create_timer(0.5)
	_timer.timeout.connect(func():
		_timer = null
		Bridge.remember(KEY, JSON.stringify(_pending)))

## A wall's start corner, direction along it, inward normal and length.
static func wall_frame(room: Dictionary, wall: String) -> Dictionary:
	var hw: float = room.w / 2.0
	var hd: float = room.d / 2.0
	match wall:
		"N": return {"a": Vector3(-hw, 0, -hd), "dir": Vector3(1, 0, 0), "n": Vector3(0, 0, 1), "len": float(room.w)}
		"S": return {"a": Vector3(-hw, 0, hd), "dir": Vector3(1, 0, 0), "n": Vector3(0, 0, -1), "len": float(room.w)}
		"W": return {"a": Vector3(-hw, 0, -hd), "dir": Vector3(0, 0, 1), "n": Vector3(1, 0, 0), "len": float(room.d)}
		_: return {"a": Vector3(hw, 0, -hd), "dir": Vector3(0, 0, 1), "n": Vector3(-1, 0, 0), "len": float(room.d)}

## A point on a wall's inner face: "at" metres along it, y up, pushed off the wall by "off".
static func on_wall(room: Dictionary, wall: String, at: float, y := 0.0, off := 0.0) -> Transform3D:
	var f := wall_frame(room, wall)
	var p: Vector3 = f.a + f.dir * at + f.n * off + Vector3(0, y, 0)
	return Transform3D(Basis.looking_at(f.n, Vector3.UP, true), p)

static func item(l: Dictionary, id: String) -> Dictionary:
	for it in l.items: if it.id == id: return it
	return {}

static func col(v, fallback := Color.WHITE) -> Color:
	if v is float or v is int: return Color.hex((int(v) << 8) | 0xff)
	if v is String and v.begins_with("#"): return Color(v)
	return fallback
