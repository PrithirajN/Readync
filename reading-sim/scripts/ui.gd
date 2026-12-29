## The sim's controls, in the comic style: cream cards with a thick ink border and a hard drop
## shadow, Young Serif for headings, Inter for the rest. Built in code.
class_name SimUI
extends CanvasLayer

const INK := Color("1b1622")
const CREAM := Color("fff4e0")
const PINK := Color("f7a8c4")
const MINT := Color("9fe0bf")
const SUN := Color("ffe08a")
const SKY := Color("8fd1f2")
var main
var root: Control
var third := false
var stick: Stick
var bar: Control
var tabs := {}
var act_box: PanelContainer
var held_box: PanelContainer
var state_box: HBoxContainer
var reader_box: PanelContainer
var sheet: PanelContainer
var light_btn: Button
var cam_btn: Button
var _reader := {}
var _toast: Label
var serif: Font
var sans: Font

func setup() -> void:
	serif = load("res://fonts/book_youngserif.ttf")
	sans = load("res://fonts/inter.ttf")
	root = Control.new(); root.set_anchors_preset(Control.PRESET_FULL_RECT); root.mouse_filter = Control.MOUSE_FILTER_IGNORE
	add_child(root)
	root.theme = _theme()
	_top()
	stick = Stick.new(); root.add_child(stick)
	stick.set_anchors_preset(Control.PRESET_BOTTOM_LEFT); stick.position = Vector2(18, -190); stick.size = Vector2(150, 150)
	stick.anchor_top = 1; stick.anchor_bottom = 1; stick.offset_top = -196; stick.offset_bottom = -46; stick.offset_left = 18; stick.offset_right = 168
	stick.moved.connect(func(v): main.player.move = v; if v != Vector2.ZERO: main._goto = null)
	act_box = _card(); root.add_child(act_box); _bottom(act_box, 186); act_box.visible = false
	held_box = _card(Color("fff9ee")); root.add_child(held_box); held_box.visible = false
	held_box.set_anchors_preset(Control.PRESET_TOP_WIDE); held_box.offset_top = 112; held_box.offset_left = 12; held_box.offset_right = -12
	state_box = HBoxContainer.new(); root.add_child(state_box); state_box.alignment = BoxContainer.ALIGNMENT_END
	state_box.set_anchors_preset(Control.PRESET_BOTTOM_RIGHT); state_box.anchor_left = 0; state_box.offset_left = 180; state_box.offset_right = -14; state_box.offset_top = -110; state_box.offset_bottom = -52
	state_box.add_theme_constant_override("separation", 8)
	reader_box = _card(); root.add_child(reader_box); reader_box.visible = false
	reader_box.set_anchors_preset(Control.PRESET_TOP_WIDE); reader_box.offset_top = 112; reader_box.offset_left = 10; reader_box.offset_right = -10
	sheet = _card(); root.add_child(sheet); sheet.visible = false
	_bottom(sheet, 10); sheet.offset_left = 8; sheet.offset_right = -8
	_toast = Label.new(); root.add_child(_toast); _toast.set_anchors_preset(Control.PRESET_CENTER_TOP); _toast.offset_top = 170
	_toast.add_theme_color_override("font_color", INK); _toast.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER; _toast.visible = false
	on_mode("walk")
	on_state()
	toast("Drag to look · stick to walk · tap things")

func stick_active() -> bool: return stick.active

# --- style -------------------------------------------------------------------------------------

func _box(c: Color, r := 16, border := 3, shadow := 4) -> StyleBoxFlat:
	var s := StyleBoxFlat.new()
	s.bg_color = c; s.set_corner_radius_all(r); s.set_border_width_all(border); s.border_color = INK
	s.shadow_color = INK; s.shadow_size = 1; s.shadow_offset = Vector2(0, shadow)
	s.content_margin_left = 12; s.content_margin_right = 12; s.content_margin_top = 8; s.content_margin_bottom = 8
	s.anti_aliasing = true
	return s

