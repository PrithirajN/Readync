## Everything you can put in the room. Real models (Poly Haven, CC0) at their real sizes, a few
## made here (BILLY, rugs, curtains, floor lamp). "seat"/"lie": where you sit or lie, in the
## model's own space. "top": height you can put a book on. Colours tint the fabric or paint.
class_name Catalog
extends RefCounted

const PH := "res://assets/ph/models/%s/%s_1k.gltf"

const BILLY := {
	"80x202": {"w": 0.8, "d": 0.28, "h": 2.02, "shelves": 6, "name": "BILLY 80×28×202"},
	"40x202": {"w": 0.4, "d": 0.28, "h": 2.02, "shelves": 6, "name": "BILLY 40×28×202"},
	"80x106": {"w": 0.8, "d": 0.28, "h": 1.06, "shelves": 3, "name": "BILLY 80×28×106"},
	"40x106": {"w": 0.4, "d": 0.28, "h": 1.06, "shelves": 3, "name": "BILLY 40×28×106"},
	"ext80": {"w": 0.8, "d": 0.28, "h": 0.35, "shelves": 1, "ext": true, "name": "Height extension 80×28×35"},
	"ext40": {"w": 0.4, "d": 0.28, "h": 0.35, "shelves": 1, "ext": true, "name": "Height extension 40×28×35"},
}
const BILLY_COLORS := {
	"white": {"name": "White", "c": 0xf6f1e8},
	"black-oak": {"name": "Black oak effect", "c": 0x3a302e},
	"oak": {"name": "Oak effect", "c": 0xdcb47e},
	"walnut": {"name": "Brown walnut effect", "c": 0x86593c},
	"blue": {"name": "Blue", "c": 0x5c7fae},
}
const PASTELS := [0xf0645a, 0xf7a8c4, 0xffb36b, 0xffe08a, 0xa8e06b, 0x5cc4bd, 0x8fd1f2, 0x9fb4ff, 0xc8a8f0, 0xf6f1e8, 0x6b5b95, 0x3f6e8c]

