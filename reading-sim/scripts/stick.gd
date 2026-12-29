## The walking stick: a round pad; push the knob the way you want to go.
class_name Stick
extends Control

signal moved(v: Vector2)
var active := false
var _idx := -1
var _v := Vector2.ZERO

func _ready() -> void:
	mouse_filter = Control.MOUSE_FILTER_STOP

func _gui_input(e: InputEvent) -> void:
	if e is InputEventScreenTouch:
		if e.pressed and _idx == -1: _idx = e.index; active = true; _put_v(e.position)
		elif not e.pressed and e.index == _idx: _idx = -1; active = false; _v = Vector2.ZERO; moved.emit(_v); queue_redraw()
		accept_event()
	elif e is InputEventScreenDrag and e.index == _idx:
		_put_v(e.position); accept_event()

func _put_v(p: Vector2) -> void:
	var c := size / 2.0
	var d := (p - c) / (size.x * 0.42)
	if d.length() > 1.0: d = d.normalized()
	_v = d
	moved.emit(_v)
	queue_redraw()

func _draw() -> void:
	var c := size / 2.0
	var r := size.x * 0.42
	draw_circle(c + Vector2(0, 4), r, Color("1b1622"))
	draw_circle(c, r, Color(1, 0.957, 0.878, 0.9))
	draw_arc(c, r, 0, TAU, 48, Color("1b1622"), 3.0, true)
	var k := c + _v * r * 0.6
	draw_circle(k + Vector2(0, 3), r * 0.38, Color("1b1622"))
	draw_circle(k, r * 0.38, Color("f7a8c4"))
	draw_arc(k, r * 0.38, 0, TAU, 32, Color("1b1622"), 3.0, true)