func _theme() -> Theme:
	var t := Theme.new()
	t.default_font = sans; t.default_font_size = 15
	t.set_stylebox("normal", "Button", _box(CREAM, 14, 3, 3))
	t.set_stylebox("hover", "Button", _box(CREAM, 14, 3, 3))
	var p := _box(SUN, 14, 3, 1); p.content_margin_top = 10; p.content_margin_bottom = 6
	t.set_stylebox("pressed", "Button", p)
	t.set_stylebox("focus", "Button", StyleBoxEmpty.new())
	t.set_stylebox("disabled", "Button", _box(Color("eadfcb"), 14, 3, 3))
	t.set_color("font_color", "Button", INK); t.set_color("font_hover_color", "Button", INK); t.set_color("font_pressed_color", "Button", INK); t.set_color("font_focus_color", "Button", INK)
	t.set_color("font_disabled_color", "Button", Color(INK, 0.4))
	t.set_stylebox("panel", "PanelContainer", _box(CREAM, 20, 3, 5))
	t.set_color("font_color", "Label", INK)
	t.set_font_size("font_size", "Button", 15)
	return t

func _card(c := CREAM) -> PanelContainer:
	var p := PanelContainer.new()
	if c != CREAM: p.add_theme_stylebox_override("panel", _box(c, 20, 3, 5))
	return p

func _bottom(p: Control, gap: int) -> void:
	p.anchor_left = 0; p.anchor_right = 1; p.anchor_top = 1; p.anchor_bottom = 1
	p.offset_left = 12; p.offset_right = -12; p.offset_bottom = -gap; p.offset_top = -gap
	p.grow_vertical = Control.GROW_DIRECTION_BEGIN

func _btn(text: String, cb: Callable, c = null, w := 0) -> Button:
	var b := Button.new(); b.text = text; b.pressed.connect(func(): Bridge.haptic("tick"); cb.call())
	if c != null:
		b.add_theme_stylebox_override("normal", _box(c, 14, 3, 3)); b.add_theme_stylebox_override("hover", _box(c, 14, 3, 3))
	if w > 0: b.custom_minimum_size.x = w
	b.custom_minimum_size.y = 44
	return b

func _title(text: String, size := 20) -> Label:
	var lb := Label.new(); lb.text = text; lb.add_theme_font_override("font", serif); lb.add_theme_font_size_override("font_size", size)
	lb.text_overrun_behavior = TextServer.OVERRUN_TRIM_ELLIPSIS
	return lb

func _small(text: String, a := 0.7) -> Label:
	var lb := Label.new(); lb.text = text; lb.add_theme_font_size_override("font_size", 13); lb.add_theme_color_override("font_color", Color(INK, a))
	lb.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	return lb

func _swatch(c: Color, cb: Callable, on := false) -> Button:
	var b := Button.new(); b.custom_minimum_size = Vector2(30, 30)
	var s := _box(c, 17, 4 if on else 2, 2); s.content_margin_left = 0; s.content_margin_right = 0
	b.add_theme_stylebox_override("normal", s); b.add_theme_stylebox_override("hover", s); b.add_theme_stylebox_override("pressed", s)
	b.pressed.connect(func(): Bridge.haptic("tick"); cb.call())
	return b

func toast(t: String) -> void:
	_toast.text = t; _toast.visible = true
	var lb := _toast
	lb.add_theme_stylebox_override("normal", _box(Color("fff9ee"), 14, 2, 3))
	var tw := create_tween(); lb.modulate.a = 1.0
	tw.tween_interval(2.6); tw.tween_property(lb, "modulate:a", 0.0, 0.5); tw.tween_callback(func(): lb.visible = false)

# --- top bar -----------------------------------------------------------------------------------