## model: [name, tint material match ("" = whole model, null = never tint)]
const TYPES := {
	"billy": {"name": "BILLY bookcase", "group": "Shelves", "place": "floor"},
	"sofa": {"name": "Sofa", "group": "Sit & lie", "place": "floor", "models": [["sofa_02", ""], ["Sofa_01", ""], ["sofa_03", "sofa_03"], ["vintage_day_bed", ""]],
		"seat": 0.44, "lie": true, "seats": 2},
	"armchair": {"name": "Armchair", "group": "Sit & lie", "place": "floor", "models": [["ArmChair_01", ""], ["modern_arm_chair_01", "pillow"], ["mid_century_lounge_chair", ""], ["GreenChair_01", ""], ["Rockingchair_01", null]],
		"seat": 0.45},
	"chair": {"name": "Chair", "group": "Sit & lie", "place": "floor", "models": [["dining_chair_02", null], ["painted_wooden_chair_01", ""], ["gallinera_chair", null], ["SchoolDesk_01", null]],
		"seat": 0.47},
	"bed": {"name": "Bed", "group": "Sit & lie", "place": "floor", "models": [["GothicBed_01", null]], "seat": 0.55, "lie": true},
	"ottoman": {"name": "Ottoman", "group": "Sit & lie", "place": "floor", "models": [["Ottoman_01", ""]], "seat": 0.42, "top": 0.43},
	"coffeetable": {"name": "Coffee table", "group": "Tables", "place": "floor", "models": [["CoffeeTable_01", null], ["coffee_table_round_01", null], ["modern_coffee_table_01", null], ["small_wooden_table_01", null]], "top": -1.0},
	"desk": {"name": "Desk", "group": "Tables", "place": "floor", "models": [["metal_office_desk", null]], "top": -1.0},
	"sidetable": {"name": "Side table", "group": "Tables", "place": "floor", "models": [["side_table_01", null], ["side_table_tall_01", null], ["ClassicNightstand_01", null]], "top": -1.0},
	"cabinet": {"name": "Cabinet", "group": "Tables", "place": "floor", "models": [["drawer_cabinet", null], ["wooden_display_shelves_01", null], ["wooden_bookshelf_worn", null], ["Shelf_01", null]]},
	"floorlamp": {"name": "Floor lamp", "group": "Light", "place": "floor", "light": Vector3(0, 1.45, 0)},
	"tablelamp": {"name": "Table lamp", "group": "Light", "place": "on", "models": [["desk_lamp_arm_01", null], ["vintage_oil_lamp", null], ["industrial_pipe_lamp", null], ["Lantern_01", null]], "light": Vector3(0, 0.35, 0)},
	"ceilinglamp": {"name": "Ceiling lamp", "group": "Light", "place": "ceiling", "models": [["Chandelier_02", null], ["modern_ceiling_lamp_01", null]], "light": Vector3(0, 0.3, 0)},
	"curtains": {"name": "Curtains", "group": "Soft", "place": "window"},
	"rug": {"name": "Rug", "group": "Soft", "place": "floor", "variants": ["round", "rect", "runner"]},
	"pillows": {"name": "Cushions", "group": "Soft", "place": "on", "models": [["throw_pillows_01", ""]]},
	"vase": {"name": "Vase", "group": "Little things", "place": "on", "models": [["ceramic_vase_01", ""], ["ceramic_vase_02", ""], ["ceramic_vase_03", ""], ["ceramic_vase_04", ""], ["antique_ceramic_vase_01", null], ["brass_vase_01", null], ["jug_01", null]]},
	"plant": {"name": "Plant", "group": "Little things", "place": "floor", "models": [["potted_plant_01", null], ["potted_plant_02", null], ["ceramic_pot", null]]},
	"smallplant": {"name": "Small plant", "group": "Little things", "place": "on", "models": [["potted_plant_04", null]]},
	"clock": {"name": "Clock", "group": "Little things", "place": "on", "models": [["mantel_clock_01", null], ["alarm_clock_01", null]]},
	"tallclock": {"name": "Grandfather clock", "group": "Little things", "place": "floor", "models": [["vintage_grandfather_clock_01", null]]},
	"curio": {"name": "Curio", "group": "Little things", "place": "on", "models": [["chess_set", null], ["carved_wooden_elephant", null], ["marble_bust_01", null], ["wooden_bowl_01", null], ["wicker_basket_01", null], ["vintage_electric_kettle", null], ["rubber_duck_toy", null], ["standing_picture_frame_01", null], ["standing_picture_frame_02", null], ["book_encyclopedia_set_01", null]]},
	"cosy": {"name": "Mug, candle…", "group": "Little things", "place": "on", "models": [["q:Mug", null], ["q:Candle_1", null], ["q:Candle_2", null], ["q:CandleStick", null], ["q:CandleStick_Triple", null], ["q:Book_Stack_1", null], ["q:Book_Stack_2", null], ["q:Scroll_1", null], ["q:Vase_2", ""], ["q:Vase_4", ""], ["q:Pot_1_Lid", null], ["q:Bottle_1", null]]},
	"painting": {"name": "Painting", "group": "Walls", "place": "wall", "models": [["fancy_picture_frame_01", null], ["hanging_picture_frame_01", null], ["hanging_picture_frame_02", null], ["hanging_picture_frame_03", null], ["ornate_mirror_01", null]]},
	"wallclock": {"name": "Wall clock", "group": "Walls", "place": "wall", "models": [["wall_clock", null]]},
}
const GROUPS := ["Shelves", "Sit & lie", "Tables", "Light", "Soft", "Little things", "Walls"]

static func model_path(type: String, i: int) -> String:
	var ms: Array = TYPES[type].get("models", [])
	if ms.is_empty(): return ""
	var m: Array = ms[clampi(i, 0, ms.size() - 1)]
	var n := String(m[0])
	if n.begins_with("q:"): return "res://assets/q/fantasy-props-megakit/Exports/glTF/%s.gltf" % n.substr(2)
	return PH % [n, n]

static func tint_match(type: String, i: int):
	var ms: Array = TYPES[type].get("models", [])
	if ms.is_empty(): return ""
	return ms[clampi(i, 0, ms.size() - 1)][1]

static func model_count(type: String) -> int:
	return TYPES[type].get("models", []).size()