func _top() -> void:
	bar = VBoxContainer.new(); root.add_child(bar)
	bar.set_anchors_preset(Control.PRESET_TOP_WIDE); bar.offset_left = 10; bar.offset_right = -10; bar.offset_top = 34
	bar.add_theme_constant_override("separation", 8)
	var row := HBoxContainer.new(); bar.add_child(row); row.add_theme_constant_override("separation", 8)
	row.add_child(_btn("✕", func(): main.leave(), null, 44))
	var t := _title("Reading room", 22); t.size_flags_horizontal = Control.SIZE_EXPAND_FILL; t.vertical_alignment = VERTICAL_ALIGNMENT_CENTER
	row.add_child(t)
	light_btn = _btn("Auto light", func(): light_btn.text = _light_name(main.cycle_light()), SUN)
	row.add_child(light_btn)
	cam_btn = _btn("Eyes", func():
		third = not third; main.player.set_third(third); cam_btn.text = "Behind" if third else "Eyes", SKY)
	row.add_child(cam_btn)
	var seg := HBoxContainer.new(); bar.add_child(seg); seg.add_theme_constant_override("separation", 6)
	for m in [["walk", "Walk"], ["books", "Books"], ["plan", "Plan"], ["furnish", "Furnish"], ["me", "Me"]]:
		var b := _btn(m[1], func(): main.set_mode(m[0]))
		b.size_flags_horizontal = Control.SIZE_EXPAND_FILL; b.toggle_mode = true
		seg.add_child(b); tabs[m[0]] = b

func _light_name(m: String) -> String:
	return {"auto": "Auto light", "day": "Day", "evening": "Evening", "night": "Night"}[m]

func on_mode(m: String) -> void:
	if m != "walk": _toast.visible = false
	for k in tabs: tabs[k].set_pressed_no_signal(k == m)
	stick.visible = m == "walk" and main.player.state == "walk"
	act_box.visible = false
	state_box.visible = m == "walk"
	held_box.visible = m == "walk" and main.books.held != ""
	cam_btn.visible = m == "walk"
	sheet.visible = m in ["plan", "furnish", "me", "books"]
	match m:
		"books": _books()
		"plan": selected(main.sel)
		"furnish": _furnish()
		"me": _me()

# --- walk --------------------------------------------------------------------------------------

func actions(title: String, acts: Array) -> void:
	for c in act_box.get_children(): act_box.remove_child(c); c.queue_free()
	if acts.is_empty(): act_box.visible = false; return
	var v := VBoxContainer.new(); act_box.add_child(v)
	var hdr := HBoxContainer.new(); v.add_child(hdr)
	var t := _title(title, 18); t.size_flags_horizontal = Control.SIZE_EXPAND_FILL; hdr.add_child(t)
	hdr.add_child(_btn("✕", func(): act_box.visible = false, null, 40))
	var flow := HFlowContainer.new(); v.add_child(flow); flow.add_theme_constant_override("h_separation", 8); flow.add_theme_constant_override("v_separation", 8)
	var cols := [PINK, MINT, SUN, SKY]
	for i in acts.size():
		var a: Array = acts[i]
		flow.add_child(_btn(a[0], a[1], cols[i % cols.size()]))
	act_box.visible = true

## Testing: presses the n-th button on the action card.
func press(n: int) -> void:
	var bs := act_box.find_children("*", "Button", true, false)
	var real := bs.filter(func(b): return b.text != "✕")
	if n < real.size(): (real[n] as Button).pressed.emit()

func held(b: Dictionary) -> void:
	for c in held_box.get_children(): held_box.remove_child(c); c.queue_free()
	if b.is_empty(): held_box.visible = false; on_state(); return
	var h := HBoxContainer.new(); held_box.add_child(h); h.add_theme_constant_override("separation", 10)
	var v := VBoxContainer.new(); v.size_flags_horizontal = Control.SIZE_EXPAND_FILL; h.add_child(v)
	v.add_child(_small("In your hands", 0.6))
	var t := _title(String(b.get("title", "")), 17); v.add_child(t)
	held_box.visible = main.mode == "walk"
	on_state()

func on_state() -> void:
	if state_box == null: return
	for c in state_box.get_children(): state_box.remove_child(c); c.queue_free()
	var p = main.player
	stick.visible = main.mode == "walk" and p.state == "walk"
	if main.open_book: return
	if main.books.held != "":
		state_box.add_child(_btn("Open it", func(): main.start_reading(), PINK))
	if p.state != "walk": state_box.add_child(_btn("Get up", func(): p.stand(main._stand_spot()), MINT))

# --- reading -----------------------------------------------------------------------------------

func reader(b: Dictionary) -> void:
	for c in reader_box.get_children(): reader_box.remove_child(c); c.queue_free()
	state_box.visible = false; held_box.visible = false; act_box.visible = false
	stick.visible = main.player.state == "walk" # you can walk while you read
	var v := VBoxContainer.new(); reader_box.add_child(v); v.add_theme_constant_override("separation", 6)
	v.add_child(_title(String(b.get("title", "")), 19))
	v.add_child(_small(String(b.get("author", ""))))
	var pr := ProgressBar.new(); pr.show_percentage = false; pr.custom_minimum_size.y = 12; pr.max_value = 100
	var bg := _box(Color("f1e4cc"), 6, 2, 0); var fg := _box(PINK, 6, 2, 0)
	bg.content_margin_top = 0; bg.content_margin_bottom = 0; fg.content_margin_top = 0; fg.content_margin_bottom = 0
	pr.add_theme_stylebox_override("background", bg); pr.add_theme_stylebox_override("fill", fg)
	v.add_child(pr)
	var info := _small(""); v.add_child(info)
	var row := HBoxContainer.new(); v.add_child(row); row.add_theme_constant_override("separation", 8)
	row.add_child(_btn("‹", func(): main.turn_page(-1), null, 52))
	var tp := _btn("Turn page ›", func(): main.turn_page(1), SUN); tp.size_flags_horizontal = Control.SIZE_EXPAND_FILL; row.add_child(tp)
	row.add_child(_btn("Done", func(): main.stop_reading(), MINT, 84))
	v.add_child(_btn("Open in Readync", func(): main.stop_reading(); Bridge.open_book(String(b.get("id", ""))), SKY))
	_reader = {"bar": pr, "info": info, "b": b}
	reader_box.visible = true
	reader_tick()

func reader_tick() -> void:
	if _reader.is_empty(): return
	var b: Dictionary = _reader.b
	var pages := int(b.get("pages", 0)) if b.get("pages") != null else 0
	var page := int(b.get("page", 0)) if b.get("page") != null else 0
	var pct := float(b.get("percent", 0.0)) if b.get("percent") != null else 0.0
	(_reader.bar as ProgressBar).value = pct
	var secs := int((Time.get_ticks_msec() - main.read_start) / 1000)
	var where := ("page %d of %d" % [page, pages]) if pages > 0 else ("%d%%" % int(pct))
	(_reader.info as Label).text = "%s · reading %d:%02d" % [where, secs / 60, secs % 60]

func reader_done(mins: int) -> void:
	reader_box.visible = false; _reader = {}
	state_box.visible = true
	held(main.books.by_id.get(main.books.held, {}))
	if mins >= 1: toast("Logged %d min to today's reading" % mins)
	on_state()

# --- plan --------------------------------------------------------------------------------------

## The sheet's content scrolls once it's taller than 40% of the screen, so you still see the room
## (or yourself) above it.
func _sheet_body() -> VBoxContainer:
	for c in sheet.get_children(): sheet.remove_child(c); c.queue_free()
	var sc := ScrollContainer.new(); sc.horizontal_scroll_mode = ScrollContainer.SCROLL_MODE_DISABLED
	sheet.add_child(sc)
	var v := VBoxContainer.new(); v.size_flags_horizontal = Control.SIZE_EXPAND_FILL; sc.add_child(v); v.add_theme_constant_override("separation", 8)
	var fit := func():
		if not is_instance_valid(sc): return
		var cap := get_viewport().get_visible_rect().size.y * 0.4
		sc.custom_minimum_size.y = minf(v.get_combined_minimum_size().y, cap)
	v.minimum_size_changed.connect(fit)
	fit.call_deferred()
	return v

func _row(parent: Control, label: String) -> HBoxContainer:
	var h := HBoxContainer.new(); parent.add_child(h); h.add_theme_constant_override("separation", 6)
	if label != "":
		var lb := Label.new(); lb.text = label; lb.custom_minimum_size.x = 74; lb.add_theme_font_size_override("font_size", 14); h.add_child(lb)
		lb.vertical_alignment = VERTICAL_ALIGNMENT_CENTER
	return h

func selected(id: String) -> void:
	if main.mode != "plan": return
	var v := _sheet_body()
	var l: Dictionary = main.l
	if id == "":
		v.add_child(_title("Your room", 19))
		v.add_child(_small("Drag furniture, the door or a window (by its sill). Tap one to change it."))
		var r1 := _row(v, "Size")
		r1.add_child(_btn("W −", func(): main.edit("width", -0.2)))
		r1.add_child(_btn("W +", func(): main.edit("width", 0.2)))
		r1.add_child(_btn("D −", func(): main.edit("depth", -0.2)))
		r1.add_child(_btn("D +", func(): main.edit("depth", 0.2)))
		var r2 := _row(v, "Floor")
		r2.add_child(_btn({"oak": "Oak boards", "worn": "Worn boards", "old": "Old boards", "tiles": "Tiles"}[l.room.get("floor", "oak")] + " ›", func(): main.edit("floor")))
		r2.add_child(_btn("+ Window", func(): main.edit("add_window"), SKY))
		var r3 := _row(v, "Walls")
		for c in [0xf4d7b0, 0xfbe9d0, 0xbfe3d4, 0xf9c9c0, 0xd8d2f2, 0xc7dff2, 0xf2e3a6]:
			r3.add_child(_swatch(Layout.col(c), func(): main.edit("wall", c), int(l.room.wallColor) == c))
		var r4 := _row(v, "Accent")
		for c in [0xbfe3d4, 0x5cc4bd, 0xf7a8c4, 0x9fb4ff, 0xffb36b, 0x3f6e8c, 0xf4d7b0]:
			r4.add_child(_swatch(Layout.col(c), func(): main.edit("accent", c), int(l.room.accentColor) == c))
		return
	if id == "door":
		v.add_child(_title("Door", 19))
		v.add_child(_small("Drag it along any wall."))
		var r := _row(v, "")
		r.add_child(_btn("Hinge side", func(): main.edit("door_hinge")))
		r.add_child(_btn("Done", func(): main.select(""), MINT))
		var c := _row(v, "Colour")
		for col in [0xf7f1e4, 0x5cc4bd, 0xf0645a, 0x3f6e8c, 0xffe08a, 0x8a5a3c]: c.add_child(_swatch(Layout.col(col), func(): main.edit("door_color", col)))
		return
	if id.begins_with("win:"):
		var w: Dictionary = main._win(id.substr(4))
		v.add_child(_title("Window · " + String(w.get("style", "casement")).capitalize(), 19))
		var r := _row(v, "")
		r.add_child(_btn("Style ›", func(): main.edit("window_style"), SKY))
		r.add_child(_btn("Narrower", func(): main.edit("window_size", -0.1)))
		r.add_child(_btn("Wider", func(): main.edit("window_size", 0.1)))
		var r2 := _row(v, "")
		r2.add_child(_btn("Remove", func(): main.edit("remove_window"), PINK))
		r2.add_child(_btn("Done", func(): main.select(""), MINT))
		var c := _row(v, "Frame")
		for col in [0xfff8ea, 0x2e2a3a, 0x5cc4bd, 0x8a5a3c, 0xf7a8c4]: c.add_child(_swatch(Layout.col(col), func(): main.edit("window_color", col)))
		return
	var it := Layout.item(l, id)
	if it.is_empty(): selected(""); return
	var spec: Dictionary = Catalog.TYPES[it.type]
	var name := String(spec.name)
	if it.type == "billy": name = Catalog.BILLY.get(it.get("variant", ""), {}).get("name", name)
	v.add_child(_title(name, 19))
	var r := _row(v, "")
	if spec.place in ["floor", "ceiling", "on"]:
		r.add_child(_btn("⟲", func(): main.edit("rotate", -1), null, 48))
		r.add_child(_btn("⟳", func(): main.edit("rotate", 1), null, 48))
	if Catalog.model_count(it.type) > 1: r.add_child(_btn("Design ›", func(): main.edit("model", 1), SKY))
	if it.type == "billy" or spec.has("variants"): r.add_child(_btn("Size ›" if it.type == "billy" else "Shape ›", func(): main.edit("variant"), SKY))
	var r2 := _row(v, "")
	if it.type == "billy" and String(it.get("variant", "")).ends_with("202"):
		var has := false
		for o in l.items: if o.get("on", "") == id: has = true
		r2.add_child(_btn("− Top extension" if has else "+ Top extension", func(): main.edit("extension")))
	r2.add_child(_btn("Remove", func(): main.edit("delete"), PINK))
	r2.add_child(_btn("Done", func(): main.select(""), MINT))
	if it.type == "billy":
		var c := _row(v, "Finish")
		for k in Catalog.BILLY_COLORS:
			c.add_child(_swatch(Layout.col(Catalog.BILLY_COLORS[k].c), func(): main.edit("color", k), it.get("color", "white") == k))
	elif it.has("color") or Catalog.tint_match(it.type, int(it.get("model", 0))) != null or it.type in ["rug", "curtains", "floorlamp"]:
		var c := _row(v, "Colour")
		var flow := HFlowContainer.new(); flow.size_flags_horizontal = Control.SIZE_EXPAND_FILL; c.add_child(flow)
		for col in Catalog.PASTELS: flow.add_child(_swatch(Layout.col(col), func(): main.edit("color", col), int(it.get("color", -1)) == col))

# --- books ---------------------------------------------------------------------------------------

var _bq := ""
## Which of your books are in the room: hide one (it stays in Readync), bring it back, add a new
## book through Readync, or open a book there (where you can delete it).
func _books() -> void:
	var v := _sheet_body()
	var hdr := HBoxContainer.new(); v.add_child(hdr)
	var t := _title("Your books", 19); t.size_flags_horizontal = Control.SIZE_EXPAND_FILL; hdr.add_child(t)
	hdr.add_child(_btn("+ Add a book", func(): Bridge.add_book(), MINT))
	var hidden: Array = main.l.get("hidden", [])
	var all: Array = main.books.by_id.keys()
	v.add_child(_small("%d on the shelves · %d set aside · adding opens Readync's own add sheet; delete a book from its page in Readync." % [all.size() - hidden.size(), hidden.size()]))
	var q := LineEdit.new(); q.placeholder_text = "Find a book"; q.text = _bq; q.custom_minimum_size.y = 42
	q.add_theme_stylebox_override("normal", _box(Color("fffaf0"), 12, 2, 0)); q.add_theme_color_override("font_color", INK)
	v.add_child(q)
	var sc := ScrollContainer.new(); sc.custom_minimum_size.y = 300; v.add_child(sc)
	var list := VBoxContainer.new(); list.size_flags_horizontal = Control.SIZE_EXPAND_FILL; sc.add_child(list)
	list.add_theme_constant_override("separation", 6)
	var fill := func(text: String):
		_bq = text
		for c in list.get_children(): list.remove_child(c); c.queue_free()
		var ids: Array = main.books._order()
		var n := 0
		for id in ids:
			var b: Dictionary = main.books.by_id[id]
			var title := String(b.get("title", ""))
			if text != "" and not (text.to_lower() in title.to_lower() or text.to_lower() in String(b.get("author", "")).to_lower()): continue
			n += 1
			if n > 80: break
			var row := HBoxContainer.new(); list.add_child(row); row.add_theme_constant_override("separation", 6)
			var col := VBoxContainer.new(); col.size_flags_horizontal = Control.SIZE_EXPAND_FILL; row.add_child(col)
			var lt := Label.new(); lt.text = title; lt.text_overrun_behavior = TextServer.OVERRUN_TRIM_ELLIPSIS; lt.add_theme_font_size_override("font_size", 14); col.add_child(lt)
			col.add_child(_small(String(b.get("author", "")) + " · " + Books._genre(b).replace("~", "no genre"), 0.6))
			var is_hidden: bool = id in main.l.hidden
			var bt := _btn("Put back" if is_hidden else "Set aside", func(): main.toggle_hidden(id); _books(), MINT if is_hidden else null)
			_slim(bt); row.add_child(bt)
			var op := _btn("In Readync", func(): Bridge.open_book(id), SKY); _slim(op); row.add_child(op)
	q.text_changed.connect(fill)
	fill.call(_bq)

# --- furnish -----------------------------------------------------------------------------------

var _group := "Sit & lie"
func _furnish() -> void:
	var v := _sheet_body()
	v.add_child(_title("Add to the room", 19))
	var sc := ScrollContainer.new(); sc.custom_minimum_size.y = 50; sc.vertical_scroll_mode = ScrollContainer.SCROLL_MODE_DISABLED; v.add_child(sc)
	var gr := HBoxContainer.new(); sc.add_child(gr); gr.add_theme_constant_override("separation", 6)
	for g in Catalog.GROUPS:
		var b := _btn(g, func(): _group = g; _furnish(), SUN if g == _group else null)
		gr.add_child(b)
	var grid := GridContainer.new(); grid.columns = 2; v.add_child(grid)
	grid.add_theme_constant_override("h_separation", 8); grid.add_theme_constant_override("v_separation", 8)
	for t in Catalog.TYPES:
		var spec: Dictionary = Catalog.TYPES[t]
		if spec.group != _group: continue
		var n := Catalog.model_count(t)
		var sub := "%d designs" % n if n > 1 else ("real IKEA sizes" if t == "billy" else ("" if n == 1 else "made here"))
		var label := String(spec.name) + ("\n" + sub if sub != "" else "")
		var b := _btn(label, func(): main.add_item(t)); b.size_flags_horizontal = Control.SIZE_EXPAND_FILL; b.custom_minimum_size.y = 62
		b.alignment = HORIZONTAL_ALIGNMENT_LEFT
		grid.add_child(b)

# --- me ----------------------------------------------------------------------------------------

var _me_tab := "Body"
const ME_TABS := {
	"Body": [["Body", "body"], ["Height", "height"], ["Build", "build"], ["Head", "head"], ["Skin", "skin"]],
	"Face": [["Eyes", "eyes"], ["Brows", "brows"], ["Beard", "beard"], ["Blush", "blush"], ["Glasses", "glasses"], ["Frames", "glassesColor"]],
	"Hair": [["Style", "hair"], ["Colour", "hairColor"], ["Hat", "hat"], ["Hat colour", "hatColor"], ["Hood", "hood"], ["Hood colour", "hoodColor"]],
	"Top": [["Top", "top"], ["Colour", "topColor"], ["Pattern", "topPattern"], ["2nd colour", "topColor2"], ["Scarf", "scarf"], ["Scarf colour", "scarfColor"]],
	"Bottom": [["Bottom", "bottom"], ["Colour", "bottomColor"], ["Pattern", "bottomPattern"], ["2nd colour", "bottomColor2"]],
	"Shoes": [["Shoes", "shoes"], ["Colour", "shoeColor"], ["Socks", "socks"], ["Sock colour", "sockColor"]],
	"Extras": [["Earrings", "earrings"], ["Necklace", "necklace"], ["Watch", "watch"], ["Headphones", "headphones"]],
}

func _me() -> void:
	var v := _sheet_body()
	var hdr := HBoxContainer.new(); v.add_child(hdr)
	var t := _title("You", 19); t.size_flags_horizontal = Control.SIZE_EXPAND_FILL; hdr.add_child(t)
	hdr.add_child(_btn("Shuffle", func(): _me_shuffle(), SUN))
	var sc := ScrollContainer.new(); sc.custom_minimum_size.y = 50; sc.vertical_scroll_mode = ScrollContainer.SCROLL_MODE_DISABLED; v.add_child(sc)
	var tabs := HBoxContainer.new(); sc.add_child(tabs); tabs.add_theme_constant_override("separation", 6)
	for k in ME_TABS:
		tabs.add_child(_btn(k, func(): _me_tab = k; _me(), PINK if k == _me_tab else null))
	var look: Dictionary = Avatar.clean(main.l.avatar)
	var body := VBoxContainer.new(); v.add_child(body); body.add_theme_constant_override("separation", 6)
	for r in ME_TABS[_me_tab]:
		var key: String = r[1]
		var opts: Array = Avatar.OPTIONS[key]
		var cur = look[key]
		var i: int = opts.find(cur) if key in ["body", "hair"] else int(cur)
		if opts[0] is Color:
			body.add_child(_small(r[0], 0.8))
			var flow := HFlowContainer.new(); flow.add_theme_constant_override("h_separation", 6); flow.add_theme_constant_override("v_separation", 6)
			body.add_child(flow)
			for j in opts.size():
				var jj := j
				flow.add_child(_swatch(opts[j], func(): _me_pick(key, jj), j == i))
		else:
			var h := HBoxContainer.new(); body.add_child(h)
			var lb := Label.new(); lb.text = r[0]; lb.custom_minimum_size.x = 86; lb.add_theme_font_size_override("font_size", 13); h.add_child(lb)
			lb.vertical_alignment = VERTICAL_ALIGNMENT_CENTER
			var a := _btn("‹", func(): _me_set(key, -1), null, 36); _slim(a); h.add_child(a)
			var val := _value(key, opts, i); val.size_flags_horizontal = Control.SIZE_EXPAND_FILL; h.add_child(val)
			var b := _btn("›", func(): _me_set(key, 1), null, 36); _slim(b); h.add_child(b)

func _me_pick(key: String, i: int) -> void:
	var look: Dictionary = Avatar.clean(main.l.avatar)
	look[key] = i
	main.save_avatar(look)
	_me()

func _me_shuffle() -> void:
	var look: Dictionary = Avatar.clean(main.l.avatar)
	for k in ["hair", "hairColor", "top", "topColor", "topPattern", "bottom", "bottomColor", "shoes", "shoeColor", "glasses", "hat", "hatColor", "scarf", "earrings"]:
		var opts: Array = Avatar.OPTIONS[k]
		var i := randi() % opts.size()
		if k in ["glasses", "hat", "scarf", "earrings", "topPattern"] and randf() < 0.55: i = 0
		look[k] = opts[i] if k == "hair" else i
	main.save_avatar(look)
	_me()

func _slim(b: Button) -> void:
	for st in ["normal", "hover", "pressed"]:
		var s := _box(SUN if st == "pressed" else CREAM, 12, 3, 1 if st == "pressed" else 3)
		s.content_margin_left = 4; s.content_margin_right = 4
		b.add_theme_stylebox_override(st, s)
	b.custom_minimum_size.y = 38

func _value(key: String, opts: Array, i: int) -> Control:
	var o = opts[clampi(i, 0, opts.size() - 1)]
	if o is Color:
		var p := Panel.new(); p.custom_minimum_size = Vector2(36, 36)
		var s := _box(o, 18, 2, 0); p.add_theme_stylebox_override("panel", s)
		return p
	var lb := Label.new(); lb.custom_minimum_size = Vector2(48, 36); lb.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER; lb.vertical_alignment = VERTICAL_ALIGNMENT_CENTER
	lb.add_theme_font_size_override("font_size", 12)
	match key:
		"body": lb.text = "Masc" if o == "m" else "Femme"
		"height": lb.text = "%d cm" % int(round(float(o) * 100))
		"hair": lb.text = {"SimpleParted": "Side part", "Long": "Long", "Buns": "Buns", "Buzzed": "Buzz cut", "BuzzedFemale": "Short crop", "None": "Bald"}.get(o, str(o))
		_: lb.text = str(o)
	return lb

func _me_set(key: String, d: int) -> void:
	var look: Dictionary = Avatar.clean(main.l.avatar)
	var opts: Array = Avatar.OPTIONS[key]
	if key == "body":
		# A fresh start in the other body (so the defaults suit it).
		look = Avatar.defaults("f" if look.body == "m" else "m")
	elif key == "hair":
		look[key] = opts[(opts.find(look[key]) + d + opts.size()) % opts.size()]
	else:
		look[key] = (int(look[key]) + d + opts.size()) % opts.size()
	main.save_avatar(look)
	_me()
